package com.magicconch.survival.transfer

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.magicconch.survival.MainActivity
import com.magicconch.survival.R
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.i18n.localized

/** 수 GB 를 옮기는 동안 화면이 꺼져도 프로세스와 Wi-Fi 가 잠들지 않게 붙잡아 둔다. 전송 자체는 [TransferManager] 가 한다. */
class TransferService : Service() {
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            (application as SurvivalApp).transfer.stop()
            return START_NOT_STICKY
        }
        try {
            startForeground(NOTIF_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: RuntimeException) {
            // 서비스가 막혀도 화면이 켜져 있는 동안은 전송할 수 있다.
            android.util.Log.w("TransferService", "foreground start refused", e)
            stopSelf()
            return START_NOT_STICKY
        }
        synchronized(lock) {
            foreground = true
            // 시작이 처리되기 전에 전송이 이미 끝났다(Wi-Fi 꺼짐 등). startForeground 를 부른 지금이 멈춰도 안전한 때다.
            if (!wanted) { stopSelf(); return START_NOT_STICKY }
        }
        if (wake == null) {
            wake = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "magicconch:transfer").apply { acquire(MAX_HOLD_MS) }
        }
        if (wifi == null) {
            @Suppress("DEPRECATION")
            wifi = getSystemService(WifiManager::class.java)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "magicconch:transfer").apply { acquire() }
        }
        return START_NOT_STICKY
    }

    private fun buildNotification() = run {
        val ctx = localized()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.tf_service_channel), NotificationManager.IMPORTANCE_LOW))
        val open = com.magicconch.survival.OpenRoute.pending(this, "transfer")
        val stop = PendingIntent.getService(this, 1, Intent(this, TransferService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(ctx.getString(R.string.tf_service_title))
            .setContentText(ctx.getString(R.string.tf_service_text))
            .setContentIntent(open)
            .addAction(0, ctx.getString(R.string.tf_stop), stop)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        synchronized(lock) { foreground = false }
        wake?.takeIf { it.isHeld }?.release()
        wifi?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "transfer_service"
        private const val NOTIF_ID = 12
        private const val MAX_HOLD_MS = 6 * 60 * 60 * 1000L
        private const val ACTION_STOP = "com.magicconch.survival.STOP_TRANSFER"

        private val lock = Any()
        private var wanted = false
        private var foreground = false

        fun start(ctx: Context) {
            synchronized(lock) { wanted = true }
            runCatching { ctx.startForegroundService(Intent(ctx, TransferService::class.java)) }
        }

        /**
         * startForeground 를 부르기 전에 서비스를 멈추면 시스템이 앱을 강제 종료한다.
         * 그래서 아직이면 여기서 멈추지 않고 서비스가 시작할 때 스스로 멈추게 한다.
         */
        fun stop(ctx: Context) {
            synchronized(lock) {
                wanted = false
                if (!foreground) return
            }
            ctx.stopService(Intent(ctx, TransferService::class.java))
        }
    }
}
