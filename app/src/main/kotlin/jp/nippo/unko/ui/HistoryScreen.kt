package jp.nippo.unko.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.nippo.unko.Trip
import jp.nippo.unko.app
import jp.nippo.unko.dateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.YearMonth

@Composable
fun HistoryScreen(onBack: () -> Unit, onOpen: (Long) -> Unit, onMonth: (YearMonth) -> Unit) {
    val context = LocalContext.current
    val trips by produceState<List<Trip>?>(null) {
        value = withContext(Dispatchers.IO) { context.app.db.allTrips() }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        TopBar("履歴", onBack)
        val list = trips ?: return@Column
        if (list.isEmpty()) {
            Caption("まだ記録がありません。\nトップ画面の「運行開始」を押すと記録が始まります。", Modifier.padding(24.dp))
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            list.groupBy { YearMonth.from(dateOf(it.startedAt)) }.forEach { (month, trips) ->
                item(key = month.toString()) {
                    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Caption("${month.year}年${month.monthValue}月")
                        TextButton({ onMonth(month) }) { Text("集計とPDF", fontSize = 16.sp) }
                    }
                }
                items(trips, key = { it.id }) { TripRow(it) { onOpen(it.id) } }
            }
        }
    }
}

@Composable
private fun TripRow(t: Trip, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.clickable(onClick = onClick).padding(horizontal = 24.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(52.dp)) {
                Text(day(t.startedAt), style = figures(28.sp, FontWeight.Light))
                Caption(weekday(t.startedAt))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text("${clock(t.startedAt)}〜${t.endedAt?.let(::clock) ?: ""}", style = figures(17.sp))
                    if (t.endedAt != null) Text(km(t.distanceM), style = figures(17.sp, FontWeight.Medium))
                }
                if (t.endedAt == null) {
                    Text("記録中", color = scheme.primary, fontWeight = FontWeight.Medium)
                } else {
                    Ratio(t.driveMs, t.stopMs)
                    Caption("走行 ${duration(t.driveMs)}  停車 ${duration(t.stopMs)}")
                    if (t.vehicle != null) Caption(t.vehicle)
                }
            }
        }
        HorizontalDivider(color = scheme.outlineVariant)
    }
}

/** 運行時間のうち、走行と停車の割合。 */
@Composable
private fun Ratio(driveMs: Long, stopMs: Long) {
    Row(Modifier.fillMaxWidth().height(4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        listOf(driveMs to MaterialTheme.colorScheme.primary, stopMs to MaterialTheme.colorScheme.tertiary).forEach { (ms, color) ->
            if (ms > 0) Box(Modifier.weight(ms.toFloat()).fillMaxHeight().background(color, CircleShape))
        }
    }
}
