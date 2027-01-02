package jp.nippo.core

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

private const val EARTH_M = 6_371_000.0

data class LatLng(val lat: Double, val lng: Double)

/** 1回の測位。[timeMs] はUTCのエポックミリ秒、[accuracyM] は誤差の目安(m)。 */
data class Fix(val timeMs: Long, val lat: Double, val lng: Double, val accuracyM: Float) {
    val pos get() = LatLng(lat, lng)
}

fun distanceM(a: LatLng, b: LatLng): Double {
    val dLat = Math.toRadians(b.lat - a.lat)
    val dLng = Math.toRadians(b.lng - a.lng)
    val h = sin(dLat / 2).pow(2) +
        cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLng / 2).pow(2)
    return 2 * EARTH_M * asin(sqrt(h.coerceIn(0.0, 1.0)))
}

/** [area](閉じた多角形の頂点)までの距離。中にいれば 0。SA・PAの敷地のような狭い範囲で使う。 */
fun distanceToAreaM(p: LatLng, area: List<LatLng>): Double {
    val my = Math.toRadians(1.0) * EARTH_M
    val mx = my * cos(Math.toRadians(p.lat))
    var inside = false
    var best = Double.MAX_VALUE
    for (i in area.indices) {
        // p を原点とするメートル単位の平面で、辺 a→b を見る。
        val ax = (area[i].lng - p.lng) * mx
        val ay = (area[i].lat - p.lat) * my
        val b = area[(i + 1) % area.size]
        val bx = (b.lng - p.lng) * mx
        val by = (b.lat - p.lat) * my
        if ((ay > 0) != (by > 0) && ax + (bx - ax) * -ay / (by - ay) > 0) inside = !inside
        val len2 = (bx - ax).pow(2) + (by - ay).pow(2)
        val t = if (len2 == 0.0) 0.0 else (-(ax * (bx - ax) + ay * (by - ay)) / len2).coerceIn(0.0, 1.0)
        best = minOf(best, hypot(ax + t * (bx - ax), ay + t * (by - ay)))
    }
    return if (inside) 0.0 else best
}

/** 緯度・経度それぞれの中央値。飛んだ測位の影響を受けにくい。 */
internal fun medianPos(fixes: List<Fix>): LatLng {
    val lats = fixes.map { it.lat }.sorted()
    val lngs = fixes.map { it.lng }.sorted()
    return LatLng(lats[lats.size / 2], lngs[lngs.size / 2])
}

/** 停止中のGPSのふらつきを距離に足さないよう、10m以上動いた分だけを積算する。 */
fun pathLengthM(path: List<LatLng>): Double {
    if (path.size < 2) return 0.0
    var total = 0.0
    var last = path.first()
    for (p in path) {
        val d = distanceM(last, p)
        if (d >= 10.0) {
            total += d
            last = p
        }
    }
    return total + distanceM(last, path.last())
}

fun googleMapsUrl(p: LatLng): String =
    "https://www.google.com/maps/search/?api=1&query=" +
        String.format(java.util.Locale.US, "%.6f%%2C%.6f", p.lat, p.lng)
