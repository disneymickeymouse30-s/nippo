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
