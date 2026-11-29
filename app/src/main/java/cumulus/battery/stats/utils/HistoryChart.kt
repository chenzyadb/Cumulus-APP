package cumulus.battery.stats.utils

import java.util.PriorityQueue

const val HISTORY_CHART_MAX_GAP_DP = 12f
const val HISTORY_CHART_MIN_BLIP_DP = 1f

data class ChartSegment(val network: HistoryNetwork, val samples: List<HistorySample>)
data class ChartMarker(val network: HistoryNetwork, val sample: HistorySample)

data class HistoryVisualChart(
    val contextRuns: List<List<HistorySample>>,
    val selectedSegments: List<ChartSegment>,
    val isolatedPoints: List<ChartMarker>,
    val endpoints: List<ChartMarker>,
    val networks: List<HistoryNetwork>
)

private class ChainNode(
    val network: HistoryNetwork,
    var startRun: Int,
    var endRun: Int,
    var firstTs: Long,
    var lastTs: Long,
    var prev: Int,
    var next: Int,
    var alive: Boolean = true,
    var version: Int = 0
)

private data class HeapEntry(val nodeIndex: Int, val width: Float, val version: Int)

class HistoryChart(
    val start: Long,
    val end: Long,
    val contextRuns: List<List<HistorySample>>,
    selected: List<HistorySample>,
    selectedRuns: List<List<HistorySample>>? = null,
    val splitNetwork: Boolean = true
) {
    private val selectedFirst = selected.firstOrNull()
    private val selectedLast = selected.lastOrNull()
    val selectedRuns: List<List<HistorySample>> =
        selectedRuns ?: chartRuns(selected, splitNetwork = splitNetwork)

    val baseLayout: HistoryVisualChart =
        partitionRuns(this.selectedRuns).let { (segments, isolated) ->
            buildVisualChart(contextRuns, segments, isolated)
        }

    fun x(timestamp: Long): Float = if (start == end) 0.5f
        else ((timestamp - start).toDouble() / (end - start)).toFloat()

    fun layout(
        plotWidthDp: Float,
        maxBridgeGapDp: Float = HISTORY_CHART_MAX_GAP_DP,
        minNetworkBlipDp: Float = HISTORY_CHART_MIN_BLIP_DP
    ): HistoryVisualChart {
        if (plotWidthDp <= 0f || !plotWidthDp.isFinite() || start >= end) {
            return baseLayout
        }
        val bridgeLimitDp = maxBridgeGapDp.coerceAtLeast(0f)
        val blipLimitDp = minNetworkBlipDp.coerceAtLeast(0f)
        val widthFor = { firstTs: Long, lastTs: Long ->
            if (lastTs <= firstTs) 0f else (x(lastTs) - x(firstTs)) * plotWidthDp
        }

        val shapedContext = bridgeRunsByGap(contextRuns, bridgeLimitDp, widthFor)
        val (segments, isolated) = if (!splitNetwork) {
            partitionRuns(bridgeRunsByGap(selectedRuns, bridgeLimitDp, widthFor))
        } else {
            shapeDischargingRuns(selectedRuns, bridgeLimitDp, blipLimitDp, widthFor)
        }
        return buildVisualChart(shapedContext, segments, isolated)
    }

    private fun buildVisualChart(
        contextRuns: List<List<HistorySample>>,
        segments: List<ChartSegment>,
        isolated: List<ChartMarker>
    ): HistoryVisualChart {
        val endpoints = listOfNotNull(selectedFirst?.timestamp, selectedLast?.timestamp)
            .distinct()
            .mapNotNull { timestamp ->
                segments.firstNotNullOfOrNull { segment ->
                    when (timestamp) {
                        segment.samples.first().timestamp -> ChartMarker(segment.network, segment.samples.first())
                        segment.samples.last().timestamp -> ChartMarker(segment.network, segment.samples.last())
                        else -> null
                    }
                }
            }
        val networks = HistoryNetwork.entries.filter { network ->
            segments.any { it.network == network } || isolated.any { it.network == network }
        }
        return HistoryVisualChart(contextRuns, segments, isolated, endpoints, networks)
    }
}

private fun addSegmentOrMarker(
    network: HistoryNetwork,
    points: List<HistorySample>,
    segments: MutableList<ChartSegment>,
    isolated: MutableList<ChartMarker>
) {
    if (points.first().timestamp < points.last().timestamp) {
        segments.add(ChartSegment(network, points))
    } else {
        isolated.add(ChartMarker(network, points.last()))
    }
}

private fun partitionRuns(runs: List<List<HistorySample>>): Pair<List<ChartSegment>, List<ChartMarker>> {
    val segments = mutableListOf<ChartSegment>()
    val isolated = mutableListOf<ChartMarker>()
    for (run in runs) {
        if (run.isEmpty()) continue
        addSegmentOrMarker(HistoryNetwork.fromCode(run.first().networkType), run, segments, isolated)
    }
    return segments to isolated
}

private fun groupIntoChains(
    runs: List<List<HistorySample>>,
    bridgeLimitDp: Float,
    widthFor: (Long, Long) -> Float
): List<List<List<HistorySample>>> {
    val nonEmpty = runs.filter { it.isNotEmpty() }
    if (nonEmpty.isEmpty()) return emptyList()
    val chains = mutableListOf(mutableListOf(nonEmpty.first()))
    for (index in 1 until nonEmpty.size) {
        val next = nonEmpty[index]
        val prevLast = chains.last().last().last()
        val nextFirst = next.first()
        val sameChain = prevLast.captureId == nextFirst.captureId &&
            (prevLast.timestamp == nextFirst.timestamp || widthFor(prevLast.timestamp, nextFirst.timestamp) < bridgeLimitDp)
        if (sameChain) {
            chains.last().add(next)
        } else {
            chains.add(mutableListOf(next))
        }
    }
    return chains
}

private fun bridgeRunsByGap(
    runs: List<List<HistorySample>>,
    bridgeLimitDp: Float,
    widthFor: (Long, Long) -> Float
): List<List<HistorySample>> = groupIntoChains(runs, bridgeLimitDp, widthFor).map { chain ->
    flattenRuns(chain)
}

private fun shapeDischargingRuns(
    runs: List<List<HistorySample>>,
    bridgeLimitDp: Float,
    blipLimitDp: Float,
    widthFor: (Long, Long) -> Float
): Pair<List<ChartSegment>, List<ChartMarker>> {
    val segments = mutableListOf<ChartSegment>()
    val isolated = mutableListOf<ChartMarker>()
    for (chain in groupIntoChains(runs, bridgeLimitDp, widthFor)) {
        ChainSmoother(chain, blipLimitDp, widthFor, segments, isolated).smooth()
    }
    return segments to isolated
}

private class ChainSmoother(
    private val chain: List<List<HistorySample>>,
    private val blipLimitDp: Float,
    private val widthFor: (Long, Long) -> Float,
    private val segments: MutableList<ChartSegment>,
    private val isolated: MutableList<ChartMarker>
) {
    private val nodes = buildNodes()
    private var head = 0

    fun smooth() {
        if (nodes.size > 1 && blipLimitDp > 0f) {
            collapseShortBlips()
        }
        var cursor = head
        while (cursor != -1) {
            val node = nodes[cursor]
            val nextIdx = node.next
            val bridgeTo = if (nextIdx != -1) chain[nodes[nextIdx].startRun].first() else null
            val points = flattenRuns(chain.subList(node.startRun, node.endRun), bridgeTo)
            addSegmentOrMarker(node.network, points, segments, isolated)
            cursor = nextIdx
        }
    }

    private fun buildNodes(): ArrayList<ChainNode> {
        val result = ArrayList<ChainNode>(chain.size)
        for (runIndex in chain.indices) {
            val run = chain[runIndex]
            val network = HistoryNetwork.fromCode(run.first().networkType)
            val runFirstTs = run.first().timestamp
            val runLastTs = run.last().timestamp
            val last = result.lastOrNull()
            if (last != null && last.network == network) {
                last.endRun = runIndex + 1
                last.lastTs = maxOf(last.lastTs, runLastTs)
            } else {
                val idx = result.size
                result.add(
                    ChainNode(
                        network = network,
                        startRun = runIndex,
                        endRun = runIndex + 1,
                        firstTs = runFirstTs,
                        lastTs = runLastTs,
                        prev = idx - 1,
                        next = -1
                    )
                )
                if (idx > 0) result[idx - 1].next = idx
            }
        }
        return result
    }

    private fun collapseShortBlips() {
        val heap = PriorityQueue(nodes.size, compareBy<HeapEntry> { it.width }.thenBy { it.nodeIndex })
        for (idx in nodes.indices) {
            heap.offer(HeapEntry(idx, nodeWidth(idx), nodes[idx].version))
        }
        while (heap.isNotEmpty()) {
            val entry = heap.poll() ?: break
            val minNode = nodes[entry.nodeIndex]
            if (!minNode.alive || entry.version != minNode.version) continue
            if (entry.width >= blipLimitDp) break
            if (minNode.prev == -1 && minNode.next == -1) break

            val absorbRight = when {
                minNode.prev == -1 -> true
                minNode.next == -1 -> false
                else -> nodeWidth(minNode.prev) < nodeWidth(minNode.next)
            }
            val targetIdx = if (absorbRight) minNode.next else minNode.prev
            val target = nodes[targetIdx]

            absorbInto(survivorIdx = targetIdx, victimIdx = entry.nodeIndex, victimOnRight = !absorbRight)
            val oppositeIdx = if (absorbRight) target.prev else target.next
            if (oppositeIdx != -1 && nodes[oppositeIdx].network == target.network) {
                absorbInto(survivorIdx = targetIdx, victimIdx = oppositeIdx, victimOnRight = !absorbRight)
            }

            if (target.prev != -1 || target.next != -1) {
                target.version++
                heap.offer(HeapEntry(targetIdx, nodeWidth(targetIdx), target.version))
            }
        }
    }

    private fun nodeWidth(index: Int): Float {
        val node = nodes[index]
        val endTs = if (node.next != -1) nodes[node.next].firstTs else node.lastTs
        return widthFor(node.firstTs, endTs)
    }

    private fun absorbInto(survivorIdx: Int, victimIdx: Int, victimOnRight: Boolean) {
        val survivor = nodes[survivorIdx]
        val victim = nodes[victimIdx]
        if (victimOnRight) {
            survivor.endRun = victim.endRun
            survivor.lastTs = maxOf(survivor.lastTs, victim.lastTs)
            val after = victim.next
            survivor.next = after
            if (after != -1) nodes[after].prev = survivorIdx
        } else {
            survivor.startRun = victim.startRun
            survivor.firstTs = minOf(survivor.firstTs, victim.firstTs)
            val before = victim.prev
            survivor.prev = before
            if (before != -1) nodes[before].next = survivorIdx else head = survivorIdx
        }
        victim.alive = false
    }
}

private fun flattenRuns(
    runs: List<List<HistorySample>>,
    bridgeTo: HistorySample? = null
): List<HistorySample> {
    if (runs.size == 1 && (bridgeTo == null || runs[0].last().timestamp >= bridgeTo.timestamp)) {
        return runs[0]
    }
    return buildList {
        for (run in runs) {
            if (run.isEmpty()) continue
            val startIndex = if (isNotEmpty() && last().timestamp == run.first().timestamp) 1 else 0
            for (index in startIndex until run.size) {
                add(run[index])
            }
        }
        if (bridgeTo != null && (isEmpty() || last().timestamp < bridgeTo.timestamp)) {
            add(bridgeTo)
        }
    }
}

fun chartRuns(rows: List<HistorySample>, splitNetwork: Boolean = true): List<List<HistorySample>> {
    val runs = mutableListOf<MutableList<HistorySample>>()
    var previous: HistorySample? = null
    for (row in rows) {
        if (row.powerConnected !in 0..1) { previous = null; continue }
        val last = previous
        if (last == null || row.captureId != last.captureId || row.timestamp - last.timestamp > HISTORY_GAP_SECONDS) {
            runs.add(mutableListOf(row))
        } else if (splitNetwork && HistoryNetwork.fromCode(row.networkType) != HistoryNetwork.fromCode(last.networkType)) {
            runs.last().add(row)
            runs.add(mutableListOf(row))
        } else {
            runs.last().add(row)
        }
        previous = row
    }
    return runs
}

private fun collapseLevelPlateaus(samples: List<HistorySample>): List<HistorySample> {
    if (samples.size <= 2) return samples
    return buildList {
        add(samples.first())
        var start = 1
        while (start < samples.lastIndex) {
            var end = start
            while (end < samples.lastIndex - 1 && samples[end + 1].percentage == samples[start].percentage) end++
            if (samples[start].percentage != last().percentage &&
                (end < samples.lastIndex - 1 || samples[start].percentage != samples.last().percentage)) {
                val midpoint = samples[start].timestamp + (samples[end].timestamp - samples[start].timestamp) / 2
                add(samples.subList(start, end + 1).minBy { kotlin.math.abs(it.timestamp - midpoint) })
            }
            start = end + 1
        }
        add(samples.last())
    }
}

internal fun simplify(samples: List<HistorySample>): List<HistorySample> {
    val rows = collapseLevelPlateaus(samples)
    if (rows.size <= 720) return rows
    val step = (rows.size / 360).coerceAtLeast(1)
    return buildList {
        add(rows.first())
        for (start in 1 until rows.lastIndex step step) {
            val bucket = rows.subList(start, (start + step).coerceAtMost(rows.lastIndex))
            addAll(listOf(bucket.minBy { it.percentage }, bucket.maxBy { it.percentage })
                .distinctBy { it.timestamp }.sortedBy { it.timestamp })
        }
        add(rows.last())
    }
}

fun historyTickTimes(start: Long, end: Long): List<Long> =
    if (start == end) listOf(start) else if (end - start < 2) listOf(start, end)
    else listOf(start, start + (end - start) / 2, end)
