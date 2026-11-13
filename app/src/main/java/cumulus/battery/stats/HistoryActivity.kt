package cumulus.battery.stats

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import cumulus.battery.stats.ui.theme.cumulusColor
import cumulus.battery.stats.utils.*
import cumulus.battery.stats.widgets.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

class HistoryActivity : ComponentActivity() {
    private val history by lazy { BatteryHistoryLoader.get(applicationContext) }
    private var state: HistoryLoadState<Map<String, List<HistorySessionSummary>>> by mutableStateOf(HistoryLoadState.Loading)
    private var load: Job? = null
    private var navigation: Job? = null
    private var prefetch: Prefetch? = null

    private class Prefetch(val ready: HistorySnapshotStore.State.Ready) {
        val jobs = mutableMapOf<SessionRef, Deferred<PreparedHistoryOverview?>>()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        show(history.warm())
        setContent {
            val current = state
            HistoryPage("历史记录", { finish() },
                loadingMessage = if (current is HistoryLoadState.Loading) "正在读取历史记录…" else null) {
                when (current) {
                    HistoryLoadState.Loading, HistoryLoadState.Unavailable -> Unit
                    HistoryLoadState.Failed -> item {
                        HistoryMessage("历史记录读取失败", "重试") { history.warm() }
                    }
                    is HistoryLoadState.Ready -> {
                        val groups = current.value
                        if (groups.isEmpty()) item { HistoryMessage("暂无充放电记录") }
                        groups.forEach { (day, entries) ->
                            item(key = day) { HistorySectionTitle(day) }
                            items(entries, key = { "${it.ref.kind}-${it.ref.firstTimestamp}" }) { session ->
                                Surface(onClick = { open(session.ref) }, shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface) {
                                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(if (session.ref.kind == SessionKind.CHARGING) "充电" else "放电",
                                                fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                            Text("${session.firstPercentage}% → ${session.lastPercentage}%",
                                                fontSize = 16.sp, fontWeight = FontWeight.Bold, color = cumulusColor().blue)
                                        }
                                        Text(historyRange(session.ref.firstTimestamp, session.ref.lastTimestamp, ::historyLabel),
                                            fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
                                        Text(DurationToText(session.duration), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = cumulusColor().blue)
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

    private fun show(current: HistorySnapshotStore.State) {
        state = when (current) {
            HistorySnapshotStore.State.Loading -> HistoryLoadState.Loading
            HistorySnapshotStore.State.Failed -> HistoryLoadState.Failed
            is HistorySnapshotStore.State.Ready -> HistoryLoadState.Ready(current.data.days)
        }
        val ready = current as? HistorySnapshotStore.State.Ready
        if (prefetch?.ready === ready) return
        clearPrefetch()
        if (ready == null) return

        val refs = ready.data.days.values.asSequence().flatten().take(2).map { it.ref }.toList()
        if (refs.isEmpty()) return
        val request = Prefetch(ready)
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
