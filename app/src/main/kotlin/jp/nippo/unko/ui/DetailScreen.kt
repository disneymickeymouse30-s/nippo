package jp.nippo.unko.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import jp.nippo.core.Export
import jp.nippo.core.LatLng
import jp.nippo.core.Segment
import jp.nippo.core.SegmentType
import jp.nippo.core.TripResult
import jp.nippo.core.clockMs
import jp.nippo.core.distanceM
import jp.nippo.core.googleMapsUrl
import jp.nippo.unko.PlaceNames
import jp.nippo.unko.R
import jp.nippo.unko.Trip
import jp.nippo.unko.app
import jp.nippo.unko.dateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId

/** [addressing] は住所を調べている途中。 */
data class Loaded(val trip: Trip, val result: TripResult, val names: PlaceNames, val now: Long, val addressing: Boolean)

@Composable
fun DetailScreen(tripId: Long, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var edits by remember { mutableIntStateOf(0) } // 名前や車種を変えるたびに増やし、読み直す
    val loaded by produceState<Loaded?>(null, tripId, edits) {
        val app = context.app
        while (true) {
            val data = withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                app.db.trip(tripId)?.let { Loaded(it, app.db.compute(it, now), app.addressBook.names(tripId), now, addressing = true) }
            } ?: break
            value = data
            app.addressBook.fill(tripId, data.result)
            value = data.copy(names = withContext(Dispatchers.IO) { app.addressBook.names(tripId) }, addressing = false)
            if (data.trip.endedAt != null) break
            delay(10_000) // 記録中の運行は表示を更新し続ける
        }
    }
    var focus by remember { mutableStateOf<Segment?>(null) }
    var menu by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf<LatLng?>(null) }
    var vehicle by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(false) } // 地図を全画面で表示している
    val timeline = rememberLazyListState() // 全画面から戻っても、一覧の位置を保つ
    BackHandler(expanded) { expanded = false }

    Column(Modifier.fillMaxSize().then(if (expanded) Modifier else Modifier.safeDrawingPadding())) {
        val data = loaded
        if (!expanded) TopBar(data?.let { date(it.trip.startedAt) } ?: "", onBack) {
            if (data != null) Box {
                IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more), "メニュー") }
                DropdownMenu(menu, onDismissRequest = { menu = false }, shape = ButtonShape) {
                    if (data.trip.endedAt != null) {
                        DropdownMenuItem(text = { Text("日報をPDFにする") }, onClick = { menu = false; report = true })
                    }
                    listOf("CSV(表計算)" to "csv", "KML(マイマップ)" to "kml", "GPX" to "gpx").forEach { (label, ext) ->
                        DropdownMenuItem(text = { Text("${label}で書き出す") }, onClick = {
                            menu = false
                            scope.launch { share(context, data, ext) }
                        })
                    }
                    if (context.app.prefs.vehicles.isNotEmpty()) {
                        DropdownMenuItem(text = { Text("車種を変更") }, onClick = { menu = false; vehicle = true })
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
        MapPanel(
            data.result, focus, context.app.prefs.mapSource, expanded, { expanded = it },
            "${date(data.trip.startedAt)}  ${km(data.result.distanceM)}", Modifier.fillMaxWidth().weight(if (expanded) 1f else 0.45f),
        )
        if (!expanded) Timeline(data, Modifier.weight(0.55f), timeline, onName = { naming = it }) { focus = it }
    }

    val data = loaded
    if (report && data != null) DailyPdf(dateOf(data.trip.startedAt)) { report = false }
    naming?.let { pos ->
        if (data != null) PlaceDialog(pos, data.names, onClose = { naming = null }) {
            naming = null
            edits++
        }
    }
    if (vehicle && data != null) {
        VehicleDialog(data.trip, onClose = { vehicle = false }) {
            vehicle = false
            edits++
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

/** 集計と、走行・停車を1本の線でつないだ時系列。 */
@Composable
internal fun Timeline(
    data: Loaded, modifier: Modifier = Modifier, state: LazyListState = rememberLazyListState(),
    onName: (LatLng) -> Unit, onFocus: (Segment) -> Unit,
) {
    val result = data.result
    val rows = Export.labeled(result)
    LazyColumn(modifier, state, contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 28.dp)) {
        item {
            val scheme = MaterialTheme.colorScheme
            val stats = listOf(
                Triple("距離", km(result.distanceM), scheme.onSurface),
                Triple("走行", duration(result.totalMs(SegmentType.DRIVE, data.now)), scheme.primary),
                Triple("停車", duration(result.totalMs(SegmentType.STOP, data.now)), scheme.tertiary),
            )
            Panel(Modifier.padding(bottom = 14.dp)) {
                Row(Modifier.fillMaxWidth()) { stats.forEach { Caption(it.first, Modifier.weight(1f)) } }
                // 数字だけの欄と漢字を含む欄で高さがずれないよう、基準線でそろえる。
                Row(Modifier.fillMaxWidth()) {
                    stats.forEach { (_, value, color) ->
                        Text(value, Modifier.weight(1f).alignByBaseline(), color = color, style = figures(22.sp, FontWeight.Medium), maxLines = 1)
                    }
                }
                data.trip.vehicle?.let {
                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(R.drawable.ic_truck), null, Modifier.padding(end = 8.dp).size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                        Caption("車種  $it")
                    }
                }
            }
        }
        itemsIndexed(rows) { i, (label, s) ->
            SegmentRow(label, s, data, first = i == 0, last = i == rows.lastIndex, onName) { onFocus(s) }
        }
    }
}

@Composable
private fun SegmentRow(label: String, s: Segment, data: Loaded, first: Boolean, last: Boolean, onName: (LatLng) -> Unit, onFocus: () -> Unit) {
    val end = s.endMs ?: data.now
    val stop = s.type == SegmentType.STOP
    val scheme = MaterialTheme.colorScheme
    val color = if (stop) scheme.tertiary else scheme.primary
    Row(
        Modifier.fillMaxWidth()
            .drawBehind {
                // 走行は実線、停車は細い線。上端の丸が区間の始まり。
                val x = 7.dp.toPx()
                val top = 24.dp.toPx()
                val bottom = if (last) size.height - 24.dp.toPx() else size.height + top
                drawLine(color, Offset(x, top), Offset(x, bottom), if (stop) 1.5.dp.toPx() else 4.dp.toPx())
                drawCircle(scheme.surface, 8.dp.toPx(), Offset(x, top))
                drawCircle(color, 5.5.dp.toPx(), Offset(x, top), style = if (stop) Stroke(3.dp.toPx()) else Fill)
            }
            .padding(start = 22.dp, bottom = 10.dp),
    ) {
        Panel(padding = PaddingValues()) {
            Column(Modifier.fillMaxWidth().clickable(onClickLabel = "地図で表示", onClick = onFocus).padding(horizontal = 14.dp, vertical = 12.dp)) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                    Text(label, color = color, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                    Text(
                        duration(clockMs(s.startMs, end)) + if (stop) "" else "  ${km(s.shownM)}",
                        style = figures(17.sp, FontWeight.Medium),
                    )
                }
                // 名前の登録は停車と、運行の最初と最後に出す。走行の両端は隣の停車と同じ地点なので省く。
                if (stop) {
                    Spot("${clock(s.startMs)}〜${s.endMs?.let(::clock) ?: ""}", s.startPos, data, onName)
                } else {
                    Spot("${clock(s.startMs)} 開始", s.startPos, data, onName.takeIf { first })
                    if (s.endMs != null) Spot("${clock(end)} 終了", s.endPos, data, onName.takeIf { last })
                }
                data.result.gaps.filter { it.fromMs < end && it.toMs > s.startMs }.forEach {
                    val from = maxOf(it.fromMs, s.startMs)
                    val to = minOf(it.toMs, end)
                    Text(
                        "記録なし ${clock(from)}〜${clock(to)}(${duration(clockMs(from, to))})",
                        Modifier.padding(top = 8.dp), color = scheme.error, fontSize = 14.sp,
                    )
                }
            }
        }
    }
}

/** 時刻、地点の名前(なければ住所)、Googleマップへのリンク。[onName] があれば名前を登録できる。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Spot(label: String, pos: LatLng?, data: Loaded, onName: ((LatLng) -> Unit)?) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Text(label, style = figures(15.sp), color = scheme.onSurfaceVariant)
        if (pos == null) {
            Caption("位置なし")
            return@Column
        }
        val name = data.names.name(pos)
        if (name != null) {
            Text(name, fontSize = 17.sp, fontWeight = FontWeight.Medium)
        } else {
            Text(
                data.names.address(pos) ?: if (data.addressing) "住所を調べています" else "住所は、通信できるときに開くと表示されます",
                fontSize = 15.sp,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PillButton("Googleマップで開く", R.drawable.ic_pin) { openMaps(context, pos) }
            if (onName != null) {
                PillButton(
                    if (name == null) "地点名を登録" else "地点名を変更", R.drawable.ic_edit,
                    color = scheme.surfaceContainerHighest, content = scheme.onSurface,
                ) { onName(pos) }
            }
        }
    }
}

/** 地点名の登録と変更。登録した地点から離れた停車では、別の地点として登録するかを選べる。 */
@Composable
private fun PlaceDialog(pos: LatLng, names: PlaceNames, onClose: () -> Unit, onSaved: () -> Unit) {
    val db = LocalContext.current.app.db
    val scope = rememberCoroutineScope()
    val current = names.registered(pos)
    val away = current?.let { distanceM(it.pos, pos) } ?: 0.0
    var separate by remember { mutableStateOf(away > 30) }
    fun save(work: () -> Unit) {
        scope.launch {
            withContext(Dispatchers.IO) { work() }
            onSaved()
        }
    }
    NameDialog(
        title = if (names.name(pos) == null) "地点名を登録" else "地点名を変更",
        initial = names.name(pos).orEmpty(), hint = "例: 本社倉庫", action = "登録する", onClose = onClose,
        extra = {
            if (current != null && away > 30) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(separate, role = Role.Checkbox) { separate = it },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(separate, onCheckedChange = null)
                    Text("「${current.name}」とは別の地点にする", Modifier.padding(start = 10.dp), fontSize = 15.sp)
                }
            }
            Caption("ここから${PlaceNames.RADIUS_M.toInt()}m以内の停車に、これまでの記録も含めて、この名前が付きます。")
            if (current != null) {
                TextButton({ save { db.deletePlace(current.id) } }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                    Text("「${current.name}」の登録を削除", color = MaterialTheme.colorScheme.error)
                }
            }
        },
    ) { name -> save { if (current == null || separate) db.addPlace(name, pos) else db.renamePlace(current.id, name) } }
}

/** 記録した後の車種の修正。 */
@Composable
private fun VehicleDialog(trip: Trip, onClose: () -> Unit, onSaved: () -> Unit) {
    val app = LocalContext.current.app
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("車種を変更") },
        text = {
            Column {
                (app.prefs.vehicles + null).forEach { name ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp).selectable(name == trip.vehicle, role = Role.RadioButton) {
                            scope.launch {
                                withContext(Dispatchers.IO) { app.db.setVehicle(trip.id, name) }
                                onSaved()
                            }
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(name == trip.vehicle, onClick = null)
                        Text(name ?: "未設定", Modifier.padding(start = 12.dp), fontSize = 17.sp)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text("やめる") } },
    )
}

private fun openMaps(context: Context, pos: LatLng) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, googleMapsUrl(pos).toUri()))
    } catch (_: ActivityNotFoundException) {
        toast(context, "地図を開けるアプリがありません")
    }
}

private suspend fun share(context: Context, d: Loaded, ext: String) {
    val file = withContext(Dispatchers.IO) {
        val zone = ZoneId.systemDefault()
        val text = when (ext) {
            "csv" -> Export.csv(d.result, zone, d.names::label)
            "kml" -> Export.kml(d.result, zone, d.names::label)
            else -> Export.gpx(context.app.db.points(d.trip.id))
        }
        exportFile(context, "unko-${fileStamp(d.trip.startedAt)}.$ext").apply { writeText(text) }
    }
    val mime = when (ext) {
        "csv" -> "text/csv"
        "kml" -> "application/vnd.google-earth.kml+xml"
        else -> "application/gpx+xml"
    }
    sendFile(context, file, mime, "書き出し先を選ぶ")
}
