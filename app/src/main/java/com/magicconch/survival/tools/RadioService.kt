package com.magicconch.survival.tools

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
import com.magicconch.survival.R
import com.magicconch.survival.i18n.localized
import com.magicconch.survival.ranging.RadarManager

/** 앱을 나가도 시스템이 [RadioPlayer] 프로세스를 정리하지 않게 하는 포그라운드 서비스. 재생 자체는 [RadioPlayer] 가 맡는다. */
class RadioService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_HALT -> RadioPlayer.halt()
            ACTION_DISMISS -> Unit
            // 재생기가 start 를 다시 불러 알림의 채널 이름까지 바꾼다. 서비스는 그대로 둔다.
            ACTION_PREV -> { RadioPlayer.skip(this, -1); return START_NOT_STICKY }
            ACTION_NEXT -> { RadioPlayer.skip(this, 1); return START_NOT_STICKY }
            else -> {
                // 거부돼도 앱이 죽지 않게 한다. 화면이 켜져 있는 동안 재생은 이어진다.
                runCatching { startForegroundCompat() }
                    .onFailure { android.util.Log.w("RadioService", "foreground start refused", it); stopSelf(startId) }
                // 프로세스가 죽으면 재생도 사라지므로 서비스만 되살리지 않는다.
                return START_NOT_STICKY
            }
        }
        // startId 를 넘겨, 정지 직후 다시 재생을 눌렀을 때 새 재생의 서비스까지 멈추지 않게 한다.
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
        return START_NOT_STICKY
    }

    private fun startForegroundCompat() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val lc = localized()
        nm.createNotificationChannel(NotificationChannel(CHANNEL, lc.getString(R.string.tool_radio), NotificationManager.IMPORTANCE_LOW))
        // 다른 서비스 알림의 여는 인텐트와 extra 가 섞이지 않도록 요청 코드를 따로 쓴다.
        val open = PendingIntent.getActivity(
            this, OPEN_REQUEST,
            Intent(this, MainActivity::class.java).putExtra(RadarManager.EXTRA_OPEN, ROUTE).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        fun action(code: Int, act: String) = PendingIntent.getService(this, code, Intent(this, RadioService::class.java).setAction(act), PendingIntent.FLAG_IMMUTABLE)
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(lc.getString(R.string.tl_radio_notif_title))
            .setContentText(RadioPlayer.current?.label(lc).orEmpty())
            .setContentIntent(open)
            .setOngoing(true)
        val canSkip = RadioPlayer.queue.size > 1
        if (canSkip) b.addAction(0, lc.getString(R.string.rd_prev), action(2, ACTION_PREV))
        b.addAction(0, lc.getString(R.string.tl_radio_stop), action(1, ACTION_HALT))
        if (canSkip) b.addAction(0, lc.getString(R.string.rd_next), action(3, ACTION_NEXT))
        startForeground(NOTIF_ID, b.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
    }

    companion object {
        const val ROUTE = "tool/radio"
        private const val CHANNEL = "radio"
        private const val NOTIF_ID = 13
        private const val OPEN_REQUEST = 80
        private const val ACTION_HALT = "com.magicconch.survival.HALT_RADIO"
        private const val ACTION_DISMISS = "com.magicconch.survival.DISMISS_RADIO"
        private const val ACTION_PREV = "com.magicconch.survival.PREV_RADIO"
        private const val ACTION_NEXT = "com.magicconch.survival.NEXT_RADIO"

        /** 재생 시작 또는 방송국 변경 때 호출한다. 알림의 방송국 이름도 함께 갱신된다. */
        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, RadioService::class.java))
        }

        /** [RadioPlayer] 가 이미 재생을 멈춘 뒤 서비스와 알림만 내린다. */
        fun dismiss(ctx: Context) {
            runCatching { ctx.startService(Intent(ctx, RadioService::class.java).setAction(ACTION_DISMISS)) }
        }
    }
}
