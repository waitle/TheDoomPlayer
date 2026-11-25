package com.magicconch.survival.satellite

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import kotlin.random.Random

class LiveWireTest {
    private val key = Random(7).nextBytes(LiveWire.KEY_BYTES)
    private val otherKey = Random(8).nextBytes(LiveWire.KEY_BYTES)

    @Test
    fun sealOpenRoundTrip() {
        val plain = LiveWire.frame(270, byteArrayOf(1, 2, 3, 4))
        val sealed = LiveWire.seal(key, LiveWire.DIR_HOST, 5, plain)
        val opened = LiveWire.open(key, LiveWire.DIR_HOST, 5, sealed)!!
        assertArrayEquals(plain, opened)
        assertEquals(270, LiveWire.rotationOf(opened))
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), opened.copyOfRange(1, opened.size))
    }

    @Test
    fun wrongKeyCounterOrDirectionFails() {
        val sealed = LiveWire.seal(key, LiveWire.DIR_HOST, 5, byteArrayOf(9, 9))
        assertNull(LiveWire.open(otherKey, LiveWire.DIR_HOST, 5, sealed))
        assertNull(LiveWire.open(key, LiveWire.DIR_HOST, 6, sealed))
        assertNull(LiveWire.open(key, LiveWire.DIR_VIEWER, 5, sealed))
        val tampered = sealed.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertNull(LiveWire.open(key, LiveWire.DIR_HOST, 5, tampered))
    }

    @Test
    fun authNeedsTheSameKey() {
        assertTrue(LiveWire.checkAuth(key, LiveWire.auth(key)))
        assertFalse(LiveWire.checkAuth(otherKey, LiveWire.auth(key)))
        // 영상 덩어리를 확인 덩어리로 되돌려 보내도 통하지 않는다.
        assertFalse(LiveWire.checkAuth(key, LiveWire.seal(key, LiveWire.DIR_HOST, 0, "MCLIVE1".toByteArray())))
    }

    @Test
    fun ackRoundTrips() {
        for (n in listOf(0L, 1L, 255L, 256L, 123_456_789L, Long.MAX_VALUE)) assertEquals(n, LiveWire.ackOf(LiveWire.ack(n)))
        assertNull(LiveWire.ackOf(ByteArray(7)))
    }

    @Test
    fun noncesDifferByDirectionAndCounter() {
        val seen = HashSet<String>()
        for (dir in listOf(LiveWire.DIR_HOST, LiveWire.DIR_VIEWER)) for (c in 0L..300L) {
            assertTrue(seen.add(LiveWire.nonce(dir, c).joinToString(",")))
        }
        assertEquals(12, LiveWire.nonce(LiveWire.DIR_HOST, Long.MAX_VALUE).size)
    }

    @Test
    fun framingRoundTripsSeveralFrames() {
        val out = ByteArrayOutputStream()
        val a = Random(1).nextBytes(10)
        val b = Random(2).nextBytes(40_000)
        LiveWire.write(out, a)
        LiveWire.write(out, b)
        val input = ByteArrayInputStream(out.toByteArray())
        assertArrayEquals(a, LiveWire.read(input))
        assertArrayEquals(b, LiveWire.read(input))
        try {
            LiveWire.read(input)
            throw AssertionError("expected end of stream")
        } catch (_: EOFException) {
        }
    }

    @Test
    fun oversizedLengthIsRejected() {
        val n = LiveWire.MAX_FRAME + 1
        val bytes = byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte())
        try {
            LiveWire.read(ByteArrayInputStream(bytes))
            throw AssertionError("expected rejection")
        } catch (e: IOException) {
            assertTrue(e !is EOFException)
        }
    }

    @Test
    fun liveMessagesRoundTrip() {
        val start = SatelliteProtocol.decode(SatelliteProtocol.encode(SatMsg.LiveStart(key))) as SatMsg.LiveStart
        assertArrayEquals(key, start.key)
        assertEquals(SatMsg.LiveReady(0x00C5), SatelliteProtocol.decode(SatelliteProtocol.encode(SatMsg.LiveReady(0x00C5))))
        assertEquals(SatMsg.LiveFail(LiveFail.SCREEN), SatelliteProtocol.decode(SatelliteProtocol.encode(SatMsg.LiveFail(LiveFail.SCREEN))))
        assertEquals(SatMsg.LiveStop, SatelliteProtocol.decode(SatelliteProtocol.encode(SatMsg.LiveStop)))
        // 길이가 틀린 키는 받지 않는다.
        assertNull(SatelliteProtocol.decode(SatelliteProtocol.encode(SatMsg.LiveStart(ByteArray(5)))))
    }
}
