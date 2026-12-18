package com.magicconch.survival.power

import com.magicconch.survival.beacon.BatteryState
import com.magicconch.survival.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** 광고 간격. 길수록 전력을 덜 쓰지만 상대가 나를 찾는 데 오래 걸린다. */
enum class AdvRate { LOW_POWER, BALANCED, LOW_LATENCY }

/** BLE 송신 세기. 안드로이드 `TX_POWER_*` 에 대응한다. */
enum class TxPower { MEDIUM, HIGH }

/** 스캔 듀티. 안드로이드 `SCAN_MODE_*` 에 그대로 대응한다. */
enum class ScanRate { LOW_POWER, BALANCED, LOW_LATENCY }

/**
 * 절전 모드에서 바뀌는 값을 한곳에 모았다. 화면·서비스는 숫자를 직접 들고 있지 않고 여기서 받아 간다.
 * 안드로이드 클래스에 기대지 않는 순수 함수라 단위 테스트로 값을 고정해 둔다.
 */
object PowerPolicy {
    /** 자동 절전이 켜지는 배터리 잔량(%). 충전 중에는 켜지 않는다. */
    const val AUTO_THRESHOLD_PERCENT = 20

    /** 직접 켰거나, 자동 절전이 켜져 있고 배터리가 부족한(충전 중이 아닌) 상태. 잔량을 모르면(-1) 자동으로는 켜지 않는다. */
    fun isActive(manual: Boolean, auto: Boolean, percent: Int, charging: Boolean): Boolean =
        manual || (auto && !charging && percent in 0..AUTO_THRESHOLD_PERCENT)

    // ---------- 위치 ----------

    private const val SAVER_MIN_GPS_INTERVAL_MS = 10_000L

    /** 화면이 요청한 GPS 갱신 주기. 절전 중에는 10초보다 잦게 켜지 않는다. */
    fun locationIntervalMs(requestedMs: Long, saver: Boolean): Long =
        if (saver) maxOf(requestedMs, SAVER_MIN_GPS_INTERVAL_MS) else requestedMs

    /**
     * 홈 화면의 GPS 갱신 주기. 위치를 아직 못 잡았거나 오래됐으면 15초로 빨리 찾고,
     * 믿을 만한 위치가 있으면 1분(절전 중 1분 30초)으로 늦춘다. 홈은 가장 오래 켜 두는 화면이라 여기서 아끼는 양이 크다.
     * 홈이 위치를 '오래됨'으로 보는 2분보다는 짧게 둔다.
     */
    fun homeGpsIntervalMs(freshFix: Boolean, saver: Boolean): Long = when {
        !freshFix -> 15_000L
        saver -> 90_000L
        else -> 60_000L
    }

    fun trackIntervalMs(saver: Boolean): Long = if (saver) 15_000L else 5_000L

    /** 경로 기록에 새 점을 찍는 최소 이동 거리(m). */
    fun trackMinDistanceM(saver: Boolean): Double = if (saver) 25.0 else 8.0

    // ---------- BLE 공통 ----------

    /** BLE 송신 세기. 평소에는 모두 [TxPower.HIGH], 절전 중에는 SOS(구조 요청과 그에 딸린 신호)만 HIGH 이고 나머지는 MEDIUM. */
    fun txPower(sos: Boolean, saver: Boolean): TxPower =
        if (saver && !sos) TxPower.MEDIUM else TxPower.HIGH

    /**
     * BLE 스캔 결과를 모아서 받는 지연(ms). 결과를 하나씩 받으면 광고 하나마다 CPU 가 깨어난다.
     * 신호 변화를 바로 봐야 하는 동안([live], 찾기·레이더·연결 중)은 묶지 않고, 그 밖에는 평소 5초, 절전 중 15초씩 모은다.
     */
    fun bleReportDelayMs(live: Boolean, saver: Boolean): Long = when {
        live -> 0L
        saver -> 15_000L
        else -> 5_000L
    }

    // ---------- 비콘 ----------

    /**
     * 비콘 알람이 깨어나는 주기. 위치 측정 주기(분 단위)보다 훨씬 짧을 필요가 없다.
     * 안전 신호([safe])는 급하지 않아 절전이 아니어도 2분마다 깨운다.
     */
    fun beaconTickMs(saver: Boolean, safe: Boolean = false): Long = if (saver || safe) 120_000L else 60_000L

    /** SOS 와 함께 보내는 의료 카드 조각을 바꿔 내보내는 간격. */
    fun medicalRotateMs(saver: Boolean): Long = if (saver) 4_000L else 2_500L

    /** 위치가 거의 그대로여도 광고를 새로 만드는 주기(위치 나이·배터리 값 갱신). 안전 신호는 2분. */
    fun beaconRefreshMs(saver: Boolean, safe: Boolean = false): Long = when {
        safe -> 120_000L
        saver -> 60_000L
        else -> 30_000L
    }

    /**
     * 기본은 SOS 와 일반 비콘 모두 [AdvRate.BALANCED], 절전 중에는 둘 다 광고 간격을 가장 길게 둔다([AdvRate.LOW_POWER]).
     * [sos] 는 지금 값에 영향이 없지만, 종류별로 다시 나눌 때를 위해 호출부와의 시그니처를 유지한다.
     */
    @Suppress("UNUSED_PARAMETER")
    fun beaconAdvRate(sos: Boolean, saver: Boolean): AdvRate =
        if (saver) AdvRate.LOW_POWER else AdvRate.BALANCED

    /**
     * 비콘 수신 스캔. 찾기 화면처럼 신호 변화를 바로 봐야 하는 동안([highRate])과 레이더는 절전 중에도 유지하고,
     * 화면을 보고 있을 뿐인 경우([uiVisible])만 절전 중에 낮춘다.
     */
    fun beaconScanRate(highRate: Boolean, radar: Boolean, uiVisible: Boolean, saver: Boolean): ScanRate = when {
        highRate -> ScanRate.LOW_LATENCY
        radar -> ScanRate.BALANCED
        uiVisible && !saver -> ScanRate.BALANCED
        else -> ScanRate.LOW_POWER
    }

    // ---------- 메시 ----------

    fun meshKeepaliveMs(saver: Boolean): Long = if (saver) 25_000L else 15_000L

    /**
     * 연결된 상대의 신호 세기(RSSI)를 읽는 주기. 이 값으로 Coded PHY 전환을 정한다.
     * 메신저 화면을 보고 있을 때([uiVisible])만 5초, 그 밖에는 20초로 늦춰 무선을 덜 깨운다.
     */
    fun meshRssiPollMs(uiVisible: Boolean): Long = if (uiVisible) 5_000L else 20_000L

    /**
     * 연결이 끊겼다고 보는 침묵 시간. 상대가 절전이면 25초마다 신호를 보내므로, 절전이 아닌 기기도 40초 안에는 반드시 듣는다.
     * 내가 절전일 때는 상대가 15초 간격이어도 되지만, 둘 다 절전인 경우를 위해 간격의 3배로 둔다.
     */
    fun meshLinkSilenceMs(saver: Boolean): Long = if (saver) 75_000L else 40_000L

    // ---------- 무전기 ----------

    /** 무전기(BLE) 광고 간격(0.625ms 단위). 음성은 연결 뒤 GATT 로 오가므로, 절전 중에는 찾는 시간이 1초까지 늘어도 통화 품질에는 영향이 없다. */
    fun walkieAdvIntervalUnits(saver: Boolean): Int = if (saver) 1600 else 640

    /** 중심 기기가 주변 기기를 찾으려고 스캔을 켜 두는 시간(ms). */
    fun walkieHubScanOnMs(saver: Boolean): Long = if (saver) 20_000L else 30_000L

    /** 중심 기기가 스캔을 쉬는 시간(ms). 절전 중에는 새로 들어오는 사람을 늦게 알아채는 대신 무선을 오래 쉰다. */
    fun walkieHubScanOffMs(saver: Boolean): Long = if (saver) 160_000L else 90_000L

    // ---------- AI ----------

    private const val SAVER_MAX_OUTPUT_TOKENS = 600

    /** 절전 중에는 답변 길이를 제한한다. 토큰 수가 곧 추론 시간(전력)이다. */
    fun maxOutputTokens(pref: Int, saver: Boolean): Int = if (saver) minOf(pref, SAVER_MAX_OUTPUT_TOKENS) else pref

    /** 생각하기(추론) 모드는 토큰을 몇 배로 쓰므로 절전 중에는 끈다. */
    fun thinking(pref: Boolean, saver: Boolean): Boolean = pref && !saver

    /**
     * 질문 한 번에 붙이는 근거 문서 수. 응급 카드가 뜬 질문은 절전 중에도 줄이지 않는다.
     * 입력이 길면 추론 전에 처리해야 할 토큰이 늘기 때문에 일상 질문만 줄인다. 실제로 들어가는 양은 [com.magicconch.survival.llm.PromptPlanner] 가 정한다.
     */
    fun ragCount(saver: Boolean, emergency: Boolean, contextTokens: Int = 4096): Int = when {
        saver && !emergency -> 2
        contextTokens >= 16384 -> 6
        contextTokens >= 8192 -> 4
        else -> 3
    }

    /** 질문 한 번에 붙이는 일지 건수. 일지는 근거 문서와 같은 입력 예산을 나눠 쓰므로 절전 중에는 줄인다. */
    fun diaryEntries(saver: Boolean, contextTokens: Int = 4096): Int = when {
        saver -> 2
        contextTokens >= 8192 -> 5
        else -> 3
    }

    /** 붙이는 일지 전체의 글자 수 상한. */
    fun diaryChars(saver: Boolean, contextTokens: Int = 4096): Int = when {
        saver -> 500
        contextTokens >= 8192 -> 2000
        else -> 1000
    }

    /** 이전 대화를 몇 턴까지 다시 보낼지. 실제 턴 수는 남은 토큰으로 정해지고, 이 값은 처리 시간을 위한 상한이다. */
    fun historyTurns(contextTokens: Int, saver: Boolean): Int {
        val turns = (contextTokens / 1024).coerceIn(4, 32)
        return if (saver) (turns / 2).coerceAtLeast(2) else turns
    }

    /** 이전 답변을 시드로 다시 보낼 때 줄이는 글자 수. */
    fun historyAnswerChars(contextTokens: Int, saver: Boolean): Int {
        val chars = when {
            contextTokens >= 16384 -> 1200
            contextTokens >= 8192 -> 800
            else -> 500
        }
        return if (saver) chars * 3 / 5 else chars
    }

    /** 답변이 흘러나오는 동안 화면을 다시 그리는 간격. 길수록 CPU·GPU 를 덜 깨운다. */
    fun streamUpdateMs(saver: Boolean): Long = if (saver) 300L else 80L

    // ---------- 지도 ----------

    /** 지도를 움직이는 동안 1초에 그리는 횟수의 상한. 절전 중에는 절반이다. 멈춰 있을 때는 어차피 다시 그리지 않는다. */
    fun mapMaxFps(saver: Boolean): Int = if (saver) MAP_FPS / 2 else MAP_FPS
    private const val MAP_FPS = 60

    /** 보이는 배율보다 몇 단계 낮은 타일을 미리 읽어 둘지. 0 이면 보이는 타일만 읽는다(라이브러리 기본은 4). */
    fun mapPrefetchZoomDelta(saver: Boolean): Int = if (saver) 0 else 4

    // ---------- 게임 ----------

    /** 컴퓨터 상대가 앞서 읽는 수. 절전 중에는 한 수 줄이되 최소 1은 둔다. 깊이가 곧 계산 시간이다. */
    fun gameAiDepth(depth: Int, saver: Boolean): Int = if (saver) maxOf(1, depth - 1) else depth

    /** 컴퓨터 상대가 한 번에 따져 볼 수 있는 국면 수의 상한. */
    fun gameAiNodes(saver: Boolean): Int = if (saver) 40_000 else 150_000
}

/**
 * 절전 모드의 현재 상태. 직접 켠 것과 배터리 부족으로 자동 켜진 것을 합쳐 [active] 로 내보낸다.
 * 값이 바뀌면 흐름으로 알리므로, 오래 사는 서비스와 관리자 객체도 그 흐름을 받아 설정을 다시 적용할 수 있다.
 */
class PowerSaver(private val prefs: Prefs, battery: StateFlow<BatteryState>, scope: CoroutineScope) {
    private val _manual = MutableStateFlow(prefs.powerSaver)
    private val _auto = MutableStateFlow(prefs.autoPowerSaver)

    /** 사용자가 직접 켠 상태. */
    val manual: StateFlow<Boolean> = _manual

    /** 배터리가 부족하면 자동으로 켜는 설정. */
    val auto: StateFlow<Boolean> = _auto

    private val _blackTheme = MutableStateFlow(prefs.blackTheme)

    /** 완전 검정 화면을 직접 켠 상태. 절전이 적용되는 동안에는 이 값과 상관없이 검정 화면을 쓴다. */
    val blackTheme: StateFlow<Boolean> = _blackTheme

    private val targetKey = "battery_time_target"
    private val target = MutableStateFlow(BatteryTarget.decode(prefs.getString(targetKey), System.currentTimeMillis()))
    private val clock = MutableStateFlow(System.currentTimeMillis())
    internal val budget = combine(target, battery, clock) { goal, state, time ->
        goal?.budget(time, state)
    }.stateIn(scope, SharingStarted.Eagerly, target.value?.budget(clock.value, battery.value))

    init {
        scope.launch {
            target.collectLatest { goal ->
                if (goal == null) return@collectLatest
                while (true) {
                    val now = System.currentTimeMillis()
                    clock.value = now
                    val left = goal.until - now
                    if (left !in 1..(goal.hours * BatteryTarget.HOUR_MS)) break
                    delay(minOf(left, 60_000L))
                }
                if (target.compareAndSet(goal, null)) prefs.putString(targetKey, "")
            }
        }
    }

    internal fun setTarget(hours: Int?) {
        require(hours == null || hours in BatteryTarget.choices)
        if (target.value?.hours == hours) return
        val now = System.currentTimeMillis()
        val next = hours?.let { BatteryTarget(it, now + it * BatteryTarget.HOUR_MS) }
        prefs.putString(targetKey, next?.encode().orEmpty())
        clock.value = now
        target.value = next
    }

    /** Manual, low-battery and time-target requests are independent. */
    val active: StateFlow<Boolean> = combine(_manual, _auto, battery, budget) { m, a, b, goal ->
        PowerPolicy.isActive(m, a, b.percent, b.charging) || goal?.save == true
    }.stateIn(
        scope, SharingStarted.Eagerly,
        PowerPolicy.isActive(_manual.value, _auto.value, battery.value.percent, battery.value.charging) || budget.value?.save == true,
    )

    val isActive: Boolean get() = active.value

    /** 직접 켜지 않았는데 배터리 때문에 켜진 상태. */
    val autoTriggered: Boolean get() = active.value && !_manual.value

    fun setManual(on: Boolean) {
        prefs.powerSaver = on
        _manual.value = on
    }

    fun setBlackTheme(on: Boolean) {
        prefs.blackTheme = on
        _blackTheme.value = on
    }

    fun setAuto(on: Boolean) {
        prefs.autoPowerSaver = on
        _auto.value = on
    }
}
