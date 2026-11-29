package cumulus.battery.stats.utils

import org.junit.Assert.*
import org.junit.Test
import java.util.TimeZone

class HistoryChartTest {
    private fun row(
        t: Long,
        connected: Int = 0,
        event: Int = 0,
        status: Int = if (connected == 1) 2 else 3,
        percentage: Int = 50,
        power: Int = if (connected == 1) 5000 else -2000,
        network: Int = 1,
        capture: Long = 1,
        pluggedType: Int = 0
    ) = BatteryStatsItem(t, "app", status, percentage, power, 30, network, connected, event, capture, pluggedType)

    private fun snapshot(vararg rows: BatteryStatsItem, now: Long = 1000) =
        HistorySnapshot.build(rows.toList(), now)

    private fun sampleSpan(
        from: Long,
        to: Long,
        network: Int = 1,
        connected: Int = 0,
        capture: Long = 1,
        percentage: Int = 80,
        step: Long = 60L
    ): List<HistorySample> = buildList {
        var t = from
        while (t < to) {
            add(HistorySample.from(row(t, connected = connected, percentage = percentage, network = network, capture = capture)))
            t += step
        }
        add(HistorySample.from(row(to, connected = connected, percentage = percentage, network = network, capture = capture)))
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
        val base = chart.baseLayout
        assertEquals(listOf(HistoryNetwork.CELLULAR, HistoryNetwork.OFFLINE), base.networks)
        assertEquals(
            listOf(listOf(100L, 102L)),
            base.selectedSegments.map { segment -> segment.samples.map { it.timestamp } }
        )
        assertEquals(listOf(500L, 700L), base.isolatedPoints.map { it.sample.timestamp })
        assertEquals(listOf(100L), base.endpoints.map { it.sample.timestamp })
        assertTrue(chart.contextRuns.flatten().any { it.networkType == 1 })
    }

    @Test fun chargingRemainsContinuousWhenNetworkChanges() {
        val data = snapshot(
            row(100, 1, 1, network = 1),
            row(102, 1, percentage = 51, network = 2),
            row(104, 0, 2, percentage = 52, network = 0)
        )
        val chart = data.chart(data.sessions.single())
        assertEquals(
            listOf(100L, 102L, 104L),
            chart.baseLayout.selectedSegments.single().samples.map { it.timestamp }
        )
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
        val trend = data.chart(session).baseLayout.selectedSegments.single().samples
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

    @Test fun chartLayoutBridgesSameCaptureDozeGapsUnderThresholdAndLeavesWideOrRestartGapsSplit() {
        assertEquals(120L, HISTORY_GAP_SECONDS)
        val samples = sampleSpan(0L, 1000L, network = 1, capture = 1, percentage = 90) +
            sampleSpan(1600L, 3000L, network = 1, capture = 1, percentage = 87) +
            sampleSpan(4400L, 6000L, network = 1, capture = 1, percentage = 83) +
            sampleSpan(6200L, 32400L, network = 1, capture = 2, percentage = 80)
        val contextRuns = chartRuns(samples, splitNetwork = false)
        val chart = HistoryChart(0L, 32400L, contextRuns, samples)
        assertEquals(4, chart.selectedRuns.size)

        val visual = chart.layout(plotWidthDp = 300f)
        assertEquals(3, visual.selectedSegments.size)
        assertEquals(3, visual.contextRuns.size)
        assertEquals(0L, visual.selectedSegments[0].samples.first().timestamp)
        assertEquals(3000L, visual.selectedSegments[0].samples.last().timestamp)
        assertTrue(visual.selectedSegments[0].samples.any { it.timestamp == 1000L })
        assertTrue(visual.selectedSegments[0].samples.any { it.timestamp == 1600L })
        assertEquals(4400L, visual.selectedSegments[1].samples.first().timestamp)
        assertEquals(6000L, visual.selectedSegments[1].samples.last().timestamp)
        assertEquals(6200L, visual.selectedSegments[2].samples.first().timestamp)
        assertEquals(32400L, visual.selectedSegments[2].samples.last().timestamp)
        assertEquals(0L, visual.contextRuns[0].first().timestamp)
        assertEquals(3000L, visual.contextRuns[0].last().timestamp)
        assertTrue(visual.isolatedPoints.isEmpty())
    }

    @Test fun chartLayoutAbsorbsTransientMicroBlipsIntoSurroundingNetwork() {
        val transientOnly = sampleSpan(0L, 10000L, network = 1, percentage = 95) +
            HistorySample.from(row(10002L, network = 0, percentage = 80)) +
            HistorySample.from(row(10010L, network = 2, percentage = 80)) +
            sampleSpan(10012L, 12000L, network = 1, percentage = 78) +
            HistorySample.from(row(12600L, network = 0, percentage = 77)) +
            sampleSpan(12602L, 32400L, network = 1, percentage = 40)
        val visual = HistoryChart(0L, 32400L, emptyList(), transientOnly)
            .layout(plotWidthDp = 300f)
        assertEquals(listOf(HistoryNetwork.WLAN), visual.networks)
        assertEquals(1, visual.selectedSegments.size)
        assertEquals(HistoryNetwork.WLAN, visual.selectedSegments.single().network)
        assertTrue(visual.isolatedPoints.isEmpty())
    }

    @Test fun chartLayoutKeepsVisibleHandoversAndIsolatedPoints() {
        val selected = sampleSpan(0L, 10000L, network = 1, percentage = 95) +
            HistorySample.from(row(10002L, network = 0, percentage = 80)) +
            HistorySample.from(row(10010L, network = 2, percentage = 80)) +
            sampleSpan(10012L, 12000L, network = 1, percentage = 78) +
            HistorySample.from(row(12600L, network = 0, percentage = 77)) +
            sampleSpan(12602L, 15000L, network = 1, percentage = 74) +
            sampleSpan(15002L, 15270L, network = 0, percentage = 73) +
            sampleSpan(15272L, 25000L, network = 1, percentage = 55) +
            HistorySample.from(row(27000L, network = 2, percentage = 52)) +
            sampleSpan(29000L, 32400L, network = 1, percentage = 40)
        val chart = HistoryChart(0L, 32400L, emptyList(), selected)
        val visual = chart.layout(plotWidthDp = 300f)

        assertEquals(
            listOf(HistoryNetwork.WLAN, HistoryNetwork.CELLULAR, HistoryNetwork.OFFLINE),
            visual.networks
        )
        assertEquals(
            listOf(ChartMarker(HistoryNetwork.CELLULAR, selected.first { it.timestamp == 27000L })),
            visual.isolatedPoints
        )
        assertEquals(
            listOf(HistoryNetwork.WLAN, HistoryNetwork.OFFLINE, HistoryNetwork.WLAN, HistoryNetwork.WLAN),
            visual.selectedSegments.map { it.network }
        )
        assertEquals(0L, visual.selectedSegments[0].samples.first().timestamp)
        assertEquals(15002L, visual.selectedSegments[0].samples.last().timestamp)
        assertEquals(15002L, visual.selectedSegments[1].samples.first().timestamp)
        assertEquals(15272L, visual.selectedSegments[1].samples.last().timestamp)
        assertEquals(15272L, visual.selectedSegments[2].samples.first().timestamp)
        assertEquals(25000L, visual.selectedSegments[2].samples.last().timestamp)
        assertEquals(29000L, visual.selectedSegments[3].samples.first().timestamp)
        assertEquals(32400L, visual.selectedSegments[3].samples.last().timestamp)
    }

    @Test fun chartLayoutBridgedSwitchTouchesAtTargetEdgeWithoutHairlineGap() {
        val selected = sampleSpan(0L, 10000L, network = 1, percentage = 90) +
            sampleSpan(10500L, 32400L, network = 0, percentage = 50)
        val chart = HistoryChart(0L, 32400L, emptyList(), selected)
        val visual = chart.layout(plotWidthDp = 300f)

        assertEquals(2, visual.selectedSegments.size)
        assertEquals(HistoryNetwork.WLAN, visual.selectedSegments[0].network)
        assertEquals(HistoryNetwork.OFFLINE, visual.selectedSegments[1].network)
        assertEquals(10500L, visual.selectedSegments[0].samples.last().timestamp)
        assertEquals(HistoryNetwork.OFFLINE.code, visual.selectedSegments[0].samples.last().networkType)
        assertEquals(10500L, visual.selectedSegments[1].samples.first().timestamp)
        assertEquals(listOf(HistoryNetwork.WLAN, HistoryNetwork.OFFLINE), visual.networks)
    }

    @Test fun chartLayoutAbsorbedBoundaryEndpointAdoptsSurvivingNetwork() {
        val dischargingBoundarySamples = listOf(HistorySample.from(row(0L, network = 2, percentage = 90))) +
            sampleSpan(10L, 32390L, network = 1, percentage = 70) +
            listOf(
                HistorySample.from(row(32395L, network = 0, percentage = 40)),
                HistorySample.from(row(32400L, network = 0, percentage = 40))
            )
        val dischargingChart = HistoryChart(0L, 32400L, emptyList(), dischargingBoundarySamples)
        val dischargingVisual = dischargingChart.layout(plotWidthDp = 300f)
        assertEquals(1, dischargingVisual.selectedSegments.size)
        assertEquals(HistoryNetwork.WLAN, dischargingVisual.selectedSegments.single().network)
        assertEquals(listOf(HistoryNetwork.WLAN), dischargingVisual.networks)
        assertEquals(listOf(0L, 32400L), dischargingVisual.endpoints.map { it.sample.timestamp })
        assertTrue(dischargingVisual.endpoints.all { it.network == HistoryNetwork.WLAN })
        assertEquals(HistoryNetwork.CELLULAR.code, dischargingVisual.endpoints.first().sample.networkType)
        assertEquals(HistoryNetwork.OFFLINE.code, dischargingVisual.endpoints.last().sample.networkType)
    }

    @Test fun chartLayoutChargingBridgesWithoutSplitting() {
        val chargingSamples = sampleSpan(0L, 9960L, network = 1, connected = 1, percentage = 20) +
            HistorySample.from(row(10000L, connected = 1, network = 2, percentage = 50)) +
            sampleSpan(10500L, 32400L, network = 0, connected = 1, percentage = 80)
        val chargingChart = HistoryChart(
            start = 0L,
            end = 32400L,
            contextRuns = emptyList(),
            selected = chargingSamples,
            splitNetwork = false
        )
        assertEquals(2, chargingChart.selectedRuns.size)
        val chargingVisual = chargingChart.layout(plotWidthDp = 300f)
        assertEquals(1, chargingVisual.selectedSegments.size)
        assertEquals(0L, chargingVisual.selectedSegments.single().samples.first().timestamp)
        assertEquals(32400L, chargingVisual.selectedSegments.single().samples.last().timestamp)
        assertTrue(chargingVisual.selectedSegments.single().samples.any { it.timestamp == 10000L })
        assertTrue(chargingVisual.selectedSegments.single().samples.any { it.timestamp == 10500L })
    }

    @Test fun chartLayoutReturnsBaselineWhenPlotWidthNonPositiveOrDomainEmpty() {
        val samples = sampleSpan(0L, 1000L, network = 1, percentage = 90) +
            sampleSpan(1500L, 3000L, network = 2, percentage = 80)
        val chart = HistoryChart(0L, 3000L, chartRuns(samples, splitNetwork = false), samples)
        for (width in listOf(0f, -10f, Float.NaN)) {
            val fallback = chart.layout(plotWidthDp = width)
            assertSame(chart.baseLayout, fallback)
            assertEquals(chart.baseLayout, fallback)
        }

        val single = listOf(HistorySample.from(row(100L, network = 2, percentage = 75)))
        val zeroDomain = HistoryChart(100L, 100L, emptyList(), single)
        val zeroFallback = zeroDomain.layout(plotWidthDp = 300f)
        assertSame(zeroDomain.baseLayout, zeroFallback)
        assertEquals(listOf(ChartMarker(HistoryNetwork.CELLULAR, single.single())), zeroFallback.isolatedPoints)
        assertEquals(listOf(HistoryNetwork.CELLULAR), zeroFallback.networks)
    }

    @Test fun chartLayoutSmoothsHighFrequencyOscillatingNetworksInFastPass() {
        val flapping = (0 until 5000).map { index ->
            val network = if (index % 2 == 0) HistoryNetwork.WLAN.code else HistoryNetwork.CELLULAR.code
            HistorySample.from(row(index * 2L, network = network, percentage = 90 - index / 200))
        }
        val tail = sampleSpan(10000L, 32400L, network = HistoryNetwork.OFFLINE.code, percentage = 40)
        val samples = flapping + tail
        val chart = HistoryChart(0L, 32400L, emptyList(), samples)
        assertEquals(5001, chart.selectedRuns.size)

        val startNanos = System.nanoTime()
        val visual = chart.layout(plotWidthDp = 300f)
        val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L

        assertTrue("expected fast O(B log B + N) layout for 5,001 runs, took ${elapsedMs}ms", elapsedMs < 2000L)
        assertTrue(visual.selectedSegments.size in 2..100)
        assertTrue(visual.isolatedPoints.isEmpty())
        for (index in visual.selectedSegments.indices) {
            val segment = visual.selectedSegments[index]
            val startTs = segment.samples.first().timestamp
            val endTs = segment.samples.last().timestamp
            val widthDp = (chart.x(endTs) - chart.x(startTs)) * 300f
            assertTrue("segment $index width $widthDp dp below min blip", widthDp >= HISTORY_CHART_MIN_BLIP_DP)
            if (index > 0) {
                val prev = visual.selectedSegments[index - 1]
                assertNotEquals(prev.network, segment.network)
                assertEquals(prev.samples.last().timestamp, startTs)
            }
        }
        assertEquals(0L, visual.selectedSegments.first().samples.first().timestamp)
        assertEquals(HistoryNetwork.OFFLINE, visual.selectedSegments.last().network)
        assertTrue(visual.selectedSegments.last().samples.first().timestamp in 9890L..10000L)
        assertEquals(32400L, visual.selectedSegments.last().samples.last().timestamp)
        assertEquals(listOf(0L, 32400L), visual.endpoints.map { it.sample.timestamp })

        val burst = (0 until 5000).map { index ->
            val network = if (index % 2 == 0) HistoryNetwork.WLAN.code else HistoryNetwork.CELLULAR.code
            HistorySample.from(row(index.toLong(), network = network, percentage = 90))
        }
        val stableTail = sampleSpan(5000L, 2_000_000L, network = HistoryNetwork.WLAN.code, percentage = 40, step = 120L)
        val burstChart = HistoryChart(0L, 2_000_000L, emptyList(), burst + stableTail)
        assertEquals(5001, burstChart.selectedRuns.size)
        val burstVisual = burstChart.layout(plotWidthDp = 300f)
        assertEquals(1, burstVisual.selectedSegments.size)
        assertEquals(HistoryNetwork.WLAN, burstVisual.selectedSegments.single().network)
        assertEquals(0L, burstVisual.selectedSegments.single().samples.first().timestamp)
        assertEquals(2_000_000L, burstVisual.selectedSegments.single().samples.last().timestamp)
    }
}
