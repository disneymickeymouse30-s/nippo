package jp.nippo.unko.ui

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.nippo.unko.BuildConfig
import jp.nippo.unko.MapSource
import jp.nippo.unko.Prefs
import jp.nippo.unko.R
import jp.nippo.unko.app

@Composable
fun SettingsScreen(onBack: () -> Unit, onSetup: () -> Unit, onLog: () -> Unit) {
    val prefs = LocalContext.current.app.prefs
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        TopBar("設定", onBack)
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Panel { Vehicles(prefs) }
            Panel {
                Choice("停車とみなす時間", listOf(3, 5, 10, 15), prefs.stopMinutes, { "${it}分" }) { prefs.stopMinutes = it }
                Box(Modifier.padding(top = 10.dp)) {
                    Choice("走行を再開したとみなす距離", listOf(30, 50, 100), prefs.restartMeters, { "${it}m" }) { prefs.restartMeters = it }
                }
                Caption("時間と距離の変更は、次の運行から使われます。", Modifier.padding(top = 6.dp))
            }
            Panel { Choice("地図", MapSource.entries, prefs.mapSource, { it.label }) { prefs.mapSource = it } }
            Panel(padding = PaddingValues()) {
                Link("記録の準備を確認する", onSetup)
                HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Link("動作記録を見る", onLog)
            }
            Caption(
                "記録はこの端末の中だけに保存されます。地図と住所の表示には通信が必要です。" +
                    "住所を調べるときだけ、その地点の位置をAndroidの住所検索(Google)に送ります。\n" +
                    "地図: OpenFreeMap © OpenMapTiles、Data from OpenStreetMap / 国土地理院「地理院タイル」(色を調整して表示)\n" +
                    "SA・PAの名前と位置: © OpenStreetMap contributors(ODbL)\n" +
                    "バージョン ${BuildConfig.VERSION_NAME}",
                Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun Link(label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 16.sp)
        Icon(painterResource(R.drawable.ic_expand), null, Modifier.rotate(-90f), MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 車種の登録と並べ替え。選んだものがスタート画面の初期値になる。 */
@Composable
private fun Vehicles(prefs: Prefs) {
    var vehicles by remember { mutableStateOf(prefs.vehicles) }
    var default by remember { mutableStateOf(prefs.defaultVehicle) }
    var adding by remember { mutableStateOf(false) }
    fun save(list: List<String>) {
        prefs.vehicles = list
        vehicles = list
        default = prefs.defaultVehicle
    }
    fun move(from: Int, step: Int) {
        // 初期値を選んでいない間は先頭が初期値になるので、並べ替える前の初期値に決める。
        prefs.defaultVehicle = default
        save(vehicles.toMutableList().apply { add(from + step, removeAt(from)) })
    }
    Column {
        Text("車種", fontSize = 17.sp, fontWeight = FontWeight.Medium)
        if (vehicles.isNotEmpty()) Caption("選んだ車種が、スタート画面の初期値になります。")
        if (vehicles.size > 1) Caption("矢印で、プルダウンの順番を変えられます。")
        vehicles.forEachIndexed { i, name ->
            key(name) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).selectable(name == default, role = Role.RadioButton) { prefs.defaultVehicle = name; default = name },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(name == default, onClick = null)
                    Text(name, Modifier.weight(1f).padding(horizontal = 12.dp), fontSize = 17.sp)
                    if (vehicles.size > 1) {
                        IconButton({ move(i, -1) }, enabled = i > 0) { Icon(painterResource(R.drawable.ic_up), "${name}を上へ") }
                        IconButton({ move(i, 1) }, enabled = i < vehicles.lastIndex) { Icon(painterResource(R.drawable.ic_expand), "${name}を下へ") }
                    }
                    TextButton({ save(vehicles - name) }) { Text("削除", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
        val scheme = MaterialTheme.colorScheme
        Button(
            { adding = true }, Modifier.padding(top = 8.dp).fillMaxWidth().heightIn(min = 52.dp), shape = ButtonShape,
            colors = ButtonDefaults.buttonColors(containerColor = scheme.primaryContainer, contentColor = scheme.onPrimaryContainer),
        ) {
            Icon(painterResource(R.drawable.ic_add), null, Modifier.size(20.dp))
            Text("車種を追加", Modifier.padding(start = 8.dp), fontSize = 16.sp)
        }
    }
    if (adding) {
        NameDialog("車種を追加", "", "例: 2tトラック", "追加する", onClose = { adding = false }) { name ->
            if (name !in vehicles) save(vehicles + name)
            adding = false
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
