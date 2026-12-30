package jp.nippo.unko

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import jp.nippo.core.Fix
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
) {
    val config get() = configOf(stopMinutes, restartMeters)
}

/**
 * 測位の生データだけを保存し、走行と停車の区間はそこから計算する。
 * 途中でアプリが落ちても、保存済みの測位から同じ区間を復元できる。
 */
class Db(context: Context) : SQLiteOpenHelper(context, "unko.db", null, 2) {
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
    }

    private fun createLog(db: SQLiteDatabase) =
        db.execSQL("CREATE TABLE log(t INTEGER NOT NULL, text TEXT NOT NULL, PRIMARY KEY(t, text)) WITHOUT ROWID")

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createLog(db)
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

    fun startTrip(startedAt: Long, stopMinutes: Int, restartMeters: Int): Trip {
        val id = writableDatabase.insertOrThrow(
            "trip", null,
            ContentValues().apply {
                put("startedAt", startedAt)
                put("stopMinutes", stopMinutes)
                put("restartMeters", restartMeters)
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

    fun finishTrip(trip: Trip, endedAt: Long) {
        val end = maxOf(endedAt, trip.startedAt)
        val r = compute(trip.copy(endedAt = end), end)
        writableDatabase.update(
            "trip",
            ContentValues().apply {
                put("endedAt", end)
                put("distanceM", r.distanceM)
                put("driveMs", r.driveMs)
                put("stopMs", r.stopMs)
            },
            "id=?", arrayOf(trip.id.toString()),
        )
    }

    fun deleteTrip(id: Long) {
        writableDatabase.delete("trip", "id=? AND endedAt IS NOT NULL", arrayOf(id.toString()))
    }

    fun trip(id: Long) = trips("id=?", id.toString()).firstOrNull()
    fun activeTrip() = trips("endedAt IS NULL").firstOrNull()
    fun allTrips() = trips("1")

    private fun trips(where: String, vararg args: String): List<Trip> =
        readableDatabase.query("trip", null, where, args, null, null, "startedAt DESC").use { c ->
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
                )
            }
        }

    fun points(tripId: Long): List<Fix> =
        readableDatabase.query(
            "point", arrayOf("t", "lat", "lng", "acc"), "tripId=?", arrayOf(tripId.toString()), null, null, "t",
        ).use { c -> c.map { Fix(getLong(0), getDouble(1), getDouble(2), getFloat(3)) } }

    fun compute(trip: Trip, nowMs: Long): TripResult =
        Segmenter.run(trip.startedAt, trip.endedAt, nowMs, points(trip.id), trip.config)

    private inline fun <T> Cursor.map(row: Cursor.() -> T): List<T> = buildList { while (moveToNext()) add(row()) }
}
