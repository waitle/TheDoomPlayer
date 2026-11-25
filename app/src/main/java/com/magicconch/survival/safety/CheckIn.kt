package com.magicconch.survival.safety

import com.magicconch.survival.data.Prefs
import com.magicconch.survival.location.Fix
import com.magicconch.survival.location.Geo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs

/**
 * 귀환 예정·무응답 감지의 단계.
 * ARMED(지켜보는 중) → ALERTING(확인 요청, 알람이 울린다) → ESCALATED(SOS 비콘 송신).
 * 어느 단계에서든 "무사합니다"를 누르면 OFF 로 돌아간다.
 */
enum class CheckInPhase { OFF, ARMED, ALERTING, ESCALATED }

enum class CheckInCause { DUE, IMPACT }

data class CheckInState(
    val phase: CheckInPhase = CheckInPhase.OFF,
    /** 돌아오기로 한 시각(벽시계, ms). */
    val dueAt: Long = 0L,
    /** 이 시각까지 응답이 없으면 SOS 비콘으로 넘어간다. */
    val graceUntil: Long = 0L,
    val impactWatch: Boolean = false,
    val cause: CheckInCause = CheckInCause.DUE,
)

object CheckInLogic {
    /** 귀환 시각을 넘긴 뒤 SOS 로 넘어가기 전에 알람을 울리며 기다리는 시간. */
    const val DUE_GRACE_MS = 5 * 60_000L
    /** 충격을 감지한 뒤 기다리는 시간. 실제 사고라면 오래 기다릴 이유가 없다. */
    const val IMPACT_GRACE_MS = 60_000L
    const val MIN_MINUTES = 1
    const val MAX_MINUTES = 72 * 60

    fun arm(now: Long, minutes: Int, impactWatch: Boolean): CheckInState =
        CheckInState(CheckInPhase.ARMED, now + minutes.coerceIn(MIN_MINUTES, MAX_MINUTES) * 60_000L, 0L, impactWatch)

    /**
     * 시간이 흘러 생기는 변화만 적용한다.
     * 알람 단계는 언제나 [now] 부터 새로 센다. 앱이 죽었다 한참 뒤 살아나도 알람 없이 곧바로 SOS 가 나가지 않게 하기 위해서다.
     */
    fun tick(s: CheckInState, now: Long): CheckInState = when {
        s.phase == CheckInPhase.ARMED && now >= s.dueAt -> s.copy(phase = CheckInPhase.ALERTING, graceUntil = now + DUE_GRACE_MS, cause = CheckInCause.DUE)
        s.phase == CheckInPhase.ALERTING && now >= s.graceUntil -> s.copy(phase = CheckInPhase.ESCALATED)
        else -> s
    }

    /** 충격 뒤 움직임이 없을 때. 지켜보는 중에만 받는다. */
    fun impact(s: CheckInState, now: Long): CheckInState =
        if (s.phase == CheckInPhase.ARMED && s.impactWatch) s.copy(phase = CheckInPhase.ALERTING, graceUntil = now + IMPACT_GRACE_MS, cause = CheckInCause.IMPACT)
        else s

    /** 귀환 시각을 지금부터 [minutes] 분 뒤로 다시 잡는다. 꺼져 있으면 아무 일도 없다. */
    fun extend(s: CheckInState, now: Long, minutes: Int): CheckInState =
        if (s.phase == CheckInPhase.OFF) s
        else s.copy(phase = CheckInPhase.ARMED, dueAt = now + minutes.coerceIn(MIN_MINUTES, MAX_MINUTES) * 60_000L, graceUntil = 0L, cause = CheckInCause.DUE)

    /** 다음에 상태가 바뀔 시각. 바뀔 일이 없으면 null. */
    fun nextWake(s: CheckInState): Long? = when (s.phase) {
        CheckInPhase.ARMED -> s.dueAt
        CheckInPhase.ALERTING -> s.graceUntil
        else -> null
    }
}

/**
 * 귀환 확인에 남기는 위치 한 점.
 * [time] 은 기록한 벽시계 시각(ms). [stale] 은 새 위치를 제때 잡지 못해 마지막으로 알던 위치를 대신 썼다는 뜻이다.
 */
data class CheckInPoint(val lat: Double, val lon: Double, val accuracy: Float, val time: Long, val stale: Boolean = false) {
    /** 설정 파일에 한 줄로 남긴다. 소수점은 언어 설정과 무관하게 점으로 쓴다. */
    fun encode(): String = "%.7f,%.7f,%.1f,%d,%d".format(java.util.Locale.US, lat, lon, accuracy, time, if (stale) 1 else 0)

    companion object {
        fun decode(raw: String?): CheckInPoint? {
            val p = raw?.split(',')?.takeIf { it.size == 5 } ?: return null
            return runCatching {
                CheckInPoint(p[0].toDouble(), p[1].toDouble(), p[2].toFloat(), p[3].toLong(), p[4] == "1")
            }.getOrNull()?.takeIf { it.lat in -90.0..90.0 && it.lon in -180.0..180.0 }
        }
    }
}

/** 출발 위치·만료 때 위치를 언제 어떻게 잡을지. Android 의존성이 없어 단위 시험을 한다. */
object CheckInGeo {
    /** 이 시간 안에 좋은 위치가 없으면 가진 것(마지막 위치)으로 기록한다. */
    const val FIX_TIMEOUT_MS = 90_000L
    /** 이만큼 정확하면 더 기다리지 않는다. */
    const val GOOD_ACCURACY_M = 50f
    /** 요청 직전에 잡힌 위치도 새 위치로 쳐 주는 여유. */
    private const val FRESH_SLACK_MS = 5_000L

    enum class Target { START, END }

    /** 지금 단계에서 잡아야 할 위치. 출발 위치는 지켜보는 중에, 만료 위치는 시각이 지난 뒤에 잡는다. */
    fun target(phase: CheckInPhase, start: CheckInPoint?, end: CheckInPoint?): Target? = when (phase) {
        CheckInPhase.ARMED -> if (start == null) Target.START else null
        CheckInPhase.ALERTING, CheckInPhase.ESCALATED -> if (end == null) Target.END else null
        CheckInPhase.OFF -> null
    }

    /** [sinceElapsed](부팅 후 경과 ms) 이후에 잡힌 위치인지. */
    fun isFresh(fix: Fix, sinceElapsed: Long): Boolean = fix.elapsedMs >= sinceElapsed - FRESH_SLACK_MS

    /** 요청을 시작한 뒤 잡힌, 충분히 정확한 위치면 바로 쓴다. */
    fun isGoodFix(fix: Fix?, sinceElapsed: Long): Boolean =
        fix != null && isFresh(fix, sinceElapsed) && fix.accuracy in 0f..GOOD_ACCURACY_M

    /** 위치를 기록용 점으로 바꾼다. 요청 전에 잡힌 위치면 [CheckInPoint.stale] 로 표시한다. 위치가 없으면 null. */
    fun toPoint(fix: Fix?, sinceElapsed: Long, nowWall: Long): CheckInPoint? =
        fix?.let { CheckInPoint(it.lat, it.lon, it.accuracy, nowWall, stale = !isFresh(it, sinceElapsed)) }

    /** 출발 위치에서 지금 위치까지의 직선 거리(m). 둘 중 하나라도 없으면 null. */
    fun distanceM(start: CheckInPoint?, end: CheckInPoint?): Double? =
        if (start == null || end == null) null else Geo.distance(start.lat, start.lon, end.lat, end.lon)
}

/**
 * 가속도 크기만으로 "큰 충격 뒤 움직임 없음"을 가려낸다. 낙상 감지 전용 센서가 아니라 오탐·미탐이 모두 있다.
 * 큰 충격([IMPACT]) 뒤 [SETTLE_MS] 를 흘려보내고, 이어지는 [STILL_MS] 동안 중력(1g)에서 거의 벗어나지 않으면 감지로 본다.
 * 그 사이에 움직임이 보이면(일어나 걷는 등) 없던 일로 한다.
 */
class ImpactDetector {
    private var impactAt = -1L
    private var stillFrom = -1L

    /** [magnitude] 는 가속도 벡터의 크기(m/s²). 감지되면 true 를 한 번 돌려준다. */
    fun onSample(timeMs: Long, magnitude: Float): Boolean {
        if (magnitude >= IMPACT) {
            impactAt = timeMs
            stillFrom = -1L
            return false
        }
        if (impactAt < 0) return false
        val since = timeMs - impactAt
        if (since < SETTLE_MS) return false
        if (since > SETTLE_MS + WINDOW_MS) { reset(); return false }
        if (abs(magnitude - GRAVITY) > STILL_TOLERANCE) {
            // 움직이고 있다. 다시 가만히 있는지 처음부터 본다.
            stillFrom = -1L
            return false
        }
        if (stillFrom < 0) stillFrom = timeMs
        if (timeMs - stillFrom >= STILL_MS) { reset(); return true }
        return false
    }

    fun reset() { impactAt = -1L; stillFrom = -1L }

    companion object {
        const val GRAVITY = 9.81f
        /** 약 3g. 걷기·뛰기에서는 잘 나오지 않고 넘어지거나 떨어뜨릴 때 나온다. */
        const val IMPACT = 29.4f
        const val SETTLE_MS = 2_000L
        const val STILL_MS = 10_000L
        /** 충격 뒤 이 시간 안에 가만히 있는 구간이 나오지 않으면 포기한다. */
        const val WINDOW_MS = 30_000L
        const val STILL_TOLERANCE = 1.2f
    }
}

/** 상태를 설정 파일에 남겨 앱이 죽었다 살아나도 이어 간다. */
class CheckInManager(private val prefs: Prefs, private val clock: () -> Long = System::currentTimeMillis) {
    private val _state = MutableStateFlow(load())
    val state: StateFlow<CheckInState> = _state

    private fun load(): CheckInState {
        val phase = CheckInPhase.entries.firstOrNull { it.name == prefs.getString(K_PHASE, "") } ?: return CheckInState()
        return CheckInState(
            phase, prefs.getLong(K_DUE, 0L), prefs.getLong(K_GRACE, 0L), prefs.getString(K_IMPACT, "0") == "1",
            CheckInCause.entries.firstOrNull { it.name == prefs.getString(K_CAUSE, "") } ?: CheckInCause.DUE,
        )
    }

    @Synchronized
    private fun set(s: CheckInState): CheckInState {
        if (s == _state.value) return s
        prefs.putString(K_PHASE, s.phase.name)
        prefs.putLong(K_DUE, s.dueAt)
        prefs.putLong(K_GRACE, s.graceUntil)
        prefs.putString(K_IMPACT, if (s.impactWatch) "1" else "0")
        prefs.putString(K_CAUSE, s.cause.name)
        _state.value = s
        return s
    }

    private val _start = MutableStateFlow(CheckInPoint.decode(prefs.getString(K_START, "")))
    /** 시작할 때 잡은 출발 위치. 아직 못 잡았거나 위치를 쓸 수 없으면 null. */
    val startPoint: StateFlow<CheckInPoint?> = _start
    private val _end = MutableStateFlow(CheckInPoint.decode(prefs.getString(K_END, "")))
    /** 귀환 시각이 지난 뒤 잡은 위치. 출발 위치와 비교해 거리를 보여 준다. */
    val endPoint: StateFlow<CheckInPoint?> = _end

    @Synchronized
    fun setPoint(target: CheckInGeo.Target, p: CheckInPoint?) {
        val (flow, key) = if (target == CheckInGeo.Target.START) _start to K_START else _end to K_END
        prefs.putString(key, p?.encode().orEmpty())
        flow.value = p
    }

    fun arm(minutes: Int, impactWatch: Boolean): CheckInState {
        // 새로 시작하면 지난번 위치 기록은 버린다. 출발 위치는 서비스가 곧 잡는다.
        setPoint(CheckInGeo.Target.START, null)
        setPoint(CheckInGeo.Target.END, null)
        return set(CheckInLogic.arm(clock(), minutes, impactWatch))
    }
    fun confirm() = set(CheckInState())
    fun extend(minutes: Int): CheckInState {
        // 귀환 시각을 다시 잡으면 만료 위치도 그때 새로 잡는다.
        if (_state.value.phase != CheckInPhase.OFF) setPoint(CheckInGeo.Target.END, null)
        return set(CheckInLogic.extend(_state.value, clock(), minutes))
    }
    fun tick() = set(CheckInLogic.tick(_state.value, clock()))
    fun impact() = set(CheckInLogic.impact(_state.value, clock()))

    /** 마지막으로 쓴 설정(다음에 같은 값으로 시작하기 쉽게). */
    var lastMinutes: Int
        get() = prefs.getLong(K_LAST_MIN, 180L).toInt()
        set(v) = prefs.putLong(K_LAST_MIN, v.toLong())

    /** 우리가 SOS 비콘을 켰는지. 해제할 때 우리가 켠 것만 끈다. */
    var startedBeacon: Boolean
        get() = prefs.getString(K_BEACON, "0") == "1"
        set(v) = prefs.putString(K_BEACON, if (v) "1" else "0")

    private companion object {
        const val K_PHASE = "ci_phase"
        const val K_DUE = "ci_due"
        const val K_GRACE = "ci_grace"
        const val K_IMPACT = "ci_impact"
        const val K_CAUSE = "ci_cause"
        const val K_LAST_MIN = "ci_last_min"
        const val K_BEACON = "ci_beacon"
        const val K_START = "ci_start_point"
        const val K_END = "ci_end_point"
    }
}
