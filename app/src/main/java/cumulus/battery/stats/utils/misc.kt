package cumulus.battery.stats.utils

import android.content.Context
import android.os.Build
import android.provider.Settings
import java.util.TimeZone

fun GetTimeStamp(): Long = System.currentTimeMillis() / 1000

internal fun legacyWallClockEncoding(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

internal fun legacyClock(utcSeconds: Long): Long =
    if (legacyWallClockEncoding()) utcSeconds + TimeZone.getDefault().getOffset(utcSeconds * 1000) / 1000
    else utcSeconds

private const val MAX_RETENTION_CLOCK_DRIFT_MS = 5L * 60 * 1000

internal fun currentBootCount(context: Context): Int? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1).takeIf { it >= 0 }
    } else null

internal fun allowsHistoryPruning(
    latest: BatteryStatsItem, now: Long, elapsedMs: Long, bootCount: Int? = null
): Boolean {
    if (latest.bootCount != null && bootCount != null && latest.bootCount != bootCount) {
        return now >= latest.timestamp
    }
    val lastElapsedMs = latest.elapsedRealtimeMs ?: return true
    val elapsedSinceSample = elapsedMs - lastElapsedMs
    val wallSinceSample = (now - latest.timestamp) * 1000
    return elapsedSinceSample >= 0 &&
        kotlin.math.abs(wallSinceSample - elapsedSinceSample) <= MAX_RETENTION_CLOCK_DRIFT_MS
}

fun DurationToText(duration: Long): String {
    if (duration >= 60) {
        var text = ""
        val day = duration / 3600 / 24
        if (day > 0) {
            text += "${day}天"
        }
        val hour = (duration / 3600) % 24
        if (hour > 0) {
            text += "${hour}小时"
        }
        val minute = (duration / 60) % 60
        if (minute > 0) {
            text += "${minute}分钟"
        }
        return text
    }
    return "小于1分钟"
}
