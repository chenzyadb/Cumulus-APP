package cumulus.battery.stats.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class BatteryStatsRecordAnalysisTest {
    @Test fun latestDischargeIncludesBothEndpointsAndExcludesCharging() {
        val rows = listOf(
            BatteryStatsItem(100, "app", 2, 20, 5000, 30),
            BatteryStatsItem(102, "app", 3, 90, -2000, 30),
            BatteryStatsItem(104, "app", 3, 89, -2000, 30),
            BatteryStatsItem(106, "app", 3, 88, -2000, 30)
        )
        val report = BatteryStatsRecordAnalysis(rows).analyzePowerConsumption(5000)
        assertEquals(4L, report.screenOn.duration)
        assertEquals(2, report.screenOn.usedPercentage)
    }

    @Test fun chargingOnlyHasNoDischarge() {
        val rows = (0..12).map { BatteryStatsItem(100L + it * 2, "app", 2, 20 + it, 5000, 30) }
        val report = BatteryStatsRecordAnalysis(rows).analyzePowerConsumption(5000)
        assertEquals(0L, report.screenOn.duration)
        assertEquals(0, report.screenOn.usedPercentage)
    }
}
