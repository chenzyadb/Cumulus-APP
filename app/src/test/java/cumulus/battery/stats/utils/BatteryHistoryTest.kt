package cumulus.battery.stats.utils

import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class BatteryHistoryTest {
    private fun row(t: Long, connected: Int = 0, event: Int = 0, status: Int = if (connected == 1) 2 else 3,
        percentage: Int = 50, power: Int = if (connected == 1) 5000 else -2000,
        network: Int = 1, capture: Long = 1, pluggedType: Int = 0) =
        BatteryStatsItem(t, "app", status, percentage, power, 30, network, connected, event, capture, pluggedType)
    private fun snapshot(vararg rows: BatteryStatsItem, now: Long = 1000) = HistorySnapshot.build(rows.toList(), now)
    private fun complete() = listOf(row(100, event = 2), row(102, percentage = 49), row(104, 1, 1))
    private fun BatteryStatsItem.recorded(id: Long, elapsedMs: Long) =
        copy(sampleId = id, elapsedRealtimeMs = elapsedMs)

    @Test fun pruningRequiresAgreementBetweenObservedWallAndElapsedTime() {
        val latest = BatteryStatsItem(timestamp = 1000, elapsedRealtimeMs = 2_000_000)
        assertTrue(allowsHistoryPruning(latest, 1010, 2_010_000))
        assertFalse(allowsHistoryPruning(latest, 10_000, 2_010_000))
        assertFalse(allowsHistoryPruning(latest, 105, 2_010_000))
        assertFalse(allowsHistoryPruning(latest, 1010, 1000))
        assertTrue(allowsHistoryPruning(latest.copy(bootCount = 1), 1010, 1000, bootCount = 2))
        assertFalse(allowsHistoryPruning(latest.copy(bootCount = 1), 900, 1000, bootCount = 2))
    }

    @Test fun wallClockRollbackKeepsBoundaryOrderDurationAndActualChartDates() {
        val open = row(6600, 1, 1, percentage = 32).recorded(1, 1000)
        val middle = row(4800, 1, percentage = 36).recorded(2, 901000)
        val close = row(4801, 0, 2, percentage = 38).recorded(3, 1801000)
        val data = snapshot(close, open, middle, now = 4805)
        val session = data.sessions.single()
        assertEquals(6600L, session.ref.firstTimestamp)
        assertEquals(4801L, session.ref.lastTimestamp)
        assertEquals(1800L, session.duration)
        val chart = data.chart(session)
        assertEquals(1800L, chart.durationSeconds)
        assertEquals(listOf(6600L, 4800L, 4801L), chart.tickTimes().map(chart::wallTimeAt))
        assertEquals(0.5f, chart.x(901000), 0.001f)
    }

    @Test fun sameSecondBoundariesHaveSeparateIdentitiesAndTombstones() {
        val rows = (0L..4L).map { i ->
            val connected = if (i % 2L == 0L) 1 else 0
            row(100, connected, if (connected == 1) 1 else 2).recorded(i + 1, 3000 + i * 100)
        }
        val snapshot = HistorySnapshot.build(rows, 101)
        assertEquals(4, snapshot.sessions.size)
        val charging = snapshot.sessions.filter { it.ref.kind == SessionKind.CHARGING }
        assertNotEquals(charging.first().ref, charging.last().ref)
        for (session in charging) {
            assertEquals(session, snapshot.resolve(session.ref))
            assertEquals(1, snapshot.chart(session).baseLayout.selectedSegments.size)
        }
        val hidden = charging.first().ref
        val filtered = HistorySnapshot.build(rows, 101, setOf(hidden.toDeletedKey()))
        assertNull(filtered.resolve(hidden))
        assertEquals(charging.last(), filtered.resolve(charging.last().ref))
    }

    @Test fun nearbyStickySamplesOnEitherSideDoNotEraseConfirmedBoundaries() {
        val data = snapshot(
            row(100, 1, 1).recorded(1, 1000),
            row(102, 0).recorded(2, 3000),
            row(104, 1).recorded(3, 5000),
            row(159, 0).recorded(4, 60000),
            row(160, 0, 2).recorded(5, 61000)
        )
        val session = data.sessions.single()
        assertEquals(listOf(1L, 3L), session.samples.map { it.sampleId })
        assertEquals(5L, session.endpoint.sampleId)
    }

    @Test fun ambiguousReversalAndNewCaptureStillCannotFabricateSessions() {
        val open = row(100, 1, 1).recorded(1, 1000)
        val established = row(103, 1).recorded(2, 4000)
        val reversal = row(110, 0).recorded(3, 11000)
        val close = row(160, 0, 2).recorded(5, 61000)
        assertTrue(snapshot(open, established, reversal, close).sessions.isEmpty())
        val resumed = row(112, 1).recorded(4, 13000)
        assertTrue(snapshot(open, established, reversal, resumed, close).sessions.isEmpty())
        assertTrue(snapshot(open, established, close.copy(captureId = 2)).sessions.isEmpty())
        assertTrue(snapshot(open, established, close.copy(batteryPercentage = -1)).sessions.isEmpty())
    }

    @Test fun migratedRowsPreserveLegacyRefsAndDeletionKeysAlongsideUtcRows() {
        val legacy = complete()
        val legacySnapshot = HistorySnapshot.build(legacy, 1000)
        val legacyRef = legacySnapshot.sessions.single().ref
        val migrated = legacy.mapIndexed { i, item -> item.copy(sampleId = i.toLong() + 1) }
        val current = listOf(
            row(99, 1, 1, capture = 2).recorded(4, 3000),
            row(101, 0, 2, capture = 2).recorded(5, 5000)
        )
        val snapshot = HistorySnapshot.build(migrated + current, 102, legacyNow = 1000)
        assertEquals(2, snapshot.sessions.size)
        assertFalse(snapshot.resolve(legacyRef)!!.usesUtcTime)
        val deleted = HistorySnapshot.build(migrated + current, 102, setOf(legacyRef.toDeletedKey()), legacyNow = 1000)
        assertEquals(true, deleted.sessions.single().usesUtcTime)
    }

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
        assertEquals(5545, report.averagePower)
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
        assertNull(HistorySnapshot.build(rows.map { if (it.timestamp == 102L) it.copy(pluggedType = 4) else it }, 1000).resolve(ref))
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
    @Test fun shortZeroChangeOnlyMatchesEqualLevelUnderTenMinutes() {
        for (duration in listOf(599L, 600L)) {
            for (endLevel in listOf(49, 50)) {
                val data = snapshot(row(100, event = 2), row(100 + duration, 1, 1, percentage = endLevel))
                val summary = data.sessions.single().summary
                assertEquals(duration < 600L && endLevel == 50, summary.isShortZeroChange)
                assertEquals(data.sessions.single(), data.resolve(summary.ref))
            }
        }
    }

    @Test fun visibleHistorySessionsFiltersShortZeroChangeSessions() {
        val data = snapshot(
            row(100, connected = 0, event = 2, percentage = 80),
            row(400, connected = 1, event = 1, percentage = 80),
            row(1100, connected = 0, event = 2, percentage = 80),
            row(1500, connected = 1, event = 1, percentage = 79),
            now = 2000
        )
        val unfiltered = HistoryData(data).sessions
        assertEquals(3, unfiltered.size)
        assertEquals(
            listOf(1100L, 400L),
            visibleHistorySessions(unfiltered, HistoryFilterSpec(tier = HistoryFilterTier.STANDARD)).map { it.ref.firstTimestamp }
        )
        assertEquals(
            listOf(1100L, 400L, 100L),
            visibleHistorySessions(unfiltered, HistoryFilterSpec(tier = HistoryFilterTier.OFF)).map { it.ref.firstTimestamp }
        )
    }

    @Test fun historySessionGroupsFiltersAndCountsShortZeroChangeSessions() {
        val data = snapshot(
            row(100, connected = 0, event = 2, percentage = 80),
            row(400, connected = 1, event = 1, percentage = 80),
            row(1100, connected = 0, event = 2, percentage = 80),
            row(1500, connected = 1, event = 1, percentage = 79),
            now = 2000
        )
        val unfiltered = HistoryData(data).sessions
        assertEquals(3, unfiltered.size)

        val filtered = historySessionGroups(unfiltered, HistoryFilterSpec(tier = HistoryFilterTier.STANDARD)) { "day-$it" }
        assertEquals(1, filtered.hiddenCount)
        assertEquals(listOf(1100L, 400L), filtered.groups.values.flatten().map { it.ref.firstTimestamp })

        val shownAll = historySessionGroups(unfiltered, HistoryFilterSpec(tier = HistoryFilterTier.OFF)) { "day-$it" }
        assertEquals(0, shownAll.hiddenCount)
        assertEquals(listOf(1100L, 400L, 100L), shownAll.groups.values.flatten().map { it.ref.firstTimestamp })
    }

    @Test fun chargeSourceFromSamplesClassifiesLegacyConnectLagWiredAndDischarging() {
        val sample = { plugged: Int -> HistorySample.from(row(100, connected = 1, pluggedType = plugged)) }
        assertEquals(ChargeSource.UNKNOWN, chargeSourceFromSamples(SessionKind.CHARGING, listOf(sample(0), sample(0))))
        assertEquals(ChargeSource.WIRELESS, chargeSourceFromSamples(SessionKind.CHARGING, listOf(sample(0), sample(4), sample(4))))
        assertEquals(ChargeSource.WIRED, chargeSourceFromSamples(SessionKind.CHARGING, listOf(sample(1), sample(1))))
        assertEquals(ChargeSource.WIRELESS, chargeSourceFromSamples(SessionKind.CHARGING, listOf(sample(1), sample(4))))
        assertEquals(ChargeSource.UNKNOWN, chargeSourceFromSamples(SessionKind.DISCHARGING, listOf(sample(4), sample(4))))
    }

    @Test fun filterSpecAppliesTiersAndWirelessChargingToggle() {
        fun makeSummary(
            kind: SessionKind,
            start: Long,
            duration: Long,
            firstPct: Int,
            lastPct: Int,
            source: ChargeSource = ChargeSource.WIRED
        ): HistorySessionSummary {
            val ref = SessionRef(
                kind = kind,
                firstTimestamp = start,
                lastTimestamp = start + duration,
                sampleCount = 2,
                digest = "d-$start",
                previousDigest = "p-$start",
                followingDigest = "f-$start",
                start = SessionBoundary.STATE_CHANGE,
                end = SessionBoundary.STATE_CHANGE
            )
            return HistorySessionSummary(ref, firstPct, lastPct, source)
        }

        val longTrickleZero = makeSummary(SessionKind.CHARGING, 100, 51 * 60L, 100, 100, ChargeSource.WIRED)
        val fastCharge = makeSummary(SessionKind.CHARGING, 200, 4 * 60L, 51, 61, ChargeSource.WIRED)
        val tinyCharge1 = makeSummary(SessionKind.CHARGING, 300, 6 * 60L, 66, 68, ChargeSource.WIRED)
        val tinyCharge2 = makeSummary(SessionKind.CHARGING, 400, 12 * 60L, 65, 69, ChargeSource.WIRED)
        val tinyDischarge = makeSummary(SessionKind.DISCHARGING, 500, 51 * 60L, 67, 63, ChargeSource.UNKNOWN)
        val overnightStandby = makeSummary(SessionKind.DISCHARGING, 600, 3 * 3600L, 80, 77, ChargeSource.UNKNOWN)
        val wirelessCharge = makeSummary(SessionKind.CHARGING, 700, 30 * 60L, 40, 70, ChargeSource.WIRELESS)
        val legacyCharge = makeSummary(SessionKind.CHARGING, 800, 30 * 60L, 40, 70, ChargeSource.UNKNOWN)
        val discharging = makeSummary(SessionKind.DISCHARGING, 900, 30 * 60L, 80, 60, ChargeSource.UNKNOWN)

        val off = HistoryFilterSpec(HistoryFilterTier.OFF, showWirelessCharging = true)
        assertFalse(off.isFilteringActive)

        val standard = HistoryFilterSpec(HistoryFilterTier.STANDARD, showWirelessCharging = true)
        assertTrue(standard.isFilteringActive)
        assertTrue(standard.matches(longTrickleZero))
        assertTrue(standard.matches(fastCharge))
        assertTrue(standard.matches(tinyCharge1))
        assertTrue(standard.matches(tinyCharge2))
        assertTrue(standard.matches(tinyDischarge))
        assertTrue(standard.matches(overnightStandby))

        val extended = HistoryFilterSpec(HistoryFilterTier.EXTENDED, showWirelessCharging = true)
        assertTrue(extended.isFilteringActive)
        assertFalse(extended.matches(longTrickleZero))
        assertTrue(extended.matches(fastCharge))
        assertFalse(extended.matches(tinyCharge1))
        assertFalse(extended.matches(tinyCharge2))
        assertFalse(extended.matches(tinyDischarge))
        assertTrue(extended.matches(overnightStandby))

        val hideWirelessOff = HistoryFilterSpec(HistoryFilterTier.OFF, showWirelessCharging = false)
        assertTrue(hideWirelessOff.isFilteringActive)
        assertFalse(hideWirelessOff.matches(wirelessCharge))
        assertTrue(hideWirelessOff.matches(legacyCharge))
        assertTrue(hideWirelessOff.matches(discharging))
        assertTrue(hideWirelessOff.matches(longTrickleZero))
    }

    @Test fun filterTierFromStorageFallsBackToLegacyPreference() {
        assertEquals(HistoryFilterTier.OFF, HistoryFilterTier.fromStorage("off", legacyEnabled = true))
        assertEquals(HistoryFilterTier.STANDARD, HistoryFilterTier.fromStorage("standard", legacyEnabled = false))
        assertEquals(HistoryFilterTier.EXTENDED, HistoryFilterTier.fromStorage("extended", legacyEnabled = false))
        assertEquals(HistoryFilterTier.STANDARD, HistoryFilterTier.fromStorage(null, legacyEnabled = true))
        assertEquals(HistoryFilterTier.OFF, HistoryFilterTier.fromStorage(null, legacyEnabled = false))
    }

    @Test fun tombstoneDeletesMiddleSessionWithoutMutatingAdjacentSessionsOrChartContext() {
        val rows = listOf(
            row(100, connected = 0, event = 2, percentage = 90),
            row(160, connected = 0, percentage = 85),
            row(200, connected = 1, event = 1, percentage = 80, pluggedType = 4),
            row(260, connected = 1, percentage = 85, pluggedType = 4),
            row(300, connected = 0, event = 2, percentage = 90),
            row(360, connected = 0, percentage = 88),
            row(400, connected = 1, event = 1, percentage = 85, pluggedType = 1)
        )
        val full = HistorySnapshot.build(rows, now = 500)
        assertEquals(3, full.sessions.size)
        val prevBefore = full.sessions[0]
        val middle = full.sessions[1]
        val nextBefore = full.sessions[2]
        assertEquals(ChargeSource.WIRELESS, middle.summary.chargeSource)

        val after = HistorySnapshot.build(rows, now = 500, deletedSessions = setOf(middle.ref.toDeletedKey()))
        assertEquals(2, after.sessions.size)
        assertNull(after.resolve(middle.ref))

        val prevAfter = after.resolve(prevBefore.ref)!!
        val nextAfter = after.resolve(nextBefore.ref)!!
        assertEquals(prevBefore.ref.digest, prevAfter.ref.digest)
        assertEquals(prevBefore.samples, prevAfter.samples)
        assertEquals(prevBefore.endpoint, prevAfter.endpoint)
        assertEquals(nextBefore.ref.digest, nextAfter.ref.digest)
        assertEquals(nextBefore.samples, nextAfter.samples)
        assertEquals(nextBefore.endpoint, nextAfter.endpoint)

        val prevChartBefore = full.chart(prevBefore)
        val prevChartAfter = after.chart(prevAfter)
        assertEquals(prevChartBefore.contextRuns, prevChartAfter.contextRuns)
        assertEquals(prevChartBefore.selectedRuns, prevChartAfter.selectedRuns)

        val nextChartBefore = full.chart(nextBefore)
        val nextChartAfter = after.chart(nextAfter)
        assertEquals(nextChartBefore.contextRuns, nextChartAfter.contextRuns)
        assertEquals(nextChartBefore.selectedRuns, nextChartAfter.selectedRuns)
    }

    @Test fun selectionModeHandlesLifecycleBatchPruneAndDeletingLocks() {
        val k1 = DeletedSessionKey(SessionKind.CHARGING, 100, 200, "a")
        val k2 = DeletedSessionKey(SessionKind.DISCHARGING, 200, 300, "b")
        val k3 = DeletedSessionKey(SessionKind.CHARGING, 300, 400, "c")

        val idle: HistorySelectionMode = HistorySelectionMode.Idle
        assertFalse(idle.isActive)
        assertSame(idle, idle.toggle(k1))
        assertSame(idle, idle.toggleBatch(listOf(k1)))
        assertSame(idle, idle.requestDelete())
        assertSame(idle, idle.dismissDelete())
        assertNull(idle.beginDelete())
        assertSame(idle, idle.failDelete())
        assertSame(idle, idle.pruneToVisible(setOf(k1)))

        val entered = idle.enter(k1) as HistorySelectionMode.Editing
        assertTrue(entered.isActive)
        assertEquals(setOf(k1), entered.selectedKeys)
        assertNull(entered.beginDelete())

        val toggled = entered.toggle(k2) as HistorySelectionMode.Editing
        assertEquals(setOf(k1, k2), toggled.selectedKeys)
        assertEquals(setOf(k2), (toggled.toggle(k1) as HistorySelectionMode.Editing).selectedKeys)

        val batchAll = entered.toggleBatch(listOf(k1, k2)) as HistorySelectionMode.Editing
        assertEquals(setOf(k1, k2), batchAll.selectedKeys)
        val batchNone = batchAll.toggleBatch(listOf(k1, k2)) as HistorySelectionMode.Editing
        assertEquals(emptySet<DeletedSessionKey>(), batchNone.selectedKeys)
        assertSame(batchNone, batchNone.toggleBatch(emptyList()))
        assertSame(batchNone, batchNone.requestDelete())
        assertNull(batchNone.beginDelete())

        val allSelected = entered.toggleBatch(listOf(k1, k2, k3)) as HistorySelectionMode.Editing
        assertEquals(setOf(k1, k2, k3), allSelected.selectedKeys)

        val confirming = allSelected.requestDelete() as HistorySelectionMode.Confirming
        assertEquals(allSelected.selectedKeys, confirming.selectedKeys)
        assertSame(confirming, confirming.toggle(k1))
        assertSame(confirming, confirming.toggleBatch(listOf(k1, k2)))
        assertEquals(allSelected, confirming.dismissDelete())
        assertEquals(allSelected, confirming.exit())
        assertNull(confirming.dismissDelete().beginDelete())

        val prunedWithConfirm = confirming.pruneToVisible(setOf(k1, k3)) as HistorySelectionMode.Confirming
        assertEquals(setOf(k1, k3), prunedWithConfirm.selectedKeys)
        val prunedEmpty = confirming.pruneToVisible(emptySet()) as HistorySelectionMode.Editing
        assertTrue(prunedEmpty.selectedKeys.isEmpty())
        assertNull(prunedEmpty.beginDelete())

        val deleting = checkNotNull(confirming.beginDelete())
        assertEquals(confirming.selectedKeys, deleting.selectedKeys)
        assertSame(deleting, deleting.exit())
        assertSame(deleting, deleting.enter(k2))
        assertSame(deleting, deleting.toggle(k1))
        assertSame(deleting, deleting.toggleBatch(listOf(k1, k2)))
        assertSame(deleting, deleting.requestDelete())
        assertSame(deleting, deleting.dismissDelete())
        assertNull(deleting.beginDelete())
        assertSame(deleting, deleting.pruneToVisible(emptySet()))

        val recovered = deleting.failDelete() as HistorySelectionMode.Editing
        assertEquals(setOf(k1, k2, k3), recovered.selectedKeys)

        val exited = recovered.exit()
        assertEquals(HistorySelectionMode.Idle, exited)
        assertFalse(exited.isActive)
    }

    @Test fun historySessionTitleFormatsAllDeltaDirections() {
        assertEquals("充入 25%", historySessionTitle(SessionKind.CHARGING, 20, 45))
        assertEquals("回落 3%", historySessionTitle(SessionKind.CHARGING, 45, 42))
        assertEquals("充电 0%", historySessionTitle(SessionKind.CHARGING, 50, 50))
        assertEquals("使用 18%", historySessionTitle(SessionKind.DISCHARGING, 80, 62))
        assertEquals("回升 2%", historySessionTitle(SessionKind.DISCHARGING, 60, 62))
        assertEquals("放电 0%", historySessionTitle(SessionKind.DISCHARGING, 60, 60))
    }

    @Test fun historySessionHeadlineFormatsAllDeltaDirections() {
        assertEquals("充入了25%的电量", historySessionHeadline(SessionKind.CHARGING, 20, 45))
        assertEquals("电量回落了3%", historySessionHeadline(SessionKind.CHARGING, 45, 42))
        assertEquals("充入了0%的电量", historySessionHeadline(SessionKind.CHARGING, 50, 50))
        assertEquals("使用了18%的电量", historySessionHeadline(SessionKind.DISCHARGING, 80, 62))
        assertEquals("电量回升了2%", historySessionHeadline(SessionKind.DISCHARGING, 60, 62))
        assertEquals("使用了0%的电量", historySessionHeadline(SessionKind.DISCHARGING, 60, 60))
    }

    private fun utcSeconds(year: Int, month: Int, day: Int, hour: Int = 0, minute: Int = 0): Long =
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(year, month - 1, day, hour, minute, 0)
        }.timeInMillis / 1000

    @Test fun historyDayHeadingFormatsRelativeDatesAndTimeZones() {
        val shanghai = TimeZone.getTimeZone("Asia/Shanghai")
        val utc = TimeZone.getTimeZone("UTC")
        val jan1NoonUtc = utcSeconds(2026, 1, 1, 12, 0)
        val dec31LateUtc = utcSeconds(2025, 12, 31, 23, 0)
        val dec30NoonUtc = utcSeconds(2025, 12, 30, 12, 0)
        val nov15NoonUtc = utcSeconds(2025, 11, 15, 12, 0)
        val mar5NoonUtc = utcSeconds(2026, 3, 5, 12, 0)
        val feb10NoonUtc = utcSeconds(2026, 2, 10, 12, 0)

        assertEquals("今天", historyDayHeading(jan1NoonUtc - 3600, jan1NoonUtc, true, shanghai))
        assertEquals("昨天", historyDayHeading(dec31LateUtc, jan1NoonUtc, true, shanghai))
        assertEquals("今天", historyDayHeading(dec31LateUtc, jan1NoonUtc, false, shanghai))
        assertEquals("2025年12月30日", historyDayHeading(dec30NoonUtc, jan1NoonUtc, true, utc))
        assertEquals("2025年11月15日", historyDayHeading(nov15NoonUtc, jan1NoonUtc, true, utc))
        assertEquals("2月10日", historyDayHeading(feb10NoonUtc, mar5NoonUtc, true, utc))
    }

    @Test fun historyDisplayDayChangesAtMidnightInBothTimestampEncodings() {
        val utc = TimeZone.getTimeZone("UTC")
        val shanghai = TimeZone.getTimeZone("Asia/Shanghai")
        val localMidnight = 1_767_225_600L
        val shanghaiMidnight = localMidnight - 8 * 3600L

        assertTrue(isSameHistoryDay(localMidnight - 60, localMidnight - 1, true, shanghai))
        assertFalse(isSameHistoryDay(localMidnight - 1, localMidnight, true, shanghai))
        assertFalse(isSameHistoryDay(shanghaiMidnight - 1, shanghaiMidnight, false, shanghai))
        assertTrue(isSameHistoryDay(shanghaiMidnight - 1, shanghaiMidnight, false, utc))
    }

    @Test fun historySessionTimeRangeFormatsSameNextAndMultiDaySpans() {
        val shanghai = TimeZone.getTimeZone("Asia/Shanghai")
        val utc = TimeZone.getTimeZone("UTC")
        assertEquals(
            "20:20 ~ 21:30",
            historySessionTimeRange(utcSeconds(2026, 1, 1, 20, 20), utcSeconds(2026, 1, 1, 21, 30), true, utc)
        )

        val startNext = utcSeconds(2026, 1, 1, 23, 50)
        val endNext = utcSeconds(2026, 1, 2, 1, 15)
        assertEquals("23:50 ~ 次日 01:15", historySessionTimeRange(startNext, endNext, true, shanghai))
        assertEquals("07:50 ~ 09:15", historySessionTimeRange(startNext, endNext, false, shanghai))

        assertEquals(
            "1月1日 10:00 ~ 1月3日 14:20",
            historySessionTimeRange(utcSeconds(2026, 1, 1, 10, 0), utcSeconds(2026, 1, 3, 14, 20), true, utc)
        )
    }

    @Test fun networkClassifyTightensToThreeStatesAndPreservesOnlineFallback() {
        assertEquals(
            HistoryNetwork.OFFLINE,
            HistoryNetwork.classify(hasInternet = false, wifi = true, cellular = false, other = false)
        )
        assertEquals(
            HistoryNetwork.OFFLINE,
            HistoryNetwork.classify(
                hasInternet = false,
                wifi = false,
                cellular = false,
                other = true,
                previousOnline = HistoryNetwork.CELLULAR
            )
        )
        assertEquals(
            HistoryNetwork.OFFLINE,
            HistoryNetwork.classify(hasInternet = true, wifi = false, cellular = false, other = false)
        )
        assertEquals(
            HistoryNetwork.WLAN,
            HistoryNetwork.classify(hasInternet = true, wifi = true, cellular = false, other = false)
        )
        assertEquals(
            HistoryNetwork.WLAN,
            HistoryNetwork.classify(hasInternet = true, wifi = true, cellular = true, other = false)
        )
        assertEquals(
            HistoryNetwork.CELLULAR,
            HistoryNetwork.classify(hasInternet = true, wifi = false, cellular = true, other = false)
        )
        assertEquals(
            HistoryNetwork.CELLULAR,
            HistoryNetwork.classify(hasInternet = true, wifi = false, cellular = true, other = true)
        )
        assertEquals(
            HistoryNetwork.WLAN,
            HistoryNetwork.classify(hasInternet = true, wifi = false, cellular = false, other = true)
        )
        assertEquals(
            HistoryNetwork.WLAN,
            HistoryNetwork.classify(
                hasInternet = true,
                wifi = false,
                cellular = false,
                other = true,
                previousOnline = HistoryNetwork.OFFLINE
            )
        )
        assertEquals(
            HistoryNetwork.WLAN,
            HistoryNetwork.classify(
                hasInternet = true,
                wifi = false,
                cellular = false,
                other = true,
                previousOnline = HistoryNetwork.WLAN
            )
        )
        assertEquals(
            HistoryNetwork.CELLULAR,
            HistoryNetwork.classify(
                hasInternet = true,
                wifi = false,
                cellular = false,
                other = true,
                previousOnline = HistoryNetwork.CELLULAR
            )
        )
        assertEquals(HistoryNetwork.WLAN, HistoryNetwork.fromCode(1))
        assertEquals(HistoryNetwork.CELLULAR, HistoryNetwork.fromCode(2))
        assertEquals(HistoryNetwork.OFFLINE, HistoryNetwork.fromCode(0))
        assertEquals(HistoryNetwork.OFFLINE, HistoryNetwork.fromCode(99))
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
