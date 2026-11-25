package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * 휴대폰 없이 처음부터 끝까지: 불빛이 문구를 깜빡이고, 흉내 낸 카메라가 30fps로 센서 잡음과 함께 찍고,
 * 엔진이 그것을 읽어 내야 한다. MorseLightCrypt의 ReceiverEngineTest를 옮긴 것에(암호화 확인은 이 앱에 없어 뺐다)
 * 카메라 프레임부터 읽는 확인을 더했다.
 * 원본: https://github.com/javimentallab/MorseLightCrypt, Copyright (c) 2026 javimentallab, MIT License.
 */
class ReceiverEngineTest {

    /** 보내는 쪽과 같은 패턴. 끝의 단어 간격은 뺀다. */
    private fun schedule(text: String) = morsePattern(text).dropLast(1)

    /** 불빛이 켜진 구간들 [시작, 끝) ms. 켜지는 데 [onLagMs]가 걸리는 전구는 그만큼 늦게 밝아진다. */
    private fun lightIntervals(text: String, unitMs: Long, startMs: Long, onLagMs: Long = 0): Pair<List<LongRange>, Long> {
        val intervals = mutableListOf<LongRange>()
        var t = startMs
        for ((on, units) in schedule(text)) {
            val length = units * unitMs
            if (on) intervals += (t + onLagMs) until (t + length)
            t += length
        }
        return intervals to t
    }

    private fun receive(
        text: String,
        unitMs: Long,
        hintUnitMs: Double = unitMs.toDouble(),
        onLagMs: Long = 0,
        fps: Int = 30,
        dark: Float = 30f,
        bright: Float = 200f,
        seed: Int = 3,
    ): String {
        val random = Random(seed)
        val (intervals, t) = lightIntervals(text, unitMs, 1000L, onLagMs)
        val end = t + 4000

        val engine = ReceiverEngine()
        val frameNs = 1_000_000_000L / fps
        var last = ""
        var ns = random.nextLong(frameNs)
        while (ns / 1_000_000 < end) {
            val ms = ns / 1_000_000
            val lit = intervals.any { ms in it }
            val level = (if (lit) bright else dark) + random.nextFloat() * 12f - 6f
            last = engine.onFrame(level, ns, hintUnitMs).decoded.text
            ns += frameNs
        }
        return last.trim()
    }

    @Test
    fun torchAtEightWpm() {
        assertEquals("HELLO WORLD", receive("hello world", unitMs = 150))
    }

    @Test
    fun torchAtTwelveWpmExpectingEight() {
        assertEquals("SOS SOS", receive("sos sos", unitMs = 100, hintUnitMs = 150.0))
    }

    @Test
    fun slowSmartBulb() {
        // 4 WPM, 켜지는 데 120 ms 걸리는 전구.
        assertEquals("MESA DERECHA", receive("mesa derecha", unitMs = 300, onLagMs = 120))
    }

    @Test
    fun dimDistantLight() {
        assertEquals("CQ DE EA4", receive("CQ DE EA4", unitMs = 150, dark = 40f, bright = 90f))
    }

    /** 이 앱이 보낼 수 있는 가장 빠른 속도와 가장 느린 속도. */
    @Test
    fun theSendersSpeedRange() {
        assertEquals("HELP 123", receive("help 123", unitMs = morseUnitMs(MORSE_WPM_MAX), hintUnitMs = morseUnitMs(MORSE_WPM_DEFAULT).toDouble()))
        assertEquals("HELP 123", receive("help 123", unitMs = morseUnitMs(MORSE_WPM_MIN), hintUnitMs = morseUnitMs(MORSE_WPM_DEFAULT).toDouble()))
    }

    @Test
    fun noLightNoText() {
        val engine = ReceiverEngine()
        val random = Random(1)
        var ns = 0L
        repeat(300) {
            val state = engine.onFrame(50f + random.nextFloat() * 8f, ns, 150.0)
            assertTrue(state.decoded.text.isEmpty())
            ns += 33_333_333
        }
    }

    /**
     * "HOLA", 1초 동안 휴대폰이 흔들리고(제멋대로인 밝기, 밝기 측정이 움직임으로 표시), 그다음 "MUNDO".
     * 흔들림이 글자를 더하지도, 앞서 읽은 단어를 잃게 하지도 않아야 한다.
     */
    @Test
    fun movingInTheMiddleKeepsWhatWasRead() {
        val unitMs = 150L
        val (first, afterFirst) = lightIntervals("HOLA", unitMs, 1000L)
        val joltFrom = afterFirst + 1500
        val joltTo = joltFrom + 1000
        val (second, afterSecond) = lightIntervals("MUNDO", unitMs, joltTo + 1500)
        val intervals = first + second
        val end = afterSecond + 4000

        val engine = ReceiverEngine()
        val random = Random(11)
        var ns = 0L
        var last = ""
        while (ns / 1_000_000 < end) {
            val ms = ns / 1_000_000
            val moving = ms in joltFrom until joltTo
            val level = when {
                moving -> random.nextFloat() * 255f
                intervals.any { ms in it } -> 200f
                else -> 30f
            } + random.nextFloat() * 8f - 4f
            last = engine.onFrame(level, ns, unitMs.toDouble(), steady = !moving).decoded.text
            ns += 33_333_333
        }
        assertEquals("HOLA MUNDO", last.trim())
    }

    // 아래는 이 앱이 더한 것이다.

    /** 노출을 다시 맞추면 불빛은 새로 익히지만 읽은 글자는 남는다. 지우기는 글자만 지운다. */
    @Test
    fun recalibratingKeepsTheTextAndClearingDropsIt() {
        val engine = ReceiverEngine()
        val (intervals, t) = lightIntervals("HOLA", 150L, 1000L)
        var ns = 0L
        while (ns / 1_000_000 < t + 2000) {
            val lit = intervals.any { ns / 1_000_000 in it }
            engine.onFrame(if (lit) 200f else 30f, ns, 150.0)
            ns += 33_333_333
        }
        engine.resetLight()
        assertEquals("HOLA", engine.text.text.trim())
        val afterReset = engine.onFrame(30f, ns, 150.0)
        assertEquals("HOLA", afterReset.decoded.text.trim())
        assertEquals(false, afterReset.hasSignal)

        engine.clearText()
        assertEquals("", engine.onFrame(30f, ns + 33_333_333, 150.0).decoded.text)
    }

    /**
     * 카메라 프레임부터 글자까지. 640×480 프레임의 네모 안에 하얗게 포화된 모니터와 작은 등이 함께 있고, 네모 밖에서는
     * 다른 등이 제멋대로 깜빡인다. 픽셀마다 센서 잡음이 있다. 네모 안의 등만 읽어야 한다.
     */
    @Test
    fun readsALampFromCameraFrames() {
        val w = 640
        val h = 480
        val unitMs = morseUnitMs(MORSE_WPM_DEFAULT)
        val (intervals, t) = lightIntervals("SOS HELP", unitMs, 1500L)
        val end = t + 4000
        val random = Random(21)
        val meter = LightMeter()
        val engine = ReceiverEngine()
        val luma = ByteArray(w * h)
        val radius = 10
        val lampX = 380
        val lampY = 250
        var ns = 0L
        var last = MorseDecoded.EMPTY
        var steadyFrames = 0
        var frames = 0
        while (ns / 1_000_000 < end) {
            val ms = ns / 1_000_000
            val lit = intervals.any { ms in it }
            val stray = random.nextInt(4) == 0
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val dx = x - lampX
                    val dy = y - lampY
                    val base = when {
                        dx * dx + dy * dy <= radius * radius -> if (lit) 200 else 50
                        x in 230..290 && y in 140..340 -> 255
                        x < 60 && y < 60 -> if (stray) 220 else 40
                        else -> 35
                    }
                    luma[y * w + x] = (base + random.nextInt(-5, 6)).coerceIn(0, 255).toByte()
                }
            }
            val reading = meter.measure(luma, w, h)
            if (reading.steady) steadyFrames++
            frames++
            last = engine.onFrame(reading.level, ns, morseUnitMs(MORSE_WPM_DEFAULT).toDouble(), reading.steady, reading.shaky).decoded
            ns += 33_333_333
        }
        assertEquals(frames, steadyFrames)
        assertEquals("SOS HELP", last.text.trim())
        assertEquals(MORSE_WPM_DEFAULT, last.wpm)
    }
}
