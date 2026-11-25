package com.magicconch.survival.walkie

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin

class WalkieProtocolTest {
    @Test
    fun bleUuidFollowsNormalizedCode() {
        assertEquals(WalkieChannel.bleServiceUuid("Team-A"), WalkieChannel.bleServiceUuid(" team-a "))
        assertNotEquals(WalkieChannel.bleServiceUuid("team-a"), WalkieChannel.bleServiceUuid("team-b"))
    }

    @Test
    fun cipherRoundTripsAndRejectsOtherCodeAndTampering() {
        val plain = byteArrayOf(1, 2, 3, 4, 5)
        val sealed = WalkieCipher("team-a").seal(plain)
        assertArrayEquals(plain, WalkieCipher(" TEAM-A").open(sealed))
        assertNull(WalkieCipher("team-b").open(sealed))
        assertNull(WalkieCipher("team-a").open(sealed.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }))
        assertNull(WalkieCipher("team-a").open(ByteArray(4)))
        assertEquals(plain.size + 20, sealed.size) // 저대역 전송을 위한 고정 오버헤드
    }

    @Test
    fun cipherNeverRepeatsNonceInASession() {
        val cipher = WalkieCipher("team-a")
        assertFalse(cipher.seal(byteArrayOf(1)).contentEquals(cipher.seal(byteArrayOf(1))))
    }

    @Test
    fun amrPacketSplitsAtFrameBoundariesAndRejectsTruncation() {
        val mode7 = ByteArray(32).also { it[0] = (7 shl 3).toByte() } // 12.2kbps
        val mode5 = ByteArray(21).also { it[0] = (5 shl 3).toByte() } // 7.95kbps
        val noData = byteArrayOf((15 shl 3).toByte())
        val frames = Amr.split(Amr.join(listOf(mode7, mode5, noData)))!!
        assertEquals(listOf(32, 21, 1), frames.map { it.size })
        assertNull(Amr.split(mode7.copyOf(10)))
        assertNull(Amr.split(byteArrayOf((12 shl 3).toByte())))
    }

    @Test
    fun newFramesRoundTrip() {
        assertEquals(WalkieFrame.Hello(-7, "홍길동"), WalkieFrame.decode(WalkieFrame.encode(WalkieFrame.Hello(-7, "홍길동"))))
        assertEquals(WalkieFrame.Bye, WalkieFrame.decode(WalkieFrame.encode(WalkieFrame.Bye)))
        val amr = WalkieFrame.decode(WalkieFrame.encode(WalkieFrame.AmrAudio(9, byteArrayOf(1, 2)))) as WalkieFrame.AmrAudio
        assertEquals(9, amr.talker)
        assertArrayEquals(byteArrayOf(1, 2), amr.data)
        assertNull(WalkieFrame.decode(byteArrayOf(7, 0)))
        // 이름 길이 바이트가 잘린 상태 프레임은 예외 없이 버려야 한다.
        assertNull(WalkieFrame.decode(WalkieFrame.encode(WalkieFrame.FloorState(1, 2, "")).copyOf(6)))
    }

    @Test
    fun fullFrameCarriesTheLimit() {
        assertEquals(WalkieFrame.Full(7), WalkieFrame.decode(WalkieFrame.encode(WalkieFrame.Full(7))))
        assertNull(WalkieFrame.decode(byteArrayOf(8)))
        assertNull(WalkieFrame.decode(byteArrayOf(8, 7, 0)))
    }

    @Test
    fun sameCodeSharesServiceAndDifferentCodeDoesNot() {
        assertEquals(WalkieChannel.serviceId("Team-A"), WalkieChannel.serviceId("  team-a "))
        assertNotEquals(WalkieChannel.serviceId("team-a"), WalkieChannel.serviceId("team-b"))
    }

    @Test
    fun endpointNameRoundTripsIncludingNegativeIdAndColonInNick() {
        val peer = WalkiePeer(-5, "홍길:동")
        assertEquals(peer, WalkiePeer.parse(peer.endpointName()))
        assertNull(WalkiePeer.parse("garbage"))
        assertNull(WalkiePeer.parse("00000000:zero"))
    }

    @Test
    fun exactlyOneOfTwoHubsYields() {
        val pairs = listOf(1 to 2, -1 to 1, Int.MIN_VALUE to Int.MAX_VALUE)
        pairs.forEach { (a, b) -> assertNotEquals(Election.shouldYield(a, b), Election.shouldYield(b, a)) }
        assertFalse(Election.shouldYield(7, 7))
    }

    @Test
    fun onlyOneSpeakerHoldsFloorUntilReleased() {
        var now = 0L
        val floor = FloorArbiter({ now })
        assertTrue(floor.request(1, "a"))
        assertFalse(floor.request(2, "b"))
        assertTrue(floor.onAudio(1))
        assertFalse(floor.onAudio(2))
        assertFalse(floor.release(2))
        assertTrue(floor.release(1))
        assertTrue(floor.request(2, "b"))
        assertEquals("b", floor.holderNick)
    }

    @Test
    fun silentHolderLosesFloorButTalkingHolderKeepsIt() {
        var now = 0L
        val floor = FloorArbiter({ now }, timeoutMs = 3_000L)
        floor.request(1, "a")
        now = 2_000L
        floor.onAudio(1)
        now = 4_999L
        assertFalse(floor.expire())
        now = 5_000L
        assertTrue(floor.expire())
        assertEquals(0, floor.holder)
        assertFalse(floor.expire())
    }

    @Test
    fun framesRoundTrip() {
        val data = byteArrayOf(1, 2, 3)
        val audio = WalkieFrame.decode(WalkieFrame.encode(WalkieFrame.Audio(-9, -1234, 88, data))) as WalkieFrame.Audio
        assertEquals(-9, audio.talker)
        assertEquals(-1234, audio.predictor)
        assertEquals(88, audio.index)
        assertArrayEquals(data, audio.data)
        assertEquals(WalkieFrame.FloorRequest, WalkieFrame.decode(WalkieFrame.encode(WalkieFrame.FloorRequest)))
        assertEquals(WalkieFrame.FloorRelease, WalkieFrame.decode(WalkieFrame.encode(WalkieFrame.FloorRelease)))
        val state = WalkieFrame.FloorState(5, 200, "홍길동")
        assertEquals(state, WalkieFrame.decode(WalkieFrame.encode(state)))
    }

    @Test
    fun malformedFramesAreRejected() {
        assertNull(WalkieFrame.decode(ByteArray(0)))
        assertNull(WalkieFrame.decode(byteArrayOf(99)))
        assertNull(WalkieFrame.decode(byteArrayOf(1, 0, 0)))
        assertNull(WalkieFrame.decode(byteArrayOf(1, 0, 0, 0, 1, 0, 0, 89)))
        assertNull(WalkieFrame.decode(byteArrayOf(4, 0, 0, 0, 1, 2, 9, 65)))
        assertNull(WalkieFrame.decode(byteArrayOf(2, 0)))
    }

    private fun tone(frames: Int): List<ShortArray> {
        var n = 0
        return List(frames) {
            ShortArray(320) { (12_000 * sin(2 * PI * 440 * n++ / 8_000)).toInt().toShort() }
        }
    }

    private fun snrDb(reference: ShortArray, decoded: ShortArray): Double {
        var signal = 0.0
        var noise = 0.0
        reference.indices.forEach { i ->
            signal += reference[i].toDouble() * reference[i]
            val d = (reference[i] - decoded[i]).toDouble()
            noise += d * d
        }
        return 10 * log10(signal / noise)
    }

    @Test
    fun adpcmCompressesFourToOneAndKeepsToneIntelligible() {
        val state = Adpcm.State()
        val frames = tone(10).map { samples ->
            val predictor = state.predictor
            val index = state.index
            val data = Adpcm.encode(samples, state)
            assertEquals(160, data.size)
            samples to Adpcm.decode(data, predictor, index)
        }
        frames.drop(1).forEach { (ref, out) -> assertTrue(snrDb(ref, out) > 20.0) }
    }

    @Test
    fun adpcmRecoversRightAfterLostFrame() {
        val state = Adpcm.State()
        val encoded = tone(5).map { samples ->
            val predictor = state.predictor
            val index = state.index
            Triple(samples, Triple(predictor, index, Adpcm.encode(samples, state)), Unit)
        }
        // 3번 프레임만 받아도 헤더의 상태만으로 원본과 같은 품질로 복원된다.
        val (ref, header, _) = encoded[3]
        assertTrue(snrDb(ref, Adpcm.decode(header.third, header.first, header.second)) > 20.0)
    }

    @Test
    fun adpcmSaturatesWithoutOverflow() {
        val state = Adpcm.State()
        val extreme = ShortArray(320) { if (it % 2 == 0) Short.MAX_VALUE else Short.MIN_VALUE }
        val predictor = state.predictor
        val index = state.index
        val out = Adpcm.decode(Adpcm.encode(extreme, state), predictor, index)
        assertEquals(320, out.size)
        assertTrue(state.index in 0..Adpcm.MAX_INDEX)
    }
}
