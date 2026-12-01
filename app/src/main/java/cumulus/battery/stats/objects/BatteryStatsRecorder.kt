package cumulus.battery.stats.objects

import android.content.Context
import android.database.sqlite.SQLiteException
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

    @Synchronized
    fun init(context: Context) {
        if (sqlHelper == null) {
            history = BatteryHistoryLoader.get(context)
            sqlHelper = BatteryDataSQLHelper.get(context)
        }
    }

    fun addItem(item: BatteryStatsItem) {
        writer.execute {
            sqlHelper?.insert(item)?.let { history?.committed(it) }
        }
    }

    fun getRecords(): MutableList<BatteryStatsItem> = sqlHelper?.readAll() ?: mutableListOf()
    fun getLatestRecord(): BatteryStatsItem? = sqlHelper?.readLatest()
    internal fun getActiveChargingRecords(): List<BatteryStatsItem> = sqlHelper?.readActiveChargingRecords().orEmpty()
    internal fun getRecentRecords(windowSeconds: Long): List<BatteryStatsItem> =
        sqlHelper?.readRecentRecords(GetTimeStamp(), windowSeconds).orEmpty()
    fun optimize() { writer.execute { sqlHelper?.optimize() } }
    internal fun deleteHistoryData(context: Context, onComplete: (Boolean) -> Unit) {
        mutateHistory(context, clearVisible = true, onComplete = onComplete) { it.deleteAll() }
    }

    /** Hides sessions without removing their samples. Calls [onComplete] on the main thread. */
    internal fun deleteHistorySessions(
        context: Context,
        keys: Collection<DeletedSessionKey>,
        onComplete: (Boolean) -> Unit
    ) {
        if (keys.isEmpty()) {
            Handler(Looper.getMainLooper()).post { onComplete(true) }
            return
        }
        val batch = keys.toList()
        mutateHistory(context, clearVisible = false, deletedKeys = batch, onComplete = onComplete) {
            it.insertDeletedSessions(batch)
        }
    }

    private fun mutateHistory(
        context: Context,
        clearVisible: Boolean,
        deletedKeys: Collection<DeletedSessionKey> = emptyList(),
        onComplete: (Boolean) -> Unit,
        action: (BatteryDataSQLHelper) -> Unit
    ) {
        init(context)
        val store = BatteryHistoryLoader.get(context)
        store.beginMutation(clearVisible = clearVisible)
        writer.execute {
            var succeeded = false
            try {
                action(checkNotNull(sqlHelper))
                succeeded = true
            } catch (e: SQLiteException) {
                e.printStackTrace()
            } finally {
                store.finishMutation(succeeded, deletedKeys)
            }
            Handler(Looper.getMainLooper()).post { onComplete(succeeded) }
        }
    }
}
