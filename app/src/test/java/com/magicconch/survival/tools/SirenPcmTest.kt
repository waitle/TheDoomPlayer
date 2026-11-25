package com.magicconch.survival.tools

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SirenPcmTest {
    private val pcm = SirenPcm.generate()

    @Test fun pulseHasExactSilenceAndIdenticalChannels() {
        assertEquals(43_200, pcm.size) // 450 ms, 48 kHz, stereo
        for (frame in 0 until SirenPcm.FRAMES) assertEquals(pcm[frame * 2], pcm[frame * 2 + 1])
        assertTrue(pcm.drop(SirenPcm.ON_FRAMES * 2).all { it == 0.toShort() })
        assertEquals(0, pcm.first().toInt())
        assertEquals(0, pcm[(SirenPcm.ON_FRAMES - 1) * 2].toInt())
        assertTrue(abs(pcm[2].toInt()) < 20)
        assertTrue(abs(pcm[(SirenPcm.ON_FRAMES - 2) * 2].toInt()) < 20)
    }

    @Test fun outputIsBoundedAndHasSubstantialAverageEnergy() {
        val on = (480 until SirenPcm.ON_FRAMES - 480).map { pcm[it * 2] / 32767.0 }
        val peak = pcm.maxOf { abs(it.toInt()) } / 32767.0
        val rms = sqrt(on.sumOf { it * it } / on.size)
        assertTrue("peak=$peak", peak <= 10.0.pow(-0.01 / 20) + 1.0 / 32767)
        assertTrue("rms=$rms", rms > 0.35)
        assertTrue("crest=${20 * log10(peak / rms)}", 20 * log10(peak / rms) < 9)
        assertTrue("DC offset", abs(on.average()) < 0.01)
    }

    @Test fun energySweepsUpAndOutOfBandEnergyIsAttenuated() {
        val earlyPeak = (2500..3800 step 25).maxBy { power(600, 2048, it) }
        val latePeak = (2500..3800 step 25).maxBy { power(13_000, 2048, it) }
        assertTrue("early=$earlyPeak late=$latePeak", latePeak > earlyPeak + 250)
        val signal = (2500..6000 step 100).sumOf { power(4000, 8192, it) }
        val low = (100..1100 step 100).sumOf { power(4000, 8192, it) }
        val high = (12_000..23_000 step 100).sumOf { power(4000, 8192, it) }
        assertTrue("low/signal=${low / signal}", low < signal * 0.02)
        assertTrue("high/signal=${high / signal}", high < signal * 0.02)
    }

    @Test fun deviceThermalFeedbackReducesRatherThanBoostsOutput() {
        assertEquals(1f, SirenPcm.thermalGain(0))
        assertEquals(1f, SirenPcm.thermalGain(2))
        assertEquals(0.5f, SirenPcm.thermalGain(3))
        assertEquals(0.25f, SirenPcm.thermalGain(4))
        assertEquals(0.25f, SirenPcm.thermalGain(6))
    }

    // Hann-windowed Goertzel analysis is independent of the oscillator/filter implementation.
    private fun power(start: Int, count: Int, hz: Int): Double {
        val coefficient = 2 * cos(2 * PI * hz / SirenPcm.SAMPLE_RATE)
        var previous = 0.0
        var older = 0.0
        repeat(count) { i ->
            val window = 0.5 - 0.5 * cos(2 * PI * i / (count - 1))
            val value = pcm[(start + i) * 2] / 32767.0 * window + coefficient * previous - older
            older = previous
            previous = value
        }
        return previous * previous + older * older - coefficient * previous * older
    }
}
