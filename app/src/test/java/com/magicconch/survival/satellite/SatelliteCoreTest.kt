package com.magicconch.survival.satellite

import com.magicconch.survival.mesh.EdgeHub
import com.magicconch.survival.mesh.EdgeWire
import com.magicconch.survival.mesh.MeshPacket
import com.magicconch.survival.mesh.MeshRouter
import com.magicconch.survival.mesh.Rlnc
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SatelliteCoreTest {
    private fun packet(size: Int, seed: Int = 1, type: Int = MeshPacket.TYPE_ROOM): MeshPacket {
        val r = Random(seed)
        return MeshPacket(5, r.nextBytes(16), r.nextBytes(12), r.nextBytes(size), type = type)
    }

    // ---------- RLNC ----------

    @Test
    fun gfInverse() {
        for (a in 1..255) assertEquals(1, Rlnc.mul(a, Rlnc.inv(a)))
    }

    @Test
    fun rlncDecodesFromRandomSymbols() {
        val data = Random(3).nextBytes(1000)
        val k = Rlnc.blocks(data, 180)
        val d = Rlnc.Decoder(k, 180)
        var seed = 1000
        while (!d.isComplete) {
            d.add(seed, Rlnc.encode(data, 180, seed))
            seed++
        }
        assertArrayEquals(data, d.decode(data.size))
        assertTrue(seed - 1000 <= k + 3)
    }

    @Test
    fun redundantSymbolIsNotInnovative() {
        val data = Random(4).nextBytes(400)
        val d = Rlnc.Decoder(Rlnc.blocks(data, 180), 180)
        assertTrue(d.add(0, Rlnc.encode(data, 180, 0)))
        assertFalse(d.add(0, Rlnc.encode(data, 180, 0)))
    }

    @Test
    fun recodedSymbolsStillDecode() {
        val data = Random(5).nextBytes(900)
        val k = Rlnc.blocks(data, 180)
        val relay = Rlnc.Decoder(k, 180)
        for (s in 0 until k) relay.add(5000 + s, Rlnc.encode(data, 180, 5000 + s))
        val sink = Rlnc.Decoder(k, 180)
        val rnd = Random(9)
        var tries = 0
        while (!sink.isComplete && tries < 50) {
            val (c, p) = relay.recode { rnd.nextInt(it) }!!
            sink.addRow(c, p)
            tries++
        }
        assertArrayEquals(data, sink.decode(data.size))
    }

    // ---------- 가장자리 방송 ----------

    @Test
    fun edgeSymbolRoundTrip() {
        val hub = EdgeHub({ 0L }, { true })
        val p = packet(500)
        val sym = hub.symbolsFor(p, 1, systematic = false).single()
        val s = EdgeWire.decode(sym)!!
        assertEquals(p.shortId.take(8), s.key.take(8))
        assertNull(EdgeWire.decode(sym.copyOf(sym.size - 1)))
    }

    /** 두 위성이 각자 절반만 들어도 이어 주면 원래 패킷을 되살린다(패킷 단위 공간 다이버시티). */
    @Test
    fun diversityCombinesPartialReceptions() {
        val p = packet(1200)
        val tx = EdgeHub({ 0L }, { true })
        val symbols = tx.symbolsFor(p, 30, systematic = true)
        val decoded = mutableListOf<MeshPacket>()
        val a = EdgeHub({ 0L }, { decoded += it; true })
        val b = EdgeHub({ 0L }, { decoded += it; true })
        val shared = mutableListOf<ByteArray>()
        symbols.forEachIndexed { i, s ->
            // a 는 짝수만, b 는 홀수 일부만 듣는다. 혼자서는 k 개를 못 채운다.
            if (i % 2 == 0 && i < 8) a.receive(s)?.let { shared += it }
            if (i % 2 == 1 && i < 8) b.receive(s)
        }
        assertTrue(decoded.isEmpty())
        shared.forEach { b.receive(it) }
        assertEquals(1, decoded.size)
        assertArrayEquals(p.ciphertext, decoded[0].ciphertext)
        assertEquals(p.shortId, decoded[0].shortId)
    }

    @Test
    fun forgedSymbolsDoNotProduceAPacket() {
        val p = packet(300)
        val k = Rlnc.blocks(EdgeWire.canonical(p), EdgeWire.BLOCK)
        val good = EdgeHub({ 0L }, { true }).symbolsFor(p, k, systematic = true)
        val decoded = mutableListOf<MeshPacket>()
        val rx = EdgeHub({ 0L }, { decoded += it; true })
        val bad = good[0].copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 0x55).toByte() }
        rx.receive(bad)
        good.drop(1).forEach { rx.receive(it) }
        assertTrue(decoded.isEmpty())
        // 다시 깨끗하게 모으면 받는다.
        good.forEach { rx.receive(it) }
        assertEquals(1, decoded.size)
    }

    @Test
    fun decodedPacketKeepsAnnouncedHopsNotCanonical() {
        val p = MeshPacket(8, Random(11).nextBytes(16), Random(12).nextBytes(12), Random(13).nextBytes(300))
        val k = Rlnc.blocks(EdgeWire.canonical(p), EdgeWire.BLOCK)
        val decoded = mutableListOf<MeshPacket>()
        val rx = EdgeHub({ 0L }, { decoded += it; true })
        val tx = EdgeHub({ 0L }, { true })
        // 먼 중계기(남은 2홉)와 가까운 원 송신기(남은 7홉)의 심볼이 섞여도 가장 큰 값을 쓴다.
        tx.symbolsFor(p, k, systematic = true, ttl = 2).take(k - 1).forEach { rx.receive(it) }
        rx.receive(tx.symbolsFor(p, k, systematic = true, ttl = 7)[k - 1])
        assertEquals(1, decoded.size)
        assertEquals(minOf(7, p.ttlCap), decoded[0].ttl)
        assertArrayEquals(p.ciphertext, decoded[0].ciphertext)
        // 이전 형식(ttl 칸 없음)도 읽고 기본값으로 본다.
        val v2 = tx.symbolsFor(p, 1, systematic = true, ttl = 5)[0]
        val v1 = byteArrayOf(EdgeWire.MAGIC_V1.toByte()) + v2.copyOfRange(1, 8) + v2.copyOfRange(9, v2.size)
        assertEquals(EdgeWire.CANON_TTL, EdgeWire.decode(v1)!!.ttl)
        assertEquals(5, EdgeWire.decode(v2)!!.ttl)
    }

    @Test
    fun photosAndHugePacketsAreNotEdgeCast() {
        assertFalse(EdgeWire.eligible(packet(500, type = MeshPacket.TYPE_PHOTO)))
        assertFalse(EdgeWire.eligible(packet(EdgeWire.MAX_PACKET)))
        assertTrue(EdgeWire.eligible(packet(1000)))
    }

    @Test
    fun routerInjectFloodsOnce() {
        val sent = mutableListOf<String>()
        val got = mutableListOf<MeshPacket>()
        val seen = mutableListOf<String>()
        val router = MeshRouter(send = { id, _ -> sent += id; true }, clock = { 0L }, onPacket = { got += it }, onSeen = { seen += it })
        router.linkUp("a")
        val p = packet(200)
        assertTrue(router.inject(p))
        assertFalse(router.inject(p))
        assertEquals(1, got.size)
        assertEquals(listOf(p.shortId), seen)
        assertTrue(router.knows(p.shortId))
        assertTrue("a" in sent)
    }

    @Test
    fun injectIsRateLimited() {
        val router = MeshRouter(send = { _, _ -> true }, clock = { 0L }, onPacket = {})
        val accepted = (1..200).count { router.inject(packet(50, seed = it)) }
        assertTrue("accepted=$accepted", accepted in 1..60)
    }

    @Test
    fun junkGenerationsDoNotEvictAlmostDoneOne() {
        val decoded = mutableListOf<MeshPacket>()
        val rx = EdgeHub({ 0L }, { decoded += it; true }, maxActive = 4)
        val real = packet(1000, seed = 77)
        val syms = EdgeHub({ 0L }, { true }).symbolsFor(real, 20, systematic = true)
        val k = Rlnc.blocks(EdgeWire.canonical(real), EdgeWire.BLOCK)
        syms.take(k - 1).forEach { rx.receive(it) }
        (1..10).forEach { i -> EdgeHub({ 0L }, { true }).symbolsFor(packet(400, seed = 100 + i), 1, systematic = true).forEach { rx.receive(it) } }
        rx.receive(syms[k - 1])
        assertEquals(1, decoded.size)
    }

    // ---------- 프로토콜 ----------

    @Test
    fun protocolRoundTrip() {
        val msgs = listOf(
            SatMsg.Config(SatRole.DEFAULT),
            SatMsg.BeaconMirror(ByteArray(20) { it.toByte() }, true),
            SatMsg.Command(SatCmd.SNAPSHOT, 7),
            SatMsg.Anchor(37.5, 127.0),
            SatMsg.Status(80, true, 3, 1, 2, 10, 4, 37.1, 127.2, true, 1234, 99L),
            SatMsg.Status(-1, false, 0, 0, 0, 0, 0, null, null, false, 0, 0L),
            SatMsg.Event(SatEvent.MORSE_TEXT, 0, "SOS 도와줘"),
            SatMsg.Obs(37.0, 127.0, listOf(SatMsg.ObsItem(123456, -88, 4))),
            SatMsg.Query(5, "물 정수는?"),
            SatMsg.Answer(5, 1, true, "끓이세요"),
            SatMsg.BackupPart(1, 0, 2, 77L, ByteArray(100) { 3 }),
            SatMsg.BackupRequest,
            SatMsg.Hello(1),
        )
        msgs.forEach { m ->
            val back = SatelliteProtocol.decode(SatelliteProtocol.encode(m))
            if (m is SatMsg.Anchor) {
                back as SatMsg.Anchor
                assertEquals(m.lat, back.lat, 1e-6); assertEquals(m.lon, back.lon, 1e-6)
            } else if (m is SatMsg.Status && m.lat != null) {
                back as SatMsg.Status
                assertEquals(m.copy(lat = back.lat, lon = back.lon), back)
                assertEquals(m.lat!!, back.lat!!, 1e-6)
            } else if (m is SatMsg.Obs) {
                back as SatMsg.Obs
                assertEquals(m.sightings, back.sightings)
            } else assertEquals(m, back)
        }
        assertNull(SatelliteProtocol.decode(byteArrayOf(99)))
        assertNull(SatelliteProtocol.decode(byteArrayOf(5, 1)))
    }

    @Test
    fun splitTextKeepsCharactersWhole() {
        val text = "가".repeat(500)
        val parts = SatelliteProtocol.splitText(text, 100)
        assertTrue(parts.all { it.toByteArray().size <= 100 })
        assertEquals(text, parts.joinToString(""))
    }

    @Test
    fun rolesFollowPowerPolicy() {
        val all = SatRole.ALL.fold(0) { a, b -> a or b }
        assertEquals(all, SatRole.effective(all, charging = true, battery = 50, screenOn = true))
        assertEquals(all and SatRole.ON_BATTERY, SatRole.effective(all, charging = false, battery = 50, screenOn = true))
        assertEquals(0, SatRole.effective(all, true, 50, screenOn = false) and SatRole.NEEDS_SCREEN)
        assertEquals(SatRole.BEACON_PROXY or SatRole.BACKUP_HOST, SatRole.effective(all, false, 10, true))
    }

    // ---------- 시계 보정 ----------

    @Test
    fun clockSkewIsEstimatedFromFastestMessages() {
        val ahead = 40 * 60_000L // 위성 시계가 40분 빠르다
        var samples = emptyList<ClockSkew.Sample>()
        var now = 1_000_000_000L
        assertNull(ClockSkew.offset(samples, now))
        listOf(800L, 200L, 5 * 60_000L, 1_500L).forEach { delay ->
            now += 60_000L
            samples = ClockSkew.add(samples, now, now - delay + ahead, base = 0L)
        }
        // 가장 빨리 온 것(200ms) 기준이라 지연만큼만 덜 잡힌다.
        assertEquals(ahead - 200L, ClockSkew.offset(samples, now))
        // 방금 보낸 명령은 시계가 40분 달라도 새것이다. 20분 전에 보낸 것은 낡았다.
        assertTrue(ClockSkew.age(samples, now, now + ahead)!! < 1_000L)
        assertTrue(ClockSkew.age(samples, now, now + ahead - 20 * 60_000L)!! > 15 * 60_000L)
        // 아주 옛 메시지를 다시 틀어도 추정은 그대로다.
        val replayed = ClockSkew.add(samples, now, now - 3 * 60 * 60_000L, base = 0L)
        assertEquals(ahead - 200L, ClockSkew.offset(replayed, now))
        assertEquals(samples, ClockSkew.decode(ClockSkew.encode(samples)))
        // 내 시계가 바뀐 뒤(잣대가 다르면) 옛 표본은 쓰지 않는다.
        assertTrue(samples.none { ClockSkew.sameBase(it, 20 * 60_000L) })
        assertTrue(ClockSkew.add(samples, now, now, base = 20 * 60_000L).size == 1)
        // 오래된 표본은 잊는다.
        assertNull(ClockSkew.offset(samples, now + ClockSkew.WINDOW_MS + 5 * 60_000L))
    }

    // ---------- 위치 추정 ----------

    @Test
    fun multilaterationFindsBeaconBetweenAnchors() {
        val lat0 = 37.5
        val lon0 = 127.0
        val mPerLat = 111_320.0
        val mPerLon = 111_320.0 * Math.cos(Math.toRadians(lat0))
        val target = 30.0 to 20.0 // 동쪽 30m, 북쪽 20m
        fun rssiAt(x: Double, y: Double): Int {
            val d = Math.hypot(target.first - x, target.second - y)
            return Math.round(Multilateration.RSSI_1M - 10 * Multilateration.PATH_LOSS_N * Math.log10(d)).toInt()
        }
        val anchors = listOf(0.0 to 0.0, 60.0 to 0.0, 0.0 to 60.0, 60.0 to 60.0)
        val readings = anchors.map { (x, y) -> Multilateration.Reading(lat0 + y / mPerLat, lon0 + x / mPerLon, rssiAt(x, y)) }
        val est = Multilateration.solve(readings)!!
        val ex = (est.lon - lon0) * mPerLon
        val ey = (est.lat - lat0) * mPerLat
        assertTrue("x=$ex y=$ey", Math.hypot(ex - target.first, ey - target.second) < 6.0)
        assertEquals(4, est.anchors)
        assertNull(Multilateration.solve(readings.take(1)))
    }

    @Test
    fun stormWatchNeedsAnHourAndDetectsDrop() {
        val h = 60 * 60 * 1000L
        val now = 10 * h
        assertNull(StormWatch.drop(listOf(now - 10_000L to 1010f, now to 1009f), now))
        val falling = (0..6).map { now - 3 * h + it * h / 2 to 1012f - it * 0.5f }
        val drop = StormWatch.drop(falling, now)
        assertNotNull(drop)
        assertTrue(drop!! >= StormWatch.ALERT_HPA)
    }
}
