package cumulus.battery.stats

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.lifecycleScope
import cumulus.battery.stats.ui.theme.setCumulusContent
import cumulus.battery.stats.utils.*
import cumulus.battery.stats.widgets.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HistoryDetailActivity : ComponentActivity() {
    companion object {
        const val EXTRA_SESSION = "history_session"
        const val EXTRA_FIRST_PERCENTAGE = "history_first_percentage"
        const val EXTRA_LAST_PERCENTAGE = "history_last_percentage"
    }

    private sealed interface Detail {
        data object Waiting : Detail
        data object Unavailable : Detail
        data class Content(
            val summary: HistorySessionSummary,
            val chart: Section<PreparedHistoryOverview> = Section.Pending,
            val statistics: Section<PreparedHistoryAnalysis> = Section.Pending
        ) : Detail
    }

    private sealed interface Section<out T> {
        data object Pending : Section<Nothing>
        data object Failed : Section<Nothing>
        data class Ready<T>(val value: T) : Section<T>
    }

    private val history by lazy { BatteryHistoryLoader.get(applicationContext) }
    private var detail: Detail by mutableStateOf(Detail.Waiting)
    private var readState: HistorySnapshotStore.State by mutableStateOf(HistorySnapshotStore.State.InitialLoading)
    private var shown: HistorySnapshotStore.State? = null
    private var load: Job? = null
    private var chartJob: Job? = null
    private var analysisJob: Job? = null
    private val firstDraw = CompletableDeferred<Unit>()
    private val ref: SessionRef? by lazy {
        if (Build.VERSION.SDK_INT >= 33) intent.getSerializableExtra(EXTRA_SESSION, SessionRef::class.java)
        else {
            @Suppress("DEPRECATION")
            (intent.getSerializableExtra(EXTRA_SESSION) as? SessionRef)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cached = history.current()
        val selected = ref
        if (cached is HistorySnapshotStore.State.Content && selected != null) {
            val first = intent.getIntExtra(EXTRA_FIRST_PERCENTAGE, -1)
            val last = intent.getIntExtra(EXTRA_LAST_PERCENTAGE, -1)
            if (first in 0..100 && last in 0..100) {
                detail = Detail.Content(HistorySessionSummary(selected, first, last))
            }
        }
        show(cached)
        val root = window.decorView
        root.doOnPreDraw { root.post { firstDraw.complete(Unit) } }
        setCumulusContent {
            val current = detail
            val read = readState
            val readFailed = read is HistorySnapshotStore.State.InitialFailure ||
                (read as? HistorySnapshotStore.State.Content)?.refresh == HistorySnapshotStore.Refresh.RefreshFailed
            val showReading = historyReadHint(current is Detail.Waiting && !readFailed)
            val showChartLoading = historyReadHint(current is Detail.Content && current.chart is Section.Pending && !readFailed)
            val showStatsLoading = historyReadHint(current is Detail.Content && current.statistics is Section.Pending && !readFailed)
            HistoryPage(if (ref?.kind == SessionKind.CHARGING) "充电详情" else "放电详情", ::finish) {
                when (current) {
                    Detail.Waiting -> if (readFailed) {
                        item { HistoryMessage("记录读取失败", "重试", ::retry) }
                    } else if (showReading) {
                        item { HistoryMessage("正在读取所选记录…") }
                    }
                    Detail.Unavailable -> item {
                        HistoryMessage("记录不可用，请重新选择。", "返回历史记录", ::finish)
                    }
                    is Detail.Content -> {
                        val summary = current.summary
                        val selectedRef = summary.ref
                        item {
                            HistoryCard {
                                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    HistoryDateRange(selectedRef.firstTimestamp, selectedRef.lastTimestamp)
                                    HistoryDetailHeader(
                                        headline = historySessionHeadline(
                                            selectedRef.kind, summary.firstPercentage, summary.lastPercentage
                                        ),
                                        kind = selectedRef.kind,
                                        firstPercentage = summary.firstPercentage,
                                        lastPercentage = summary.lastPercentage
                                    )
                                }
                            }
                        }
                        item {
                            HistoryBatteryChart(
                                chart = (current.chart as? Section.Ready)?.value?.chart,
                                kind = selectedRef.kind,
                                duration = summary.duration,
                                loading = showChartLoading,
                                onRetry = if (!readFailed && current.chart is Section.Failed) ::retry else null
                            )
                        }
                        if (readFailed) item { HistoryMessage("记录更新失败", "重试", ::retry) }
                        when (val statistics = current.statistics) {
                            Section.Pending -> if (showStatsLoading) item { HistoryMessage("正在读取统计…") }
                            Section.Failed -> if (!readFailed) item { HistoryMessage("统计读取失败", "重试", ::retry) }
                            is Section.Ready -> statisticsItems(selectedRef, statistics.value.report)
                        }
                    }
                }
            }
        }
    }

    private fun LazyListScope.statisticsItems(session: SessionRef, report: HistoryAnalysis) {
        when (report) {
            is HistoryAnalysis.Charging -> {
                if (session.sampleCount > 10) {
                    item { ChargingBasicInfoBar(report.report.chargingStats) }
                    if (report.continuous) item { ChargingPowerTemperatureChart(report.report.chargingStats) }
                } else item { HistoryMessage("暂无统计数据") }
                item {
                    BatteryHealthBar(report.report.batteryHealth, report.device, historyLabel(session.lastTimestamp))
                }
            }
            is HistoryAnalysis.Discharging -> {
                if (session.sampleCount >= 2) item { PowerConsumptionBasicInfoBar(report.report) }
                item { HistorySectionTitle("应用使用详情") }
                val apps = report.report.appStats.entries.sortedByDescending { it.value.averagePower.toLong() * it.value.duration }
                if (apps.isEmpty()) item { HistoryMessage("暂无应用使用数据") }
                items(apps, key = { it.key }) { entry ->
                    AppDetailsBar(report.apps.getValue(entry.key), entry.value, report.report.screenOn)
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
        chartJob?.cancel()
        analysisJob?.cancel()
        shown = null
        super.onStop()
    }

    private fun retry() {
        val current = history.warm()
        shown = null
        show(current)
    }

    private fun show(value: HistorySnapshotStore.State) {
        if (shown === value) return
        shown = value
        readState = value
        chartJob?.cancel()
        analysisJob?.cancel()

        val selected = ref
        if (selected == null) {
            detail = Detail.Unavailable
            return
        }
        if (value !is HistorySnapshotStore.State.Content) {
            detail = Detail.Waiting
            return
        }
        if (selected.toDeletedKey() in value.deletedKeys) {
            detail = Detail.Unavailable
            return
        }
        if (value.refresh != HistorySnapshotStore.Refresh.Fresh) return

        val ready = value.loaded
        val session = history.resolve(ready, selected)
        if (session == null) {
            if (history.isFresh(ready)) detail = Detail.Unavailable
            return
        }
        val input = history.chartInput(ready, session) ?: return
        val source = HistoryDetailSource(ready, session, input)
        val prior = detail as? Detail.Content
        val warmed = history.takePreparedOverview(ready, selected)
        val chart = if (warmed != null) Section.Ready(warmed) else
            prior?.chart as? Section.Ready ?: Section.Pending
        val statistics = prior?.statistics as? Section.Ready ?: Section.Pending
        detail = Detail.Content(
            summary = HistorySessionSummary(session.ref, session.samples.first().percentage, session.endpoint.percentage),
            chart = chart,
            statistics = statistics
        )
        if (warmed == null || warmed.source.input != input) loadChart(source, (chart as? Section.Ready)?.value)
        loadAnalysis(ready, session, (statistics as? Section.Ready)?.value)
    }

    private fun loadChart(source: HistoryDetailSource, previous: PreparedHistoryOverview?) {
        chartJob = lifecycleScope.launch {
            var request = source
            while (history.isFresh(request.loaded)) {
                val result = try {
                    val chart = withContext(Dispatchers.Default) {
                        previous?.takeIf { request.hasSameData(it.source) }?.chart
                            ?: request.loadChart { ensureActive() }
                    }
                    Section.Ready(PreparedHistoryOverview(request, chart))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    Section.Failed
                }
                if (history.isCurrent(request)) {
                    val current = detail as? Detail.Content ?: return@launch
                    detail = current.copy(chart = result)
                    return@launch
                }
                val latest = history.chartInput(request.loaded, request.session) ?: return@launch
                request = request.copy(input = latest)
            }
        }
    }

    private fun loadAnalysis(
        loaded: HistorySnapshotStore.Loaded,
        session: Session,
        previous: PreparedHistoryAnalysis?
    ) {
        analysisJob = lifecycleScope.launch {
            firstDraw.await()
            if (!history.isFresh(loaded)) return@launch
            val result = try {
                val report = withContext(Dispatchers.IO) {
                    historyTrace("History statistics") {
                        val input = loaded.snapshot.analysisInput(session, GetTimeStamp())
                        prepareHistoryAnalysis(applicationContext, input, previous)
                    }
                }
                Section.Ready(report)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Section.Failed
            }
            if (history.isFresh(loaded)) {
                val current = detail as? Detail.Content ?: return@launch
                detail = current.copy(statistics = result)
            }
        }
    }
}
