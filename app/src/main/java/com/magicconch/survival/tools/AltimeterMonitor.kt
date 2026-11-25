package com.magicconch.survival.tools

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.data.Prefs
import com.magicconch.survival.data.SafeFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.Calendar

/** 기압 기록으로 읽은 변화. [hours] 동안 [delta] hPa 바뀌었고, 시간당 [rate] hPa 다. */
data class PressureTrend(val hours: Float, val delta: Float, val rate: Float)

/**
 * 기압 센서를 앱 전체에서 한 번만 열어 두고 현재 기압과 기록을 나눠 준다. 고도계 화면이 열려 있는 동안([hold])과
 * 사용자가 백그라운드 모니터링을 켠 동안([enabled]) 센서를 듣는다. 모니터링을 켜면 포그라운드 서비스가 프로세스를 살려 둔다.
 * 강우 예측 모드([rainMode])에서는 기록이 쌓일 때마다 [RainForecast] 로 예측을 새로 내고, 고른 친구에게 보낸다.
 */
class AltimeterMonitor(private val app: SurvivalApp, private val prefs: Prefs) {
    private val ctx: Context = app
    private val sm = ctx.getSystemService(SensorManager::class.java)
    private val sensor: Sensor? = sm?.getDefaultSensor(Sensor.TYPE_PRESSURE)
    private val file = File(ctx.filesDir, FILE)
    private val hist = ArrayDeque<Pair<Long, Float>>()

    val available: Boolean get() = sensor != null

    private val _pressure = MutableStateFlow(0f)

    /** 부드럽게 다듬은 현재 기압(hPa). 아직 못 읽었으면 0. */
    val pressure: StateFlow<Float> = _pressure

    private val _history = MutableStateFlow<List<Pair<Long, Float>>>(emptyList())

    /** (시각 ms, hPa) 기록. 오래된 것부터. 최근 24시간만 둔다. */
    val history: StateFlow<List<Pair<Long, Float>>> = _history

    private val _enabled = MutableStateFlow(prefs.getString(KEY_ENABLED, "0") == "1" && sensor != null)

    /** 화면이 꺼져도 기압을 모으는 설정. */
    val enabled: StateFlow<Boolean> = _enabled

    private val tempSensor: Sensor? = sm?.getDefaultSensor(Sensor.TYPE_AMBIENT_TEMPERATURE)
    private val humSensor: Sensor? = sm?.getDefaultSensor(Sensor.TYPE_RELATIVE_HUMIDITY)

    /** 기온·습도 센서가 둘 다 있는 기기인지. 없으면 사용자가 직접 넣는다. */
    val hasAmbientSensor: Boolean get() = tempSensor != null && humSensor != null

    private val _ambientAuto = MutableStateFlow(prefs.getString(KEY_AMBIENT_AUTO, "1") == "1")

    /** 기온·습도를 센서에서 자동으로 넣을지. 센서가 없는 기기에서는 의미가 없다. */
    val ambientAuto: StateFlow<Boolean> = _ambientAuto

    /** 지금 센서 값을 쓰는지. 아니면 사용자가 넣은 값을 쓴다. */
    private val autoAmbient: Boolean get() = hasAmbientSensor && _ambientAuto.value

    private val _rainMode = MutableStateFlow(_enabled.value && prefs.getString(KEY_RAIN, "0") == "1")

    /** 강우 예측 모드. 켜면 백그라운드 모니터링도 함께 켜진다. */
    val rainMode: StateFlow<Boolean> = _rainMode

    private val _outlook = MutableStateFlow<RainOutlook?>(null)

    /** 가장 최근 강우 예측. 기록이 1시간에 못 미치거나 모드가 꺼져 있으면 null. */
    val outlook: StateFlow<RainOutlook?> = _outlook

    private val _ambient = MutableStateFlow(loadManualAmbient())

    /** 예측에 쓰는 기온·습도(센서 또는 직접 입력). */
    val ambient: StateFlow<Ambient?> = _ambient

    private val _shareRooms = MutableStateFlow(prefs.getSet(KEY_SHARE_ROOMS))

    /** 예측을 자동으로 보낼 대화방 id. */
    val shareRooms: StateFlow<Set<String>> = _shareRooms

    private var sensorTemp = Float.NaN
    private var sensorHum = Float.NaN
    private var ambientListener: SensorEventListener? = null
    private var sentAt = prefs.getLong(KEY_SENT_AT, 0L).coerceAtLeast(0L)
    private var sentLevel = prefs.getLong(KEY_SENT_LEVEL, 0L).toInt().coerceIn(0, RainLevel.entries.size - 1)
    private var rainAlertAt = prefs.getLong(KEY_RAIN_ALERT, 0L).coerceAtLeast(0L)
    private var askedAmbientAt = prefs.getLong(KEY_ASKED_AMBIENT, 0L).coerceAtLeast(0L)

    private val holders = HashSet<String>()
    private var listener: SensorEventListener? = null
    /** 지금 센서를 연 방식. [Rate] 가 바뀔 때만 다시 연다. */
    private var rate: Rate? = null

    private enum class Rate { LIVE, TRACK, BACKGROUND }
    private var smooth = 0f

    private val recent = PressureMedian()

    /**
     * 최근 5초 동안 잰 날값의 중앙값(hPa). [nowMs] 는 부팅 후 경과 시각이다. 센서를 연 지 5초가 안 됐거나
     * 측정이 끊겨 묵은 값뿐이면 null. 경로 기록처럼 작은 높이 차이를 재는 쪽이 쓴다.
     */
    fun median(nowMs: Long): Float? = recent.median(nowMs)
    private var lastLog = 0L
    private var lastSave = 0L
    private var lastAlert = prefs.getLong(KEY_ALERT, 0L).coerceAtLeast(0L)

    init {
        load()
        refresh()
    }

    /** 화면 같은 쪽이 기압을 보는 동안 센서를 열어 둔다. 같은 [key] 로 [release] 해야 닫힌다. */
    fun hold(key: String) {
        holders += key
        refresh()
    }

    fun release(key: String) {
        holders -= key
        refresh()
    }

    /** [service] 가 false 면 서비스는 건드리지 않는다(서비스 자신이 끌 때). */
    fun setEnabled(on: Boolean, service: Boolean = true) {
        val next = on && sensor != null
        _enabled.value = next
        prefs.putString(KEY_ENABLED, if (next) "1" else "0")
        if (!next && _rainMode.value) {
            // 모니터링이 꺼지면 기록이 끊겨 예측을 이어 갈 수 없다.
            _rainMode.value = false
            prefs.putString(KEY_RAIN, "0")
            _outlook.value = null
        }
        if (service) {
            if (next) AltimeterService.start(ctx) else AltimeterService.stop(ctx)
        }
        if (!next) BaroTickReceiver.cancel(ctx)
        refresh()
    }

    /** 강우 예측 모드를 켜고 끈다. 켜면 백그라운드 모니터링을 함께 켠다. */
    fun setRainMode(on: Boolean) {
        val next = on && sensor != null
        if (next && !_enabled.value) setEnabled(true)
        _rainMode.value = next
        prefs.putString(KEY_RAIN, if (next) "1" else "0")
        refresh()
        if (next) {
            // 직접 넣는 경우 1시간 뒤부터 입력을 부탁한다.
            markAsked(System.currentTimeMillis())
            // 알림 문구(기록 중 → 강우 예측 중)를 바꾸려고 서비스를 다시 부른다.
            AltimeterService.start(ctx)
            evaluate(System.currentTimeMillis())
        } else {
            _outlook.value = null
            if (_enabled.value) AltimeterService.start(ctx)
        }
    }

    /** 센서 자동 기입을 켜고 끈다. 끄면 직접 넣은 값으로 돌아가고, 1시간마다 입력을 알림으로 부탁한다. */
    fun setAmbientAuto(on: Boolean) {
        _ambientAuto.value = on
        prefs.putString(KEY_AMBIENT_AUTO, if (on) "1" else "0")
        if (!on) {
            _ambient.value = loadManualAmbient()
            markAsked(System.currentTimeMillis())
        } else {
            sensorTemp = Float.NaN
            sensorHum = Float.NaN
            AltimeterService.cancelAmbientReminder(ctx)
        }
        refresh()
        if (_rainMode.value) evaluate(System.currentTimeMillis())
    }

    /**
     * 온습도계에서 읽은 값을 넣는다. [RainForecast.MANUAL_VALID_MS] 동안 예측에 쓴다.
     * 센서 자동 기입 중에 고쳐 넣으면 자동을 끄고 넣은 값을 쓴다(다음 센서 값이 덮어쓰지 않게).
     */
    fun setManualAmbient(tempC: Float, rh: Float) {
        if (autoAmbient) {
            _ambientAuto.value = false
            prefs.putString(KEY_AMBIENT_AUTO, "0")
            refreshAmbient(false)
        }
        AltimeterService.cancelAmbientReminder(ctx)
        val a = Ambient(tempC, rh, System.currentTimeMillis(), manual = true)
        _ambient.value = a
        prefs.putString(KEY_AMBIENT, "${a.at},${a.tempC},${a.rh}")
        if (_rainMode.value) evaluate(a.at)
    }

    fun setShareRooms(ids: Set<String>) {
        _shareRooms.value = ids
        prefs.putSet(KEY_SHARE_ROOMS, ids)
    }

    /** 지금 예측을 고른 대화방에 보낸다. 보낸 방 수를 돌려준다. */
    fun shareNow(): Int {
        val o = _outlook.value ?: return 0
        return share(o, System.currentTimeMillis())
    }

    /** 주기 알람이 부른다. 화면이 꺼진 동안 센서가 모아 둔 값을 받아 낸다. */
    fun tick() {
        if (!_enabled.value) return
        refresh()
        listener?.let { sm.flush(it) }
        maybeAskAmbient(System.currentTimeMillis())
    }

    /** 강우 예측 중 기온·습도를 직접 넣는 경우, 넣은 지 1시간이 지나면 1시간마다 알림으로 새 값을 부탁한다. */
    private fun maybeAskAmbient(now: Long) {
        if (!_rainMode.value || autoAmbient) return
        val a = _ambient.value
        val fresh = a != null && a.manual && now - a.at in 0 until AMBIENT_ASK_MS
        if (fresh || now - askedAmbientAt < AMBIENT_ASK_MS) return
        markAsked(now)
        AltimeterService.notifyAmbient(ctx)
    }

    private fun markAsked(now: Long) {
        askedAmbientAt = now
        prefs.putLong(KEY_ASKED_AMBIENT, now)
    }

    /** 앱을 열 때 모니터링이 켜져 있으면 서비스가 떠 있게 한다(재부팅·강제 종료 뒤 복구). */
    fun resume() {
        if (_enabled.value) AltimeterService.start(ctx)
    }

    private fun refresh() {
        val want = _enabled.value || holders.isNotEmpty()
        // 화면이 볼 때만 실시간으로 받는다. 경로 기록은 높이를 재기에 충분한 만큼만 모아 받고, 모니터링만 할 때는 길게 모아 CPU 를 덜 깨운다.
        val wantRate = when {
            holders.any { it != TRACK_HOLDER } -> Rate.LIVE
            TRACK_HOLDER in holders -> Rate.TRACK
            else -> Rate.BACKGROUND
        }
        refreshAmbient(_rainMode.value && autoAmbient)
        if (!want) {
            stop()
            return
        }
        if (listener != null && rate == wantRate) return
        stop()
        val s = sensor ?: return
        smooth = 0f
        recent.reset()
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) = onPressure(e.values[0], e.timestamp)
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        listener = l
        rate = wantRate
        val ok = when (wantRate) {
            Rate.LIVE -> sm.registerListener(l, s, SensorManager.SENSOR_DELAY_NORMAL)
            Rate.TRACK -> sm.registerListener(l, s, TRACK_SAMPLE_US, TRACK_BATCH_US)
            Rate.BACKGROUND -> sm.registerListener(l, s, SAMPLE_US, BATCH_US)
        }
        if (!ok) listener = null
    }

    /** 강우 예측 모드이고 센서가 있으면 기온·습도도 듣는다. 값이 바뀔 때만 오는 센서라 부담이 작다. */
    private fun refreshAmbient(want: Boolean) {
        val t = tempSensor
        val h = humSensor
        if (!want || t == null || h == null) {
            ambientListener?.let { sm.unregisterListener(it) }
            ambientListener = null
            return
        }
        if (ambientListener != null) return
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                if (e.sensor.type == Sensor.TYPE_AMBIENT_TEMPERATURE) sensorTemp = e.values[0] else sensorHum = e.values[0]
                if (!sensorTemp.isNaN() && !sensorHum.isNaN() && autoAmbient) _ambient.value = Ambient(sensorTemp, sensorHum, System.currentTimeMillis(), manual = false)
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        ambientListener = l
        sm.registerListener(l, t, AMBIENT_US, BATCH_US)
        sm.registerListener(l, h, AMBIENT_US, BATCH_US)
    }

    private fun stop() {
        listener?.let { sm.unregisterListener(it) }
        listener = null
        save()
    }

    /** [eventNs] 는 센서가 값을 잰 시각(ns). 화면이 꺼진 동안 모였다 한꺼번에 온 값도 잰 간격대로 5초 창에 넣는다. */
    private fun onPressure(v: Float, eventNs: Long) {
        smooth = if (smooth == 0f) v else smooth * 0.9f + v * 0.1f
        val arrived = android.os.SystemClock.elapsedRealtime()
        recent.add(if (eventNs > 0L) eventNs / 1_000_000L else arrived, v, arrived)
        _pressure.value = smooth
        val now = System.currentTimeMillis()
        if (now - lastLog < LOG_MS) return
        lastLog = now
        hist.addLast(now to smooth)
        while (hist.isNotEmpty() && (hist.size > MAX_POINTS || now - hist.first().first > KEEP_MS)) hist.removeFirst()
        _history.value = hist.toList()
        if (now - lastSave > SAVE_MS) save()
        if (_enabled.value) maybeAlert(now)
        if (_rainMode.value) evaluate(now)
    }

    private fun evaluate(now: Long) {
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val hour = cal.get(Calendar.HOUR_OF_DAY) + cal.get(Calendar.MINUTE) / 60f
        val o = RainForecast.outlook(_history.value, now, cal.get(Calendar.MONTH) + 1, hour, _ambient.value)
        _outlook.value = o
        if (o == null) return
        val level = o.level
        if (level == RainLevel.LIKELY && now - rainAlertAt >= ALERT_GAP_MS) {
            rainAlertAt = now
            prefs.putLong(KEY_RAIN_ALERT, now)
            AltimeterService.notifyRain(ctx, RainText.summary(ctx, o))
        }
        // 가능성이 올라가면 바로, 그 뒤로는 비 가능성이 남아 있는 동안 3시간마다 보낸다.
        val fresh = now - sentAt >= SHARE_GAP_MS
        if (level != RainLevel.LOW && _shareRooms.value.isNotEmpty() && (fresh || level.ordinal > sentLevel)) share(o, now)
    }

    private fun share(o: RainOutlook, now: Long): Int {
        val wanted = _shareRooms.value
        if (wanted.isEmpty()) return 0
        val rooms = app.mesh.rooms.value.map { it.room }.filter { it.id in wanted && it.canPost }
        if (rooms.isEmpty()) return 0
        val text = RainText.message(ctx, o)
        rooms.forEach { app.mesh.sendText(it.id, text) }
        sentAt = now
        sentLevel = o.level.ordinal
        prefs.putLong(KEY_SENT_AT, now)
        prefs.putLong(KEY_SENT_LEVEL, sentLevel.toLong())
        return rooms.size
    }

    private fun loadManualAmbient(): Ambient? {
        val p = prefs.getString(KEY_AMBIENT)?.split(',') ?: return null
        val at = p.getOrNull(0)?.toLongOrNull() ?: return null
        val t = p.getOrNull(1)?.toFloatOrNull() ?: return null
        val h = p.getOrNull(2)?.toFloatOrNull() ?: return null
        return Ambient(t, h, at, manual = true)
    }

    /** 기압이 빠르게 떨어지면 화면을 꺼 두었어도 알린다. 같은 경고는 3시간에 한 번만. */
    private fun maybeAlert(now: Long) {
        val t = Barometer.trend(_history.value, now, smooth) ?: return
        if (t.rate > Barometer.FAST_FALL_PER_HOUR || now - lastAlert < ALERT_GAP_MS) return
        lastAlert = now
        prefs.putLong(KEY_ALERT, now)
        AltimeterService.notifyWeather(ctx)
    }

    private fun load() {
        val now = System.currentTimeMillis()
        runCatching {
            file.takeIf { it.isFile }?.readText()?.lineSequence()?.forEach { line ->
                val p = line.split(',')
                val t = p.getOrNull(0)?.toLongOrNull() ?: return@forEach
                val v = p.getOrNull(1)?.toFloatOrNull() ?: return@forEach
                if (now - t in 0..KEEP_MS) hist.addLast(t to v)
            }
        }
        _history.value = hist.toList()
    }

    private fun save() {
        lastSave = System.currentTimeMillis()
        if (hist.isEmpty()) return
        runCatching { SafeFile.writeAtomic(file, hist.joinToString("\n") { "${it.first},${it.second}" }) }
    }

    private companion object {
        const val FILE = "baro_history.csv"
        const val KEY_ENABLED = "baro_monitor"
        const val KEY_ALERT = "baro_alert_at"
        const val KEY_RAIN = "baro_rain"
        const val KEY_AMBIENT = "baro_rain_ambient"
        const val KEY_SHARE_ROOMS = "baro_rain_rooms"
        const val KEY_SENT_AT = "baro_rain_sent_at"
        const val KEY_SENT_LEVEL = "baro_rain_sent_level"
        const val KEY_RAIN_ALERT = "baro_rain_alert_at"
        const val KEY_AMBIENT_AUTO = "baro_rain_ambient_auto"
        const val KEY_ASKED_AMBIENT = "baro_rain_ambient_asked_at"
        const val AMBIENT_ASK_MS = 3_600_000L
        const val SHARE_GAP_MS = 3 * 3_600_000L
        const val AMBIENT_US = 60_000_000
        const val LOG_MS = 30_000L
        const val SAVE_MS = 10 * 60_000L
        const val KEEP_MS = 24 * 3_600_000L
        const val MAX_POINTS = 24 * 3600 / 30
        const val ALERT_GAP_MS = 3 * 3_600_000L
        const val SAMPLE_US = 5_000_000
        const val BATCH_US = 60_000_000
        /** 경로 기록([com.magicconch.survival.location.TrackService])이 잡을 때 쓰는 키. 화면과 달리 실시간일 필요가 없다. */
        const val TRACK_HOLDER = "track"
        /** 경로 기록용 표본 간격. 5초 중앙값 창에 10개쯤 들어가고, 끊김으로 보는 2초보다 촘촘하다. */
        const val TRACK_SAMPLE_US = 500_000
        /** 경로 기록용 묶음 지연. 묵은 값으로 보는 10초보다 넉넉히 짧게 둔다. */
        const val TRACK_BATCH_US = 4_000_000
    }
}
