package jp.nippo.unko

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import java.util.Locale

/** 動作記録の1行。場所がわかる情報は書かない。 */
data class LogLine(val timeMs: Long, val text: String)

/** 1分間に届いた測位の集計。 */
class FixStats {
    private class Source(val name: String) {
        var count = 0
        var used = 0
        var min = Float.MAX_VALUE
        var max = 0f
    }

    private val fused = Source("Google")
    private val gps = Source("GPS")

    fun add(fromGps: Boolean, accuracyM: Float, used: Boolean) = with(if (fromGps) gps else fused) {
        count++
        if (used) this.used++
        min = minOf(min, accuracyM)
        max = maxOf(max, accuracyM)
    }

    fun summary(): String = listOf(fused, gps).filter { it.count > 0 }.joinToString(" / ") {
        String.format(Locale.US, "%s %d件(使用%d) 誤差%.0f〜%.0fm", it.name, it.count, it.used, it.min, it.max)
    }.ifEmpty { "位置が届いていない" }
}

object Diagnostics {
    /** スリープや電源など、記録に影響する端末の変化。 */
    val events = IntentFilter().apply {
        addAction(Intent.ACTION_SCREEN_ON)
        addAction(Intent.ACTION_SCREEN_OFF)
        addAction(Intent.ACTION_POWER_CONNECTED)
        addAction(Intent.ACTION_POWER_DISCONNECTED)
        addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
        addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        addAction(LocationManager.MODE_CHANGED_ACTION)
        if (Build.VERSION.SDK_INT >= 33) addAction(PowerManager.ACTION_DEVICE_LIGHT_IDLE_MODE_CHANGED)
    }

    fun describe(context: Context, action: String?): String? {
        val pm = context.getSystemService(PowerManager::class.java)
        return when (action) {
            Intent.ACTION_SCREEN_ON -> "画面オン"
            Intent.ACTION_SCREEN_OFF -> "画面オフ"
            Intent.ACTION_POWER_CONNECTED -> "充電を開始"
            Intent.ACTION_POWER_DISCONNECTED -> "充電を終了"
            PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED -> if (pm.isDeviceIdleMode) "深いスリープに入った" else "深いスリープから出た"
            PowerManager.ACTION_DEVICE_LIGHT_IDLE_MODE_CHANGED ->
                if (Build.VERSION.SDK_INT >= 33 && pm.isDeviceLightIdleMode) "浅いスリープに入った" else "浅いスリープから出た"
            PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> if (pm.isPowerSaveMode) "省電力モードがオン" else "省電力モードがオフ"
            LocationManager.MODE_CHANGED_ACTION ->
                if (context.getSystemService(LocationManager::class.java).isLocationEnabled) "位置情報がオン" else "位置情報がオフ"
            else -> null
        }
    }

    /** 端末の今の状態。 */
    fun state(context: Context): String {
        val pm = context.getSystemService(PowerManager::class.java)
        val battery = context.getSystemService(BatteryManager::class.java)
        return listOfNotNull(
            if (pm.isInteractive) "画面オン" else "画面オフ",
            "深いスリープ".takeIf { pm.isDeviceIdleMode },
            "浅いスリープ".takeIf { Build.VERSION.SDK_INT >= 33 && pm.isDeviceLightIdleMode },
            "省電力モード".takeIf { pm.isPowerSaveMode },
            "充電中".takeIf { battery.isCharging },
            "電池${battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)}%",
        ).joinToString("・")
    }

    /** 端末の種類と設定。共有するファイルの先頭に付ける。 */
    fun device(context: Context): String {
        val r = Readiness.of(context)
        fun mark(ok: Boolean) = if (ok) "済" else "未"
        return "${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} / アプリ ${BuildConfig.VERSION_NAME}\n" +
            "位置情報の許可:${mark(r.location)} 常に許可:${mark(r.background)} 通知:${mark(r.notification)} 電池の最適化の解除:${mark(r.battery)}"
    }

    /** [sinceMs] 以降にアプリが終了した時刻と理由。アプリが動いていない間のことも端末が覚えている。 */
    fun exits(context: Context, sinceMs: Long): List<LogLine> {
        if (Build.VERSION.SDK_INT < 30) return emptyList()
        return history(context, sinceMs).map { LogLine(it.timestamp, "アプリが止まった: ${reason(it)}") }
    }

    /** [sinceMs] 以降で最後に強制停止された時刻。アプリの更新による停止は除く。 */
    fun lastForceStop(context: Context, sinceMs: Long): Long? {
        if (Build.VERSION.SDK_INT < 30) return null
        return history(context, sinceMs)
            .filter { it.reason == ApplicationExitInfo.REASON_USER_REQUESTED && "installPackage" !in it.description.orEmpty() }
            .maxOfOrNull { it.timestamp }
    }

    @androidx.annotation.RequiresApi(30)
    private fun history(context: Context, sinceMs: Long) =
        context.getSystemService(ActivityManager::class.java)
            .getHistoricalProcessExitReasons(null, 0, 20).filter { it.timestamp >= sinceMs }

    @androidx.annotation.RequiresApi(30)
    private fun reason(e: ApplicationExitInfo): String {
        val name = when (e.reason) {
            ApplicationExitInfo.REASON_ANR -> "応答なし"
            ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> "アプリの異常"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "メモリー不足"
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "端末が使いすぎと判断"
            ApplicationExitInfo.REASON_USER_REQUESTED -> "端末の省電力機能か、利用者の操作による強制停止"
            ApplicationExitInfo.REASON_USER_STOPPED -> "利用者の切り替え"
            ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "権限の変更"
            ApplicationExitInfo.REASON_SIGNALED -> "外部から終了"
            else -> "その他"
        }
        return "$name (理由${e.reason} 状態${e.status})" + e.description?.let { " $it" }.orEmpty()
    }

    /** 記録中だけ登録する受信機。 */
    fun receiver(onEvent: (String) -> Unit) = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            describe(context, intent.action)?.let(onEvent)
        }
    }
}
