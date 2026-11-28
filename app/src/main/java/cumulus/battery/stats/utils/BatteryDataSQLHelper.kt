package cumulus.battery.stats.utils

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class BatteryDataSQLHelper(context: Context) :
    SQLiteOpenHelper(context, "battery_data.db", null, 3) {

    private val tableName = "BatteryData"
    private val deletedTableName = "DeletedHistorySessions"
    private val columns = arrayOf("timestamp", "packageName", "batteryStatus", "batteryPercentage",
        "batteryPower", "batteryTemperature", "networkType", "powerConnected", "powerEvent",
        "captureId", "pluggedType")
    private val deletedColumns = arrayOf("sessionKind", "firstTimestamp", "lastTimestamp", "digest")

    override fun onCreate(dataBase: SQLiteDatabase?) {
        if (dataBase != null) {
            createTable(dataBase)
            createDeletedTable(dataBase)
        }
    }

    override fun onUpgrade(dataBase: SQLiteDatabase?, oldVersion: Int, newVersion: Int) {
        if (dataBase == null) return
        if (!tableExists(dataBase, tableName)) {
            createTable(dataBase)
        } else {
            val existingColumns = dataBase.rawQuery("PRAGMA table_info($tableName)", null).use { cursor ->
                buildSet { while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name"))) }
            }
            val migrations = mapOf(
                "networkType" to 0,
                "powerConnected" to -1,
                "powerEvent" to 0,
                "captureId" to 0,
                "pluggedType" to 0
            )
            for ((name, default) in migrations) {
                if (name !in existingColumns) {
                    dataBase.execSQL("ALTER TABLE $tableName ADD COLUMN $name INTEGER NOT NULL DEFAULT $default")
                }
            }
        }
        createDeletedTable(dataBase)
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
                captureId INTEGER NOT NULL DEFAULT 0,
                pluggedType INTEGER NOT NULL DEFAULT 0
            )
        """.trimIndent()

        try {
            dataBase.execSQL(createTableEntries)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun createDeletedTable(dataBase: SQLiteDatabase) {
        val createDeletedEntries = """
            CREATE TABLE IF NOT EXISTS ${deletedTableName} (
                sessionKind TEXT NOT NULL,
                firstTimestamp INTEGER NOT NULL,
                lastTimestamp INTEGER NOT NULL,
                digest TEXT NOT NULL,
                PRIMARY KEY (sessionKind, firstTimestamp, lastTimestamp, digest)
            )
        """.trimIndent()

        try {
            dataBase.execSQL(createDeletedEntries)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun optimize() {
        try {
            val dataBase = writableDatabase
            val cutoff = GetTimeStamp() - HISTORY_WINDOW_SECONDS
            if (tableExists(dataBase, tableName)) {
                dataBase.execSQL("DELETE FROM ${tableName} WHERE timestamp < ${cutoff}")
            }
            if (tableExists(dataBase, deletedTableName)) {
                dataBase.execSQL("DELETE FROM ${deletedTableName} WHERE lastTimestamp < ${cutoff}")
            }
            dataBase.execSQL("PRAGMA synchronous = NORMAL")
            dataBase.execSQL("PRAGMA wal_checkpoint(FULL)")
            dataBase.execSQL("PRAGMA optimize")
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    @Synchronized
    fun insert(item: BatteryStatsItem): Boolean {
        val dataBase = writableDatabase
        createTable(dataBase)

        return try {
            val existing = dataBase.query(tableName, arrayOf("powerEvent"), "timestamp = ?",
                arrayOf(item.timestamp.toString()), null, null, null).use {
                if (it.moveToFirst()) it.getInt(0) else 0
            }
            if (existing != 0 && item.powerEvent == 0) return false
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
                put("pluggedType", item.pluggedType)
            }
            dataBase.insertWithOnConflict(
                tableName,
                null,
                contentValues,
                SQLiteDatabase.CONFLICT_REPLACE
            ) != -1L
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun insertDeletedSessions(keys: Collection<DeletedSessionKey>) {
        if (keys.isEmpty()) return
        val dataBase = writableDatabase
        createDeletedTable(dataBase)
        dataBase.beginTransaction()
        try {
            for (key in keys) {
                val values = ContentValues().apply {
                    put("sessionKind", key.kind.name)
                    put("firstTimestamp", key.firstTimestamp)
                    put("lastTimestamp", key.lastTimestamp)
                    put("digest", key.digest)
                }
                dataBase.insertWithOnConflict(
                    deletedTableName,
                    null,
                    values,
                    SQLiteDatabase.CONFLICT_IGNORE
                )
            }
            dataBase.setTransactionSuccessful()
        } finally {
            dataBase.endTransaction()
        }
    }

    fun readAll(): MutableList<BatteryStatsItem>? {
        try {
            val records: MutableList<BatteryStatsItem> = mutableListOf()
            readableDatabase.query(
                tableName,
                columns,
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
                columns,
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

    fun readHistorySnapshotInput(now: Long): HistoryDatabaseSnapshot {
        val database = readableDatabase
        database.beginTransactionNonExclusive()
        try {
            if (!tableExists(database, tableName)) {
                database.setTransactionSuccessful()
                return HistoryDatabaseSnapshot(emptyList(), emptySet())
            }
            val cutoff = (now - HISTORY_WINDOW_SECONDS).toString()
            val records = mutableListOf<BatteryStatsItem>()
            database.query(
                tableName,
                columns,
                "timestamp >= ? AND timestamp <= ?",
                arrayOf(cutoff, now.toString()),
                null,
                null,
                "timestamp ASC"
            ).use { cursor ->
                while (cursor.moveToNext()) records.add(cursor.toRecord())
            }
            val deletedSessions = mutableSetOf<DeletedSessionKey>()
            if (tableExists(database, deletedTableName)) {
                database.query(
                    deletedTableName,
                    deletedColumns,
                    "lastTimestamp >= ?",
                    arrayOf(cutoff),
                    null,
                    null,
                    null
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val kind = SessionKind.entries.firstOrNull { it.name == cursor.getString(0) } ?: continue
                        deletedSessions.add(
                            DeletedSessionKey(
                                kind = kind,
                                firstTimestamp = cursor.getLong(1),
                                lastTimestamp = cursor.getLong(2),
                                digest = cursor.getString(3)
                            )
                        )
                    }
                }
            }
            database.setTransactionSuccessful()
            return HistoryDatabaseSnapshot(records, deletedSessions)
        } finally {
            database.endTransaction()
        }
    }

    fun deleteAll() {
        val dataBase = writableDatabase
        dataBase.beginTransaction()
        try {
            if (tableExists(dataBase, tableName)) dataBase.delete(tableName, null, null)
            if (tableExists(dataBase, deletedTableName)) dataBase.delete(deletedTableName, null, null)
            dataBase.setTransactionSuccessful()
        } finally {
            dataBase.endTransaction()
        }
    }

    private fun tableExists(dataBase: SQLiteDatabase, name: String): Boolean =
        dataBase.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' AND name=?",
            arrayOf(name)
        ).use { it.moveToFirst() }
}

data class HistoryDatabaseSnapshot(
    val records: List<BatteryStatsItem>,
    val deletedSessions: Set<DeletedSessionKey>
)

private fun Cursor.toRecord() = BatteryStatsItem(
    getLong(0), getString(1), getInt(2), getInt(3), getInt(4), getInt(5),
    getInt(6), getInt(7), getInt(8), getLong(9), getInt(10)
)
