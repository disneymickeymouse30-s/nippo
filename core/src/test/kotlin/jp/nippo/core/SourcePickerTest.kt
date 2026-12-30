package jp.nippo.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SourcePickerTest {
    private val p = SourcePicker(0)
    private fun fix(t: Long, m: Double, acc: Float = 8f) = Fix(t, 35.0, 139.0 + m / 91_000, acc)

    @Test fun `順調な間はGPSを動かさない`() {
        for (t in 2000L..600_000L step 2000) {
            assertTrue(p.onFused(fix(t, t / 100.0), t, 2000))
            assertFalse(p.check(t, 2000))
        }
        assertFalse(p.backup)
        assertFalse(p.onGps(fix(600_000, 0.0), 600_000, 2000))
    }

    @Test fun `届かなくなったら10秒あまりでGPSに切り替え、復旧して1分でやめる`() {
        assertFalse(p.check(10_000, 2000))
        assertTrue(p.check(11_000, 2000))
        assertTrue(p.onGps(fix(12_000, 0.0, 45f), 12_000, 2000))
        assertFalse(p.onGps(fix(12_000, 0.0, 60f), 12_000, 2000))
        var off = 0L
        for (t in 20_000L..120_000L step 2000) {
            p.onFused(fix(t, t / 100.0), t, 2000)
            if (p.check(t, 2000)) off = t
        }
        assertEquals(80_000, off)
    }

    @Test fun `精度の悪い位置しか来ないときもGPSに切り替える`() {
        for (t in 2000L..12_000L step 2000) p.onFused(fix(t, t / 100.0, 500f), t, 2000)
        assertTrue(p.check(12_000, 2000))
    }

    @Test fun `静止中の位置の揺れたGPSは使わず、Googleの位置を使い続ける`() {
        for (t in 0L..60_000L step 15_000) p.onFused(fix(t, 0.0), t, 15_000)
        assertTrue(p.check(60_000, 15_000))
        assertFalse(p.onGps(fix(61_000, 35.0, 30f), 61_000, 15_000))
        assertTrue(p.onFused(fix(75_000, 0.0), 75_000, 15_000))
    }

    @Test fun `古い位置が届き続けていても、GPSで動き出しを記録できる`() {
        val used = mutableListOf<Fix>()
        var t = 0L
        var x = 0.0
        var interval = 2000L
        val s = Segmenter(0)
        fun use(f: Fix) { used += f; s.add(f) }
        while (t < 1_200_000) {
            t += interval
            if (t !in 300_000..800_000) x += 12.0 * interval / 1000
            // 停車した後は、Googleの位置が最後まで変わらない
            val g = fix(t, minOf(x, 3600.0))
            if (p.onFused(g, t, interval)) use(g)
            p.check(t, interval)
            val d = fix(t + 500, x)
            if (p.onGps(d, t + 500, interval)) use(d)
            interval = if (s.canSlowDown) 15_000 else 2000
        }
        val r = s.snapshot(t, true)
        assertEquals(listOf(SegmentType.DRIVE, SegmentType.STOP, SegmentType.DRIVE), r.segments.map { it.type })
        assertEquals(800_000.0, r.segments[2].startMs.toDouble(), 20_000.0)
        assertEquals(x, r.distanceM, 100.0)
    }
}
