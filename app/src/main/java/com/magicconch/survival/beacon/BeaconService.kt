package com.magicconch.survival.beacon

import com.magicconch.survival.R
import com.magicconch.survival.power.PowerCost
import com.magicconch.survival.i18n.localized
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.magicconch.survival.MainActivity
import com.magicconch.survival.SurvivalApp

/** 화면이 꺼져도 비콘을 계속 내보내고 받는 포그라운드 서비스. 사용자가 비콘을 켰을 때만 돈다. */
class BeaconService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as SurvivalApp
        if (intent?.action == ACTION_STOP) {
            app.beacon.stopTx()
            app.beacon.serviceRunning = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val type = intent?.getStringExtra(EXTRA_TYPE)?.let { n -> BeaconType.entries.firstOrNull { it.name == n } } ?: app.beacon.savedTx()
        if (type == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            var fgType = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                fgType = fgType or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            }
            startForeground(NOTIF_ID, buildNotification(type), fgType)
        } catch (e: RuntimeException) {
            android.util.Log.w("BeaconService", "foreground start refused", e)
            stopSelf()
            return START_NOT_STICKY
        }
        app.beacon.serviceRunning = true
        app.beacon.startTx(type)
        return START_STICKY
    }

    private fun buildNotification(type: BeaconType) = run {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val lc = localized()
        nm.createNotificationChannel(NotificationChannel(CHANNEL, lc.getString(R.string.wk_beacon_notif_channel), NotificationManager.IMPORTANCE_LOW))
        val open = com.magicconch.survival.OpenRoute.pending(this, "tool/beacon")
        val stop = PendingIntent.getService(this, 2, Intent(this, BeaconService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(lc.getString(when (type) {
                BeaconType.SOS -> R.string.wk_beacon_notif_title_sos
                BeaconType.SAFE -> R.string.wk_beacon_notif_title_safe
                BeaconType.LOCATION -> R.string.wk_beacon_notif_title_location
            }))
            .setContentText(lc.getString(R.string.wk_beacon_notif_text, PowerCost.sentence(lc, if (type == BeaconType.SOS) PowerCost.BEACON_TX_SOS else PowerCost.BEACON_TX)))
            .setContentIntent(open)
            .addAction(0, lc.getString(R.string.wk_beacon_notif_off), stop)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        val app = application as SurvivalApp
        app.beacon.serviceRunning = false
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "beacon_service"
        private const val NOTIF_ID = 9
        const val ACTION_STOP = "com.magicconch.survival.STOP_BEACON"
        private const val EXTRA_TYPE = "type"

        fun start(ctx: Context, type: BeaconType) {
            ctx.startForegroundService(Intent(ctx, BeaconService::class.java).putExtra(EXTRA_TYPE, type.name))
        }

        /**
         * 끄지 않은 비콘이 앱 강제 종료 등으로 멈춰 있으면 이어 보낸다. 시스템이 서비스를 다시 올리지 못하는 경우가 있어
         * 화면이 보일 때 불러 구조 신호가 꺼진 채로 남지 않게 한다.
         */
        fun resumeIfInterrupted(app: SurvivalApp) {
            val type = app.beacon.savedTx() ?: return
            if (app.beacon.tx.value != null || !app.beacon.hasBlePermission()) return
            try {
                start(app, type)
            } catch (e: IllegalStateException) { // 앱을 여는 일을 막지 않는다.
                android.util.Log.w("BeaconService", "resume refused", e)
            }
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, BeaconService::class.java).setAction(ACTION_STOP))
        }
    }
}
