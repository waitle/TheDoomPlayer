package com.magicconch.survival.beacon

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.magicconch.survival.R
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.data.Prefs
import com.magicconch.survival.location.Fix
import com.magicconch.survival.tools.MedicalCard
import com.magicconch.survival.power.AdvRate
import com.magicconch.survival.power.PowerPolicy
import com.magicconch.survival.power.ScanRate
import com.magicconch.survival.power.TxPower
import com.magicconch.survival.ranging.FindInviteCodec
import com.magicconch.survival.ranging.RadarPresenceCodec
import com.magicconch.survival.ranging.SosResponder
import com.magicconch.survival.ranging.UwbSupport
import com.magicconch.survival.walkie.RadioMsg
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** 주변에서 받은 비콘 하나. 같은 기기는 하나로 합쳐 최신 값만 남긴다. */
data class Sighting(
    val id: Int,
    val type: BeaconType,
    val lat: Double?,
    val lon: Double?,
    val batteryPercent: Int?,
    val batteryMinutes: Int?,
    val accuracyM: Int?,
    /** 보낸 기기가 위치를 잡은 시각(추정). 위치가 없으면 null. */
    val fixTime: Long?,
    val seq: Int,
    val rssi: Int,
    val firstSeen: Long,
    val lastSeen: Long,
    /** SOS 기기가 UWB 측정에 응할 수 있으면 null이 아니다. */
    val uwb: BeaconUwb? = null,
    /**
     * 최근에는 본인 기기가 아니라 그 사람의 위성만 들렸다. [rssi] 는 위성 쪽 세기라 다가가는 데 쓰면 안 된다.
     * 본인 광고가 들리면 그쪽 세기를 쓰고 이 값은 false 가 된다.
     */
    val relayed: Boolean = false,
    /** 본인 기기 광고를 마지막으로 들은 시각. 0 이면 위성으로만 들었다. */
    val directSeen: Long = 0L,
) {
    val hasPosition: Boolean get() = lat != null && lon != null
    val shortId: String get() = BeaconCodec.shortId(id)
}

/** 일행 레이더 토큰 광고를 받은 기록. */
class PresenceSample(val token: ByteArray, val rssi: Int, val at: Long)

/**
 * 비콘 모드. "나 무사해요"와 SOS, 단순 위치를 연결 없이 광고만으로 계속 알리고(송신),
 * 같은 앱을 쓰는 다른 기기의 비콘을 스캔해 모은다(수신). 수신 결과는 지도와 홈이 읽는다.
 * 광고 내용에 내 위치와 배터리가 들어간다. 배터리를 아끼려고 GPS는 [BeaconGps] 주기마다 잠깐만 켜고,
 * 그 사이에는 마지막 위치와 그 나이를 계속 보낸다. 주기는 잠든 CPU도 깨우는 알람으로 돌린다.
 */
@SuppressLint("MissingPermission") // 호출하는 쪽이 권한을 확인하고, 호출마다 SecurityException을 처리한다.
class BeaconManager(private val app: SurvivalApp, private val prefs: Prefs) {
    private val ctx: Context = app
    private val main = Handler(Looper.getMainLooper())
    private val btManager = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager

    private val _tx = MutableStateFlow<BeaconType?>(null)
    /** 지금 내보내는 비콘 종류. 끄면 null. */
    val tx: StateFlow<BeaconType?> = _tx

    private val _problem = MutableStateFlow<RadioMsg?>(null)
    val problem: StateFlow<RadioMsg?> = _problem

    private val _lastPayload = MutableStateFlow<ByteArray?>(null)

    /** 지금 내 비콘이 싣는 광고 바이트. 위성이 같은 바이트를 대신 광고할 때 쓴다. 송신을 멈추면 null. */
    val lastPayload: StateFlow<ByteArray?> = _lastPayload

    private val _sightings = MutableStateFlow<List<Sighting>>(emptyList())
    val sightings: StateFlow<List<Sighting>> = _sightings

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning

    private val _scanRate = MutableStateFlow<ScanRate?>(null)
    /** 돌고 있는 스캔의 듀티. 멈춰 있으면 null. */
    val scanRate: StateFlow<ScanRate?> = _scanRate

    private val _btOn = MutableStateFlow(runCatching { btManager?.adapter?.isEnabled == true }.getOrDefault(false))
    /** 블루투스가 켜져 있는지. 꺼져 있으면 비콘을 켜 두어도 광고와 스캔이 나가지 않는다. */
    val btOn: StateFlow<Boolean> = _btOn

    private val byId = HashMap<Int, Sighting>()
    private var advCallback: AdvertiseCallback? = null
    private val scanLimiter = ScanStartLimiter.shared
    private val retryScan = Runnable { refreshScan() }
    /** 블루투스를 다시 켤 때 되살리려고 다른 기능이 부탁한 광고 내용을 기억한다. */
    /** 보조 광고 설정. 블루투스가 다시 켜지거나 절전이 바뀌면 이걸로 다시 내보낸다. */
    private class ExtraSpec(val payload: ByteArray, val fast: Boolean, val fullPower: Boolean)
    private val extraSpecs = HashMap<String, ExtraSpec>()
    private var scanCallback: ScanCallback? = null
    // 프로세스가 다시 떠도 이어 간다. 0부터 다시 세면 받는 쪽이 새 신호를 옛것으로 보고 위치를 멈춰 둔다.
    private var seq = prefs.getLong(KEY_SEQ, 0L).toInt()
    private var lastAdvPos: Fix? = null
    private var lastAdvAt = 0L
    private var fixJob: Job? = null
    private var uiActive = false
    private var sampling = false
    private var sampleBaseline: Fix? = null
    private var nextSampleAt = 0L
    private val endSampleRunnable = Runnable { endSample() }
    private val alarm = ctx.getSystemService(AlarmManager::class.java)
    private val extraAdverts = HashMap<String, AdvertiseCallback>()
    private var highRateUsers = 0
    /** 이 기기의 칩이 묶음 스캔을 거부했다. 이번 실행에서는 묶지 않는다. */
    private var noBatch = false
    /** 지금 도는 스캔이 결과를 하나씩 받는지(묶음 지연 0). 바뀌면 스캔을 다시 건다. */
    private var scanLive = false
    private var radarActive = false
    private var uwbAnswer: BeaconUwb? = null
    private val responder by lazy { SosResponder(app) }

    private val _medOn = MutableStateFlow(prefs.getString(KEY_MED, "1") != "0")
    /** SOS 를 보낼 때 의료 정보 카드도 함께 보낼지. 기본으로 켜 둔다. */
    val medicalOnSos: StateFlow<Boolean> = _medOn

    fun setMedicalOnSos(on: Boolean) {
        _medOn.value = on
        prefs.putString(KEY_MED, if (on) "1" else "0")
        main.post { syncMedical() }
    }

    private val _medicals = MutableStateFlow<Map<Int, MedicalCard>>(emptyMap())
    /** 주변 SOS 기기가 보낸 의료 정보 카드(비콘 ID 별). 조각이 다 모인 것만 들어온다. */
    val medicals: StateFlow<Map<Int, MedicalCard>> = _medicals

    private class MedAssembly(val version: Int, val parts: Array<ByteArray?>, var at: Long)
    private val medAssembly = HashMap<Int, MedAssembly>()
    private var medChunks: List<ByteArray> = emptyList()
    private var medIdx = 0
    private val medRotate = object : Runnable {
        override fun run() {
            if (medChunks.isEmpty()) return
            startExtraAdvert(MED_KEY, medChunks[medIdx % medChunks.size], fast = false, fullPower = true)
            medIdx++
            main.postDelayed(this, PowerPolicy.medicalRotateMs(app.power.isActive))
        }
    }

    /** SOS 를 보내는 동안만 카드 조각을 돌려 가며 내보낸다. 카드가 바뀌거나 설정이 바뀌면 다시 만든다. */
    private fun syncMedical() {
        main.removeCallbacks(medRotate)
        val want = _tx.value == BeaconType.SOS && _medOn.value
        val chunks = if (want) MedicalBeaconCodec.encode(myId, app.medical.card.value).orEmpty() else emptyList()
        if (chunks.isEmpty()) {
            medChunks = emptyList()
            stopExtraAdvert(MED_KEY)
            return
        }
        medChunks = chunks
        medIdx = 0
        medRotate.run()
    }

    private val _presence = MutableSharedFlow<PresenceSample>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val presence: SharedFlow<PresenceSample> = _presence

    /** 측정 시한이 CPU가 잠들어 밀리지 않게 측정하는 동안만 잡는다. */
    private val sampleWake = ctx.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "magicconch:beacon-gps")
        .apply { setReferenceCounted(false) }

    /** 이 기기의 비콘 ID. 처음 한 번 만들어 계속 쓴다. */
    val myId: Int = prefs.getLong("beacon_id", -1L).let { saved ->
        if (saved in 0..0xFFFFFFFFL) saved.toInt() else java.security.SecureRandom().nextInt().also { prefs.putLong("beacon_id", it.toLong() and 0xFFFFFFFFL) }
    }

    private val _listen = MutableStateFlow(prefs.getString("beacon_listen", "1") != "0")
    val listen: StateFlow<Boolean> = _listen

    /** 수신을 켤지. 끄면 지도에도 홈에도 나타나지 않는다. */
    var listenEnabled: Boolean
        get() = _listen.value
        set(v) {
            _listen.value = v
            prefs.putString("beacon_listen", if (v) "1" else "0")
            if (!v) byId.clear() // 스캔이 멈추면 오래된 항목을 치우는 주기도 멈춰, 그대로 두면 계속 남는다.
            refreshScan()
        }

    init {
        // 절전이 켜지거나 꺼지면 이미 돌고 있는 광고·스캔·알람에도 새 설정을 바로 적용한다.
        app.appScope.launch { app.power.active.drop(1).collect { onPowerChanged() } }
        // 카드를 고치면 보내는 중인 SOS 의 조각도 바로 새로 만든다.
        app.appScope.launch { app.medical.card.drop(1).collect { main.post { syncMedical() } } }
        // 보내는 중에 앱의 GPS 를 끄면 잡고 있던 측정을 바로 놓고, 다시 켜면 다음 주기를 기다리지 않고 새로 잡는다.
        app.appScope.launch { app.location.enabled.drop(1).collect { on -> main.post { onGpsToggled(on) } } }
    }

    private fun onGpsToggled(on: Boolean) {
        if (_tx.value == null) return
        if (on) {
            if (!sampling) beginSample()
        } else {
            endSample()
            nextSampleAt = 0L // 못 잡고 끝난 측정이다. 다시 켜면 바로 잡도록 다음 주기로 미루지 않는다.
        }
    }

    /**
     * 블루투스를 끄면 시스템이 이 앱의 광고와 스캔을 콜백 없이 지운다. 그대로 두면 다시 켜도 아무것도 나가지 않으면서
     * 화면은 보내는 중으로 남으므로, 꺼질 때 상태를 비우고 켜질 때 다시 시작한다.
     */
    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> onRadioOff()
                BluetoothAdapter.STATE_ON -> onRadioOn()
            }
        }
    }

    init {
        // 수신기를 만든 뒤에 등록해야 한다. 앱이 살아 있는 동안 하나뿐인 객체라 풀지 않는다.
        ContextCompat.registerReceiver(ctx, btReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun onRadioOff() {
        _btOn.value = false
        // 보통은 시스템이 이미 지웠지만, 블루투스 검색 허용 등으로 남아 있을 수 있어 멈추기를 한 번 시도하고 기억을 비운다.
        val le = runCatching { adapter() }.getOrNull()
        scanCallback?.let { cb -> runCatching { le?.bluetoothLeScanner?.stopScan(cb) } }
        scanCallback = null
        _scanning.value = false
        _scanRate.value = null
        main.removeCallbacks(pruneTick)
        main.removeCallbacks(retryScan)
        advCallback?.let { cb -> runCatching { le?.bluetoothLeAdvertiser?.stopAdvertising(cb) } }
        advCallback = null
        extraAdverts.values.forEach { cb -> runCatching { le?.bluetoothLeAdvertiser?.stopAdvertising(cb) } }
        extraAdverts.clear()
        if (_tx.value != null) _problem.value = RadioMsg(R.string.wk_beacon_err_bt_off)
    }

    private fun onRadioOn() {
        if (_btOn.value) return
        _btOn.value = true
        refreshScan()
        if (_tx.value != null) advertise(force = true) // 성공하면 콜백이 문제 표시를 지운다.
        restartExtras()
    }

    private fun onPowerChanged() {
        if (scanCallback != null) {
            stopScan()
            refreshScan()
        }
        if (_tx.value != null) {
            advertise(force = true)
            scheduleTick()
        }
        // 송신 세기가 절전 여부에 따라 달라지므로 보조 광고도 다시 낸다.
        if (_btOn.value) restartExtras()
    }

    private fun restartExtras() {
        extraSpecs.toMap().forEach { (key, spec) -> startExtraNow(key, spec) }
    }

    fun hasBlePermission(): Boolean = permissions().all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }

    private fun adapter() = btManager?.adapter

    // ---------- 송신 ----------

    fun startTx(type: BeaconType) {
        main.post {
            _tx.value = type
            prefs.putString(KEY_TX, type.name)
            _problem.value = null
            if (type != BeaconType.SOS) responder.stop()
            restartScanIfLiveChanged() // SOS는 수신을 꺼 두어도 UWB 요청을 들어야 하고, 그 요청을 바로 받아야 한다.
            beginSample() // 켜는 즉시, 그리고 SOS로 바꾸는 즉시 위치를 새로 잡는다.
            fixJob?.cancel()
            fixJob = app.appScope.launch {
                app.location.fix.collect { fix ->
                    advertise(force = false)
                    if (sampling && BeaconGps.sampleDone(fix, sampleBaseline, System.currentTimeMillis())) endSample()
                }
            }
            advertise(force = true)
            scheduleTick()
            syncMedical()
        }
    }

    fun stopTx() {
        main.post {
            _tx.value = null
            _lastPayload.value = null
            syncMedical()
            prefs.putString(KEY_TX, "")
            fixJob?.cancel(); fixJob = null
            stopTicks()
            endSample()
            stopAdvertising()
            responder.stop()
            restartScanIfLiveChanged()
        }
    }

    /** SOS 기기가 찾는 사람에게 보낼 UWB 응답을 바꾸고 광고를 바로 다시 만든다. */
    fun setUwbAnswer(answer: BeaconUwb?) {
        main.post {
            uwbAnswer = answer
            advertise(force = true)
        }
    }

    /**
     * 비콘과 별개로 짧은 광고를 하나 더 내보낸다. 실패하면 그 기능만 UWB·신호 세기 없이 동작한다.
     * [fullPower] 는 절전 중에도 송신 세기를 낮추지 않는다. 구조 요청에 딸린 광고(의료 카드, 구조자의 찾기 요청)와,
     * 받는 쪽이 신호 세기(dBm)를 고정 기준으로 거리 판단에 쓰는 광고(레이더)가 그렇다. 세기를 바꾸면 그 기준이 어긋난다.
     */
    fun startExtraAdvert(key: String, payload: ByteArray, fast: Boolean, fullPower: Boolean = false) {
        main.post {
            stopExtraNow(key)
            val spec = ExtraSpec(payload, fast, fullPower)
            extraSpecs[key] = spec
            startExtraNow(key, spec)
        }
    }

    private fun startExtraNow(key: String, spec: ExtraSpec) {
        val payload = spec.payload
        val fast = spec.fast
        // 블루투스가 켜지는 사이에 그 기능이 먼저 다시 시작했을 수 있다. 같은 광고가 둘 남지 않게 먼저 멈춘다.
        stopExtraNow(key)
        run {
            val adv = adapter()?.takeIf { it.isEnabled }?.bluetoothLeAdvertiser ?: return
            val settings = AdvertiseSettings.Builder()
                .setAdvertiseMode(if (fast) AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY else AdvertiseSettings.ADVERTISE_MODE_BALANCED)
                .setTxPowerLevel(advTxLevel(PowerPolicy.txPower(spec.fullPower, app.power.isActive)))
                .setConnectable(false)
                .setTimeout(0)
                .build()
            val data = AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .setIncludeTxPowerLevel(false)
                .addManufacturerData(BeaconCodec.COMPANY_ID, payload)
                .build()
            val cb = object : AdvertiseCallback() {
                override fun onStartFailure(errorCode: Int) {
                    android.util.Log.w("BeaconManager", "extra advert $key failed: $errorCode")
                    main.post { if (extraAdverts[key] === this) extraAdverts.remove(key) }
                }
            }
            extraAdverts[key] = cb
            try {
                adv.startAdvertising(settings, data, cb)
            } catch (e: RuntimeException) { // 권한이 없으면 SecurityException이다.
                android.util.Log.w("BeaconManager", "extra advert $key failed", e)
                extraAdverts.remove(key)
            }
        }
    }

    fun stopExtraAdvert(key: String) {
        main.post { extraSpecs.remove(key); stopExtraNow(key) }
    }

    private fun stopExtraNow(key: String) {
        val cb = extraAdverts.remove(key) ?: return
        runCatching { adapter()?.bluetoothLeAdvertiser?.stopAdvertising(cb) }
    }

    /** 찾기 화면처럼 신호 변화를 바로 봐야 하는 동안 스캔 주기를 높인다. 수를 세어 겹쳐도 맞게 돌아온다. */
    fun setHighRateScan(on: Boolean) {
        main.post {
            highRateUsers = (highRateUsers + if (on) 1 else -1).coerceAtLeast(0)
            stopScan()
            refreshScan()
        }
    }

    /** 일행 레이더가 도는 동안 수신 설정과 상관없이 토큰 광고를 듣는다. */
    fun setRadarActive(on: Boolean) {
        main.post {
            if (radarActive == on) return@post
            radarActive = on
            stopScan() // 이미 도는 저전력 스캔은 모드가 그대로라 다시 시작해야 신호 표본이 충분히 들어온다.
            refreshScan()
        }
    }

    /**
     * 알람이 [BeaconGps.TICK_MS]마다 부른다. 메인 스레드에서 바로 처리해 알람이 잡아 주는 깨어 있는 시간 안에
     * 측정용 WakeLock을 넘겨받는다. 서비스로 받으면 백그라운드 시작 제한에 막힌다.
     */
    private val tickReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (_tx.value == null) return
            advertise(force = false)
            if (!sampling && SystemClock.elapsedRealtime() >= nextSampleAt) beginSample()
            scheduleTick()
        }
    }
    private var tickRegistered = false

    private fun beginSample() {
        if (!app.location.hasPermission()) return // 권한을 받으면 다음 알람에서 시작한다.
        // 앱에서 GPS 를 껐거나 기기의 위치 설정이 꺼져 있으면 위치가 오지 않아, 시한 내내 CPU 만 깨워 두게 된다.
        // 건너뛰고 다음 알람에서 다시 본다. 그동안에는 마지막으로 알던 위치를 계속 싣는다.
        if (!app.location.canLocate()) return
        val window = BeaconGps.windowMs(BeaconGps.hasRecentFix(app.location.fix.value, System.currentTimeMillis()))
        sampling = true
        sampleBaseline = app.location.fix.value
        sampleWake.acquire(window + SAMPLE_WAKE_MARGIN_MS)
        main.removeCallbacks(endSampleRunnable)
        main.postDelayed(endSampleRunnable, window)
        app.location.request(LOC_KEY, BeaconGps.SAMPLE_INTERVAL_MS)
    }

    private fun endSample() {
        if (!sampling) return
        sampling = false
        main.removeCallbacks(endSampleRunnable)
        app.location.release(LOC_KEY)
        if (sampleWake.isHeld) sampleWake.release()
        val type = _tx.value ?: return
        nextSampleAt = SystemClock.elapsedRealtime() + BeaconGps.periodMs(type, app.power.isActive)
    }

    private fun tickIntent(): PendingIntent = PendingIntent.getBroadcast(
        ctx, TICK_REQUEST, Intent(ACTION_TICK).setPackage(ctx.packageName),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun stopTicks() {
        alarm.cancel(tickIntent())
        if (tickRegistered) {
            ctx.unregisterReceiver(tickReceiver)
            tickRegistered = false
        }
    }

    /** 포그라운드 서비스가 프로세스를 살려 두므로 실행 중에만 받는 수신기로 충분하다. */
    private fun scheduleTick() {
        if (!tickRegistered) {
            ContextCompat.registerReceiver(ctx, tickReceiver, IntentFilter(ACTION_TICK), ContextCompat.RECEIVER_NOT_EXPORTED)
            tickRegistered = true
        }
        alarm.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + PowerPolicy.beaconTickMs(app.power.isActive, safe = _tx.value == BeaconType.SAFE), tickIntent())
    }

    /** 서비스가 다시 뜰 때 직전에 켜 둔 비콘을 이어 보낸다. */
    fun savedTx(): BeaconType? = prefs.getString(KEY_TX, "")?.let { n -> BeaconType.entries.firstOrNull { it.name == n } }

    private fun advertise(force: Boolean) {
        val type = _tx.value ?: return
        val now = System.currentTimeMillis()
        val fix = app.location.fix.value
        // 위치가 거의 그대로면 광고를 다시 만들지 않는다. 다시 만드는 동안 아주 잠깐 끊긴다.
        val moved = fix != null && lastAdvPos?.let { com.magicconch.survival.location.Geo.distance(it.lat, it.lon, fix.lat, fix.lon) > 15.0 } != false
        val saver = app.power.isActive
        // 알람은 갱신 주기와 같은 간격으로 깨어날 수 있어, 조금 일찍 깨어나도 한 바퀴를 건너뛰지 않게 여유를 둔다.
        val due = now - lastAdvAt > PowerPolicy.beaconRefreshMs(saver, safe = type == BeaconType.SAFE) - REFRESH_SLACK_MS
        if (!force && !moved && !due) return
        val a = adapter()?.takeIf { it.isEnabled }
        val adv = a?.bluetoothLeAdvertiser
        if (adv == null) {
            _problem.value = if (a == null) RadioMsg(R.string.wk_beacon_err_bt_off) else RadioMsg(R.string.wk_beacon_err_unsupported)
            return
        }
        stopAdvertising()
        val battery = app.battery.state.value
        val fixAgeMin = fix?.let { ((now - it.time) / 60_000L).toInt().coerceAtLeast(0) }
        val payload = BeaconPayload(
            type = type, id = myId,
            lat = fix?.lat, lon = fix?.lon,
            batteryPercent = battery.percent.takeIf { it >= 0 },
            batteryMinutes = battery.remainingMin.takeIf { !battery.charging },
            fixAgeMin = fixAgeMin,
            accuracyM = fix?.accuracy?.takeIf { it >= 0 }?.toInt(),
            seq = (seq++) and 0xFFFF,
            uwb = if (type == BeaconType.SOS && UwbSupport.usable(ctx)) uwbAnswer ?: BeaconUwb() else null,
        )
        prefs.putLong(KEY_SEQ, (seq and 0xFFFF).toLong())
        val sos = type == BeaconType.SOS
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(
                when (PowerPolicy.beaconAdvRate(sos, saver)) {
                    AdvRate.LOW_LATENCY -> AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY
                    AdvRate.BALANCED -> AdvertiseSettings.ADVERTISE_MODE_BALANCED
                    AdvRate.LOW_POWER -> AdvertiseSettings.ADVERTISE_MODE_LOW_POWER
                },
            )
            .setTxPowerLevel(advTxLevel(PowerPolicy.txPower(sos, saver)))
            .setConnectable(false)
            .setTimeout(0)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addManufacturerData(BeaconCodec.COMPANY_ID, BeaconCodec.encode(payload).also { _lastPayload.value = it })
            .build()
        val cb = object : AdvertiseCallback() {
            override fun onStartFailure(errorCode: Int) {
                main.post {
                    if (advCallback === this) {
                        advCallback = null
                        _problem.value = when (errorCode) {
                            ADVERTISE_FAILED_TOO_MANY_ADVERTISERS -> RadioMsg(R.string.wk_beacon_err_too_many)
                            ADVERTISE_FAILED_FEATURE_UNSUPPORTED -> RadioMsg(R.string.wk_beacon_err_unsupported)
                            else -> RadioMsg(R.string.wk_beacon_err_fail_code, listOf(errorCode))
                        }
                    }
                }
            }

            override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
                main.post { if (advCallback === this) _problem.value = null }
            }
        }
        advCallback = cb
        lastAdvPos = fix
        lastAdvAt = now
        try {
            adv.startAdvertising(settings, data, cb)
        } catch (e: SecurityException) {
            advCallback = null
            _problem.value = RadioMsg(R.string.wk_beacon_err_perm)
        } catch (e: RuntimeException) {
            advCallback = null
            _problem.value = RadioMsg(R.string.wk_beacon_err_fail)
        }
    }

    private fun stopAdvertising() {
        val cb = advCallback ?: return
        advCallback = null
        runCatching { adapter()?.bluetoothLeAdvertiser?.stopAdvertising(cb) }
    }

    // ---------- 수신 ----------

    /** 앱 화면이 보이는 동안 true. 서비스가 도는 동안은 화면과 상관없이 수신한다. */
    fun setUiActive(active: Boolean) {
        main.post {
            uiActive = active
            refreshScan()
        }
    }

    /** 서비스가 켜져 있으면 true. 화면이 꺼져도 SOS를 받으려는 경우다. */
    @Volatile
    var serviceRunning = false
        set(v) {
            field = v
            main.post { refreshScan() }
        }

    /** 수신 화면이 보이는지. 이때 새로 시작하는 스캔은 BALANCED 다. 앱 최적화가 읽는다. */
    val uiActiveNow: Boolean get() = uiActive

    /** 기기 찾아가기와 레이더가 없어도 비콘 수신만으로 스캔이 남는지. [hidden] 이면 앱 화면을 벗어났을 때를 본다. */
    fun rxHoldsScan(hidden: Boolean): Boolean =
        (_tx.value == BeaconType.SOS && UwbSupport.usable(ctx)) ||
            (listenEnabled && ((!hidden && uiActive) || serviceRunning || _tx.value != null))

    /**
     * 결과를 바로 받아야 하는 스캔. 찾기·레이더는 신호 변화를 봐야 하고, SOS 를 보내는 중이면 구조자의 UWB 찾기 요청에
     * 늦게 답하지 않아야 한다.
     */
    private fun liveScan() = highRateUsers > 0 || radarActive || _tx.value == BeaconType.SOS

    /** 바로 받기↔묶어 받기가 바뀌었으면 스캔을 다시 건다. */
    private fun restartScanIfLiveChanged() {
        if (scanCallback != null && scanLive != liveScan()) stopScan()
        refreshScan()
    }

    private fun wantScan() = radarActive ||
        (_tx.value == BeaconType.SOS && UwbSupport.usable(ctx)) ||
        (listenEnabled && (uiActive || serviceRunning || highRateUsers > 0 || _tx.value != null))

    fun refreshScan() {
        if (wantScan()) startScan() else stopScan()
        pruneNow()
    }

    private fun startScan() {
        if (scanCallback != null) return
        if (!hasBlePermission()) return
        val scanner = adapter()?.takeIf { it.isEnabled }?.bluetoothLeScanner ?: return
        val wait = scanLimiter.waitMs(SystemClock.elapsedRealtime())
        if (wait > 0) {
            // 지금 시작하면 시스템이 결과 없이 막는다. 창이 비면 그때 원하는 스캔으로 다시 시작한다.
            main.removeCallbacks(retryScan)
            main.postDelayed(retryScan, wait)
            return
        }
        val filters = listOf(BeaconCodec.MAGIC, FindInviteCodec.MAGIC, RadarPresenceCodec.MAGIC, MedicalBeaconCodec.MAGIC).map { magic ->
            ScanFilter.Builder()
                .setManufacturerData(BeaconCodec.COMPANY_ID, byteArrayOf(magic.toByte()), byteArrayOf(0xFF.toByte()))
                .build()
        }
        val saver = app.power.isActive
        val rate = PowerPolicy.beaconScanRate(highRateUsers > 0, radarActive, uiActive, saver)
        // 찾기·레이더는 신호 변화를 바로 봐야 하니 하나씩 받고, 그 밖에는 모아서 받아 CPU 가 덜 깨게 한다. 칩이 묶음을 지원할 때만.
        val a = adapter()
        val reportDelay = if (!noBatch && a?.isOffloadedScanBatchingSupported == true && a.isOffloadedFilteringSupported) {
            PowerPolicy.bleReportDelayMs(live = liveScan(), saver = saver)
        } else 0L
        val settings = ScanSettings.Builder()
            .setScanMode(
                when (rate) {
                    ScanRate.LOW_LATENCY -> ScanSettings.SCAN_MODE_LOW_LATENCY
                    ScanRate.BALANCED -> ScanSettings.SCAN_MODE_BALANCED
                    ScanRate.LOW_POWER -> ScanSettings.SCAN_MODE_LOW_POWER
                },
            )
            .setReportDelay(reportDelay)
            .build()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = handle(result)
            override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach { handle(it) }
            override fun onScanFailed(errorCode: Int) {
                main.post {
                    if (scanCallback !== this) return@post
                    scanCallback = null; _scanning.value = false; _scanRate.value = null
                    // 묶음 전달을 못 하는 칩이면 묶지 않고 바로 다시 건다.
                    if (errorCode == SCAN_FAILED_FEATURE_UNSUPPORTED && reportDelay > 0L && !noBatch) {
                        noBatch = true
                        refreshScan()
                    }
                }
            }
        }
        try {
            scanLimiter.record(SystemClock.elapsedRealtime())
            scanner.startScan(filters, settings, cb)
            main.removeCallbacks(retryScan)
            scanCallback = cb
            scanLive = liveScan()
            _scanning.value = true
            _scanRate.value = rate
            main.removeCallbacks(pruneTick)
            main.postDelayed(pruneTick, PRUNE_MS)
        } catch (e: RuntimeException) {
            scanCallback = null
            _scanning.value = false
        }
    }

    private fun stopScan() {
        main.removeCallbacks(retryScan)
        val cb = scanCallback ?: return
        scanCallback = null
        _scanning.value = false
        _scanRate.value = null
        main.removeCallbacks(pruneTick)
        runCatching { adapter()?.bluetoothLeScanner?.stopScan(cb) }
    }

    private val pruneTick = object : Runnable {
        override fun run() {
            pruneNow()
            if (scanCallback != null) main.postDelayed(this, PRUNE_MS)
        }
    }

    private fun handle(result: ScanResult) {
        val raw = result.scanRecord?.getManufacturerSpecificData(BeaconCodec.COMPANY_ID)
        val now = System.currentTimeMillis()
        FindInviteCodec.decode(raw)?.let { (target, params) ->
            if (target == myId) main.post { if (_tx.value == BeaconType.SOS) responder.onInvite(params) }
            return
        }
        RadarPresenceCodec.decode(raw)?.let { token ->
            _presence.tryEmit(PresenceSample(token, result.rssi, now))
            return
        }
        MedicalBeaconCodec.decodeChunk(raw)?.let { c ->
            if (c.id != myId && listenEnabled) main.post { onMedicalChunk(c, now) }
            return
        }
        val p = BeaconCodec.decode(raw) ?: return
        if (p.id == myId || !listenEnabled) return
        main.post { merge(p, result.rssi, now) }
    }

    private fun merge(p: BeaconPayload, rssi: Int, now: Long) {
        if (!listenEnabled) return // 수신을 끄는 사이에 이미 줄 서 있던 결과가 목록을 되살리지 않게 한다.
        val old = byId[p.id]
        // 본인과 위성이 같은 번호로 함께 광고할 수 있다. 본인 광고가 최근에 들렸으면 세기·UWB는 본인 것만 쓴다.
        val directSeen = if (p.relayed) old?.directSeen ?: 0L else now
        val directFresh = now - directSeen < DIRECT_KEEP_MS
        if (p.relayed && old != null && directFresh) {
            if (seqNewer(p.seq, old.seq)) {
                byId[p.id] = old.copy(
                    lat = p.lat ?: old.lat, lon = p.lon ?: old.lon, batteryPercent = p.batteryPercent, batteryMinutes = p.batteryMinutes,
                    accuracyM = p.accuracyM, fixTime = p.fixAgeMin?.let { now - it * 60_000L } ?: old.fixTime, seq = p.seq, type = p.type,
                )
                publish(now)
            }
            return
        }
        // 같은 광고가 여러 번 들어오는 것은 시각만 갱신한다. 위치 나이는 광고를 만들 때의 값이라, 다시 계산하면 위치 시각이 늦춰진다.
        // 순서가 뒤바뀐 낡은 광고도 위치를 덮어쓰지 않는다.
        val s = if (old == null || seqNewer(p.seq, old.seq) || p.type != old.type) {
            Sighting(
                id = p.id, type = p.type, lat = p.lat, lon = p.lon,
                batteryPercent = p.batteryPercent, batteryMinutes = p.batteryMinutes, accuracyM = p.accuracyM,
                fixTime = p.fixAgeMin?.let { now - it * 60_000L },
                seq = p.seq, rssi = rssi, firstSeen = old?.firstSeen ?: now, lastSeen = now,
                uwb = if (p.relayed) null else p.uwb ?: old?.uwb?.takeIf { directFresh },
                relayed = p.relayed, directSeen = directSeen,
            )
        } else old.copy(lastSeen = now, rssi = rssi, relayed = p.relayed, directSeen = directSeen, uwb = if (p.relayed) null else p.uwb ?: old.uwb)
        byId[p.id] = s
        publish(now)
    }

    /** 조각을 모아 카드 하나가 되면 보관한다. 카드가 바뀌어 판이 달라지면 처음부터 다시 모은다. */
    private fun onMedicalChunk(c: MedicalBeaconCodec.Chunk, now: Long) {
        if (!listenEnabled) return
        var a = medAssembly[c.id]
        if (a == null || a.version != c.version || a.parts.size != c.total) {
            a = MedAssembly(c.version, arrayOfNulls(c.total), now)
            medAssembly[c.id] = a
        }
        a.at = now
        a.parts[c.index] = c.data
        if (a.parts.any { it == null }) return
        val card = MedicalBeaconCodec.assemble(a.parts.toList()) ?: run { medAssembly.remove(c.id); return }
        if (_medicals.value[c.id] != card) _medicals.value = _medicals.value + (c.id to card)
    }

    /** 16비트 순번이 한 바퀴 돌아도 앞뒤를 가린다. */
    private fun seqNewer(a: Int, b: Int): Boolean = ((a - b) and 0xFFFF) in 1..0x7FFF

    private fun pruneNow() = publish(System.currentTimeMillis())

    private fun publish(now: Long) {
        val it = byId.entries.iterator()
        while (it.hasNext()) {
            val s = it.next().value
            if (now - s.lastSeen > retentionMs(s.type)) it.remove()
        }
        // 목록에서 사라진 기기의 카드와 모으다 만 조각도 치운다.
        medAssembly.keys.retainAll { it in byId || now - (medAssembly[it]?.at ?: 0L) < MED_PARTIAL_KEEP_MS }
        if (_medicals.value.keys.any { it !in byId }) _medicals.value = _medicals.value.filterKeys { it in byId }
        val list = byId.values.sortedWith(compareByDescending<Sighting> { it.type == BeaconType.SOS }.thenByDescending { it.lastSeen })
        if (list != _sightings.value) _sightings.value = list
    }

    private fun retentionMs(t: BeaconType) = if (t == BeaconType.SOS) SOS_KEEP_MS else SAFE_KEEP_MS

    companion object {
        /** 본인 광고를 이만큼 못 들으면 위성이 대신 보낸 것을 그 사람의 신호로 쓴다. */
        private const val DIRECT_KEEP_MS = 30_000L
        const val LOC_KEY = "beacon"
        private const val KEY_TX = "beacon_tx"
        private const val KEY_SEQ = "beacon_seq"
        private const val KEY_MED = "beacon_medical"
        private const val MED_KEY = "med"
        private const val REFRESH_SLACK_MS = 5_000L

        private fun advTxLevel(p: TxPower): Int = when (p) {
            TxPower.HIGH -> AdvertiseSettings.ADVERTISE_TX_POWER_HIGH
            TxPower.MEDIUM -> AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM
        }
        private const val MED_PARTIAL_KEEP_MS = 10 * 60_000L
        private const val ACTION_TICK = "com.magicconch.survival.BEACON_TICK"
        private const val TICK_REQUEST = 3
        private const val SAMPLE_WAKE_MARGIN_MS = 5_000L
        private const val PRUNE_MS = 60_000L
        private const val SAFE_KEEP_MS = 30 * 60_000L
        private const val SOS_KEEP_MS = 3 * 60 * 60_000L

        fun permissions(): Array<String> = buildList {
            if (Build.VERSION.SDK_INT >= 31) {
                add(android.Manifest.permission.BLUETOOTH_SCAN)
                add(android.Manifest.permission.BLUETOOTH_ADVERTISE)
            } else {
                add(android.Manifest.permission.ACCESS_FINE_LOCATION) // Android 11 이하는 BLE 스캔에 위치 권한이 필요하다.
            }
        }.toTypedArray()
    }
}
