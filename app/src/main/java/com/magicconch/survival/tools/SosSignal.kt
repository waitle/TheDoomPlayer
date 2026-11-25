package com.magicconch.survival.tools

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.AudioDeviceInfo
import android.media.AudioTrack
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import com.magicconch.survival.MainActivity
import com.magicconch.survival.R
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.i18n.localized
import com.magicconch.survival.ranging.RadarManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch

/**
 * 구조 신호(손전등·화면 점멸·사이렌)의 상태와 송출. 화면이 아니라 여기서 돌리므로
 * SOS 화면을 떠나거나 화면을 꺼도 손전등과 사이렌은 계속 나간다. 화면 점멸만 SOS 화면이 보일 때 돈다.
 */
object SosSignal {
    var torch by mutableStateOf<Pattern?>(null)
        private set
    var screen by mutableStateOf<Pattern?>(null)
        private set
    var siren by mutableStateOf(false)
        private set
    var sirenFailed by mutableStateOf(false)
        private set
    var sirenThermalLimited by mutableStateOf(false)
        private set

    /** 지금 이 순간 불이 켜져 있는지. 송출 표시가 실제 신호와 같이 깜박이게 한다. */
    var torchLit by mutableStateOf(false)
        private set
    var screenLit by mutableStateOf(false)
        private set

    var wpm by mutableIntStateOf(MORSE_WPM_DEFAULT)
    var level by mutableIntStateOf(1)
    var maxVol by mutableStateOf(true)
        private set

    var camId: String? = null
        private set
    var maxLevel = 1
        private set

    val active: Boolean get() = torch != null || screen != null || siren

    /** 화면이 꺼져도 이어 가야 하는 신호가 있는지. 이때만 포그라운드 서비스를 둔다. */
    val background: Boolean get() = torch != null || siren

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var torchJob: Job? = null
    private var screenJob: Job? = null
    private var track: AudioTrack? = null
    private var thermalManager: PowerManager? = null
    private var thermalListener: PowerManager.OnThermalStatusChangedListener? = null
    private var prevVol = -1
    private var loaded = false

    /** 손전등 유무와 저장해 둔 밝기·속도를 한 번 읽는다. */
    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val prefs = (ctx.applicationContext as SurvivalApp).prefs
        camId = torchCameraId(ctx)
        maxLevel = torchMaxLevel(ctx, camId)
        // 구조 신호는 멀리서 보여야 하므로 처음에는 최대 밝기로 둔다.
        level = prefs.getLong(KEY_TORCH_LEVEL, maxLevel.toLong()).toInt().coerceIn(1, maxLevel)
        wpm = prefs.getLong(KEY_MORSE_WPM, MORSE_WPM_DEFAULT.toLong()).toInt().coerceIn(MORSE_WPM_MIN, MORSE_WPM_MAX)
    }

    fun setTorch(ctx: Context, pattern: Pattern?) {
        load(ctx)
        val app = ctx.applicationContext
        val old = torchJob
        torch = pattern.takeIf { camId != null }
        val id = camId
        torchJob = scope.launch {
            // 앞 신호가 손전등을 끄고 나간 뒤에 시작해야 첫 깜박임이 꺼지지 않는다.
            old?.cancelAndJoin()
            if (pattern == null || id == null) return@launch
            val cm = app.getSystemService(CameraManager::class.java)
            // level 과 wpm 을 깜빡일 때마다 읽으므로 보내는 중에 슬라이더를 움직이면 다음 깜빡임부터 바뀐다.
            playPattern(pattern, { morseUnitMs(wpm) }) { on ->
                torchLit = on
                runCatching { cm.setTorch(id, on, level, maxLevel) }
            }
        }
        sync(app)
    }

    fun updateScreen(pattern: Pattern?) {
        val old = screenJob
        screen = pattern
        screenJob = scope.launch {
            old?.cancelAndJoin()
            if (pattern == null) return@launch
            playPattern(pattern, { morseUnitMs(wpm) }) { on -> screenLit = on }
        }
    }

    fun setSiren(ctx: Context, on: Boolean) {
        val app = ctx.applicationContext
        stopSiren(app)
        sirenFailed = false
        if (on) {
            runCatching {
                val am = app.getSystemService(AudioManager::class.java)
                if (maxVol) {
                    prevVol = am.getStreamVolume(AudioManager.STREAM_ALARM)
                    runCatching { am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0) }
                }
                val playing = buildSiren()
                track = playing // Own it before any later operation can fail.
                val speaker = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                // 경로 요청은 힌트일 뿐이다. 거부돼도 기본 경로로 사이렌은 울려야 한다.
                if (speaker != null) runCatching { playing.setPreferredDevice(speaker) }
                val pm = app.getSystemService(PowerManager::class.java)
                fun applyThermalStatus(status: Int) {
                    if (track !== playing) return // Ignore callbacks queued before stop/restart.
                    val gain = SirenPcm.thermalGain(status)
                    sirenThermalLimited = gain < 1f
                    runCatching { playing.setVolume(gain) }
                }
                applyThermalStatus(pm.currentThermalStatus)
                val listener = PowerManager.OnThermalStatusChangedListener { applyThermalStatus(it) }
                // Some devices do not expose useful thermal status. Hardware protection still applies.
                runCatching {
                    pm.addThermalStatusListener(app.mainExecutor, listener)
                    thermalManager = pm
                    thermalListener = listener
                }
                playing.play()
                siren = true
            }.onFailure {
                stopSiren(app)
                sirenFailed = true
            }
        }
        sync(app)
    }

    fun setMaxVol(ctx: Context, on: Boolean) {
        if (maxVol == on) return
        val wasOn = siren
        if (wasOn) stopSiren(ctx.applicationContext)
        maxVol = on
        if (wasOn) setSiren(ctx, true)
    }

    private fun stopSiren(app: Context) {
        thermalListener?.let { listener -> runCatching { thermalManager?.removeThermalStatusListener(listener) } }
        thermalListener = null
        thermalManager = null
        val old = track
        track = null
        runCatching { old?.stop() }
        runCatching { old?.release() }
        siren = false
        sirenThermalLimited = false
        if (prevVol >= 0) runCatching { app.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, prevVol, 0) }
        prevVol = -1
    }

    /** 쓸 수 있는 신호를 한 번에 모두 켠다. */
    fun startAll(ctx: Context) {
        load(ctx)
        if (camId != null && torch == null) setTorch(ctx, SOS_PATTERN)
        if (screen == null) updateScreen(SOS_PATTERN)
        if (!siren) setSiren(ctx, true)
    }

    fun stopAll(ctx: Context) {
        updateScreen(null)
        if (siren) setSiren(ctx, false)
        setTorch(ctx, null)
    }

    private fun sync(app: Context) {
        if (background) SosService.start(app) else SosService.stop(app)
    }
}

/**
 * 손전등 신호와 사이렌이 화면이 꺼진 뒤에도 이어지게 하는 포그라운드 서비스.
 * 화면이 꺼지면 CPU 가 잠들어 깜박임 간격이 멈추므로 송출 중에만 부분 웨이크락을 잡는다. 켜진 화면보다 훨씬 적게 쓴다.
 */
class SosService : Service() {
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_ALL) SosSignal.stopAll(this)
        // startForegroundService 로 들어온 첫 명령은 곧바로 멈추더라도 알림을 한 번 올려야 한다.
        // 켜고 바로 끄면 첫 명령이 도착했을 때 이미 꺼져 있어, 그냥 stopSelf 하면 시스템이 앱을 죽인다.
        val fgOk = intent == null || runCatching { startForegroundCompat() }.isSuccess
        // 시스템이 되살렸거나 그사이 신호가 꺼졌으면 남아 있을 이유가 없다.
        if (!fgOk || intent == null || intent.action == ACTION_END || !SosSignal.background) {
            running = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (wake == null) {
            wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "magicconch:sos").apply {
                setReferenceCounted(false)
                // 끄는 것을 잊어도 배터리를 끝까지 쓰지 않게 상한을 둔다. 다시 켜면 새로 잡는다.
                acquire(12 * 60 * 60 * 1000L)
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundCompat() {
        val loc = localized()
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, loc.getString(R.string.ux_sos_channel), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).setAction("$packageName.sos.open")
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(RadarManager.EXTRA_OPEN, ROUTE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(this, 1, Intent(this, SosService::class.java).setAction(ACTION_STOP_ALL), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_widget_sos)
            .setContentTitle(loc.getString(R.string.ux_sos_notif_title))
            .setContentText(loc.getString(R.string.ux_sos_notif_text))
            .setContentIntent(open)
            .addAction(0, loc.getString(R.string.ux_sos_notif_stop), stop)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIF_ID, n)
    }

    override fun onDestroy() {
        running = false
        runCatching { wake?.release() }
        wake = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "sos"
        private const val NOTIF_ID = 11
        const val ROUTE = "tool/sos"
        private const val ACTION_STOP_ALL = "com.magicconch.survival.SOS_STOP_ALL"
        private const val ACTION_END = "com.magicconch.survival.SOS_END"
        private var running = false

        fun start(ctx: Context) {
            if (running) return
            running = true
            // 화면을 보고 있을 때만 불리므로 포그라운드 서비스 시작이 허용된다. 그래도 막히면 신호는 화면이 켜진 동안만 나간다.
            runCatching { ctx.startForegroundService(Intent(ctx, SosService::class.java)) }.onFailure { running = false }
        }

        /** 시작 요청 직후에 stopService 로 끊으면 startForeground 를 못 부르고 죽으므로 명령으로 끝낸다. */
        fun stop(ctx: Context) {
            if (!running) return
            runCatching { ctx.startService(Intent(ctx, SosService::class.java).setAction(ACTION_END)) }
        }
    }
}
