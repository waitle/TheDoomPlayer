package com.magicconch.survival.location

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow

/** 기압을 높이로 바꾼다. 해면 기압을 모르므로 절대 고도가 아니라 두 값의 차이만 쓴다. */
object BaroAlt {
    /** 표준 대기에서 기압 [p](hPa)에 해당하는 높이(m). */
    fun of(p: Float): Double = 44330.0 * (1.0 - (p / 1013.25).pow(1.0 / 5.255))

    /** 지상에서 나올 수 있는 기압인지. 센서가 아직 값을 못 냈을 때의 0 을 걸러 낸다. */
    fun valid(p: Float): Boolean = p in 300f..1100f
}

enum class VerticalMove { LEVEL, UP, DOWN }

/**
 * 지금의 오르내림. [rate] 는 위쪽이 양수인 수직 속도(m/s), [rel] 은 기준에서 잰 높이(m)다.
 * [grounded] 면 기준이 지면(지상 +, 지하 −)이고, 아니면 아직 지면을 못 잡아 기록을 시작한 자리가 기준이다.
 */
data class VerticalState(
    val move: VerticalMove,
    val rate: Float,
    val rel: Float,
    val grounded: Boolean,
    val pressure: Float,
)

/**
 * 경로를 기록하는 동안 기압으로 오르내림과 지면 기준 높이를 추정한다.
 *
 * 1. 기압이 [WINDOW_MS] 안에 [STEP_M] 이상, [MIN_RATE_MPS] 보다 빠르게 바뀌면 오르내린 것으로 본다.
 *    날씨는 그보다 훨씬 느리게 변하므로(태풍 때도 시간당 40 m 어치) 느린 변화는 높이에 넣지 않는다.
 * 2. GPS 가 잘 잡힌 채 걸어서 옮겨 가는 동안의 기압 변화는 건물 층이 아니라 땅의 높낮이로 보고 높이에 넣지 않는다.
 * 3. 그렇게 [SNAP_RUN_M] 을 걸으면 지면에 있는 것으로 보고 높이를 0 으로 맞춘다. 옥상·육교처럼 높이 올라와 있을 때는
 *    [FAR_RUN_M] 을 걸어야 맞춘다.
 *
 * 시각은 모두 부팅 후 경과(ms)다.
 */
class GroundTracker {
    private class Sample(val ms: Long, val h: Double)

    private val window = ArrayDeque<Sample>()
    /** 높이가 [settledRel] 이던 때의 기압 높이. 느린 변화(날씨)를 따라간다. */
    private var settledH = Double.NaN
    /** [settledH] 를 그때의 값으로 못 박은 시각. 이보다 오래된 측정으로 되돌리지 않는다. */
    private var settledAtMs = Long.MIN_VALUE
    private var settledRel = 0.0
    private var climbing = false
    private var grounded = false
    private var terrainUntil = Long.MIN_VALUE
    private var run = 0.0
    private var lastGood: Triple<Double, Double, Long>? = null

    @Volatile var state: VerticalState? = null
        private set

    @Synchronized
    fun reset() {
        window.clear()
        settledH = Double.NaN
        settledAtMs = Long.MIN_VALUE
        settledRel = 0.0
        climbing = false
        grounded = false
        terrainUntil = Long.MIN_VALUE
        run = 0.0
        lastGood = null
        state = null
    }

    /** 기록이 끊겼다 이어질 때, 마지막으로 적어 둔 지면 기준 높이에서 다시 시작한다. */
    @Synchronized
    fun seed(rel: Float) {
        reset()
        settledRel = rel.toDouble()
        grounded = true
    }

    /** 사용자가 지금 서 있는 곳이 지면이라고 알려 줬다. */
    @Synchronized
    fun setGroundHere() {
        window.lastOrNull()?.let { settledH = it.h; settledAtMs = it.ms }
        settledRel = 0.0
        climbing = false
        grounded = true
        run = 0.0
        state = state?.copy(rel = 0f, grounded = true)
    }

    /** 기압 [p](hPa)을 새로 쟀다. 바뀐 상태를 돌려준다. */
    @Synchronized
    fun onPressure(ms: Long, p: Float): VerticalState? {
        if (!BaroAlt.valid(p)) return state
        val h = BaroAlt.of(p)
        val last = window.lastOrNull()
        if (last == null) {
            if (settledH.isNaN()) settledH = h
            window.addLast(Sample(ms, h))
            return publish(VerticalMove.LEVEL, 0.0, p)
        }
        if (ms - last.ms < MIN_STEP_MS) return state
        // 비교할 값은 창 안에서 가장 오래된 것. 그사이 측정이 끊겼다면 바로 앞의 것.
        while (window.size > 1 && ms - window.first().ms > WINDOW_MS) window.removeFirst()
        val ref = window.first()
        val dh = h - ref.h
        // 멈춘 것은 창이 다 지나가기 전에 알아챈다. 몇 초 전 값과 견줘 더 안 바뀌면 멈춘 것이다.
        val recent = window.lastOrNull { ms - it.ms >= RECENT_MS } ?: ref
        val rate = (h - recent.h) / ((ms - recent.ms) / 1000.0)
        val shifting = abs(dh) >= STEP_M && abs(dh) / ((ms - ref.ms) / 1000.0) >= MIN_RATE_MPS && (recent === ref || abs(h - recent.h) >= RECENT_STEP_M)
        when {
            ms <= terrainUntil -> {
                if (climbing) settledRel += h - settledH
                settledH = h
                settledAtMs = ms
                climbing = false
            }
            shifting -> {
                climbing = true
                run = 0.0
            }
            climbing -> {
                // 멈췄다. 지금까지 오르내린 만큼을 확정한다.
                settledRel += h - settledH
                settledH = h
                settledAtMs = ms
                climbing = false
                window.clear()
            }
            // 느린 변화는 날씨로 보고 따라간다. 창만큼 뒤처져 따라가야 막 시작한 오르내림의 첫머리를 잃지 않는다.
            // 지형·지면 맞춤으로 이미 반영한 구간까지 거슬러 가지는 않는다.
            else -> if (ref.ms >= settledAtMs) settledH = ref.h
        }
        window.addLast(Sample(ms, h))
        return publish(if (!shifting) VerticalMove.LEVEL else if (dh > 0) VerticalMove.UP else VerticalMove.DOWN, rate, p)
    }

    /** GPS 위치가 갱신됐다. [intervalMs] 는 다음 위치가 올 때까지의 주기. */
    @Synchronized
    fun onFix(ms: Long, f: Fix, intervalMs: Long) {
        val prev = lastGood
        if (f.provider != "gps" || f.accuracy < 0f || f.accuracy > TERRAIN_ACC_M) {
            lastGood = null
            run = 0.0
            return
        }
        lastGood = Triple(f.lat, f.lon, ms)
        val dt = if (prev != null) (ms - prev.third) / 1000.0 else 0.0
        val dist = if (prev != null) Geo.distance(prev.first, prev.second, f.lat, f.lon) else 0.0
        // 수신기가 속도를 안 주면 옮겨 간 거리로 잰다. 오차 범위 안의 흔들림은 이동으로 치지 않는다.
        val speed = if (f.speed > 0f) f.speed.toDouble() else if (dt > 0.0 && dist >= f.accuracy) dist / dt else 0.0
        if (speed < WALK_MPS) return
        terrainUntil = ms + max(TERRAIN_HOLD_MS, intervalMs * 5 / 2)
        if (prev == null || dt > RUN_GAP_S || f.accuracy > SNAP_ACC_M) return
        run += dist
        val near = !grounded || abs(settledRel) < NEAR_GROUND_M
        if (run >= (if (near) SNAP_RUN_M else FAR_RUN_M) && (!grounded || settledRel != 0.0 || climbing)) {
            window.lastOrNull()?.let { settledH = it.h; settledAtMs = it.ms }
            settledRel = 0.0
            climbing = false
            grounded = true
            state = state?.copy(rel = 0f, grounded = true)
        }
    }

    private fun publish(move: VerticalMove, rate: Double, p: Float): VerticalState {
        val rel = if (climbing) settledRel + (window.last().h - settledH) else settledRel
        return VerticalState(move, rate.toFloat(), rel.toFloat(), grounded, p).also { state = it }
    }

    companion object {
        const val WINDOW_MS = 15_000L
        const val MIN_STEP_MS = 1_000L
        /** 창 안에서 이만큼 바뀌어야 오르내림으로 본다. 0.1 hPa 쯤으로, 다듬은 센서 값의 흔들림보다 크다. */
        const val STEP_M = 0.8
        /** 이보다 느린 변화는 날씨일 수 있다(시간당 약 8 hPa). */
        const val MIN_RATE_MPS = 0.02
        /** 최근 이 시간 동안 [RECENT_STEP_M] 도 안 바뀌었으면 멈춘 것으로 본다. */
        const val RECENT_MS = 4_000L
        const val RECENT_STEP_M = 0.3
        const val TERRAIN_ACC_M = 20f
        const val SNAP_ACC_M = 12f
        const val WALK_MPS = 0.5
        const val TERRAIN_HOLD_MS = 12_000L
        const val RUN_GAP_S = 60.0
        const val SNAP_RUN_M = 20.0
        const val FAR_RUN_M = 150.0
        const val NEAR_GROUND_M = 6.0
    }
}

/**
 * 기록한 경로의 오르내림 요약. [ascent]·[descent] 는 누적 오르막·내리막(m), [lowest]·[highest] 는 지면 기준 높이의 범위,
 * [heights] 는 첫 점을 0 으로 둔 높이 변화(그래프용)다.
 */
data class VerticalProfile(
    val ascent: Double,
    val descent: Double,
    val lowest: Float?,
    val highest: Float?,
    val heights: List<Float>,
)

object VerticalStats {
    /** 이만큼 넘게 바뀌어야 오르막·내리막에 더한다. 제자리 흔들림이 쌓이지 않게 한다. */
    private const val HYSTERESIS_M = 2.0

    /** 기압을 함께 적은 점이 둘 이상 있어야 낸다. 없으면 null. */
    fun of(pts: List<TrackPoint>): VerticalProfile? {
        val hs = pts.mapNotNull { p -> p.pressure?.takeIf(BaroAlt::valid)?.let(BaroAlt::of) }
        if (hs.size < 2) return null
        var anchor = hs.first()
        var up = 0.0
        var down = 0.0
        for (h in hs) {
            val d = h - anchor
            if (d >= HYSTERESIS_M) { up += d; anchor = h } else if (d <= -HYSTERESIS_M) { down -= d; anchor = h }
        }
        val above = pts.mapNotNull { it.above }
        return VerticalProfile(up, down, above.minOrNull(), above.maxOrNull(), hs.map { (it - hs.first()).toFloat() })
    }
}
