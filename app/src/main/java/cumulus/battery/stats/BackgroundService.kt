package cumulus.battery.stats

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.core.content.ContextCompat
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import cumulus.battery.stats.objects.BatteryStatsProvider
import cumulus.battery.stats.objects.BatteryStatsRecorder
import cumulus.battery.stats.utils.BatteryStatsItem
import cumulus.battery.stats.utils.GetTimeStamp
import cumulus.battery.stats.utils.HistoryNetwork
import cumulus.battery.stats.utils.currentBootCount
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.random.Random

@SuppressLint("AccessibilityPolicy")
class BackgroundService : AccessibilityService() {
    companion object {
        private const val RECORD_INTERVAL_SCREEN_ON_MS = 2000L
        private const val RECORD_INTERVAL_SCREEN_OFF_MS = 10000L
        private const val SCREEN_STATE_SETTLE_MS = 10000L
        private val sampler = ScheduledThreadPoolExecutor(1) { task ->
            Thread(task, "BatteryStatsSampler")
        }.apply {
            removeOnCancelPolicy = true
        }
        private const val USAGE_EVENTS_LOOKBACK_MS = 5 * 60 * 1000L

        @Volatile
        private var serviceCreated = false

        fun isServiceCreated(): Boolean {
            return serviceCreated
        }
    }

    private class Capture(val bootCount: Int?, val id: Long = Random.nextLong(1, Long.MAX_VALUE)) {
        var lastScreenOn: Boolean? = null
        var lastScreenChangeMs = 0L
        var lastIdleSampleMs: Long? = null
        var lastOnlineNetwork: HistoryNetwork? = null

        @Volatile
        var foregroundPackage: String? = null
    }

    private data class ObservationTime(
        val utcSeconds: Long = GetTimeStamp(),
        val elapsedMs: Long = SystemClock.elapsedRealtime()
    )

    @Volatile
    private var activeCapture: Capture? = null
    private var periodic: ScheduledFuture<*>? = null
    private var receiverRegistered = false
    private var lastBatteryBroadcast: Intent? = null
    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val event = when (intent?.action) {
                Intent.ACTION_BATTERY_CHANGED -> {
                    lastBatteryBroadcast = intent
                    return
                }
                Intent.ACTION_POWER_CONNECTED -> 1
                Intent.ACTION_POWER_DISCONNECTED -> 2
                else -> return
            }
            val capture = activeCapture ?: return
            val time = ObservationTime()
            val telemetry = lastBatteryBroadcast
            sampler.execute {
                addRecordItem(capture, time, event, telemetry)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        serviceCreated = true
    }

    override fun onServiceConnected() {
        super.onServiceConnected()

        BatteryStatsProvider.init(applicationContext)
        BatteryStatsRecorder.init(applicationContext)
        stopCapture()
        val capture = Capture(currentBootCount(applicationContext))
        activeCapture = capture
        BatteryStatsRecorder.optimize()

        if (!receiverRegistered) {
            lastBatteryBroadcast = ContextCompat.registerReceiver(this, powerReceiver, IntentFilter().apply {
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
            }, ContextCompat.RECEIVER_EXPORTED)
            receiverRegistered = true
        }
        periodic = sampler.scheduleWithFixedDelay({
            if (activeCapture === capture) {
                val time = ObservationTime()
                addRecordItem(capture, time, batteryIntent = getBatteryChangedIntent(applicationContext))
            }
        }, 0L, RECORD_INTERVAL_SCREEN_ON_MS, TimeUnit.MILLISECONDS)
    }

    override fun onInterrupt() { }

    override fun onDestroy() {
        serviceCreated = false
        stopCapture()
        if (receiverRegistered) unregisterReceiver(powerReceiver)
        receiverRegistered = false
        super.onDestroy()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        stopCapture()
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val capture = activeCapture ?: return
        val type = event?.eventType ?: return
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOWS_CHANGED &&
            type != AccessibilityEvent.TYPE_VIEW_FOCUSED
        ) return
        val pkgName = event.packageName?.toString() ?: return
        if (!isIgnoredPackage(pkgName)) capture.foregroundPackage = pkgName
    }

    private fun addRecordItem(capture: Capture, time: ObservationTime, powerEvent: Int = 0, batteryIntent: Intent?) {
        val screenOnBefore = updateScreenState(capture)
        val batteryStatus = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS,
            BatteryManager.BATTERY_STATUS_UNKNOWN) ?: BatteryManager.BATTERY_STATUS_UNKNOWN
        val charging = batteryStatus == BatteryManager.BATTERY_STATUS_CHARGING ||
            batteryStatus == BatteryManager.BATTERY_STATUS_FULL
        val idle = !screenOnBefore && !charging
        if (powerEvent == 0 && !screenOnBefore &&
            time.elapsedMs - capture.lastScreenChangeMs < SCREEN_STATE_SETTLE_MS
        ) return
        val lastIdleSample = capture.lastIdleSampleMs
        if (powerEvent == 0 && idle && lastIdleSample != null &&
            time.elapsedMs - lastIdleSample < RECORD_INTERVAL_SCREEN_OFF_MS
        ) return
        val voltage = batteryIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        val millivolts = if (voltage in 1..999) voltage * 1000 else voltage
        val current = BatteryStatsProvider.getBatteryCurrent(applicationContext)

        val keyguardLockedBefore = isKeyguardLocked()
        val foregroundPkgName = if (screenOnBefore && !keyguardLockedBefore) {
            if (powerEvent == 0) getForegroundAppPackageName(capture) else capture.foregroundPackage ?: "other"
        } else {
            "other"
        }

        val screenOnAfter = updateScreenState(capture)
        if (powerEvent == 0 && screenOnAfter != screenOnBefore) return
        if (!screenOnAfter && !charging) capture.lastIdleSampleMs = time.elapsedMs

        val pkgName = when {
            !screenOnAfter -> "standby"
            !keyguardLockedBefore -> foregroundPkgName
            else -> "other"
        }
        val rawPlugged = batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1) ?: -1
        val observedConnected = when {
            rawPlugged < 0 -> -1
            rawPlugged == 0 -> 0
            else -> 1
        }
        val powerConnected = when (powerEvent) {
            1 -> 1
            2 -> 0
            else -> observedConnected
        }
        val pluggedType = if (observedConnected == powerConnected) rawPlugged.coerceAtLeast(0) else 0
        BatteryStatsRecorder.addItem(BatteryStatsItem(
            timestamp = time.utcSeconds,
            packageName = pkgName,
            batteryStatus = batteryStatus,
            batteryPercentage = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1,
            batteryPower = millivolts * current / 1000,
            batteryTemperature = (batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10,
            networkType = activeNetworkType(capture),
            powerConnected = powerConnected,
            powerEvent = powerEvent,
            captureId = capture.id,
            pluggedType = pluggedType,
            elapsedRealtimeMs = time.elapsedMs,
            bootCount = capture.bootCount
        ))
    }

    private fun activeNetworkType(capture: Capture): Int {
        return try {
            val manager = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps = manager.activeNetwork?.let { manager.getNetworkCapabilities(it) }
            if (caps == null) {
                capture.lastOnlineNetwork = null
                return HistoryNetwork.OFFLINE.code
            }
            val wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            val cellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
            val other = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
                (Build.VERSION.SDK_INT >= 26 && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI_AWARE)) ||
                (Build.VERSION.SDK_INT >= 27 && caps.hasTransport(NetworkCapabilities.TRANSPORT_LOWPAN)) ||
                (Build.VERSION.SDK_INT >= 31 && caps.hasTransport(NetworkCapabilities.TRANSPORT_USB)) ||
                (Build.VERSION.SDK_INT >= 34 && caps.hasTransport(NetworkCapabilities.TRANSPORT_THREAD))
            val resolved = HistoryNetwork.classify(
                hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
                wifi = wifi,
                cellular = cellular,
                other = other,
                previousOnline = capture.lastOnlineNetwork
            )
            capture.lastOnlineNetwork = resolved.takeIf { it != HistoryNetwork.OFFLINE }
            resolved.code
        } catch (_: Exception) {
            capture.lastOnlineNetwork = null
            HistoryNetwork.OFFLINE.code
        }
    }

    private fun getBatteryChangedIntent(context: Context): Intent? {
        return try {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun getForegroundAppPackageName(capture: Capture): String {
        val resolved = getForegroundAppPackageNameFromWindows()
            ?: getForegroundAppPackageNameFromActiveRoot()
            ?: getForegroundAppPackageNameFromUsageEvents()
        return resolved?.also { capture.foregroundPackage = it } ?: capture.foregroundPackage ?: "other"
    }

    private fun getForegroundAppPackageNameFromWindows(): String? {
        var bestPkgName: String? = null
        var bestLayer = Int.MIN_VALUE
        for (window in windows) {
            if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) {
                continue
            }

            val pkgName = window.root?.packageName?.toString() ?: continue
            if (!isIgnoredPackage(pkgName) && window.layer > bestLayer) {
                bestLayer = window.layer
                bestPkgName = pkgName
            }
        }
        return bestPkgName
    }

    private fun getForegroundAppPackageNameFromActiveRoot(): String? {
        val pkgName = rootInActiveWindow?.packageName?.toString() ?: return null
        if (isIgnoredPackage(pkgName)) {
            return null
        }
        return pkgName
    }

    @Suppress("deprecation")
    @SuppressLint("MissingPermission")
    private fun getForegroundAppPackageNameFromUsageEvents(): String? {
        val usageStatsManager = getSystemService(USAGE_STATS_SERVICE) as UsageStatsManager
        val endTime = System.currentTimeMillis()
        val usageEvents = try {
            usageStatsManager.queryEvents(endTime - USAGE_EVENTS_LOOKBACK_MS, endTime)
        } catch (_: SecurityException) {
            return null
        } catch (e: Exception) {
            e.printStackTrace()
            return null
        } ?: return null

        val event = UsageEvents.Event()
        var foregroundPkgName: String? = null
        while (usageEvents.hasNextEvent()) {
            usageEvents.getNextEvent(event)
            val pkgName = event.packageName ?: continue
            if (isIgnoredPackage(pkgName)) {
                continue
            }

            when (event.eventType) {
                UsageEvents.Event.MOVE_TO_FOREGROUND,
                UsageEvents.Event.ACTIVITY_RESUMED -> foregroundPkgName = pkgName
                UsageEvents.Event.MOVE_TO_BACKGROUND,
                UsageEvents.Event.ACTIVITY_PAUSED,
                UsageEvents.Event.ACTIVITY_STOPPED -> {
                    if (foregroundPkgName == pkgName) {
                        foregroundPkgName = null
                    }
                }
            }
        }
        return foregroundPkgName
    }

    private val ignoredPackageRegexes = listOf(
        Regex("""(?i)systemui"""),
        Regex("""(?i)inputmethod"""),
        Regex("""(?i)input_method"""),
        Regex("""(?i)\binput\b.*method"""),
        Regex("""[Ii]nput[Mm]ethod"""),
        Regex("""(?i)sogou.*input|baidu.*input|iflytek.*input"""),
        Regex("""(?i)tencent.*mobileqq.*:tool"""),
    )

    private fun isIgnoredPackage(pkgName: String): Boolean {
        return ignoredPackageRegexes.any { it.containsMatchIn(pkgName) }
    }

    private fun stopCapture() {
        activeCapture = null
        periodic?.cancel(false)
        periodic = null
    }

    private fun isScreenOn(): Boolean {
        val powerManager = getSystemService(POWER_SERVICE) as PowerManager
        if (powerManager.isInteractive) {
            return true
        }

        val displayManager = getSystemService(DISPLAY_SERVICE) as DisplayManager
        val defaultDisplay = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        return when (defaultDisplay?.state) {
            Display.STATE_ON,
            Display.STATE_DOZE,
            Display.STATE_DOZE_SUSPEND -> true
            else -> false
        }
    }

    private fun updateScreenState(capture: Capture): Boolean {
        val screenOn = isScreenOn()
        if (capture.lastScreenOn != screenOn) {
            capture.lastScreenOn = screenOn
            capture.lastScreenChangeMs = SystemClock.elapsedRealtime()
        }
        return screenOn
    }

    private fun isKeyguardLocked(): Boolean {
        val keyguardManager = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
        return keyguardManager.isKeyguardLocked
    }
}
