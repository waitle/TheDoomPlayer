package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

class MorseSoundTest {
    private val rate = 8000

    /** [code]("... --- ...", 글자 사이는 공백, 단어 사이는 " / ")를 켜짐·꺼짐 길이(단위 수)로 바꾼다. */
    private fun units(code: String): List<Pair<Boolean, Int>> {
        val out = ArrayList<Pair<Boolean, Int>>()
        code.split(" / ").forEachIndexed { w, word ->
            if (w > 0) out += false to 7
            word.split(' ').forEachIndexed { l, letter ->
                if (l > 0) out += false to 3
                letter.forEachIndexed { i, c ->
                    if (i > 0) out += false to 1
                    out += true to if (c == '-') 3 else 1
                }
            }
        }
        return out
    }

    private fun synth(code: String, unitMs: Int, hz: Double, noise: Double, seed: Int = 1, tone: Double = 8000.0): ShortArray {
        val rnd = Random(seed)
        val parts = listOf(false to 10) + units(code) + listOf(false to 10)
        val total = parts.sumOf { it.second } * unitMs * rate / 1000
        val out = ShortArray(total)
        var n = 0
        for ((on, u) in parts) repeat(u * unitMs * rate / 1000) {
            val t = if (on) tone * sin(2 * PI * hz * n / rate) else 0.0
            out[n] = (t + noise * (rnd.nextDouble() * 2 - 1)).roundToInt().coerceIn(-32768, 32767).toShort()
            n++
        }
        return out
    }

    private fun decode(samples: ShortArray, hintUnitMs: Double = 100.0): Pair<String, Int?> {
        val meter = ToneMeter(rate)
        val engine = ReceiverEngine(tracker = toneTracker())
        var last = ReceiveState()
        var block = 0
        while ((block + 1) * meter.blockSize <= samples.size) {
            val level = meter.measure(samples, block * meter.blockSize)
            block++
            last = engine.onFrame(level, block * 1_000_000_000L / TONE_BLOCKS_PER_SECOND, hintUnitMs)
        }
        return last.decoded.text.trim() to meter.toneHz
    }

    @Test
    fun readsSosFromNoisyTone() {
        val (text, hz) = decode(synth("... --- ... / ... --- ...", unitMs = 100, hz = 700.0, noise = 1500.0))
        assertEquals("SOS SOS", text)
        assertTrue("tone $hz", hz != null && hz in 650..750)
    }

    @Test
    fun readsFasterHigherTone() {
        // 20 WPM(점 60ms), 1100Hz. 예상 속도는 12 WPM으로 두어도 점과 선에서 속도를 다시 잰다.
        val (text, _) = decode(synth(".... . .-.. .--.", unitMs = 60, hz = 1100.0, noise = 800.0), hintUnitMs = 100.0)
        assertEquals("HELP", text)
    }

    @Test
    fun readsToneAsLoudAsNoise() {
        // 파형의 크기는 잡음과 삐 소리가 같지만, 한 주파수에 몰린 세기로는 삐 소리가 20dB 가까이 크다.
        val (text, _) = decode(synth("... --- ...", unitMs = 100, hz = 800.0, noise = 3000.0, tone = 3000.0))
        assertEquals("SOS", text)
    }

    @Test
    fun silenceReadsNothing() {
        // 30초 동안 크기가 다른 잡음만 들려준다. 잡음이 우연히 튀어도 글자로 읽지 않아야 한다.
        for (amp in listOf(300.0, 3000.0)) {
            val rnd = Random(7)
            val (text, _) = decode(ShortArray(rate * 30) { (amp * (rnd.nextDouble() * 2 - 1)).toInt().toShort() })
            assertEquals("amp $amp", "", text)
        }
    }
}
