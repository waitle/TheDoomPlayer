package com.magicconch.survival.location

import android.app.*; import android.content.*; import android.content.pm.ServiceInfo; import androidx.core.app.NotificationCompat; import com.magicconch.survival.*
import kotlinx.coroutines.*; import kotlinx.coroutines.flow.filterNotNull

class TrackService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var last: Fix? = null
    override fun onBind(intent: Intent?): android.os.IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as SurvivalApp
        if (intent?.action == ACTION_STOP) {
            app.tracks.stop(); app.location.release("track")
            stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
            return START_NOT_STICKY
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, "경로 기록", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 1, Intent(this, TrackService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        startForeground(7, NotificationCompat.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_menu_mylocation).setOngoing(true)
            .setContentTitle("이동 경로 기록 중").setContentText("되돌아가기에 사용됩니다").addAction(0, "기록 종료", stop)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).build(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        if (!app.tracks.recording.value) app.tracks.startNew()
        val saver = app.prefs.powerSaver
        app.location.request("track", if (saver) 15_000L else 5_000L)
        val minDist = if (saver) 25.0 else 8.0
        scope.launch {
            app.location.fix.filterNotNull().collect { f ->
                val l = last
                if (f.accuracy <= 60f && (l == null || Geo.distance(l.lat, l.lon, f.lat, f.lon) >= minDist)) {
                    app.tracks.append(TrackPoint(f.lat, f.lon, f.alt, System.currentTimeMillis())); last = f
                }
            }
        }
        return START_STICKY
    }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
    companion object {
        private const val CHANNEL = "track"
        private const val ACTION_STOP = "com.magicconch.survival.STOP_TRACK"
        fun start(ctx: Context) { ctx.startForegroundService(Intent(ctx, TrackService::class.java)) }
        fun stop(ctx: Context) { ctx.startService(Intent(ctx, TrackService::class.java).setAction(ACTION_STOP)) }
    }
}
