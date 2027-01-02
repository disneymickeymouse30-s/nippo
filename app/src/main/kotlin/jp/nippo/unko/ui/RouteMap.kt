package jp.nippo.unko.ui

import android.content.pm.PackageManager
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import jp.nippo.unko.R
import kotlinx.coroutines.delay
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
"layers":[{"id":"bg","type":"background","paint":{"background-color":"#E6EAEB"}},
{"id":"gsi","type":"raster","source":"gsi",
"paint":{"raster-saturation":-0.75,"raster-contrast":-0.15,"raster-brightness-min":0.12}}]}"""

/** 地図と、全画面との切り替え。[expanded] は全画面で表示しているか。[info] は全画面で重ねる日付と距離。 */
@Composable
fun MapPanel(
    result: TripResult, focus: Segment?, source: MapSource, expanded: Boolean, onExpand: (Boolean) -> Unit, info: String,
    modifier: Modifier,
) {
    val context = LocalContext.current
    // 地図の描画にはVulkanが必要。非対応の古い機種でも、一覧とリンクは使えるようにする。
    val supported = remember {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, 0x400003)
    }
    if (!supported) {
        Box(modifier, Alignment.Center) { Caption("この機種では、アプリ内の地図を表示できません") }
        return
    }
    val scheme = MaterialTheme.colorScheme
    var wholeRequests by remember { mutableIntStateOf(0) }
    Box(modifier) {
        // 全画面でも、地図の出典の表示がナビゲーションバーに隠れないようにする。
        RouteMap(result, focus, source, expanded, wholeRequests, Modifier.fillMaxSize().then(if (expanded) Modifier.navigationBarsPadding() else Modifier))
        if (expanded) {
            Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(scheme.surface.copy(alpha = 0.8f)))
            Box(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MapChip { Text(info, style = figures(16.sp, FontWeight.Medium)) }
                    MapChip { Legend() }
                }
                MapButton(R.drawable.ic_close, "全画面を閉じる", Modifier.align(Alignment.TopEnd)) { onExpand(false) }
                MapButton(R.drawable.ic_fit, "経路全体を表示", Modifier.align(Alignment.BottomEnd).padding(bottom = 8.dp)) { wholeRequests++ }
            }
        } else {
            MapButton(R.drawable.ic_fullscreen, "地図を全画面にする", Modifier.align(Alignment.TopEnd).padding(10.dp)) { onExpand(true) }
        }
    }
}

/** 地図の丸い印の色の意味。 */
@Composable
private fun Legend() {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf("開始" to StartColor, "停車" to StopColor, "終了" to EndColor).forEach { (label, color) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(color, CircleShape))
                Text(label, Modifier.padding(start = 5.dp), fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun MapButton(@DrawableRes icon: Int, label: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(onClick, modifier.size(48.dp), shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 4.dp) {
        Box(contentAlignment = Alignment.Center) { Icon(painterResource(icon), label, Modifier.size(22.dp)) }
    }
}

@Composable
private fun MapChip(content: @Composable () -> Unit) {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 3.dp) {
        Box(Modifier.padding(horizontal = 14.dp, vertical = 7.dp)) { content() }
    }
}

/** 通った道、停車地点、開始と終了を描く地図。記録できなかった区間は点線にする。 */
@Composable
private fun RouteMap(
    result: TripResult, focus: Segment?, source: MapSource, expanded: Boolean, wholeRequests: Int, modifier: Modifier,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = remember {
        MapLibre.getInstance(context)
        MapView(context).apply { onCreate(null) }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var moved by remember { mutableStateOf(false) } // 利用者が地図を動かしたか
    var whole by remember(focus) { mutableStateOf(false) } // 区間を選んでいても、経路全体を表示する

    fun fitCamera() {
        val path = focus?.path?.takeUnless { whole } ?: result.segments.flatMap { s -> s.path }
        map?.let { fit(it, path, context.resources.displayMetrics.density, expanded, size.height) }
    }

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
            m.addOnCameraMoveStartedListener { if (it == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) moved = true }
            when (source) {
                MapSource.GSI -> m.setStyle(Style.Builder().fromJson(GSI_STYLE)) { style = it }
                MapSource.OPEN_FREE_MAP ->
                    m.setStyle(Style.Builder().fromUri("https://tiles.openfreemap.org/styles/liberty")) {
                        useJapaneseNames(it)
                        style = it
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

    // OpenFreeMapにつながらないときは地理院地図に切り替える。通信がなくても失敗は通知されないので、時間で判断する。
    // 地理院地図の書式はアプリ内にあるため、背景が読めなくても経路の線は描ける。
    LaunchedEffect(map) {
        val m = map ?: return@LaunchedEffect
        delay(6_000)
        if (style == null) m.setStyle(Style.Builder().fromJson(GSI_STYLE)) { style = it }
    }
    LaunchedEffect(style, result) { style?.let { draw(it, result) } }
    // 記録中の更新で、利用者が動かした地図の位置を戻さない。
    LaunchedEffect(map, focus) {
        moved = false
        fitCamera()
    }
    LaunchedEffect(wholeRequests) {
        if (wholeRequests > 0) {
            whole = true
            moved = false
            fitCamera()
        }
    }
    // 全画面との切り替えや画面の回転で大きさが変わったら合わせ直す。利用者が動かした後は、見ている場所を保つ。
    LaunchedEffect(size) {
        withFrameNanos { }
        if (!moved) fitCamera()
    }
    AndroidView({ view }, modifier.onSizeChanged { size = it })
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

/** 全画面では、上に重ねた日付と凡例、下のボタンに経路が隠れないよう、余白を広くする。 */
private fun fit(map: MapLibreMap, path: List<LatLng>, density: Float, expanded: Boolean, height: Int) {
    if (path.isEmpty()) return
    val points = path.map { org.maplibre.android.geometry.LatLng(it.lat, it.lng) }
    val north = path.maxOf { it.lat }
    val south = path.minOf { it.lat }
    val east = path.maxOf { it.lng }
    val west = path.minOf { it.lng }
    val update = if (north - south < 0.001 && east - west < 0.001) {
        CameraUpdateFactory.newLatLngZoom(points.first(), 16.0)
    } else {
        fun px(dp: Int) = (dp * density).toInt()
        var top = px(if (expanded) 160 else 36)
        var bottom = px(if (expanded) 100 else 36)
        // 横向きなど地図が低いときは、余白が地図より大きくならないように縮める。
        if (height > 0 && top + bottom > height / 2) {
            top = top * (height / 2) / (top + bottom)
            bottom = minOf(bottom, height / 2 - top)
        }
        CameraUpdateFactory.newLatLngBounds(LatLngBounds.from(north, east, south, west), px(36), top, px(36), bottom)
    }
    map.moveCamera(update)
}
