package cumulus.battery.stats.utils

import android.content.Context
import android.os.Build
import android.os.Trace
import cumulus.battery.stats.widgets.AppDisplay
import cumulus.battery.stats.widgets.CurrentDeviceInfo
import cumulus.battery.stats.widgets.currentDeviceInfo
import cumulus.battery.stats.widgets.resolveAppDisplay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.Date
import java.util.TimeZone

internal data class HistoryOverview(val session: HistorySessionSummary, val chart: HistoryChart)
internal data class PreparedHistoryOverview(
    val ready: HistorySnapshotStore.State.Ready,
    val session: Session,
    val overview: HistoryOverview,
    val input: HistorySnapshot.ChartInput
)

sealed interface HistoryAnalysis {
    data class Charging(val report: ChargingAnalysisReport, val device: CurrentDeviceInfo,
        val continuous: Boolean) : HistoryAnalysis
    data class Discharging(val report: PowerConsumptionReport, val apps: Map<String, AppDisplay>) : HistoryAnalysis
}

internal object BatteryHistoryLoader {
    private var store: HistorySnapshotStore? = null

    @Synchronized
    fun get(context: Context): HistorySnapshotStore {
        val appContext = context.applicationContext
        return store ?: HistorySnapshotStore(CoroutineScope(SupervisorJob() + Dispatchers.IO), ::GetTimeStamp) { now ->
            val records = historyTrace("History SQLite") {
                BatteryDataSQLHelper(appContext).use { it.readHistory(now) }
            }
            historyTrace("History sessions") {
                val formatter = historyFormatter(Build.VERSION.SDK_INT >= Build.VERSION_CODES.P,
                    TimeZone.getDefault(), "yyyy-MM-dd")
                HistoryData(HistorySnapshot.build(records, now)) { formatter.format(Date(it * 1000)) }
            }
        }.also { store = it }
    }
}

internal suspend fun HistorySnapshotStore.prepareOverview(
    ready: HistorySnapshotStore.State.Ready, ref: SessionRef
): PreparedHistoryOverview? = withContext(Dispatchers.Default) {
    val session = ready.snapshot.resolve(ref) ?: return@withContext null
    val input = chartInput(ready, session) ?: return@withContext null
    val chart = historyTrace("History curve") { ready.snapshot.chart(session, input) { ensureActive() } }
    PreparedHistoryOverview(ready, session, HistoryOverview(session.summary(), chart), input)
}

internal fun loadHistoryAnalysis(context: Context, snapshot: HistorySnapshot, session: Session): HistoryAnalysis {
    val device = currentDeviceInfo(context)
    val analyzer = snapshot.analysis(session, GetTimeStamp())
    return when (session.ref.kind) {
        SessionKind.CHARGING -> {
            val continuous = (1 until session.samples.size).all { index ->
                session.samples[index].timestamp - session.samples[index - 1].timestamp <= HISTORY_GAP_SECONDS
            }
            HistoryAnalysis.Charging(analyzer.analyzeCharging(), device, continuous)
        }
        SessionKind.DISCHARGING -> {
            val report = analyzer.analyzePowerConsumption(device.capacityMah)
            HistoryAnalysis.Discharging(report, report.appStats.keys.associateWith { resolveAppDisplay(context, it) })
        }
    }
}

internal inline fun <T> historyTrace(name: String, block: () -> T): T {
    Trace.beginSection(name)
    return try {
        block()
    } finally {
        Trace.endSection()
    }
}
