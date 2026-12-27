package jp.nippo.unko.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.core.content.FileProvider
import jp.nippo.core.Export
import jp.nippo.core.Gap
import jp.nippo.core.LatLng
import jp.nippo.core.Segment
import jp.nippo.core.SegmentType
import jp.nippo.core.TripResult
import jp.nippo.core.googleMapsUrl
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
        TopBar(data?.let { "${date(it.trip.startedAt)}の運行" } ?: "", onBack) {
            if (data != null) Box {
                TextButton(onClick = { menu = true }) { Text("メニュー") }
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
        LazyColumn(
            Modifier.weight(0.55f),
            contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Text(
                    "${km(data.result.distanceM)}  走行 ${duration(total(data, SegmentType.DRIVE))}  停車 ${duration(total(data, SegmentType.STOP))}",
                    fontWeight = FontWeight.Bold,
                )
            }
            items(Export.labeled(data.result)) { (label, s) ->
                SegmentCard(label, s, data.now, data.result.gaps, onFocus = { focus = s })
            }
        }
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

private fun total(d: Loaded, type: SegmentType) =
    d.result.segments.filter { it.type == type }.sumOf { (it.endMs ?: d.now) - it.startMs }

@Composable
private fun SegmentCard(label: String, s: Segment, now: Long, gaps: List<Gap>, onFocus: () -> Unit) {
    val end = s.endMs ?: now
    val stop = s.type == SegmentType.STOP
    Card(Modifier.fillMaxWidth().clickable(onClickLabel = "地図で表示", onClick = onFocus)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(label, color = if (stop) StopOrange else MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                Text(duration(end - s.startMs) + if (stop) "" else "  ${km(s.distanceM)}", fontWeight = FontWeight.Bold)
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
                Text(
                    "記録なし ${clock(from)}〜${clock(to)}(${duration(to - from)})",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun Place(label: String, pos: LatLng?) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        if (pos != null) {
            OutlinedButton(onClick = { openMaps(context, pos) }) { Text("Googleマップで開く") }
        } else {
            Text("位置なし")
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
