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
import android.location.Location
import android.location.LocationManager
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import jp.nippo.core.Fix
import jp.nippo.core.LatLng
import jp.nippo.core.SegmentType
import jp.nippo.core.Segmenter
import jp.nippo.core.SourcePicker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.Executor

data class LiveState(
    val tripId: Long,
    val startedAt: Long,
    val type: SegmentType,
    val segmentStartedAt: Long,
    val lastFixAt: Long?,
    val stopPos: LatLng?,
    val vehicle: String?,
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

    private lateinit var gps: LocationManager
    private var picker = SourcePicker(0)
    private var gpsRunning = false
    private var stats = FixStats()
    private var lastTickAt = 0L
    private var lastSummaryAt = 0L

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) = result.locations.forEach { onLocation(it, fromGps = false) }
    }
    private val gpsListener = LocationListenerCompat { onLocation(it, fromGps = true) }
    private val events = Diagnostics.receiver(::log)

    /** 測位の途切れ、端末による処理の停止を見張り、立て直す。 */
    private val watchdog = object : Runnable {
        override fun run() {
            if (trip == null) return
            val now = SystemClock.elapsedRealtime()
            val stalled = now - lastTickAt - TICK_MS
            if (stalled > 30_000) log("端末が約${stalled / 1000}秒、アプリの処理を止めていた")
            lastTickAt = now
            if (stalled > 30_000 || now - lastDeliveredAt > 120_000) {
                log("測位を要求し直した")
                requestLocation()
            }
            if (picker.check(now, intervalMs)) switchBackup(now)
            if (now - lastSummaryAt >= 60_000) {
                log("${stats.summary()} [${Diagnostics.state(this@RecordingService)}]")
                stats = FixStats()
                lastSummaryAt = now
            }
            handler.postDelayed(this, TICK_MS)
        }
    }

    private fun switchBackup(now: Long) {
        log(
            when {
                !picker.backup -> "端末のGPSの直接利用をやめた(Googleの位置が安定)"
                picker.missing(now, intervalMs) -> "端末のGPSを直接利用(Googleから使える位置が届かない)"
                else -> "端末のGPSを直接利用(同じ位置が続いている)"
            },
        )
        requestGps()
    }

    private fun log(text: String) = app.db.log(LogLine(System.currentTimeMillis(), text))

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("recording").apply { start() }
        handler = Handler(thread.looper)
        fused = LocationServices.getFusedLocationProviderClient(this)
        gps = getSystemService(LocationManager::class.java)
        ContextCompat.registerReceiver(this, events, Diagnostics.events, null, handler, ContextCompat.RECEIVER_NOT_EXPORTED)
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
            handler.post { log("記録を再開できない: ${e.javaClass.simpleName}") }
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
            ?: if (create) app.db.startTrip(at, app.prefs.stopMinutes, app.prefs.restartMeters, app.prefs.vehicle) else null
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
        app.db.pruneLogs(System.currentTimeMillis() - LOG_KEEP_MS)
        Diagnostics.exits(this, t.startedAt).forEach(app.db::log)
        Diagnostics.lastForceStop(this, maxOf(t.startedAt, s.lastFixMs ?: 0L))?.let { app.prefs.forceStoppedAt = it }
        log((if (create) "運行開始" else "記録を再開") + " [${Diagnostics.state(this)}]")
        picker = SourcePicker(elapsed)
        lastTickAt = elapsed
        lastSummaryAt = elapsed
        requestLocation()
        handler.removeCallbacks(watchdog)
        handler.postDelayed(watchdog, TICK_MS)
        publish()
        updateNotification()
    }

    private fun onLocation(l: Location, fromGps: Boolean) {
        if (trip == null || !l.hasAccuracy()) return
        val now = SystemClock.elapsedRealtime()
        // 端末によっては、GPSの経過時刻に未来の値(現在の日時など)が入る。その1件で以後の記録が崩れるため、受け取った時刻を使う。
        val measured = l.elapsedRealtimeNanos / 1_000_000
        val at = if (measured in 1..now + 1_000) measured else now
        val fix = Fix(clockBase + at, l.latitude, l.longitude, l.accuracy)
        val use = if (fromGps) picker.onGps(fix, now, intervalMs) else picker.onFused(fix, now, intervalMs)
        if (!fromGps) lastDeliveredAt = now
        stats.add(fromGps, l.accuracy, use)
        if (use) onFix(fix)
    }

    private fun onFix(fix: Fix) {
        val t = trip ?: return
        val s = segmenter ?: return
        if (fix.timeMs < t.startedAt) return
        app.db.addPoint(t.id, fix)
        if (s.add(fix)) {
            log(if (s.currentType == SegmentType.STOP) "停車と判定" else "走行と判定")
            updateNotification()
        }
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
            fused.requestLocationUpdates(request, callback, thread.looper).addOnFailureListener(executor) {
                log("Googleの位置情報サービスを使えない: ${it.message}")
            }
            requestGps()
        } catch (e: SecurityException) {
            Log.w(TAG, "位置情報の権限がない", e)
            notifyStopped(this)
            stopSelf()
        }
    }

    private val executor = Executor { handler.post(it) }

    /** 予備のGPSを、必要なときだけ動かす。 */
    @SuppressLint("MissingPermission") // 直前の requestLocation で確かめている
    private fun requestGps() {
        if (!picker.backup) {
            if (gpsRunning) LocationManagerCompat.removeUpdates(gps, gpsListener)
            gpsRunning = false
            return
        }
        if (!LocationManagerCompat.hasProvider(gps, LocationManager.GPS_PROVIDER)) return
        // 高精度を明示する。Android 15以降、静止中のスリープで測位を止められないための条件。
        val request = LocationRequestCompat.Builder(intervalMs)
            .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY)
            .setMinUpdateIntervalMillis(1_000)
            .build()
        LocationManagerCompat.requestLocationUpdates(gps, LocationManager.GPS_PROVIDER, request, executor, gpsListener)
        gpsRunning = true
    }

    @SuppressLint("MissingPermission") // 受信をやめるだけなので、権限がなくても呼べる
    private fun stopLocation() {
        fused.removeLocationUpdates(callback)
        if (gpsRunning) LocationManagerCompat.removeUpdates(gps, gpsListener)
        gpsRunning = false
    }

    private fun finish(at: Long) {
        stopLocation()
        log("運行終了")
        (trip ?: app.db.activeTrip())?.let { t ->
            val result = app.db.finishTrip(t, at)
            app.scope.launch { app.addressBook.fill(t.id, result) }
        }
        // スタート画面を初期状態に戻す。前の運行の知らせと車種の選択を残さない。
        app.prefs.forceStoppedAt = 0
        app.prefs.vehicle = null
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
        _state.value = LiveState(t.id, t.startedAt, s.currentType, s.currentStartMs, s.lastFixMs, s.currentStopPos, t.vehicle)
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
        unregisterReceiver(events)
        stopLocation()
        if (trip != null) log("記録サービスが端末に終了された")
        handler.removeCallbacksAndMessages(null)
        thread.quitSafely()
        if (wakeLock.isHeld) wakeLock.release()
        _state.value = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "Recording"
        private const val TICK_MS = 5_000L
        private const val LOG_KEEP_MS = 14 * 86_400_000L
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
