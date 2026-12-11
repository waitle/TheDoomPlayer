package com.magicconch.survival.tools

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class AcousticCodecTest {
    private fun decode(pcm: ShortArray, prefix: Int): AcousticCodec.Frame? {
        val rx = AcousticCodec.Receiver()
        val samples = ShortArray(prefix) + pcm + ShortArray(AcousticCodec.SYMBOL)
        val noise = Random(137)
        for (i in samples.indices) samples[i] = (samples[i] / 3 + noise.nextInt(-100, 101)).toShort()
        var offset = 0
        while (offset < samples.size) {
            val end = minOf(offset + 319, samples.size)
            rx.feed(samples.copyOfRange(offset, end), end - offset)?.let { return it }
            offset = end
        }
        return null
    }

    @Test fun unalignedNoisyKoreanAndBinaryFrames() {
        for (payload in listOf("무사합니다".toByteArray(), Random(99).nextBytes(512))) {
            for (offset in listOf(0, 9, 19, 32, 46, 78)) {
                val frame = AcousticCodec.Frame(AcousticCodec.MESH, payload)
                val decoded = decode(AcousticCodec.modulate(frame), offset)
                assertEquals(frame.type, decoded?.type)
                assertArrayEquals(payload, decoded?.data)
            }
        }
    }

    @Test fun changedPayloadWithOriginalChecksumIsRejected() {
        val frame = AcousticCodec.Frame(AcousticCodec.TEXT, "hello".toByteArray())
        val pcm = AcousticCodec.modulate(frame)
        val altered = AcousticCodec.modulate(frame.copy(data = "Hello".toByteArray()))
        val bodyStart = (8 + 4 + 3) * 4 * AcousticCodec.SYMBOL
        altered.copyInto(pcm, bodyStart, bodyStart, bodyStart + 4 * AcousticCodec.SYMBOL)
        assertNull(decode(pcm, 0))
    }

    @Test fun fragmentsRecoverAfterLossAndDuplication() {
        val payload = Random(21).nextBytes(4000)
        val symbols = AcousticFragments.frames(payload).toList()
        val receiver = AcousticFragments.Assembly()
        val received = (symbols.drop(1).reversed() + symbols[1]).firstNotNullOfOrNull { receiver.add(it.data) }
        assertArrayEquals(payload, received)
    }

    @Test fun truncatedHeaderIsIgnored() {
        val frame = AcousticCodec.Frame(AcousticCodec.TEXT, "SOS".toByteArray())
        assertNull(decode(AcousticCodec.modulate(frame).copyOf(200), 11))
    }
}
