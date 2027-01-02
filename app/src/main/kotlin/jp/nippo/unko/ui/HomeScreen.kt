package jp.nippo.unko.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.nippo.core.SegmentType
import jp.nippo.unko.LiveState
import jp.nippo.unko.PlaceNames
import jp.nippo.unko.Prefs
import jp.nippo.unko.R
import jp.nippo.unko.RecordingService
import jp.nippo.unko.Trip
import jp.nippo.unko.app
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun HomeScreen(onHistory: () -> Unit, onSettings: () -> Unit, onSetup: () -> Unit) {
    val context = LocalContext.current
    val live by RecordingService.state.collectAsStateWithLifecycle()
    val finished by RecordingService.finished.collectAsStateWithLifecycle()
    val ready = rememberReadiness()
    val now = rememberNow()
    var confirm by rememberSaveable { mutableStateOf(false) }
    var askBattery by rememberSaveable { mutableStateOf(false) }
    val forceStoppedAt = remember(live?.tripId) { context.app.prefs.forceStoppedAt }

    // サービスが止まっていても、終了していない運行があれば「運行終了」を押せるようにする。
    // サービスが動いている間は持たない。残しておくと、終了した直後に「記録が止まっています」と出てしまう。
    val active by produceState<Trip?>(null, live == null, finished) {
        value = if (live == null) withContext(Dispatchers.IO) { context.app.db.activeTrip() } else null
    }
    val stopName by produceState<String?>(null, live?.stopPos) {
        value = live?.stopPos?.let { withContext(Dispatchers.IO) { PlaceNames(context.app.db.places(), emptyMap()).name(it) } }
    }
    var lastPointAt by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(confirm) {
        if (confirm) {
            lastPointAt = withContext(Dispatchers.IO) {
                context.app.db.activeTrip()?.let { context.app.db.points(it.id).lastOrNull()?.timeMs }
            }
        }
    }
    val recording = live != null || active != null

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            NavButton("履歴", R.drawable.ic_history, onHistory)
            NavButton("設定", R.drawable.ic_settings, onSettings)
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val height = maxHeight
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp)) {
                HeroPanel(Modifier.fillMaxWidth().heightIn(min = height - 16.dp), Arrangement.Center) {
                    Status(live, recording, now, stopName)
                }
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val warning = when {
                forceStoppedAt > 0 -> "${date(forceStoppedAt)} ${clock(forceStoppedAt)}に、運行中のアプリが強制停止されました。端末の省電力機能の可能性があります"
                !ready.location -> "位置情報が許可されていないため、記録できません"
                !ready.locationOn -> "端末の位置情報がオフです。オンにしてください"
                ready.powerSaveBlocks -> "省電力モードがオンです。画面を消すと記録が途切れることがあります"
                !ready.battery -> "電池の設定が済んでいないため、スリープ中に記録が途切れることがあります"
                else -> null
            }
            if (warning != null) {
                Surface(onClick = { context.app.prefs.forceStoppedAt = 0; onSetup() }, shape = ButtonShape, color = MaterialTheme.colorScheme.errorContainer) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)) {
                        Text(warning, fontSize = 15.sp)
                        Text("準備画面を開く", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (!recording && context.app.prefs.vehicles.isNotEmpty()) key(finished) { VehiclePicker(context.app.prefs) }
            BigButton("運行開始", R.drawable.ic_play, StartColors, enabled = !recording) {
                when {
                    !ready.location -> onSetup()
                    !ready.battery -> askBattery = true
                    else -> RecordingService.start(context)
                }
            }
            BigButton("運行終了", R.drawable.ic_stop, EndColors, enabled = recording) {
                confirm = true
            }
        }
    }

    if (askBattery) {
        AlertDialog(
            onDismissRequest = { askBattery = false },
            title = { Text("電池の設定が済んでいません") },
            text = { Text("このまま始めると、画面を消したあとに端末がアプリを止め、記録が途切れることがあります。") },
            confirmButton = { TextButton({ askBattery = false; onSetup() }) { Text("設定する") } },
            dismissButton = { TextButton({ askBattery = false; RecordingService.start(context) }) { Text("このまま開始") } },
        )
    }
    if (confirm) {
        val last = lastPointAt
        val stale = last != null && now - last > 10 * 60_000
        fun finish(at: Long) {
            confirm = false
            RecordingService.finish(context, at)
        }
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("運行を終了しますか?") },
            text = {
                Text(if (stale) "${date(last)} ${clock(last)} を最後に、位置を記録できていません。" else "記録を終了して履歴に保存します。")
            },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    if (stale) TextButton(onClick = { finish(last) }) { Text("${clock(last)}で終了する") }
                    TextButton(onClick = { finish(System.currentTimeMillis()) }) {
                        Text(if (stale) "今の時刻で終了する" else "終了する")
                    }
                }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("続ける") } },
        )
    }
}

private val StartColors = listOf(Color(0xFF257A73), Color(0xFF16514E))
private val EndColors = listOf(Color(0xFFB25344), Color(0xFF822F26))

@Composable
private fun NavButton(label: String, @DrawableRes icon: Int, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(onClick, shape = CircleShape, color = scheme.surfaceContainer, shadowElevation = 1.dp) {
        Row(Modifier.heightIn(min = 44.dp).padding(start = 16.dp, end = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(icon), null, Modifier.size(19.dp), tint = scheme.primary)
            Text(label, Modifier.padding(start = 8.dp), fontSize = 16.sp, letterSpacing = 1.sp)
        }
    }
}

/** 設定で登録した車種から選ぶ。登録がなければ出さない。 */
@Composable
private fun VehiclePicker(prefs: Prefs) {
    val vehicles = remember { prefs.vehicles }
    var selected by remember { mutableStateOf(prefs.vehicle) }
    var open by remember { mutableStateOf(false) }
    var width by remember { mutableIntStateOf(0) }
    Box(Modifier.onSizeChanged { width = it.width }) {
        Surface({ open = true }, shape = ButtonShape, color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 1.dp) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_truck), null, Modifier.padding(end = 10.dp).size(22.dp), tint = MaterialTheme.colorScheme.primary)
                Caption("車種")
                Text(selected ?: return@Row, Modifier.weight(1f).padding(horizontal = 14.dp), fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(painterResource(R.drawable.ic_expand), null)
            }
        }
        DropdownMenu(
            open, onDismissRequest = { open = false }, Modifier.width(with(LocalDensity.current) { width.toDp() }),
            offset = DpOffset(0.dp, 6.dp), shape = ButtonShape, containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            vehicles.forEach {
                DropdownMenuItem(
                    text = { Text(it, fontSize = 18.sp) },
                    onClick = { open = false; selected = it; prefs.vehicle = it },
                    trailingIcon = { if (it == selected) Icon(painterResource(R.drawable.ic_check), null, tint = MaterialTheme.colorScheme.primary) },
                )
            }
        }
    }
}

/** 今の状態と経過時間。待機中は現在時刻を出す。濃い色のパネルの上に描く。 */
@Composable
private fun Status(live: LiveState?, recording: Boolean, now: Long, stopName: String?) {
    val (label, color) = when {
        live == null && recording -> "記録が止まっています" to HeroRed
        live == null -> "待機中" to HeroMuted
        live.lastFixAt == null -> "GPSを受信しています" to HeroMuted
        live.type == SegmentType.STOP -> "停車中" to HeroAmber
        else -> "走行中" to HeroTeal
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(18.dp).background(color.copy(alpha = 0.25f), CircleShape), Alignment.Center) {
            Box(Modifier.size(9.dp).background(color, CircleShape))
        }
        Text(label, Modifier.padding(start = 10.dp), color = color, fontSize = 18.sp, fontWeight = FontWeight.Medium, letterSpacing = 2.sp)
    }
    Text(
        if (live == null) clock(now) else stopwatch(now - live.segmentStartedAt),
        Modifier.padding(vertical = 4.dp), style = figures(72.sp, FontWeight.ExtraLight), maxLines = 1,
    )
    if (live != null && stopName != null) Text(stopName, Modifier.padding(bottom = 8.dp), fontSize = 20.sp, fontWeight = FontWeight.Medium)
    Text(
        if (live == null) date(now) else listOfNotNull("${clock(live.startedAt)} に運行を開始", live.vehicle).joinToString("  "),
        color = HeroMuted, fontSize = 15.sp,
    )
    if (live?.lastFixAt != null && now - live.lastFixAt > 60_000) {
        Text("GPSが${duration(now - live.lastFixAt)}届いていません", Modifier.padding(top = 10.dp), color = HeroRed, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun BigButton(label: String, @DrawableRes icon: Int, colors: List<Color>, enabled: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(24.dp)
    val filled = if (enabled) {
        Modifier.shadow(8.dp, shape, ambientColor = colors.last(), spotColor = colors.last()).background(Brush.linearGradient(colors), shape)
    } else {
        Modifier
    }
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 90.dp).then(filled),
        shape = shape,
        border = if (enabled) null else BorderStroke(1.dp, scheme.outlineVariant),
        elevation = null,
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.Transparent, contentColor = Color.White,
            disabledContainerColor = scheme.surfaceContainer.copy(alpha = 0.5f), disabledContentColor = scheme.outline,
        ),
    ) {
        Icon(painterResource(icon), null, Modifier.size(24.dp))
        Text(label, Modifier.padding(start = 12.dp), fontSize = 27.sp, fontWeight = FontWeight.Medium, letterSpacing = 4.sp)
    }
}
