package jp.nippo.core

import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 北緯35度・東経139度を原点に、東へ[x]m・北へ[y]mの地点。 */
private fun at(x: Double, y: Double) = LatLng(35.0 + y / M, 139.0 + x / (M * cos(Math.toRadians(35.0))))
private const val M = 111_194.93

private fun line(name: String, vararg xy: Pair<Int, Int>) = name + "\t" +
    xy.joinToString(" ") { (x, y) -> at(x.toDouble(), y.toDouble()).let { "${it.lat},${it.lng}" } }

class RestAreasTest {
    /** 幅30mの本線をはさんで向かい合う、100m四方の上りと下り。 */
    private val areas = RestAreas(
        sequenceOf(
            "# 見出し",
            line("テストSA(上り)", 0 to 0, 100 to 0, 100 to 100, 0 to 100),
            line("テストSA(下り)", 130 to 0, 230 to 0, 230 to 100, 130 to 100),
        ),
    )

    @Test
    fun `敷地の中と、測位の誤差の範囲なら名前を返す`() {
        assertEquals("テストSA(上り)", areas.at(at(50.0, 50.0)))
        assertEquals("テストSA(下り)", areas.at(at(180.0, 50.0)))
        assertEquals("テストSA(上り)", areas.at(at(50.0, -35.0)))
        assertNull(areas.at(at(50.0, -45.0)))
        assertNull(areas.at(at(50.0, 5_000.0)))
    }

    @Test
    fun `上りと下りの間では近い方になる`() {
        assertEquals("テストSA(上り)", areas.at(at(110.0, 50.0)))
        assertEquals("テストSA(下り)", areas.at(at(120.0, 50.0)))
    }

    @Test
    fun `へこんだ敷地のくぼみは外とみなす`() {
        val u = listOf(at(0.0, 0.0), at(300.0, 0.0), at(300.0, 200.0), at(200.0, 200.0), at(200.0, 50.0), at(100.0, 50.0), at(100.0, 200.0), at(0.0, 200.0))
        assertEquals(0.0, distanceToAreaM(at(50.0, 150.0), u))
        assertEquals(50.0, distanceToAreaM(at(150.0, 150.0), u), 0.5)
        assertEquals(30.0, distanceToAreaM(at(330.0, 100.0), u), 0.5)
    }

    /** 座標は、敷地のデータとは別の出どころ(施設内の店舗や、公式サイトの地図)から取った。 */
    @Test
    fun `実在のSA・PAの座標から名前が分かる`() {
        for ((name, p) in listOf(
            "海老名SA(上り)" to LatLng(35.43208, 139.39871),
            "海老名SA(下り)" to LatLng(35.43140, 139.40190),
            "足柄SA(下り)" to LatLng(35.31282, 138.96725),
            "輪厚PA(上り)" to LatLng(42.95275, 141.51242),
            "土山SA" to LatLng(34.91441, 136.29376),
            "与島PA" to LatLng(34.38566, 133.81578),
            "伊芸SA(下り)" to LatLng(26.46030, 127.87103),
            "本吉PA" to LatLng(38.80202, 141.53791),
            "永福PA(上り)" to LatLng(35.66823, 139.64373),
            "高石PA" to LatLng(34.54097, 135.43446),
            "前開PA(西行き)" to LatLng(34.69742, 135.05321),
            "白川PA(東行き)" to LatLng(34.71451, 135.10855),
        )) assertEquals(name, RestAreas.japan.at(p))
        assertNull(RestAreas.japan.at(LatLng(35.68124, 139.76712)), "東京駅")
    }

    @Test
    fun `同梱のデータは全件が読めて、国内にある`() {
        val lines = javaClass.getResourceAsStream("/sapa.tsv")!!.bufferedReader().readLines().filterNot { it.startsWith("#") }
        assertEquals(lines.size, RestAreas.japan.size)
        // 国の統計では、高速道路のSA・PAは上下線別に890か所(2026年6月末)。
        assertTrue(lines.size > 950, "${lines.size}件")
        for (l in lines) {
            val (name, shape) = l.split('\t')
            assertTrue(Regex(".+([SP]A|展望所|オアシス)(\\(.+\\))?").matches(name), name)
            val points = shape.split(' ').map { v -> v.split(',').map(String::toDouble) }
            assertTrue(points.size >= 3 && points.all { (lat, lng) -> lat in 24.0..45.6 && lng in 122.9..146.0 }, name)
        }
    }
}
