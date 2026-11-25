package com.magicconch.survival.tools

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** Pure DSP, generated once and looped by AudioTrack; no audio-thread allocation or timers. */
internal object SirenPcm {
    const val SAMPLE_RATE = 48_000
    const val ON_FRAMES = SAMPLE_RATE * 350 / 1000
    const val FRAMES = SAMPLE_RATE * 450 / 1000
    private const val OVERSAMPLE = 4
    private const val DSP_RATE = SAMPLE_RATE * OVERSAMPLE
    private val ceiling = 10.0.pow(-0.01 / 20.0)

    fun generate(): ShortArray {
        // Fourth-order Butterworth HPF: 24 dB/oct, not a brickwall.
        val highPass = listOf(
            Biquad.pass(1200.0, 0.5411961, high = true),
            Biquad.pass(1200.0, 1.3065630, high = true),
        )
        val eq = Biquad.peak(3000.0, 1.4, 6.0)
        // Clipping creates NEW harmonics. Filter at the oversampled rate before decimation.
        val lowPass = (0 until 4).map { k ->
            Biquad.pass(10_000.0, 1.0 / (2.0 * cos((2 * k + 1) * PI / 16)), high = false)
        }
        val pulse = DoubleArray(ON_FRAMES)
        var mainPhase = 0.0
        var subPhase = 0.0
        val gain = 10.0.pow(12.0 / 20.0)
        for (i in 0 until ON_FRAMES * OVERSAMPLE) {
            val progress = i.toDouble() / (ON_FRAMES * OVERSAMPLE - 1)
            val mainHz = 2600.0 * (3300.0 / 2600.0).pow(progress)
            // Preserve the 2850:3180 voice ratio while both voices sweep.
            val subHz = mainHz * 3180.0 / 2850.0
            var square = 0.0
            var saw = 0.0
            // Additive band limitation gives an explicit 12 kHz source cutoff.
            for (h in 1..4) {
                if (h % 2 == 1 && h * mainHz < 12_000.0) square += 4.0 / (PI * h) * sin(h * mainPhase)
                if (h * subHz < 12_000.0) saw -= 2.0 / (PI * h) * sin(h * subPhase)
            }
            mainPhase = (mainPhase + 2 * PI * mainHz / DSP_RATE) % (2 * PI)
            subPhase = (subPhase + 2 * PI * subHz / DSP_RATE) % (2 * PI)
            var sample = (square + saw) * 0.5
            for (filter in highPass) sample = filter.process(sample)
            sample = (eq.process(sample) * gain).coerceIn(-ceiling, ceiling)
            for (filter in lowPass) sample = filter.process(sample)
            if (i % OVERSAMPLE == 0) pulse[i / OVERSAMPLE] = sample
        }
        // Post-filter overshoot must not clip again at the PCM conversion boundary.
        val scale = ceiling / maxOf(ceiling, pulse.maxOf { abs(it) })
        val fadeFrames = SAMPLE_RATE * 3 / 1000
        val stereo = ShortArray(FRAMES * 2)
        for (i in pulse.indices) {
            // Raised-cosine 3 ms edges prevent clicks, including at the loop seam.
            val edge = minOf(i, pulse.lastIndex - i).coerceAtMost(fadeFrames)
            val envelope = 0.5 - 0.5 * cos(PI * edge / fadeFrames)
            val pcm = (pulse[i] * scale * envelope * Short.MAX_VALUE).roundToInt().toShort()
            stereo[i * 2] = pcm
            stereo[i * 2 + 1] = pcm
        }
        // The final 100 ms remain exactly zero on both channels.
        return stereo
    }

    /** OS device thermal status, not a measurement of the speaker voice coil. */
    fun thermalGain(status: Int): Float = when {
        status >= 4 -> 0.25f // Android THERMAL_STATUS_CRITICAL
        status >= 3 -> 0.5f  // Android THERMAL_STATUS_SEVERE
        else -> 1f
    }

    private class Biquad(
        private val b0: Double, private val b1: Double, private val b2: Double,
        private val a1: Double, private val a2: Double,
    ) {
        private var z1 = 0.0
        private var z2 = 0.0

        fun process(x: Double): Double {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }

        companion object {
            fun pass(hz: Double, q: Double, high: Boolean): Biquad {
                val w = 2 * PI * hz / DSP_RATE
                val c = cos(w)
                val alpha = sin(w) / (2 * q)
                val b = if (high) (1 + c) / 2 else (1 - c) / 2
                return normalized(b, if (high) -2 * b else 2 * b, b, 1 + alpha, -2 * c, 1 - alpha)
            }

            fun peak(hz: Double, q: Double, db: Double): Biquad {
                val w = 2 * PI * hz / DSP_RATE
                val a = 10.0.pow(db / 40)
                val alpha = sin(w) / (2 * q)
                return normalized(1 + alpha * a, -2 * cos(w), 1 - alpha * a,
                    1 + alpha / a, -2 * cos(w), 1 - alpha / a)
            }

            private fun normalized(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) =
                Biquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        }
    }
}
