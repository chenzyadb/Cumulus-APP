package cumulus.battery.stats

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.lifecycleScope
import cumulus.battery.stats.ui.theme.enableCumulusEdgeToEdge
import cumulus.battery.stats.utils.*
import cumulus.battery.stats.widgets.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HistoryDetailActivity : ComponentActivity() {
    companion object { const val EXTRA_SESSION = "history_session" }
    private val history by lazy { BatteryHistoryLoader.get(applicationContext) }
    private var state: HistoryLoadState<PreparedHistoryOverview> by mutableStateOf(HistoryLoadState.Loading)
    private var analysis: HistoryLoadState<HistoryAnalysis> by mutableStateOf(HistoryLoadState.Loading)
    private var shown: HistorySnapshotStore.State? = null
    private var load: Job? = null
    private var overviewJob: Job? = null
    private var analysisJob: Job? = null
    private val ref: SessionRef? by lazy {
        if (Build.VERSION.SDK_INT >= 33) intent.getSerializableExtra(EXTRA_SESSION, SessionRef::class.java)
        else {
            @Suppress("DEPRECATION")
            (intent.getSerializableExtra(EXTRA_SESSION) as? SessionRef)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableCumulusEdgeToEdge()
        show(history.warm())
        setContent {
            HistoryPage(if (ref?.kind == SessionKind.CHARGING) "充电详情" else "放电详情", { finish() },
                loadingMessage = if (state is HistoryLoadState.Loading) "正在读取所选记录…" else null) {
                when (val value = state) {
                    HistoryLoadState.Loading -> Unit
                    HistoryLoadState.Failed -> item { HistoryMessage("记录读取失败", "重试", ::retry) }
                    HistoryLoadState.Unavailable -> item {
                        HistoryMessage("记录不可用，请重新选择。", "返回历史记录", ::finish)
                    }
                    is HistoryLoadState.Ready -> {
                        val detail = value.value.overview
                        val session = detail.session
                        item {
                            HistoryCard {
                                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    HistoryDateRange(session.ref.firstTimestamp, session.ref.lastTimestamp)
                                    HistoryDetailHeader(
                                        headline = historySessionHeadline(
                                            session.ref.kind,
                                            session.firstPercentage,
                                            session.lastPercentage
                                        ),
                                        kind = session.ref.kind,
                                        firstPercentage = session.firstPercentage,
                                        lastPercentage = session.lastPercentage
                                    )
                                }
                            }
                        }
                        item { HistoryBatteryChart(detail.chart, session.ref.kind, session.duration) }
                        when (val statistics = analysis) {
                            HistoryLoadState.Loading, HistoryLoadState.Unavailable -> Unit
                            HistoryLoadState.Failed -> item {
                                HistoryMessage("统计读取失败", "重试", ::retry)
                            }
                            is HistoryLoadState.Ready -> when (val report = statistics.value) {
                                is HistoryAnalysis.Charging -> {
                                    if (session.ref.sampleCount > 10) {
                                        item { ChargingBasicInfoBar(report.report.chargingStats) }
                                        if (report.continuous) {
                                            item { ChargingPowerTemperatureChart(report.report.chargingStats) }
                                        }
                                    } else item { HistoryMessage("暂无统计数据") }
                                    item { BatteryHealthBar(report.report.batteryHealth, report.device,
                                        historyLabel(session.ref.lastTimestamp)) }
                                }
                                is HistoryAnalysis.Discharging -> {
                                    if (session.ref.sampleCount >= 2) item { PowerConsumptionBasicInfoBar(report.report) }
                                    item { HistorySectionTitle("应用使用详情") }
                                    val apps = report.report.appStats.entries.sortedByDescending { it.value.averagePower.toLong() * it.value.duration }
                                    if (apps.isEmpty()) item { HistoryMessage("暂无应用使用数据") }
                                    items(apps, key = { it.key }) { entry ->
                                        AppDetailsBar(report.apps.getValue(entry.key), entry.value, report.report.screenOn)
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

    override fun onStop() {
        load?.cancel()
        overviewJob?.cancel()
        analysisJob?.cancel()
        shown = null
        state = HistoryLoadState.Loading
        analysis = HistoryLoadState.Loading
        super.onStop()
    }

    private fun retry() {
        val current = history.warm()
        if (current !== shown) {
            show(current)
        } else if (current is HistorySnapshotStore.State.Ready && analysis is HistoryLoadState.Failed) {
            val prepared = (state as? HistoryLoadState.Ready)?.value ?: return
            loadAnalysis(current, prepared.session)
        }
    }

    private fun show(value: HistorySnapshotStore.State) {
        if (shown === value) return
        shown = value
        overviewJob?.cancel()
        analysisJob?.cancel()
        analysis = HistoryLoadState.Loading
        val selected = ref
        if (selected == null) {
            state = HistoryLoadState.Unavailable
            return
        }
        state = when (value) {
            HistorySnapshotStore.State.Loading -> HistoryLoadState.Loading
            HistorySnapshotStore.State.Failed -> HistoryLoadState.Failed
            is HistorySnapshotStore.State.Ready -> {
                val prepared = history.takePreparedOverview(value, selected)
                if (prepared != null) {
                    showAnalysisAfterDraw(value, prepared.session)
                    HistoryLoadState.Ready(prepared)
                } else {
                    overviewJob = lifecycleScope.launch {
                        val loaded = history.prepareOverview(value, selected)
                        if (history.current() === value) {
                            if (loaded == null) {
                                state = HistoryLoadState.Unavailable
                            } else {
                                state = HistoryLoadState.Ready(loaded)
                                showAnalysisAfterDraw(value, loaded.session)
                            }
                        }
                    }
                    HistoryLoadState.Loading
                }
            }
        }
    }

    private fun showAnalysisAfterDraw(ready: HistorySnapshotStore.State.Ready, session: Session) {
        val root = window.decorView
        root.doOnPreDraw {
            root.post {
                if (shown === ready && history.current() === ready) loadAnalysis(ready, session)
            }
        }
    }

    private fun loadAnalysis(ready: HistorySnapshotStore.State.Ready, session: Session) {
        analysis = HistoryLoadState.Loading
        analysisJob = lifecycleScope.launch {
            val result = try {
                val report = withContext(Dispatchers.IO) {
                    historyTrace("History statistics") {
                        loadHistoryAnalysis(applicationContext, ready.snapshot, session)
                    }
                }
                HistoryLoadState.Ready(report)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                HistoryLoadState.Failed
            }
            if (history.current() === ready) analysis = result
        }
    }
}
