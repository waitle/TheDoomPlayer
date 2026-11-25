package com.magicconch.survival.tools

import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 손가락 끝으로 렌즈와 플래시를 덮으면 심장이 뛸 때마다 손끝의 피 양이 달라져 화면 밝기가 아주 조금 오르내린다.
 * 그 밝기 변화에서 심박수를 구하는 계산만 모았다. 안드로이드에 기대지 않아 단위 테스트로 확인한다.
 */
internal object PulseMath {
    /** 프레임 간격이 고르지 않으므로 이 빈도의 고른 간격으로 다시 뽑아 계산한다. */
    const val FS = 30.0
    const val MIN_BPM = 40.0
    const val MAX_BPM = 220.0

    /** 한 박자와 다음 박자가 이만큼 닮지 않으면 맥이 아니라 잡음이나 손 움직임으로 본다. */
    const val MIN_QUALITY = 0.6

    /**
     * 프레임 평균 색(YCbCr)이 플래시 빛이 비친 손가락인지. 살을 지난 빛은 붉은색만 남는다.
     * 플래시가 렌즈에서 먼 기기는 어둡게 찍히므로 밝기는 "검지 않다" 정도만 본다.
     */
    fun isFinger(y: Double, cb: Double, cr: Double): Boolean = y >= 20.0 && cr >= 145.0 && cb <= 125.0

    /**
     * 느린 흐름(노출 변화, 누르는 힘)을 1초 이동 평균으로 빼고, 프레임 잡음을 3칸 평균으로 눌러
     * 심박이 있을 수 있는 빠르기만 남긴다.
     */
    fun bandpass(x: DoubleArray, fs: Double = FS): DoubleArray {
        val n = x.size
        val prefix = DoubleArray(n + 1)
        for (i in 0 until n) prefix[i + 1] = prefix[i] + x[i]
        fun mean(from: Int, to: Int): Double {
            val a = from.coerceAtLeast(0)
            val b = to.coerceAtMost(n - 1)
            return (prefix[b + 1] - prefix[a]) / (b - a + 1)
        }
        val half = (fs / 2).roundToInt()
        val detrended = DoubleArray(n) { x[it] - mean(it - half, it + half) }
        for (i in 0 until n) prefix[i + 1] = prefix[i] + detrended[i]
        return DoubleArray(n) { mean(it - 1, it + 1) }
    }

    class Estimate(val bpm: Double, val quality: Double)

    /**
     * 신호를 한 박자만큼 밀어 자기 자신과 겹쳤을 때 가장 잘 맞는 간격을 찾는다. 봉우리를 하나하나 세는 것보다 잡음에 강하다.
     * 두 박자·세 박자 간격도 똑같이 잘 맞으므로, 충분히 잘 맞는 간격 가운데 가장 짧은 것을 고른다.
     * [x]는 [bandpass]를 거친 신호여야 한다. 맥을 찾지 못하면 null.
     */
    fun estimate(x: DoubleArray, fs: Double = FS): Estimate? {
        val lo = (fs * 60 / MAX_BPM).toInt()
        val hi = ceil(fs * 60 / MIN_BPM).toInt()
        // 가장 느린 맥도 두 박자는 들어 있어야 겹쳐 볼 수 있다.
        if (lo < 2 || x.size < hi * 2 + 2) return null
        val r = DoubleArray(hi + 2)
        for (lag in lo - 1..hi + 1) r[lag] = correlation(x, lag)
        var best = 0.0
        for (lag in lo..hi) if (r[lag] > r[lag - 1] && r[lag] >= r[lag + 1] && r[lag] > best) best = r[lag]
        if (best < MIN_QUALITY) return null
        val lag = (lo..hi).first { r[it] > r[it - 1] && r[it] >= r[it + 1] && r[it] >= best * 0.85 }
        // 한 칸 사이의 진짜 꼭대기를 포물선으로 짐작한다. 빠른 맥에서는 한 칸이 분당 10회쯤이라 이것 없이는 값이 거칠다.
        val curve = r[lag - 1] - 2 * r[lag] + r[lag + 1]
        val shift = if (curve < 0) ((r[lag - 1] - r[lag + 1]) / (2 * curve)).coerceIn(-0.5, 0.5) else 0.0
        return Estimate(60 * fs / (lag + shift), r[lag])
    }

    private fun correlation(x: DoubleArray, lag: Int): Double {
        var ab = 0.0
        var aa = 0.0
        var bb = 0.0
        for (i in 0 until x.size - lag) {
            val a = x[i]
            val b = x[i + lag]
            ab += a * b
            aa += a * a
            bb += b * b
        }
        val scale = sqrt(aa * bb)
        return if (scale > 1e-12) ab / scale else 0.0
    }

    fun median(values: List<Double>): Double {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2
    }
}

enum class PulsePhase {
    /** 렌즈가 덮이지 않았다. */
    NO_FINGER,

    /** 손가락을 막 올려 밝기와 노출이 자리를 잡는 중. */
    SETTLING,
    MEASURING,
    DONE,

    /** 시간 안에 재지 못했다. */
    FAILED,
}

/**
 * @param bpm 재는 동안은 지금까지의 짐작, 끝나면 결과. 아직 모르면 null.
 * @param weak 손가락은 있는데 맥이 또렷하지 않다.
 * @param wave 최근 몇 초의 맥파. 화면에 그리는 용도.
 */
class PulseState(
    val phase: PulsePhase = PulsePhase.NO_FINGER,
    val bpm: Int? = null,
    val weak: Boolean = false,
    val progress: Float = 0f,
    val wave: FloatArray = FloatArray(0),
)

/** 프레임마다 평균 밝기를 받아 심박수를 낸다. 한 스레드에서만 부른다. */
internal class PulseEngine {
    private val samples = DoubleArray(WINDOW)
    private var count = 0
    private var startNs = -1L
    private var fingerNs = -1L
    private var lastFingerNs = -1L
    private var prevNs = -1L
    private var prevValue = 0.0
    private var nextGridNs = 0.0
    private var sinceEstimate = 0
    private var weak = false
    private val good = ArrayList<Double>()
    private var state = PulseState()

    fun reset() {
        startNs = -1L
        state = PulseState()
        dropFinger()
    }

    private fun dropFinger() {
        fingerNs = -1L
        prevNs = -1L
        count = 0
        sinceEstimate = 0
        weak = false
        good.clear()
    }

    /** 맥이 약할 때 눌러 둔 값이 뒤늦게 섞이지 않게 손가락을 뗄 때마다 처음부터 다시 잰다. */
    fun onFrame(timeNs: Long, luma: Double, finger: Boolean): PulseState {
        if (state.phase == PulsePhase.DONE || state.phase == PulsePhase.FAILED) return state
        if (startNs < 0) startNs = timeNs
        if (timeNs - startNs > TIMEOUT_NS) {
            state = PulseState(PulsePhase.FAILED)
            return state
        }
        if (!finger) {
            // 손가락이 살짝 들리거나 색이 경계에 걸려 한두 프레임만 빗나간 것으로 처음부터 다시 재지 않는다. 그 프레임만 건너뛴다.
            if (fingerNs >= 0 && timeNs - lastFingerNs < GRACE_NS) return state
            dropFinger()
            state = PulseState(PulsePhase.NO_FINGER)
            return state
        }
        lastFingerNs = timeNs
        if (fingerNs < 0) fingerNs = timeNs
        if (timeNs - fingerNs < SETTLE_NS) {
            state = PulseState(PulsePhase.SETTLING)
            return state
        }
        // 프레임이 오래 끊기면 그 사이를 이어 붙일 수 없다. 모은 신호를 버리고 다시 모은다.
        if (prevNs >= 0 && timeNs - prevNs > GAP_NS) {
            prevNs = -1L
            count = 0
            sinceEstimate = 0
        }
        if (prevNs < 0) {
            nextGridNs = timeNs.toDouble()
        } else if (timeNs > prevNs) {
            while (nextGridNs <= timeNs) {
                val f = (nextGridNs - prevNs) / (timeNs - prevNs)
                push(prevValue + (luma - prevValue) * f)
                nextGridNs += STEP_NS
            }
        }
        prevNs = timeNs
        prevValue = luma
        return state
    }

    private fun push(value: Double) {
        if (count == WINDOW) {
            System.arraycopy(samples, 1, samples, 0, WINDOW - 1)
            count--
        }
        samples[count++] = value
        if (++sinceEstimate < ESTIMATE_EVERY) return
        sinceEstimate = 0
        val filtered = PulseMath.bandpass(samples.copyOf(count))
        if (count >= MIN_SAMPLES) {
            val e = PulseMath.estimate(filtered)
            weak = e == null
            if (e != null) good += e.bpm
        }
        val wave = FloatArray(minOf(count, WAVE_SAMPLES)) { filtered[count - minOf(count, WAVE_SAMPLES) + it].toFloat() }
        state = if (good.size >= NEEDED) {
            PulseState(PulsePhase.DONE, PulseMath.median(good).roundToInt(), progress = 1f, wave = wave)
        } else {
            PulseState(
                PulsePhase.MEASURING,
                bpm = if (good.isEmpty()) null else PulseMath.median(good.takeLast(5)).roundToInt(),
                weak = weak,
                progress = good.size.toFloat() / NEEDED,
                wave = wave,
            )
        }
    }

    companion object {
        /** 계산에 쓰는 가장 긴 구간(8초). 길수록 값이 고르지만 맥이 바뀌는 것을 늦게 따라간다. */
        const val WINDOW = 240

        /** 가장 느린 맥(분당 40회)도 세 박자쯤 들어오는 5초가 모여야 첫 값을 낸다. */
        const val MIN_SAMPLES = 150
        const val ESTIMATE_EVERY = 15

        /** 또렷한 값이 이만큼(0.5초마다 하나, 10초) 모이면 끝낸다. */
        const val NEEDED = 20
        const val WAVE_SAMPLES = 120
        const val SETTLE_NS = 2_000_000_000L
        const val GAP_NS = 500_000_000L

        /** 손가락이 안 보이는 프레임이 이만큼 이어져야 뗀 것으로 본다. [GAP_NS]보다 짧아야 건너뛴 사이를 이어 붙일 수 있다. */
        const val GRACE_NS = 400_000_000L

        /** 플래시가 손가락을 데우므로 재지 못해도 이 시간이 지나면 끈다. */
        const val TIMEOUT_NS = 60_000_000_000L
        const val STEP_NS = 1e9 / PulseMath.FS
    }
}
