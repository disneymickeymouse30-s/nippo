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

    /** 登録した車種。プルダウンに出す順で、設定で並べ替えられる。 */
    var vehicles: List<String>
        get() = sp.getString("vehicles", null)?.split('\n').orEmpty().filter { it.isNotEmpty() }
        set(v) = sp.edit { putString("vehicles", v.joinToString("\n")) }

    /** スタート画面に最初から出す車種。 */
    var defaultVehicle: String?
        get() = vehicles.let { v -> sp.getString("defaultVehicle", null)?.takeIf { it in v } ?: v.firstOrNull() }
        set(v) = sp.edit { putString("defaultVehicle", v) }

    /** スタート画面で選んでいる車種。null を入れると [defaultVehicle] に戻る。 */
    var vehicle: String?
        get() = sp.getString("vehicle", null)?.takeIf { it in vehicles } ?: defaultVehicle
        set(v) = sp.edit { putString("vehicle", v) }

    /** 運行中に強制停止された時刻。利用者が準備画面を開いて確かめたら 0 に戻す。 */
    var forceStoppedAt: Long
        get() = sp.getLong("forceStoppedAt", 0)
        set(v) = sp.edit { putLong("forceStoppedAt", v) }

    var setupSeen: Boolean
        get() = sp.getBoolean("setupSeen", false)
        set(v) = sp.edit { putBoolean("setupSeen", v) }
}

fun configOf(stopMinutes: Int, restartMeters: Int) = SegmentConfig(stopMinutes * 60_000L, restartMeters.toDouble())
