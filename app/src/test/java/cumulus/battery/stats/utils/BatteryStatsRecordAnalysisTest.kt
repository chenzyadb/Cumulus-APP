package cumulus.battery.stats.utils

import android.os.BatteryManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    @Test fun pluggedBatteryDropIsNotReportedAsCharging() {
        val rows = (0..14).map { index ->
            BatteryStatsItem(
                timestamp = 100L + index * 30L,
                batteryStatus = BatteryManager.BATTERY_STATUS_NOT_CHARGING,
                batteryPercentage = 80 - index / 3,
                batteryPower = -2000,
                batteryTemperature = 32,
                powerConnected = 1,
                powerEvent = if (index == 0) 1 else 0
            )
        } + BatteryStatsItem(
            timestamp = 550,
            batteryPercentage = 75,
            batteryPower = 9000,
            batteryTemperature = 99,
            powerConnected = 0,
            powerEvent = 2
        )
        val history = HistorySnapshot.build(rows, now = 600)
        val report = history.analysis(history.sessions.single()).analyzeCharging().chargingStats

        assertEquals(-5, report.percentageDifference)
        assertEquals(0, report.averagePower)
        assertEquals(0, report.maxPower)
        assertEquals(32, report.maxTemperature)
        assertEquals(450L, report.duration)
        assertEquals(450f to 75f, report.percentageDataPoints.last())
        assertEquals(420f to 0f, report.powerDataPoints.last())
    }

    @Test fun chargingAverageIsWeightedByCoveredTimeAndLevelUsesEndpoints() {
        val rows = (0..10).map { index ->
            BatteryStatsItem(
                timestamp = 100L + index,
                batteryStatus = BatteryManager.BATTERY_STATUS_CHARGING,
                batteryPercentage = if (index == 0) 80 else 85,
                batteryPower = 6000,
                batteryTemperature = 32,
                powerConnected = 1,
                powerEvent = if (index == 0) 1 else 0
            )
        } + BatteryStatsItem(
            timestamp = 130,
            batteryPercentage = 80,
            powerConnected = 1,
            batteryPower = -2000
        ) + BatteryStatsItem(timestamp = 140, batteryPercentage = 80, powerConnected = 0, powerEvent = 2)
        val history = HistorySnapshot.build(rows, now = 200)
        val report = history.analysis(history.sessions.single()).analyzeCharging().chargingStats

        assertEquals(0, report.percentageDifference)
        assertEquals(4000, report.averagePower)
        assertEquals(6000, report.maxPower)
    }

    @Test fun chargingOnlyHasNoDischarge() {
        val rows = (0..12).map { BatteryStatsItem(100L + it * 2, "app", 2, 20 + it, 5000, 30) }
        val report = BatteryStatsRecordAnalysis(rows).analyzePowerConsumption(5000)
        assertEquals(0L, report.screenOn.duration)
        assertEquals(0, report.screenOn.usedPercentage)
    }

    @Test fun batterySessionKindMapsAllBatteryStatuses() {
        assertEquals(SessionKind.CHARGING, batterySessionKindFor(BatteryManager.BATTERY_STATUS_CHARGING))
        assertEquals(SessionKind.CHARGING, batterySessionKindFor(BatteryManager.BATTERY_STATUS_FULL))
        assertEquals(SessionKind.DISCHARGING, batterySessionKindFor(BatteryManager.BATTERY_STATUS_DISCHARGING))
        assertEquals(SessionKind.DISCHARGING, batterySessionKindFor(BatteryManager.BATTERY_STATUS_NOT_CHARGING))
        assertEquals(SessionKind.DISCHARGING, batterySessionKindFor(BatteryManager.BATTERY_STATUS_UNKNOWN))
    }

    @Test fun activeChargingUsesCurrentShortTailOverOlderLongSession() {
        val rows = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 20, 18000, 32),
            BatteryStatsItem(160, "app", BatteryManager.BATTERY_STATUS_CHARGING, 45, 18000, 33),
            BatteryStatsItem(220, "app", BatteryManager.BATTERY_STATUS_DISCHARGING, 44, -2000, 31),
            BatteryStatsItem(280, "app", BatteryManager.BATTERY_STATUS_CHARGING, 44, 10000, 32),
            BatteryStatsItem(340, "app", BatteryManager.BATTERY_STATUS_CHARGING, 47, 14000, 33)
        )
        val summary = BatteryStatsRecordAnalysis(rows).analyzeActiveCharging(now = 360L)
        assertEquals(ActiveChargingSummary(chargedPercentage = 3, duration = 60L, averagePower = 12000), summary)
    }

    @Test fun activeChargingIncludesFullRowsInContiguousTail() {
        val rows = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 98, 6000, 32),
            BatteryStatsItem(160, "app", BatteryManager.BATTERY_STATUS_CHARGING, 99, 4000, 32),
            BatteryStatsItem(220, "app", BatteryManager.BATTERY_STATUS_FULL, 100, 2000, 31),
            BatteryStatsItem(280, "app", BatteryManager.BATTERY_STATUS_FULL, 100, 0, 30)
        )
        val summary = BatteryStatsRecordAnalysis(rows).analyzeActiveCharging(now = 300L)
        assertEquals(ActiveChargingSummary(chargedPercentage = 2, duration = 180L, averagePower = 4000), summary)
    }

    @Test fun activeChargingHonorsExactGapAndNegativeIntervalBoundaries() {
        val exactGapRows = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 40, 10000, 32),
            BatteryStatsItem(100 + HISTORY_GAP_SECONDS, "app", BatteryManager.BATTERY_STATUS_CHARGING, 45, 14000, 33)
        )
        val exactGapSummary = BatteryStatsRecordAnalysis(exactGapRows)
            .analyzeActiveCharging(now = 100 + HISTORY_GAP_SECONDS)
        assertEquals(
            ActiveChargingSummary(chargedPercentage = 5, duration = HISTORY_GAP_SECONDS, averagePower = 12000),
            exactGapSummary
        )

        val exceededGapRows = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 30, 20000, 33),
            BatteryStatsItem(160, "app", BatteryManager.BATTERY_STATUS_CHARGING, 50, 20000, 34),
            BatteryStatsItem(160 + HISTORY_GAP_SECONDS + 1, "app", BatteryManager.BATTERY_STATUS_CHARGING, 52, 8000, 31),
            BatteryStatsItem(160 + HISTORY_GAP_SECONDS + 61, "app", BatteryManager.BATTERY_STATUS_CHARGING, 55, 10000, 32)
        )
        val exceededGapSummary = BatteryStatsRecordAnalysis(exceededGapRows)
            .analyzeActiveCharging(now = 160 + HISTORY_GAP_SECONDS + 61)
        assertEquals(
            ActiveChargingSummary(chargedPercentage = 3, duration = 60L, averagePower = 9000),
            exceededGapSummary
        )

        val negativeIntervalRows = listOf(
            BatteryStatsItem(300, "app", BatteryManager.BATTERY_STATUS_CHARGING, 40, 20000, 32),
            BatteryStatsItem(250, "app", BatteryManager.BATTERY_STATUS_CHARGING, 42, 10000, 32),
            BatteryStatsItem(280, "app", BatteryManager.BATTERY_STATUS_CHARGING, 44, 12000, 32)
        )
        val negativeIntervalSummary = BatteryStatsRecordAnalysis(negativeIntervalRows)
            .analyzeActiveCharging(now = 290L)
        assertEquals(
            ActiveChargingSummary(chargedPercentage = 2, duration = 30L, averagePower = 11000),
            negativeIntervalSummary
        )
    }

    @Test fun activeChargingRejectsStaleFutureEmptyAndDischargingTails() {
        assertNull(BatteryStatsRecordAnalysis(emptyList()).analyzeActiveCharging(now = 500L))

        val dischargingTail = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 50, 12000, 32),
            BatteryStatsItem(160, "app", BatteryManager.BATTERY_STATUS_DISCHARGING, 49, -1500, 31)
        )
        assertNull(BatteryStatsRecordAnalysis(dischargingTail).analyzeActiveCharging(now = 165L))

        val chargingTail = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 50, 12000, 32),
            BatteryStatsItem(160, "app", BatteryManager.BATTERY_STATUS_CHARGING, 52, 14000, 32)
        )
        assertNotNull(
            BatteryStatsRecordAnalysis(chargingTail).analyzeActiveCharging(now = 160L + HISTORY_GAP_SECONDS)
        )
        assertNull(
            BatteryStatsRecordAnalysis(chargingTail).analyzeActiveCharging(now = 160L + HISTORY_GAP_SECONDS + 1)
        )
        assertNull(BatteryStatsRecordAnalysis(chargingTail).analyzeActiveCharging(now = 159L))
    }

    @Test fun activeChargingExcludesDisconnectEventAndCaptureBoundary() {
        val laggingDisconnectLatest = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 50, 12000, 32, powerConnected = 1, powerEvent = 1),
            BatteryStatsItem(120, "app", BatteryManager.BATTERY_STATUS_CHARGING, 51, 12000, 32, powerConnected = 0, powerEvent = 2)
        )
        assertNull(BatteryStatsRecordAnalysis(laggingDisconnectLatest).analyzeActiveCharging(now = 125L))

        val disconnectSplitsPriorSession = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 30, 18000, 32, powerConnected = 1, powerEvent = 1),
            BatteryStatsItem(120, "app", BatteryManager.BATTERY_STATUS_CHARGING, 35, 18000, 32, powerConnected = 0, powerEvent = 2),
            BatteryStatsItem(140, "app", BatteryManager.BATTERY_STATUS_CHARGING, 35, 10000, 32, powerConnected = 1, powerEvent = 1),
            BatteryStatsItem(180, "app", BatteryManager.BATTERY_STATUS_CHARGING, 37, 14000, 32, powerConnected = 1, powerEvent = 0)
        )
        assertEquals(
            ActiveChargingSummary(chargedPercentage = 2, duration = 40L, averagePower = 12000),
            BatteryStatsRecordAnalysis(disconnectSplitsPriorSession).analyzeActiveCharging(now = 190L)
        )

        val captureIdBoundary = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 30, 18000, 32, captureId = 1L),
            BatteryStatsItem(120, "app", BatteryManager.BATTERY_STATUS_CHARGING, 35, 10000, 32, captureId = 2L),
            BatteryStatsItem(150, "app", BatteryManager.BATTERY_STATUS_CHARGING, 38, 14000, 32, captureId = 2L)
        )
        assertEquals(
            ActiveChargingSummary(chargedPercentage = 3, duration = 30L, averagePower = 12000),
            BatteryStatsRecordAnalysis(captureIdBoundary).analyzeActiveCharging(now = 160L)
        )
    }

    @Test fun activeChargingHandlesZeroOrNegativePowerAndLevelDrop() {
        val nonPositivePower = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 60, 0, 31),
            BatteryStatsItem(160, "app", BatteryManager.BATTERY_STATUS_CHARGING, 61, -500, 31)
        )
        assertEquals(
            ActiveChargingSummary(chargedPercentage = 1, duration = 60L, averagePower = 0),
            BatteryStatsRecordAnalysis(nonPositivePower).analyzeActiveCharging(now = 170L)
        )

        val levelDropWhileCharging = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_CHARGING, 60, 5000, 35),
            BatteryStatsItem(160, "app", BatteryManager.BATTERY_STATUS_CHARGING, 58, 7000, 36)
        )
        assertEquals(
            ActiveChargingSummary(chargedPercentage = 0, duration = 60L, averagePower = 6000),
            BatteryStatsRecordAnalysis(levelDropWhileCharging).analyzeActiveCharging(now = 170L)
        )
    }

    @Test fun activeChargingHandlesSingleSampleTail() {
        val rows = listOf(
            BatteryStatsItem(100, "app", BatteryManager.BATTERY_STATUS_DISCHARGING, 60, -1500, 30),
            BatteryStatsItem(110, "app", BatteryManager.BATTERY_STATUS_CHARGING, 60, 15000, 31)
        )
        assertEquals(
            ActiveChargingSummary(chargedPercentage = 0, duration = 0L, averagePower = 15000),
            BatteryStatsRecordAnalysis(rows).analyzeActiveCharging(now = 120L)
        )
    }

    @Test fun analyzeChargingPrefersFreshActiveShortTailOverOlderLongSession() {
        val now = GetTimeStamp()
        val olderLongSession = (0..12).map { i ->
            BatteryStatsItem(now - 2000L + i * 10L, "app", BatteryManager.BATTERY_STATUS_CHARGING, 20 + i, 18000, 33)
        }
        val dischargeGap = listOf(
            BatteryStatsItem(now - 500L, "app", BatteryManager.BATTERY_STATUS_DISCHARGING, 32, -2000, 30)
        )
        val freshActiveShortTail = (0..11).map { i ->
            BatteryStatsItem(now - 22L + i * 2L, "app", BatteryManager.BATTERY_STATUS_CHARGING, 32 + (i / 4), 10000, 31)
        }
        val report = BatteryStatsRecordAnalysis(olderLongSession + dischargeGap + freshActiveShortTail)
            .analyzeCharging()
        assertEquals(2, report.chargingStats.percentageDifference)
        assertEquals(22L, report.chargingStats.duration)
        assertEquals(10000, report.chargingStats.averagePower)
    }

    @Test fun analyzeChargingFallsBackToOlderLongSessionWhenTailIsStale() {
        val now = GetTimeStamp()
        val olderLongSession = (0..12).map { i ->
            BatteryStatsItem(now - 2000L + i * 10L, "app", BatteryManager.BATTERY_STATUS_CHARGING, 20 + i, 18000, 33)
        }
        val dischargeGap = listOf(
            BatteryStatsItem(now - 1000L, "app", BatteryManager.BATTERY_STATUS_DISCHARGING, 32, -2000, 30)
        )
        val staleShortTail = (0..11).map { i ->
            BatteryStatsItem(now - 500L + i * 2L, "app", BatteryManager.BATTERY_STATUS_CHARGING, 32 + (i / 4), 10000, 31)
        }
        val report = BatteryStatsRecordAnalysis(olderLongSession + dischargeGap + staleShortTail)
            .analyzeCharging()
        assertEquals(12, report.chargingStats.percentageDifference)
        assertEquals(120L, report.chargingStats.duration)
        assertEquals(18000, report.chargingStats.averagePower)
    }
}
