package com.magicconch.survival.mesh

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
import com.magicconch.survival.R
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.i18n.localized

/** 화면이 꺼져도 메시지를 받고 중계하는 포그라운드 서비스. 사용자가 켰을 때만 돈다. */
class MeshService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as SurvivalApp
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            // Android 11 이하는 위치 유형이 있어야 화면이 꺼져도 BLE 스캔 결과가 온다. 12 이상은 스캔이 위치와 무관하다.
            val type = if (Build.VERSION.SDK_INT < 31) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            }
            startForeground(NOTIF_ID, buildNotification(), type)
        } catch (e: RuntimeException) {
            // 권한이 회수되었거나 백그라운드에서 재시작이 막힌 경우. 사용자가 다시 켜면 된다.
            android.util.Log.w("MeshService", "foreground start refused", e)
            stopSelf()
            return START_NOT_STICKY
        }
        app.mesh.startRadio()
        return START_STICKY
    }

    private fun buildNotification() = run {
        val ctx = localized()
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.ms_service_channel), NotificationManager.IMPORTANCE_LOW))
        val open = com.magicconch.survival.OpenRoute.pending(this, "tool/mesh")
        val stop = PendingIntent.getService(this, 1, Intent(this, MeshService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(ctx.getString(R.string.ms_service_title))
            .setContentText(ctx.getString(R.string.ms_service_text, com.magicconch.survival.power.PowerCost.sentence(ctx, com.magicconch.survival.power.PowerCost.MESH)))
            .setContentIntent(open)
            .addAction(0, ctx.getString(R.string.ms_service_stop), stop)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        (application as SurvivalApp).mesh.stopRadio()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "mesh_service"
        private const val NOTIF_ID = 8
        const val ACTION_STOP = "com.magicconch.survival.STOP_MESH"

        /** 뒤에서 막혀 아직 띄우지 못한 시작이 있는지. 앱 화면이 뜰 때 [resumeIfPending] 이 이어 띄운다. */
        @Volatile private var pending = false

        fun start(ctx: Context) {
            // 앱이 화면 없이 뒤에서 뜬 때(설치 직후, 시스템이 다시 띄운 때 등)는 안드로이드 12부터 포그라운드 서비스를 못 띄운다.
            // 그때 죽지 않고 기억해 두었다가 화면이 뜰 때 다시 띄운다.
            pending = try {
                ctx.startForegroundService(Intent(ctx, MeshService::class.java)); false
            } catch (e: IllegalStateException) { true }
        }

        fun resumeIfPending(ctx: Context) { if (pending) start(ctx) }

        fun stop(ctx: Context) {
            pending = false
            ctx.stopService(Intent(ctx, MeshService::class.java))
        }
    }
}
