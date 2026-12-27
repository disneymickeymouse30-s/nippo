package jp.nippo.unko.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.core.content.FileProvider
import jp.nippo.core.Export
import jp.nippo.core.Gap
import jp.nippo.core.LatLng
import jp.nippo.core.Segment
import jp.nippo.core.SegmentType
import jp.nippo.core.TripResult
import jp.nippo.core.googleMapsUrl
import jp.nippo.unko.R
import jp.nippo.unko.Trip
import jp.nippo.unko.app
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.ZoneId

private data class Loaded(val trip: Trip, val result: TripResult, val now: Long)

@Composable
fun DetailScreen(tripId: Long, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val loaded by produceState<Loaded?>(null, tripId) {
        while (true) {
            value = withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                context.app.db.trip(tripId)?.let { Loaded(it, context.app.db.compute(it, now), now) }
            }
            if (value?.trip?.endedAt != null) break
            delay(10_000) // 記録中の運行は表示を更新し続ける
        }
    }
    var focus by remember { mutableStateOf<Segment?>(null) }
    var menu by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        val data = loaded
        TopBar(data?.let { date(it.trip.startedAt) } ?: "", onBack) {
            if (data != null) Box {
                IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more), "メニュー") }
                DropdownMenu(menu, onDismissRequest = { menu = false }) {
                    listOf("CSV(表計算)" to "csv", "KML(マイマップ)" to "kml", "GPX" to "gpx").forEach { (label, ext) ->
                        DropdownMenuItem(text = { Text("${label}で書き出す") }, onClick = {
                            menu = false
                            scope.launch { share(context, data, ext) }
                        })
                    }
                    if (data.trip.endedAt != null) {
                        DropdownMenuItem(
                            text = { Text("この運行を削除", color = MaterialTheme.colorScheme.error) },
                            onClick = { menu = false; delete = true },
                        )
                    }
                }
            }
        }
        if (data == null) return@Column
        RouteMap(data.result, focus, context.app.prefs.mapSource, Modifier.fillMaxWidth().weight(0.45f))
        Timeline(data.result, data.now, Modifier.weight(0.55f)) { focus = it }
    }

    if (delete) {
        AlertDialog(
            onDismissRequest = { delete = false },
            title = { Text("この運行を削除しますか?") },
            text = { Text("経路と記録がこの端末から消えます。元に戻せません。") },
            confirmButton = {
                TextButton(onClick = {
                    delete = false
                    scope.launch {
                        withContext(Dispatchers.IO) { context.app.db.deleteTrip(tripId) }
                        onBack()
                    }
                }) { Text("削除する", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { delete = false }) { Text("やめる") } },
        )
    }
}

private fun TripResult.total(type: SegmentType, now: Long) =
    segments.filter { it.type == type }.sumOf { (it.endMs ?: now) - it.startMs }

/** 集計と、走行・停車を1本の線でつないだ時系列。 */
@Composable
internal fun Timeline(result: TripResult, now: Long, modifier: Modifier = Modifier, onFocus: (Segment) -> Unit) {
    val rows = Export.labeled(result)
    LazyColumn(modifier, contentPadding = PaddingValues(start = 24.dp, end = 16.dp, top = 18.dp, bottom = 28.dp)) {
        item {
            val scheme = MaterialTheme.colorScheme
            val stats = listOf(
                Triple("距離", km(result.distanceM), scheme.onSurface),
                Triple("走行", duration(result.total(SegmentType.DRIVE, now)), scheme.primary),
                Triple("停車", duration(result.total(SegmentType.STOP, now)), scheme.tertiary),
            )
            Row(Modifier.fillMaxWidth()) { stats.forEach { Caption(it.first, Modifier.weight(1f)) } }
            // 数字だけの欄と漢字を含む欄で高さがずれないよう、基準線でそろえる。
            Row(Modifier.fillMaxWidth().padding(bottom = 18.dp)) {
                stats.forEach { (_, value, color) ->
                    Text(value, Modifier.weight(1f).alignByBaseline(), color = color, style = figures(20.sp, FontWeight.Medium), maxLines = 1)
                }
            }
        }
        itemsIndexed(rows) { i, (label, s) ->
            SegmentRow(label, s, now, result.gaps, last = i == rows.lastIndex) { onFocus(s) }
        }
    }
}

@Composable
private fun SegmentRow(label: String, s: Segment, now: Long, gaps: List<Gap>, last: Boolean, onFocus: () -> Unit) {
    val end = s.endMs ?: now
    val stop = s.type == SegmentType.STOP
    val scheme = MaterialTheme.colorScheme
    val color = if (stop) scheme.tertiary else scheme.primary
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = "地図で表示", onClick = onFocus)
            .drawBehind {
                // 走行は実線、停車は細い線。上端の丸が区間の始まり。
                val x = 7.dp.toPx()
                val top = 13.dp.toPx()
                val bottom = if (last) size.height - 12.dp.toPx() else size.height + top
                drawLine(color, Offset(x, top), Offset(x, bottom), if (stop) 1.5.dp.toPx() else 4.dp.toPx())
                drawCircle(scheme.surface, 7.dp.toPx(), Offset(x, top))
                drawCircle(color, 5.5.dp.toPx(), Offset(x, top), style = if (stop) Stroke(3.dp.toPx()) else Fill)
            }
            .padding(start = 30.dp, bottom = 18.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(end = 8.dp), Arrangement.SpaceBetween) {
                Text(label, color = color, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                Text(
                    duration(end - s.startMs) + if (stop) "" else "  ${km(s.distanceM)}",
                    style = figures(17.sp, FontWeight.Medium),
                )
            }
            if (stop) {
                Place("${clock(s.startMs)}〜${s.endMs?.let(::clock) ?: ""}", s.startPos)
            } else {
                Place("${clock(s.startMs)} 開始", s.startPos)
                if (s.endMs != null) Place("${clock(end)} 終了", s.endPos)
            }
            gaps.filter { it.fromMs < end && it.toMs > s.startMs }.forEach {
                val from = maxOf(it.fromMs, s.startMs)
                val to = minOf(it.toMs, end)
                Text("記録なし ${clock(from)}〜${clock(to)}(${duration(to - from)})", color = scheme.error, fontSize = 14.sp)
            }
        }
    }
}

@Composable
private fun Place(label: String, pos: LatLng?) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = figures(16.sp))
        if (pos != null) {
            OutlinedButton(
                onClick = { openMaps(context, pos) },
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
                contentPadding = PaddingValues(horizontal = 16.dp),
            ) { Text("Googleマップで開く", fontSize = 14.sp) }
        } else {
            Caption("位置なし")
        }
    }
}

private fun openMaps(context: Context, pos: LatLng) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, googleMapsUrl(pos).toUri()))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "地図を開けるアプリがありません", Toast.LENGTH_LONG).show()
    }
}

private suspend fun share(context: Context, d: Loaded, ext: String) {
    val file = withContext(Dispatchers.IO) {
        val zone = ZoneId.systemDefault()
        val text = when (ext) {
            "csv" -> Export.csv(d.result, zone)
            "kml" -> Export.kml(d.result, zone)
            else -> Export.gpx(context.app.db.points(d.trip.id))
        }
        val dir = File(context.cacheDir, "export").apply { deleteRecursively(); mkdirs() }
        File(dir, "unko-${fileStamp(d.trip.startedAt)}.$ext").apply { writeText(text) }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val mime = when (ext) {
        "csv" -> "text/csv"
        "kml" -> "application/vnd.google-earth.kml+xml"
        else -> "application/gpx+xml"
    }
    val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "書き出し先を選ぶ"))
}
