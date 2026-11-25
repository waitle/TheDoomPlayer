package com.magicconch.survival.walkie

import com.magicconch.survival.R
import com.magicconch.survival.i18n.localized
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.magicconch.survival.MainActivity

/** 화면이 꺼져도 채널 연결과 수신을 유지하는 포그라운드 서비스. */
class WalkieService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val code = intent?.getStringExtra(EXTRA_CHANNEL)
        if (intent?.action == ACTION_STOP || code == null) {
            WalkieEngine.leave()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            startForegroundCompat(code)
        } catch (e: RuntimeException) {
            // 마이크 권한 회수·백그라운드 시작 제한으로 거부되면 크래시 대신 채널에 들어가지 않는다.
            android.util.Log.w("WalkieService", "foreground start refused", e)
            stopSelf()
            return START_NOT_STICKY
        }
        val mode = runCatching { WalkieEngine.Mode.valueOf(intent.getStringExtra(EXTRA_MODE).orEmpty()) }.getOrDefault(WalkieEngine.Mode.BLE)
        val output = runCatching { WalkieOutput.valueOf(intent.getStringExtra(EXTRA_OUTPUT).orEmpty()) }.getOrDefault(WalkieOutput.SPEAKER)
        WalkieEngine.join(this, code, intent.getStringExtra(EXTRA_NICK).orEmpty(), mode, output, intent.getIntExtra(EXTRA_LIMIT, 0))
        return START_NOT_STICKY
    }

    private fun startForegroundCompat(code: String) {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val lc = localized()
        nm.createNotificationChannel(NotificationChannel(CHANNEL, lc.getString(R.string.wk_notif_channel), NotificationManager.IMPORTANCE_LOW))
        val open = com.magicconch.survival.OpenRoute.pending(this, "tool/walkie")
        val stop = PendingIntent.getService(this, 1, Intent(this, WalkieService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_phone_call)
            .setContentTitle(lc.getString(R.string.wk_notif_title))
            .setContentText(lc.getString(R.string.wk_notif_text, code))
            .setContentIntent(open)
            .addAction(0, lc.getString(R.string.wk_notif_leave), stop)
            .setOngoing(true)
            .build()
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        if (Build.VERSION.SDK_INT >= 30) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        startForeground(NOTIF_ID, n, type)
    }

    override fun onDestroy() {
        WalkieEngine.leave()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "walkie"
        private const val NOTIF_ID = 15
        private const val ACTION_STOP = "com.magicconch.survival.STOP_WALKIE"
        private const val EXTRA_CHANNEL = "channel"
        private const val EXTRA_NICK = "nick"
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_OUTPUT = "output"
        private const val EXTRA_LIMIT = "limit"

        /** [limit]은 채널에 들어올 수 있는 인원이고 0이면 제한이 없다. */
        fun start(ctx: Context, channel: String, nick: String, mode: WalkieEngine.Mode, output: WalkieOutput, limit: Int = 0) {
            ctx.startForegroundService(
                Intent(ctx, WalkieService::class.java)
                    .putExtra(EXTRA_CHANNEL, channel)
                    .putExtra(EXTRA_NICK, nick)
                    .putExtra(EXTRA_MODE, mode.name)
                    .putExtra(EXTRA_OUTPUT, output.name)
                    .putExtra(EXTRA_LIMIT, limit),
            )
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, WalkieService::class.java).setAction(ACTION_STOP))
        }
    }
}
