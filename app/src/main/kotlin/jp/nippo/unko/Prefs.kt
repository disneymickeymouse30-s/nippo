package jp.nippo.unko

import android.content.Context
import androidx.core.content.edit
import jp.nippo.core.SegmentConfig

enum class MapSource(val label: String) { OPEN_FREE_MAP("標準(OpenFreeMap)"), GSI("地理院地図") }

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var stopMinutes: Int
        get() = sp.getInt("stopMinutes", 5)
        set(v) = sp.edit { putInt("stopMinutes", v) }

    var restartMeters: Int
        get() = sp.getInt("restartMeters", 30)
        set(v) = sp.edit { putInt("restartMeters", v) }

    var mapSource: MapSource
        get() = MapSource.entries.firstOrNull { it.name == sp.getString("map", null) } ?: MapSource.OPEN_FREE_MAP
        set(v) = sp.edit { putString("map", v.name) }

    /** 運行中に強制停止された時刻。利用者が準備画面を開いて確かめたら 0 に戻す。 */
    var forceStoppedAt: Long
        get() = sp.getLong("forceStoppedAt", 0)
        set(v) = sp.edit { putLong("forceStoppedAt", v) }

    var setupSeen: Boolean
        get() = sp.getBoolean("setupSeen", false)
        set(v) = sp.edit { putBoolean("setupSeen", v) }
}

fun configOf(stopMinutes: Int, restartMeters: Int) = SegmentConfig(stopMinutes * 60_000L, restartMeters.toDouble())
