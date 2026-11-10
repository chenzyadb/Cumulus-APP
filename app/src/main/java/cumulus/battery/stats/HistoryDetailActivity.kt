package cumulus.battery.stats

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import cumulus.battery.stats.ui.theme.cumulusColor
import cumulus.battery.stats.utils.*
import cumulus.battery.stats.widgets.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HistoryDetailActivity : ComponentActivity() {
    companion object { const val EXTRA_SESSION = "history_session" }
    private var state: HistoryLoadState<HistoryDetail> by mutableStateOf(HistoryLoadState.Loading)
    private var load: Job? = null
    private val ref: SessionRef? by lazy {
        if (Build.VERSION.SDK_INT >= 33) intent.getSerializableExtra(EXTRA_SESSION, SessionRef::class.java)
        else {
            @Suppress("DEPRECATION")
            (intent.getSerializableExtra(EXTRA_SESSION) as? SessionRef)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            HistoryPage(if (ref?.kind == SessionKind.CHARGING) "充电详情" else "放电详情", { finish() },
                loadingMessage = if (state is HistoryLoadState.Loading) "正在读取所选记录…" else null) {
                when (val value = state) {
                    HistoryLoadState.Loading -> Unit
                    HistoryLoadState.Failed -> item { HistoryMessage("记录读取失败", "重试", ::reload) }
                    HistoryLoadState.Unavailable -> item {
                        HistoryMessage("这条记录已变化或不可用，可能已被清理。请返回历史列表重新选择。", "返回历史记录", ::finish)
                    }
                    is HistoryLoadState.Ready -> {
                        val detail = value.value
                        val session = detail.session
                        item {
                            HistoryCard {
                                Text("${session.samples.first().percentage}% → ${session.endpoint.percentage}%",
                                    fontSize = 14.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                                val change = session.endpoint.percentage - session.samples.first().percentage
                                val headline = when {
                                    session.ref.kind == SessionKind.CHARGING && change >= 0 -> "充入了${change}%的电量"
                                    session.ref.kind == SessionKind.CHARGING -> "电量回落了${-change}%"
                                    change <= 0 -> "使用了${-change}%的电量"
                                    else -> "电量回升了${change}%"
                                }
                                Text(headline, fontSize = 40.sp, fontWeight = FontWeight.Bold, color = cumulusColor().blue)
                                Text(historyRange(session.ref.firstTimestamp, session.ref.lastTimestamp, ::historyLabel),
                                    fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
                            }
                        }
                        item { HistoryBatteryChart(detail.chart, session.ref.kind, session.duration) }
                        when (val analysis = detail.analysis) {
                            is HistoryAnalysis.Charging -> {
                                if (session.ref.sampleCount > 10) {
                                    item { ChargingBasicInfoBar(analysis.report.chargingStats) }
                                    if (session.samples.zipWithNext().all { (a, b) -> b.timestamp - a.timestamp <= HISTORY_GAP_SECONDS }) {
                                        item { ChargingPowerTemperatureChart(analysis.report.chargingStats) }
                                    }
                                } else item { HistoryMessage("暂无统计数据") }
                                item { BatteryHealthBar(analysis.report.batteryHealth, detail.device,
                                    historyLabel(session.ref.lastTimestamp)) }
                            }
                            is HistoryAnalysis.Discharging -> {
                                if (session.ref.sampleCount >= 2) item { PowerConsumptionBasicInfoBar(analysis.report) }
                                item { HistorySectionTitle("应用使用详情") }
                                val apps = analysis.report.appStats.entries.sortedByDescending { it.value.averagePower.toLong() * it.value.duration }
                                if (apps.isEmpty()) item { HistoryMessage("暂无有效应用样本") }
                                items(apps, key = { it.key }) { entry ->
                                    AppDetailsBar(analysis.apps.getValue(entry.key), entry.value, analysis.report.screenOn)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onStart() { super.onStart(); reload() }
    override fun onStop() { load?.cancel(); super.onStop() }

    private fun reload() {
        load?.cancel()
        val selected = ref
        if (selected == null) { state = HistoryLoadState.Unavailable; return }
        if (state !is HistoryLoadState.Ready) state = HistoryLoadState.Loading
        load = lifecycleScope.launch {
            try {
                val detail = withContext(Dispatchers.IO) { loadHistoryDetail(applicationContext, selected, GetTimeStamp()) }
                state = if (detail == null) HistoryLoadState.Unavailable else HistoryLoadState.Ready(detail)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { state = HistoryLoadState.Failed }
        }
    }
}
