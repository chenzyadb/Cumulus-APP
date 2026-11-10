package cumulus.battery.stats.objects

import android.content.Context
import cumulus.battery.stats.utils.BatteryDataSQLHelper
import cumulus.battery.stats.utils.BatteryStatsItem
import cumulus.battery.stats.utils.GetTimeStamp
import java.util.concurrent.Executors

object BatteryStatsRecorder {
    @Volatile private var sqlHelper: BatteryDataSQLHelper? = null
    private val writer = Executors.newSingleThreadExecutor()
    @Volatile private var captureId = 0L

    @Synchronized
    fun init(context: Context) {
        if (sqlHelper == null) sqlHelper = BatteryDataSQLHelper(context.applicationContext)
    }

    fun startCapture() { captureId = System.currentTimeMillis() }

    fun addItem(packageName: String, batteryStatus: Int, batteryPercentage: Int,
        batteryPower: Int, batteryTemperature: Int, networkType: Int = 0,
        powerConnected: Int = -1, powerEvent: Int = 0, timestamp: Long = GetTimeStamp()) {
        val item = BatteryStatsItem(timestamp, packageName, batteryStatus, batteryPercentage,
            batteryPower, batteryTemperature, networkType, powerConnected, powerEvent, captureId)
        writer.execute { sqlHelper?.insert(item) }
    }

    fun getRecords(): MutableList<BatteryStatsItem> = sqlHelper?.readAll() ?: mutableListOf()
    fun getLatestRecord(): BatteryStatsItem? = sqlHelper?.readLatest()
    fun optimize() { writer.execute { sqlHelper?.optimize() } }
    fun deleteHistoryData() { writer.execute { sqlHelper?.deleteAll() } }
}
