package com.magicconch.survival.appearance

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.magicconch.survival.MainActivity
import com.magicconch.survival.R
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.i18n.localized
import com.magicconch.survival.kb.DisasterGuides
import java.util.UUID

/**
 * 재난문자가 오면 "재난 모드를 켤까요?" 알림을 띄운다.
 * 알림에서 바로 켜거나(추정한 종류가 있으면 함께 고른다), 앱을 열어 재난 종류를 고르거나, 무시할 수 있다.
 */
object AlertPrompt {
    private const val CHANNEL = "disaster_alert"
    private const val NOTIF_ID = 7301
    /** 같은 문자가 여러 번 올라와도(재전송·알림 갱신) 이 시간 안에는 한 번만 묻는다. */
    private const val REPEAT_MS = 30 * 60_000L
    private const val KEY_LAST = "alert_last"
    private const val KEY_NONCE = "alert_nonce"

    internal const val ACTION_CONFIRM = "com.magicconch.survival.alert.CONFIRM"
    internal const val ACTION_DISMISS = "com.magicconch.survival.alert.DISMISS"
    private const val EXTRA_TYPE = "type"
    const val EXTRA_NONCE = "alert_nonce"

    fun actionPick(ctx: Context) = "${ctx.packageName}.alert.PICK"

    /** 설정을 켜면 끊어 두었던 알림 감시를 다시 잇는다. 끄면 감시 쪽이 다음 연결 때 스스로 끊는다. */
    fun syncListener(ctx: Context, on: Boolean) {
        if (on && listenerGranted(ctx)) runCatching { NotificationListenerService.requestRebind(ComponentName(ctx, AlertListener::class.java)) }
    }

    fun listenerGranted(ctx: Context): Boolean = ctx.packageName in NotificationManagerCompat.getEnabledListenerPackages(ctx)

    /** 알림 접근 설정 화면. Android 11 이상은 이 앱 항목으로 바로 연다. */
    fun accessSettingsIntent(ctx: Context): Intent =
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(ctx, AlertListener::class.java).flattenToString())
        } else {
            Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        }

    fun show(ctx: Context, alert: EmergencyAlert.Alert) {
        val app = ctx.applicationContext as SurvivalApp
        val state = app.disasterState
        // 이미 재난 모드이고 종류도 골랐으면 물을 것이 없다.
        if (app.disasterMode.active.value && state.type.value != null) return
        val prefs = app.prefs
        val now = System.currentTimeMillis()
        val sig = alert.text.hashCode().toString()
        val last = prefs.getString(KEY_LAST, "").orEmpty().split(':')
        if (last.size == 2 && last[0] == sig && now - (last[1].toLongOrNull() ?: 0L) < REPEAT_MS) return
        prefs.putString(KEY_LAST, "$sig:$now")

        val loc = app.localized()
        val guide = alert.guess?.let(DisasterGuides::byId)
        val confirmLabel = if (guide != null) loc.getString(R.string.dm_alert_on_as, guide.emoji + " " + loc.getString(guide.titleRes))
            else loc.getString(R.string.dm_alert_on)
        val title = loc.getString(R.string.dm_alert_title)
        val n = builder(app, title, alert.text)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openApp(app))
            .addAction(0, confirmLabel, broadcast(app, ACTION_CONFIRM, alert.guess))
            .addAction(0, loc.getString(R.string.dm_alert_pick), pick(app, newNonce(app)))
            .addAction(0, loc.getString(R.string.dm_alert_ignore), broadcast(app, ACTION_DISMISS, null))
            .build()
        post(app, n)
    }

    /** 켠 뒤 결과를 알린다. 종류를 고르지 않았으면 고르러 가는 버튼을, 골랐으면 바꾸는 버튼을 단다. */
    internal fun showActivated(app: SurvivalApp, type: String?) {
        val loc = app.localized()
        val guide = type?.let(DisasterGuides::byId)
        val text = if (guide != null) loc.getString(R.string.dm_current, guide.emoji + " " + loc.getString(guide.titleRes))
            else loc.getString(R.string.dm_alert_pick_hint)
        val n = builder(app, loc.getString(R.string.dm_alert_done), text)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setSilent(true)
            .setContentIntent(openApp(app))
            .setTimeoutAfter(REPEAT_MS)
            .addAction(0, loc.getString(if (guide != null) R.string.dm_alert_change else R.string.dm_alert_pick), pick(app, nonce(app) ?: newNonce(app)))
            .build()
        post(app, n)
    }

    /** 앱 알림이 연 "상황 선택"이 맞는지 본다. 내보낸 액티비티라 다른 앱이 보낸 인텐트는 걸러야 한다. */
    fun isValidPick(ctx: Context, intent: Intent): Boolean {
        if (intent.action != actionPick(ctx)) return false
        val expected = nonce(ctx) ?: return false
        return intent.getStringExtra(EXTRA_NONCE) == expected
    }

    fun cancel(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java).cancel(NOTIF_ID)
    }

    private fun builder(app: Context, title: String, text: String) = NotificationCompat.Builder(app, CHANNEL)
        .setSmallIcon(R.drawable.ic_widget_sos)
        .setContentTitle(title)
        .setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setAutoCancel(true)

    private fun post(app: Context, n: Notification) {
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, app.localized().getString(R.string.dm_alert_channel), NotificationManager.IMPORTANCE_HIGH))
        // 알림 권한이 없으면 띄울 수 없다. 설정 화면이 권한을 안내한다.
        runCatching { nm.notify(NOTIF_ID, n) }
    }

    private fun openApp(app: Context): PendingIntent = PendingIntent.getActivity(
        app, 10,
        Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun pick(app: Context, nonce: String): PendingIntent = PendingIntent.getActivity(
        app, 11,
        Intent(app, MainActivity::class.java).setAction(actionPick(app))
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(EXTRA_NONCE, nonce),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun broadcast(app: Context, action: String, type: String?): PendingIntent = PendingIntent.getBroadcast(
        app, if (action == ACTION_CONFIRM) 12 else 13,
        Intent(app, AlertActionReceiver::class.java).setAction(action).putExtra(EXTRA_TYPE, type),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun nonce(ctx: Context): String? =
        (ctx.applicationContext as SurvivalApp).prefs.getString(KEY_NONCE, "")?.takeIf { it.isNotEmpty() }

    private fun newNonce(app: SurvivalApp): String = UUID.randomUUID().toString().also { app.prefs.putString(KEY_NONCE, it) }

    internal fun clearNonce(app: SurvivalApp) = app.prefs.putString(KEY_NONCE, "")

    internal fun typeOf(intent: Intent): String? = intent.getStringExtra(EXTRA_TYPE)?.takeIf { DisasterGuides.byId(it) != null }
}

/** 기기의 재난문자 앱이 띄운 알림을 본다. 다른 알림의 내용은 읽기만 하고 저장하지 않는다. */
class AlertListener : NotificationListenerService() {
    /**
     * 설정이 꺼져 있으면 연결을 스스로 끊는다. 연결된 채로 두면 모든 알림마다 프로세스가 깨어나고 앱이 쉬지 못한다.
     * 다시 켜면 [AlertPrompt.syncListener] 가 연결을 요청한다. 알림 접근 권한 자체는 그대로 남는다.
     */
    override fun onListenerConnected() {
        val app = application as? SurvivalApp ?: return
        if (!app.prefs.alertPrompt) runCatching { requestUnbind() }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val app = application as? SurvivalApp ?: return
        if (!app.prefs.alertPrompt) {
            runCatching { requestUnbind() } // 연결된 채 설정을 끈 경우. 다음 알림부터는 깨어나지 않는다.
            return
        }
        val n = sbn.notification ?: return
        val ex = n.extras ?: return
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString()
        val ongoing = n.flags and Notification.FLAG_ONGOING_EVENT != 0
        val alert = EmergencyAlert.parse(sbn.packageName, title, text, ongoing) ?: return
        runCatching { AlertPrompt.show(app, alert) }
    }
}

/** 알림의 "켜기"·"무시" 버튼. 앱이 만든 PendingIntent 로만 온다. */
class AlertActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as SurvivalApp
        when (intent.action) {
            AlertPrompt.ACTION_CONFIRM -> {
                val state = app.disasterState
                if (!state.activate()) return // 아이콘 전환 실패: 알림을 남겨 다시 누를 수 있게 한다.
                AlertPrompt.typeOf(intent)?.let(state::setType)
                AlertPrompt.showActivated(app, state.type.value)
            }
            AlertPrompt.ACTION_DISMISS -> {
                AlertPrompt.cancel(app)
                AlertPrompt.clearNonce(app)
            }
        }
    }
}
