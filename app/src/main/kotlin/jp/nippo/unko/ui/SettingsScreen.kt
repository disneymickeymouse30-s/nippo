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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import jp.nippo.unko.BuildConfig
import jp.nippo.unko.MapSource
import jp.nippo.unko.app

@Composable
fun SettingsScreen(onBack: () -> Unit, onSetup: () -> Unit) {
    val prefs = LocalContext.current.app.prefs
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        TopBar("設定", onBack)
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Choice("停車とみなす時間", listOf(3, 5, 10, 15), prefs.stopMinutes, { "${it}分" }) { prefs.stopMinutes = it }
            Choice("走行を再開したとみなす距離", listOf(30, 50, 100), prefs.restartMeters, { "${it}m" }) { prefs.restartMeters = it }
            Text("時間と距離の変更は、次の運行から使われます。", style = MaterialTheme.typography.bodySmall)
            Choice("地図", MapSource.entries, prefs.mapSource, { it.label }) { prefs.mapSource = it }
            OutlinedButton(onSetup, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("記録の準備を確認する") }
            Text(
                "記録はこの端末の中だけに保存されます。地図の表示には通信が必要です。\n" +
                    "地図: OpenFreeMap © OpenMapTiles、Data from OpenStreetMap / 国土地理院「地理院タイル」\n" +
                    "バージョン ${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choice(title: String, options: List<T>, initial: T, label: (T) -> String, onSelect: (T) -> Unit) {
    var selected by remember { mutableStateOf(initial) }
    Column {
        Text(title, fontWeight = FontWeight.Bold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach {
                FilterChip(it == selected, onClick = { selected = it; onSelect(it) }, label = { Text(label(it)) })
            }
        }
    }
}
