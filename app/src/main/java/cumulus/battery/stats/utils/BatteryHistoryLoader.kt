package cumulus.battery.stats.utils

import android.content.Context
import cumulus.battery.stats.widgets.AppDisplay
import cumulus.battery.stats.widgets.CurrentDeviceInfo
import cumulus.battery.stats.widgets.currentDeviceInfo
import cumulus.battery.stats.widgets.resolveAppDisplay

sealed interface HistoryAnalysis {
    data class Charging(val report: ChargingAnalysisReport) : HistoryAnalysis
    data class Discharging(val report: PowerConsumptionReport, val apps: Map<String, AppDisplay>) : HistoryAnalysis
}

data class HistoryDetail(
    val session: Session,
    val chart: HistoryChart,
    val analysis: HistoryAnalysis,
    val device: CurrentDeviceInfo,
    val loadedAt: Long
)

fun loadHistory(context: Context, now: Long): HistorySnapshot = BatteryDataSQLHelper(context).use {
    HistorySnapshot.build(it.readHistory(now), now)
}

fun loadHistoryDetail(context: Context, ref: SessionRef, now: Long): HistoryDetail? {
    val snapshot = loadHistory(context, now)
    val session = snapshot.resolve(ref) ?: return null
    val device = currentDeviceInfo(context)
    val analyzer = snapshot.analysis(session)
    val analysis = when (ref.kind) {
        SessionKind.CHARGING -> HistoryAnalysis.Charging(analyzer.analyzeCharging())
        SessionKind.DISCHARGING -> {
            val report = analyzer.analyzePowerConsumption(device.capacityMah)
            HistoryAnalysis.Discharging(report, report.appStats.keys.associateWith { resolveAppDisplay(context, it) })
        }
    }
    return HistoryDetail(session, snapshot.chart(session), analysis, device, now)
}
