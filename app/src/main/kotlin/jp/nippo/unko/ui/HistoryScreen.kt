package jp.nippo.unko.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.nippo.unko.R
import jp.nippo.unko.Trip
import jp.nippo.unko.app
import jp.nippo.unko.dateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.YearMonth

@Composable
fun HistoryScreen(onBack: () -> Unit, onOpen: (Long) -> Unit, onMonth: (YearMonth) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var deletions by remember { mutableIntStateOf(0) } // 削除するたびに増やし、読み直す
    val trips by produceState<List<Trip>?>(null, deletions) {
        value = withContext(Dispatchers.IO) { context.app.db.allTrips() }
    }
    // null でなければ、削除する運行を選んでいる途中。
    var selected by rememberSaveable { mutableStateOf<Set<Long>?>(null) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    BackHandler(selected != null) { selected = null }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        val list = trips
        val picked = selected
        val deletable = list.orEmpty().deletableIds()
        if (picked == null) {
            TopBar("履歴", onBack) {
                if (deletable.isNotEmpty()) TextButton({ selected = emptySet() }) { Text("選んで削除", fontSize = 16.sp) }
            }
        } else {
            TopBar("${picked.size}件を選択", { selected = null }) {
                val all = picked.containsAll(deletable)
                TextButton({ selected = if (all) emptySet() else deletable }) { Text(if (all) "すべて解除" else "すべて選択", fontSize = 16.sp) }
            }
        }
        if (list == null) return@Column
        if (list.isEmpty()) {
            Caption("まだ記録がありません。\nトップ画面の「運行開始」を押すと記録が始まります。", Modifier.padding(24.dp))
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp)) {
            list.groupBy { YearMonth.from(dateOf(it.startedAt)) }.forEach { (month, trips) ->
                item(key = month.toString()) {
                    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 12.dp, bottom = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Text("${month.year}年${month.monthValue}月", fontSize = 17.sp, fontWeight = FontWeight.Medium)
                        val ids = trips.deletableIds()
                        if (picked == null) {
                            PillButton("集計とPDF", R.drawable.ic_chart) { onMonth(month) }
                        } else if (ids.isNotEmpty()) {
                            val all = picked.containsAll(ids)
                            TextButton({ selected = if (all) picked - ids else picked + ids }) { Text(if (all) "この月を解除" else "この月を選択", fontSize = 16.sp) }
                        }
                    }
                }
                items(trips, key = { it.id }) { t ->
                    TripRow(
                        t, checked = picked?.contains(t.id),
                        onClick = { if (picked == null) onOpen(t.id) else selected = if (t.id in picked) picked - t.id else picked + t.id },
                        onLongClick = { if (t.endedAt != null) selected = setOf(t.id) },
                    )
                }
            }
        }
        if (picked != null) {
            Button(
                { confirm = true },
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp).heightIn(min = 56.dp),
                enabled = picked.isNotEmpty(), shape = ButtonShape,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
            ) { Text(if (picked.isEmpty()) "削除する運行を選んでください" else "${picked.size}件を削除", fontSize = 17.sp) }
        }
    }

    val picked = selected
    if (confirm && picked != null) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("${picked.size}件の運行を削除しますか?") },
            text = { Text("経路と記録がこの端末から消えます。元に戻せません。") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    selected = null
                    scope.launch {
                        withContext(Dispatchers.IO) { picked.forEach(context.app.db::deleteTrip) }
                        deletions++
                    }
                }) { Text("削除する", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("やめる") } },
        )
    }
}

/** 記録中の運行は消せない。 */
private fun List<Trip>.deletableIds() = filter { it.endedAt != null }.map { it.id }.toSet()

/** 1回の運行のカード。[checked] が null でなければ、削除する運行を選んでいる途中。 */
@Composable
private fun TripRow(t: Trip, checked: Boolean?, onClick: () -> Unit, onLongClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val recording = t.endedAt == null
    val action = when {
        checked == null -> Modifier.combinedClickable(onClick = onClick, onLongClickLabel = "選んで削除", onLongClick = onLongClick)
        recording -> Modifier
        else -> Modifier.toggleable(checked, role = Role.Checkbox) { onClick() }
    }
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp), CardShape, scheme.surfaceContainer, shadowElevation = 1.dp,
        border = if (checked == true) BorderStroke(1.5.dp, scheme.primary) else null,
    ) {
        Row(action.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (checked != null) Checkbox(checked, onCheckedChange = null, Modifier.padding(end = 12.dp), enabled = !recording)
            Column(
                Modifier.width(52.dp).background(scheme.primaryContainer, RoundedCornerShape(14.dp)).padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(day(t.startedAt), color = scheme.onPrimaryContainer, style = figures(24.sp, FontWeight.Light))
                Text(weekday(t.startedAt), color = scheme.onPrimaryContainer, fontSize = 13.sp)
            }
            Column(Modifier.padding(start = 14.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text("${clock(t.startedAt)}〜${t.endedAt?.let(::clock) ?: ""}", style = figures(17.sp, FontWeight.Medium))
                    if (!recording) Text(km(t.distanceM), style = figures(20.sp, FontWeight.Medium))
                }
                if (recording) {
                    Text("記録中", color = scheme.primary, fontWeight = FontWeight.Medium)
                    if (checked != null) Caption("運行終了すると削除できます")
                } else {
                    Ratio(t.driveMs, t.stopMs)
                    Caption("走行 ${duration(t.driveMs)}  停車 ${duration(t.stopMs)}")
                    if (t.vehicle != null) Caption(t.vehicle)
                }
            }
        }
    }
}

/** 運行時間のうち、走行と停車の割合。 */
@Composable
private fun Ratio(driveMs: Long, stopMs: Long) {
    Row(Modifier.fillMaxWidth().height(5.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        listOf(driveMs to MaterialTheme.colorScheme.primary, stopMs to MaterialTheme.colorScheme.tertiary).forEach { (ms, color) ->
            if (ms > 0) Box(Modifier.weight(ms.toFloat()).fillMaxHeight().background(color, CircleShape))
        }
    }
}
