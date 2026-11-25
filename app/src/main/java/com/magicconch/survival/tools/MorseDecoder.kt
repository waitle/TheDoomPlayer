/*
 * 불빛 수신(이 파일과 MorseLight.kt)은 MorseLightCrypt의 수신 방식을 옮겨 이 앱에 맞춘 것이다.
 * https://github.com/javimentallab/MorseLightCrypt
 *
 * MIT License
 *
 * Copyright (c) 2026 javimentallab
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
package com.magicconch.survival.tools

import kotlin.math.roundToInt
import kotlin.math.sqrt

/** 카메라가 잰 빛([on])이나 어둠이 이어진 한 구간. */
internal data class MorseSegment(val on: Boolean, val ms: Double)

internal data class MorseDecoded(
    /** 끝난 글자들. */
    val text: String,
    /** 끝난 글자들의 부호. 글자는 " ", 단어는 "/ "로 나눈다. */
    val morse: String,
    /** 아직 들어오는 글자의 점과 선. */
    val pending: String,
    /** 점 하나의 길이. 빛을 한 번도 보지 못했으면 null. */
    val unitMs: Double?,
    /** [unitMs]를 점과 선에서 잰 값인지. 아니면 예상 속도로 짐작한 값이다. */
    val measured: Boolean = false,
) {
    val wpm: Int? get() = unitMs?.let { (1200.0 / it).roundToInt() }

    companion object {
        val EMPTY = MorseDecoded("", "", "", null)
    }
}

/**
 * 잰 빛과 어둠의 길이를 글자로 바꾼다.
 *
 * 매번 기록 전체를 다시 읽는다. 나중에 속도를 더 잘 알게 되면 앞서 읽은 글자도 함께 고쳐진다.
 *
 * 실제 불빛은 네모나게 켜지지 않는다. 전구는 서서히 밝아지고 손전등도 켜지는 데 몇 ms가 걸려, 켜짐은 늘 같은 만큼
 * 길게(또는 짧게) 찍히고 꺼짐은 그만큼 짧아진다. 점과 선이 다 있으면 선 − 점 = 2칸이므로 그 어긋남을 잴 수 있고,
 * 간격을 나누기 전에 되돌린다.
 */
internal object MorseDecoder {

    /** 받은 부호가 표에 없을 때 쓴다. 문장 부호 '?'와 헷갈리지 않게 한다. */
    const val UNKNOWN = '*'

    private val CODES: Map<String, String> = MORSE.entries.associate { (ch, code) -> code to ch.toString() } + mapOf(
        "--.--" to "Ñ",
        ".-.-.-" to ".", "--..--" to ",", "..--.." to "?", ".----." to "'", "-.-.--" to "!", "-..-." to "/",
        "-.--." to "(", "-.--.-" to ")", ".-..." to "&", "---..." to ":", "-.-.-." to ";", "-...-" to "=",
        ".-.-." to "+", "-....-" to "-", "..--.-" to "_", ".-..-." to "\"", "...-..-" to "$", ".--.-." to "@",
        // SOS는 세 글자가 아니라 아홉 부호를 이어 보낸다.
        "...---..." to "SOS",
    )

    fun decodeLetter(code: String): String = CODES[code] ?: UNKNOWN.toString()

    /**
     * @param segments 잰 구간들. 오래된 것부터다. 마지막 구간은 아직 이어지는 중일 수 있고, 그 길이는 지금까지 지난 시간이다.
     * @param hintUnitMs 보내는 쪽이 쓸 것으로 예상하는 점 길이. 켜짐이 모두 비슷해 점과 선을 가를 수 없는 동안에만 쓴다.
     * @param glitchMs 이보다 짧은 구간은 잡음으로 보고 곁에 붙인다.
     */
    fun decode(
        segments: List<MorseSegment>,
        hintUnitMs: Double,
        glitchMs: Double = defaultGlitchMs(hintUnitMs),
    ): MorseDecoded {
        var clean = filterGlitches(segments, glitchMs).dropWhile { !it.on }
        // 깜박거림: 나머지보다 훨씬 짧은 켜짐이 몰려 있는 것. 진짜 점은 선의 3분의 1이고 모으면 꽤 긴 시간이라 걸리지 않는다.
        flickerLimit(clean.dropLast(1).filter { it.on }.map { it.ms })?.let { limit ->
            clean = filterGlitches(segments, maxOf(glitchMs, limit)).dropWhile { !it.on }
        }
        // 흔한 켜짐보다 몇 배나 긴 "켜짐"은 모스가 아니다. 휴대폰을 천천히 돌리는 사이 장면이 밝아진 것 같은 일이다.
        // 어둠으로 보아 선으로 읽히거나 속도를 흔들지 못하게 한다.
        clean = dropOverlong(clean).dropWhile { !it.on }
        if (clean.isEmpty()) return MorseDecoded.EMPTY

        // 마지막 구간은 덜 끝났을 수 있으므로 속도를 재는 데 쓰지 않는다.
        val finished = clean.dropLast(1)
        val ons = finished.filter { it.on }.map { it.ms }
        val innerGaps = finished.filter { !it.on }.map { it.ms }
        val timing = estimate(ons, innerGaps, hintUnitMs)
            ?: estimate(clean.filter { it.on }.map { it.ms }, innerGaps, hintUnitMs)
            ?: return MorseDecoded.EMPTY

        val text = StringBuilder()
        val morse = StringBuilder()
        val letter = StringBuilder()

        fun endLetter() {
            if (letter.isEmpty()) return
            text.append(decodeLetter(letter.toString()))
            morse.append(letter).append(' ')
            letter.clear()
        }

        for (segment in clean) {
            if (segment.on) {
                letter.append(if (segment.ms < timing.dashFromMs) '.' else '-')
                continue
            }
            val units = (segment.ms + timing.offsetMs) / timing.unitMs
            when {
                units < 2.0 -> Unit
                units < 5.0 -> endLetter()
                // 단어 사이는 7칸, 같은 문구를 되풀이할 때는 14칸이다. 되풀이마다 줄을 바꿔 한눈에 견줄 수 있게 한다.
                units < 10.5 -> {
                    endLetter()
                    if (text.isNotEmpty() && text.last() != ' ' && text.last() != '\n') {
                        text.append(' ')
                        morse.append("/ ")
                    }
                }
                else -> {
                    endLetter()
                    if (text.isNotEmpty() && text.last() != '\n') {
                        if (text.last() == ' ') text.setLength(text.length - 1)
                        text.append('\n')
                        morse.append("// ")
                    }
                }
            }
        }

        // 아직 켜져 있는 빛은 선으로 길어질 수 있으므로 그 글자는 열어 둔다.
        return MorseDecoded(
            text = text.toString(),
            morse = morse.toString().trimEnd(),
            pending = letter.toString(),
            unitMs = timing.unitMs,
            measured = timing.measured,
        )
    }

    /** 점의 3분의 1쯤. 다만 한 프레임짜리 점이 사라질 만큼 길게 잡지는 않는다. */
    fun defaultGlitchMs(hintUnitMs: Double): Double = minOf(40.0, hintUnitMs * 0.3)

    private class Timing(
        val unitMs: Double,
        val offsetMs: Double,
        val dashFromMs: Double,
        val measured: Boolean = true,
    )

    private fun estimate(ons: List<Double>, gaps: List<Double>, hintUnitMs: Double): Timing? {
        if (ons.isEmpty()) return null
        val shortest = ons.min()
        val longest = ons.max()

        if (longest / shortest >= 1.8) {
            // 점과 선 두 무리: 로그 눈금에서 두 무리로 나눈다.
            var split = sqrt(shortest * longest)
            var dots = ons
            var dashes = ons
            repeat(10) {
                dots = ons.filter { it < split }
                dashes = ons.filter { it >= split }
                if (dots.isEmpty() || dashes.isEmpty()) return@repeat
                split = sqrt(dots.average() * dashes.average())
            }
            if (dots.isNotEmpty() && dashes.isNotEmpty()) {
                // 튀는 값 하나도, 짧은 깜박거림 여럿도 속도를 끌고 가지 못하게 가운데 값을 쓴다.
                val dot = dots.weightedMedian()
                val dash = dashes.weightedMedian()
                val unit = (dash - dot) / 2
                val offset = dot - unit
                // 어긋남이 한 칸보다 크면 잘못 잰 것이다.
                return if (unit > 0 && offset in -0.5 * unit..unit) {
                    Timing(unit, offset, split)
                } else {
                    val plain = (dots.sum() + dashes.sum() / 3) / ons.size
                    Timing(plain, 0.0, split)
                }
            }
        }

        // 한 무리: 모두 점이거나 모두 선이다. 글자 안의 간격은 한 칸이므로, 켜짐보다 한참 짧은 간격이 있으면 선이다.
        val mean = ons.average()
        val allDashes = when {
            gaps.isNotEmpty() && gaps.min() < mean / 2 -> true
            else -> mean >= 2 * hintUnitMs
        }
        val unit = if (allDashes) mean / 3 else mean
        return Timing(unit, 0.0, 2 * unit, measured = false)
    }

    /**
     * 깜박거림으로 볼 켜짐 길이. 없으면 null.
     *
     * 길이 순으로 늘어놓으면 깜박거림은 한 번에 뛰어오르는 자리로 보인다. 짧은 무리 다음에 두 배 넘는 진짜 켜짐이 온다.
     * 짧은 무리의 가장 긴 것이 흔한 진짜 켜짐의 4분의 1보다 짧고, 모두 더해도 진짜 켜짐 시간의 4분의 1이 안 될 때만
     * 깜박거림이다. 점은 둘 다 넘는다. 점은 선의 3분의 1이고, 문구의 점을 모으면 빛나는 시간의 꽤 큰 몫이다.
     */
    private fun flickerLimit(ons: List<Double>): Double? {
        val sorted = ons.sorted()
        for (i in 1 until sorted.size) {
            if (sorted[i] < sorted[i - 1] * 2) continue
            val below = sorted.subList(0, i)
            val above = sorted.subList(i, sorted.size)
            if (above.size < 3) return null
            val typical = above[above.size / 2]
            if (below.last() * 4 < typical && below.sum() < above.sum() / 4) {
                return (below.last() + sorted[i]) / 2
            }
        }
        return null
    }

    /** 흔한 켜짐의 이 배수보다 긴 켜짐은 모스가 아니다. 선은 3배다. */
    private const val OVERLONG = 6.0

    /**
     * 흔한 켜짐의 [OVERLONG]배를 넘는 켜짐을 어둠으로 바꾼다. 흔한 켜짐은 개수로 센 위쪽 4분위다. 몇 초짜리 가짜 켜짐 하나는
     * 시간으로는 한 단어만큼 무겁지만 여전히 한 번일 뿐이고, 남은 깜박거림은 아래쪽 절반에 있어 이 값을 끌어내리지 못한다.
     */
    private fun dropOverlong(segments: List<MorseSegment>): List<MorseSegment> {
        val ons = segments.dropLast(1).filter { it.on }.map { it.ms }.sorted()
        if (ons.size < 3) return segments
        val limit = ons[ons.size * 3 / 4] * OVERLONG
        if (segments.none { it.on && it.ms > limit }) return segments
        val out = ArrayList<MorseSegment>(segments.size)
        for (segment in segments) {
            val s = if (segment.on && segment.ms > limit) segment.copy(on = false) else segment
            val last = out.lastOrNull()
            if (last != null && last.on == s.on) out[out.lastIndex] = last.copy(ms = last.ms + s.ms) else out += s
        }
        return out
    }

    /**
     * 전체 시간을 반으로 가르는 길이. 켜짐마다 그 길이만큼 무게를 주므로, 50 ms짜리 깜박거림 여럿은 진짜 점 몇 개에 비해
     * 가볍고 튀는 긴 값 하나도 멀리 끌고 가지 못한다.
     */
    private fun List<Double>.weightedMedian(): Double {
        val sorted = sorted()
        val half = sorted.sum() / 2
        var running = 0.0
        for (value in sorted) {
            running += value
            if (running >= half) return value
        }
        return sorted.last()
    }

    /** [glitchMs]보다 짧은 구간을 곁의 구간에 붙인다. */
    internal fun filterGlitches(segments: List<MorseSegment>, glitchMs: Double): List<MorseSegment> {
        val out = ArrayList<MorseSegment>(segments.size)
        for ((index, segment) in segments.withIndex()) {
            val isLast = index == segments.lastIndex
            val last = out.lastOrNull()
            when {
                last == null -> out += segment
                last.on == segment.on -> out[out.lastIndex] = last.copy(ms = last.ms + segment.ms)
                // 아직 이어지는 짧은 구간은 진짜 구간의 시작일 수 있다. 붙이지 않고 잠시 뺀다.
                segment.ms < glitchMs && isLast -> Unit
                segment.ms < glitchMs -> out[out.lastIndex] = last.copy(ms = last.ms + segment.ms)
                else -> out += segment
            }
        }
        return out
    }
}
