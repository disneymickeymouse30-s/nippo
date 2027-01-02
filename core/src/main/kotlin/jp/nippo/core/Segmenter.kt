package jp.nippo.core

import kotlin.math.roundToLong

private const val MINUTE_MS = 60_000L

/**
 * 「9:00〜9:42」のように、分まで表示した時刻どうしの差。
 * 区間の時間をこれで数えると、足した値が運行全体の時間と必ず一致する。
 */
fun clockMs(fromMs: Long, toMs: Long) = (toMs / MINUTE_MS - fromMs / MINUTE_MS) * MINUTE_MS

data class SegmentConfig(
    /** この時間とどまったら停車とみなす。 */
    val stopMs: Long = 5 * 60_000L,
    /** 停車地点からこの距離だけ離れたら走行を再開したとみなす。 */
    val restartM: Double = 30.0,
)

enum class SegmentType { DRIVE, STOP }

/**
 * 確定または進行中の1区間。[endMs] が null の間は進行中。
 * [path] は走行区間の軌跡。停車区間では停車地点1点だけを持つ。
 */
data class Segment(
    val type: SegmentType,
    val startMs: Long,
    val endMs: Long?,
    val path: List<LatLng>,
    val distanceM: Double,
) {
    val startPos: LatLng? get() = path.firstOrNull()
    val endPos: LatLng? get() = path.lastOrNull()

    /** 表示する距離。0.1km単位。 */
    val shownM get() = (distanceM / 100).roundToLong() * 100.0
}

/** 位置を記録できなかった時間帯。 */
data class Gap(val fromMs: Long, val toMs: Long, val from: LatLng?, val to: LatLng?)

/** 合計は、区間ごとに表示する単位(分、0.1km)にそろえてから足す。画面や帳票の内訳と必ず一致する。 */
data class TripResult(val segments: List<Segment>, val gaps: List<Gap>) {
    fun totalMs(type: SegmentType, nowMs: Long) =
        segments.filter { it.type == type }.sumOf { clockMs(it.startMs, it.endMs ?: nowMs) }

    val distanceM get() = segments.sumOf { it.shownM }
}

/**
 * 測位を時刻順に受け取り、走行と停車に区切る。
 *
 * 判定には測位の時刻だけを使い、タイマーは使わない。端末のスリープで処理が
 * 遅れても結果は変わらず、保存済みの測位を流し直せば同じ状態を復元できる。
 */
class Segmenter(private val tripStartMs: Long, private val config: SegmentConfig = SegmentConfig()) {
    private val done = mutableListOf<Segment>()
    private val gaps = mutableListOf<Gap>()

    private var type = SegmentType.DRIVE
    private var segStartMs = tripStartMs
    private var stopCenter: LatLng? = null

    /** 現在の走行区間の軌跡のうち、[cluster] より前の確定部分。 */
    private val drivePath = mutableListOf<Fix>()

    /** 直近の「30m以内にとどまっている」測位のまとまり。 */
    private val cluster = ArrayList<Fix>()
    private var clusterLat = 0.0
    private var clusterLng = 0.0

    /** 範囲外に出た測位。2回続いたときに初めて「移動した」とみなす。 */
    private val outside = ArrayList<Fix>()

    /** 運行開始から一度も範囲を出ていないか。 */
    private var neverMoved = true

    private var last: Fix? = null
    private var jumps = 0

    val currentType get() = type
    val currentStartMs get() = segStartMs
    val lastFixMs get() = last?.timeMs

    /** 停車中なら、その地点。 */
    val currentStopPos get() = stopCenter.takeIf { type == SegmentType.STOP }

    /** 停車地点にとどまっているので、測位の間隔を延ばしてよいか。離れた測位が1回でもあれば false。 */
    val canSlowDown get() = type == SegmentType.STOP && outside.isEmpty()

    /** @return 停車と走行が切り替わったら true */
    fun add(fix: Fix): Boolean {
        if (!accept(fix)) return false
        val prevMs = last?.timeMs ?: tripStartMs
        if (fix.timeMs - prevMs > GAP_MS) gaps += Gap(prevMs, fix.timeMs, last?.pos, fix.pos)
        last = fix
        return if (type == SegmentType.DRIVE) addWhileDriving(fix) else addWhileStopped(fix)
    }

    /** [nowMs] 時点の区間一覧。[finished] なら最後の区間を閉じる。状態は変えない。 */
    fun snapshot(nowMs: Long, finished: Boolean): TripResult {
        val end = maxOf(nowMs, segStartMs)
        val open = currentSegment(if (finished) end else null)
        val lastMs = last?.timeMs ?: tripStartMs
        val tail = if (end - lastMs > GAP_MS) listOf(Gap(lastMs, end, last?.pos, null)) else emptyList()
        return TripResult(done + open, gaps + tail)
    }

    private fun currentSegment(endMs: Long?): Segment {
        if (type == SegmentType.STOP) {
            return Segment(SegmentType.STOP, segStartMs, endMs, listOfNotNull(stopCenter), 0.0)
        }
        return drive(drivePath + cluster + outside, endMs, null)
    }

    private fun drive(fixes: List<Fix>, endMs: Long?, endPos: LatLng?): Segment {
        // 前の停車地点から線をつなぎ、30m分の隙間を作らない。
        val path = listOfNotNull(stopCenter) + fixes.map { it.pos } + listOfNotNull(endPos)
        return Segment(SegmentType.DRIVE, segStartMs, endMs, path, pathLengthM(path))
    }

    private fun accept(fix: Fix): Boolean {
        if (fix.timeMs < tripStartMs || fix.accuracyM > MAX_ACCURACY_M) return false
        val l = last ?: return true
        if (fix.timeMs <= l.timeMs) return false
        val speed = distanceM(l.pos, fix.pos) / ((fix.timeMs - l.timeMs) / 1000.0)
        // 誤差の範囲内の動きは「飛び」と扱わない。続けて3回なら基準側の誤りとみて受け入れる。
        if (speed > MAX_SPEED_MPS && distanceM(l.pos, fix.pos) > 100) {
            if (++jumps < 3) return false
            if (neverMoved) restartFromHere()
        }
        jumps = 0
        return true
    }

    /** 測位の開始直後に届いた見当違いの位置を、出発地点として残さない。 */
    private fun restartFromHere() {
        moveClusterStart(emptyList(), 0)
        drivePath.clear()
        gaps.clear()
        last = null
        if (type == SegmentType.STOP) {
            type = SegmentType.DRIVE
            stopCenter = null
        }
    }

    private fun isOutside(center: LatLng, fix: Fix): Boolean {
        val d = distanceM(center, fix.pos)
        return d >= config.restartM && d > fix.accuracyM
    }

    private fun addWhileDriving(fix: Fix): Boolean {
        if (cluster.isEmpty()) {
            appendToCluster(fix)
            return false
        }
        val center = LatLng(clusterLat / cluster.size, clusterLng / cluster.size)
        if (isOutside(center, fix)) {
            outside += fix
            if (outside.size >= CONFIRM_FIXES) rebuildCluster(fix)
            return false
        }
        outside.forEach(::appendToCluster)
        outside.clear()
        appendToCluster(fix)
        return confirmStop()
    }

    private fun appendToCluster(f: Fix) {
        cluster += f
        clusterLat += f.lat
        clusterLng += f.lng
    }

    /** 範囲を出たので、最新の測位の近くに連続してある分だけを新しいまとまりにする。 */
    private fun rebuildCluster(latest: Fix) {
        neverMoved = false
        val all = cluster + outside
        val from = all.indexOfLast { distanceM(it.pos, latest.pos) > config.restartM } + 1
        moveClusterStart(all, from)
    }

    private fun moveClusterStart(all: List<Fix>, from: Int) {
        drivePath += all.subList(0, from)
        val rest = all.subList(from, all.size).toList()
        cluster.clear()
        outside.clear()
        clusterLat = 0.0
        clusterLng = 0.0
        rest.forEach(::appendToCluster)
    }

    private fun confirmStop(): Boolean {
        val now = cluster.last().timeMs
        if (now - cluster.first().timeMs < config.stopMs) return false
        val center = medianPos(cluster.filter { now - it.timeMs <= config.stopMs })
        val from = settledIndex(center)
        val startMs = if (neverMoved) tripStartMs else cluster[from].timeMs
        if (now - startMs < config.stopMs) {
            // 範囲内で少し動いていた。落ち着いた時点から数え直す。
            moveClusterStart(cluster.toList(), from)
            return false
        }
        if (!neverMoved) {
            done += drive(drivePath + cluster.subList(0, from), startMs, center)
        }
        type = SegmentType.STOP
        segStartMs = startMs
        stopCenter = center
        drivePath.clear()
        moveClusterStart(emptyList(), 0)
        return true
    }

    /** 停車地点に入ったまま出なくなった最初の測位。単発のふらつきは無視する。 */
    private fun settledIndex(center: LatLng): Int {
        var from = cluster.indexOfFirst { distanceM(it.pos, center) <= SETTLE_M }.coerceAtLeast(0)
        var run = 0
        for (i in from until cluster.size) {
            val far = distanceM(cluster[i].pos, center) > maxOf(SETTLE_M, cluster[i].accuracyM.toDouble())
            if (far) run++ else {
                if (run >= SETTLE_BREAK_FIXES) from = i
                run = 0
            }
        }
        return from
    }

    private fun addWhileStopped(fix: Fix): Boolean {
        val center = stopCenter ?: return false
        if (!isOutside(center, fix)) {
            outside.clear()
            return false
        }
        outside += fix
        if (outside.size < CONFIRM_FIXES) return false
        val restartMs = outside.first().timeMs
        done += Segment(SegmentType.STOP, segStartMs, restartMs, listOf(center), 0.0)
        type = SegmentType.DRIVE
        segStartMs = restartMs
        neverMoved = false
        rebuildCluster(fix)
        return true
    }

    companion object {
        /** これより長く測位がなければ「記録なし」と表示する。 */
        const val GAP_MS = 60_000L
        /** これより誤差の大きい測位は経路に使わない。 */
        const val MAX_ACCURACY_M = 50f
        private const val MAX_SPEED_MPS = 70.0
        private const val SETTLE_M = 15.0
        private const val SETTLE_BREAK_FIXES = 3
        private const val CONFIRM_FIXES = 2

        fun run(startMs: Long, endMs: Long?, nowMs: Long, fixes: Iterable<Fix>, config: SegmentConfig): TripResult {
            val s = Segmenter(startMs, config)
            fixes.forEach { if (endMs == null || it.timeMs <= endMs) s.add(it) }
            return s.snapshot(endMs ?: nowMs, endMs != null)
        }
    }
}
