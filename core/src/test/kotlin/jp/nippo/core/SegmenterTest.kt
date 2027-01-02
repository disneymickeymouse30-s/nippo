package jp.nippo.core

import jp.nippo.core.SegmentType.DRIVE
import jp.nippo.core.SegmentType.STOP
import java.time.ZoneId
import java.util.Random
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 東へ進む車を1次元で模擬する。1度あたりのmは緯度35度で換算。 */
private class Car(val start: Long = 1_000_000_000L, val noiseM: Double = 0.0, seed: Long = 1) {
    val fixes = mutableListOf<Fix>()
    var t = start
    var x = 0.0
    private val rnd = Random(seed)
    private val mPerLng = 111_194.93 * Math.cos(Math.toRadians(35.0))

    fun emit(acc: Float = 8f) {
        val dx = rnd.nextGaussian() * noiseM
        val dy = rnd.nextGaussian() * noiseM
        fixes += Fix(t, 35.0 + dy / 111_194.93, 139.0 + (x + dx) / mPerLng, acc)
    }

    fun drive(sec: Int, mps: Double = 12.0, step: Int = 2) = apply {
        repeat(sec / step) { t += step * 1000L; x += mps * step; emit() }
    }

    fun wait(sec: Int, step: Int = 2) = apply { repeat(sec / step) { t += step * 1000L; emit() } }
    fun silence(sec: Int, moveM: Double = 0.0) = apply { t += sec * 1000L; x += moveM }

    fun run(config: SegmentConfig = SegmentConfig()) = Segmenter.run(start, t, t, fixes, config)
}

private fun near(expected: Long, actual: Long, tolSec: Int) =
    assertTrue(abs(expected - actual) <= tolSec * 1000L, "差 ${(actual - expected) / 1000.0} 秒 (許容 $tolSec 秒)")

private fun TripResult.types() = segments.map { it.type }

class SegmenterTest {
    @Test fun `R1 5分の停止で停止時刻に遡って停車になる`() {
        val c = Car().drive(600)
        val stoppedAt = c.t
        c.wait(306)
        val r = c.run()
        assertEquals(listOf(DRIVE, STOP), r.types())
        near(stoppedAt, r.segments[1].startMs, 3)
        assertEquals(r.segments[0].endMs, r.segments[1].startMs)
        assertEquals(7200.0, r.segments[0].distanceM, 40.0)
    }

    @Test fun `R1 停車はちょうど5分で確定する`() {
        val c = Car().drive(600)
        val stoppedAt = c.t
        val s = Segmenter(c.start)
        c.fixes.forEach { s.add(it) }
        c.fixes.clear()
        c.wait(320)
        val at = c.fixes.first { s.add(it) }.timeMs
        near(stoppedAt + 300_000, at, 3)
    }

    @Test fun `R2 5分未満の停止では区切らない`() {
        val r = Car().drive(300).wait(294).drive(300).run()
        assertEquals(listOf(DRIVE), r.types())
    }

    @Test fun `R3 30m離れた時刻で停車を終えて次の走行が始まる`() {
        val c = Car().drive(300).wait(900)
        val left = c.t
        c.drive(300, mps = 5.0)
        val r = c.run()
        assertEquals(listOf(DRIVE, STOP, DRIVE), r.types())
        near(left + 6_000, r.segments[1].endMs!!, 2)
        assertEquals(r.segments[1].endMs, r.segments[2].startMs)
    }

    @Test fun `R3 30m未満の移動では停車のまま`() {
        val r = Car().drive(300).wait(600).drive(4, mps = 6.0).wait(600).run()
        assertEquals(listOf(DRIVE, STOP), r.types())
    }

    @Test fun `R3 1回だけの飛びでは再開しない`() {
        val c = Car().drive(300).wait(600)
        c.x += 60; c.t += 2000; c.emit(); c.x -= 60
        c.wait(600)
        assertEquals(listOf(DRIVE, STOP), c.run().types())
    }

    @Test fun `停車中の測位が15秒間隔でも、再開は次の測位までに検出する`() {
        for (offset in 0..14) {
            val c = Car().drive(300).wait(330).wait(900, step = 15)
            val s = Segmenter(c.start)
            c.fixes.forEach { s.add(it) }
            assertTrue(s.canSlowDown)
            val left = c.t
            // 15秒間隔の測位の途中で動き出し、離れた測位が出たら2秒間隔に戻る
            c.fixes.clear()
            var fast = false
            while (s.currentType == STOP) {
                val step = if (fast) 2 else 15
                val moving = if (c.t == left) step - offset else step
                c.t += step * 1000L
                c.x += 10.0 * moving
                c.emit()
                s.add(c.fixes.last())
                fast = !s.canSlowDown
            }
            // 30m進むのに3秒。そこから次の測位まで最大15秒
            val from = left + offset * 1000L + 3_000
            assertTrue(s.currentStartMs in from..from + 15_000, "offset=$offset")
            assertTrue(c.t - s.currentStartMs <= 2_000)
        }
    }

    @Test fun `R4 次の走行の線は停車地点から始まる`() {
        val r = Car().drive(300).wait(600).drive(300).run()
        assertEquals(r.segments[1].startPos, r.segments[2].startPos)
        assertEquals(r.segments[0].endPos, r.segments[1].startPos)
    }

    @Test fun `R5 停車中に終了すると停車を閉じる`() {
        val c = Car().drive(300).wait(600)
        val r = c.run()
        assertEquals(c.t, r.segments.last().endMs)
        assertEquals(STOP, r.segments.last().type)
    }

    @Test fun `R6 停止して5分未満で終了すると走行のまま`() {
        val c = Car().drive(300).wait(200)
        val r = c.run()
        assertEquals(listOf(DRIVE), r.types())
        assertEquals(c.t, r.segments[0].endMs)
    }

    @Test fun `R7 開始後に動かなければ開始時刻から停車`() {
        val c = Car().silence(20).wait(600).drive(300)
        val r = c.run()
        assertEquals(listOf(STOP, DRIVE), r.types())
        assertEquals(c.start, r.segments[0].startMs)
    }

    @Test fun `R8 トンネルでは区切らず記録なしを残す`() {
        val r = Car().drive(300).silence(420, moveM = 5000.0).drive(300).run()
        assertEquals(listOf(DRIVE), r.types())
        assertEquals(1, r.gaps.size)
    }

    @Test fun `R8 地下駐車場で途切れて同じ場所に戻れば停車`() {
        val c = Car().drive(300)
        val stoppedAt = c.t
        c.silence(1800).wait(10).drive(300)
        val r = c.run()
        assertEquals(listOf(DRIVE, STOP, DRIVE), r.types())
        near(stoppedAt, r.segments[1].startMs, 3)
        assertEquals(1, r.gaps.size)
    }

    @Test fun `渋滞でじわじわ進む間は区切らない`() {
        val c = Car().drive(300)
        repeat(20) { c.wait(60).drive(4, mps = 5.0) }
        assertEquals(listOf(DRIVE), c.run().types())
    }

    @Test fun `GPSがふらついても余計に区切らない`() {
        for (seed in 1L..200L) {
            val c = Car(noiseM = 5.0, seed = seed).drive(600)
            val stoppedAt = c.t
            c.wait(3600)
            val left = c.t
            c.drive(600)
            val r = c.run()
            assertEquals(listOf(DRIVE, STOP, DRIVE), r.types(), "seed=$seed")
            near(stoppedAt, r.segments[1].startMs, 10)
            near(left, r.segments[1].endMs!!, 10)
        }
    }

    @Test fun `粗い測位と古い測位は使わない`() {
        val c = Car().drive(300)
        c.x += 500; c.t += 2000; c.emit(acc = 200f); c.x -= 500
        c.fixes += Fix(c.start - 5000, 36.0, 140.0, 5f)
        c.drive(300)
        assertEquals(7200.0, c.run().distanceM, 60.0)
    }

    @Test fun `開始直後の見当違いの位置は、出発地点にも距離にも入れない`() {
        for (wrong in listOf(1, 5, 200)) {
            val c = Car()
            val real = c.x
            c.x = 4_000_000.0
            repeat(wrong) { c.t += 2000; c.emit() }
            c.x = real
            val r = c.drive(300).wait(400).drive(300).run()
            assertEquals(listOf(DRIVE, STOP, DRIVE), r.types(), "wrong=$wrong")
            assertEquals(7200.0, r.distanceM, 120.0)
            assertTrue(distanceM(LatLng(35.0, 139.0), r.segments[0].startPos!!) < 100)
            assertEquals(c.start, r.segments[0].startMs)
        }
    }

    @Test fun `開始後しばらくGPSが届かなくても、届いた瞬間に停車とは決めない`() {
        val c = Car().silence(400, moveM = 3000.0).drive(300)
        assertEquals(listOf(DRIVE), c.run().types())
    }

    @Test fun `運行全体で時間の隙間も重なりもない`() {
        val c = Car(noiseM = 4.0).drive(600).wait(500).drive(900).wait(120).drive(300).wait(1200).drive(60)
        val r = c.run()
        assertEquals(listOf(DRIVE, STOP, DRIVE, STOP, DRIVE), r.types())
        assertEquals(c.start, r.segments.first().startMs)
        assertEquals(c.t, r.segments.last().endMs)
        r.segments.zipWithNext { a, b -> assertEquals(a.endMs, b.startMs) }
    }

    @Test fun `表示する時間と距離は、区間を足すと合計に一致する`() {
        val c = Car(start = 1_000_047_000L, noiseM = 4.0)
        repeat(8) { c.drive(600 + it * 14).wait(310 + it * 26) }
        val r = c.run()
        assertEquals(16, r.segments.size)
        val drive = r.totalMs(DRIVE, 0)
        val stop = r.totalMs(STOP, 0)
        assertEquals(clockMs(c.start, c.t), drive + stop)
        // 合計がどちらも表示の単位で割り切れるので、日や月で足しても、表示した値の和と一致する。
        assertEquals(listOf(0L, 0L), listOf(drive % 60_000, stop % 60_000))
        assertEquals(0.0, r.distanceM % 100)
        // 単位をそろえても、実際の値からは1区間あたり1分、50mまでしか離れない。
        val exact = r.segments.filter { it.type == STOP }.sumOf { it.endMs!! - it.startMs }
        assertTrue(abs(stop - exact) < 8 * 60_000, "停車 $stop 実際 $exact")
        assertEquals(r.segments.sumOf { it.distanceM }, r.distanceM, 16 * 50.0)
        assertEquals(120_000, clockMs(59_999, 120_000))
        assertEquals(0, clockMs(60_000, 119_999))
    }

    @Test fun `測位が一度もなくても壊れない`() {
        val r = Segmenter.run(0, 600_000, 600_000, emptyList(), SegmentConfig())
        assertEquals(listOf(DRIVE), r.types())
        assertEquals(1, r.gaps.size)
        assertEquals(null, r.segments[0].startPos)
    }

    @Test fun `12時間分を素早く処理できる`() {
        val c = Car(noiseM = 4.0)
        repeat(12) { c.drive(1800).wait(1800) }
        val t0 = System.nanoTime()
        assertEquals(24, c.run().segments.size)
        assertTrue((System.nanoTime() - t0) / 1e9 < 3)
    }

    @Test fun `書き出しとリンク`() {
        val r = Car().drive(300).wait(600).run()
        assertEquals("https://www.google.com/maps/search/?api=1&query=35.681236%2C139.767125", googleMapsUrl(LatLng(35.681236, 139.767125)))
        val kml = Export.kml(r, ZoneId.of("Asia/Tokyo")) { "A&B倉庫" }
        val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(kml.byteInputStream())
        assertEquals(2, doc.getElementsByTagName("Placemark").length)
        assertEquals(3, Export.csv(r, ZoneId.of("Asia/Tokyo")) { null }.trim().lines().size)
    }
}
