package cumulus.battery.stats.utils

import org.junit.Assert.*
import org.junit.Test
import java.util.TimeZone

class BatteryHistoryTest {
    private fun row(t: Long, status: Int = 3, percentage: Int = 50, power: Int = -2000) =
        BatteryStatsItem(t, "app", status, percentage, power, 30)
    private fun snapshot(vararg rows: BatteryStatsItem, now: Long = 1000) = HistorySnapshot.build(rows.toList(), now)

    @Test fun fullContinuesChargingButDoesNotBecomeDischargePower() {
        val rows = (0..11).map { row(100L + it * 2, if (it < 6) 2 else 5, 95 + (it / 2).coerceAtMost(5), if (it < 6) 5000 else -2000) }
        val data = HistorySnapshot.build(rows, 1000)
        assertEquals(1, data.sessions.size)
        assertEquals(SessionKind.CHARGING, data.sessions.single().ref.kind)
        assertEquals(2500, data.analysis(data.sessions.single()).analyzeCharging().chargingStats.averagePower)
    }
    @Test fun gapThresholdMatchesConservativeTwelveMissedIdleSamples() {
        assertEquals(1, snapshot(row(100), row(220)).sessions.size)
        val sessions = snapshot(row(100), row(221)).sessions
        assertEquals(2, sessions.size)
        assertEquals(SessionBoundary.GAP, sessions.first().ref.end)
        assertTrue(sessions.last().incomplete)
    }
    @Test fun unknownSeparatesAndDoesNotInventSession() {
        val data = snapshot(row(100), row(116), row(118, 1), row(120, 2))
        assertEquals(2, data.sessions.size)
        assertEquals(SessionBoundary.UNKNOWN, data.sessions.first().ref.end)
        assertEquals(2, data.chart(data.sessions.first()).contextRuns.size)
    }
    @Test fun explicitSevenDayWindowMarksFirstRunIncomplete() {
        val now = HISTORY_WINDOW_SECONDS + 100
        val data = snapshot(row(99), row(100), row(102), row(now + 1), now = now)
        assertEquals(listOf(100L, 102L), data.sessions.single().samples.map { it.timestamp })
        assertEquals(SessionBoundary.RETENTION, data.sessions.single().ref.start)
    }
    @Test fun oldShortChargingIsSelectedWithoutTenPercentFallback() {
        val data = snapshot(row(100, 2, 10, 5000), row(102, 2, 11, 5000), row(104),
            row(106, 2, 20, 5000), row(108, 2, 90, 5000))
        val selected = data.resolve(data.sessions.first().ref)!!
        assertEquals(11, selected.samples.last().percentage)
        assertEquals(0L, data.analysis(selected).analyzeCharging().chargingStats.duration)
        assertEquals(2, selected.ref.sampleCount)
    }
    @Test fun appendedSamplesPreserveFrozenOngoingPrefix() {
        val ref = snapshot(row(100), row(102)).sessions.single().ref
        val resolved = snapshot(row(100), row(102), row(104)).resolve(ref)!!
        assertEquals(102L, resolved.ref.lastTimestamp)
        assertEquals(2, resolved.samples.size)
    }
    @Test fun sameSecondReplacementRejectsIdentity() {
        val ref = snapshot(row(100), row(102)).sessions.single().ref
        assertNull(snapshot(row(100), row(102, percentage = 49)).resolve(ref))
    }
    @Test fun deletionAndExpiryRejectIdentity() {
        val ref = snapshot(row(100), row(102)).sessions.single().ref
        assertNull(snapshot(row(102)).resolve(ref))
        assertNull(snapshot(row(100), row(102), now = HISTORY_WINDOW_SECONDS + 103).resolve(ref))
        assertNull(snapshot().resolve(ref))
    }
    @Test fun previousBoundaryReplacementRejectsIdentity() {
        val ref = snapshot(row(98, 2), row(100), row(102)).sessions.last().ref
        assertNull(snapshot(row(98, 1), row(100), row(102)).resolve(ref))
    }
    @Test fun completedBoundaryReplacementRejectsIdentity() {
        val ref = snapshot(row(100), row(102), row(104, 2)).sessions.first().ref
        assertNull(snapshot(row(100), row(102), row(104, 1)).resolve(ref))
    }
    @Test fun healthCannotSeeFutureCharging() {
        val selectedRows = listOf(row(100), row(102, percentage = 49))
        val future = (0..110).map { row(200L + it * 2, 2, 10 + it * 80 / 110, 20000) }
        val before = HistorySnapshot.build(selectedRows, 1000)
        val after = HistorySnapshot.build(selectedRows + future, 1000)
        val selected = after.resolve(before.sessions.single().ref)!!
        val report = after.analysis(selected).analyzeCharging()
        assertEquals(0, report.batteryHealth.sampleSize)
        assertTrue(BatteryStatsRecordAnalysis(selectedRows + future).analyzeCharging().batteryHealth.sampleSize > 0)
    }
    @Test fun healthDoesNotJoinAcrossMissingSamples() {
        val rows = (0..110).map { row(100L + it * 2 + if (it > 55) 200 else 0, 2, 10 + it * 80 / 110, 20000) }
        assertEquals(0, BatteryStatsRecordAnalysis(rows).analyzeCharging().batteryHealth.sampleSize)
    }
    @Test fun singlePointHasStableChartDomain() {
        val data = snapshot(row(100))
        val chart = data.chart(data.sessions.single())
        assertEquals(0.5f, chart.x(100), 0.0001f)
        assertEquals(1, chart.selected.size)
    }
    @Test fun contextAndSelectionUseSameRelativeLongTimeAxis() {
        val base = 1900000000L
        val data = snapshot(row(base), row(base + 2, 2), row(base + 10, 2), row(base + 12), now = base + 20)
        val chart = data.chart(data.sessions[1])
        assertEquals(1f / 6, chart.x(base + 2), 0.0001f)
        assertEquals(5f / 6, chart.x(base + 10), 0.0001f)
    }
    @Test fun zeroAppDenominatorIsUnavailable() {
        assertNull(appUsedPercentage(BatteryStatsReport(duration = 20, averagePower = 2000), ScreenPowerStats()))
        assertEquals(5.0, appUsedPercentage(BatteryStatsReport(duration = 10, averagePower = 2000), ScreenPowerStats(20, 10, 2000))!!, 0.0001)
    }
    @Test fun legacyWallClockLabelsAvoidSecondOffset() {
        val shanghai = TimeZone.getTimeZone("Asia/Shanghai")
        assertEquals("1970-01-01 00:00", historyTime(0, true, shanghai, "yyyy-MM-dd HH:mm"))
        assertEquals("1970-01-01 00:00", historyTime(0, true, TimeZone.getTimeZone("UTC"), "yyyy-MM-dd HH:mm"))
    }
    @Test fun oldEpochEncodingUsesActualZoneAndCrossesMidnight() {
        assertEquals("1970-01-02 01:00", historyTime(17 * 3600, false, TimeZone.getTimeZone("Asia/Shanghai"), "yyyy-MM-dd HH:mm"))
        assertEquals("1970-01-01 17:00", historyTime(17 * 3600, false, TimeZone.getTimeZone("UTC"), "yyyy-MM-dd HH:mm"))
    }
    @Test fun inputMutationCannotChangeSnapshot() {
        val row = row(100)
        val data = snapshot(row)
        row.batteryPercentage = 1
        assertEquals(50, data.sessions.single().samples.single().percentage)
    }
    @Test fun emptySnapshotHasNoSessions() { assertTrue(snapshot().sessions.isEmpty()) }
}
