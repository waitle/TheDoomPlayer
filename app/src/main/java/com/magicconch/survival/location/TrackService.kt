package com.magicconch.survival.location

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.magicconch.survival.MainActivity
import com.magicconch.survival.R
import com.magicconch.survival.i18n.localized
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.power.PowerPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** 화면이 꺼져도 이동 경로를 기록하는 포그라운드 서비스. */
class TrackService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var last: Pair<Double, Double>? = null
    /** 마지막으로 적은 점의 GPS 고도와 추정 높이. 제자리에서 오르내린 것도 점으로 남기는 데 쓴다. */
    private var lastAlt = 0.0
    private var lastBaroH = Double.NaN
    private var saverJob: Job? = null
    private var fixJob: Job? = null
    private var baroJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as SurvivalApp
        if (intent?.action == ACTION_STOP) {
            saverJob?.cancel()
            fixJob?.cancel()
            baroJob?.cancel()
            app.tracks.stop()
            app.location.release("track")
            app.altimeter.release("track")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            startForegroundCompat()
        } catch (e: RuntimeException) {
            // 백그라운드 재시작이나 위치 권한 회수로 포그라운드가 거부되면 앱을 죽이지 않고 기록을 끝낸다.
            android.util.Log.w("TrackService", "foreground start refused", e)
            saverJob?.cancel()
            fixJob?.cancel()
            baroJob?.cancel()
            app.tracks.stop()
            app.location.release("track")
            app.altimeter.release("track")
            stopSelf()
            return START_NOT_STICKY
        }
        if (!app.tracks.recording.value) {
            if (!app.tracks.startNew()) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        } else if (app.tracks.ground.state == null) {
            // 기록 중에 프로세스가 죽었다 살아났다. 마지막으로 적어 둔 지면 기준 높이에서 잇는다.
            app.tracks.points.value.lastOrNull()?.above?.let { app.tracks.ground.seed(it) }
        }
        // 기록하는 동안 기압계를 열어 두고 GPS 가 갱신될 때마다 기압을 함께 잰다(기압계가 없는 기기에서는 아무 일도 없다).
        app.altimeter.hold("track")
        // 기록하는 동안 절전이 켜지거나 꺼져도 GPS 주기와 최소 이동 거리를 바로 바꾼다.
        saverJob?.cancel()
        saverJob = scope.launch {
            app.power.active.collect { saver -> app.location.request("track", PowerPolicy.trackIntervalMs(saver)) }
        }
        // 시작 명령이 여러 번 와도 수집기는 하나만 둔다. 겹치면 같은 지점이 중복 기록된다.
        fixJob?.cancel()
        fixJob = scope.launch {
            val filter = TrackFilter()
            app.location.fix.filterNotNull().collect { f ->
                val now = SystemClock.elapsedRealtime()
                // 튀는 위치를 걸어서 옮긴 것으로 치지 않도록, 보정을 통과한 위치만 지면 추정에 넘긴다.
                val pos = filter.accept(f, now)
                if (pos != null) app.tracks.ground.onFix(now, f, PowerPolicy.trackIntervalMs(app.power.isActive))
                val v = measure(app, now)
                val (lat, lon) = pos ?: return@collect
                // 제자리에서 정확도 범위 안으로 흔들리는 것은 이동으로 치지 않는다.
                val minDist = max(PowerPolicy.trackMinDistanceM(app.power.isActive), min(f.accuracy.toDouble(), 30.0) * 0.5)
                record(app, lat, lon, f.alt, v, minDist)
            }
        }
        // 지하처럼 GPS 가 끊긴 곳에서도 오르내림을 놓치지 않도록 기압이 바뀔 때도 본다.
        baroJob?.cancel()
        baroJob = scope.launch {
            app.altimeter.pressure.collect {
                val v = measure(app, SystemClock.elapsedRealtime()) ?: return@collect
                val l = last ?: return@collect
                record(app, l.first, l.second, lastAlt, v, Double.MAX_VALUE)
            }
        }
        return START_STICKY
    }

    /**
     * 최근 5초 동안 잰 기압의 중앙값으로 오르내림을 새로 추정하고 화면에 알린다.
     * 기압계가 없거나, 아직 5초를 못 쟀거나, 측정이 끊겨 묵은 값뿐이면 null(묵은 값을 쓰면 그사이 날씨로 바뀐 기압이 오르내린 것으로 잡힌다).
     */
    private fun measure(app: SurvivalApp, now: Long): VerticalState? {
        val p = app.altimeter.median(now) ?: return null
        val v = app.tracks.ground.onPressure(now, p)
        app.tracks.publishVertical(v)
        return v
    }

    /**
     * [minDist] 넘게 옮겼거나, 제자리에서 [VERTICAL_STEP_M] 넘게 오르내렸으면 점을 적는다.
     * 계단·승강기로 오르내린 것이 경로에 남는다.
     */
    @Synchronized
    private fun record(app: SurvivalApp, lat: Double, lon: Double, alt: Double, v: VerticalState?, minDist: Double) {
        if (!app.tracks.recording.value) return
        val l = last
        // 날씨로 기압이 바뀐 것은 점으로 남기지 않도록 기압이 아니라 추정한 높이로 견준다.
        val h = v?.rel?.toDouble()
        val moved = l == null || Geo.distance(l.first, l.second, lat, lon) >= minDist
        val climbed = h != null && !lastBaroH.isNaN() && abs(h - lastBaroH) >= VERTICAL_STEP_M
        if (!moved && !climbed) return
        app.tracks.append(TrackPoint(lat, lon, alt, System.currentTimeMillis(), v?.pressure, v?.rel?.takeIf { v.grounded }))
        last = lat to lon
        lastAlt = alt
        if (h != null) lastBaroH = h
    }

    private fun startForegroundCompat() {
        val loc = localized()
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, loc.getString(R.string.mp_track_channel), NotificationManager.IMPORTANCE_LOW))
        val open = com.magicconch.survival.OpenRoute.pending(this, "map")
        val stop = PendingIntent.getService(this, 1, Intent(this, TrackService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(loc.getString(R.string.mp_track_notif_title))
            .setContentText(loc.getString(R.string.mp_track_notif_text))
            .setContentIntent(open)
            .addAction(0, loc.getString(R.string.mp_track_notif_stop), stop)
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
    }

    override fun onDestroy() {
        scope.cancel()
        (application as SurvivalApp).altimeter.release("track")
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "track"
        private const val NOTIF_ID = 7
        /** 제자리에서 이만큼 오르내리면 점을 하나 더 적는다. 건물 한 층쯤이다. */
        private const val VERTICAL_STEP_M = 3.0
        const val ACTION_STOP = "com.magicconch.survival.STOP_TRACK"

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, TrackService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, TrackService::class.java).setAction(ACTION_STOP))
        }
    }
}
