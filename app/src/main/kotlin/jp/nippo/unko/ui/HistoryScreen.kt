package jp.nippo.unko.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import jp.nippo.unko.Trip
import jp.nippo.unko.app
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun HistoryScreen(onBack: () -> Unit, onOpen: (Long) -> Unit) {
    val context = LocalContext.current
    val trips by produceState<List<Trip>?>(null) {
        value = withContext(Dispatchers.IO) { context.app.db.allTrips() }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        TopBar("履歴", onBack)
        val list = trips ?: return@Column
        if (list.isEmpty()) {
            Text("まだ記録がありません。\nトップ画面の「運行開始」を押すと記録が始まります。", Modifier.padding(24.dp))
        }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(list, key = { it.id }) { t ->
                Card(onClick = { onOpen(t.id) }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "${date(t.startedAt)}  ${clock(t.startedAt)}〜${t.endedAt?.let(::clock) ?: ""}",
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                        )
                        if (t.endedAt == null) {
                            Text("記録中", color = StartGreen, fontWeight = FontWeight.Bold)
                        } else {
                            Text("${km(t.distanceM)}  走行 ${duration(t.driveMs)}  停車 ${duration(t.stopMs)}")
                        }
                    }
                }
            }
        }
    }
}
