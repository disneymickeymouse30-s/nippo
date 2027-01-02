package jp.nippo.unko

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import jp.nippo.core.Fix
import jp.nippo.core.LatLng
import jp.nippo.core.SegmentType
import jp.nippo.core.Segmenter
import jp.nippo.core.TripResult

/** [endedAt] が null の運行は記録中。判定の設定は、後から変えても過去の記録が変わらないよう運行ごとに持つ。 */
data class Trip(
    val id: Long,
    val startedAt: Long,
    val endedAt: Long?,
    val stopMinutes: Int,
    val restartMeters: Int,
    val distanceM: Double,
    val driveMs: Long,
    val stopMs: Long,
    val vehicle: String?,
) {
    val config get() = configOf(stopMinutes, restartMeters)
}

/**
 * 測位の生データだけを保存し、走行と停車の区間はそこから計算する。
 * 途中でアプリが落ちても、保存済みの測位から同じ区間を復元できる。
 */
class Db(context: Context) : SQLiteOpenHelper(context, "unko.db", null, 3) {
    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE trip(
                id INTEGER PRIMARY KEY AUTOINCREMENT, startedAt INTEGER NOT NULL, endedAt INTEGER,
                stopMinutes INTEGER NOT NULL, restartMeters INTEGER NOT NULL,
                distanceM REAL NOT NULL DEFAULT 0, driveMs INTEGER NOT NULL DEFAULT 0, stopMs INTEGER NOT NULL DEFAULT 0)""",
        )
        db.execSQL(
            """CREATE TABLE point(
                tripId INTEGER NOT NULL REFERENCES trip(id) ON DELETE CASCADE, t INTEGER NOT NULL,
                lat REAL NOT NULL, lng REAL NOT NULL, acc REAL NOT NULL, PRIMARY KEY(tripId, t)) WITHOUT ROWID""",
        )
        createLog(db)
        addNames(db)
    }

    private fun createLog(db: SQLiteDatabase) =
        db.execSQL("CREATE TABLE log(t INTEGER NOT NULL, text TEXT NOT NULL, PRIMARY KEY(t, text)) WITHOUT ROWID")

    /** 車種、登録した地点、調べた住所。住所は通った場所の記録でもあるので、運行を削除すると一緒に消す。 */
    private fun addNames(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE trip ADD COLUMN vehicle TEXT")
        db.execSQL("CREATE TABLE place(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, lat REAL NOT NULL, lng REAL NOT NULL)")
        db.execSQL(
            """CREATE TABLE address(
                tripId INTEGER NOT NULL REFERENCES trip(id) ON DELETE CASCADE,
                spot INTEGER NOT NULL, text TEXT NOT NULL, PRIMARY KEY(tripId, spot)) WITHOUT ROWID""",
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createLog(db)
        if (oldVersion < 3) {
            addNames(db)
            // 合計の数え方をこの版で変えたので、これまでの運行も計算し直す。
            trips("endedAt IS NOT NULL", db = db).forEach { saveTotals(it, compute(it, 0, db), db) }
        }
    }

    fun places(): List<Place> =
        readableDatabase.query("place", arrayOf("id", "name", "lat", "lng"), null, null, null, null, "id")
            .use { c -> c.map { Place(getLong(0), getString(1), LatLng(getDouble(2), getDouble(3))) } }

    fun addPlace(name: String, pos: LatLng) {
        writableDatabase.insertOrThrow(
            "place", null,
            ContentValues().apply {
                put("name", name)
                put("lat", pos.lat)
                put("lng", pos.lng)
            },
        )
    }

    fun renamePlace(id: Long, name: String) {
        writableDatabase.update("place", ContentValues().apply { put("name", name) }, "id=?", arrayOf(id.toString()))
    }

    fun deletePlace(id: Long) {
        writableDatabase.delete("place", "id=?", arrayOf(id.toString()))
    }

    /** 運行ごとに控えた住所。キーは [spotKey]。 */
    fun addresses(tripId: Long): Map<Long, String> =
        readableDatabase.query("address", arrayOf("spot", "text"), "tripId=?", arrayOf(tripId.toString()), null, null, null)
            .use { c -> c.map { getLong(0) to getString(1) }.toMap() }

    fun saveAddress(tripId: Long, spot: Long, text: String) {
        // 調べている間に運行が削除されていたら、何もしない。
        writableDatabase.execSQL(
            "INSERT OR REPLACE INTO address(tripId, spot, text) SELECT id, ?, ? FROM trip WHERE id=?",
            arrayOf<Any>(spot, text, tripId),
        )
    }

    fun setVehicle(tripId: Long, vehicle: String?) {
        writableDatabase.update("trip", ContentValues().apply { put("vehicle", vehicle) }, "id=?", arrayOf(tripId.toString()))
    }

    fun log(line: LogLine) {
        writableDatabase.execSQL("INSERT OR IGNORE INTO log(t, text) VALUES(?, ?)", arrayOf<Any>(line.timeMs, line.text))
    }

    /** 新しい順。 */
    fun logs(): List<LogLine> =
        readableDatabase.query("log", arrayOf("t", "text"), null, null, null, null, "t DESC")
            .use { c -> c.map { LogLine(getLong(0), getString(1)) } }

    fun pruneLogs(beforeMs: Long) {
        writableDatabase.delete("log", "t < ?", arrayOf(beforeMs.toString()))
    }

    fun startTrip(startedAt: Long, stopMinutes: Int, restartMeters: Int, vehicle: String? = null): Trip {
        val id = writableDatabase.insertOrThrow(
            "trip", null,
            ContentValues().apply {
                put("startedAt", startedAt)
                put("stopMinutes", stopMinutes)
                put("restartMeters", restartMeters)
                put("vehicle", vehicle)
            },
        )
        return checkNotNull(trip(id))
    }

    fun addPoint(tripId: Long, f: Fix) {
        writableDatabase.insertWithOnConflict(
            "point", null,
            ContentValues().apply {
                put("tripId", tripId)
                put("t", f.timeMs)
                put("lat", f.lat)
                put("lng", f.lng)
                put("acc", f.accuracyM)
            },
            SQLiteDatabase.CONFLICT_IGNORE,
        )
    }

    fun finishTrip(trip: Trip, endedAt: Long): TripResult {
        val ended = trip.copy(endedAt = maxOf(endedAt, trip.startedAt))
        return compute(ended, 0).also { saveTotals(ended, it, writableDatabase) }
    }

    /** 終了した運行の終了時刻と合計を保存する。 */
    private fun saveTotals(ended: Trip, r: TripResult, db: SQLiteDatabase) {
        db.update(
            "trip",
            ContentValues().apply {
                put("endedAt", ended.endedAt)
                put("distanceM", r.distanceM)
                put("driveMs", r.totalMs(SegmentType.DRIVE, 0))
                put("stopMs", r.totalMs(SegmentType.STOP, 0))
            },
            "id=?", arrayOf(ended.id.toString()),
        )
    }

    fun deleteTrip(id: Long) {
        writableDatabase.delete("trip", "id=? AND endedAt IS NOT NULL", arrayOf(id.toString()))
    }

    fun trip(id: Long) = trips("id=?", id.toString()).firstOrNull()
    fun activeTrip() = trips("endedAt IS NULL").firstOrNull()
    fun allTrips() = trips("1")

    /** 期間内に始まり、終了した運行を古い順に。 */
    fun finishedTrips(fromMs: Long, toMs: Long) =
        trips("endedAt IS NOT NULL AND startedAt>=? AND startedAt<?", fromMs.toString(), toMs.toString()).asReversed()

    private fun trips(where: String, vararg args: String, db: SQLiteDatabase = readableDatabase): List<Trip> =
        db.query("trip", null, where, args, null, null, "startedAt DESC").use { c ->
            c.map {
                Trip(
                    id = getLong(getColumnIndexOrThrow("id")),
                    startedAt = getLong(getColumnIndexOrThrow("startedAt")),
                    endedAt = getColumnIndexOrThrow("endedAt").let { if (isNull(it)) null else getLong(it) },
                    stopMinutes = getInt(getColumnIndexOrThrow("stopMinutes")),
                    restartMeters = getInt(getColumnIndexOrThrow("restartMeters")),
                    distanceM = getDouble(getColumnIndexOrThrow("distanceM")),
                    driveMs = getLong(getColumnIndexOrThrow("driveMs")),
                    stopMs = getLong(getColumnIndexOrThrow("stopMs")),
                    vehicle = getString(getColumnIndexOrThrow("vehicle")),
                )
            }
        }

    fun points(tripId: Long, db: SQLiteDatabase = readableDatabase): List<Fix> =
        db.query(
            "point", arrayOf("t", "lat", "lng", "acc"), "tripId=?", arrayOf(tripId.toString()), null, null, "t",
        ).use { c -> c.map { Fix(getLong(0), getDouble(1), getDouble(2), getFloat(3)) } }

    fun compute(trip: Trip, nowMs: Long, db: SQLiteDatabase = readableDatabase): TripResult =
        Segmenter.run(trip.startedAt, trip.endedAt, nowMs, points(trip.id, db), trip.config)

    private inline fun <T> Cursor.map(row: Cursor.() -> T): List<T> = buildList { while (moveToNext()) add(row()) }
}
