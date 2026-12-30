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
        repeat(100) {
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

    @Test fun `前の版のデータベースを更新しても履歴が残る`() {
        val name = context.getDatabasePath("unko.db")
        context.db.close()
        name.delete()
        val trip = Db(context).use { seed2(it) }
        android.database.sqlite.SQLiteDatabase.openDatabase(name.path, null, 0).use {
            it.execSQL("DROP TABLE log")
            it.version = 1
        }
        Db(context).use {
            assertEquals(1, it.points(trip.id).size)
            it.log(LogLine(1, "a"))
            it.log(LogLine(1, "a"))
            assertEquals(1, it.logs().size)
        }
    }

    private fun seed2(db: Db) = db.startTrip(1_800_000_000_000, 5, 30).also { db.addPoint(it.id, Fix(it.startedAt + 1, 35.0, 139.0, 8f)) }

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
