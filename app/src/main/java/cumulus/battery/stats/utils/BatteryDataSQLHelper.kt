package cumulus.battery.stats.utils

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.SystemClock
import androidx.core.database.sqlite.transaction

class BatteryDataSQLHelper(context: Context) :
    SQLiteOpenHelper(context, "battery_data.db", null, 4) {

    companion object {
        private const val ACTIVE_CHARGING_PAGE_SIZE = 256
        private var instance: BatteryDataSQLHelper? = null

        @Synchronized
        internal fun get(context: Context): BatteryDataSQLHelper =
            instance ?: BatteryDataSQLHelper(context.applicationContext).also { instance = it }
    }

    private val appContext = context.applicationContext
    private val tableName = "BatteryData"
    private val deletedTableName = "DeletedHistorySessions"
    private val columns = arrayOf("timestamp", "packageName", "batteryStatus", "batteryPercentage",
        "batteryPower", "batteryTemperature", "networkType", "powerConnected", "powerEvent",
        "captureId", "pluggedType", "sampleId", "elapsedRealtimeMs", "bootCount")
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
            dataBase.execSQL("ALTER TABLE $tableName RENAME TO BatteryDataLegacy")
            createTable(dataBase)
            val legacyColumns = columns.take(11).joinToString()
            dataBase.execSQL(
                "INSERT INTO $tableName ($legacyColumns) SELECT $legacyColumns FROM BatteryDataLegacy ORDER BY timestamp"
            )
            dataBase.execSQL("DROP TABLE BatteryDataLegacy")
        }
        createDeletedTable(dataBase)
    }

    private fun createTable(dataBase: SQLiteDatabase) {
        val createTableEntries = """
            CREATE TABLE IF NOT EXISTS ${tableName} (
                sampleId INTEGER PRIMARY KEY AUTOINCREMENT,
                timestamp INTEGER NOT NULL,
                packageName TEXT NOT NULL,
                batteryStatus INTEGER NOT NULL,
                batteryPercentage INTEGER NOT NULL,
                batteryPower INTEGER NOT NULL,
                batteryTemperature INTEGER NOT NULL,
                networkType INTEGER NOT NULL DEFAULT 0,
                powerConnected INTEGER NOT NULL DEFAULT -1,
                powerEvent INTEGER NOT NULL DEFAULT 0,
                captureId INTEGER NOT NULL DEFAULT 0,
                pluggedType INTEGER NOT NULL DEFAULT 0,
                elapsedRealtimeMs INTEGER,
                bootCount INTEGER
            )
        """.trimIndent()

        dataBase.execSQL(createTableEntries)
        dataBase.execSQL("CREATE INDEX IF NOT EXISTS BatteryDataTimestamp ON $tableName(timestamp)")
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

        dataBase.execSQL(createDeletedEntries)
    }

    fun optimize() {
        try {
            val dataBase = writableDatabase
            val now = GetTimeStamp()
            val cutoff = now - HISTORY_WINDOW_SECONDS
            val legacyCutoff = legacyClock(now) - HISTORY_WINDOW_SECONDS
            val latest = readLatest(dataBase)
            if (latest == null || allowsHistoryPruning(latest, now, SystemClock.elapsedRealtime(), currentBootCount(appContext))) {
                dataBase.transaction {
                    delete(tableName,
                        "(elapsedRealtimeMs IS NULL AND timestamp < ?) OR (elapsedRealtimeMs IS NOT NULL AND timestamp < ?)",
                        arrayOf(legacyCutoff.toString(), cutoff.toString()))
                    delete(deletedTableName, "lastTimestamp < ?", arrayOf(minOf(cutoff, legacyCutoff).toString()))
                }
            }
            dataBase.execSQL("PRAGMA synchronous = NORMAL")
            dataBase.execSQL("PRAGMA wal_checkpoint(FULL)")
            dataBase.execSQL("PRAGMA optimize")
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun insert(item: BatteryStatsItem): BatteryStatsItem? {
        return try {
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
                put("elapsedRealtimeMs", item.elapsedRealtimeMs)
                put("bootCount", item.bootCount)
            }
            val sampleId = writableDatabase.insertOrThrow(tableName, null, contentValues)
            item.copy(sampleId = sampleId)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    fun insertDeletedSessions(keys: Collection<DeletedSessionKey>) {
        if (keys.isEmpty()) return
        val dataBase = writableDatabase
        createDeletedTable(dataBase)
        dataBase.transaction {
            for (key in keys) {
                execSQL(
                    "INSERT OR IGNORE INTO $deletedTableName (sessionKind, firstTimestamp, lastTimestamp, digest) VALUES (?, ?, ?, ?)",
                    arrayOf<Any>(key.kind.name, key.firstTimestamp, key.lastTimestamp, key.digest)
                )
            }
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
                "sampleId ASC"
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

    private fun readLatest(database: SQLiteDatabase): BatteryStatsItem? =
        database.query(tableName, columns, null, null, null, null, "sampleId DESC", "1").use { cursor ->
            if (cursor.moveToFirst()) cursor.toRecord() else null
        }

    fun readLatest(): BatteryStatsItem? = try {
        readLatest(readableDatabase)
    } catch (e: Exception) {
        e.printStackTrace()
        null
    }

    internal fun readActiveChargingRecords(): List<BatteryStatsItem> = try {
        val records = mutableListOf<BatteryStatsItem>()
        val database = readableDatabase
        while (true) {
            val before = records.lastOrNull()
            val more = database.query(
                tableName, columns, before?.let { "sampleId < ?" },
                before?.let { arrayOf(it.sampleId.toString()) }, null, null,
                "sampleId DESC", ACTIVE_CHARGING_PAGE_SIZE.toString()
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val item = cursor.toRecord()
                    val next = records.lastOrNull()
                    if (!item.isActiveChargingSample() || next != null &&
                        (next.captureId != item.captureId || next.millisSince(item) !in 0L..(HISTORY_GAP_SECONDS * 1000))
                    ) return@use false
                    records.add(item)
                }
                cursor.count == ACTIVE_CHARGING_PAGE_SIZE
            }
            if (!more) break
        }
        records.asReversed()
    } catch (e: Exception) {
        e.printStackTrace()
        emptyList()
    }

    internal fun readRecentRecords(now: Long, windowSeconds: Long): List<BatteryStatsItem> = try {
        readRecentRecords(readableDatabase, now, windowSeconds)
    } catch (e: Exception) {
        e.printStackTrace()
        emptyList()
    }

    private fun readRecentRecords(database: SQLiteDatabase, now: Long, windowSeconds: Long): List<BatteryStatsItem> {
        val legacyNow = legacyClock(now)
        return database.query(
            tableName,
            columns,
            "(elapsedRealtimeMs IS NULL AND timestamp BETWEEN ? AND ?) OR (elapsedRealtimeMs IS NOT NULL AND timestamp >= ?)",
            arrayOf((legacyNow - windowSeconds).toString(), legacyNow.toString(), (now - windowSeconds).toString()),
            null,
            null,
            "sampleId ASC"
        ).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.toRecord()) }
        }
    }

    internal fun readHistorySnapshotInput(now: Long): HistoryDatabaseSnapshot {
        val database = readableDatabase
        return database.transaction(exclusive = false) {
            if (!tableExists(database, tableName)) {
                return@transaction HistoryDatabaseSnapshot(emptyList(), emptySet())
            }
            val cutoff = now - HISTORY_WINDOW_SECONDS
            val legacyCutoff = legacyClock(now) - HISTORY_WINDOW_SECONDS
            val records = readRecentRecords(database, now, HISTORY_WINDOW_SECONDS)
            val deletedSessions = mutableSetOf<DeletedSessionKey>()
            if (tableExists(database, deletedTableName)) {
                database.query(
                    deletedTableName,
                    deletedColumns,
                    "lastTimestamp >= ?",
                    arrayOf(minOf(cutoff, legacyCutoff).toString()),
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
            HistoryDatabaseSnapshot(records, deletedSessions)
        }
    }

    fun deleteAll() {
        val dataBase = writableDatabase
        dataBase.transaction {
            if (tableExists(dataBase, tableName)) delete(tableName, null, null)
            if (tableExists(dataBase, deletedTableName)) delete(deletedTableName, null, null)
        }
    }

    private fun tableExists(dataBase: SQLiteDatabase, name: String): Boolean =
        dataBase.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' AND name=?",
            arrayOf(name)
        ).use { it.moveToFirst() }
}

internal data class HistoryDatabaseSnapshot(
    val records: List<BatteryStatsItem>,
    val deletedSessions: Set<DeletedSessionKey>
)

private fun Cursor.toRecord() = BatteryStatsItem(
    getLong(0), getString(1), getInt(2), getInt(3), getInt(4), getInt(5),
    getInt(6), getInt(7), getInt(8), getLong(9), getInt(10), getLong(11),
    if (isNull(12)) null else getLong(12),
    if (isNull(13)) null else getInt(13)
)
