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
import androidx.core.app.NotificationCompat
import com.magicconch.survival.MainActivity
import com.magicconch.survival.SurvivalApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/** 화면이 꺼져도 이동 경로를 기록하는 포그라운드 서비스. */
class TrackService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var last: Fix? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as SurvivalApp
        if (intent?.action == ACTION_STOP) {
            app.tracks.stop()
            app.location.release("track")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundCompat()
        if (!app.tracks.recording.value) app.tracks.startNew()
        val saver = app.prefs.powerSaver
        app.location.request("track", if (saver) 15_000L else 5_000L)
        val minDist = if (saver) 25.0 else 8.0
        scope.launch {
            app.location.fix.filterNotNull().collect { f ->
                if (f.accuracy > 60f) return@collect
                val l = last
                if (l == null || Geo.distance(l.lat, l.lon, f.lat, f.lon) >= minDist) {
                    app.tracks.append(TrackPoint(f.lat, f.lon, f.alt, System.currentTimeMillis()))
                    last = f
                }
            }
        }
        return START_STICKY
    }

    private fun startForegroundCompat() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "경로 기록", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, TrackService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("이동 경로 기록 중")
            .setContentText("되돌아가기에 사용됩니다")
            .setContentIntent(open)
            .addAction(0, "기록 종료", stop)
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "track"
        private const val NOTIF_ID = 7
        const val ACTION_STOP = "com.magicconch.survival.STOP_TRACK"

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, TrackService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, TrackService::class.java).setAction(ACTION_STOP))
        }
    }
}
