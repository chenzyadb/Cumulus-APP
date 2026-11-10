package cumulus.battery.stats.utils

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class BatteryDataSQLHelper(context: Context) :
    SQLiteOpenHelper(context, "battery_data.db", null, 2) {

    private val tableName = "BatteryData"

    override fun onCreate(dataBase: SQLiteDatabase?) {
        if (dataBase != null) {
            createTable(dataBase)
        }
    }

    override fun onUpgrade(dataBase: SQLiteDatabase?, oldVersion: Int, newVersion: Int) {
        if (dataBase == null) return
        val exists = dataBase.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name=?",
            arrayOf(tableName)).use { it.moveToFirst() }
        if (!exists) { createTable(dataBase); return }
        val columns = dataBase.rawQuery("PRAGMA table_info($tableName)", null).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name"))) }
        }
        for ((name, default) in mapOf("networkType" to 0, "powerConnected" to -1, "powerEvent" to 0, "captureId" to 0)) {
            if (name !in columns) dataBase.execSQL("ALTER TABLE $tableName ADD COLUMN $name INTEGER NOT NULL DEFAULT $default")
        }
    }

    fun createTable(dataBase: SQLiteDatabase) {
        val createTableEntries = """
            CREATE TABLE IF NOT EXISTS ${tableName} (
                timestamp INTEGER PRIMARY KEY,
                packageName TEXT NOT NULL,
                batteryStatus INTEGER NOT NULL,
                batteryPercentage INTEGER NOT NULL,
                batteryPower INTEGER NOT NULL,
                batteryTemperature INTEGER NOT NULL,
                networkType INTEGER NOT NULL DEFAULT 0,
                powerConnected INTEGER NOT NULL DEFAULT -1,
                powerEvent INTEGER NOT NULL DEFAULT 0,
                captureId INTEGER NOT NULL DEFAULT 0
            )
        """.trimIndent()

        try {
            dataBase.execSQL(createTableEntries)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun optimize() {
        try {
            val dataBase = writableDatabase
            val outOfDateTimeStamp = (GetTimeStamp() - (7L * 24L * 3600L)).toString()
            dataBase.execSQL("DELETE FROM ${tableName} WHERE timestamp < ${outOfDateTimeStamp}")
            dataBase.execSQL("PRAGMA synchronous = NORMAL")
            dataBase.execSQL("PRAGMA wal_checkpoint(FULL)")
            dataBase.execSQL("PRAGMA optimize")
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    @Synchronized
    fun insert(item: BatteryStatsItem) {
        val dataBase = writableDatabase
        createTable(dataBase)

        try {
            val existing = dataBase.query(tableName, arrayOf("powerEvent"), "timestamp = ?",
                arrayOf(item.timestamp.toString()), null, null, null).use {
                if (it.moveToFirst()) it.getInt(0) else 0
            }
            if (existing != 0 && item.powerEvent == 0) return
            val contentValues = ContentValues()
            contentValues.apply {
                put("timestamp", item.timestamp)
                put("packageName", item.packageName)
                put("batteryStatus", item.batteryStatus)
                put("batteryPercentage", item.batteryPercentage)
                put("batteryPower", item.batteryPower)
                put("batteryTemperature", item.batteryTemperature)
                put("networkType", item.networkType)
                put("powerConnected", item.powerConnected)
                put("powerEvent", item.powerEvent)
                put("captureId", item.captureId)
            }
            dataBase.insertWithOnConflict(
                tableName,
                null,
                contentValues,
                SQLiteDatabase.CONFLICT_REPLACE
            )
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun readAll(): MutableList<BatteryStatsItem>? {
        try {
            val records: MutableList<BatteryStatsItem> = mutableListOf()
            readableDatabase.query(
                tableName,
                null,
                null,
                null,
                null,
                null,
                "timestamp ASC"
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val item = cursor.toRecord()
                    records.add(item)
                }
            }
            return records
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return null
    }

    fun readLatest(): BatteryStatsItem? {
        try {
            readableDatabase.query(
                tableName,
                null,
                null,
                null,
                null,
                null,
                "timestamp DESC",
                "1"
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    val item = cursor.toRecord()
                    return item
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return null
    }

    fun readHistory(now: Long): List<BatteryStatsItem> {
        val database = readableDatabase
        database.beginTransactionNonExclusive()
        try {
            val exists = database.rawQuery(
                "SELECT name FROM sqlite_master WHERE type='table' AND name=?", arrayOf(tableName)
            ).use { it.moveToFirst() }
            if (!exists) return emptyList()
            val records = mutableListOf<BatteryStatsItem>()
            database.query(tableName, null, "timestamp >= ? AND timestamp <= ?",
                arrayOf((now - HISTORY_WINDOW_SECONDS).toString(), now.toString()),
                null, null, "timestamp ASC").use { cursor ->
                while (cursor.moveToNext()) records.add(cursor.toRecord())
            }
            database.setTransactionSuccessful()
            return records
        } finally {
            database.endTransaction()
        }
    }

    fun deleteAll() {
        try {
            writableDatabase.delete(tableName, null, null)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}

private fun Cursor.toRecord() = BatteryStatsItem(
    getLong(getColumnIndexOrThrow("timestamp")), getString(getColumnIndexOrThrow("packageName")),
    getInt(getColumnIndexOrThrow("batteryStatus")), getInt(getColumnIndexOrThrow("batteryPercentage")),
    getInt(getColumnIndexOrThrow("batteryPower")), getInt(getColumnIndexOrThrow("batteryTemperature")),
    getInt(getColumnIndexOrThrow("networkType")), getInt(getColumnIndexOrThrow("powerConnected")),
    getInt(getColumnIndexOrThrow("powerEvent")), getLong(getColumnIndexOrThrow("captureId"))
)
