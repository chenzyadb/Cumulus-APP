package cumulus.battery.stats.utils

import org.junit.Assert.*
import org.junit.Test
import java.util.TimeZone

class BatteryHistoryTest {
    private fun row(t: Long, connected: Int = 0, event: Int = 0, status: Int = if (connected == 1) 2 else 3,
        percentage: Int = 50, power: Int = if (connected == 1) 5000 else -2000,
        network: Int = 1, capture: Long = 1) =
        BatteryStatsItem(t, "app", status, percentage, power, 30, network, connected, event, capture)
    private fun snapshot(vararg rows: BatteryStatsItem, now: Long = 1000) = HistorySnapshot.build(rows.toList(), now)
    private fun complete() = listOf(row(100, event = 2), row(102, percentage = 49), row(104, 1, 1))

    @Test fun currentCandidateNeverAppears() {
        assertTrue(snapshot(row(100, event = 2), row(102)).sessions.isEmpty())
    }
    @Test fun statusOnlyLegacyDataCannotProvePowerEvents() {
        assertTrue(snapshot(BatteryStatsItem(100, "app", 3, 50, -2000, 30),
            BatteryStatsItem(102, "app", 2, 50, 5000, 30)).sessions.isEmpty())
    }
    @Test fun initialSnapshotIsNotAnEvent() {
        assertTrue(snapshot(row(100), row(102, 1, 1)).sessions.isEmpty())
    }
    @Test fun actualEventsCompletePrecedingPhysicalPowerSession() {
        val session = HistorySnapshot.build(complete(), 1000).sessions.single()
        assertEquals(SessionKind.DISCHARGING, session.ref.kind)
        assertEquals(4L, session.duration)
        assertEquals(listOf(100L, 102L), session.samples.map { it.timestamp })
        assertEquals(104L, session.endpoint.timestamp)
    }
    @Test fun endpointPowerAndAppDoNotEnterPreviousStatistics() {
        val rows = (0..11).map { row(100L + it * 2, event = if (it == 0) 2 else 0) } +
            row(124, 1, 1, power = 999999).copy(packageName = "next.app")
        val data = HistorySnapshot.build(rows, 1000)
        val report = data.analysis(data.sessions.single()).analyzePowerConsumption(5000)
        assertFalse(report.appStats.containsKey("next.app"))
        assertEquals(2000, report.screenOn.averagePower)
        assertEquals(24L, report.screenOn.duration)
    }
    @Test fun chargingSummaryIncludesEventEndLevelAndTimeWithoutOppositePower() {
        val rows = (0..11).map { row(100L + it * 2, 1, if (it == 0) 1 else 0, percentage = 10 + it,
                power = if (it == 11) 17000 else 5000).copy(batteryTemperature = if (it == 11) 90 else 30) } +
            row(124, 0, 2, percentage = 22, power = -999999)
        val data = HistorySnapshot.build(rows, 1000)
        val report = data.analysis(data.sessions.single()).analyzeCharging().chargingStats
        assertEquals(24L, report.duration)
        assertEquals(12, report.percentageDifference)
        assertEquals(6000, report.averagePower)
        assertEquals(35, report.averageTemperature)
    }
    @Test fun fullAndNotChargingDoNotEndPhysicalCharging() {
        val data = snapshot(row(100, 1, 1), row(102, 1, status = 5), row(104, 1, status = 4), row(106, 0, 2))
        assertEquals(1, data.sessions.size)
        assertEquals(SessionKind.CHARGING, data.sessions.single().ref.kind)
        assertEquals(6L, data.sessions.single().duration)
    }
    @Test fun longGapDoesNotFabricateCompletion() {
        assertTrue(snapshot(row(100, event = 2), row(500)).sessions.isEmpty())
    }
    @Test fun sameCaptureGapCanFinishOnlyAtActualEventAndChartBreaks() {
        val data = snapshot(row(100, event = 2), row(102), row(500), row(502, 1, 1))
        val session = data.sessions.single()
        assertEquals(402L, session.duration)
        assertEquals(2, data.chart(session).selectedRuns.size)
        assertEquals(4L, data.analysis(session).analyzePowerConsumption(5000).screenOn.duration)
    }
    @Test fun unknownPhysicalStateInvalidatesCandidate() {
        assertTrue(snapshot(row(100, event = 2), row(102, -1), row(104), row(106, 1, 1)).sessions.isEmpty())
    }
    @Test fun unknownChargeStatusDoesNotReplacePhysicalEvidence() {
        assertEquals(1, snapshot(row(100, event = 2), row(102, status = 1), row(104, 1, 1)).sessions.size)
    }
    @Test fun unobservedStateChangeCannotFinishCandidate() {
        assertTrue(snapshot(row(100, event = 2), row(102, 1), row(104, 1, 1)).sessions.isEmpty())
    }
    @Test fun restartEvenOnSamePowerInvalidatesCandidate() {
        assertTrue(snapshot(row(100, event = 2), row(102, capture = 2), row(104, 1, 1, capture = 2)).sessions.isEmpty())
    }
    @Test fun restartOnOppositePowerDoesNotFabricateCompletion() {
        assertTrue(snapshot(row(100, event = 2), row(102, 1, capture = 2), row(104, 0, 2, capture = 2)).sessions.isEmpty())
    }
    @Test fun eventAfterRestartCanStartNewCompleteSession() {
        val data = snapshot(row(100, event = 2), row(102, 1, 1, capture = 2), row(104, 0, 2, capture = 2))
        assertEquals(1, data.sessions.size)
        assertEquals(102L, data.sessions.single().ref.firstTimestamp)
    }
    @Test fun sevenDayRetentionCannotInventStart() {
        val now = HISTORY_WINDOW_SECONDS + 101
        assertTrue(snapshot(row(100, event = 2), row(102), row(104, 1, 1), now = now).sessions.isEmpty())
    }
    @Test fun mutationDeletionExpiryAndEndpointChangeRejectIdentity() {
        val rows = complete()
        val ref = HistorySnapshot.build(rows, 1000).sessions.single().ref
        assertNull(HistorySnapshot.build(rows.map { if (it.timestamp == 102L) it.copy(networkType = 2) else it }, 1000).resolve(ref))
        assertNull(HistorySnapshot.build(rows.drop(1), 1000).resolve(ref))
        assertNull(HistorySnapshot.build(rows, HISTORY_WINDOW_SECONDS + 101).resolve(ref))
        assertNull(HistorySnapshot.build(rows.dropLast(1) + rows.last().copy(powerEvent = 0), 1000).resolve(ref))
        assertNull(HistorySnapshot.build(rows.dropLast(1) + rows.last().copy(batteryPercentage = 49), 1000).resolve(ref))
    }
    @Test fun futureSamplesCannotChangeCompletedSelectionOrHealth() {
        val rows = complete().map { if (it.powerEvent == 1) it.copy(batteryPercentage = 10) else it }
        val before = HistorySnapshot.build(rows, 1000)
        val future = (0..110).map { row(200L + it * 2, 1, percentage = 10 + it * 80 / 110, power = 20000) }
        val after = HistorySnapshot.build(rows + future, 1000)
        val selected = after.resolve(before.sessions.single().ref)!!
        assertEquals(0, after.analysis(selected).analyzeCharging().batteryHealth.sampleSize)
        assertTrue(BatteryStatsRecordAnalysis(rows + future).analyzeCharging().batteryHealth.sampleSize > 0)
    }
    @Test fun networkSwitchesSurviveLongChartSimplification() {
        val rows = (0..2000).map { row(100L + it * 2, event = if (it == 0) 2 else 0,
            network = if (it == 1001) 2 else 1) } + row(4102, 1, 1)
        val data = HistorySnapshot.build(rows, 5000)
        val chart = data.chart(data.sessions.single())
        assertEquals(listOf(1, 2, 1), chart.selectedRuns.map { it.first().networkType })
        assertTrue(chart.selectedRuns.flatten().any { it.timestamp == 2102L })
        assertTrue(chart.selectedRuns.flatten().size < rows.size)
    }
    @Test fun listHidesOnlySubminuteSessionsWithEqualEndpointLevels() {
        for (duration in listOf(59L, 60L)) {
            for (endLevel in listOf(49, 50)) {
                val data = snapshot(row(100, event = 2), row(100 + duration, 1, 1, percentage = endLevel))
                val session = data.sessions.single()
                assertEquals(duration >= 60 || endLevel != 50, session.visibleInHistory)
                assertEquals(session, data.resolve(session.ref))
            }
        }
    }

    @Test fun onlyOneReportedTransportCanIdentifyUnderlyingNetwork() {
        assertEquals(HistoryNetwork.WLAN, HistoryNetwork.fromTransports(wifi = true, cellular = false))
        assertEquals(HistoryNetwork.CELLULAR, HistoryNetwork.fromTransports(wifi = false, cellular = true))
        assertEquals(HistoryNetwork.UNKNOWN, HistoryNetwork.fromTransports(wifi = true, cellular = true))
        assertEquals(HistoryNetwork.UNKNOWN, HistoryNetwork.fromTransports(wifi = false, cellular = false))
        assertEquals(HistoryNetwork.UNKNOWN, HistoryNetwork.fromTransports(wifi = true, cellular = false, other = true))
    }

    @Test fun dischargeLegendUsesSelectedSegmentsAndIsolatedPointsWithoutContext() {
        val data = snapshot(
            row(50, network = 1),
            row(100, event = 2, network = 2),
            row(102, network = 2),
            row(500, network = 99),
            row(700, 1, 1, network = 1),
            row(702, 1, network = 1)
        )
        val chart = data.chart(data.sessions.single())
        assertEquals(listOf(HistoryNetwork.CELLULAR, HistoryNetwork.UNKNOWN), chart.networks)
        assertEquals(listOf(listOf(100L, 102L)), chart.selectedSegments.map { run -> run.map { it.timestamp } })
        assertEquals(listOf(500L, 700L), chart.isolatedPoints.map { it.timestamp })
        assertEquals(listOf(100L), chart.endpoints.map { it.timestamp })
        assertTrue(chart.contextRuns.flatten().any { it.networkType == 1 })
    }

    @Test fun chargingRemainsContinuousWhenNetworkChanges() {
        val data = snapshot(row(100, 1, 1, network = 1), row(102, 1, percentage = 51, network = 2), row(104, 0, 2, percentage = 52, network = 0))
        val chart = data.chart(data.sessions.single())
        assertEquals(listOf(100L, 102L, 104L), chart.selectedSegments.single().map { it.timestamp })
    }

    @Test fun trendUsesOneRepresentativeForAnInteriorRepeatedLevel() {
        val data = snapshot(
            row(100, event = 2, percentage = 52),
            row(102, percentage = 52),
            row(104, percentage = 51),
            row(106, percentage = 51),
            row(108, percentage = 51),
            row(110, percentage = 50),
            row(112, 1, 1, percentage = 50)
        )
        val session = data.sessions.single()
        val trend = data.chart(session).selectedSegments.single()
        assertEquals(listOf(100L, 106L, 112L), trend.map { it.timestamp })
        assertEquals(listOf(52, 51, 50), trend.map { it.percentage })
        assertEquals(6, session.samples.size)
    }

    @Test fun chartDoesNotBridgeShortRestart() {
        val runs = chartRuns(listOf(HistorySample.from(row(100)), HistorySample.from(row(102, capture = 2))))
        assertEquals(2, runs.size)
    }
    @Test fun singlePointDomainUsesOneTickWithoutInventedTime() {
        val chart = HistoryChart(100, 100, emptyList(), listOf(HistorySample.from(row(100))))
        assertEquals(0.5f, chart.x(100), 0.0001f)
        assertEquals(listOf(100L), historyTickTimes(chart.start, chart.end))
    }
    @Test fun subminuteTicksUseDistinctActualSeconds() {
        assertEquals(listOf(100L, 112L, 125L), historyTickTimes(100, 125))
        val labels = historyTickTimes(100, 125).map { historyTime(it, true, TimeZone.getTimeZone("UTC"), "HH:mm:ss") }
        assertEquals(3, labels.distinct().size)
        assertEquals(listOf(100L, 101L), historyTickTimes(100, 101))
    }
    @Test fun dateRangeIncludesBothDatesOnlyAcrossDays() {
        val label = { t: Long, p: String -> historyTime(t, true, TimeZone.getTimeZone("UTC"), p) }
        assertEquals("1月1日 20:20~21:30", historyRange(20 * 3600 + 20 * 60, 21 * 3600 + 30 * 60, label))
        assertEquals("1月1日 23:59~1月2日 00:01", historyRange(86340, 86460, label))
    }
    @Test fun legacyWallClockLabelsAvoidSecondOffset() {
        assertEquals("1970-01-01 00:00", historyTime(0, true, TimeZone.getTimeZone("Asia/Shanghai"), "yyyy-MM-dd HH:mm"))
        assertEquals("1970-01-02 01:00", historyTime(17 * 3600, false, TimeZone.getTimeZone("Asia/Shanghai"), "yyyy-MM-dd HH:mm"))
    }
    @Test fun inputMutationCannotChangeSnapshot() {
        val rows = complete()
        val data = HistorySnapshot.build(rows, 1000)
        rows.first().batteryPercentage = 1
        assertEquals(50, data.sessions.single().samples.first().percentage)
    }
    @Test fun zeroAppDenominatorIsUnavailable() {
        assertNull(appUsedPercentage(BatteryStatsReport(duration = 20, averagePower = 2000), ScreenPowerStats()))
        assertEquals(5.0, appUsedPercentage(BatteryStatsReport(duration = 10, averagePower = 2000), ScreenPowerStats(20, 10, 2000))!!, 0.0001)
    }
    @Test fun emptySnapshotHasNoSessions() { assertTrue(snapshot().sessions.isEmpty()) }
}
