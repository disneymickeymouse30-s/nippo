package jp.nippo.core

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 運行の書き出し。 */
object Export {
    fun gpx(fixes: List<Fix>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<gpx version=\"1.1\" creator=\"unko-kiroku\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n<trk><trkseg>\n")
        fixes.forEach {
            append("<trkpt lat=\"${num(it.lat)}\" lon=\"${num(it.lng)}\"><time>${Instant.ofEpochMilli(it.timeMs)}</time></trkpt>\n")
        }
        append("</trkseg></trk>\n</gpx>\n")
    }

    /** Googleマイマップに取り込める形式。[nameOf] は地点の名前か住所。 */
    fun kml(trip: TripResult, zone: ZoneId, nameOf: (LatLng) -> String?): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document>\n")
        labeled(trip).forEach { (label, s) ->
            val time = "${clock(s.startMs, zone)}-${s.endMs?.let { clock(it, zone) } ?: ""}"
            if (s.path.isEmpty()) return@forEach
            val name = if (s.type == SegmentType.STOP) s.startPos?.let(nameOf)?.let { " " + xml(it) }.orEmpty() else ""
            append("<Placemark><name>$label $time$name</name>")
            if (s.type == SegmentType.STOP || s.path.size == 1) {
                append("<Point><coordinates>${coord(s.path.first())}</coordinates></Point>")
            } else {
                append("<LineString><coordinates>${s.path.joinToString(" ", transform = ::coord)}</coordinates></LineString>")
            }
            append("</Placemark>\n")
        }
        append("</Document></kml>\n")
    }

    /** Excelで文字化けしないようBOMを付ける。 */
    fun csv(trip: TripResult, zone: ZoneId, nameOf: (LatLng) -> String?): String = buildString {
        append("\uFEFF区間,開始,終了,時間(分),距離(km),開始場所,終了場所,開始場所の地図,終了場所の地図\r\n")
        val f = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss").withZone(zone)
        labeled(trip).forEach { (label, s) ->
            val end = s.endMs
            append(
                listOf(
                    label,
                    f.format(Instant.ofEpochMilli(s.startMs)),
                    end?.let { f.format(Instant.ofEpochMilli(it)) } ?: "",
                    end?.let { String.format(Locale.US, "%.1f", (it - s.startMs) / 60_000.0) } ?: "",
                    String.format(Locale.US, "%.2f", s.distanceM / 1000),
                    quoted(s.startPos?.let(nameOf)),
                    quoted(s.endPos?.let(nameOf)),
                    s.startPos?.let(::googleMapsUrl) ?: "",
                    s.endPos?.let(::googleMapsUrl) ?: "",
                ).joinToString(",", postfix = "\r\n"),
            )
        }
    }

    /** 「走行1」「停車1」のように種類ごとの番号を付ける。 */
    fun labeled(trip: TripResult): List<Pair<String, Segment>> {
        var d = 0
        var p = 0
        return trip.segments.map { (if (it.type == SegmentType.DRIVE) "走行${++d}" else "停車${++p}") to it }
    }

    private fun clock(ms: Long, zone: ZoneId) =
        DateTimeFormatter.ofPattern("HH:mm").withZone(zone).format(Instant.ofEpochMilli(ms))

    private fun quoted(v: String?) = if (v == null) "" else "\"${v.replace("\"", "\"\"")}\""
    private fun xml(v: String) = v.replace("&", "&amp;").replace("<", "&lt;")
    private fun num(v: Double) = String.format(Locale.US, "%.6f", v)
    private fun coord(p: LatLng) = "${num(p.lng)},${num(p.lat)},0"
}
