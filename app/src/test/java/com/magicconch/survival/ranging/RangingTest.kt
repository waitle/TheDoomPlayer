package com.magicconch.survival.ranging

import com.magicconch.survival.beacon.BeaconCodec
import com.magicconch.survival.beacon.BeaconPayload
import com.magicconch.survival.beacon.BeaconType
import com.magicconch.survival.beacon.BeaconUwb
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RangingTest {
    @Test fun walkCorrectionNeedsConsistentIndependentRanges() {
        val anchors = listOf(
            WalkAnchor(WalkOffset(5.0, 2.0, 0.0), 4.0),
            WalkAnchor(WalkOffset(1.0, 5.0, 4.0), 5.0),
            WalkAnchor(WalkOffset(-2.0, 2.0, 4.0), 5.0),
        )
        val correction = checkNotNull(walkCorrection(anchors))
        assertEquals(1.0, correction.east, 0.0001)
        assertEquals(2.0, correction.north, 0.0001)
        assertNull(walkCorrection(anchors.take(2)))
        assertNull(walkCorrection(anchors.map { it.copy(offset = it.offset.copy(north = 2.0)) }))
        assertNull(walkCorrection(anchors + WalkAnchor(WalkOffset(5.0, 2.0, 0.0), 18.0)))
        assertNull(walkCorrection(anchors.map { it.copy(offset = it.offset.copy(up = null)) }))
    }

    @Test fun `relative offset uses a radio distance only with compatible measurements`() {
        val offset = WalkOffset(0.0, 10.0, 0.0)
        val uwb = offset.estimate(5.0, 6.0)
        assertEquals(6.0, uwb.offset.north, 0.001)
        assertEquals(WalkRange.UWB, uwb.source)
        val disagree = offset.estimate(5.0, 20.0)
        assertTrue(disagree.conflict)
        assertEquals(offset, disagree.offset)
        val unknownFloor = offset.copy(up = null)
        assertEquals(7.0, unknownFloor.estimate(6.0, null).offset.north, 0.001)
        assertEquals(unknownFloor, unknownFloor.estimate(20.0, null).offset)
        assertEquals(WalkOffset(0.0, 0.0, null), WalkOffset(0.0, 0.0, null).estimate(20.0, null).offset)
    }
    private val params = UwbParams(0x12345678, 9, 11, ByteArray(8) { (it + 1).toByte() }, 0xBEEF)

    private fun beacon(uwb: BeaconUwb?) = BeaconPayload(BeaconType.SOS, 7, 37.5, 127.0, 80, 120, 1, 10, 3, uwb)

    private fun input(
        uwb: Boolean = false,
        distance: Double? = null,
        my: Float? = 10f,
        their: Float? = 10f,
        signal: Boolean = false,
        rssi: Float? = null,
        previous: GuidanceMode = GuidanceMode.NONE,
        age: Int? = 0,
    ) = GuidanceInput(uwb, distance, my, their, age, signal, rssi, previous)

    // ---------- 통신 형식 ----------

    @Test
    fun `find invite fits a legacy advert and round trips`() {
        val encoded = FindInviteCodec.encode(0x0A0B0C0D, params)
        assertEquals(FindInviteCodec.SIZE, encoded.size)
        assertTrue("3 flags + 4 header + payload must fit 31 bytes", 3 + 4 + encoded.size <= 31)
        val (target, decoded) = FindInviteCodec.decode(encoded)!!
        assertEquals(0x0A0B0C0D, target)
        assertEquals(params.sessionId, decoded.sessionId)
        assertEquals(params.channel, decoded.channel)
        assertEquals(params.preamble, decoded.preamble)
        assertEquals(params.controllerAddr, decoded.controllerAddr)
        assertArrayEquals(params.key, decoded.key)
    }

    @Test
    fun `find invite rejects wrong size magic and zero session`() {
        val good = FindInviteCodec.encode(1, params)
        assertNull(FindInviteCodec.decode(null))
        assertNull(FindInviteCodec.decode(good.copyOf(good.size - 1)))
        assertNull(FindInviteCodec.decode(good.clone().also { it[0] = 0 }))
        assertNull(FindInviteCodec.decode(FindInviteCodec.encode(1, params.copy(sessionId = 0))))
    }

    @Test
    fun `presence token round trips and other adverts are not presence`() {
        val token = RadarPresenceCodec.newToken()
        assertArrayEquals(token, RadarPresenceCodec.decode(RadarPresenceCodec.encode(token)))
        assertNull(RadarPresenceCodec.decode(FindInviteCodec.encode(1, params)))
        assertNull(RadarPresenceCodec.decode(BeaconCodec.encode(beacon(null))))
    }

    @Test
    fun `new keys never start with a zero provider id`() {
        repeat(2000) {
            val key = UwbParams.newKey()
            assertEquals(UwbParams.KEY_SIZE, key.size)
            assertTrue(key[0].toInt() != 0 && key[1].toInt() != 0)
        }
    }

    @Test
    fun `beacon without uwb stays the old size`() {
        val encoded = BeaconCodec.encode(beacon(null))
        assertEquals(BeaconCodec.SIZE, encoded.size)
        assertNull(BeaconCodec.decode(encoded)!!.uwb)
    }

    @Test
    fun `beacon uwb extension round trips and fits a legacy advert`() {
        val encoded = BeaconCodec.encode(beacon(BeaconUwb(0xBEEF, 0x78)))
        assertEquals(BeaconCodec.SIZE_WITH_UWB, encoded.size)
        assertTrue(3 + 4 + encoded.size <= 31)
        assertEquals(BeaconUwb(0xBEEF, 0x78), BeaconCodec.decode(encoded)!!.uwb)
        assertEquals(BeaconUwb(null, 0), BeaconCodec.decode(BeaconCodec.encode(beacon(BeaconUwb())))!!.uwb)
    }

    @Test
    fun `reading only the first twenty bytes still gives the beacon`() {
        val encoded = BeaconCodec.encode(beacon(BeaconUwb(0x1234, 5)))
        val old = BeaconCodec.decode(encoded.copyOf(BeaconCodec.SIZE))!!
        assertEquals(BeaconType.SOS, old.type)
        assertEquals(7, old.id)
        assertEquals(3, old.seq)
    }

    @Test
    fun `radar signals round trip`() {
        val token = RadarPresenceCodec.newToken()
        val invite = RadarSignal.decode(RadarSignal.Invite(5, token).encode()) as RadarSignal.Invite
        assertEquals(5, invite.sessionId)
        assertArrayEquals(token, invite.token)

        val accept = RadarSignal.decode(RadarSignal.Accept(5, token, true).encode()) as RadarSignal.Accept
        assertArrayEquals(token, accept.token)
        assertTrue(accept.uwbCapable)
        assertFalse((RadarSignal.decode(RadarSignal.Accept(5, token, false).encode()) as RadarSignal.Accept).uwbCapable)

        val position = RadarSignal.decode(RadarSignal.Position(5, -33.8688, 151.2093, 12, 90).encode()) as RadarSignal.Position
        assertEquals(-33.8688, position.lat, 1e-6)
        assertEquals(151.2093, position.lon, 1e-6)
        assertEquals(12, position.accuracyM)
        assertEquals(90, position.fixAgeSec)
        assertNull((RadarSignal.decode(RadarSignal.Position(5, 1.0, 2.0, null, 0).encode()) as RadarSignal.Position).accuracyM)
        assertEquals(5, RadarSignal.decode(RadarSignal.End(5).encode())!!.sessionId)
    }

    @Test
    fun `uwb offer keeps the round apart from the radar session`() {
        val multi = params.copy(multicast = true)
        val offer = RadarSignal.decode(RadarSignal.UwbOffer(5, multi).encode()) as RadarSignal.UwbOffer
        assertEquals(5, offer.sessionId)
        val uwb = offer.params
        assertEquals(multi.sessionId, uwb.sessionId)
        assertEquals(multi.channel, uwb.channel)
        assertEquals(multi.preamble, uwb.preamble)
        assertEquals(multi.controllerAddr, uwb.controllerAddr)
        assertTrue(uwb.multicast)
        assertArrayEquals(multi.key, uwb.key)
        assertFalse((RadarSignal.decode(RadarSignal.UwbOffer(5, params).encode()) as RadarSignal.UwbOffer).params.multicast)

        val answer = RadarSignal.decode(RadarSignal.UwbAnswer(5, 77, 0xBEEF).encode()) as RadarSignal.UwbAnswer
        assertEquals(5, answer.sessionId)
        assertEquals(77, answer.round)
        assertEquals(0xBEEF, answer.addr)

        assertNull(RadarSignal.decode(RadarSignal.UwbOffer(5, params.copy(sessionId = 0)).encode()))
        assertNull(RadarSignal.decode(RadarSignal.UwbAnswer(5, 0, 1).encode()))
    }

    @Test
    fun `position age is clamped to what fits`() {
        val old = RadarSignal.decode(RadarSignal.Position(5, 1.0, 2.0, 3, 1_000_000).encode()) as RadarSignal.Position
        assertEquals(0xFFFF, old.fixAgeSec)
    }

    @Test
    fun `tracker reports how old the position is`() {
        val tracker = PeerTracker()
        val now = 10 * 60_000L
        assertNull(tracker.snapshot(37.5, 127.0, 10f, now).fixAgeMin)
        tracker.onPosition(37.5, 127.001, 10f, now - 7 * 60_000L)
        assertEquals(7, tracker.snapshot(37.5, 127.0, 10f, now).fixAgeMin)
        assertNull("no own fix means no distance to qualify", tracker.snapshot(null, null, null, now).fixAgeMin)
    }

    @Test
    fun `radar signals reject truncated trailing and unknown data`() {
        val body = RadarSignal.Position(5, 1.0, 2.0, 3, 0).encode()
        assertNull(RadarSignal.decode(body.copyOf(body.size - 1)))
        assertNull(RadarSignal.decode(body + 0))
        assertNull(RadarSignal.decode(byteArrayOf(99, 0, 0, 0, 1)))
        val legacyAcoustic = byteArrayOf(7, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 1)
        assertNull(RadarSignal.decode(legacyAcoustic))
        assertNull(RadarSignal.decode(RadarSignal.End(0).encode()))
        assertNull(RadarSignal.decode(ByteArray(0)))
    }

    @Test
    fun `radio and walk reports keep their wire ids and validate boundaries`() {
        val raw = ByteArray(1024) { it.toByte() }
        val radio = RadarSignal.Radio(1, 3, raw).encode()
        assertEquals(8, radio[0].toInt())
        val parsed = RadarSignal.decode(radio) as RadarSignal.Radio
        assertArrayEquals(raw, parsed.frame)
        assertNull(RadarSignal.decode(RadarSignal.Radio(1, 3, raw + 0).encode()))
        val walk = RadarSignal.Walk(1, 42, 5, -6, 7, null).encode()
        assertEquals(9, walk[0].toInt())
        val report = RadarSignal.decode(walk) as RadarSignal.Walk
        assertEquals(-6, report.east)
        assertNull(report.up)
        assertNull(RadarSignal.decode(RadarSignal.Walk(1, 42, -1, 0, 0, null).encode()))
    }

    @Test
    fun `relative position uses height and retains horizontal direction`() {
        val offset = WalkOffset(3.0, 4.0, 12.0)
        assertEquals(offset, offset.constrained(13.0))
        assertEquals(6.0, offset.constrained(kotlin.math.sqrt(244.0)).east, 1e-8)
        assertEquals(offset, offset.constrained(8.0))
        val unknownHeight = offset.copy(up = null)
        assertEquals(unknownHeight, unknownHeight.constrained(40.0))
    }

    @Test
    fun `every radar signal fits the mesh signal limit`() {
        val token = ByteArray(RadarPresenceCodec.TOKEN_SIZE)
        listOf(
            RadarSignal.Invite(1, token),
            RadarSignal.Accept(1, token, true),
            RadarSignal.Position(1, 1.0, 2.0, 3, 4),
            RadarSignal.UwbOffer(1, params),
            RadarSignal.UwbAnswer(1, 2, 3),
            RadarSignal.End(1),
        ).forEach { assertTrue(it.encode().size <= com.magicconch.survival.mesh.MeshEngine.MAX_SIGNAL_BYTES) }
    }

    // ---------- 안내 전환 ----------

    @Test
    fun `uwb wins whenever it is measuring`() {
        assertEquals(GuidanceMode.UWB, Guidance.choose(input(uwb = true, distance = 5000.0, signal = true, rssi = -90f)))
    }

    @Test
    fun `far away uses gps even when a weak signal is heard`() {
        assertEquals(GuidanceMode.GPS, Guidance.choose(input(distance = 200.0, signal = true, rssi = -90f)))
    }

    @Test
    fun `inside the gps error radius uses signal strength`() {
        assertEquals(GuidanceMode.SIGNAL, Guidance.choose(input(distance = 15.0, signal = true, rssi = -90f)))
    }

    @Test
    fun `inside the error radius without a signal stays on gps`() {
        assertEquals(GuidanceMode.GPS, Guidance.choose(input(distance = 5.0)))
    }

    @Test
    fun `a strong signal overrides a gps reading that says far`() {
        assertEquals(GuidanceMode.SIGNAL, Guidance.choose(input(distance = 200.0, signal = true, rssi = -60f)))
    }

    @Test
    fun `signal without any position still guides and nothing means none`() {
        assertEquals(GuidanceMode.SIGNAL, Guidance.choose(input(signal = true, rssi = -90f)))
        assertEquals(GuidanceMode.NONE, Guidance.choose(input()))
    }

    @Test
    fun `stale signal is ignored`() {
        assertEquals(GuidanceMode.GPS, Guidance.choose(input(distance = 5.0, signal = false, rssi = -50f)))
    }

    @Test
    fun `hysteresis keeps signal mode just outside the entry radius`() {
        // 오차 10 + 10 = 20m. 들어갈 때는 20m까지, 유지할 때는 30m까지.
        val outside = input(distance = 25.0, signal = true, rssi = -90f)
        assertEquals(GuidanceMode.GPS, Guidance.choose(outside))
        assertEquals(GuidanceMode.SIGNAL, Guidance.choose(outside.copy(previous = GuidanceMode.SIGNAL)))
        assertEquals(GuidanceMode.GPS, Guidance.choose(outside.copy(previous = GuidanceMode.SIGNAL, gpsDistanceM = 31.0)))
    }

    @Test
    fun `error radius grows with fix age and stays clamped`() {
        assertEquals(20f, Guidance.errorRadiusM(10f, 10f), 0.01f)
        assertEquals(50f, Guidance.errorRadiusM(null, null), 0.01f)
        assertEquals(15f, Guidance.errorRadiusM(1f, 1f), 0.01f)
        assertEquals(70f, Guidance.errorRadiusM(10f, 10f, 5), 0.01f)
        assertEquals(300f, Guidance.errorRadiusM(10f, 10f, 500), 0.01f)
    }

    // ---------- 신호 세기 ----------

    @Test
    fun `one spike does not move the median much`() {
        val t = SignalTracker()
        listOf(-80, -80, -40, -80, -80).forEachIndexed { i, r -> t.add(r, i * 1000L) }
        assertEquals(-80f, t.smoothed!!, 1f)
    }

    @Test
    fun `invalid rssi is ignored`() {
        val t = SignalTracker()
        t.add(0, 1L)
        t.add(127, 2L)
        t.add(-127, 3L)
        assertNull(t.smoothed)
    }

    @Test
    fun `trend follows a rising and falling signal`() {
        val rising = SignalTracker()
        (0..20).forEach { rising.add(-90 + it * 2, it * 1000L) }
        assertEquals(SignalTrend.CLOSER, rising.trend)

        val falling = SignalTracker()
        (0..20).forEach { falling.add(-50 - it * 2, it * 1000L) }
        assertEquals(SignalTrend.FARTHER, falling.trend)

        val steady = SignalTracker()
        (0..20).forEach { steady.add(-70, it * 1000L) }
        assertEquals(SignalTrend.STEADY, steady.trend)
    }

    @Test
    fun `trend is unknown until enough time has passed`() {
        val t = SignalTracker()
        t.add(-70, 0L)
        t.add(-50, 1000L)
        assertEquals(SignalTrend.UNKNOWN, t.trend)
    }

    @Test
    fun `cue gets faster when closer and is silent on gps`() {
        val far = Guidance.cueIntervalMs(GuidanceMode.UWB, 25f, null)!!
        val near = Guidance.cueIntervalMs(GuidanceMode.UWB, 1f, null)!!
        assertTrue(near < far)
        assertTrue(Guidance.cueIntervalMs(GuidanceMode.SIGNAL, null, -55f)!! < Guidance.cueIntervalMs(GuidanceMode.SIGNAL, null, -95f)!!)
        assertNull(Guidance.cueIntervalMs(GuidanceMode.GPS, null, null))
        assertNull(Guidance.cueIntervalMs(GuidanceMode.NONE, 3f, -50f))
    }

    // ---------- 묶음 추적 ----------

    @Test
    fun `tracker moves from gps to signal to uwb and back as readings arrive and expire`() {
        val tracker = PeerTracker()
        val myLat = 37.5
        val myLon = 127.0
        tracker.onPosition(37.5 + 0.01, 127.0, 10f, 0L) // 약 1.1km
        assertEquals(GuidanceMode.GPS, tracker.snapshot(myLat, myLon, 10f, 0L).mode)

        tracker.onPosition(37.5 + 0.0001, 127.0, 10f, 1000L) // 약 11m
        tracker.onRssi(-85, 1000L)
        val signal = tracker.snapshot(myLat, myLon, 10f, 1000L)
        assertEquals(GuidanceMode.SIGNAL, signal.mode)
        assertNotNull(signal.rssi)

        tracker.onUwb(UwbReading(4.2f, 10f, null), 2000L)
        val uwb = tracker.snapshot(myLat, myLon, 10f, 2000L)
        assertEquals(GuidanceMode.UWB, uwb.mode)
        assertEquals(4.2f, uwb.uwb!!.distanceM, 0.001f)

        // UWB가 끊겨도 신호는 남아 있으면 신호로 돌아간다.
        tracker.onRssi(-85, 9000L)
        val back = tracker.snapshot(myLat, myLon, 10f, 9000L)
        assertEquals(GuidanceMode.SIGNAL, back.mode)
        assertNull(back.uwb)

        // 신호도 끊기면 GPS로 돌아간다.
        assertEquals(GuidanceMode.GPS, tracker.snapshot(myLat, myLon, 10f, 60_000L).mode)
    }
}
