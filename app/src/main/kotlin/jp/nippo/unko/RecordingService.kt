package jp.nippo.unko

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import jp.nippo.core.Fix
import jp.nippo.core.SegmentType
import jp.nippo.core.Segmenter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LiveState(
    val tripId: Long,
    val startedAt: Long,
    val type: SegmentType,
    val segmentStartedAt: Long,
    val lastFixAt: Long?,
)

/**
 * 記録の本体。画面が消えても動き続けるフォアグラウンドサービス。
 * 測位、保存、判定はすべて専用スレッド [handler] で順番に行う。
 */
class RecordingService : Service() {
    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler
    private lateinit var fused: FusedLocationProviderClient
    private lateinit var wakeLock: PowerManager.WakeLock

    private var trip: Trip? = null
    private var segmenter: Segmenter? = null
    private var clockBase = 0L
    private var lastDeliveredAt = 0L
    private var intervalMs = 0L

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.locations.forEach {
                if (it.hasAccuracy()) {
                    onFix(Fix(clockBase + it.elapsedRealtimeNanos / 1_000_000, it.latitude, it.longitude, it.accuracy))
                }
            }
        }
    }

    /** 測位が2分以上届かなければ、要求を出し直す。 */
    private val watchdog = object : Runnable {
        override fun run() {
            if (trip == null) return
            if (SystemClock.elapsedRealtime() - lastDeliveredAt > 120_000) requestLocation()
            handler.postDelayed(this, 60_000)
        }
    }

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("recording").apply { start() }
        handler = Handler(thread.looper)
        fused = LocationServices.getFusedLocationProviderClient(this)
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "unko:recording")
            .apply { setReferenceCounted(false) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val at = intent?.getLongExtra(EXTRA_AT, 0L)?.takeIf { it > 0 } ?: System.currentTimeMillis()
        if (intent?.action == ACTION_FINISH) {
            handler.post { finish(at) }
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification("記録を準備しています", null),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
            )
        } catch (e: Exception) {
            // 裏からの再開で権限が足りない場合など。利用者に開いてもらえば再開できる。
            Log.w(TAG, "フォアグラウンドで開始できない", e)
            notifyStopped(this)
            stopSelf()
            return START_NOT_STICKY
        }
        val create = intent?.action == ACTION_START
        handler.post { begin(create, at) }
        return START_STICKY
    }

    @SuppressLint("WakelockTimeout") // 運行終了まで保持し、onDestroyで必ず解放する
    private fun begin(create: Boolean, at: Long) {
        if (trip != null) return
        val t = app.db.activeTrip()
            ?: if (create) app.db.startTrip(at, app.prefs.stopMinutes, app.prefs.restartMeters) else null
        if (t == null) {
            stopSelf()
            return
        }
        getSystemService(NotificationManager::class.java).cancel(STOPPED_NOTIFICATION_ID)
        wakeLock.acquire()
        val s = Segmenter(t.startedAt, t.config)
        app.db.points(t.id).forEach(s::add)
        trip = t
        segmenter = s
        // 記録中に端末の時計が変更されても、時刻が逆戻りしないようにする。
        val elapsed = SystemClock.elapsedRealtime()
        clockBase = maxOf(System.currentTimeMillis(), (s.lastFixMs ?: 0L) + 1) - elapsed
        requestLocation()
        handler.removeCallbacks(watchdog)
        handler.postDelayed(watchdog, 60_000)
        publish()
        updateNotification()
    }

    private fun onFix(fix: Fix) {
        val t = trip ?: return
        val s = segmenter ?: return
        lastDeliveredAt = SystemClock.elapsedRealtime()
        if (fix.timeMs < t.startedAt) return
        app.db.addPoint(t.id, fix)
        if (s.add(fix)) updateNotification()
        if (intervalFor(s) != intervalMs) requestLocation()
        publish()
    }

    /** 停車中は電池を節約し、動き出しの兆しがあればすぐ細かい間隔に戻す。 */
    private fun intervalFor(s: Segmenter?) = if (s?.canSlowDown == true) 15_000L else 2_000L

    private fun requestLocation() {
        lastDeliveredAt = SystemClock.elapsedRealtime()
        intervalMs = intervalFor(segmenter)
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, intervalMs)
            .setMinUpdateIntervalMillis(1_000)
            .setMaxUpdateDelayMillis(0)
            .setWaitForAccurateLocation(false)
            .build()
        try {
            fused.requestLocationUpdates(request, callback, thread.looper)
        } catch (e: SecurityException) {
            Log.w(TAG, "位置情報の権限がない", e)
            notifyStopped(this)
            stopSelf()
        }
    }

    private fun finish(at: Long) {
        fused.removeLocationUpdates(callback)
        (trip ?: app.db.activeTrip())?.let { app.db.finishTrip(it, at) }
        trip = null
        segmenter = null
        _state.value = null
        getSystemService(NotificationManager::class.java).cancel(STOPPED_NOTIFICATION_ID)
        _finished.value++
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun publish() {
        val t = trip ?: return
        val s = segmenter ?: return
        _state.value = LiveState(t.id, t.startedAt, s.currentType, s.currentStartMs, s.lastFixMs)
    }

    private fun updateNotification() {
        val s = segmenter ?: return
        val text = if (s.currentType == SegmentType.STOP) "停車中" else "走行中"
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, notification("$text(運行を記録しています)", s.currentStartMs))
    }

    private fun notification(text: String, since: Long?): Notification {
        ensureChannels(this)
        return NotificationCompat.Builder(this, CHANNEL_RECORDING)
            .setSmallIcon(R.drawable.ic_route)
            .setContentTitle("運行記録")
            .setContentText(text)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp(this))
            .apply {
                if (since != null) setWhen(since).setShowWhen(true).setUsesChronometer(true)
            }
            .build()
    }

    override fun onDestroy() {
        fused.removeLocationUpdates(callback)
        handler.removeCallbacksAndMessages(null)
        thread.quitSafely()
        if (wakeLock.isHeld) wakeLock.release()
        _state.value = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "Recording"
        private const val ACTION_START = "start"
        private const val ACTION_RESUME = "resume"
        private const val ACTION_FINISH = "finish"
        private const val EXTRA_AT = "at"
        private const val NOTIFICATION_ID = 1
        private const val STOPPED_NOTIFICATION_ID = 2
        private const val CHANNEL_RECORDING = "recording"
        private const val CHANNEL_ALERT = "alert"

        private val _state = MutableStateFlow<LiveState?>(null)

        /** 記録中の状態。記録していなければ null。 */
        val state: StateFlow<LiveState?> = _state.asStateFlow()

        private val _finished = MutableStateFlow(0)

        /** 運行が終了するたびに増える。 */
        val finished: StateFlow<Int> = _finished.asStateFlow()

        private fun intent(context: Context, action: String, at: Long = System.currentTimeMillis()) =
            Intent(context, RecordingService::class.java).setAction(action).putExtra(EXTRA_AT, at)

        fun start(context: Context) = ContextCompat.startForegroundService(context, intent(context, ACTION_START))

        fun finish(context: Context, at: Long) {
            context.startService(intent(context, ACTION_FINISH, at))
        }

        /** 記録中のまま止まっていた運行を再開する。 */
        fun resume(context: Context) {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            try {
                check(granted)
                ContextCompat.startForegroundService(context, intent(context, ACTION_RESUME))
            } catch (e: IllegalStateException) {
                Log.w(TAG, "再開できない", e)
                notifyStopped(context)
            }
        }

        private fun ensureChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_RECORDING, "記録中の表示", NotificationManager.IMPORTANCE_LOW),
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ALERT, "記録が止まったときのお知らせ", NotificationManager.IMPORTANCE_HIGH),
            )
        }

        private fun openApp(context: Context) = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )

        @SuppressLint("MissingPermission") // 通知が未許可なら表示されないだけで、記録には影響しない
        private fun notifyStopped(context: Context) {
            ensureChannels(context)
            context.getSystemService(NotificationManager::class.java).notify(
                STOPPED_NOTIFICATION_ID,
                NotificationCompat.Builder(context, CHANNEL_ALERT)
                    .setSmallIcon(R.drawable.ic_route)
                    .setContentTitle("運行の記録が止まっています")
                    .setContentText("タップしてアプリを開くと、記録を再開します")
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setAutoCancel(true)
                    .setContentIntent(openApp(context))
                    .build(),
            )
        }
    }
}

/** 端末の再起動後とアプリの更新後に、記録中だった運行を再開する。 */
class RestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val expected = setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)
        if (intent.action in expected && context.app.db.activeTrip() != null) RecordingService.resume(context)
    }
}
