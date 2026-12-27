package jp.nippo.unko

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat

/** 記録に必要な端末の状態。 */
data class Readiness(
    val location: Boolean,
    val notification: Boolean,
    val battery: Boolean,
    val background: Boolean,
    val locationOn: Boolean,
    /** 省電力モードが、画面オフ中の位置情報を制限しているか。 */
    val powerSaveBlocks: Boolean,
) {
    val complete get() = location && notification && battery && background

    companion object {
        fun of(context: Context): Readiness {
            fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
            val pm = context.getSystemService(PowerManager::class.java)
            return Readiness(
                location = granted(Manifest.permission.ACCESS_FINE_LOCATION),
                notification = Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS),
                battery = pm.isIgnoringBatteryOptimizations(context.packageName),
                background = granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
                locationOn = context.getSystemService(LocationManager::class.java).isLocationEnabled,
                powerSaveBlocks = pm.isPowerSaveMode && pm.locationPowerSaveMode !in listOf(
                    PowerManager.LOCATION_MODE_NO_CHANGE, PowerManager.LOCATION_MODE_FOREGROUND_ONLY,
                ),
            )
        }
    }
}
