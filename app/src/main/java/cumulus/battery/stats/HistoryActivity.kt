package cumulus.battery.stats

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.lifecycleScope
import cumulus.battery.stats.objects.BatteryStatsProvider
import cumulus.battery.stats.ui.theme.setCumulusContent
import cumulus.battery.stats.utils.*
import cumulus.battery.stats.widgets.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.util.TimeZone

class HistoryActivity : ComponentActivity() {
    private val history by lazy { BatteryHistoryLoader.get(applicationContext) }
    private var state: HistoryLoadState<List<HistorySessionSummary>> by mutableStateOf(HistoryLoadState.Loading)
    private var filterSpec by mutableStateOf(HistoryFilterSpec())
    private var displayClock by mutableLongStateOf(GetTimeStamp())
    private var displayZoneId by mutableStateOf(TimeZone.getDefault().id)
    private var shown: HistorySnapshotStore.State? = null
    private var load: Job? = null
    private var navigation: Job? = null
    private var prefetch: Prefetch? = null

    private class Prefetch(val ready: HistorySnapshotStore.State.Ready, val refs: List<SessionRef>) {
        val jobs = mutableMapOf<SessionRef, Deferred<PreparedHistoryOverview?>>()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BatteryStatsProvider.init(applicationContext)
        filterSpec = BatteryStatsProvider.getHistoryFilterSpec()
        show(history.warm())
        setCumulusContent {
            val current = state
            val clock = displayClock
            val zoneId = displayZoneId
            val wallClockEncoding = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
            val zone = remember(zoneId) { TimeZone.getTimeZone(zoneId) }
            val presentation = remember(current, filterSpec, clock, zoneId) {
                val sessions = (current as? HistoryLoadState.Ready)?.value ?: return@remember null
                historySessionGroups(sessions, filterSpec) {
                    historyDayHeading(it, clock, wallClockEncoding, zone)
                }
            }
            HistoryPage(
                title = "历史记录",
                onBack = { finish() },
                loadingMessage = if (current is HistoryLoadState.Loading) "正在读取历史记录…" else null,
                itemSpacing = 8.dp,
                topBarAction = {
                    HistoryFilterChip(enabled = filterSpec.tier != HistoryFilterTier.OFF) {
                        selectFilterTier(
                            if (filterSpec.tier == HistoryFilterTier.OFF) HistoryFilterTier.STANDARD
                            else HistoryFilterTier.OFF
                        )
                    }
                }
            ) {
                when (current) {
                    HistoryLoadState.Loading, HistoryLoadState.Unavailable -> Unit
                    HistoryLoadState.Failed -> item {
                        HistoryMessage("历史记录读取失败", "重试") { history.warm() }
                    }
                    is HistoryLoadState.Ready -> presentation?.let { grouped ->
                        if (current.value.isEmpty()) {
                            item { HistoryMessage("暂无充放电记录") }
                        } else if (grouped.groups.isEmpty() && grouped.hiddenCount > 0) {
                            item {
                                HistoryMessage("已隐藏 ${grouped.hiddenCount} 条短时无变化记录", "显示全部") {
                                    selectFilterTier(HistoryFilterTier.OFF)
                                }
                            }
                        }
                        grouped.groups.forEach { (day, entries) ->
                            item(key = day) { HistoryDayHeader(day) }
                            items(entries, key = { "${it.ref.kind}-${it.ref.firstTimestamp}" }) { session ->
                                HistorySessionRow(
                                    session = session,
                                    wallClockEncoding = wallClockEncoding,
                                    zone = zone,
                                    onClick = { open(session.ref) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        displayClock = GetTimeStamp()
        displayZoneId = TimeZone.getDefault().id
        show(history.warm())
        load = lifecycleScope.launch { history.states.collect { show(history.current()) } }
    }

    private fun selectFilterTier(tier: HistoryFilterTier) {
        if (filterSpec.tier == tier) return
        filterSpec = filterSpec.copy(tier = tier)
        BatteryStatsProvider.setHistoryFilterTier(tier)
        updatePrefetch()
    }

    private fun show(current: HistorySnapshotStore.State) {
        if (shown === current) return
        shown = current
        state = when (current) {
            HistorySnapshotStore.State.Loading -> HistoryLoadState.Loading
            HistorySnapshotStore.State.Failed -> HistoryLoadState.Failed
            is HistorySnapshotStore.State.Ready -> HistoryLoadState.Ready(current.data.sessions)
        }
        updatePrefetch(current as? HistorySnapshotStore.State.Ready)
    }

    private fun updatePrefetch(
        ready: HistorySnapshotStore.State.Ready? = history.current() as? HistorySnapshotStore.State.Ready
    ) {
        if (ready == null) {
            clearPrefetch()
            return
        }
        val refs = visibleHistorySessions(ready.data.sessions, filterSpec).take(2).map { it.ref }
        if (prefetch?.ready === ready && prefetch?.refs == refs) return
        clearPrefetch()
        if (refs.isEmpty()) return
        val request = Prefetch(ready, refs)
        prefetch = request
        val root = window.decorView
        root.doOnPreDraw {
            root.post {
                if (prefetch === request && navigation?.isActive != true && history.current() === ready) {
                    refs.forEach { ref ->
                        request.jobs[ref] = lifecycleScope.async { history.prepareOverview(ready, ref) }
                    }
                }
            }
        }
    }

    private fun clearPrefetch() {
        prefetch?.jobs?.values?.forEach { it.cancel() }
        prefetch = null
    }

    private fun open(ref: SessionRef) {
        navigation?.cancel()
        navigation = lifecycleScope.launch {
            val ready = history.current() as? HistorySnapshotStore.State.Ready
            if (ready != null) {
                val jobs = prefetch?.takeIf { it.ready === ready }?.jobs
                jobs?.entries?.removeAll { (candidate, job) ->
                    val cancel = candidate != ref && !job.isCompleted
                    if (cancel) job.cancel()
                    cancel
                }
                val warmed = try {
                    jobs?.get(ref)?.await()
                } catch (_: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    null
                }
                if (warmed == null || !history.handOff(warmed)) {
                    history.prepareOverview(ready, ref)?.let { history.handOff(it) }
                }
            }
            startActivity(Intent(this@HistoryActivity, HistoryDetailActivity::class.java)
                .putExtra(HistoryDetailActivity.EXTRA_SESSION, ref))
        }
    }

    override fun onStop() {
        navigation?.cancel()
        load?.cancel()
        clearPrefetch()
        shown = null
        super.onStop()
    }
}
