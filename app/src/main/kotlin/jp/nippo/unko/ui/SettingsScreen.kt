package jp.nippo.unko.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.nippo.unko.BuildConfig
import jp.nippo.unko.MapSource
import jp.nippo.unko.app

@Composable
fun SettingsScreen(onBack: () -> Unit, onSetup: () -> Unit, onLog: () -> Unit) {
    val prefs = LocalContext.current.app.prefs
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        TopBar("設定", onBack)
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(26.dp),
        ) {
            Choice("停車とみなす時間", listOf(3, 5, 10, 15), prefs.stopMinutes, { "${it}分" }) { prefs.stopMinutes = it }
            Choice("走行を再開したとみなす距離", listOf(30, 50, 100), prefs.restartMeters, { "${it}m" }) { prefs.restartMeters = it }
            Caption("時間と距離の変更は、次の運行から使われます。")
            Choice("地図", MapSource.entries, prefs.mapSource, { it.label }) { prefs.mapSource = it }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onSetup, Modifier.fillMaxWidth().heightIn(min = 56.dp), shape = RoundedCornerShape(14.dp)) { Text("記録の準備を確認する", fontSize = 16.sp) }
                OutlinedButton(onLog, Modifier.fillMaxWidth().heightIn(min = 56.dp), shape = RoundedCornerShape(14.dp)) { Text("動作記録を見る", fontSize = 16.sp) }
            }
            Caption(
                "記録はこの端末の中だけに保存されます。地図の表示には通信が必要です。\n" +
                    "地図: OpenFreeMap © OpenMapTiles、Data from OpenStreetMap / 国土地理院「地理院タイル」(色を調整して表示)\n" +
                    "バージョン ${BuildConfig.VERSION_NAME}",
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choice(title: String, options: List<T>, initial: T, label: (T) -> String, onSelect: (T) -> Unit) {
    var selected by remember { mutableStateOf(initial) }
    Column {
        Text(title, Modifier.padding(bottom = 6.dp), fontSize = 17.sp, fontWeight = FontWeight.Medium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach {
                FilterChip(it == selected, onClick = { selected = it; onSelect(it) }, shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.heightIn(min = 44.dp), label = { Text(label(it), fontSize = 16.sp) })
            }
        }
    }
}
