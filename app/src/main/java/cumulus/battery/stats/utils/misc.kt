package cumulus.battery.stats.utils

import android.os.Build
import java.util.TimeZone

fun GetTimeStamp(): Long = System.currentTimeMillis() / 1000

internal fun legacyWallClockEncoding(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

internal fun legacyClock(utcSeconds: Long): Long =
    if (legacyWallClockEncoding()) utcSeconds + TimeZone.getDefault().getOffset(utcSeconds * 1000) / 1000
    else utcSeconds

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
