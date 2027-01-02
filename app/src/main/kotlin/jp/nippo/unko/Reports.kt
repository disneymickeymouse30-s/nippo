package jp.nippo.unko

import jp.nippo.core.Export
import jp.nippo.core.LatLng
import jp.nippo.core.SegmentType
import jp.nippo.core.TripResult
import jp.nippo.core.clockMs
import jp.nippo.unko.ui.clock
import jp.nippo.unko.ui.date
import jp.nippo.unko.ui.duration
import jp.nippo.unko.ui.fullDate
import jp.nippo.unko.ui.km
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

fun dateOf(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()

private fun LocalDate.startMs() = atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

/** 日をまたぐ運行は、始まった日と月に入れる。 */
fun Db.tripsOn(date: LocalDate) = finishedTrips(date.startMs(), date.plusDays(1).startMs())

fun Db.tripsIn(month: YearMonth) = finishedTrips(month.atDay(1).startMs(), month.plusMonths(1).atDay(1).startMs())

/** 運行の合計。 */
class Totals(trips: List<Trip>) {
    val days = trips.distinctBy { dateOf(it.startedAt) }.size
    val distanceM = trips.sumOf { it.distanceM }
    val driveMs = trips.sumOf { it.driveMs }
    val stopMs = trips.sumOf { it.stopMs }
    val totalMs = driveMs + stopMs
}

/** 車種ごとの合計。車種を1つも記録していなければ空。 */
fun byVehicle(trips: List<Trip>): List<Pair<String, Totals>> =
    if (trips.all { it.vehicle == null }) emptyList()
    else trips.groupBy { it.vehicle ?: "未設定" }.map { (name, t) -> name to Totals(t) }.sortedByDescending { it.second.distanceM }

/** 日報に載せる1回の運行。 */
class DayTrip(val trip: Trip, val result: TripResult, val names: PlaceNames)

/** 日報と月報。 */
object Reports {
    suspend fun daily(app: App, date: LocalDate): Sheet = daily(
        date,
        app.db.tripsOn(date).map {
            val result = app.db.compute(it, 0)
            app.addressBook.fill(it.id, result)
            DayTrip(it, result, app.addressBook.names(it.id))
        },
    )

    fun daily(date: LocalDate, trips: List<DayTrip>) = Sheet("運行日報", fullDate(date)).apply {
        val all = trips.map { it.trip }
        val total = Totals(all)
        stats(
            listOfNotNull(
                all.mapNotNull { it.vehicle }.distinct().ifEmpty { null }?.let { "車種" to it.joinToString("、") },
                "運行時間" to duration(total.totalMs),
                "走行距離" to km(total.distanceM),
                "走行時間" to duration(total.driveMs),
                "停車時間" to duration(total.stopMs),
            ),
        )
        trips.forEachIndexed { i, t ->
            val end = t.trip.endedAt ?: return@forEachIndexed
            heading(
                listOfNotNull(
                    if (trips.size > 1) "${i + 1}回目" else null,
                    "${time(t.trip.startedAt, date)}〜${time(end, date)}",
                    if (trips.size > 1) t.trip.vehicle else null,
                    if (trips.size > 1) km(t.trip.distanceM) else null,
                ).joinToString("   "),
            )
            table(
                listOf(
                    Sheet.Column("区分", 46f), Sheet.Column("時刻", 88f), Sheet.Column("時間", 64f, right = true),
                    Sheet.Column("距離", 54f, right = true), Sheet.Column("場所", 263f),
                ),
                rows(date, t),
            )
        }
    }

    private fun rows(date: LocalDate, t: DayTrip) = Export.labeled(t.result).map { (label, s) ->
        val end = s.endMs ?: s.startMs
        val stop = s.type == SegmentType.STOP
        val gaps = t.result.gaps.filter { it.fromMs < end && it.toMs > s.startMs }.map {
            val from = maxOf(it.fromMs, s.startMs)
            val to = minOf(it.toMs, end)
            "※ ${time(from, date)}〜${time(to, date)} は位置の記録なし"
        }
        val place = if (stop) listOf(t.names.orCoordinates(s.startPos))
        else listOf("発 ${t.names.orCoordinates(s.startPos)}", "着 ${t.names.orCoordinates(s.endPos)}")
        Sheet.Row(
            listOf(label, "${time(s.startMs, date)}〜${time(end, date)}", duration(clockMs(s.startMs, end)), if (stop) "" else km(s.shownM), (place + gaps).joinToString("\n")),
            shaded = stop,
        )
    }

    private fun PlaceNames.orCoordinates(p: LatLng?) =
        if (p == null) "位置なし" else label(p) ?: String.format(Locale.US, "%.5f, %.5f", p.lat, p.lng)

    /** 日報の日付と違う日の時刻には、日付を付ける。 */
    private fun time(ms: Long, date: LocalDate) = dateOf(ms).let { if (it == date) clock(ms) else "${it.monthValue}/${it.dayOfMonth} ${clock(ms)}" }

    fun monthly(month: YearMonth, trips: List<Trip>) = Sheet("運行月報", "${month.year}年${month.monthValue}月").apply {
        val total = Totals(trips)
        stats(
            listOf(
                "運行日数" to "${total.days}日",
                "運行時間" to duration(total.totalMs),
                "走行距離" to km(total.distanceM),
                "走行時間" to duration(total.driveMs),
                "停車時間" to duration(total.stopMs),
            ),
        )
        val vehicles = byVehicle(trips)
        if (vehicles.isNotEmpty()) {
            heading("車種別")
            table(
                listOf(Sheet.Column("車種", 195f), number("日数"), number("走行距離"), number("走行時間"), number("停車時間")),
                vehicles.map { (name, t) -> Sheet.Row(listOf(name, "${t.days}日") + amounts(t)) },
            )
        }
        heading("運行別")
        table(
            listOf(
                Sheet.Column("日付", 72f), Sheet.Column("車種", 115f), Sheet.Column("開始〜終了", 88f),
                number("走行距離"), number("走行時間"), number("停車時間"),
            ),
            trips.map { t ->
                val day = dateOf(t.startedAt)
                Sheet.Row(listOf(date(t.startedAt), t.vehicle ?: "", "${clock(t.startedAt)}〜${time(t.endedAt ?: t.startedAt, day)}") + amounts(Totals(listOf(t))))
            } + Sheet.Row(listOf("合計", "", "") + amounts(total), shaded = true, bold = true),
            gap = 2.5f, // 25日ほど走った月が1枚に収まる
        )
    }

    private fun number(title: String) = Sheet.Column(title, 80f, right = true)

    private fun amounts(t: Totals) = listOf(km(t.distanceM), duration(t.driveMs), duration(t.stopMs))
}
