package com.magicconch.survival.tools

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.magicconch.survival.OpenRoute
import com.magicconch.survival.R
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.i18n.localized
import java.util.Calendar
import java.util.TimeZone

/** 물품 알림을 띄울지 가리는 순수 계산. 단위 테스트 대상. */
object SupplyAlertLogic {
    const val CHECK_HOUR = 9

    /** 정기 점검 알림 주기(개월). 0 은 끔. */
    val REVIEW_CHOICES = listOf(0, 3, 6, 12)

    /**
     * 물품이 지금 알릴 만한 상태이면 그 상태의 키. 같은 키는 한 번만 알린다.
     * 유통기한 키에는 날짜를 넣어, 새로 사서 날짜를 바꾼 물품은 다시 알린다.
     */
    fun keys(s: Supply, leadDays: Long, now: Long): Set<String> = buildSet {
        if (SupplyLogic.isLow(s)) add("${s.id}|low")
        val d = daysLeft(s.expiry, now) ?: return@buildSet
        if (d <= 0) add("${s.id}|due|${s.expiry}") else if (d <= leadDays) add("${s.id}|soon|${s.expiry}")
    }

    /** 지금 해당하는 키 전부. 점검 뒤 이것을 '알린 것'으로 저장하면, 해소된 상태는 지워져 다시 생겼을 때 또 알린다. */
    fun active(list: List<Supply>, leadDays: Long, now: Long): Set<String> = list.flatMap { keys(it, leadDays, now) }.toSet()

    /** 아직 알리지 않은 상태가 있는 물품. 유통기한이 가까운 것부터. */
    fun fresh(list: List<Supply>, seen: Set<String>, leadDays: Long, now: Long): List<Supply> =
        SupplyLogic.sort(list.filter { s -> keys(s, leadDays, now).any { it !in seen } }, SupplySort.EXPIRY, now)

    /** [now] 뒤에 처음 오는 점검 시각(기기 시간대의 오전 9시). */
    fun nextCheckAt(now: Long, zone: TimeZone = TimeZone.getDefault()): Long {
        val c = Calendar.getInstance(zone).apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, CHECK_HOUR); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        if (c.timeInMillis <= now) c.add(Calendar.DAY_OF_MONTH, 1)
        return c.timeInMillis
    }

    /**
     * 알람을 걸 시각. 보통은 [nextCheckAt] 이지만, 가장 최근 점검 시각을 놓쳤으면 곧바로 한 번 돈다.
     * 알람은 재부팅·강제 종료로 지워지고, 절전으로 밀린 사이에 앱이 다시 뜨면 내일 것으로 덮어써지기 때문이다.
     * [lastCheck] 가 0 이면 아직 점검한 적이 없는 것이라 다음 점검 시각을 기다린다.
     */
    fun alarmAt(now: Long, lastCheck: Long, zone: TimeZone = TimeZone.getDefault()): Long {
        val next = nextCheckAt(now, zone)
        val previous = Calendar.getInstance(zone).apply { timeInMillis = next; add(Calendar.DAY_OF_MONTH, -1) }.timeInMillis
        return if (lastCheck in 1 until previous) now + CATCH_UP_MS else next
    }

    /** 정기 점검을 알릴 때인지. [since] 는 주기를 세기 시작한 시각이고, 0 이면 아직 세지 않았다. */
    fun reviewDue(since: Long, months: Int, now: Long, zone: TimeZone = TimeZone.getDefault()): Boolean {
        if (months <= 0 || since <= 0L) return false
        val due = Calendar.getInstance(zone).apply { timeInMillis = since; add(Calendar.MONTH, months) }
        return now >= due.timeInMillis
    }

    /**
     * 점검 한 번의 결과.
     * [fresh] 가 비어 있지 않으면 알림을 띄우고 본문에 [lines] 를 적는다. [seen]·[reviewAt] 은 그대로 저장한다.
     */
    data class Plan(val fresh: List<Supply>, val lines: List<Supply>, val seen: Set<String>, val reviewAt: Long, val review: Boolean)

    fun plan(items: List<Supply>, seen: Set<String>, leadDays: Long, months: Int, reviewAt: Long, now: Long,
             zone: TimeZone = TimeZone.getDefault()): Plan {
        val fresh = fresh(items, seen, leadDays, now)
        // 새 알림은 앞의 알림을 덮어쓴다. 새 물품만 적으면 아직 손대지 않은 물품이 알림에서 사라지므로 뒤에 이어 적는다.
        val freshIds = fresh.map { it.id }.toSet()
        val rest = if (fresh.isEmpty()) emptyList()
        else SupplyLogic.sort(items.filter { it.id !in freshIds && keys(it, leadDays, now).isNotEmpty() }, SupplySort.EXPIRY, now)
        val (at, review) = when {
            months <= 0 || items.isEmpty() -> reviewAt to false
            // 처음이거나, 시계가 앞으로 갔다 돌아와 기준이 미래에 남은 경우. 그대로 두면 그만큼 알림이 늦어진다.
            reviewAt <= 0L || reviewAt > now -> now to false
            reviewDue(reviewAt, months, now, zone) -> now to true
            else -> reviewAt to false
        }
        return Plan(fresh, fresh + rest, active(items, leadDays, now), at, review)
    }

    private const val CATCH_UP_MS = 60_000L
}

/**
 * 앱을 열지 않아도 유통기한 임박·부족 물품을 알린다. 홈 경고는 앱을 열어야 보이는데,
 * 비상 물품은 몇 달씩 앱을 열지 않는 평소에 기한이 지나기 때문이다.
 */
object SupplyAlerts {
    const val ROUTE = "tool/supplies"
    const val ACTION_CHECK = "com.magicconch.survival.SUPPLY_CHECK"
    private const val CHANNEL = "supplies"
    private const val NOTIF_DIGEST = 31
    private const val NOTIF_REVIEW = 32
    private const val REQ_ALARM = 33
    private const val MAX_LINES = 6

    private fun alarmIntent(ctx: Context) = PendingIntent.getBroadcast(
        ctx, REQ_ALARM, Intent(ctx, SupplyAlertReceiver::class.java).setAction(ACTION_CHECK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** 설정이 켜져 있으면 다음 점검 알람을 걸고, 꺼져 있으면 지운다. 여러 번 불러도 알람은 하나다. */
    fun schedule(ctx: Context) {
        val app = ctx.applicationContext as? SurvivalApp ?: return
        val am = app.getSystemService(AlarmManager::class.java) ?: return
        runCatching {
            if (app.prefs.supplyAlerts) {
                // 급한 알림이 아니라서 정확한 알람을 쓰지 않는다. 절전 중에는 시스템이 다음 정비 시간까지 미룬다.
                val now = System.currentTimeMillis()
                am.set(AlarmManager.RTC_WAKEUP, SupplyAlertLogic.alarmAt(now, app.prefs.supplyCheckedAt), alarmIntent(app))
            } else {
                am.cancel(alarmIntent(app))
                // 끈 뒤에도 예전 알림이 남아 있으면 아직 켜져 있는 것처럼 보인다.
                app.getSystemService(NotificationManager::class.java)?.let { it.cancel(NOTIF_DIGEST); it.cancel(NOTIF_REVIEW) }
            }
        }
    }

    /** 알림이 실제로 화면에 나올 수 있는지. 앱 전체뿐 아니라 이 알림 종류만 꺼 둔 경우도 본다. */
    private fun canPost(app: Context): Boolean {
        if (!NotificationManagerCompat.from(app).areNotificationsEnabled()) return false
        val channel = app.getSystemService(NotificationManager::class.java)?.getNotificationChannel(CHANNEL)
        return channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun check(app: SurvivalApp, now: Long = System.currentTimeMillis()) {
        val prefs = app.prefs
        if (!prefs.supplyAlerts) return
        prefs.supplyCheckedAt = now
        // 띄우지 못한 알림을 알린 것으로 적어 두면, 나중에 알림을 허용해도 그 물품을 다시 알리지 않는다.
        if (!canPost(app)) return
        val items = app.supplies.items.value
        val lead = prefs.supplyExpiryDays.toLong()
        val plan = SupplyAlertLogic.plan(items, prefs.supplyAlertSeen, lead, prefs.supplyReviewMonths, prefs.supplyReviewAt, now)
        if (plan.fresh.isNotEmpty()) notifyDigest(app, items, plan.lines, lead, now)
        if (plan.review) notifyReview(app)
        prefs.supplyAlertSeen = plan.seen
        if (plan.reviewAt != prefs.supplyReviewAt) prefs.supplyReviewAt = plan.reviewAt
    }

    private fun notifyDigest(app: Context, all: List<Supply>, items: List<Supply>, lead: Long, now: Long) {
        val loc = app.localized()
        val summary = loc.getString(R.string.tl_sup_summary, all.size, all.count { SupplyLogic.isLow(it) }, all.count { SupplyLogic.isExpiring(it, now, lead) })
        val lines = NotificationCompat.InboxStyle()
        items.take(MAX_LINES).forEach { lines.addLine(it.name + " · " + restockReason(loc.resources, it, lead, now)) }
        if (items.size > MAX_LINES) lines.addLine("+" + (items.size - MAX_LINES))
        post(app, NOTIF_DIGEST, loc.getString(R.string.tl_sup_alert_title), summary, lines)
    }

    private fun notifyReview(app: Context) {
        val loc = app.localized()
        val text = loc.getString(R.string.tl_sup_alert_review_text)
        post(app, NOTIF_REVIEW, loc.getString(R.string.tl_sup_alert_review_title), text, NotificationCompat.BigTextStyle().bigText(text))
    }

    private fun post(app: Context, id: Int, title: String, text: String, style: NotificationCompat.Style) {
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, app.localized().getString(R.string.tool_supplies), NotificationManager.IMPORTANCE_DEFAULT))
        val n = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_agenda)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(style)
            .setContentIntent(OpenRoute.pending(app, ROUTE))
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(id, n) }
    }
}

/** 하루 한 번의 점검 알람과, 걸어 둔 알람이 지워지는 재부팅·앱 업데이트, 점검 시각이 달라지는 시간대·시각 변경을 받는다. */
class SupplyAlertReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val app = ctx.applicationContext as? SurvivalApp ?: return
        when (intent.action) {
            SupplyAlerts.ACTION_CHECK -> {
                runCatching { SupplyAlerts.check(app) }.onFailure { android.util.Log.w("SupplyAlerts", "check failed", it) }
                SupplyAlerts.schedule(app)
            }
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED -> SupplyAlerts.schedule(app)
        }
    }
}
