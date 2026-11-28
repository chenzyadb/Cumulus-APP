package cumulus.battery.stats.objects

import android.content.Context
import android.os.Handler
import android.os.Looper
import cumulus.battery.stats.utils.BatteryDataSQLHelper
import cumulus.battery.stats.utils.BatteryHistoryLoader
import cumulus.battery.stats.utils.BatteryStatsItem
import cumulus.battery.stats.utils.DeletedSessionKey
import cumulus.battery.stats.utils.GetTimeStamp
import cumulus.battery.stats.utils.HistorySnapshotStore
import java.util.concurrent.Executors

object BatteryStatsRecorder {
    @Volatile private var sqlHelper: BatteryDataSQLHelper? = null
    @Volatile private var history: HistorySnapshotStore? = null
    private val writer = Executors.newSingleThreadExecutor()
    @Volatile private var captureId = 0L

    @Synchronized
    fun init(context: Context) {
        if (sqlHelper == null) {
            history = BatteryHistoryLoader.get(context)
            sqlHelper = BatteryDataSQLHelper(context.applicationContext)
        }
    }

    fun startCapture() { captureId = System.currentTimeMillis() }

    fun addItem(packageName: String, batteryStatus: Int, batteryPercentage: Int,
        batteryPower: Int, batteryTemperature: Int, networkType: Int = 0,
        powerConnected: Int = -1, powerEvent: Int = 0, timestamp: Long = GetTimeStamp(),
        pluggedType: Int = 0) {
        val item = BatteryStatsItem(timestamp, packageName, batteryStatus, batteryPercentage,
            batteryPower, batteryTemperature, networkType, powerConnected, powerEvent, captureId,
            pluggedType)
        writer.execute {
            if (sqlHelper?.insert(item) == true) history?.committed(item)
        }
    }

    fun getRecords(): MutableList<BatteryStatsItem> = sqlHelper?.readAll() ?: mutableListOf()
    fun getLatestRecord(): BatteryStatsItem? = sqlHelper?.readLatest()
    fun optimize() { writer.execute { sqlHelper?.optimize() } }
    fun deleteHistoryData(context: Context, onComplete: (Boolean) -> Unit) {
        init(context)
        val store = BatteryHistoryLoader.get(context)
        store.beginClear()
        writer.execute {
            val succeeded = try {
                checkNotNull(sqlHelper).deleteAll()
                true
            } catch (e: Exception) {
                e.printStackTrace()
                false
            } finally {
                store.finishClear()
            }
            Handler(Looper.getMainLooper()).post { onComplete(succeeded) }
        }
    }

    fun deleteHistorySessions(
        context: Context,
        keys: Collection<DeletedSessionKey>,
        onComplete: (Boolean) -> Unit
    ) {
        if (keys.isEmpty()) {
            Handler(Looper.getMainLooper()).post { onComplete(true) }
            return
        }
        init(context)
        val store = BatteryHistoryLoader.get(context)
        val batch = keys.toList()
        store.beginClear()
        writer.execute {
            val succeeded = try {
                checkNotNull(sqlHelper).insertDeletedSessions(batch)
                true
            } catch (e: Exception) {
                e.printStackTrace()
                false
            } finally {
                store.finishClear()
            }
            Handler(Looper.getMainLooper()).post { onComplete(succeeded) }
        }
    }
}
