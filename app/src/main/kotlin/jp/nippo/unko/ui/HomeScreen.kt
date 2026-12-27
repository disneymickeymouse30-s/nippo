package jp.nippo.unko.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.nippo.core.SegmentType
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

    // サービスが止まっていても、終了していない運行があれば「運行終了」を押せるようにする。
    var active by remember { mutableStateOf<Trip?>(null) }
    var lastPointAt by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(live?.tripId, finished) {
        withContext(Dispatchers.IO) { context.app.db.activeTrip() }.let { active = it }
    }
    LaunchedEffect(confirm) {
        if (confirm) {
            lastPointAt = withContext(Dispatchers.IO) {
                context.app.db.activeTrip()?.let { context.app.db.points(it.id).lastOrNull()?.timeMs }
            }
        }
    }
    val recording = live != null || active != null

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = onHistory) { Text("履歴", fontSize = 18.sp) }
            TextButton(onClick = onSettings) { Text("設定", fontSize = 18.sp) }
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
        ) {
            val s = live
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val label = when {
                    s == null && recording -> "記録が止まっています"
                    s == null -> "待機中"
                    s.lastFixAt == null -> "GPSを受信しています"
                    s.type == SegmentType.STOP -> "停車中"
                    else -> "走行中"
                }
                val color = when {
                    s == null -> MaterialTheme.colorScheme.onSurfaceVariant
                    s.type == SegmentType.STOP -> StopOrange
                    else -> StartGreen
                }
                Text(label, color = color, fontSize = 28.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                if (s != null) {
                    Text(stopwatch(now - s.segmentStartedAt), fontSize = 44.sp, fontWeight = FontWeight.Medium)
                    Text("${clock(s.startedAt)} 運行開始", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (s.lastFixAt != null && now - s.lastFixAt > 60_000) {
                        Text(
                            "GPSが${duration(now - s.lastFixAt)}届いていません",
                            color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            val warning = when {
                !ready.location -> "位置情報が許可されていないため、記録できません"
                !ready.locationOn -> "端末の位置情報がオフです。オンにしてください"
                ready.powerSaveBlocks -> "省電力モードがオンです。画面を消すと記録が途切れることがあります"
                !ready.battery -> "電池の設定が済んでいないため、スリープ中に記録が途切れることがあります"
                else -> null
            }
            if (warning != null) {
                Card(
                    onClick = onSetup,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                ) {
                    Text("$warning\n準備画面を開く ›", Modifier.fillMaxWidth().padding(16.dp))
                }
            }

            BigButton("運行開始", StartGreen, enabled = !recording) {
                if (ready.location) RecordingService.start(context) else onSetup()
            }
            BigButton("運行終了", FinishRed, enabled = recording) { confirm = true }
        }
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

@Composable
private fun BigButton(label: String, color: Color, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
        shape = RoundedCornerShape(20.dp),
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White),
    ) { Text(label, fontSize = 34.sp, fontWeight = FontWeight.Bold) }
}
