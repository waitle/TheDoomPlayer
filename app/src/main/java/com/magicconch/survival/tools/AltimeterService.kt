package com.magicconch.survival.tools

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.magicconch.survival.MainActivity
import com.magicconch.survival.R
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.i18n.localized

/** 화면이 꺼져도 기압을 모아 두는 포그라운드 서비스. 센서는 [AltimeterMonitor] 가 열고, 이 서비스는 프로세스를 살려 둔다. */
class AltimeterService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as SurvivalApp
        if (intent?.action == ACTION_STOP) {
            app.altimeter.setEnabled(false, service = false)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            startForegroundCompat()
        } catch (e: RuntimeException) {
            // START_STICKY 재시작이 백그라운드 제한에 걸리면 크래시 대신 이번 기록만 멈춘다.
            android.util.Log.w("AltimeterService", "foreground start refused", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!app.altimeter.enabled.value) {
            // 서비스가 되살아났지만 설정이 꺼져 있으면 바로 끝낸다.
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        BaroTickReceiver.schedule(this)
        return START_STICKY
    }

    private fun startForegroundCompat() {
        val loc = localized()
        val rain = (application as SurvivalApp).altimeter.rainMode.value
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, loc.getString(R.string.tl_alt_mon_channel), NotificationManager.IMPORTANCE_LOW))
        val open = com.magicconch.survival.OpenRoute.pending(this, ROUTE)
        val stop = PendingIntent.getService(this, 2, Intent(this, AltimeterService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle(loc.getString(if (rain) R.string.rn_notif_running else R.string.tl_alt_mon_notif_title))
            .setContentText(loc.getString(R.string.tl_alt_mon_notif_text))
            .setContentIntent(open)
            .addAction(0, loc.getString(R.string.tl_alt_mon_notif_stop), stop)
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    }

    companion object {
        private const val CHANNEL = "altimeter"
        private const val CHANNEL_WEATHER = "altimeter_weather"
        private const val NOTIF_ID = 21
        private const val NOTIF_WEATHER = 22
        private const val NOTIF_RAIN = 23
        private const val NOTIF_AMBIENT = 25
        const val ROUTE = "tool/altimeter"
        const val ACTION_STOP = "com.magicconch.survival.STOP_ALTIMETER"

        fun start(ctx: Context) {
            runCatching { ctx.startForegroundService(Intent(ctx, AltimeterService::class.java)) }
        }

        fun stop(ctx: Context) {
            runCatching { ctx.startService(Intent(ctx, AltimeterService::class.java).setAction(ACTION_STOP)) }
        }

        /** 비 올 가능성이 높아졌을 때 알린다. [text] 는 구간별 확률 요약. */
        fun notifyRain(ctx: Context, text: String) {
            val loc = ctx.localized()
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(NotificationChannel(CHANNEL_WEATHER, loc.getString(R.string.tl_alt_weather_channel), NotificationManager.IMPORTANCE_DEFAULT))
            val open = com.magicconch.survival.OpenRoute.pending(ctx, ROUTE)
            val n = NotificationCompat.Builder(ctx, CHANNEL_WEATHER)
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setContentTitle(loc.getString(R.string.rn_level_likely))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            runCatching { nm.notify(NOTIF_RAIN, n) }
        }

        /** 강우 예측에 쓸 기온·습도를 새로 넣어 달라고 알린다. 누르면 고도계(강우 예측) 화면이 열린다. */
        fun notifyAmbient(ctx: Context) {
            val loc = ctx.localized()
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(NotificationChannel(CHANNEL_WEATHER, loc.getString(R.string.tl_alt_weather_channel), NotificationManager.IMPORTANCE_DEFAULT))
            val open = com.magicconch.survival.OpenRoute.pending(ctx, ROUTE)
            val n = NotificationCompat.Builder(ctx, CHANNEL_WEATHER)
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setContentTitle(loc.getString(R.string.rn_ask_title))
                .setContentText(loc.getString(R.string.rn_ask_text))
                .setStyle(NotificationCompat.BigTextStyle().bigText(loc.getString(R.string.rn_ask_text)))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            runCatching { nm.notify(NOTIF_AMBIENT, n) }
        }

        fun cancelAmbientReminder(ctx: Context) {
            runCatching { ctx.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_AMBIENT) }
        }

        /** 기압이 빠르게 떨어질 때 알린다. 알림 권한이 없으면 시스템이 조용히 버린다. */
        fun notifyWeather(ctx: Context) {
            val loc = ctx.localized()
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(NotificationChannel(CHANNEL_WEATHER, loc.getString(R.string.tl_alt_weather_channel), NotificationManager.IMPORTANCE_DEFAULT))
            val open = com.magicconch.survival.OpenRoute.pending(ctx, ROUTE)
            val n = NotificationCompat.Builder(ctx, CHANNEL_WEATHER)
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setContentTitle(loc.getString(R.string.tl_alt_weather_title))
                .setContentText(loc.getString(R.string.tl_alt_w_fast))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            runCatching { nm.notify(NOTIF_WEATHER, n) }
        }
    }
}

/**
 * 모니터링 중 10분마다 기기를 잠깐 깨워 센서가 모아 둔 기압을 받아 낸다. 기압 센서는 기기를 깨우지 못해서,
 * 이게 없으면 화면이 꺼진 채 오래 두었을 때 기록에 구멍이 나고 예측과 자동 전송이 멈춘다.
 */
class BaroTickReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val app = ctx.applicationContext as? SurvivalApp ?: return
        if (!app.altimeter.enabled.value) return
        schedule(ctx)
        val pending = goAsync()
        app.altimeter.tick()
        // 센서가 값을 넘겨줄 때까지 깨어 있는다.
        Handler(Looper.getMainLooper()).postDelayed({ runCatching { pending.finish() } }, FLUSH_WAIT_MS)
    }

    companion object {
        private const val PERIOD_MS = 10 * 60_000L
        private const val FLUSH_WAIT_MS = 3_000L

        private fun intent(ctx: Context) = PendingIntent.getBroadcast(
            ctx, 24, Intent(ctx, BaroTickReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        fun schedule(ctx: Context) {
            val am = ctx.getSystemService(AlarmManager::class.java) ?: return
            runCatching { am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + PERIOD_MS, intent(ctx)) }
        }

        fun cancel(ctx: Context) {
            runCatching { ctx.getSystemService(AlarmManager::class.java)?.cancel(intent(ctx)) }
        }
    }
}
