package jp.nippo.core

/**
 * Googleの位置情報サービス(以下Google)と端末のGPSのどちらの測位を使うかを決める。
 *
 * ふだんはGoogleだけを使う。届かない、または同じ位置が続くときだけGPSも動かし、
 * GPSから確かな位置が来ている間はそちらだけを使う。2つを混ぜると、止まったままの古い位置が
 * 「まだ停車地点にいる」証拠になり、動き出しを見落とすため。
 *
 * 時刻はすべて端末の起動からの経過ミリ秒。
 */
class SourcePicker(startedMs: Long) {
    private var lastUsableMs = startedMs
    private var lastGpsMs: Long? = null
    private var healthySinceMs: Long? = null
    private var prev: LatLng? = null
    private var sameCount = 0

    /** 端末のGPSも動かすべきか。 */
    var backup = false
        private set

    /** 同じ位置が続いているか。実際に静止しているだけの場合もある。 */
    val frozen get() = sameCount >= FROZEN_REPEATS

    fun missing(nowMs: Long, intervalMs: Long) = nowMs - lastUsableMs > limit(intervalMs)

    /** 定期的に呼ぶ。@return [backup] が切り替わったら true */
    fun check(nowMs: Long, intervalMs: Long): Boolean {
        val bad = frozen || missing(nowMs, intervalMs)
        if (bad) healthySinceMs = null else if (healthySinceMs == null) healthySinceMs = nowMs
        val next = bad || (backup && nowMs - (healthySinceMs ?: nowMs) < RECOVER_MS)
        return (next != backup).also { backup = next }
    }

    /** @return この測位を記録に使うか */
    fun onFused(fix: Fix, nowMs: Long, intervalMs: Long): Boolean {
        if (fix.pos == prev) sameCount++ else sameCount = 0
        prev = fix.pos
        if (fix.accuracyM <= Segmenter.MAX_ACCURACY_M) lastUsableMs = nowMs
        val gps = lastGpsMs
        return !(backup && gps != null && nowMs - gps <= limit(intervalMs))
    }

    /** @return この測位を記録に使うか */
    fun onGps(fix: Fix, nowMs: Long, intervalMs: Long): Boolean {
        // Googleの位置が届いているなら、屋内などで揺れるGPSに置き換えて停車を壊さない。
        val max = if (missing(nowMs, intervalMs)) Segmenter.MAX_ACCURACY_M else GOOD_ACCURACY_M
        if (!backup || fix.accuracyM > max) return false
        lastGpsMs = nowMs
        return true
    }

    private fun limit(intervalMs: Long) = maxOf(10_000L, intervalMs * 3)

    private companion object {
        const val FROZEN_REPEATS = 3
        const val RECOVER_MS = 60_000L
        const val GOOD_ACCURACY_M = 20f
    }
}
