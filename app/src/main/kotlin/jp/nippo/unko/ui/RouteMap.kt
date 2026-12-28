package jp.nippo.unko.ui

import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import jp.nippo.core.LatLng
import jp.nippo.core.Segment
import jp.nippo.core.SegmentType
import jp.nippo.core.TripResult
import jp.nippo.unko.MapSource
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.coalesce
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/** 経路が埋もれないよう、地理院地図の色を抑えて表示する。 */
private const val GSI_STYLE = """{"version":8,"sources":{"gsi":{"type":"raster","tiles":
["https://cyberjapandata.gsi.go.jp/xyz/std/{z}/{x}/{y}.png"],"tileSize":256,"minzoom":5,"maxzoom":18,
"attribution":"<a href=\"https://maps.gsi.go.jp/development/ichiran.html\">地理院タイル</a>"}},
"layers":[{"id":"gsi","type":"raster","source":"gsi",
"paint":{"raster-saturation":-0.75,"raster-contrast":-0.15,"raster-brightness-min":0.12}}]}"""

/** 通った道、停車地点、開始と終了を描く地図。記録できなかった区間は点線にする。 */
@Composable
fun RouteMap(result: TripResult, focus: Segment?, source: MapSource, modifier: Modifier) {
    val context = LocalContext.current
    // 地図の描画にはVulkanが必要。非対応の古い機種でも、一覧とリンクは使えるようにする。
    val supported = remember {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, 0x400003)
    }
    if (!supported) {
        Box(modifier, Alignment.Center) { Caption("この機種では、アプリ内の地図を表示できません") }
        return
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = remember {
        MapLibre.getInstance(context)
        MapView(context).apply { onCreate(null) }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }

    DisposableEffect(view) {
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        view.getMapAsync { m ->
            map = m
            m.uiSettings.isRotateGesturesEnabled = false
            m.uiSettings.isTiltGesturesEnabled = false
            val gsi = Style.Builder().fromJson(GSI_STYLE)
            when (source) {
                MapSource.GSI -> m.setStyle(gsi) { style = it }
                MapSource.OPEN_FREE_MAP -> {
                    // つながらないときは地理院地図に切り替える。どちらも読めなくても経路の線は描ける。
                    var fallback = false
                    view.addOnDidFailLoadingMapListener {
                        if (style == null && !fallback) {
                            fallback = true
                            m.setStyle(gsi) { style = it }
                        }
                    }
                    m.setStyle(Style.Builder().fromUri("https://tiles.openfreemap.org/styles/liberty")) {
                        useJapaneseNames(it)
                        style = it
                    }
                }
            }
        }
        onDispose {
            lifecycle.removeObserver(observer)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) view.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) view.onStop()
            view.onDestroy()
        }
    }

    LaunchedEffect(style, result) { style?.let { draw(it, result) } }
    // 記録中の更新で、利用者が動かした地図の位置を戻さない。
    LaunchedEffect(map, focus) {
        map?.let { fit(it, focus?.path ?: result.segments.flatMap { s -> s.path }, context.resources.displayMetrics.density) }
    }
    AndroidView({ view }, modifier)
}

/** 英語と現地語の併記をやめ、日本語名(なければ現地の名前)だけにする。 */
private fun useJapaneseNames(style: Style) {
    style.layers.filterIsInstance<SymbolLayer>()
        .filter { "name:latin" in it.textField.expression?.toString().orEmpty() }
        .forEach { it.setProperties(textField(coalesce(get("name:ja"), get("name")))) }
}

private fun draw(style: Style, r: TripResult) {
    fun line(path: List<LatLng>) = Feature.fromGeometry(LineString.fromLngLats(path.map { Point.fromLngLat(it.lng, it.lat) }))
    fun dot(p: LatLng, color: String) =
        Feature.fromGeometry(Point.fromLngLat(p.lng, p.lat)).apply { addStringProperty("color", color) }
    fun hex(c: androidx.compose.ui.graphics.Color) = String.format("#%06X", c.toArgb() and 0xFFFFFF)

    val drives = r.segments.filter { it.type == SegmentType.DRIVE && it.path.size >= 2 }
    val gaps = r.gaps.mapNotNull { g -> g.from?.let { a -> g.to?.let { b -> line(listOf(a, b)) } } }
    val dots = r.segments.filter { it.type == SegmentType.STOP }.mapNotNull { it.startPos }.map { dot(it, hex(StopColor)) } +
        listOfNotNull(
            r.segments.firstNotNullOfOrNull { it.startPos }?.let { dot(it, hex(StartColor)) },
            r.segments.lastOrNull()?.takeIf { it.endMs != null }?.endPos?.let { dot(it, hex(EndColor)) },
        )
    val data = mapOf("route" to drives.map { line(it.path) }, "gap" to gaps, "dot" to dots)
    if (style.getSource("route") != null) {
        data.forEach { (id, f) -> style.getSourceAs<GeoJsonSource>(id)?.setGeoJson(FeatureCollection.fromFeatures(f)) }
        return
    }
    data.forEach { (id, f) -> style.addSource(GeoJsonSource(id, FeatureCollection.fromFeatures(f))) }
    val round = arrayOf(lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND))
    style.addLayer(LineLayer("route-edge", "route").withProperties(lineColor("#FFFFFF"), lineWidth(9f), *round))
    style.addLayer(LineLayer("route-line", "route").withProperties(lineColor(RouteColor.toArgb()), lineWidth(5.5f), *round))
    style.addLayer(LineLayer("gap-base", "gap").withProperties(lineColor("#FFFFFF"), lineWidth(9f)))
    style.addLayer(
        LineLayer("gap-line", "gap").withProperties(
            lineColor(RouteColor.toArgb()), lineWidth(4f), lineDasharray(arrayOf(1.5f, 1.5f)),
        ),
    )
    style.addLayer(
        CircleLayer("dots", "dot").withProperties(
            circleColor(get("color")), circleRadius(8f), circleStrokeColor("#FFFFFF"), circleStrokeWidth(3f),
        ),
    )
}

private fun fit(map: MapLibreMap, path: List<LatLng>, density: Float) {
    if (path.isEmpty()) return
    val points = path.map { org.maplibre.android.geometry.LatLng(it.lat, it.lng) }
    val north = path.maxOf { it.lat }
    val south = path.minOf { it.lat }
    val east = path.maxOf { it.lng }
    val west = path.minOf { it.lng }
    val update = if (north - south < 0.001 && east - west < 0.001) {
        CameraUpdateFactory.newLatLngZoom(points.first(), 16.0)
    } else {
        CameraUpdateFactory.newLatLngBounds(LatLngBounds.from(north, east, south, west), (36 * density).toInt())
    }
    map.moveCamera(update)
}
