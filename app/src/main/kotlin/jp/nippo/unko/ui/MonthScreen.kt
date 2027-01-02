package jp.nippo.unko.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.nippo.unko.R
import jp.nippo.unko.Reports
import jp.nippo.unko.Totals
import jp.nippo.unko.Trip
import jp.nippo.unko.app
import jp.nippo.unko.byVehicle
import jp.nippo.unko.dateOf
import jp.nippo.unko.tripsIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth

/** 月の合計、車種ごと、日ごとの集計。月報と日報のPDFもここから作る。 */
@Composable
fun MonthScreen(month: YearMonth, onBack: () -> Unit) {
    val app = LocalContext.current.app
    val loaded by produceState<List<Trip>?>(null, month) {
        value = withContext(Dispatchers.IO) { app.db.tripsIn(month) }
    }
    var monthly by remember { mutableStateOf(false) }
    var daily by remember { mutableStateOf<LocalDate?>(null) }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        TopBar("${month.year}年${month.monthValue}月の集計", onBack)
        val trips = loaded ?: return@Column
        if (trips.isEmpty()) {
            Caption("この月に終了した運行はありません。", Modifier.padding(24.dp))
            return@Column
        }
        val total = Totals(trips)
        val days = trips.groupBy { dateOf(it.startedAt) }.toList().sortedByDescending { it.first }
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp)) {
            item {
                HeroPanel(Modifier.fillMaxWidth(), routeFrom = 0.46f) {
                    Text("走行距離", color = HeroMuted, fontSize = 14.sp)
                    Text(km(total.distanceM), style = figures(46.sp, FontWeight.ExtraLight))
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        listOf("運行日数" to "${total.days}日", "走行" to duration(total.driveMs), "停車" to duration(total.stopMs)).forEach { (label, value) ->
                            Column(Modifier.weight(1f)) {
                                Text(label, color = HeroMuted, fontSize = 13.sp)
                                Text(value, style = figures(18.sp, FontWeight.Medium))
                            }
                        }
                    }
                }
                Button({ monthly = true }, Modifier.fillMaxWidth().padding(top = 14.dp).heightIn(min = 56.dp), shape = ButtonShape) {
                    Text("月報をPDFにする", fontSize = 17.sp)
                }
            }
            val vehicles = byVehicle(trips)
            if (vehicles.isNotEmpty()) {
                item {
                    Section("車種別")
                    Panel(padding = PaddingValues(horizontal = 18.dp, vertical = 2.dp)) {
                        vehicles.forEachIndexed { i, (name, sum) ->
                            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Line {
                                Column(Modifier.weight(1f)) {
                                    Text(name, fontSize = 17.sp)
                                    Caption("${sum.days}日  走行 ${duration(sum.driveMs)}  停車 ${duration(sum.stopMs)}")
                                }
                                Text(km(sum.distanceM), style = figures(18.sp, FontWeight.Medium))
                            }
                        }
                    }
                }
            }
            item { Section("日別") }
            items(days) { (date, t) ->
                val sum = Totals(t)
                Panel(Modifier.padding(bottom = 10.dp), PaddingValues(horizontal = 18.dp)) {
                    Line {
                        Column(Modifier.width(52.dp)) {
                            Text("${date.dayOfMonth}", style = figures(24.sp, FontWeight.Light))
                            Caption(weekday(t.first().startedAt))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(km(sum.distanceM), style = figures(18.sp, FontWeight.Medium))
                            Caption("走行 ${duration(sum.driveMs)}\n停車 ${duration(sum.stopMs)}")
                        }
                        PillButton("日報PDF", R.drawable.ic_doc) { daily = date }
                    }
                }
            }
        }
        if (monthly) {
            PdfDialog("運行月報_${month.year}-%02d".format(month.monthValue), { Reports.monthly(month, trips) }) { monthly = false }
        }
        daily?.let { DailyPdf(it) { daily = null } }
    }
}

/** その日の運行をすべてまとめた日報。 */
@Composable
fun DailyPdf(date: LocalDate, onClose: () -> Unit) {
    val app = LocalContext.current.app
    PdfDialog("運行日報_$date", { Reports.daily(app, date) }, onClose)
}

@Composable
private fun Section(title: String) = Text(title, Modifier.padding(start = 8.dp, top = 24.dp, bottom = 8.dp), fontSize = 17.sp, fontWeight = FontWeight.Medium)

@Composable
private fun Line(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically, content = content,
    )
}
