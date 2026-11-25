package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class PulseSignalTest {
    /** 실제 맥파처럼 뾰족하게 오르고 천천히 내리며 작은 두 번째 봉우리가 있는 모양. */
    private fun beat(phase: Double): Double {
        val p = phase - Math.floor(phase)
        return sin(2 * PI * p) + 0.45 * sin(4 * PI * p + 0.6) + 0.15 * sin(6 * PI * p + 1.1)
    }

    /** 카메라가 보는 밝기: 큰 바탕값 위의 작은 맥, 천천히 흐르는 노출, 프레임 잡음. */
    private fun luma(tSec: Double, bpm: Double, rnd: Random, noise: Double = 0.15, amp: Double = 1.0) =
        120 + 6 * sin(2 * PI * tSec / 17) + 0.05 * tSec + amp * beat(tSec * bpm / 60) + noise * rnd.nextGaussian()

    private fun run(bpm: Double, seconds: Double = 30.0, fps: Double = 30.0, jitter: Double = 0.2, noise: Double = 0.15, amp: Double = 1.0): PulseState {
        val rnd = Random(7)
        val engine = PulseEngine()
        var state = PulseState()
        var t = 0.0
        while (t < seconds && state.phase != PulsePhase.DONE) {
            state = engine.onFrame((t * 1e9).toLong(), luma(t, bpm, rnd, noise, amp), finger = true)
            t += (1 + jitter * (rnd.nextDouble() - 0.5)) / fps
        }
        return state
    }

    @Test
    fun measuresAcrossTheWholeRange() {
        for (bpm in listOf(45.0, 58.0, 72.0, 96.0, 121.0, 150.0, 185.0, 210.0)) {
            val s = run(bpm)
            assertEquals("phase at $bpm", PulsePhase.DONE, s.phase)
            assertTrue("$bpm measured as ${s.bpm}", abs(s.bpm!! - bpm) <= 2.0)
        }
    }

    @Test
    fun worksWhenTheCameraDeliversFewerFrames() {
        val s = run(77.0, fps = 24.0, jitter = 0.5)
        assertEquals(PulsePhase.DONE, s.phase)
        assertTrue("measured ${s.bpm}", abs(s.bpm!! - 77) <= 2)
    }

    @Test
    fun noiseWithoutPulseGivesNoResult() {
        val s = run(72.0, seconds = 40.0, noise = 0.5, amp = 0.0)
        assertEquals(PulsePhase.MEASURING, s.phase)
        assertTrue(s.weak)
        assertTrue("progress ${s.progress}", s.progress < 0.3f)
    }

    @Test
    fun liftingTheFingerStartsOver() {
        val rnd = Random(3)
        val engine = PulseEngine()
        var t = 0.0
        var state = PulseState()
        while (t < 10.0) {
            state = engine.onFrame((t * 1e9).toLong(), luma(t, 80.0, rnd), finger = true)
            t += 1 / 30.0
        }
        assertEquals(PulsePhase.MEASURING, state.phase)
        assertTrue(state.progress > 0f)
        assertNotNull(state.bpm)

        // 한두 프레임 빗나간 것으로는 다시 시작하지 않는다.
        val before = state
        repeat(3) {
            state = engine.onFrame((t * 1e9).toLong(), 40.0, finger = false)
            t += 1 / 30.0
        }
        assertTrue(state === before)
        state = engine.onFrame((t * 1e9).toLong(), luma(t, 80.0, rnd), finger = true)
        assertEquals(PulsePhase.MEASURING, state.phase)

        // 0.4초 넘게 안 보이면 뗀 것이다.
        repeat(15) {
            t += 1 / 30.0
            state = engine.onFrame((t * 1e9).toLong(), 40.0, finger = false)
        }
        assertEquals(PulsePhase.NO_FINGER, state.phase)
        assertNull(state.bpm)
        t += 1 / 30.0
        state = engine.onFrame((t * 1e9).toLong(), 120.0, finger = true)
        assertEquals(PulsePhase.SETTLING, state.phase)
        assertEquals(0f, state.progress)
    }

    @Test
    fun givesUpAfterTheTimeLimit() {
        val engine = PulseEngine()
        var state = PulseState()
        var t = 0.0
        while (t < 62.0) {
            state = engine.onFrame((t * 1e9).toLong(), 30.0, finger = false)
            t += 1 / 30.0
        }
        assertEquals(PulsePhase.FAILED, state.phase)
        // 끝난 뒤에는 다시 시작하기 전까지 그대로 둔다.
        assertEquals(PulsePhase.FAILED, engine.onFrame((t * 1e9).toLong(), 120.0, finger = true).phase)
        engine.reset()
        assertEquals(PulsePhase.SETTLING, engine.onFrame(((t + 1) * 1e9).toLong(), 120.0, finger = true).phase)
    }

    @Test
    fun picksTheBeatNotItsMultiples() {
        val x = DoubleArray(240) { beat(it / 30.0 * 60 / 60) + 0.6 * beat(it / 30.0 * 60 / 60 + 0.5) * 0.3 }
        val e = PulseMath.estimate(PulseMath.bandpass(x))
        assertNotNull(e)
        assertEquals(60.0, e!!.bpm, 1.5)
    }

    @Test
    fun fingerIsRedUnderTheFlash() {
        // 플래시가 비친 손가락: 밝은 붉은색, 그리고 플래시가 먼 기기의 어두운 붉은색.
        assertTrue(PulseMath.isFinger(74.0, 98.0, 218.0))
        assertTrue(PulseMath.isFinger(25.0, 120.0, 153.0))
        // 방 안 풍경(회색), 덮였지만 빛이 없는 검은 화면, 파란 하늘.
        assertFalse(PulseMath.isFinger(120.0, 128.0, 128.0))
        assertFalse(PulseMath.isFinger(4.0, 128.0, 130.0))
        assertFalse(PulseMath.isFinger(150.0, 160.0, 100.0))
    }

    @Test
    fun medianOfEvenAndOddCounts() {
        assertEquals(3.0, PulseMath.median(listOf(5.0, 1.0, 3.0)), 0.0)
        assertEquals(2.5, PulseMath.median(listOf(4.0, 1.0, 2.0, 3.0)), 0.0)
    }
}
