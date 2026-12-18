package com.magicconch.survival.tools

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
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
     * 점검을 예약할 시각. 보통은 [nextCheckAt] 이지만, 가장 최근 점검 시각을 놓쳤으면 곧바로 한 번 돈다.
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
    private const val CHANNEL = "supplies"
    private const val NOTIF_DIGEST = 31
    private const val NOTIF_REVIEW = 32
    private const val JOB_CHECK = 33
    private const val CHECK_WINDOW_MS = 60 * 60 * 1_000L
    private const val MAX_LINES = 6

    /** 설정이 켜져 있으면 다음 점검을 예약하고, 꺼져 있으면 지운다. */
    fun schedule(ctx: Context, keepExisting: Boolean = false): Boolean {
        val app = ctx.applicationContext as? SurvivalApp ?: return false
        val scheduler = app.getSystemService(JobScheduler::class.java) ?: return false
        return runCatching {
            if (!app.prefs.supplyAlerts) {
                scheduler.cancel(JOB_CHECK)
                // 끈 뒤에도 예전 알림이 남아 있으면 아직 켜져 있는 것처럼 보인다.
                app.getSystemService(NotificationManager::class.java)?.let { it.cancel(NOTIF_DIGEST); it.cancel(NOTIF_REVIEW) }
                return@runCatching true
            }
            // JobService 가 프로세스를 깨웠다면 실행할 작업을 Application.onCreate 에서 덮어쓰지 않는다.
            if (keepExisting && scheduler.getPendingJob(JOB_CHECK) != null) return@runCatching true
            val now = System.currentTimeMillis()
            val delay = SupplyAlertLogic.alarmAt(now, app.prefs.supplyCheckedAt) - now
            val job = JobInfo.Builder(JOB_CHECK, ComponentName(app, SupplyCheckJob::class.java))
                .setMinimumLatency(delay)
                .setOverrideDeadline(delay + CHECK_WINDOW_MS)
                .setPersisted(true)
                .build()
            val scheduled = scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS
            if (!scheduled) Log.w("SupplyAlerts", "Could not schedule supply check")
            scheduled
        }.onFailure { Log.w("SupplyAlerts", "Could not schedule supply check", it) }.getOrDefault(false)
    }

    /** AlarmManager 를 사용하던 버전에서 업데이트 직후 남아 있는 알람을 해제한다. */
    internal fun cancelLegacyAlarm(ctx: Context) {
        val alarm = PendingIntent.getBroadcast(
            ctx, 33, Intent(ctx, SupplyAlertReceiver::class.java).setAction("com.magicconch.survival.SUPPLY_CHECK"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE,
        ) ?: return
        ctx.getSystemService(AlarmManager::class.java)?.cancel(alarm)
        alarm.cancel()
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

/** 앱이 업데이트되거나 기기 시각이 바뀌었을 때 다음 오전 9시를 다시 계산한다. */
class SupplyAlertReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                runCatching { SupplyAlerts.cancelLegacyAlarm(ctx) }
                    .onFailure { Log.w("SupplyAlerts", "Could not cancel previous alarm", it) }
                SupplyAlerts.schedule(ctx)
            }
            Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED -> SupplyAlerts.schedule(ctx)
        }
    }
}

/** 시스템 예약 작업은 재부팅 뒤에도 유지된다. */
class SupplyCheckJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as SurvivalApp
        if (!app.prefs.supplyAlerts) return false
        runCatching { SupplyAlerts.check(app) }.onFailure { Log.w("SupplyAlerts", "check failed", it) }
        // 점검을 끝낸 뒤 같은 ID로 교체한다. 예약 실패 시 시스템이 현재 작업을 다시 시도한다.
        if (SupplyAlerts.schedule(app)) return false
        jobFinished(params, true)
        return true
    }

    override fun onStopJob(params: JobParameters) = false
}
