package cumulus.battery.stats

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import cumulus.battery.stats.objects.BatteryStatsProvider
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
    private var filterEnabled by mutableStateOf(true)
    private var load: Job? = null
    private var navigation: Job? = null
    private var prefetch: Prefetch? = null

    private class Prefetch(val ready: HistorySnapshotStore.State.Ready, val refs: List<SessionRef>) {
        val jobs = mutableMapOf<SessionRef, Deferred<PreparedHistoryOverview?>>()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BatteryStatsProvider.init(applicationContext)
        filterEnabled = BatteryStatsProvider.isHistoryFilterEnabled()
        show(history.warm())
        setContent {
            val current = state
            val wallClockEncoding = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
            val zone = TimeZone.getDefault()
            HistoryPage(
                title = "历史记录",
                onBack = { finish() },
                loadingMessage = if (current is HistoryLoadState.Loading) "正在读取历史记录…" else null,
                itemSpacing = 8.dp,
                topBarAction = {
                    HistoryFilterChip(enabled = filterEnabled) {
                        toggleFilter(!filterEnabled)
                    }
                }
            ) {
                when (current) {
                    HistoryLoadState.Loading, HistoryLoadState.Unavailable -> Unit
                    HistoryLoadState.Failed -> item {
                        HistoryMessage("历史记录读取失败", "重试") { history.warm() }
                    }
                    is HistoryLoadState.Ready -> {
                        val now = GetTimeStamp()
                        val presentation = historySessionGroups(current.value, filterEnabled) {
                            historyDayHeading(it, now, wallClockEncoding, zone)
                        }
                        if (presentation.totalCount == 0) {
                            item { HistoryMessage("暂无充放电记录") }
                        } else if (presentation.groups.isEmpty() && presentation.hiddenCount > 0) {
                            item {
                                HistoryMessage("已隐藏 ${presentation.hiddenCount} 条短时无变化记录", "显示全部") {
                                    toggleFilter(false)
                                }
                            }
                        }
                        presentation.groups.forEach { (day, entries) ->
                            item(key = day) { HistoryDayHeader(day) }
                            items(entries, key = { "${it.ref.kind}-${it.ref.firstTimestamp}" }) { session ->
                                Surface(
                                    onClick = { open(session.ref) },
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surface
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(
                                            Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Text(
                                                    text = historySessionTitle(
                                                        session.ref.kind,
                                                        session.firstPercentage,
                                                        session.lastPercentage
                                                    ),
                                                    modifier = Modifier.weight(1f, fill = false),
                                                    fontSize = 15.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                HistoryLevelBadge(
                                                    session.ref.kind,
                                                    session.firstPercentage,
                                                    session.lastPercentage,
                                                    compact = true
                                                )
                                            }
                                            Text(
                                                text = historySessionTimeRange(
                                                    session.ref.firstTimestamp,
                                                    session.ref.lastTimestamp,
                                                    wallClockEncoding,
                                                    zone
                                                ),
                                                fontSize = 13.sp,
                                                color = MaterialTheme.colorScheme.secondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                text = DurationToText(session.duration),
                                                fontSize = 13.sp,
                                                color = MaterialTheme.colorScheme.secondary,
                                                maxLines = 1
                                            )
                                            Image(
                                                painterResource(R.drawable.arrow_forward),
                                                contentDescription = null,
                                                modifier = Modifier.size(14.dp),
                                                alpha = 0.7f
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        show(history.warm())
        load = lifecycleScope.launch { history.states.collect { show(history.current()) } }
    }

    private fun toggleFilter(enabled: Boolean) {
        if (filterEnabled == enabled) return
        filterEnabled = enabled
        BatteryStatsProvider.setHistoryFilterEnabled(enabled)
        updatePrefetch()
    }

    private fun show(current: HistorySnapshotStore.State) {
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
        val visible = if (filterEnabled) {
            ready.data.sessions.filterNot { it.isShortZeroChange }
        } else {
            ready.data.sessions
        }
        val refs = visible.take(2).map { it.ref }
        if (prefetch?.ready === ready && prefetch?.refs == refs) return
        clearPrefetch()
        if (refs.isEmpty()) return
        val request = Prefetch(ready, refs)
        prefetch = request
        val root = window.decorView
        root.doOnPreDraw {
            root.post {
                if (prefetch === request && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                    navigation?.isActive != true && history.current() === ready
                ) {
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
        super.onStop()
    }
}
