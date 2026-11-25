package com.magicconch.survival.tools

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

enum class CompassQuality {
    GOOD,

    /** 융합 센서와 자기 센서가 어긋나 맞춰 가는 중. */
    CORRECTING,

    /** 자기 센서 보정이 안 됐다. 8자 동작이 필요하다. */
    LOW,

    /** 지구 자기장과 세기가 달라 근처 금속이나 자석의 영향을 받고 있다. */
    DISTURBED,
}

object CompassMath {
    private const val MIN_HORIZONTAL = 0.2

    /**
     * 기기가 향한 방위(도, 자북 기준). [r]은 기기 좌표를 동·북·위 좌표로 바꾸는 3x3 행렬(행 우선)이다.
     * 기기 위쪽(+Y)과 뒤쪽(-Z)을 더해 수평으로 투영하므로, 눕혔을 때부터 세웠을 때까지 값이 튀지 않는다.
     * +Y만 쓰면 세운 폰에서 수평 성분이 거의 없어 방위가 크게 흔들리고 뒤집힌다. 화면이 땅을 향하면 null이다.
     */
    fun heading(r: FloatArray): Float? {
        val east = (r[1] - r[2]).toDouble()
        val north = (r[4] - r[5]).toDouble()
        if (hypot(east, north) < MIN_HORIZONTAL) return null
        return normalize(Math.toDegrees(atan2(east, north)).toFloat())
    }

    fun normalize(deg: Float): Float = ((deg % 360f) + 360f) % 360f

    /** [from]에서 [to]로 가는 가장 짧은 각도(-180~180). */
    fun diff(to: Float, from: Float): Float {
        val d = normalize(to - from)
        return if (d > 180f) d - 360f else d
    }
}

/**
 * 방위 보정과 정확도 판정. 메인 스레드에서 쓴다.
 *
 * 움직임에 빠른 융합 센서(회전 벡터)를 화면에 쓰되, 자기 센서가 믿을 만할 때만 그 값 쪽으로 천천히 끌어온다.
 * 자기장이 비정상이면 보정을 멈춰 근처 자석이 바늘을 끌고 가지 못하게 한다.
 */
class CompassFilter {
    /** 현재 위치의 지구 자기장 세기(µT). 모르면 null이고 지구 전체 범위로 판단한다. */
    var expectedFieldUt: Float? = null

    var heading: Float? = null
        private set
    var quality = CompassQuality.GOOD
        private set

    private var fusedSin = 0f
    private var fusedCos = 0f
    private var hasFused = false
    private var fusedAccuracyDeg: Float? = null
    private var offset = 0f

    private var magSin = 0f
    private var magCos = 0f
    private var hasMag = false
    private var lastMagAt = 0L

    private var turnReference: Float? = null
    private var turnReferenceAt = 0L
    private var lastTurningAt: Long? = null

    private var pendingQuality = CompassQuality.GOOD
    private var pendingSince = 0L

    /** 융합 센서 방위. [accuracyDeg]는 센서가 알려 준 추정 오차이고 없으면 null이다. */
    fun onFused(deg: Float, accuracyDeg: Float?) {
        val rad = Math.toRadians(deg.toDouble())
        val s = sin(rad).toFloat()
        val c = cos(rad).toFloat()
        if (!hasFused) { fusedSin = s; fusedCos = c; hasFused = true }
        else { fusedSin += FUSED_ALPHA * (s - fusedSin); fusedCos += FUSED_ALPHA * (c - fusedCos) }
        fusedAccuracyDeg = accuracyDeg
        publish()
    }

    /**
     * 자기 센서와 중력으로 구한 방위. 화면이 땅을 향해 구할 수 없으면 [deg]가 null이다.
     * [accuracy]는 센서 상태 값(0 믿을 수 없음, 1 낮음, 2 보통, 3 높음), [nowMs]는 단조 증가하는 시각이다.
     */
    fun onMagnetic(deg: Float?, fieldUt: Float, accuracy: Int, nowMs: Long) {
        val dt = if (lastMagAt == 0L) 0f else ((nowMs - lastMagAt).coerceIn(0L, MAX_DT_MS)) / 1000f
        lastMagAt = nowMs
        val fieldOk = fieldUt in fieldRange()
        val accuracyOk = accuracy >= ACCURACY_MEDIUM
        var error = 0f
        if (deg != null) {
            val rad = Math.toRadians(deg.toDouble())
            val s = sin(rad).toFloat()
            val c = cos(rad).toFloat()
            if (!hasMag) { magSin = s; magCos = c; hasMag = true }
            else { val a = dt / (MAG_TAU_S + dt); magSin += a * (s - magSin); magCos += a * (c - magCos) }
            // 도는 동안에는 자기 센서 평균이 뒤처져 차이가 커 보인다. 그 차이를 오차로 삼으면 멀쩡한 방위가 밀린다.
            if (hasFused && fieldOk && accuracyOk && isSteady(nowMs)) {
                error = CompassMath.diff(magHeading(), fusedHeading() + offset)
                val tau = if (abs(error) > CORRECTING_DEG) FAST_TAU_S else SLOW_TAU_S
                offset += error * (dt / (tau + dt))
            }
        }
        updateQuality(
            when {
                !fieldOk -> CompassQuality.DISTURBED
                !accuracyOk || (fusedAccuracyDeg ?: 0f) > LOW_ACCURACY_DEG -> CompassQuality.LOW
                abs(error) > CORRECTING_DEG -> CompassQuality.CORRECTING
                else -> CompassQuality.GOOD
            },
            nowMs,
        )
        publish()
    }

    /** 손 떨림에 흔들리지 않도록 일정 시간 간격으로 회전 속도를 잰다. */
    private fun isSteady(nowMs: Long): Boolean {
        val fused = fusedHeading()
        val reference = turnReference
        if (reference == null) {
            turnReference = fused
            turnReferenceAt = nowMs
        } else if (nowMs - turnReferenceAt >= TURN_SAMPLE_MS) {
            val rate = abs(CompassMath.diff(fused, reference)) * 1000f / (nowMs - turnReferenceAt)
            if (rate > TURNING_DEG_PER_S) lastTurningAt = nowMs
            turnReference = fused
            turnReferenceAt = nowMs
        }
        return lastTurningAt?.let { nowMs - it >= STEADY_AFTER_TURN_MS } ?: true
    }

    private fun fieldRange(): ClosedFloatingPointRange<Float> =
        expectedFieldUt?.let { it * (1f - FIELD_TOLERANCE)..it * (1f + FIELD_TOLERANCE) } ?: EARTH_MIN_UT..EARTH_MAX_UT

    /** 잠깐 튀는 값으로 경고가 깜빡이지 않도록 같은 상태가 이어질 때만 바꾼다. */
    private fun updateQuality(raw: CompassQuality, nowMs: Long) {
        if (raw != pendingQuality) {
            pendingQuality = raw
            pendingSince = nowMs
        }
        if (raw != quality && nowMs - pendingSince >= QUALITY_HOLD_MS) quality = raw
    }

    private fun fusedHeading() = Math.toDegrees(atan2(fusedSin, fusedCos).toDouble()).toFloat()
    private fun magHeading() = Math.toDegrees(atan2(magSin, magCos).toDouble()).toFloat()

    private fun publish() {
        heading = when {
            hasFused -> CompassMath.normalize(fusedHeading() + offset)
            hasMag -> CompassMath.normalize(magHeading())
            else -> null
        }
    }

    private companion object {
        const val FUSED_ALPHA = 0.12f
        const val MAG_TAU_S = 0.5f
        const val FAST_TAU_S = 2f
        const val SLOW_TAU_S = 8f
        const val MAX_DT_MS = 500L
        const val ACCURACY_MEDIUM = 2
        const val CORRECTING_DEG = 20f
        const val LOW_ACCURACY_DEG = 30f
        const val FIELD_TOLERANCE = 0.35f
        const val EARTH_MIN_UT = 20f
        const val EARTH_MAX_UT = 70f
        const val QUALITY_HOLD_MS = 1_000L
        const val TURN_SAMPLE_MS = 200L
        const val TURNING_DEG_PER_S = 15f
        const val STEADY_AFTER_TURN_MS = 1_500L // 멈춘 뒤 자기 센서 평균이 따라올 시간
    }
}
