package jp.nippo.core

/**
 * 全国の高速道路のSA・PA。名前と敷地の形を同梱の sapa.tsv に持つ。
 *
 * データは OpenStreetMap から作った(© OpenStreetMap contributors、ODbL)。作り方は scripts/sapa.py。
 */
class RestAreas(lines: Sequence<String>) {
    private class Area(val name: String, val shape: List<LatLng>) {
        val north = shape.maxOf { it.lat }
        val south = shape.minOf { it.lat }
        val east = shape.maxOf { it.lng }
        val west = shape.minOf { it.lng }

        fun near(p: LatLng) = p.lat in south - MARGIN..north + MARGIN && p.lng in west - MARGIN..east + MARGIN
    }

    private val areas = lines.filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
        val (name, shape) = line.split('\t')
        Area(name, shape.split(' ').map { v -> v.split(',').let { LatLng(it[0].toDouble(), it[1].toDouble()) } })
    }.toList()

    val size get() = areas.size

    /** [p] に停車したときのSA・PAの名前。敷地の外なら、測位の誤差の範囲で最も近いもの。 */
    fun at(p: LatLng): String? = areas.asSequence().filter { it.near(p) }
        .map { it.name to distanceToAreaM(p, it.shape) }
        .filter { it.second <= TOLERANCE_M }
        .minByOrNull { it.second }?.first

    companion object {
        private const val TOLERANCE_M = 40.0

        /** [TOLERANCE_M] を確実に含む緯度・経度の差。 */
        private const val MARGIN = 0.001

        val japan by lazy {
            RestAreas::class.java.getResourceAsStream("/sapa.tsv")!!.bufferedReader().useLines(::RestAreas)
        }
    }
}
