package com.magicconch.survival.ranging

import com.magicconch.survival.location.Geo

/** 지금 무엇을 근거로 안내하는지. 정확한 순서대로 UWB → 블루투스 신호 세기 → GPS. */
enum class GuidanceMode { UWB, SIGNAL, GPS, NONE }

enum class SignalTrend { UNKNOWN, CLOSER, STEADY, FARTHER }

enum class SignalLevel { VERY_NEAR, NEAR, MEDIUM, FAR }

/**
 * 튀는 RSSI를 다듬고 가까워지는지 판단한다. RSSI는 몸·벽·기기에 따라 크게 달라 미터로 바꾸지 않고,
 * 같은 기기를 따라가며 재는 상대 변화로만 쓴다.
 */
class SignalTracker {
    private val recent = ArrayDeque<Int>()
    private val history = ArrayDeque<Pair<Long, Float>>()

    var smoothed: Float? = null
        private set
    var trend: SignalTrend = SignalTrend.UNKNOWN
        private set
    var lastAt: Long = 0L
        private set

    fun add(rssi: Int, now: Long) {
        if (rssi >= 0 || rssi < MIN_VALID_RSSI) return
        recent.addLast(rssi)
        if (recent.size > MEDIAN_SAMPLES) recent.removeFirst()
        val median = recent.sorted()[recent.size / 2].toFloat()
        val value = smoothed?.let { it + SMOOTHING * (median - it) } ?: median
        smoothed = value
        lastAt = now
        history.addLast(now to value)
        while (history.size > 1 && now - history[1].first >= TREND_WINDOW_MS) history.removeFirst()
        val base = history.first()
        trend = when {
            now - base.first < TREND_WINDOW_MS -> SignalTrend.UNKNOWN
            value - base.second >= TREND_DB -> SignalTrend.CLOSER
            value - base.second <= -TREND_DB -> SignalTrend.FARTHER
            else -> SignalTrend.STEADY
        }
    }

    private companion object {
        const val MIN_VALID_RSSI = -120
        const val MEDIAN_SAMPLES = 5
        const val SMOOTHING = 0.35f
        const val TREND_WINDOW_MS = 6_000L
        const val TREND_DB = 3f
    }
}

data class GuidanceInput(
    val uwbFresh: Boolean,
    val gpsDistanceM: Double?,
    val myAccuracyM: Float?,
    val theirAccuracyM: Float?,
    /** 상대가 위치를 잡은 지 지난 분. 오래될수록 지금 위치와 멀 수 있다. */
    val theirFixAgeMin: Int?,
    val signalFresh: Boolean,
    val smoothedRssi: Float?,
    val previous: GuidanceMode,
)

/** 화면에 그리는 한 사람의 안내 상태. */
data class PeerGuidance(
    val mode: GuidanceMode,
    val uwb: UwbReading?,
    val gpsDistanceM: Double?,
    val gpsBearingDeg: Double?,
    val errorRadiusM: Float?,
    val rssi: Float?,
    val trend: SignalTrend,
    /** 상대 위치의 나이(분). 메시가 끊기면 커지므로 거리와 함께 보여 준다. */
    val fixAgeMin: Int? = null,
)

/** 한 사람에 대해 들어오는 UWB·신호 세기·위치를 모아 지금 쓸 안내를 고른다. 시각은 호출하는 쪽이 준다. */
class PeerTracker {
    private val signal = SignalTracker()
    private var uwb: UwbReading? = null
    private var uwbAt = 0L
    private var lat: Double? = null
    private var lon: Double? = null
    private var accuracyM: Float? = null
    private var fixTime: Long? = null
    private var mode = GuidanceMode.NONE

    fun onRssi(rssi: Int, now: Long) = signal.add(rssi, now)

    fun onUwb(reading: UwbReading, now: Long) {
        uwb = reading
        uwbAt = now
    }

    fun onPosition(lat: Double?, lon: Double?, accuracyM: Float?, fixTime: Long?) {
        this.lat = lat
        this.lon = lon
        this.accuracyM = accuracyM
        this.fixTime = fixTime
    }

    fun snapshot(myLat: Double?, myLon: Double?, myAccuracyM: Float?, now: Long): PeerGuidance {
        val theirLat = lat
        val theirLon = lon
        val located = myLat != null && myLon != null && theirLat != null && theirLon != null
        val distance = if (located) Geo.distance(myLat, myLon, theirLat, theirLon) else null
        val bearing = if (located) Geo.bearing(myLat, myLon, theirLat, theirLon) else null
        val ageMin = fixTime?.let { ((now - it) / 60_000L).toInt().coerceAtLeast(0) }
        val uwbFresh = uwb != null && now - uwbAt <= UWB_STALE_MS
        val signalFresh = signal.smoothed != null && now - signal.lastAt <= SIGNAL_STALE_MS
        mode = Guidance.choose(
            GuidanceInput(uwbFresh, distance, myAccuracyM, accuracyM, ageMin, signalFresh, signal.smoothed, mode),
        )
        return PeerGuidance(
            mode = mode,
            uwb = uwb.takeIf { uwbFresh },
            gpsDistanceM = distance,
            gpsBearingDeg = bearing,
            errorRadiusM = if (located) Guidance.errorRadiusM(myAccuracyM, accuracyM, ageMin) else null,
            rssi = signal.smoothed.takeIf { signalFresh },
            trend = if (signalFresh) signal.trend else SignalTrend.UNKNOWN,
            fixAgeMin = ageMin.takeIf { located },
        )
    }

    private companion object {
        const val UWB_STALE_MS = 6_000L
        const val SIGNAL_STALE_MS = 15_000L
    }
}

object Guidance {
    private const val UNKNOWN_ACCURACY_M = 25f
    private const val MIN_ERROR_RADIUS_M = 15f
    private const val MAX_ERROR_RADIUS_M = 300f
    private const val STALE_FIX_M_PER_MIN = 10f

    /** 이 정도로 강하면 GPS가 멀다고 해도 바로 옆에 있다고 본다. GPS가 건물 안에서 크게 틀린 경우다. */
    private const val STRONG_RSSI = -70f

    /** 신호 안내를 유지하는 기준. 경계에서 화면이 왔다 갔다 하지 않게 들어갈 때보다 느슨하다. */
    private const val KEEP_RSSI = -78f
    private const val KEEP_RADIUS_FACTOR = 1.5f

    /** 두 기기의 GPS 오차를 더한 값이 "GPS로는 더 좁힐 수 없는" 거리다. */
    fun errorRadiusM(my: Float?, their: Float?, fixAgeMin: Int? = null): Float {
        val a = my?.takeIf { it > 0f } ?: UNKNOWN_ACCURACY_M
        val b = their?.takeIf { it > 0f } ?: UNKNOWN_ACCURACY_M
        val age = (fixAgeMin ?: 0).coerceAtLeast(0) * STALE_FIX_M_PER_MIN
        return (a + b + age).coerceIn(MIN_ERROR_RADIUS_M, MAX_ERROR_RADIUS_M)
    }

    fun choose(i: GuidanceInput): GuidanceMode {
        if (i.uwbFresh) return GuidanceMode.UWB
        val rssi = i.smoothedRssi.takeIf { i.signalFresh }
        val distance = i.gpsDistanceM
        if (rssi == null) return if (distance != null) GuidanceMode.GPS else GuidanceMode.NONE
        if (distance == null) return GuidanceMode.SIGNAL
        val radius = errorRadiusM(i.myAccuracyM, i.theirAccuracyM, i.theirFixAgeMin)
        val keeping = i.previous == GuidanceMode.SIGNAL
        val inRange = distance <= radius * (if (keeping) KEEP_RADIUS_FACTOR else 1f)
        val strong = rssi >= (if (keeping) KEEP_RSSI else STRONG_RSSI)
        return if (inRange || strong) GuidanceMode.SIGNAL else GuidanceMode.GPS
    }

    fun level(rssi: Float): SignalLevel = when {
        rssi >= -60f -> SignalLevel.VERY_NEAR
        rssi >= -72f -> SignalLevel.NEAR
        rssi >= -85f -> SignalLevel.MEDIUM
        else -> SignalLevel.FAR
    }

    /** 신호 막대에 쓰는 0~1 값. */
    fun strength(rssi: Float): Float = ((rssi + 100f) / 50f).coerceIn(0f, 1f)

    /** 진동·소리 간격. 가까울수록 짧다. GPS로 안내할 때는 수십 미터 오차가 있어 울리지 않는다. */
    fun cueIntervalMs(mode: GuidanceMode, distanceM: Float?, rssi: Float?): Long? {
        val closeness = when (mode) {
            GuidanceMode.UWB -> distanceM?.let { 1f - ((it - 0.5f) / 29.5f).coerceIn(0f, 1f) }
            GuidanceMode.SIGNAL -> rssi?.let { strength(it) }
            else -> null
        } ?: return null
        return (MAX_CUE_MS - (MAX_CUE_MS - MIN_CUE_MS) * closeness).toLong()
    }

    private const val MIN_CUE_MS = 150f
    private const val MAX_CUE_MS = 2_000f
}
