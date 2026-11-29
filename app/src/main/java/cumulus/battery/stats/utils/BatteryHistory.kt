package cumulus.battery.stats.utils

import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.OutputStream
import java.io.Serializable
import java.security.MessageDigest
import java.security.DigestOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

const val HISTORY_WINDOW_SECONDS = 7L * 24 * 3600
internal const val HISTORY_CHART_MAX_PADDING = 3600L
// 12 missed screen-off samples (10s), or 60 screen-on samples (2s).
const val HISTORY_GAP_SECONDS = 120L
const val BATTERY_PLUGGED_WIRELESS_MASK = 4
private const val EXTENDED_MIN_DELTA_PERCENT = 5
private const val EXTENDED_MIN_DISCHARGE_SECONDS = 2 * 3600L

enum class ChargeSource { UNKNOWN, WIRED, WIRELESS }

enum class HistoryFilterTier(val storageValue: String, val label: String) {
    OFF("off", "关闭"),
    STANDARD("standard", "标准"),
    EXTENDED("extended", "扩展");

    companion object {
        fun fromStorage(raw: String?, legacyEnabled: Boolean): HistoryFilterTier =
            entries.firstOrNull { it.storageValue == raw }
                ?: if (legacyEnabled) STANDARD else OFF
    }
}

data class HistoryFilterSpec(
    val tier: HistoryFilterTier = HistoryFilterTier.STANDARD,
    val showWirelessCharging: Boolean = true
) {
    val isFilteringActive: Boolean
        get() = tier != HistoryFilterTier.OFF || !showWirelessCharging

    internal fun matches(session: HistorySessionSummary): Boolean {
        if (!showWirelessCharging &&
            session.ref.kind == SessionKind.CHARGING &&
            session.chargeSource == ChargeSource.WIRELESS
        ) {
            return false
        }
        return when (tier) {
            HistoryFilterTier.OFF -> true
            HistoryFilterTier.STANDARD -> !session.isShortZeroChange
            HistoryFilterTier.EXTENDED -> {
                val absDelta = kotlin.math.abs(session.lastPercentage - session.firstPercentage)
                when {
                    absDelta == 0 -> false
                    session.ref.kind == SessionKind.CHARGING -> absDelta >= EXTENDED_MIN_DELTA_PERCENT
                    else -> absDelta >= EXTENDED_MIN_DELTA_PERCENT || session.duration >= EXTENDED_MIN_DISCHARGE_SECONDS
                }
            }
        }
    }
}

enum class HistoryNetwork(val code: Int) {
    WLAN(1), CELLULAR(2), OFFLINE(0);

    companion object {
        fun fromCode(code: Int): HistoryNetwork = when (code) {
            WLAN.code -> WLAN
            CELLULAR.code -> CELLULAR
            else -> OFFLINE
        }

        fun classify(
            hasInternet: Boolean,
            wifi: Boolean,
            cellular: Boolean,
            other: Boolean,
            previousOnline: HistoryNetwork? = null
        ): HistoryNetwork = when {
            !hasInternet || !(wifi || cellular || other) -> OFFLINE
            wifi -> WLAN
            cellular -> CELLULAR
            else -> previousOnline?.takeIf { it != OFFLINE } ?: WLAN
        }
    }
}

enum class SessionKind { CHARGING, DISCHARGING }
enum class SessionBoundary { STATE_CHANGE, GAP, UNKNOWN, RETENTION, LATEST }

data class HistorySample(
    val timestamp: Long,
    val packageName: String,
    val status: Int,
    val percentage: Int,
    val power: Int,
    val temperature: Int,
    val networkType: Int = 0,
    val powerConnected: Int = -1,
    val powerEvent: Int = 0,
    val captureId: Long = 0,
    val pluggedType: Int = 0
) {
    fun toRecord() = BatteryStatsItem(timestamp, packageName, status, percentage, power, temperature, networkType, powerConnected, powerEvent, captureId, pluggedType)
    companion object {
        fun from(row: BatteryStatsItem) = HistorySample(row.timestamp, row.packageName,
            row.batteryStatus, row.batteryPercentage, row.batteryPower, row.batteryTemperature,
            row.networkType, row.powerConnected, row.powerEvent, row.captureId, row.pluggedType)
    }
}

data class DeletedSessionKey(
    val kind: SessionKind,
    val firstTimestamp: Long,
    val lastTimestamp: Long,
    val digest: String
)

data class SessionRef(
    val kind: SessionKind,
    val firstTimestamp: Long,
    val lastTimestamp: Long,
    val sampleCount: Int,
    val digest: String,
    val previousDigest: String?,
    val followingDigest: String?,
    val start: SessionBoundary,
    val end: SessionBoundary
) : Serializable

fun SessionRef.toDeletedKey(): DeletedSessionKey =
    DeletedSessionKey(kind, firstTimestamp, lastTimestamp, digest)

internal fun chargeSourceFromSamples(kind: SessionKind, samples: List<HistorySample>): ChargeSource {
    if (kind != SessionKind.CHARGING) return ChargeSource.UNKNOWN
    var wireless = 0
    var wired = 0
    for (sample in samples) {
        val plugged = sample.pluggedType
        if (plugged <= 0) continue
        if ((plugged and BATTERY_PLUGGED_WIRELESS_MASK) != 0) wireless++ else wired++
    }
    if (wireless == 0 && wired == 0) return ChargeSource.UNKNOWN
    return if (wireless >= wired) ChargeSource.WIRELESS else ChargeSource.WIRED
}

data class Session(val ref: SessionRef, val samples: List<HistorySample>, val endpoint: HistorySample) {
    val duration: Long get() = ref.lastTimestamp - ref.firstTimestamp
    internal val chartPadding: Long get() = (duration / 4).coerceIn(1L, HISTORY_CHART_MAX_PADDING)
}

class HistoryChart(val start: Long, val end: Long,
    val contextRuns: List<List<HistorySample>>, selected: List<HistorySample>,
    val selectedRuns: List<List<HistorySample>> = chartRuns(selected)) {
    val selectedSegments = selectedRuns.filter { it.first().timestamp < it.last().timestamp }
    val isolatedPoints = selectedRuns.filter { it.first().timestamp == it.last().timestamp }.map { it.last() }
    val endpoints = listOfNotNull(selected.firstOrNull(), selected.lastOrNull())
        .distinctBy { it.timestamp }
        .filter { endpoint -> selectedSegments.any { endpoint == it.first() || endpoint == it.last() } }
    val networks = HistoryNetwork.entries.filter { network ->
        selectedSegments.any { HistoryNetwork.fromCode(it.first().networkType) == network } ||
            isolatedPoints.any { HistoryNetwork.fromCode(it.networkType) == network }
    }

    fun x(timestamp: Long): Float = if (start == end) 0.5f
        else ((timestamp - start).toDouble() / (end - start)).toFloat()
}

internal data class HistorySessionSummary(
    val ref: SessionRef,
    val firstPercentage: Int,
    val lastPercentage: Int,
    val chargeSource: ChargeSource = ChargeSource.UNKNOWN
) {
    val duration: Long get() = ref.lastTimestamp - ref.firstTimestamp
}

internal val HistorySessionSummary.isShortZeroChange: Boolean
    get() = firstPercentage == lastPercentage && duration < 10 * 60L

internal fun Session.summary() = HistorySessionSummary(
    ref,
    samples.first().percentage,
    endpoint.percentage,
    chargeSourceFromSamples(ref.kind, samples)
)

internal class HistoryData(val snapshot: HistorySnapshot) {
    val sessions: List<HistorySessionSummary> = snapshot.sessions.asReversed().map(Session::summary)
}

internal fun visibleHistorySessions(
    sessions: List<HistorySessionSummary>,
    filter: HistoryFilterSpec
): List<HistorySessionSummary> = sessions.filter { filter.matches(it) }

internal data class HistoryListPresentation(
    val groups: Map<String, List<HistorySessionSummary>>,
    val hiddenCount: Int
)

internal fun historySessionGroups(
    sessions: List<HistorySessionSummary>,
    filter: HistoryFilterSpec,
    dayLabel: (Long) -> String
): HistoryListPresentation {
    val visible = visibleHistorySessions(sessions, filter)
    return HistoryListPresentation(
        groups = visible.groupBy { dayLabel(it.ref.firstTimestamp) },
        hiddenCount = sessions.size - visible.size
    )
}

internal sealed interface HistorySelectionMode {
    data object Idle : HistorySelectionMode
    data class Active(
        val selectedKeys: Set<DeletedSessionKey>,
        val confirmDelete: Boolean = false,
        val deleting: Boolean = false
    ) : HistorySelectionMode

    val isActive: Boolean get() = this is Active
    val isDeleting: Boolean get() = (this as? Active)?.deleting == true

    fun enter(key: DeletedSessionKey): HistorySelectionMode =
        if (isDeleting) this else Active(selectedKeys = setOf(key))

    fun exit(): HistorySelectionMode =
        if (isDeleting) this else Idle

    fun toggle(key: DeletedSessionKey): HistorySelectionMode {
        val active = this as? Active ?: return this
        if (active.deleting) return this
        val next = if (key in active.selectedKeys) active.selectedKeys - key else active.selectedKeys + key
        return active.copy(selectedKeys = next, confirmDelete = active.confirmDelete && next.isNotEmpty())
    }

    fun toggleBatch(keys: Collection<DeletedSessionKey>): HistorySelectionMode {
        val active = this as? Active ?: return this
        if (active.deleting || keys.isEmpty()) return this
        val keySet = if (keys is Set<DeletedSessionKey>) keys else keys.toSet()
        val next = if (keySet.all { it in active.selectedKeys }) {
            active.selectedKeys - keySet
        } else {
            active.selectedKeys + keySet
        }
        return active.copy(selectedKeys = next, confirmDelete = active.confirmDelete && next.isNotEmpty())
    }

    fun requestDelete(): HistorySelectionMode {
        val active = this as? Active ?: return this
        if (active.deleting || active.selectedKeys.isEmpty()) return this
        return active.copy(confirmDelete = true)
    }

    fun dismissDelete(): HistorySelectionMode {
        val active = this as? Active ?: return this
        if (active.deleting || !active.confirmDelete) return this
        return active.copy(confirmDelete = false)
    }

    fun beginDelete(): HistorySelectionMode {
        val active = this as? Active ?: return this
        if (active.deleting || active.selectedKeys.isEmpty()) return this
        return active.copy(confirmDelete = false, deleting = true)
    }

    fun failDelete(): HistorySelectionMode {
        val active = this as? Active ?: return this
        return if (active.deleting) active.copy(deleting = false) else this
    }

    fun pruneToVisible(visibleKeys: Set<DeletedSessionKey>): HistorySelectionMode {
        val active = this as? Active ?: return this
        if (active.deleting) return this
        val pruned = active.selectedKeys.intersect(visibleKeys)
        if (pruned.size == active.selectedKeys.size) return this
        return active.copy(
            selectedKeys = pruned,
            confirmDelete = active.confirmDelete && pruned.isNotEmpty()
        )
    }
}

class HistorySnapshot private constructor(
    val sessions: List<Session>, private val rows: List<HistorySample>, private val builtAt: Long
) {
    internal val expiresAt = sessions.firstOrNull()?.let { it.ref.firstTimestamp + HISTORY_WINDOW_SECONDS + 1 }
        ?: Long.MAX_VALUE
    internal val chartTailEnd = sessions.maxOfOrNull { it.ref.lastTimestamp + it.chartPadding } ?: Long.MIN_VALUE

    fun resolve(ref: SessionRef): Session? {
        val current = sessions.firstOrNull { it.ref.firstTimestamp == ref.firstTimestamp && it.ref.kind == ref.kind }
            ?: return null
        return current.takeIf { it.ref == ref }
    }

    fun analysis(session: Session, now: Long = builtAt): BatteryStatsRecordAnalysis = BatteryStatsRecordAnalysis.forSession(
        session, rowsBetween(now - HISTORY_WINDOW_SECONDS, session.ref.lastTimestamp).map { it.toRecord() })

    internal data class ChartInput(val baseRows: IntRange, val tail: List<HistorySample>)

    internal fun chartBaseRows(session: Session, now: Long, tailStart: Long?): IntRange {
        val first = maxOf(session.ref.firstTimestamp - session.chartPadding, now - HISTORY_WINDOW_SECONDS)
        val last = minOf(session.ref.lastTimestamp + session.chartPadding, now,
            tailStart?.let { it - 1 } ?: Long.MAX_VALUE)
        return rowRange(first, last)
    }

    fun chart(session: Session, now: Long = builtAt, tail: List<HistorySample> = emptyList()): HistoryChart =
        chart(session, ChartInput(chartBaseRows(session, now, tail.firstOrNull()?.timestamp), tail))

    internal fun chart(session: Session, input: ChartInput, checkActive: () -> Unit = {}): HistoryChart {
        val nearby = rowsIn(input.baseRows)
        val context = if (input.tail.isEmpty()) nearby else nearby + input.tail
        val selected = session.samples + session.endpoint.copy(
            networkType = session.samples.last().networkType)
        val start = context.firstOrNull()?.timestamp ?: session.ref.firstTimestamp
        val end = context.lastOrNull()?.timestamp ?: session.ref.lastTimestamp
        val contextRuns = chartRuns(context, splitNetwork = false).map {
            checkActive()
            simplify(it)
        }
        checkActive()
        val selectedRuns = chartRuns(selected, splitNetwork = session.ref.kind == SessionKind.DISCHARGING)
            .map {
                checkActive()
                simplify(it)
            }
        return HistoryChart(start, end, contextRuns, selected, selectedRuns)
    }

    private fun rowsBetween(first: Long, last: Long): List<HistorySample> = rowsIn(rowRange(first, last))

    private fun rowsIn(range: IntRange): List<HistorySample> =
        if (range.isEmpty()) emptyList() else rows.subList(range.first, range.last + 1)

    private fun rowRange(first: Long, last: Long): IntRange {
        if (first > last) return IntRange.EMPTY
        val start = rows.binarySearchBy(first) { it.timestamp }.let { if (it >= 0) it else -it - 1 }
        val end = rows.binarySearchBy(last) { it.timestamp }.let { if (it >= 0) it + 1 else -it - 1 }
        return start until end
    }

    companion object {
        fun build(
            records: List<BatteryStatsItem>,
            now: Long,
            deletedSessions: Set<DeletedSessionKey> = emptySet()
        ): HistorySnapshot {
            val rows = records.asSequence().filter { it.timestamp in (now - HISTORY_WINDOW_SECONDS)..now }
                .sortedBy { it.timestamp }.map { HistorySample.from(it) }.toList()
            val sessions = mutableListOf<Session>()
            var candidate = mutableListOf<HistorySample>()
            var connected: Int? = null
            var captureId: Long? = null
            for (row in rows) {
                if (captureId != row.captureId) {
                    candidate.clear()
                    connected = null
                    captureId = row.captureId
                }
                val eventState = when (row.powerEvent) { 1 -> 1; 2 -> 0; else -> null }
                if (eventState != null && row.powerConnected == eventState) {
                    if (connected != null && connected != eventState && candidate.isNotEmpty()) {
                        val samples = candidate.toList()
                        val sessionKind = if (connected == 1) SessionKind.CHARGING else SessionKind.DISCHARGING
                        sessions.add(Session(SessionRef(sessionKind, samples.first().timestamp, row.timestamp,
                            samples.size, digest(samples), digest(listOf(samples.first())), digest(listOf(row)),
                            SessionBoundary.STATE_CHANGE, SessionBoundary.STATE_CHANGE), samples, row))
                    }
                    if (connected != eventState || candidate.isEmpty()) candidate = mutableListOf(row)
                    else candidate.add(row)
                    connected = eventState
                } else if (row.powerConnected !in 0..1 || row.powerConnected != connected) {
                    candidate.clear()
                    connected = null
                } else if (candidate.isNotEmpty()) {
                    candidate.add(row)
                }
            }
            val visibleSessions = if (deletedSessions.isEmpty()) {
                sessions
            } else {
                sessions.filterNot { it.ref.toDeletedKey() in deletedSessions }
            }
            return HistorySnapshot(visibleSessions, rows, now)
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

private fun digest(rows: List<HistorySample>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val sink = object : OutputStream() {
        override fun write(value: Int) = Unit
        override fun write(buffer: ByteArray, offset: Int, length: Int) = Unit
    }
    DataOutputStream(BufferedOutputStream(DigestOutputStream(sink, digest))).use { out -> rows.forEach {
        out.writeLong(it.timestamp)
        val name = it.packageName.toByteArray(Charsets.UTF_8)
        out.writeInt(name.size); out.write(name)
        out.writeInt(it.status); out.writeInt(it.percentage); out.writeInt(it.power); out.writeInt(it.temperature)
        out.writeInt(it.networkType); out.writeInt(it.powerConnected); out.writeInt(it.powerEvent); out.writeLong(it.captureId)
        out.writeInt(it.pluggedType)
    } }
    return digest.digest().joinToString("") { "%02x".format(it) }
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

private fun simplify(samples: List<HistorySample>): List<HistorySample> {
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

fun historyTime(rawSeconds: Long, wallClockEncoding: Boolean, zone: TimeZone,
    pattern: String = "MM-dd HH:mm"): String =
    historyFormatter(wallClockEncoding, zone, pattern).format(Date(rawSeconds * 1000))

internal fun historyFormatter(wallClockEncoding: Boolean, zone: TimeZone, pattern: String): SimpleDateFormat =
    SimpleDateFormat(pattern, Locale.getDefault()).apply {
        timeZone = if (wallClockEncoding) TimeZone.getTimeZone("UTC") else zone
    }

fun appUsedPercentage(report: BatteryStatsReport, screen: ScreenPowerStats): Double? {
    val denominator = screen.averagePower.toDouble() * screen.duration
    if (denominator <= 0) return null
    return report.averagePower.toDouble() * report.duration / denominator * screen.usedPercentage
}

fun historyTickTimes(start: Long, end: Long): List<Long> =
    if (start == end) listOf(start) else if (end - start < 2) listOf(start, end)
    else listOf(start, start + (end - start) / 2, end)

fun historyRange(start: Long, end: Long, label: (Long, String) -> String): String {
    val sameDay = label(start, "yyyyMMdd") == label(end, "yyyyMMdd")
    return label(start, "M月d日 HH:mm") + "~" + label(end, if (sameDay) "HH:mm" else "M月d日 HH:mm")
}

private fun directedSessionDelta(kind: SessionKind, firstPercentage: Int, lastPercentage: Int): Int =
    if (kind == SessionKind.CHARGING) lastPercentage - firstPercentage else firstPercentage - lastPercentage

fun historySessionTitle(kind: SessionKind, firstPercentage: Int, lastPercentage: Int): String {
    val delta = directedSessionDelta(kind, firstPercentage, lastPercentage)
    return when {
        delta > 0 -> if (kind == SessionKind.CHARGING) "充入 ${delta}%" else "使用 ${delta}%"
        delta < 0 -> if (kind == SessionKind.CHARGING) "回落 ${-delta}%" else "回升 ${-delta}%"
        else -> if (kind == SessionKind.CHARGING) "充电 0%" else "放电 0%"
    }
}

fun historySessionHeadline(kind: SessionKind, firstPercentage: Int, lastPercentage: Int): String {
    val delta = directedSessionDelta(kind, firstPercentage, lastPercentage)
    return when {
        delta >= 0 -> if (kind == SessionKind.CHARGING) "充入了${delta}%的电量" else "使用了${delta}%的电量"
        else -> if (kind == SessionKind.CHARGING) "电量回落了${-delta}%" else "电量回升了${-delta}%"
    }
}

private fun historyCalendar(timestamp: Long, wallClockEncoding: Boolean, zone: TimeZone): Calendar =
    Calendar.getInstance(if (wallClockEncoding) TimeZone.getTimeZone("UTC") else zone).apply {
        timeInMillis = timestamp * 1000
    }

private fun Calendar.isSameDay(other: Calendar): Boolean =
    get(Calendar.ERA) == other.get(Calendar.ERA) &&
        get(Calendar.YEAR) == other.get(Calendar.YEAR) &&
        get(Calendar.DAY_OF_YEAR) == other.get(Calendar.DAY_OF_YEAR)

private fun Calendar.formatHourMinute(): String = String.format(
    Locale.getDefault(),
    "%02d:%02d",
    get(Calendar.HOUR_OF_DAY),
    get(Calendar.MINUTE)
)

private fun Calendar.formatMonthDayHourMinute(): String = String.format(
    Locale.getDefault(),
    "%d月%d日 %02d:%02d",
    get(Calendar.MONTH) + 1,
    get(Calendar.DAY_OF_MONTH),
    get(Calendar.HOUR_OF_DAY),
    get(Calendar.MINUTE)
)

fun historyDayHeading(timestamp: Long, now: Long, wallClockEncoding: Boolean, zone: TimeZone): String {
    val target = historyCalendar(timestamp, wallClockEncoding, zone)
    val today = historyCalendar(now, wallClockEncoding, zone)
    if (target.isSameDay(today)) return "今天"
    val yesterday = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
    if (target.isSameDay(yesterday)) return "昨天"
    val month = target.get(Calendar.MONTH) + 1
    val day = target.get(Calendar.DAY_OF_MONTH)
    return if (target.get(Calendar.YEAR) == today.get(Calendar.YEAR)) {
        "${month}月${day}日"
    } else {
        "${target.get(Calendar.YEAR)}年${month}月${day}日"
    }
}

fun historySessionTimeRange(start: Long, end: Long, wallClockEncoding: Boolean, zone: TimeZone): String {
    val startCal = historyCalendar(start, wallClockEncoding, zone)
    val endCal = historyCalendar(end, wallClockEncoding, zone)
    if (startCal.isSameDay(endCal)) {
        return "${startCal.formatHourMinute()} ~ ${endCal.formatHourMinute()}"
    }
    val nextDay = (startCal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
    if (endCal.isSameDay(nextDay)) {
        return "${startCal.formatHourMinute()} ~ 次日 ${endCal.formatHourMinute()}"
    }
    return "${startCal.formatMonthDayHourMinute()} ~ ${endCal.formatMonthDayHourMinute()}"
}
