package jp.nippo.unko

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import jp.nippo.core.Fix
import jp.nippo.core.SegmentType
import jp.nippo.core.clockMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
class ReportTest {
    private val context = ApplicationProvider.getApplicationContext<App>()
    private val day = LocalDate.of(2027, 1, 4)

    private fun at(date: LocalDate, hour: Int, minute: Int = 0) =
        date.atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun render(sheet: Sheet, name: String) = repeat(sheet.pageCount) { i ->
        val bitmap = Bitmap.createBitmap(Sheet.WIDTH * 2, Sheet.HEIGHT * 2, Bitmap.Config.ARGB_8888)
        sheet.draw(i, Canvas(bitmap).apply { drawColor(Color.WHITE); scale(2f, 2f) })
        File("build/screens/$name-${i + 1}.png").apply { parentFile!!.mkdirs() }.outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** [stops] 回の停車をはさんで走る運行。 */
    private fun trip(start: Long, vehicle: String?, stops: Int): Trip {
        val t = context.db.startTrip(start, 5, 30, vehicle)
        var x = 0.0
        var time = start
        context.db.writableDatabase.beginTransaction()
        repeat(stops * 2 + 1) { n ->
            repeat(if (n % 2 == 0) 200 else 90) {
                if (n % 2 == 0) x += 50
                context.db.addPoint(t.id, Fix(time, 35.0, 139.0 + x / 91_000, 8f))
                time += 5_000
            }
        }
        context.db.writableDatabase.setTransactionSuccessful()
        context.db.writableDatabase.endTransaction()
        context.db.finishTrip(t, time)
        return context.db.trip(t.id)!!
    }

    @Test fun `日報`() {
        trip(at(day, 8, 5), "2tトラック", 4)
        trip(at(day, 22, 50), "ハイエース", 3)
        trip(at(day.plusDays(1), 9), "2tトラック", 1)
        val data = context.db.tripsOn(day).map { t ->
            val r = context.db.compute(t, 0)
            r.segments.filter { it.type == SegmentType.STOP }.forEachIndexed { i, s ->
                when (i) {
                    0 -> context.db.addPlace("本社倉庫", s.startPos!!)
                    1 -> context.db.saveAddress(t.id, spotKey(s.startPos!!), "神奈川県横浜市鶴見区鶴見中央4丁目30-25 鶴見中央物流センター第二倉庫棟")
                }
            }
            DayTrip(t, r, context.addressBook.names(t.id))
        }
        assertEquals(2, data.size)
        data.forEach { d ->
            val rows = d.result.segments
            fun minutes(type: SegmentType) = rows.filter { it.type == type }.sumOf { clockMs(it.startMs, it.endMs!!) }
            assertEquals("表の時間と距離を足すと、運行の合計になる", listOf(d.trip.driveMs, d.trip.stopMs), listOf(minutes(SegmentType.DRIVE), minutes(SegmentType.STOP)))
            assertEquals(d.trip.distanceM, rows.sumOf { it.shownM }, 0.0)
        }
        val sheet = Reports.daily(day, data)
        render(sheet, "pdf-daily")
        assertEquals(2, sheet.pageCount)
    }

    @Test fun `月報は月をまたがず、合計が一致する`() {
        val month = YearMonth.of(2027, 1)
        trip(at(LocalDate.of(2026, 12, 31), 23), "2tトラック", 1)
        trip(at(LocalDate.of(2027, 2, 1), 0), "2tトラック", 1)
        val trips = (1..31).map { trip(at(month.atDay(it), 8, it), if (it % 3 == 0) "ハイエース" else "2tトラック", 1) } +
            trip(at(month.atDay(31), 23, 50), null, 1)
        assertEquals(trips.map { it.id }, context.db.tripsIn(month).map { it.id })
        val total = Totals(trips)
        assertEquals(31, total.days)
        assertEquals(trips.sumOf { clockMs(it.startedAt, it.endedAt!!) }, total.totalMs)
        assertEquals(total.distanceM, byVehicle(trips).sumOf { it.second.distanceM }, 0.0)
        assertEquals(listOf("2tトラック", "ハイエース", "未設定"), byVehicle(trips).map { it.first })
        val sheet = Reports.monthly(month, trips)
        render(sheet, "pdf-monthly")
        assertTrue(sheet.pageCount >= 2)
    }

    @Test fun `車種を使わなければ、車種の欄を出さない`() {
        assertTrue(byVehicle(listOf(trip(at(day, 8), null, 1))).isEmpty())
    }
}
