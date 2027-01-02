package jp.nippo.unko

import android.Manifest
import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import jp.nippo.core.Fix
import jp.nippo.core.SegmentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class RecordingTest {
    private val context = ApplicationProvider.getApplicationContext<App>()

    /** 5分走って8分止まる運行。 */
    private fun seed(start: Long): Trip {
        val trip = context.db.startTrip(start, 5, 30)
        for (i in 0..390) {
            val x = minOf(i, 150) * 20.0
            context.db.addPoint(trip.id, Fix(start + i * 2000L, 35.0, 139.0 + x / 91_000, 8f))
        }
        return trip
    }

    private fun waitFor(check: () -> Boolean) {
        repeat(1000) { // ほかのビルドと同時に動くと遅くなるので、長めに待つ
            shadowOf(Looper.getMainLooper()).idle()
            if (check()) return
            Thread.sleep(20)
        }
        throw AssertionError("時間内に条件を満たさない")
    }

    @Test fun `終了すると集計が保存される`() {
        val start = 1_800_000_000_000
        val trip = seed(start)
        context.db.finishTrip(trip, start + 780_000)
        val saved = context.db.trip(trip.id)!!
        assertNull(context.db.activeTrip())
        assertEquals(780_000, saved.driveMs + saved.stopMs)
        assertEquals(3000.0, saved.distanceM, 40.0)
        assertEquals(480_000.0, saved.stopMs.toDouble(), 4_000.0)
    }

    @Test fun `記録中の運行は削除できず、終了後は測位ごと消える`() {
        val trip = seed(1_800_000_000_000)
        context.db.deleteTrip(trip.id)
        assertNotNull(context.db.trip(trip.id))
        context.db.finishTrip(trip, trip.startedAt + 780_000)
        context.db.deleteTrip(trip.id)
        assertEquals(0, context.db.points(trip.id).size)
    }

    /** 配布済みの版が作ったデータベースを、当時の定義のまま用意する。 */
    private fun upgradeFrom(version: Int) {
        val file = context.getDatabasePath("unko.db")
        context.db.close()
        file.delete()
        file.parentFile!!.mkdirs()
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null).use {
            it.execSQL(
                "CREATE TABLE trip(id INTEGER PRIMARY KEY AUTOINCREMENT, startedAt INTEGER NOT NULL, endedAt INTEGER, " +
                    "stopMinutes INTEGER NOT NULL, restartMeters INTEGER NOT NULL, distanceM REAL NOT NULL DEFAULT 0, " +
                    "driveMs INTEGER NOT NULL DEFAULT 0, stopMs INTEGER NOT NULL DEFAULT 0)",
            )
            it.execSQL(
                "CREATE TABLE point(tripId INTEGER NOT NULL REFERENCES trip(id) ON DELETE CASCADE, t INTEGER NOT NULL, " +
                    "lat REAL NOT NULL, lng REAL NOT NULL, acc REAL NOT NULL, PRIMARY KEY(tripId, t)) WITHOUT ROWID",
            )
            if (version >= 2) it.execSQL("CREATE TABLE log(t INTEGER NOT NULL, text TEXT NOT NULL, PRIMARY KEY(t, text)) WITHOUT ROWID")
            // 5分走って3km先で止まった運行、GPSが一度も届かなかった運行、記録中の運行。
            it.execSQL("INSERT INTO trip VALUES(7, 1800000000000, 1800000790000, 5, 30, 3012.3, 301234, 488766)")
            for (i in 0..390) it.execSQL("INSERT INTO point VALUES(7, ${1_800_000_000_000 + i * 2000L}, 35.0, ${139.0 + minOf(i, 150) * 20 / 91_085.0}, 8)")
            it.execSQL("INSERT INTO trip VALUES(8, 1800010000000, 1800010090000, 5, 30, 0, 90000, 0)")
            it.execSQL("INSERT INTO trip(id, startedAt, stopMinutes, restartMeters) VALUES(9, 1800020000000, 5, 30)")
            it.version = version
        }
        Db(context).use {
            val trip = it.trip(7)!!
            assertEquals(1_800_000_790_000, trip.endedAt)
            assertEquals("合計は新しい数え方に直る", listOf(3000.0, 300_000L, 480_000L), listOf(trip.distanceM, trip.driveMs, trip.stopMs))
            assertNull(trip.vehicle)
            assertEquals(391, it.points(7).size)
            assertEquals("時計の表示では2分の差", 120_000, it.trip(8)!!.driveMs)
            assertEquals(9L, it.activeTrip()!!.id)
            it.log(LogLine(1, "a"))
            it.log(LogLine(1, "a"))
            assertEquals(1, it.logs().size)
            it.setVehicle(7, "2tトラック")
            assertEquals("2tトラック", it.trip(7)!!.vehicle)
            it.addPlace("本社", jp.nippo.core.LatLng(35.0, 139.0))
            it.saveAddress(7, 1, "東京都")
            assertEquals(1, it.places().size)
            assertEquals(mapOf(1L to "東京都"), it.addresses(7))
        }
    }

    @Test fun `0_3までの版から更新しても履歴が残る`() = upgradeFrom(1)
    @Test fun `0_4の版から更新しても履歴が残る`() = upgradeFrom(2)

    @Test fun `Googleの位置が届かなければ端末のGPSで記録する`() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val trip = context.db.startTrip(System.currentTimeMillis() - 1000, 5, 30)
        val lm = shadowOf(context.getSystemService(android.location.LocationManager::class.java))
        lm.setProviderEnabled("gps", true)
        val controller = Robolectric.buildService(RecordingService::class.java).create()
        controller.get().onStartCommand(null, 0, 1)
        waitFor { RecordingService.state.value != null }
        val worker = org.robolectric.shadows.ShadowLooper.getAllLoopers().first { it.thread.name == "recording" }
        shadowOf(worker).idleFor(java.time.Duration.ofSeconds(20))
        assertTrue(context.db.logs().any { "GPSを直接利用" in it.text })
        lm.simulateLocation(
            android.location.Location("gps").apply {
                latitude = 35.0; longitude = 139.0; accuracy = 8f
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtimeNanos()
            },
        )
        shadowOf(worker).idle()
        waitFor { context.db.points(trip.id).size == 1 }
        // 経過時刻に現在の日時が入った測位も、受け取った時刻で記録する
        shadowOf(worker).idleFor(java.time.Duration.ofSeconds(5))
        lm.simulateLocation(
            android.location.Location("gps").apply {
                latitude = 35.0; longitude = 139.0001; accuracy = 8f
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = 1_800_000_000_000_000_000
            },
        )
        shadowOf(worker).idle()
        waitFor { context.db.points(trip.id).size == 2 }
        val (a, b) = context.db.points(trip.id).map { it.timeMs }
        assertTrue("間隔 ${b - a}", b - a in 1_000..10_000)
        controller.destroy()
        assertTrue(context.db.logs().any { "端末に終了された" in it.text })
    }

    @Test fun `落ちた後に再開すると停車中の状態まで復元し、終了できる`() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val trip = seed(System.currentTimeMillis() - 800_000)
        // システムによる自動再起動では intent が null になる
        val service = Robolectric.buildService(RecordingService::class.java).create().get()
        service.onStartCommand(null, 0, 1)
        waitFor { RecordingService.state.value != null }
        val s = RecordingService.state.value!!
        assertEquals(trip.id, s.tripId)
        assertEquals(SegmentType.STOP, s.type)
        assertTrue(kotlin.math.abs(s.segmentStartedAt - (trip.startedAt + 300_000)) < 4_000)

        RecordingService.finish(context, System.currentTimeMillis())
        service.onStartCommand(shadowOf(context as Application).nextStartedService, 0, 2)
        waitFor { RecordingService.state.value == null }
        assertNull(context.db.activeTrip())
    }
}
