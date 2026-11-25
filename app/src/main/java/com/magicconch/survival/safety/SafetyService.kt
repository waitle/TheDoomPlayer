package com.magicconch.survival.safety

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.magicconch.survival.MainActivity
import com.magicconch.survival.R
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.beacon.BeaconType
import com.magicconch.survival.i18n.localized
import com.magicconch.survival.location.Geo
import com.magicconch.survival.ranging.RadarManager
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.sqrt

/**
 * 귀환 예정·무응답 감지를 화면이 꺼져도 이어 가는 포그라운드 서비스.
 * 응답이 없을 때 하는 일은 SOS 비콘(BLE)을 켜는 것뿐이다. 전화·문자는 절대 스스로 보내지 않는다.
 */
class SafetyService : Service(), SensorEventListener {
    private val main = Handler(Looper.getMainLooper())
    private val detector = ImpactDetector()
    private var tone: ToneGenerator? = null
    private var wake: PowerManager.WakeLock? = null
    /** 충격 감지를 하는 동안 잡는 웨이크락. 알람용 [wake] 와 따로 둔다. */
    private var senseWake: PowerManager.WakeLock? = null
    private var alarming = false
    private var sensing = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** 지금 잡고 있는 위치(출발·만료). 없으면 GPS 를 요청하지 않는다. */
    private var locating: CheckInGeo.Target? = null
    private var locateSince = 0L
    private var locateJob: Job? = null
    /** 이번 단계에서 위치를 끝내 못 잡았는지. 같은 단계에서 GPS 를 계속 다시 켜지 않게 한다. */
    private var gaveUp: Pair<CheckInGeo.Target, CheckInPhase>? = null
    private val locateTimeout = Runnable { locating?.let { recordPoint(it, timedOut = true) } }

    private val app get() = application as SurvivalApp
    private val tickRunnable = Runnable { apply(app.checkIn.tick()) }
    private val alarmRunnable = object : Runnable {
        override fun run() {
            if (!alarming) return
            runCatching { tone?.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 800) }
            runCatching { getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(500, VibrationEffect.DEFAULT_AMPLITUDE)) }
            main.postDelayed(this, ALARM_PERIOD_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val mgr = app.checkIn
        when (intent?.action) {
            ACTION_CONFIRM -> mgr.confirm()
            ACTION_EXTEND -> mgr.extend(EXTEND_MINUTES)
        }
        // startForegroundService 로 들어온 시작은 곧 멈출 때에도 알림을 한 번 올려야 시스템이 앱을 죽이지 않는다.
        val viaForeground = intent?.action != ACTION_CONFIRM
        return if (apply(mgr.tick(), viaForeground)) START_STICKY else START_NOT_STICKY
    }

    /** 지금 단계에 맞게 알림·알람·센서·비콘을 맞춘다. 서비스가 계속 돌아야 하면 true. */
    private fun apply(s: CheckInState, viaForeground: Boolean = false): Boolean {
        main.removeCallbacks(tickRunnable)
        if (s.phase == CheckInPhase.OFF) {
            if (viaForeground) runCatching { startForeground(NOTIF_ID, buildNotification(s), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) }
            finish()
            return false
        }
        try {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            }
            startForeground(NOTIF_ID, buildNotification(s), type)
        } catch (e: RuntimeException) {
            // 권한이 없거나 백그라운드에서 시작이 거부된 경우. 상태는 남겨 두어 앱을 열면 이어 간다.
            Log.w(TAG, "foreground start refused", e)
            stopSelf()
            return false
        }
        setSensing(s.phase == CheckInPhase.ARMED && s.impactWatch)
        setAlarming(s.phase == CheckInPhase.ALERTING)
        locate(s)
        if (s.phase == CheckInPhase.ESCALATED) escalate()
        scheduleWake(s)
        return true
    }

    private fun scheduleWake(s: CheckInState) {
        val at = CheckInLogic.nextWake(s)
        val am = getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getForegroundService(this, REQ_TICK, Intent(this, SafetyService::class.java).setAction(ACTION_TICK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (at == null) {
            am.cancel(pi)
            return
        }
        val delay = (at - System.currentTimeMillis()).coerceAtLeast(0L)
        // 깨어 있는 동안에는 제때, 절전(도즈) 중에는 시스템 알람으로 깨운다. 정확한 알람 권한이 없으면 몇 분 늦을 수 있다.
        main.postDelayed(tickRunnable, delay + 200)
        runCatching {
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    private fun setAlarming(on: Boolean) {
        if (on == alarming) return
        alarming = on
        main.removeCallbacks(alarmRunnable)
        if (on) {
            tone = tone ?: runCatching { ToneGenerator(AudioManager.STREAM_ALARM, 100) }.getOrNull()
            // 알람이 울리는 동안만 CPU 를 깨워 둔다. 길어도 유예 시간보다 조금 더.
            wake = wake ?: runCatching {
                getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "magicconch:checkin").apply {
                    acquire(CheckInLogic.DUE_GRACE_MS + 30_000L)
                }
            }.getOrNull()
            main.post(alarmRunnable)
        } else {
            runCatching { tone?.stopTone() }
            releaseWake()
        }
    }

    private fun releaseWake() {
        runCatching { wake?.takeIf { it.isHeld }?.release() }
        wake = null
    }

    private fun setSensing(on: Boolean) {
        if (on == sensing) return
        val sm = getSystemService(SensorManager::class.java) ?: return
        if (on) {
            detector.reset()
            // 잠든 CPU 를 스스로 깨우는 가속도 센서가 있으면 그것을 쓴다. 센서가 값을 모았다가 한꺼번에 넘기므로
            // 지켜보는 동안 CPU 를 깨워 둘 필요가 없다. 감지는 잰 시각으로 하므로 늦게 받아도 결과는 같고, 알림만 그만큼 늦는다.
            // 모아 둘 자리가 없는 센서는 표본마다 CPU 를 깨워 얻는 것이 없고, 50Hz 를 못 내는 센서는 짧은 충격을 놓친다. 그런 센서는 쓰지 않는다.
            val wakeUp = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER, true)
                ?.takeIf { it.fifoMaxEventCount > 0 && it.minDelay in 1..IMPACT_SAMPLE_US }
            val selfWaking = wakeUp != null && sm.registerListener(this, wakeUp, IMPACT_SAMPLE_US, IMPACT_BATCH_US)
            sensing = selfWaking || run {
                val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
                // CPU 를 깨워 두는 동안에는 모아 받아도 아낄 것이 없다. 감지가 늦지 않게 바로 받는다.
                sm.registerListener(this, accel, SensorManager.SENSOR_DELAY_GAME)
            }
            // 깨우는 센서가 없는 기기의 가속도 센서는 화면이 꺼져 CPU 가 잠들면 값이 오지 않는다. 이때만 지켜보는 동안 CPU 를 깨워 둔다.
            // 시간 제한을 두지 않는다. 지켜보기가 끝나면(확인·만료·서비스 종료) 반드시 놓고, 프로세스가 죽으면 시스템이 거둔다.
            if (sensing && !selfWaking) senseWake = senseWake ?: runCatching {
                getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "magicconch:checkin-impact").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.getOrNull()
        } else {
            sm.unregisterListener(this)
            sensing = false
            releaseSenseWake()
        }
    }

    private fun releaseSenseWake() {
        runCatching { senseWake?.takeIf { it.isHeld }?.release() }
        senseWake = null
    }

    override fun onSensorChanged(event: SensorEvent) {
        val v = event.values
        val mag = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        if (detector.onSample(event.timestamp / 1_000_000L, mag)) {
            // 깨우는 센서는 값을 넘기고 나면 CPU 를 다시 재울 수 있다. 알람이 제 웨이크락을 잡을 때까지 잠깐 붙든다.
            runCatching {
                getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "magicconch:checkin-detect").acquire(DETECT_HOLD_MS)
            }
            main.post { apply(app.checkIn.impact()) }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    /**
     * 출발 위치(시작 직후)와 만료 위치(귀환 시각이 지난 뒤)를 잡는다. GPS 는 잡는 동안만 켠다.
     * 권한이 없거나 [CheckInGeo.FIX_TIMEOUT_MS] 안에 좋은 위치가 없으면 마지막으로 알던 위치를 기록한다.
     * SOS 비콘은 위치를 기다리지 않는다. 비콘은 같은 위치 저장소를 읽으므로 새 위치가 잡히면 그대로 실린다.
     */
    private fun locate(s: CheckInState) {
        val mgr = app.checkIn
        val want = CheckInGeo.target(s.phase, mgr.startPoint.value, mgr.endPoint.value)
            ?.takeIf { gaveUp != it to s.phase }
        if (want == locating) return
        stopLocating()
        if (want == null) return
        locating = want
        locateSince = SystemClock.elapsedRealtime()
        val loc = app.location
        if (!loc.hasPermission()) {
            recordPoint(want, timedOut = true)
            return
        }
        // 마지막 위치가 없으면 요청할 때 시스템이 아는 마지막 위치를 저장소에 채워 준다.
        loc.request(LOC_KEY, LOC_INTERVAL_MS)
        locateJob = scope.launch {
            loc.fix.collect { f -> if (locating == want && CheckInGeo.isGoodFix(f, locateSince)) recordPoint(want, timedOut = false) }
        }
        main.postDelayed(locateTimeout, CheckInGeo.FIX_TIMEOUT_MS)
    }

    private fun recordPoint(target: CheckInGeo.Target, timedOut: Boolean) {
        val mgr = app.checkIn
        val point = CheckInGeo.toPoint(app.location.fix.value, locateSince, System.currentTimeMillis())
        if (point != null) mgr.setPoint(target, point)
        else if (timedOut) gaveUp = target to mgr.state.value.phase
        Log.i(TAG, "check-in $target point=${point != null} timedOut=$timedOut")
        stopLocating()
        // 알림에 위치·거리를 다시 그린다.
        if (point != null) runCatching {
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(mgr.state.value))
        }
    }

    private fun stopLocating() {
        main.removeCallbacks(locateTimeout)
        locateJob?.cancel()
        locateJob = null
        if (locating != null) app.location.release(LOC_KEY)
        locating = null
    }

    /** 응답이 없다. 이미 SOS 를 보내는 중이 아니면 SOS 비콘을 켠다. */
    private fun escalate() {
        val beacon = app.beacon
        if (beacon.tx.value == BeaconType.SOS) return
        if (beacon.tx.value == null) app.checkIn.startedBeacon = true
        beacon.startTx(BeaconType.SOS)
    }

    private fun finish() {
        setAlarming(false)
        setSensing(false)
        stopLocating()
        gaveUp = null
        scheduleWake(CheckInState())
        val mgr = app.checkIn
        if (mgr.startedBeacon) {
            mgr.startedBeacon = false
            // 비콘 화면에서 사용자가 직접 켠 서비스가 돌고 있으면 그쪽 것이므로 건드리지 않는다.
            if (!app.beacon.serviceRunning) app.beacon.stopTx()
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun buildNotification(s: CheckInState) = run {
        val lc = localized()
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CH_WATCH, lc.getString(R.string.ci_channel_watch), NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_ALERT, lc.getString(R.string.ci_channel_alert), NotificationManager.IMPORTANCE_HIGH))
        val time = DateFormat.getTimeInstance(DateFormat.SHORT)
        val open = PendingIntent.getActivity(this, REQ_OPEN,
            Intent(this, MainActivity::class.java).putExtra(RadarManager.EXTRA_OPEN, ROUTE).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        fun action(req: Int, a: String) = PendingIntent.getService(this, req, Intent(this, SafetyService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)
        val urgent = s.phase != CheckInPhase.ARMED
        val text = when (s.phase) {
            CheckInPhase.ALERTING -> lc.getString(R.string.ci_notif_alert_text, time.format(Date(s.graceUntil)))
            CheckInPhase.ESCALATED -> lc.getString(R.string.ci_notif_escalated_text)
            else -> lc.getString(R.string.ci_notif_armed_text)
        }
        val position = positionLine(lc, s)
        NotificationCompat.Builder(this, if (urgent) CH_ALERT else CH_WATCH)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(when (s.phase) {
                CheckInPhase.ALERTING -> lc.getString(if (s.cause == CheckInCause.IMPACT) R.string.ci_notif_alert_impact else R.string.ci_notif_alert_due)
                CheckInPhase.ESCALATED -> lc.getString(R.string.ci_notif_escalated)
                else -> lc.getString(R.string.ci_notif_armed, time.format(Date(s.dueAt)))
            })
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(if (position == null) text else "$text\n$position"))
            .setContentIntent(open)
            .addAction(0, lc.getString(R.string.ci_im_safe), action(REQ_CONFIRM, ACTION_CONFIRM))
            .addAction(0, lc.getString(R.string.ci_extend, EXTEND_MINUTES), action(REQ_EXTEND, ACTION_EXTEND))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(if (urgent) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(!urgent)
            .build()
    }

    /** 만료 뒤 알림에 붙이는 위치·출발점과의 거리 한 줄. 아직 없으면 null. */
    private fun positionLine(lc: Context, s: CheckInState): String? {
        if (s.phase != CheckInPhase.ALERTING && s.phase != CheckInPhase.ESCALATED) return null
        val mgr = app.checkIn
        val end = mgr.endPoint.value ?: return null
        val coord = Geo.formatCoord(end.lat, end.lon, false)
        val dist = CheckInGeo.distanceM(mgr.startPoint.value, end)
        return if (dist == null) coord else lc.getString(R.string.ci_notif_position, coord, Geo.formatDistance(dist))
    }

    override fun onDestroy() {
        stopLocating()
        scope.cancel()
        main.removeCallbacks(tickRunnable)
        main.removeCallbacks(alarmRunnable)
        alarming = false
        runCatching { tone?.release() }
        tone = null
        releaseWake()
        releaseSenseWake()
        if (sensing) runCatching { getSystemService(SensorManager::class.java)?.unregisterListener(this) }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "SafetyService"
        const val ROUTE = "tool/checkin"
        const val EXTEND_MINUTES = 30
        private const val CH_WATCH = "safety_watch"
        private const val CH_ALERT = "safety_alert"
        private const val NOTIF_ID = 14
        private const val REQ_TICK = 41
        private const val REQ_OPEN = 42
        private const val REQ_CONFIRM = 43
        private const val REQ_EXTEND = 44
        private const val ALARM_PERIOD_MS = 1_500L
        /** 충격 감지의 표본 간격(50Hz). 넘어질 때의 짧은 충격을 놓치지 않을 만큼이다. */
        private const val IMPACT_SAMPLE_US = 20_000
        /** 센서가 값을 모았다가 넘기는 간격. 길수록 CPU 를 덜 깨우고, 감지 알림은 이만큼까지 늦을 수 있다. */
        private const val IMPACT_BATCH_US = 10_000_000
        private const val DETECT_HOLD_MS = 5_000L
        private const val LOC_KEY = "checkin"
        private const val LOC_INTERVAL_MS = 1_000L
        private const val ACTION_TICK = "com.magicconch.survival.CHECKIN_TICK"
        const val ACTION_CONFIRM = "com.magicconch.survival.CHECKIN_CONFIRM"
        const val ACTION_EXTEND = "com.magicconch.survival.CHECKIN_EXTEND"

        /** 상태를 바꾼 뒤 부른다. 서비스가 지금 상태를 읽어 알림·알람·비콘을 맞춘다. 거부되면 false. */
        fun sync(ctx: Context): Boolean = try {
            ctx.startForegroundService(Intent(ctx, SafetyService::class.java))
            true
        } catch (e: RuntimeException) {
            Log.w(TAG, "start refused", e)
            false
        }

        /** "무사합니다". 화면에서 부른다. 알람과 우리가 켠 SOS 비콘을 끈다. */
        fun confirm(app: SurvivalApp) {
            app.checkIn.confirm()
            runCatching { app.startService(Intent(app, SafetyService::class.java).setAction(ACTION_CONFIRM)) }
        }

        /** 지켜보던 중에 앱이 죽었다 다시 열렸으면 이어 간다. */
        fun resumeIfArmed(app: SurvivalApp) {
            if (app.checkIn.state.value.phase != CheckInPhase.OFF && app.beacon.hasBlePermission()) sync(app)
        }
    }
}
