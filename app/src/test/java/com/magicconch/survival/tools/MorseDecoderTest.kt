package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * MorseLightCrypt의 SignalDecoderTest와 RecordedSignalTest를 옮긴 것에 이 앱의 부호표 확인을 더했다.
 * 원본: https://github.com/javimentallab/MorseLightCrypt, Copyright (c) 2026 javimentallab, MIT License.
 */
class MorseDecoderTest {

    /** 보내는 쪽과 같은 패턴. 끝의 단어 간격은 뺀다. 불빛은 켜짐으로 끝난다. */
    private fun schedule(text: String) = morsePattern(text).dropLast(1)

    /** 문구를 실제 불빛이 남기는 것처럼 잰 구간들로 바꾼다. */
    private fun segments(
        text: String,
        unitMs: Double,
        biasMs: Double = 0.0,
        jitterMs: Double = 0.0,
        seed: Int = 1,
    ): List<MorseSegment> {
        val random = Random(seed)
        fun noise() = if (jitterMs == 0.0) 0.0 else random.nextDouble(-jitterMs, jitterMs)
        val out = mutableListOf(MorseSegment(false, 2000.0))
        for ((on, units) in schedule(text)) {
            val bias = if (on) biasMs else -biasMs
            out += MorseSegment(on, units * unitMs + bias + noise())
        }
        // 단어 간격보다 조금 길게: 문구는 끝났지만 새 줄은 아니다.
        out += MorseSegment(false, unitMs * 8)
        return out
    }

    private fun decode(segments: List<MorseSegment>, hintUnitMs: Double = 150.0) =
        MorseDecoder.decode(segments, hintUnitMs)

    @Test
    fun cleanSignal() {
        assertEquals("HELLO WORLD ", decode(segments("hello world", 150.0)).text)
    }

    @Test
    fun findsTheSpeedOnItsOwn() {
        // 15 WPM으로 보내는데 받는 쪽은 6 WPM을 예상한다.
        val result = decode(segments("CQ CQ DE EA4", 80.0, jitterMs = 15.0), hintUnitMs = 200.0)
        assertEquals("CQ CQ DE EA4 ", result.text)
        assertEquals(15, result.wpm)
    }

    @Test
    fun slowBulbThatStretchesEveryFlash() {
        // 서서히 켜지는 스마트 전구: 켜짐마다 +90 ms, 꺼짐마다 -90 ms.
        val result = decode(segments("THE QUICK BROWN FOX", 300.0, biasMs = 90.0, jitterMs = 40.0))
        assertEquals("THE QUICK BROWN FOX ", result.text)
    }

    @Test
    fun torchThatSwitchesOffLate() {
        val result = decode(segments("SOS 123", 120.0, biasMs = -30.0, jitterMs = 20.0, seed = 7))
        assertEquals("SOS 123 ", result.text)
    }

    @Test
    fun manyRandomRuns() {
        repeat(50) { seed ->
            val result = decode(segments("PARIS PARIS", 150.0, biasMs = 40.0, jitterMs = 35.0, seed = seed))
            assertEquals("seed $seed", "PARIS PARIS ", result.text)
        }
    }

    @Test
    fun glitchesAreIgnored() {
        val clean = segments("TEST", 150.0)
        // 간격 한가운데의 한 프레임 깜박임과 선 안의 끊김.
        val noisy = buildList {
            for (s in clean) {
                if (!s.on && s.ms == 450.0) {
                    add(MorseSegment(false, 200.0)); add(MorseSegment(true, 20.0)); add(MorseSegment(false, 230.0))
                } else if (s.on && s.ms == 450.0) {
                    add(MorseSegment(true, 200.0)); add(MorseSegment(false, 25.0)); add(MorseSegment(true, 225.0))
                } else {
                    add(s)
                }
            }
        }
        assertEquals("TEST ", decode(noisy).text)
    }

    @Test
    fun onlyDotsUseTheHint() {
        assertEquals("E E E ", decode(segments("E E E", 150.0)).text)
        assertEquals("T T T ", decode(segments("T T T", 150.0)).text)
    }

    @Test
    fun onlyDashesAreRecognisedFromTheGapsInsideALetter() {
        // "MO": 글자 안의 한 칸 간격이 세 칸짜리 켜짐임을 알려 준다. 예상 속도가 훨씬 빨라도 그렇다.
        assertEquals("MO ", decode(segments("MO", 150.0), hintUnitMs = 60.0).text)
    }

    @Test
    fun letterStaysOpenWhileTheLightIsOn() {
        val partial = segments("SOS", 150.0).dropLast(1).dropLast(1) // 끝 간격과 마지막 점을 뺀다
        val result = decode(partial + MorseSegment(true, 100.0))
        assertEquals("SO", result.text)
        assertEquals("...", result.pending)
    }

    /**
     * 아직 점만 보았으면(4 WPM의 "H") 속도는 예상 속도로 짐작한 것이고 그렇다고 알린다. 선이 오면 잰 값이 된다.
     * 앞 문구에서 잰 속도를 예상 속도로 쓰면 첫 점부터 바르게 읽는다.
     */
    @Test
    fun speedIsMeasuredOnlyOnceDotsAndDashesAreSeen() {
        val dotsOnly = decode(segments("H", 300.0), hintUnitMs = 150.0)
        assertEquals(false, dotsOnly.measured)
        // 예상 속도로 보면 끝의 어둠은 새 줄이다.
        assertEquals("TTTT\n", dotsOnly.text)

        val both = decode(segments("HO", 300.0), hintUnitMs = 150.0)
        assertEquals(true, both.measured)
        assertEquals(300.0, both.unitMs!!, 1.0)

        assertEquals("H ", decode(segments("H", 300.0), hintUnitMs = both.unitMs!!).text)
    }

    /** 되풀이는 14칸 띄워 보내고 각각 제 줄에 놓인다. */
    @Test
    fun repeatsGoOnSeparateLines() {
        val unit = 150.0
        val once = segments("HI THERE", unit).drop(1).dropLast(1)
        val repeated = listOf(MorseSegment(false, 2000.0)) + once + MorseSegment(false, unit * 14) + once +
            MorseSegment(false, unit * 14) + once + MorseSegment(false, unit * 8)
        assertEquals("HI THERE\nHI THERE\nHI THERE ", decode(repeated).text)
    }

    /** 이 앱의 SOS 화면이 보내는 그대로를 읽는다. 문구 끝에서 7칸을 쉬고 되풀이한다. */
    @Test
    fun readsWhatTheSosScreenSends() {
        val unit = morseUnitMs(MORSE_WPM_DEFAULT).toDouble()
        val out = mutableListOf(MorseSegment(false, 2000.0))
        repeat(3) { for ((on, units) in morsePattern("SOS")) out += MorseSegment(on, units * unit) }
        assertEquals("SOS SOS SOS ", decode(out, hintUnitMs = unit).text)
    }

    @Test
    fun theSendersTableReadsBack() {
        for ((ch, code) in MORSE) assertEquals(ch.toString(), MorseDecoder.decodeLetter(code))
        assertEquals("SOS", MorseDecoder.decodeLetter("...---..."))
        assertEquals(MorseDecoder.UNKNOWN.toString(), MorseDecoder.decodeLetter("........"))
    }

    @Test
    fun morseShowsLettersAndWords() {
        val result = decode(segments("HI MOM", 150.0))
        assertEquals("HI MOM ", result.text)
        // 끝의 어둠도 단어 간격이라 마지막에 "/"가 붙는다.
        assertEquals(".... .. / -- --- -- /", result.morse)
        assertEquals("", result.pending)
    }

    @Test
    fun nothingButDarknessIsEmpty() {
        assertEquals(MorseDecoded.EMPTY, decode(listOf(MorseSegment(false, 5000.0))))
        assertEquals(MorseDecoded.EMPTY, decode(emptyList()))
    }

    // 아래는 실제 휴대폰(갤럭시 Z 플립4)에서 MorseLightCrypt가 잰 구간이다. 2026년 10월 14일, 밝기 10 %의 휴 전구가
    // 4 WPM으로 "HOLA"를 보냈다. 가운데는 깨끗하고, 앞에는 잴 것이 없던 동안의 3초짜리 거짓 "켜짐"이, 뒤에는
    // 33~67 ms의 깜박임 수십 개가 있다. 이 깜박임이 점으로 읽혀 진짜 점이 선이 된 적이 있다.
    private val recorded = listOf(
        true to 3266.0, false to 500.0, true to 200.0, false to 666.0, true to 200.0, false to 4865.0,
        true to 333.0, false to 300.0, true to 300.0, false to 267.0, true to 333.0, false to 300.0,
        true to 300.0, false to 900.0, true to 900.0, false to 300.0, true to 900.0, false to 300.0,
        true to 900.0, false to 866.0, true to 333.0, false to 300.0, true to 900.0, false to 267.0,
        true to 367.0, false to 233.0, true to 333.0, false to 866.0, true to 333.0, false to 300.0,
        true to 900.0, false to 7098.0, true to 67.0, false to 67.0, true to 33.0, false to 67.0,
        true to 67.0, false to 67.0, true to 67.0, false to 133.0, true to 33.0, false to 100.0,
        true to 33.0, false to 100.0, true to 33.0, false to 100.0, true to 33.0, false to 133.0,
        true to 33.0, false to 133.0, true to 33.0, false to 133.0, true to 33.0, false to 167.0,
        true to 33.0, false to 133.0, true to 67.0, false to 167.0, true to 33.0, false to 167.0,
        true to 33.0, false to 200.0, true to 67.0, false to 200.0, true to 33.0, false to 233.0,
        true to 67.0, false to 233.0, true to 33.0, false to 300.0, true to 67.0, false to 300.0,
        true to 67.0, false to 333.0, true to 67.0, false to 367.0, true to 167.0, false to 333.0,
    ).map { MorseSegment(it.first, it.second) }

    @Test
    fun flickerAfterTheMessageIsNotTakenForDots() {
        val text = MorseDecoder.decode(recorded + MorseSegment(false, 3000.0), hintUnitMs = 150.0).text
        // 앞의 거짓 켜짐은 아직 글자 하나를 남긴다. 밝기 측정 쪽에서 막는다. "HOLA"는 반드시 나와야 한다.
        assertTrue("got [$text]", text.contains("HOLA"))
    }

    // 같은 휴대폰을 손에 들고: 문구 전에 천천히 돌려 움직임으로 잡히지 않은 6초짜리 "켜짐"이 생겼다. 이 긴 켜짐 때문에
    // 깜박임 거르기가 진짜 점과 선을 모두 깜박임으로 보고 버린 적이 있다.
    private val handheld = listOf(
        false to 433.0, true to 6265.0, false to 533.0, true to 300.0, false to 300.0, true to 367.0,
        false to 233.0, true to 300.0, false to 300.0, true to 333.0, false to 866.0, true to 900.0,
        false to 300.0, true to 900.0, false to 300.0, true to 933.0, false to 866.0, true to 300.0,
        false to 300.0, true to 900.0, false to 300.0, true to 300.0, false to 300.0, true to 300.0,
        false to 900.0, true to 367.0, false to 233.0, true to 933.0,
    ).map { MorseSegment(it.first, it.second) }

    @Test
    fun aLongFalseFlashBeforeTheMessageIsIgnored() {
        val text = MorseDecoder.decode(handheld + MorseSegment(false, 3000.0), hintUnitMs = 150.0).text
        assertTrue("got [$text]", text.trim().endsWith("HOLA"))
    }
}
