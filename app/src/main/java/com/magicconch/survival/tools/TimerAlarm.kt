package com.magicconch.survival.tools

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import com.magicconch.survival.MainActivity
import com.magicconch.survival.R
import com.magicconch.survival.i18n.localized
import com.magicconch.survival.ranging.RadarManager

/**
 * 타이머가 끝났을 때 타이머 화면 밖에서도(다른 화면, 꺼진 화면) 울리게 한다.
 * 화면의 반복 확인은 그 화면이 보일 때만 돌므로, 끝나는 시각을 시스템 알람에도 걸어 둔다.
 */
object TimerAlarm {
    const val ROUTE = "tool/timer"
    private const val CHANNEL = "timer"
    private const val EXTRA_ID = "timer_id"
    private const val EXTRA_LABEL = "timer_label"
    private const val NOTIF_BASE = 4000

    /** 정확한 알람을 쓸 수 있는지. 못 쓰면 절전 상태에서 몇 분 늦게 울릴 수 있다. */
    fun exactAllowed(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 31 || ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    private fun pending(ctx: Context, id: Int, label: String, flags: Int): PendingIntent? =
        PendingIntent.getBroadcast(
            ctx, id,
            Intent(ctx, TimerAlarmReceiver::class.java).putExtra(EXTRA_ID, id).putExtra(EXTRA_LABEL, label),
            flags or PendingIntent.FLAG_IMMUTABLE,
        )

    fun schedule(ctx: Context, item: TimerItem) {
        val app = ctx.applicationContext
        val am = app.getSystemService(AlarmManager::class.java)
        val pi = pending(app, item.id, item.label, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
        runCatching {
            if (exactAllowed(app)) am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, item.endAt, pi)
            else am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, item.endAt, pi)
        }
    }

    fun cancel(ctx: Context, item: TimerItem) {
        val app = ctx.applicationContext
        pending(app, item.id, item.label, PendingIntent.FLAG_NO_CREATE)?.let {
            app.getSystemService(AlarmManager::class.java).cancel(it)
            it.cancel()
        }
        app.getSystemService(NotificationManager::class.java).cancel(NOTIF_BASE + item.id)
    }

    /** 소리와 진동으로 알린다. [notify] 면 알림도 띄워 다른 화면이나 잠금 화면에서 무엇이 끝났는지 보이게 한다. */
    fun ring(ctx: Context, id: Int, label: String, notify: Boolean) {
        val app = ctx.applicationContext
        runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_ALARM, 100)
            tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 3000)
            Handler(Looper.getMainLooper()).postDelayed({ runCatching { tone.release() } }, 3500)
        }
        runCatching {
            app.getSystemService(Vibrator::class.java)
                ?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 400, 200, 400, 200, 400, 200, 400, 200, 400), -1))
        }
        if (!notify) return
        val loc = app.localized()
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, loc.getString(R.string.ux_timer_channel), NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(
            app, 2,
            Intent(app, MainActivity::class.java).setAction("${app.packageName}.timer.open")
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(RadarManager.EXTRA_OPEN, ROUTE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_widget_sos)
            .setContentTitle(loc.getString(R.string.ux_timer_notif_title))
            .setContentText(label)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        // 알림 권한이 없어도 소리와 진동은 이미 나갔다.
        runCatching { nm.notify(NOTIF_BASE + id, n) }
    }

    internal fun idOf(intent: Intent) = intent.getIntExtra(EXTRA_ID, -1)
    internal fun labelOf(intent: Intent) = intent.getStringExtra(EXTRA_LABEL).orEmpty()
}

class TimerAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = TimerAlarm.idOf(intent)
        if (id < 0) return
        val item = Timers.list.firstOrNull { it.id == id }
        // 타이머 화면이 먼저 알아채고 이미 울렸으면 두 번 울리지 않는다.
        if (item != null && item.done) return
        item?.done = true
        // 앱이 그사이 종료되어 목록이 사라졌어도, 걸어 둔 알람은 이름과 함께 울린다.
        TimerAlarm.ring(context, id, TimerAlarm.labelOf(intent), notify = true)
    }
}
