package com.magicconch.survival.tools

import java.nio.ByteBuffer
import java.util.zip.CRC32
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Four voice-band tones, two bits per symbol. The checksum covers the frame type and length too. */
internal object AcousticCodec {
    const val RATE = 8000
    const val SYMBOL = 80
    const val TEXT = 1
    const val MESH = 2
    const val FRAGMENT = 3
    const val MAX = 512
    private const val SYNC = 0x2dca8d73
    data class Frame(val type: Int, val data: ByteArray)

    private val frequencies = intArrayOf(900, 1300, 1700, 2100)
    private val coefficients = frequencies.map { 2 * cos(2 * PI * it / RATE) }
    private val tones = frequencies.map { hz ->
        ShortArray(SYMBOL) { (10000 * sin(2 * PI * hz * it / RATE)).toInt().toShort() }
    }

    fun modulate(frame: Frame): ShortArray {
        require(frame.type in TEXT..FRAGMENT && frame.data.size in 1..MAX)
        val body = ByteBuffer.allocate(frame.data.size + 3)
            .put(frame.type.toByte()).putShort(frame.data.size.toShort()).put(frame.data).array()
        val bytes = ByteBuffer.allocate(12 + body.size + 4)
            .putLong(0x5555555555555555L).putInt(SYNC).put(body)
            .putInt(CRC32().apply { update(body) }.value.toInt()).array()
        val samples = ShortArray(bytes.size * 4 * SYMBOL)
        var offset = 0
        for (b in bytes) for (shift in 6 downTo 0 step 2) {
            tones[(b.toInt() ushr shift) and 3].copyInto(samples, offset)
            offset += SYMBOL
        }
        return samples
    }

    /** Four symbol clocks tolerate an arbitrary recording start time. Stops after one valid frame. */
    class Receiver {
        private val clocks = Array(4) { Parser() }
        private val window = ShortArray(SYMBOL)
        private var count = 0L
        fun feed(input: ShortArray, size: Int): Frame? {
            for (i in 0 until size) {
                window[(count % SYMBOL).toInt()] = input[i]
                count++
                if (count < SYMBOL || count % (SYMBOL / 4) != 0L) continue
                val start = (count % SYMBOL).toInt()
                var best = 0.0
                var second = 0.0
                var symbol = -1
                for ((tone, coeff) in coefficients.withIndex()) {
                    var prev = 0.0
                    var prev2 = 0.0
                    for (j in 0 until SYMBOL) {
                        val s = window[(start + j) % SYMBOL] + coeff * prev - prev2
                        prev2 = prev
                        prev = s
                    }
                    val power = prev * prev + prev2 * prev2 - coeff * prev * prev2
                    if (power > best) {
                        second = best
                        best = power
                        symbol = tone
                    } else if (power > second) second = power
                }
                clocks[start / (SYMBOL / 4)].push(if (best > 1e5 && best > second * 1.35) symbol else -1)?.let { return it }
            }
            return null
        }
    }

    private class Parser {
        var sync = 0
        var bits = 0
        var byte = 0
        var pos = -1
        var length = 0
        val buffer = ByteArray(MAX + 7)
        fun push(symbol: Int): Frame? {
            if (symbol < 0) {
                pos = -1
                sync = 0
                return null
            }
            if (pos < 0) {
                sync = (sync shl 2) or symbol
                if (sync == SYNC) {
                    pos = 0
                    byte = 0
                    bits = 0
                    sync = 0
                }
                return null
            }
            byte = (byte shl 2) or symbol
            bits += 2
            if (bits < 8) return null
            buffer[pos++] = byte.toByte()
            bits = 0
            byte = 0
            if (pos == 3) {
                length = ((buffer[1].toInt() and 255) shl 8) or (buffer[2].toInt() and 255)
                if (length !in 1..MAX || buffer[0].toInt() !in TEXT..FRAGMENT) pos = -1
            }
            if (pos < 3 || pos != length + 7) return null
            pos = -1
            val crc = CRC32().apply { update(buffer, 0, length + 3) }.value.toInt()
            if (crc != ByteBuffer.wrap(buffer, length + 3, 4).int) return null
            return Frame(buffer[0].toInt(), buffer.copyOfRange(3, length + 3))
        }
    }
}
