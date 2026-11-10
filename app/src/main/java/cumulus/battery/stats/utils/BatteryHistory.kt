package cumulus.battery.stats.utils

import java.io.DataOutputStream
import java.io.OutputStream
import java.io.Serializable
import java.security.MessageDigest
import java.security.DigestOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

const val HISTORY_WINDOW_SECONDS = 7L * 24 * 3600
// 12 missed screen-off samples (10s), or 60 screen-on samples (2s).
const val HISTORY_GAP_SECONDS = 120L

enum class SessionKind { CHARGING, DISCHARGING }
enum class SessionBoundary { STATE_CHANGE, GAP, UNKNOWN, RETENTION, LATEST }

data class HistorySample(
    val timestamp: Long,
    val packageName: String,
    val status: Int,
    val percentage: Int,
    val power: Int,
    val temperature: Int
) {
    fun toRecord() = BatteryStatsItem(timestamp, packageName, status, percentage, power, temperature)
    companion object {
        fun from(row: BatteryStatsItem) = HistorySample(row.timestamp, row.packageName,
            row.batteryStatus, row.batteryPercentage, row.batteryPower, row.batteryTemperature)
    }
}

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

data class Session(val ref: SessionRef, val samples: List<HistorySample>) {
    val duration: Long get() = ref.lastTimestamp - ref.firstTimestamp
    val incomplete: Boolean get() = ref.start != SessionBoundary.STATE_CHANGE ||
        ref.end == SessionBoundary.GAP || ref.end == SessionBoundary.UNKNOWN
    val ongoing: Boolean get() = ref.end == SessionBoundary.LATEST
}

data class HistoryChart(val start: Long, val end: Long,
    val contextRuns: List<List<HistorySample>>, val selected: List<HistorySample>) {
    fun x(timestamp: Long): Float = ((timestamp - start).toDouble() / (end - start)).toFloat()
}

class HistorySnapshot private constructor(
    val sessions: List<Session>, private val rows: List<HistorySample>
) {
    fun resolve(ref: SessionRef): Session? {
        val current = sessions.firstOrNull { it.ref.firstTimestamp == ref.firstTimestamp && it.ref.kind == ref.kind }
            ?: return null
        val prefix = current.samples.takeWhile { it.timestamp <= ref.lastTimestamp }
        if (prefix.size != ref.sampleCount || prefix.lastOrNull()?.timestamp != ref.lastTimestamp ||
            digest(prefix) != ref.digest || current.ref.previousDigest != ref.previousDigest ||
            current.ref.start != ref.start) return null
        if (ref.end != SessionBoundary.LATEST &&
            (current.ref.lastTimestamp != ref.lastTimestamp || current.ref.followingDigest != ref.followingDigest ||
                current.ref.end != ref.end)) return null
        return Session(ref, prefix)
    }

    fun analysis(session: Session): BatteryStatsRecordAnalysis = BatteryStatsRecordAnalysis.forSession(
        session, rows.takeWhile { it.timestamp <= session.ref.lastTimestamp }.map { it.toRecord() })

    fun chart(session: Session): HistoryChart {
        val padding = (session.duration / 4).coerceIn(1L, 3600L)
        val nearby = rows.filter { it.timestamp >= session.ref.firstTimestamp - padding &&
            it.timestamp <= session.ref.lastTimestamp + padding }
        val runs = mutableListOf<MutableList<HistorySample>>()
        var previous: HistorySample? = null
        for (row in nearby) {
            if (kind(row.status) == null) { previous = null; continue }
            if (previous == null || row.timestamp - previous.timestamp > HISTORY_GAP_SECONDS) runs.add(mutableListOf())
            runs.last().add(row)
            previous = row
        }
        val start = nearby.firstOrNull()?.timestamp ?: session.ref.firstTimestamp
        val end = nearby.lastOrNull()?.timestamp ?: session.ref.lastTimestamp
        return HistoryChart(if (start == end) start - 60 else start,
            if (start == end) end + 60 else end, runs.map { simplify(it) }, simplify(session.samples))
    }

    companion object {
        fun build(records: List<BatteryStatsItem>, now: Long): HistorySnapshot {
            val rows = records.asSequence().filter { it.timestamp in (now - HISTORY_WINDOW_SECONDS)..now }
                .sortedBy { it.timestamp }.map { HistorySample.from(it) }.toList()
            val sessions = mutableListOf<Session>()
            var index = 0
            while (index < rows.size) {
                val first = index
                val sessionKind = kind(rows[index].status)
                if (sessionKind == null) { index++; continue }
                index++
                while (index < rows.size && kind(rows[index].status) == sessionKind &&
                    rows[index].timestamp - rows[index - 1].timestamp <= HISTORY_GAP_SECONDS) index++
                val samples = rows.subList(first, index).toList()
                val previous = rows.getOrNull(first - 1)
                val following = rows.getOrNull(index)
                val start = when {
                    previous == null -> SessionBoundary.RETENTION
                    samples.first().timestamp - previous.timestamp > HISTORY_GAP_SECONDS -> SessionBoundary.GAP
                    kind(previous.status) == null -> SessionBoundary.UNKNOWN
                    else -> SessionBoundary.STATE_CHANGE
                }
                val end = when {
                    following == null -> SessionBoundary.LATEST
                    following.timestamp - samples.last().timestamp > HISTORY_GAP_SECONDS -> SessionBoundary.GAP
                    kind(following.status) == null -> SessionBoundary.UNKNOWN
                    else -> SessionBoundary.STATE_CHANGE
                }
                sessions.add(Session(SessionRef(sessionKind, samples.first().timestamp, samples.last().timestamp,
                    samples.size, digest(samples), previous?.let { digest(listOf(it)) },
                    following?.let { digest(listOf(it)) }, start, end), samples))
            }
            return HistorySnapshot(sessions, rows)
        }
    }
}

private fun kind(status: Int): SessionKind? = when (status) {
    2, 5 -> SessionKind.CHARGING
    3, 4 -> SessionKind.DISCHARGING
    else -> null
}

private fun digest(rows: List<HistorySample>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val sink = object : OutputStream() {
        override fun write(value: Int) = Unit
        override fun write(buffer: ByteArray, offset: Int, length: Int) = Unit
    }
    DataOutputStream(DigestOutputStream(sink, digest)).use { out -> rows.forEach {
        out.writeLong(it.timestamp)
        val name = it.packageName.toByteArray(Charsets.UTF_8)
        out.writeInt(name.size); out.write(name)
        out.writeInt(it.status); out.writeInt(it.percentage); out.writeInt(it.power); out.writeInt(it.temperature)
    } }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

private fun simplify(rows: List<HistorySample>): List<HistorySample> {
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
    pattern: String = "MM-dd HH:mm"): String = SimpleDateFormat(pattern, Locale.getDefault()).run {
    timeZone = if (wallClockEncoding) TimeZone.getTimeZone("UTC") else zone
    format(Date(rawSeconds * 1000))
}

fun appUsedPercentage(report: BatteryStatsReport, screen: ScreenPowerStats): Double? {
    val denominator = screen.averagePower.toDouble() * screen.duration
    if (denominator <= 0) return null
    return report.averagePower.toDouble() * report.duration / denominator * screen.usedPercentage
}
