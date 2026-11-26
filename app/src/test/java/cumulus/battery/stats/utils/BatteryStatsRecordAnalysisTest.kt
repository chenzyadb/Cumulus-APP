package cumulus.battery.stats.utils

import android.os.BatteryManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test fun homeAnalysisModeMapsAllBatteryStatuses() {
        assertEquals(HomeAnalysisMode.CHARGING, homeAnalysisModeFor(BatteryManager.BATTERY_STATUS_CHARGING))
        assertEquals(HomeAnalysisMode.CHARGING, homeAnalysisModeFor(BatteryManager.BATTERY_STATUS_FULL))
        assertEquals(HomeAnalysisMode.DISCHARGING, homeAnalysisModeFor(BatteryManager.BATTERY_STATUS_DISCHARGING))
        assertEquals(HomeAnalysisMode.DISCHARGING, homeAnalysisModeFor(BatteryManager.BATTERY_STATUS_NOT_CHARGING))
        assertEquals(HomeAnalysisMode.DISCHARGING, homeAnalysisModeFor(BatteryManager.BATTERY_STATUS_UNKNOWN))
    }

    @Test fun activeChargingUsesCurrentShortTailOverOlderLongSession() {
        val rows = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 20, 18000, 32),
            BatteryStatsItem(160, "app", BatteryManager.BATTERY_STATUS_CHARGING, 45, 18000, 33),
            BatteryStatsItem(220, "app", BatteryManager.BATTERY_STATUS_DISCHARGING, 44, -2000, 31),
            BatteryStatsItem(280, "app", BatteryManager.BATTERY_STATUS_CHARGING, 44, 10000, 32),
            BatteryStatsItem(340, "app", BatteryManager.BATTERY_STATUS_CHARGING, 47, 14000, 33)
        )
        val summary = BatteryStatsRecordAnalysis(rows).analyzeActiveCharging()
        assertTrue(summary.hasData)
        assertEquals(3, summary.chargedPercentage)
        assertEquals(60L, summary.duration)
        assertEquals(12000, summary.averagePower)
    }

    @Test fun activeChargingIncludesFullRowsInContiguousTail() {
        val rows = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 98, 6000, 32),
            BatteryStatsItem(160, "app", BatteryManager.BATTERY_STATUS_CHARGING, 99, 4000, 32),
            BatteryStatsItem(220, "app", BatteryManager.BATTERY_STATUS_FULL, 100, 2000, 31),
            BatteryStatsItem(280, "app", BatteryManager.BATTERY_STATUS_FULL, 100, 0, 30)
        )
        val summary = BatteryStatsRecordAnalysis(rows).analyzeActiveCharging()
        assertTrue(summary.hasData)
        assertEquals(2, summary.chargedPercentage)
        assertEquals(180L, summary.duration)
        assertEquals(4000, summary.averagePower)
    }

    @Test fun activeChargingStopsAtGapExceedingHistoryGap() {
        val rows = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 30, 20000, 33),
            BatteryStatsItem(160, "app", BatteryManager.BATTERY_STATUS_CHARGING, 50, 20000, 34),
            BatteryStatsItem(160 + HISTORY_GAP_SECONDS + 1, "app", BatteryManager.BATTERY_STATUS_CHARGING, 52, 8000, 31),
            BatteryStatsItem(160 + HISTORY_GAP_SECONDS + 61, "app", BatteryManager.BATTERY_STATUS_CHARGING, 55, 10000, 32)
        )
        val summary = BatteryStatsRecordAnalysis(rows).analyzeActiveCharging()
        assertTrue(summary.hasData)
        assertEquals(3, summary.chargedPercentage)
        assertEquals(60L, summary.duration)
        assertEquals(9000, summary.averagePower)
    }

    @Test fun activeChargingReturnsNoDataWhenEmptyOrLatestDischarging() {
        val emptySummary = BatteryStatsRecordAnalysis(emptyList()).analyzeActiveCharging()
        assertFalse(emptySummary.hasData)

        val dischargingTail = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 50, 12000, 32),
            BatteryStatsItem(160, "app", BatteryManager.BATTERY_STATUS_DISCHARGING, 49, -1500, 31)
        )
        val dischargingSummary = BatteryStatsRecordAnalysis(dischargingTail).analyzeActiveCharging()
        assertFalse(dischargingSummary.hasData)
    }

    @Test fun activeChargingHandlesSingleSampleTail() {
        val rows = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_DISCHARGING, 60, -1500, 30),
            BatteryStatsItem(110, "app", BatteryManager.BATTERY_STATUS_CHARGING, 60, 15000, 31)
        )
        val summary = BatteryStatsRecordAnalysis(rows).analyzeActiveCharging()
        assertTrue(summary.hasData)
        assertEquals(0, summary.chargedPercentage)
        assertEquals(0L, summary.duration)
        assertEquals(15000, summary.averagePower)
    }
}
