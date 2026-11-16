package cumulus.battery.stats

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.lifecycleScope
import cumulus.battery.stats.utils.*
import cumulus.battery.stats.ui.theme.cumulusColor
import cumulus.battery.stats.widgets.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HistoryDetailActivity : ComponentActivity() {
    companion object { const val EXTRA_SESSION = "history_session" }
    private val history by lazy { BatteryHistoryLoader.get(applicationContext) }
    private var state: HistoryLoadState<HistoryOverview> by mutableStateOf(HistoryLoadState.Loading)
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
                        val detail = value.value
                        val session = detail.session
                        item {
                            HistoryCard {
                                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    HistoryDateRange(session.ref.firstTimestamp, session.ref.lastTimestamp)
                                    val change = session.lastPercentage - session.firstPercentage
                                    val headline = when {
                                        session.ref.kind == SessionKind.CHARGING && change >= 0 -> "充入了${change}%的电量"
                                        session.ref.kind == SessionKind.CHARGING -> "电量回落了${-change}%"
                                        change <= 0 -> "使用了${-change}%的电量"
                                        else -> "电量回升了${change}%"
                                    }
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        HistoryHeadline(headline)
                                        val dark = isSystemInDarkTheme()
                                        Text("${session.firstPercentage}% → ${session.lastPercentage}%",
                                            modifier = Modifier.background(
                                                if (dark) Color(0xFF203B60) else Color(0xFFE7F1FF), CircleShape
                                            ).padding(horizontal = 10.dp, vertical = 3.dp),
                                            fontSize = 14.sp, color = if (dark) Color(0xFF81B5FF) else cumulusColor().blue,
                                            fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                                    }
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
            val overview = (state as? HistoryLoadState.Ready)?.value ?: return
            loadAnalysis(current, overview.session.ref)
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
                val overview = history.takeOverview(value, selected)
                if (overview != null) {
                    showAnalysisAfterDraw(value, overview.session.ref)
                    HistoryLoadState.Ready(overview)
                } else {
                    overviewJob = lifecycleScope.launch {
                        val prepared = history.prepareOverview(value, selected)
                        if (history.current() === value) {
                            if (prepared == null) {
                                state = HistoryLoadState.Unavailable
                            } else {
                                state = HistoryLoadState.Ready(prepared.overview)
                                showAnalysisAfterDraw(value, selected)
                            }
                        }
                    }
                    HistoryLoadState.Loading
                }
            }
        }
    }

    private fun showAnalysisAfterDraw(ready: HistorySnapshotStore.State.Ready, ref: SessionRef) {
        val root = window.decorView
        root.doOnPreDraw {
            root.post {
                if (shown === ready && history.current() === ready) loadAnalysis(ready, ref)
            }
        }
    }

    private fun loadAnalysis(ready: HistorySnapshotStore.State.Ready, ref: SessionRef) {
        analysis = HistoryLoadState.Loading
        analysisJob = lifecycleScope.launch {
            val result = try {
                val report = withContext(Dispatchers.IO) {
                    historyTrace("History statistics") {
                        loadHistoryAnalysis(applicationContext, ready.snapshot, checkNotNull(ready.snapshot.resolve(ref)))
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
