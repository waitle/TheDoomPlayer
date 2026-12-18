package com.magicconch.survival.mesh

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class MemoryStorage : MeshStorage {
    var state: String? = null
    /** 방 상태를 통째로 다시 쓴 횟수. */
    var saves = 0
    val logs = HashMap<String, MutableList<String>>()
    override fun loadState() = state
    override fun saveState(json: String) { state = json; saves++ }
    override fun readRoomLog(roomId: String) = logs[roomId]?.toList().orEmpty()
    override fun appendRoomLog(roomId: String, line: String) { logs.getOrPut(roomId) { mutableListOf() } += line }
    override fun rewriteRoomLog(roomId: String, lines: List<String>) { logs[roomId] = lines.toMutableList() }
    override fun deleteRoomLog(roomId: String) { logs.remove(roomId) }
}

/** 실제 BLE 없이 라우터·엔진을 묶는 시뮬레이터. 링크는 프레임을 동기적으로 큐에 넣어 차례로 전달한다. */
private class Network {
    var now = 1_000_000L
    val nodes = HashMap<String, Node>()
    private val queue = ArrayDeque<Triple<String, String, ByteArray>>()
    private val edges = HashSet<Pair<String, String>>()
    var delivered = 0

    /** Coded PHY 처럼 사진 조각을 실을 수 없는 링크(보내는 쪽, 받는 쪽). */
    val slowLinks = HashSet<Pair<String, String>>()

    inner class Node(val name: String, var nick: String = name, val storage: MemoryStorage = MemoryStorage(), identity: Identity = Identity.generate()) : MeshEngineListener {
        val inbox = mutableListOf<ChatMessage>()
        val router: MeshRouter = MeshRouter(
            send = { link, frame ->
                val ok = edges.contains(name to link)
                if (ok) queue.addLast(Triple(name, link, frame))
                ok
            },
            clock = { now },
            onPacket = { engine.onPacket(it) },
            onForwarded = { engine.onForwarded(it) },
            linkCarries = { link, type -> type != MeshPacket.TYPE_PHOTO || (name to link) !in slowLinks },
            onDiscarded = { engine.onDiscarded(it) },
        )
        val engine: MeshEngine = MeshEngine(identity, storage, { nick }, { now }, { router.publish(it) }, this)
        var boardStorage: ByteArray? = null
        val board = SituationSync({ boardStorage }, { boardStorage = it }, { engine }, { now })
        override fun onBoard(room: Room, peer: String, bytes: ByteArray) { board.receive(room, peer, bytes) }
        override fun onIncoming(room: Room, message: ChatMessage) { inbox += message }
        val signals = mutableListOf<ByteArray>()
        override fun onRangingSignal(room: Room, timestamp: Long, body: ByteArray) { signals += body }
        val satellite = mutableListOf<ByteArray>()
        override fun onSatellite(room: Room, timestamp: Long, body: ByteArray) { satellite += body }
        val gameSignals = mutableListOf<ByteArray>()
        override fun onGameSignal(room: Room, senderPub: String, nick: String, body: ByteArray) { gameSignals += body }
    }

    fun node(name: String) = Node(name).also { nodes[name] = it }

    fun connect(a: String, b: String) {
        edges += a to b
        edges += b to a
        nodes[a]!!.router.linkUp(b)
        nodes[b]!!.router.linkUp(a)
        pump()
    }

    fun disconnect(a: String, b: String) {
        edges -= a to b
        edges -= b to a
        nodes[a]!!.router.linkDown(b)
        nodes[b]!!.router.linkDown(a)
    }

    fun pump() {
        while (queue.isNotEmpty()) {
            val (from, to, frame) = queue.removeFirst()
            delivered++
            val reader = ByteReader(frame)
            nodes[to]!!.router.onFrame(from, reader.u8(), reader)
        }
    }

    /** 페어링 없이 양쪽에 같은 1:1 키를 넣는다(페어링 자체는 별도 테스트). */
    fun befriend(a: Node, b: Node): Pair<Room, Room> {
        val key = MeshCrypto.random(32)
        val ra = a.engine.addContact(PairResult(PairPeer(b.engine.identity.publicKey, b.name), key))
        val rb = b.engine.addContact(PairResult(PairPeer(a.engine.identity.publicKey, a.name), key))
        return ra to rb
    }
}

class MeshCoreTest {
    @Test fun pairedDevicesReportStatusOnlyWhenASignalCanActuallyLeave() {
        val net = Network()
        val owner = net.node("note")
        val helper = net.node("tab")
        val shared = MeshCrypto.random(32)
        val room = owner.engine.addContact(PairResult(PairPeer(helper.engine.identity.publicKey, helper.name, true), shared), device = true)
        val reciprocal = helper.engine.addContact(PairResult(PairPeer(owner.engine.identity.publicKey, owner.name, true), shared), device = true)
        val ping = com.magicconch.survival.satellite.SatMsg.Command(com.magicconch.survival.satellite.SatCmd.PING)
        val status = com.magicconch.survival.satellite.SatMsg.Status(
            88, true, 3663, 3663, 1, 0, 0, null, null, false, 0, 0,
        )
        val codec = com.magicconch.survival.satellite.SatelliteProtocol
        assertFalse(owner.engine.sendSatellite(room.id, codec.encode(ping), ephemeral = true))
        net.connect("note", "tab")
        assertTrue(helper.satellite.isEmpty())
        assertTrue(owner.engine.sendSatellite(room.id, codec.encode(ping), ephemeral = true))
        net.pump()
        assertEquals(ping, codec.decode(helper.satellite.single()))
        assertTrue(helper.engine.sendSatellite(reciprocal.id, codec.encode(status), ephemeral = true))
        net.pump()
        assertEquals(status, codec.decode(owner.satellite.single()))
        assertEquals(0, owner.router.storedCount)
        assertEquals(0, helper.router.storedCount)
    }

    @Test fun relayReportCountsOnlyActualForwardingBetweenTwoDifferentLinks() {
        val forwarded = mutableListOf<Pair<String, String>>()
        val router = MeshRouter(send = { to, _ -> to != "busy" }, clock = { 0L }, onPacket = {},
            onRelay = { from, to -> forwarded += from to to })
        for (link in listOf("sender", "receiver", "busy")) router.linkUp(link)
        val packet = MeshPacket(3, ByteArray(MeshPacket.ID_SIZE), ByteArray(MeshCrypto.NONCE_SIZE), ByteArray(MeshCrypto.TAG_SIZE))
        repeat(2) { router.onFrame("sender", LinkFrame.PACKET, ByteReader(packet.encode())) }
        assertEquals(listOf("sender" to "receiver"), forwarded)
    }

    @Test fun deliveryRateCountsOnlyOutgoingOrdinaryDirectChats() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (ab, ba) = net.befriend(a, b)
        net.connect("a", "b")
        a.engine.sendText(ab.id, "sent")
        b.engine.sendText(ba.id, "received")
        net.pump()
        net.disconnect("a", "b")
        a.engine.sendText(ab.id, "queued")
        val chats = mapOf(ab.id to a.engine.messages(ab.id))
        assertEquals(ReceiptSummary(1, 2), directReceipts(listOf(ab), chats))
        assertEquals(ReceiptSummary(0, 0), directReceipts(listOf(ab.copy(device = true)), chats))
        assertEquals(ReceiptSummary(0, 0), directReceipts(listOf(ab.copy(kind = RoomKind.PUBLIC)), chats))
    }

    @Test fun familyBundleAndSaveReceiptTravelAsPrivateMessagesAcrossReconnect() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val room = net.befriend(a, b).first
        val plan = FamilyBundle(
            FamilyPoint("학교", 37.1, 127.1), FamilyPoint("공원", 37.2, 127.2),
            "일행", listOf(FamilyAssignment("지수", "길 안내", "손전등")),
            listOf(37.1 to 127.1, 37.2 to 127.2),
        )
        assertNull(a.engine.sendFamilyPlan(RoomIds.DEFAULT_ID, plan))
        assertNull(FamilyBundle.decode(plan.encode().dropLast(1).toByteArray()))
        assertNull(FamilyBundle.decode(plan.copy(alternate = plan.near).encode()))
        val sent = requireNotNull(a.engine.sendFamilyPlan(room.id, plan))
        assertTrue(b.inbox.isEmpty())
        net.connect(a.name, b.name)
        val incoming = b.inbox.single()
        assertTrue(incoming.trusted)
        assertEquals(MessageKind.FAMILY_PLAN, incoming.kind)
        assertEquals(plan, FamilyBundle.decode(requireNotNull(incoming.data)))
        assertTrue(a.inbox.isEmpty())
        assertNull(b.engine.confirmFamilySave(room.id, "unknown"))
        assertNotNull(b.engine.confirmFamilySave(room.id, incoming.id))
        net.pump()
        assertEquals(MessageKind.FAMILY_SAVED, a.inbox.single().kind)
        assertEquals(sent.id, a.inbox.single().data!!.hex())
    }
    @Test fun locationRetainsMeasurementTimeAndAccuracyAcrossTheExistingWireFormat() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (ab, _) = net.befriend(a, b)
        net.connect(a.name, b.name)
        val measured = LocationStamp.fromAge(net.now, 12 * 60_000L, 34.6f)
        a.engine.sendLocation(ab.id, 37.5, 126.9, measured.wireText())
        net.pump()
        val received = b.inbox.single()
        assertEquals(net.now, received.timestamp)
        assertEquals(37.5, received.lat!!, 0.0)
        assertEquals(126.9, received.lon!!, 0.0)
        assertEquals(LocationStamp(net.now - 12 * 60_000L, 35), LocationStamp.read(received.text))
        assertNull(LocationStamp.read("a location message from an older client"))
        assertNull(LocationStamp.read("Location · not-a-date · ±20 m"))
    }

    @Test fun aLocallyExpiredMessageStopsShowingAsWaiting() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (ab, _) = net.befriend(a, b)
        val sent = a.engine.sendLocation(ab.id, 37.5, 126.9)!!
        assertEquals(MsgStatus.WAITING, sent.status)
        net.now += MeshRouter.Config().retentionMs
        a.router.tick()
        assertEquals(MsgStatus.NO_LONGER_QUEUED, a.engine.messages(ab.id).single().status)
        net.connect(a.name, b.name)
        assertTrue(b.inbox.isEmpty())
        val afterRestart = Network().Node("a", storage = a.storage, identity = a.engine.identity)
        assertEquals(MsgStatus.NO_LONGER_QUEUED, afterRestart.engine.messages(ab.id).single().status)
    }

    @Test fun situationBoardRepairsAMissedRecordAfterRelayExpiryAndReconnect() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val c = net.node("c")
        val (ab, _) = net.befriend(a, b)
        assertTrue(a.board.edit(ab.id, null, SituationRecord.OBSTRUCTION, "Bridge blocked", 37.5, 126.9, "a"))
        net.now += MeshRouter.Config().retentionMs
        a.router.tick()
        assertEquals(0, a.router.storedCount)
        assertEquals(0L, a.board.announce())
        net.connect(a.name, c.name)
        net.connect(a.name, b.name)
        assertTrue(b.board.records.value.isEmpty())
        net.now += 5000
        assertEquals(10_000L, a.board.announce())
        net.now += 10_000L
        assertEquals(0L, a.board.announce())
        net.pump()
        assertEquals("Bridge blocked", b.board.records.value.single().text)
        assertTrue(c.board.records.value.isEmpty())
    }

    // ---------- 암호 ----------

    @Test fun sealOpenRoundTripAndTamperDetection() {
        val key = MeshCrypto.random(32)
        val nonce = MeshCrypto.random(12)
        val sealed = MeshCrypto.seal(key, nonce, "aad".toByteArray(), "안녕".toByteArray())
        assertEquals("안녕", MeshCrypto.open(key, nonce, "aad".toByteArray(), sealed)!!.toString(Charsets.UTF_8))
        assertNull(MeshCrypto.open(MeshCrypto.random(32), nonce, "aad".toByteArray(), sealed))
        assertNull(MeshCrypto.open(key, nonce, "other".toByteArray(), sealed))
        val tampered = sealed.clone().also { it[0] = (it[0] + 1).toByte() }
        assertNull(MeshCrypto.open(key, nonce, "aad".toByteArray(), tampered))
    }

    @Test fun hexIsTwoLowercaseDigitsPerByte() {
        val all = ByteArray(256) { it.toByte() }
        assertEquals(all.joinToString("") { "%02x".format(it) }, all.hex())
        assertEquals("00017f80ff", byteArrayOf(0, 1, 127, -128, -1).hex())
        assertEquals("", ByteArray(0).hex())
        assertArrayEquals(all, all.hex().unhex())
    }

    @Test fun signatureVerifiesOnlyForExactMessageAndKey() {
        val a = Identity.generate()
        val sig = a.sign("hello".toByteArray())
        assertTrue(MeshCrypto.verify(a.publicKey, "hello".toByteArray(), sig))
        assertFalse(MeshCrypto.verify(a.publicKey, "hellO".toByteArray(), sig))
        assertFalse(MeshCrypto.verify(Identity.generate().publicKey, "hello".toByteArray(), sig))
        assertFalse(MeshCrypto.verify(a.publicKey, "hello".toByteArray(), ByteArray(3)))
    }

    @Test fun identityIsStableFromSeed() {
        val a = Identity.generate()
        val b = Identity(a.seed)
        assertArrayEquals(a.publicKey, b.publicKey)
        assertEquals(a.userId, b.userId)
        assertEquals(32, a.userId.length)
    }

    // ---------- 와이어 포맷 ----------

    @Test fun deframerReassemblesAcrossChunkBoundaries() {
        val a = ByteArray(300) { it.toByte() }
        val b = ByteArray(5) { 7 }
        val chunks = LinkFramer.chunks(a, 20) + LinkFramer.chunks(b, 20)
        val deframer = LinkDeframer()
        val frames = chunks.flatMap(deframer::feed)
        assertEquals(2, frames.size)
        assertArrayEquals(a, frames[0])
        assertArrayEquals(b, frames[1])
    }

    @Test(expected = WireException::class)
    fun deframerRejectsOversizedLength() {
        LinkDeframer().feed(byteArrayOf(0x7F, 0x7F, 1, 2, 3))
    }

    @Test fun malformedPacketsAreRejectedWithoutThrowing() {
        assertNull(MeshPacket.decode(ByteArray(0)))
        assertNull(MeshPacket.decode(ByteArray(10)))
        assertNull(MeshPacket.decode(ByteArray(MeshPacket.MAX_SIZE + 1)))
        assertNull(InnerMessage.decode(ByteArray(5)))
        val valid = MeshPacket(3, ByteArray(16), ByteArray(12), ByteArray(16))
        assertNotNull(MeshPacket.decode(valid.encode()))
        val wrongVersion = valid.encode().also { it[0] = 9 }
        assertNull(MeshPacket.decode(wrongVersion))
    }

    @Test fun packetHeaderDoesNotExposeRoomOrSender() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (ra, _) = net.befriend(a, b)
        a.engine.sendText(ra.id, "비밀 메시지")!!
        val stored = a.router.snapshot()
        assertTrue(stored.size > 16)
        val needleRoom = ra.id.unhex()
        val needlePub = a.engine.identity.publicKey
        assertFalse(contains(stored, needleRoom))
        assertFalse(contains(stored, needlePub))
        assertFalse(contains(stored, "비밀".toByteArray()))
    }

    private fun contains(hay: ByteArray, needle: ByteArray): Boolean =
        (0..hay.size - needle.size).any { i -> needle.indices.all { hay[i + it] == needle[it] } }

    // ---------- 사용자·방 구분 ----------

    @Test fun dmRoomIdIsSameOnBothSidesAndDiffersPerPair() {
        val a = Identity.generate()
        val b = Identity.generate()
        val c = Identity.generate()
        assertEquals(RoomIds.dm(a.publicKey, b.publicKey), RoomIds.dm(b.publicKey, a.publicKey))
        assertNotEquals(RoomIds.dm(a.publicKey, b.publicKey), RoomIds.dm(a.publicKey, c.publicKey))
    }

    @Test fun messagesLandInTheRoomWhoseKeyOpensThem() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val c = net.node("c")
        val (ab, ba) = net.befriend(a, b)
        val (ac, ca) = net.befriend(a, c)
        net.connect("a", "b")
        net.connect("a", "c")
        a.engine.sendText(ab.id, "b에게")
        a.engine.sendText(ac.id, "c에게")
        net.pump()
        assertEquals(listOf("b에게"), b.engine.messages(ba.id).map { it.text })
        assertEquals(listOf("c에게"), c.engine.messages(ca.id).map { it.text })
        assertEquals(1, b.inbox.size)
        assertEquals(1, c.inbox.size)
        assertEquals(a.engine.identity.publicHex, b.inbox[0].senderPub)
    }

    @Test fun twoSendersWithSameNickAreDistinguishedByKey() {
        val net = Network()
        val hub = net.node("hub")
        val x = net.Node("x", nick = "같은이름").also { net.nodes["x"] = it }
        val y = net.Node("y", nick = "같은이름").also { net.nodes["y"] = it }
        val rx = x.engine.joinPublic("모임")
        y.engine.joinPublic("모임")
        val rh = hub.engine.joinPublic("모임")
        net.connect("hub", "x")
        net.connect("hub", "y")
        x.engine.sendText(rx.id, "1")
        y.engine.sendText(rx.id, "2")
        net.pump()
        val senders = hub.engine.messages(rh.id).map { it.senderPub }.toSet()
        assertEquals(2, senders.size)
        assertEquals(setOf("같은이름"), hub.engine.messages(rh.id).map { it.senderNick }.toSet())
    }

    // ---------- 메시 중계 ----------

    @Test fun messageIsRelayedThroughNodeThatCannotRead() {
        val net = Network()
        val a = net.node("a")
        val relay = net.node("relay")
        val c = net.node("c")
        val (ac, ca) = net.befriend(a, c)
        net.connect("a", "relay")
        net.connect("relay", "c")
        a.engine.sendText(ac.id, "중계 테스트")
        net.pump()
        assertEquals("중계 테스트", c.engine.messages(ca.id).single().text)
        assertTrue(relay.inbox.isEmpty())
        assertEquals(2, relay.router.storedCount) // 메시지와 수신 확인을 함께 보관한다.
    }

    @Test fun storeAndForwardDeliversWhenPeerAppearsLater() {
        val net = Network()
        val a = net.node("a")
        val relay = net.node("relay")
        val c = net.node("c")
        val (ac, ca) = net.befriend(a, c)
        net.connect("a", "relay")
        val sent = a.engine.sendText(ac.id, "나중에 도착")!!
        net.pump()
        net.disconnect("a", "relay")
        assertTrue(c.engine.messages(ca.id).isEmpty())
        net.connect("relay", "c") // a는 이미 떠났다.
        assertEquals("나중에 도착", c.engine.messages(ca.id).single().text)
        // 수신 확인이 relay를 거쳐 a가 다시 나타나면 전달된다.
        net.connect("a", "relay")
        assertEquals(MsgStatus.DELIVERED, a.engine.messages(ac.id).single { it.id == sent.id }.status)
    }

    @Test fun messageHandedToARelayIsForwardedUntilItsReceiptArrives() {
        val net = Network()
        val a = net.node("a")
        val relay = net.node("relay")
        val c = net.node("c")
        val (ac, ca) = net.befriend(a, c)
        net.connect("a", "relay")
        val sent = a.engine.sendText(ac.id, "넘김")!!
        net.pump()
        // 받는 사람은 아직 없지만 이웃이 받아 갔다.
        assertEquals(MsgStatus.FORWARDED, a.engine.messages(ac.id).single().status)
        // 이웃이 남의 메시지를 옮기는 것은 이웃 자신의 대화와 상관없다.
        assertTrue(relay.engine.roomList().all { relay.engine.messages(it.id).isEmpty() })
        net.connect("relay", "c")
        assertEquals("넘김", c.engine.messages(ca.id).single().text)
        assertEquals(MsgStatus.DELIVERED, a.engine.messages(ac.id).single { it.id == sent.id }.status)
        // 전달된 뒤에 또 넘어가도 상태가 뒤로 가지 않는다.
        a.engine.onForwarded(sent.id)
        assertEquals(MsgStatus.DELIVERED, a.engine.messages(ac.id).single().status)
    }

    @Test fun waitingMessageIsMarkedForwardedOnceEvenAfterRestart() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (ab, _) = net.befriend(a, b)
        val sent = a.engine.sendText(ab.id, "대기")!!
        assertEquals(MsgStatus.WAITING, sent.status)
        // 앱을 다시 켜도 아직 넘기지 못한 내 메시지를 기억한다.
        val changed = mutableListOf<String>()
        val reborn = MeshEngine(a.engine.identity, a.storage, { "a" }, { net.now }, { 0 }, object : MeshEngineListener {
            override fun onMessagesChanged(roomId: String) { changed += roomId }
        })
        assertEquals(MsgStatus.WAITING, reborn.messages(ab.id).single().status)
        // 남의 패킷이 넘어간 것은 내 메시지와 상관없다.
        reborn.onForwarded("ff".repeat(MeshPacket.ID_SIZE))
        assertEquals(MsgStatus.WAITING, reborn.messages(ab.id).single().status)
        assertTrue(changed.isEmpty())
        reborn.onForwarded(sent.id)
        assertEquals(MsgStatus.FORWARDED, reborn.messages(ab.id).single().status)
        assertEquals(listOf(ab.id), changed)
        // 같은 메시지가 다른 이웃에게 또 넘어가도 다시 적거나 알리지 않는다.
        val lines = a.storage.logs.getValue(ab.id).size
        reborn.onForwarded(sent.id)
        assertEquals(lines, a.storage.logs.getValue(ab.id).size)
        assertEquals(listOf(ab.id), changed)
        val third = MeshEngine(a.engine.identity, a.storage, { "a" }, { net.now }, { 0 }, object : MeshEngineListener {})
        assertEquals(MsgStatus.FORWARDED, third.messages(ab.id).single().status)
    }

    @Test fun receiptsDoNotRewriteSavedStateButOwnMessagesDo() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (ab, ba) = net.befriend(a, b)
        net.connect("a", "b")
        val saves = b.storage.saves
        val state = b.storage.state
        a.engine.sendText(ab.id, "하나")
        a.engine.sendText(ab.id, "둘")
        net.pump()
        assertEquals(listOf("하나", "둘"), b.engine.messages(ba.id).map { it.text })
        // 받은 쪽은 수신 확인만 보냈다. 방 상태는 그대로라 통째로 다시 쓰지 않는다.
        assertEquals(saves, b.storage.saves)
        assertEquals(state, b.storage.state)
        // 수신 확인은 그대로 돌아간다.
        assertTrue(a.engine.messages(ab.id).all { it.status == MsgStatus.DELIVERED })
        // 내가 보낼 때는 순서 번호를 저장한다. 다시 켜서 보내도 번호가 뒤로 가지 않는다.
        val mine = b.engine.sendText(ba.id, "답")!!
        assertEquals(saves + 1, b.storage.saves)
        val reborn = MeshEngine(b.engine.identity, b.storage, { "b" }, { net.now }, { 0 }, object : MeshEngineListener {})
        assertTrue(reborn.sendText(ba.id, "다음")!!.seq > mine.seq)
    }

    @Test fun sendWhileIsolatedWaitsThenForwards() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (ab, ba) = net.befriend(a, b)
        val sent = a.engine.sendText(ab.id, "대기")!!
        assertEquals(MsgStatus.WAITING, sent.status)
        net.connect("a", "b")
        assertEquals("대기", b.engine.messages(ba.id).single().text)
        assertEquals(MsgStatus.DELIVERED, a.engine.messages(ab.id).single().status)
    }

    @Test fun duplicatesInALoopAreDeliveredOnce() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val c = net.node("c")
        val d = net.node("d")
        val (ad, da) = net.befriend(a, d)
        // a-b-d, a-c-d, b-c 고리
        net.connect("a", "b"); net.connect("a", "c"); net.connect("b", "c"); net.connect("b", "d"); net.connect("c", "d")
        a.engine.sendText(ad.id, "한 번만")
        net.pump()
        assertEquals(1, d.engine.messages(da.id).size)
        assertEquals(1, d.inbox.size)
    }

    @Test fun ttlLimitsHops() {
        val net = Network()
        val names = (0..13).map { "n$it" }
        val nodes = names.map(net::node)
        val (to12, at12) = net.befriend(nodes[0], nodes[12])
        val (to13, at13) = net.befriend(nodes[0], nodes[13])
        names.zipWithNext().forEach { (x, y) -> net.connect(x, y) }
        nodes[0].engine.sendText(to12.id, "열두 홉")
        nodes[0].engine.sendText(to13.id, "열세 홉")
        net.pump()
        assertEquals("열두 홉", nodes[12].engine.messages(at12.id).single().text)
        assertTrue(nodes[13].engine.messages(at13.id).isEmpty())
    }

    @Test fun storeIsBoundedAndExpires() {
        var now = 0L
        val router = MeshRouter({ _, _ -> true }, { now }, {}, config = MeshRouter.Config(maxStored = 3, retentionMs = 1000))
        repeat(5) { router.publish(MeshPacket(3, MeshCrypto.random(16), ByteArray(12), ByteArray(16))) }
        assertEquals(3, router.storedCount)
        now = 2000
        router.tick()
        assertEquals(0, router.storedCount)
    }

    @Test fun rateLimitDropsFloodButAllowsLaterRetry() {
        var now = 0L
        val received = mutableListOf<MeshPacket>()
        val router = MeshRouter({ _, _ -> true }, { now }, { received += it }, config = MeshRouter.Config(burstPerLink = 2.0, refillPerSecond = 1.0))
        router.linkUp("x")
        val packets = List(3) { MeshPacket(1, MeshCrypto.random(16), ByteArray(12), ByteArray(16)) }
        packets.forEach {
            val frame = LinkFrame.packet(it.encode())
            val r = ByteReader(frame)
            router.onFrame("x", r.u8(), r)
        }
        assertEquals(2, received.size)
        now += 2000
        val r = ByteReader(LinkFrame.packet(packets[2].encode()))
        router.onFrame("x", r.u8(), r)
        assertEquals(3, received.size)
    }

    @Test fun anonymousLinksShareABudgetAndAnAuthenticatedPeerKeepsItsOwnAllowance() {
        var count = 0
        val router = MeshRouter({ _, _ -> true }, { 0L }, { count++ },
            config = MeshRouter.Config(burstPerLink = 1.0), verifiedLink = { it == "friend" })
        for (id in listOf("stranger1", "stranger2", "friend")) {
            router.linkUp(id)
            val frame = ByteReader(LinkFrame.packet(MeshPacket(1, MeshCrypto.random(16),
                ByteArray(12), ByteArray(16)).encode()))
            router.onFrame(id, frame.u8(), frame)
            router.linkDown(id)
        }
        assertEquals(2, count)
    }

    @Test fun relayStoreSurvivesRestart() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (ab, ba) = net.befriend(a, b)
        a.engine.sendText(ab.id, "재시작 후 전달")
        val restarted = net.node("restarted")
        restarted.router.restore(a.router.snapshot())
        assertEquals(1, restarted.router.storedCount)
        net.connect("restarted", "b")
        assertEquals("재시작 후 전달", b.engine.messages(ba.id).single().text)
    }

    // ---------- 위조·변조 방어 ----------

    private fun craft(room: Room, sender: Identity, kind: Int, body: ByteArray, signer: Identity = sender, roomIdOverride: ByteArray? = null, type: Int = MeshPacket.TYPE_ROOM): MeshPacket {
        val msgId = MeshCrypto.random(16)
        val nonce = MeshCrypto.random(12)
        val shell = MeshPacket(3, msgId, nonce, ByteArray(16), type = type)
        val unsigned = InnerMessage(sender.publicKey, "공격자", 1L, 1, kind, roomIdOverride ?: room.id.unhex(), body)
        val signed = unsigned.withSignature(signer.sign(unsigned.signedBytes(shell.aad())))
        return MeshPacket(3, msgId, nonce, MeshCrypto.seal(room.key, nonce, shell.aad(), signed.encode()), type = type)
    }

    @Test fun forgedSignatureIsDropped() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (ab, ba) = net.befriend(a, b)
        b.engine.onPacket(craft(ab, a.engine.identity, MessageKind.TEXT, "위조".toByteArray(), signer = Identity.generate()))
        assertTrue(b.engine.messages(ba.id).isEmpty())
    }

    @Test fun dmFromSomeoneElseWithLeakedKeyIsDropped() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (ab, ba) = net.befriend(a, b)
        val intruder = Identity.generate()
        b.engine.onPacket(craft(ab, intruder, MessageKind.TEXT, "사칭".toByteArray()))
        assertTrue(b.engine.messages(ba.id).isEmpty())
    }

    @Test fun messageReplayedIntoAnotherRoomIsDropped() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (ab, ba) = net.befriend(a, b)
        val other = b.engine.joinPublic("다른방")
        val forged = craft(other, a.engine.identity, MessageKind.TEXT, "옮김".toByteArray(), roomIdOverride = ab.id.unhex())
        b.engine.onPacket(forged)
        assertTrue(b.engine.messages(other.id).isEmpty())
        assertTrue(b.engine.messages(ba.id).isEmpty())
    }

    @Test fun replayOfSamePacketIsIgnoredEvenAfterRestart() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (ab, ba) = net.befriend(a, b)
        val packet = craft(ab, a.engine.identity, MessageKind.TEXT, "한번".toByteArray())
        b.engine.onPacket(packet)
        b.engine.onPacket(packet)
        assertEquals(1, b.engine.messages(ba.id).size)
        val reborn = MeshEngine(b.engine.identity, b.storage, { "b" }, { net.now }, { 0 }, object : MeshEngineListener {})
        reborn.onPacket(packet)
        assertEquals(1, reborn.messages(ba.id).size)
    }

    // ---------- 친구 관리 ----------

    @Test fun friendAliasMemoAndFavoriteStayLocalAndSurviveRenameRepairAndRestart() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (ab, ba) = net.befriend(a, b)
        net.connect("a", "b")
        assertTrue(a.engine.updateFriend(ab.id, "  조장 ", "구급상자 있음", true))
        val edited = a.engine.room(ab.id)!!
        assertEquals("조장", edited.displayName)
        assertEquals("b", edited.name)
        assertEquals("구급상자 있음", edited.memo)
        assertTrue(edited.favorite)
        // 상대에게는 아무것도 가지 않는다.
        assertEquals(null, b.engine.room(ba.id)!!.alias)

        // 상대가 이름을 바꾸면 원래 이름은 따라가지만 별명은 그대로다.
        b.nick = "새이름"
        b.engine.sendText(ba.id, "안녕")
        net.pump()
        assertEquals("새이름", a.engine.room(ab.id)!!.name)
        assertEquals("조장", a.engine.room(ab.id)!!.displayName)

        // 다시 친구 추가를 해도 별명·메모·즐겨찾기를 지키고, 다시 열어도 남는다.
        a.engine.addContact(PairResult(PairPeer(b.engine.identity.publicKey, "b"), MeshCrypto.random(32)))
        val reborn = MeshEngine(a.engine.identity, a.storage, { "a" }, { net.now }, { 0 }, object : MeshEngineListener {})
        val kept = reborn.room(ab.id)!!
        assertEquals("조장", kept.alias)
        assertEquals("구급상자 있음", kept.memo)
        assertTrue(kept.favorite)

        // 빈 별명은 별명을 지운다. 그룹·공개 방은 고칠 수 없다.
        assertTrue(reborn.updateFriend(ab.id, " ", "", false))
        assertEquals("b", reborn.room(ab.id)!!.displayName)
        val pub = reborn.joinPublic("모임")
        assertFalse(reborn.updateFriend(pub.id, "x", "", true))
    }

    @Test fun deviceRoomStaysOutOfFriendsUntilBefriended() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val c = net.node("c")
        // 보조 디바이스 연결로만 맺은 방은 device 로 남고, 다시 열어도 그대로다.
        val dev = a.engine.addContact(PairResult(PairPeer(b.engine.identity.publicKey, "b"), MeshCrypto.random(32)), device = true)
        assertTrue(dev.device)
        val reborn = MeshEngine(a.engine.identity, a.storage, { "a" }, { net.now }, { 0 }, object : MeshEngineListener {})
        assertTrue(reborn.room(dev.id)!!.device)
        // 같은 상대를 친구로 다시 맺으면 친구 방이 된다.
        assertFalse(reborn.addContact(PairResult(PairPeer(b.engine.identity.publicKey, "b"), MeshCrypto.random(32))).device)
        // 이미 친구인 상대를 보조 디바이스로 맺어도 친구 방은 친구 방으로 남는다.
        val friend = reborn.addContact(PairResult(PairPeer(c.engine.identity.publicKey, "c"), MeshCrypto.random(32)))
        assertFalse(reborn.addContact(PairResult(PairPeer(c.engine.identity.publicKey, "c"), MeshCrypto.random(32)), device = true).device)
        assertFalse(reborn.room(friend.id)!!.device)
    }

    @Test fun sosIsOnlyAcceptedInSosRoomAndChatNotInSosRoom() {
        val net = Network()
        val b = net.node("b")
        val intruder = Identity.generate()
        val sosRoom = b.engine.room(b.engine.sosRoomId())!!
        b.engine.onPacket(craft(sosRoom, intruder, MessageKind.TEXT, "일반".toByteArray()))
        assertTrue(b.engine.messages(sosRoom.id).isEmpty())
        val pub = b.engine.joinPublic("채널")
        b.engine.onPacket(craft(pub, intruder, MessageKind.SOS, MeshEngine.encodeLocationBody(1.0, 2.0, "x")))
        assertTrue(b.engine.messages(pub.id).isEmpty())
    }

    @Test fun garbageReusingAMessageIdDoesNotBlockTheRealPacket() {
        val received = mutableListOf<MeshPacket>()
        val router = MeshRouter({ _, _ -> true }, { 0L }, { received += it })
        router.linkUp("x")
        val id = MeshCrypto.random(16)
        val real = MeshPacket(3, id, ByteArray(12), ByteArray(16) { 1 })
        val garbage = MeshPacket(3, id, ByteArray(12), ByteArray(16) { 2 })
        listOf(garbage, real, real).forEach {
            val r = ByteReader(LinkFrame.packet(it.encode()))
            router.onFrame("x", r.u8(), r)
        }
        assertEquals(2, received.size)
        assertArrayEquals(real.ciphertext, received.last().ciphertext)
    }

    @Test fun nonCanonicalGroupIdFromContactIsRejected() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (toB, _) = net.befriend(a, b)
        val before = b.engine.roomList().size
        val key = java.util.Base64.getEncoder().encodeToString(MeshCrypto.random(32))
        val me = a.engine.identity.publicHex
        val you = b.engine.identity.publicHex
        val body = """{"id":"${"AB".repeat(InnerMessage.ROOM_ID_SIZE)}","name":"x","owner":"$me","keyVersion":1,"rosterVersion":1,"key":"$key","members":[{"pub":"$you","nick":"v"}]}"""
        b.engine.onPacket(craft(toB, a.engine.identity, MessageKind.GROUP_KEY, body.toByteArray()))
        assertEquals(before, b.engine.roomList().size)
    }

    @Test fun builtInPublicChannelsAlwaysExistAndCannotBeDeleted() {
        val net = Network()
        val a = net.node("a")
        val sos = a.engine.room(a.engine.sosRoomId())!!
        val lobby = a.engine.room(RoomIds.DEFAULT_ID)!!
        assertEquals(RoomVisibility.PUBLIC, sos.visibility)
        assertEquals(RoomVisibility.PUBLIC, lobby.visibility)
        assertTrue(sos.isBuiltIn && lobby.isBuiltIn)
        // 앱이 속으로 쓰는 채널처럼 "__" 로 시작하지만 대화방 목록에는 보여야 한다.
        assertFalse(lobby.isInternal)
        a.engine.deleteRoom(lobby.id)
        a.engine.deleteRoom(sos.id)
        assertNotNull(a.engine.room(RoomIds.DEFAULT_ID))
        assertNotNull(a.engine.room(a.engine.sosRoomId()))
        // 다시 열어도(저장된 상태에서 불러와도) 하나씩만 있다.
        val again = net.Node("a2", storage = a.storage, identity = a.engine.identity)
        assertEquals(1, again.engine.roomList().count { it.id == RoomIds.DEFAULT_ID })
    }

    @Test fun publicDefaultChannelCarriesTextBetweenStrangers() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        net.connect("a", "b")
        assertNotNull(a.engine.sendText(RoomIds.DEFAULT_ID, "hello"))
        net.pump()
        assertEquals("hello", b.engine.messages(RoomIds.DEFAULT_ID).single().text)
    }

    @Test fun roomVisibilityMatchesKind() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (toB, _) = net.befriend(a, b)
        assertEquals(RoomVisibility.DIRECT, toB.visibility)
        val group = a.engine.createGroup("g")
        assertEquals(RoomVisibility.PRIVATE_GROUP, group.visibility)
        assertFalse(group.isBuiltIn)
        assertEquals(RoomVisibility.PUBLIC, a.engine.joinPublic("camp").visibility)
    }

    @Test fun strangerSosFloodIsLimitedButContactsAndLaterMessagesGetThrough() {
        val net = Network()
        val b = net.node("b")
        val friend = net.node("friend")
        net.befriend(b, friend)
        val sos = b.engine.room(b.engine.sosRoomId())!!
        fun flood(from: Identity) = b.engine.onPacket(craft(sos, from, MessageKind.SOS, MeshEngine.encodeLocationBody(null, null, "x")))
        repeat(200) { flood(Identity.generate()) }
        assertEquals(20, b.engine.messages(sos.id).size)
        flood(friend.engine.identity)
        assertEquals(21, b.engine.messages(sos.id).size)
        net.now += 60_000
        flood(Identity.generate())
        assertEquals(22, b.engine.messages(sos.id).size)
    }

    @Test fun openRoomHistoryIsTrimmedInBatches() {
        val net = Network()
        val b = net.node("b")
        val friend = net.node("friend")
        net.befriend(b, friend)
        val channel = b.engine.joinPublic("채널")
        fun receive(count: Int) = repeat(count) {
            b.engine.onPacket(craft(channel, friend.engine.identity, MessageKind.TEXT, "m".toByteArray()))
        }
        receive(MeshEngine.MAX_MESSAGES_OPEN_ROOM + 50)
        assertEquals(MeshEngine.MAX_MESSAGES_OPEN_ROOM + 50, b.engine.messages(channel.id).size)
        receive(1)
        assertEquals(MeshEngine.MAX_MESSAGES_OPEN_ROOM, b.engine.messages(channel.id).size)
        assertEquals(MeshEngine.MAX_MESSAGES_OPEN_ROOM, b.storage.logs[channel.id]!!.size)
    }

    @Test(expected = org.json.JSONException::class)
    fun unreadableStateStopsTheEngineInsteadOfBeingOverwritten() {
        val net = Network()
        val a = net.node("a")
        a.storage.state = """{"nextSeq":1,"rooms":[{"id":"broken"}]}"""
        MeshEngine(a.engine.identity, a.storage, { "a" }, { net.now }, { 0 }, object : MeshEngineListener {})
    }

    @Test fun invalidCoordinatesAreRejected() {
        assertNull(MeshEngine.decodeLocationBody(MeshEngine.encodeLocationBody(200.0, 2.0, "")))
        assertNull(MeshEngine.decodeLocationBody(MeshEngine.encodeLocationBody(Double.NaN, 2.0, "")))
        assertEquals("메모", MeshEngine.decodeLocationBody(MeshEngine.encodeLocationBody(37.5, 127.0, "메모"))!!.first)
    }

    @Test fun sosFromStrangerIsDeliveredButMarkedUntrusted() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        net.connect("a", "b")
        a.engine.sendSos("도와주세요", 37.5, 127.0)
        net.pump()
        val got = b.inbox.single()
        assertEquals(MessageKind.SOS, got.kind)
        assertFalse(got.trusted)
        assertEquals(37.5, got.lat!!, 0.0)
    }

    // ---------- 그룹 ----------

    private fun groupFixture(): Triple<Network, Network.Node, List<Network.Node>> {
        val net = Network()
        val owner = net.node("owner")
        val members = listOf(net.node("m1"), net.node("m2"))
        members.forEach { net.befriend(owner, it); net.connect("owner", it.name) }
        return Triple(net, owner, members)
    }

    private fun dmId(a: Network.Node, b: Network.Node) = RoomIds.dm(a.engine.identity.publicKey, b.engine.identity.publicKey)

    @Test fun newlyInvitedMemberCannotOpenPreviousGroupTraffic() {
        val (_, owner, members) = groupFixture()
        val room = owner.engine.createGroup("camp")
        owner.engine.addMember(room.id, dmId(owner, members[0]))
        val firstKey = owner.engine.room(room.id)!!.key
        owner.engine.addMember(room.id, dmId(owner, members[1]))
        assertFalse(firstKey.contentEquals(owner.engine.room(room.id)!!.key))
    }

    @Test fun durableDirectMessagesSurviveReorderingAndRestartWithoutStoringPairRoot() {
        val a = Identity.generate()
        val b = Identity.generate()
        val root = MeshCrypto.random(32)
        val outbound = arrayListOf<MeshPacket>()
        val senderStorage = MemoryStorage()
        val receiverStorage = MemoryStorage()
        fun engine(self: Identity, storage: MeshStorage, sink: (MeshPacket) -> Int) =
            MeshEngine(self, storage, { "user" }, { 10L }, sink, object : MeshEngineListener {})
        val sender = engine(a, senderStorage) { outbound.add(it); 0 }
        val receiver = engine(b, receiverStorage) { 0 }
        val room = sender.addContact(PairResult(PairPeer(b.publicKey, "b", true), root))
        receiver.addContact(PairResult(PairPeer(a.publicKey, "a", true), root))
        sender.sendText(room.id, "first")
        sender.sendText(room.id, "second")
        assertTrue(room.directChain)
        assertFalse(senderStorage.state!!.contains(java.util.Base64.getEncoder().encodeToString(root)))
        val second = outbound[1]
        assertNull(MeshCrypto.open(room.key, second.nonce, second.aad(), second.ciphertext))
        val damaged = second.ciphertext.clone().apply { this[0] = (this[0].toInt() xor 1).toByte() }
        receiver.onPacket(MeshPacket(second.ttl, second.msgId, second.nonce, damaged))
        assertTrue(receiver.messages(room.id).isEmpty())
        receiver.onPacket(second)
        val restored = engine(b, receiverStorage) { 0 }
        restored.onPacket(outbound[0])
        restored.onPacket(second)
        assertEquals(listOf("first", "second"), restored.messages(room.id).map { it.text })
        val after = engine(a, senderStorage) { outbound.add(it); 0 }
        after.sendText(room.id, "third")
        restored.onPacket(outbound.last())
        assertEquals("third", restored.messages(room.id).last().text)
    }

    @Test fun groupInviteDeliversKeyAndMessagesReachAllMembers() {
        val (net, owner, members) = groupFixture()
        val group = owner.engine.createGroup("캠프")
        members.forEach { owner.engine.addMember(group.id, dmId(owner, it)) }
        net.pump()
        members.forEach { assertEquals("캠프", it.engine.room(group.id)?.name) }
        members[0].engine.sendText(group.id, "안녕")
        net.pump()
        val received = members[1].engine.messages(group.id).single()
        assertEquals("안녕", received.text)
        assertTrue(received.trusted)
        assertEquals("안녕", owner.engine.messages(group.id).single().text)
    }

    @Test fun removedMemberCannotReadNewMessagesAndRoomCloses() {
        val (net, owner, members) = groupFixture()
        val group = owner.engine.createGroup("캠프")
        members.forEach { owner.engine.addMember(group.id, dmId(owner, it)) }
        net.pump()
        val oldKey = owner.engine.room(group.id)!!.key
        owner.engine.removeMember(group.id, members[1].engine.identity.publicHex)
        net.pump()
        assertFalse(oldKey.contentEquals(owner.engine.room(group.id)!!.key))
        assertArrayEquals(owner.engine.room(group.id)!!.key, members[0].engine.room(group.id)!!.key)
        assertTrue(members[1].engine.room(group.id)!!.closed)
        owner.engine.sendText(group.id, "새 비밀")
        net.pump()
        assertEquals(1, members[0].engine.messages(group.id).size)
        assertTrue(members[1].engine.messages(group.id).isEmpty())
        assertNull(members[1].engine.sendText(group.id, "못 보냄"))
    }

    @Test fun onlyOwnerCanChangeRoster() {
        val (net, owner, members) = groupFixture()
        val group = owner.engine.createGroup("캠프")
        members.forEach { owner.engine.addMember(group.id, dmId(owner, it)) }
        net.pump()
        val attacker = members[0]
        val victim = members[1]
        val room = attacker.engine.room(group.id)!!
        val fakeRoster = """{"rosterVersion":99,"members":[]}""".toByteArray()
        victim.engine.onPacket(craft(room, attacker.engine.identity, MessageKind.ROSTER, fakeRoster))
        assertEquals(3, victim.engine.room(group.id)!!.members.size)
    }

    @Test fun contactCannotHijackAnExistingGroupViaKeyMessage() {
        val (net, owner, members) = groupFixture()
        val group = owner.engine.createGroup("캠프")
        members.forEach { owner.engine.addMember(group.id, dmId(owner, it)) }
        net.pump()
        val attacker = net.node("attacker")
        val victim = members[0]
        val (toVictim, _) = net.befriend(attacker, victim)
        val evilKey = java.util.Base64.getEncoder().encodeToString(MeshCrypto.random(32))
        val body = """{"id":"${group.id}","name":"탈취","owner":"${attacker.engine.identity.publicHex}","keyVersion":99,"rosterVersion":99,"key":"$evilKey","members":[{"pub":"${victim.engine.identity.publicHex}","nick":"v"}]}"""
        victim.engine.onPacket(craft(toVictim, attacker.engine.identity, MessageKind.GROUP_KEY, body.toByteArray()))
        assertEquals("캠프", victim.engine.room(group.id)!!.name)
        assertEquals(owner.engine.identity.publicHex, victim.engine.room(group.id)!!.ownerPub)
    }

    @Test fun nonMemberSpeakerInGroupIsMarkedUntrusted() {
        val (net, owner, members) = groupFixture()
        val group = owner.engine.createGroup("캠프")
        members.forEach { owner.engine.addMember(group.id, dmId(owner, it)) }
        net.pump()
        val room = members[0].engine.room(group.id)!!
        members[0].engine.onPacket(craft(room, Identity.generate(), MessageKind.TEXT, "침입".toByteArray()))
        assertFalse(members[0].engine.messages(group.id).single().trusted)
    }

    // ---------- 저장·순서 ----------

    @Test fun stateAndMessagesSurviveRestart() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (ab, _) = net.befriend(a, b)
        net.connect("a", "b")
        a.engine.sendText(ab.id, "기억")
        net.pump()
        val reborn = MeshEngine(a.engine.identity, a.storage, { "a" }, { net.now }, { 0 }, object : MeshEngineListener {})
        assertEquals("기억", reborn.messages(ab.id).single().text)
        assertEquals(MsgStatus.DELIVERED, reborn.messages(ab.id).single().status)
        assertTrue(reborn.isContact(b.engine.identity.publicHex))
        val next = reborn.sendText(ab.id, "다음")!!
        assertTrue(next.seq > reborn.messages(ab.id).first().seq)
    }

    @Test fun outOfOrderMessagesFromSameSenderAreReordered() {
        val list = mutableListOf<ChatMessage>()
        fun m(id: String, from: String, seq: Int) = ChatMessage(id, "r", from, "n", 0, seq, MessageKind.TEXT, id)
        MessageOrder.insert(list, m("a2", "A", 2))
        MessageOrder.insert(list, m("b1", "B", 1))
        MessageOrder.insert(list, m("a1", "A", 1))
        assertEquals(listOf("a1", "a2", "b1"), list.map { it.id })
    }

    // ---------- 장소 · 동선 · 사진 첨부 ----------

    @Test fun placeRouteAndImageArriveAndSurviveRestart() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (ab, ba) = net.befriend(a, b)
        net.connect("a", "b")
        val route = List(40) { 37.5 + it * 0.0001 to 127.0 + it * 0.0002 }
        val image = ByteArray(MeshEngine.MAX_IMAGE_BYTES) { (it * 7).toByte() }
        assertNotNull(a.engine.sendPlace(ab.id, "우물", "물", 37.123456, 127.654321))
        assertNotNull(a.engine.sendRoute(ab.id, "하산길", route))
        assertNotNull(a.engine.sendImage(ab.id, "다리 붕괴", image))
        net.pump()
        val got = b.engine.messages(ba.id)
        assertEquals(listOf(MessageKind.PLACE, MessageKind.ROUTE, MessageKind.IMAGE), got.map { it.kind })
        assertEquals("물\n우물", got[0].text)
        assertEquals(37.123456, got[0].lat!!, 1e-9)
        assertEquals("하산길", got[1].text)
        val decoded = MeshEngine.decodeRouteBody(got[1].data!!)!!
        assertEquals(40, decoded.second.size)
        assertEquals(route.last().first, decoded.second.last().first, 1e-6)
        assertEquals("다리 붕괴", got[2].text)
        assertTrue(image.contentEquals(got[2].data!!))
        val reborn = MeshEngine(b.engine.identity, b.storage, { "b" }, { net.now }, { 0 }, object : MeshEngineListener {})
        assertTrue(image.contentEquals(reborn.messages(ba.id)[2].data!!))
        assertEquals(40, MeshEngine.decodeRouteBody(reborn.messages(ba.id)[1].data!!)!!.second.size)
    }

    @Test fun attachmentLimitsAreEnforced() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (ab, _) = net.befriend(a, b)
        assertNull(a.engine.sendImage(ab.id, "", ByteArray(MeshEngine.MAX_IMAGE_BYTES + 1)))
        assertNull(a.engine.sendImage(ab.id, "", ByteArray(0)))
        assertNull(a.engine.sendRoute(ab.id, "한 점", listOf(1.0 to 1.0)))
        // 점이 아주 많아도 솎아서 패킷 한 개에 들어가야 한다.
        val huge = List(5000) { 10.0 + it * 1e-5 to 20.0 }
        val body = MeshEngine.encodeRouteBody("긴 동선", huge)!!
        assertTrue(body.size < 2500)
        val back = MeshEngine.decodeRouteBody(body)!!.second
        assertEquals(MeshEngine.MAX_ROUTE_POINTS, back.size)
        assertEquals(huge.first().first, back.first().first, 1e-6)
        assertEquals(huge.last().first, back.last().first, 1e-6)
        assertNotNull(a.engine.sendRoute(ab.id, "긴 동선", huge))
    }

    private fun photoBytes(size: Int) = ByteArray(size) { (it * 31 + it / 7).toByte() }

    @Test fun photoIsSplitIntoPartsAndReassembled() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (ab, ba) = net.befriend(a, b)
        net.connect("a", "b")
        val image = photoBytes(MeshEngine.MAX_PHOTO_BYTES)
        val sent = a.engine.sendPhoto(ab.id, "다리 붕괴", image, PhotoFormat.HEIC)!!
        net.pump()
        val got = b.engine.messages(ba.id).single()
        assertEquals(MessageKind.IMAGE, got.kind)
        assertEquals("다리 붕괴", got.text)
        assertTrue(image.contentEquals(got.data!!))
        assertEquals(sent.id, got.id)
        // 1:1 방에서는 첫 조각의 ID로 수신 확인이 돌아온다.
        assertEquals(MsgStatus.DELIVERED, a.engine.messages(ab.id).single().status)
        val reborn = MeshEngine(b.engine.identity, b.storage, { "b" }, { net.now }, { 0 }, object : MeshEngineListener {})
        assertTrue(image.contentEquals(reborn.messages(ba.id).single().data!!))
    }

    private fun amrBytes(size: Int) = "#!AMR\n".toByteArray() + photoBytes(size - 6)

    @Test fun voiceMemoTravelsAsPartsAndKeepsItsKind() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (ab, ba) = net.befriend(a, b)
        net.connect("a", "b")
        val audio = amrBytes(9000)
        val sent = a.engine.sendVoice(ab.id, "0:14", audio)!!
        assertEquals(MessageKind.VOICE, sent.kind)
        net.pump()
        val got = b.engine.messages(ba.id).single()
        assertEquals(MessageKind.VOICE, got.kind)
        assertEquals("0:14", got.text)
        assertTrue(audio.contentEquals(got.data!!))
        assertEquals(MsgStatus.DELIVERED, a.engine.messages(ab.id).single().status)
        val reborn = MeshEngine(b.engine.identity, b.storage, { "b" }, { net.now }, { 0 }, object : MeshEngineListener {})
        assertEquals(MessageKind.VOICE, reborn.messages(ba.id).single().kind)
    }

    @Test fun voiceMustBeAmrAndPhotoCannotUseAmrFormat() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (ab, _) = net.befriend(a, b)
        assertNull(a.engine.sendVoice(ab.id, "", photoBytes(3000)))
        assertNull(a.engine.sendVoice(ab.id, "", amrBytes(MeshEngine.MAX_PHOTO_BYTES + 1)))
        assertNull(a.engine.sendPhoto(ab.id, "", amrBytes(3000), PhotoFormat.AMR))
    }

    @Test fun photoStopsAfterSevenHopsButTextGoesFurther() {
        val net = Network()
        val nodes = (0..9).map { net.node("n$it") }
        val rooms = nodes.map { it.engine.joinPublic("사진방") }
        (0..8).forEach { net.connect("n$it", "n${it + 1}") }
        assertNotNull(nodes[0].engine.sendPhoto(rooms[0].id, "", photoBytes(5000), PhotoFormat.WEBP))
        nodes[0].engine.sendText(rooms[0].id, "글")
        net.pump()
        fun images(i: Int) = nodes[i].engine.messages(rooms[i].id).filter { it.kind == MessageKind.IMAGE }
        assertEquals(1, images(7).size)
        assertTrue(images(8).isEmpty())
        assertTrue(images(9).isEmpty())
        assertEquals("글", nodes[9].engine.messages(rooms[9].id).single { it.kind == MessageKind.TEXT }.text)
    }

    @Test fun photoWaitsForFastLinkAndTextIsNotHeldBack() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (ab, ba) = net.befriend(a, b)
        net.slowLinks += "a" to "b"
        net.connect("a", "b")
        val image = photoBytes(6000)
        a.engine.sendPhoto(ab.id, "", image, PhotoFormat.WEBP)
        a.engine.sendText(ab.id, "글")
        net.pump()
        assertEquals(listOf(MessageKind.TEXT), b.engine.messages(ba.id).map { it.kind })
        // 링크가 1M 으로 바뀌면 쌓아 둔 조각이 넘어간다.
        net.slowLinks -= "a" to "b"
        a.router.refreshLink("b")
        net.pump()
        val images = b.engine.messages(ba.id).filter { it.kind == MessageKind.IMAGE }
        assertEquals(1, images.size)
        assertTrue(image.contentEquals(images.single().data!!))
    }

    @Test fun photoLimitsAndForgedPartsAreRejected() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (ab, ba) = net.befriend(a, b)
        assertNull(a.engine.sendPhoto(ab.id, "", ByteArray(MeshEngine.MAX_PHOTO_BYTES + 1), PhotoFormat.HEIC))
        assertNull(a.engine.sendPhoto(ab.id, "", ByteArray(0), PhotoFormat.HEIC))
        assertNull(a.engine.sendPhoto(ab.id, "", ByteArray(10), 9))
        assertNull(a.engine.sendPhoto(a.engine.sosRoomId(), "", ByteArray(10), PhotoFormat.WEBP))
        // 사진 조각이 아닌 내용을 사진 타입 패킷에 실으면 홉·PHY 제한을 피해 가므로 버린다.
        val roomPacket = craft(ab, a.engine.identity, MessageKind.IMAGE_PART, ByteArray(20))
        b.engine.onPacket(roomPacket)
        assertTrue(b.engine.messages(ba.id).isEmpty())
        // 조각 수가 상한을 넘거나 인덱스가 범위를 벗어난 조각은 버린다.
        val tooMany = ByteWriter().bytes(ByteArray(8)).u8(0).u8(MeshEngine.MAX_PHOTO_PARTS + 1).u8(PhotoFormat.HEIC).bytes(ByteArray(10)).toByteArray()
        b.engine.onPacket(craft(ab, a.engine.identity, MessageKind.IMAGE_PART, tooMany, type = MeshPacket.TYPE_PHOTO))
        val badIndex = ByteWriter().bytes(ByteArray(8)).u8(3).u8(2).u8(PhotoFormat.HEIC).bytes(ByteArray(10)).toByteArray()
        b.engine.onPacket(craft(ab, a.engine.identity, MessageKind.IMAGE_PART, badIndex, type = MeshPacket.TYPE_PHOTO))
        assertTrue(b.engine.messages(ba.id).isEmpty())
    }

    @Test fun attachmentsAreRefusedInSosRoomAndBadBodiesAreRejected() {
        val net = Network()
        val a = net.node("a")
        val sos = a.engine.sosRoomId()
        assertNull(a.engine.sendPlace(sos, "x", "기본", 1.0, 1.0))
        assertNull(a.engine.sendImage(sos, "", ByteArray(10)))
        assertNull(MeshEngine.decodeRouteBody(byteArrayOf(0, 0, 0)))
        assertNull(MeshEngine.decodeImageBody(ByteArray(0)))
        // 범위를 벗어난 위도는 거절
        val bad = ByteWriter().lp8("x".toByteArray()).u16(2).u32(Int.MAX_VALUE).u32(0).u32(0).u32(0).toByteArray()
        assertNull(MeshEngine.decodeRouteBody(bad))
    }

    // ---------- 이름 변경 반영 · 메시지 삭제 ----------

    @Test fun renamedSenderIsUpdatedLocallyWithoutExtraTraffic() {
        val net = Network()
        val a = net.node("a").also { it.nick = "철수" }
        val b = net.node("b")
        val (ab, ba) = net.befriend(a, b)
        net.connect("a", "b")
        val before = net.delivered
        a.engine.sendText(ab.id, "1")
        net.pump()
        val perMessage = net.delivered - before
        assertEquals("철수", b.engine.messages(ba.id).single().senderNick)

        a.nick = "영희"
        val beforeRename = net.delivered
        a.engine.sendText(ab.id, "2")
        net.pump()
        assertEquals(perMessage, net.delivered - beforeRename) // 이름 변경 때문에 늘어난 전송은 없다.
        assertEquals(listOf("영희", "영희"), b.engine.messages(ba.id).map { it.senderNick })
        assertEquals("영희", b.engine.room(ba.id)?.name)
    }

    @Test fun renameAppliesToEveryMessageOfTheSameIdentityButNotToOtherPeople() {
        val net = Network()
        val hub = net.node("hub")
        val x = net.Node("x", nick = "민수").also { net.nodes["x"] = it }
        val y = net.Node("y", nick = "민수").also { net.nodes["y"] = it }
        val rx = x.engine.joinPublic("모임")
        y.engine.joinPublic("모임")
        val rh = hub.engine.joinPublic("모임")
        net.connect("hub", "x")
        net.connect("hub", "y")
        x.engine.sendText(rx.id, "x1")
        y.engine.sendText(rx.id, "y1")
        net.pump()
        x.nick = "민수(새)"
        x.engine.sendText(rx.id, "x2")
        net.pump()
        val byText = hub.engine.messages(rh.id).associate { it.text to it.senderNick }
        assertEquals("민수(새)", byText["x1"])
        assertEquals("민수(새)", byText["x2"])
        assertEquals("민수", byText["y1"]) // 이름만 같은 다른 사람(다른 키)은 건드리지 않는다.
    }

    @Test fun lateArrivingOldMessageDoesNotRevertTheNewName() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (_, rb) = net.befriend(a, b)
        val sent = mutableListOf<MeshPacket>()
        var nick = "철수"
        val sender = MeshEngine(a.engine.identity, MemoryStorage(), { nick }, { net.now }, { sent += it; 0 }, object : MeshEngineListener {})
        sender.addContact(PairResult(PairPeer(b.engine.identity.publicKey, "b"), rb.key))
        sender.sendText(rb.id, "옛")
        net.now += 10_000
        nick = "영희"
        sender.sendText(rb.id, "새")
        b.engine.onPacket(sent[1])
        b.engine.onPacket(sent[0])
        assertEquals(setOf("영희"), b.engine.messages(rb.id).map { it.senderNick }.toSet())
        assertEquals("영희", b.engine.room(rb.id)?.name)
    }

    @Test fun renamedNameSurvivesRestartAndFixesOlderLogLines() {
        val net = Network()
        val a = net.node("a").also { it.nick = "철수" }
        val b = net.node("b")
        val (ab, ba) = net.befriend(a, b)
        net.connect("a", "b")
        a.engine.sendText(ab.id, "1")
        net.pump()
        net.now += 5_000
        a.nick = "영희"
        a.engine.sendText(ab.id, "2")
        net.pump()
        val reborn = MeshEngine(b.engine.identity, b.storage, { "b" }, { net.now }, { 0 }, object : MeshEngineListener {})
        assertEquals(listOf("영희", "영희"), reborn.messages(ba.id).map { it.senderNick })
        assertEquals("영희", reborn.room(ba.id)?.name)
    }

    @Test fun groupMemberListFollowsTheNewNameAndOwnerRosterDoesNotRevertIt() {
        val (net, owner, members) = groupFixture()
        val group = owner.engine.createGroup("캠프")
        members.forEach { owner.engine.addMember(group.id, dmId(owner, it)) }
        net.pump()
        members[0].nick = "새이름"
        members[0].engine.sendText(group.id, "안녕")
        net.pump()
        val pub = members[0].engine.identity.publicHex
        assertEquals("새이름", members[1].engine.room(group.id)!!.members.first { it.pubHex == pub }.nick)
        assertEquals("새이름", owner.engine.room(group.id)!!.members.first { it.pubHex == pub }.nick)
    }

    @Test fun deletedMessageStaysGoneAfterRestartEvenIfRelayedAgain() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (_, rb) = net.befriend(a, b)
        val sent = mutableListOf<MeshPacket>()
        val sender = MeshEngine(a.engine.identity, MemoryStorage(), { "a" }, { net.now }, { sent += it; 0 }, object : MeshEngineListener {})
        sender.addContact(PairResult(PairPeer(b.engine.identity.publicKey, "b"), rb.key))
        sender.sendText(rb.id, "지울 것")
        sender.sendText(rb.id, "남길 것")
        b.engine.onPacket(sent[0])
        b.engine.onPacket(sent[1])
        val doomed = b.engine.messages(rb.id).first { it.text == "지울 것" }
        assertTrue(b.engine.deleteMessage(rb.id, doomed.id))
        assertFalse(b.engine.deleteMessage(rb.id, doomed.id))
        assertEquals(listOf("남길 것"), b.engine.messages(rb.id).map { it.text })

        val reborn = MeshEngine(b.engine.identity, b.storage, { "b" }, { net.now }, { 0 }, object : MeshEngineListener {})
        assertEquals(listOf("남길 것"), reborn.messages(rb.id).map { it.text })
        reborn.onPacket(sent[0]) // 이웃이 같은 패킷을 다시 중계해도 되살아나지 않는다.
        assertEquals(listOf("남길 것"), reborn.messages(rb.id).map { it.text })
    }

    @Test fun nickIsSanitizedAndBounded() {
        assertEquals("이름 없음", sanitizeNick("  "))
        assertFalse(sanitizeNick("a‮b\n").contains('‮'))
        assertTrue(sanitizeNick("가".repeat(100)).toByteArray().size <= InnerMessage.MAX_NICK_BYTES)
    }
}

class PairingTest {
    private val now = longArrayOf(0L)
    private val clock = { now[0] }

    private class Run(val hostOut: PairResult?, val guestOut: PairResult?, val hostFailure: PairFailure?, val guestFailure: PairFailure?, val approval: PairPeer?)

    private fun exchange(host: PairingHostSession, guest: PairingGuestSession, approve: Boolean = true): Run {
        var hostResult: PairResult? = null
        var guestResult: PairResult? = null
        var hostFail: PairFailure? = null
        var guestFail: PairFailure? = null
        var approval: PairPeer? = null
        val toHost = ArrayDeque<ByteArray>()
        val toGuest = ArrayDeque<ByteArray>()
        fun onHost(out: List<PairOut>) = out.forEach {
            when (it) {
                is PairOut.Send -> toGuest.addLast(it.payload)
                is PairOut.Done -> hostResult = it.result
                is PairOut.Failed -> hostFail = it.reason
                is PairOut.AwaitApproval -> approval = it.peer
            }
        }
        fun onGuest(out: List<PairOut>) = out.forEach {
            when (it) {
                is PairOut.Send -> toHost.addLast(it.payload)
                is PairOut.Done -> guestResult = it.result
                is PairOut.Failed -> guestFail = it.reason
                is PairOut.AwaitApproval -> Unit
            }
        }
        onGuest(guest.start())
        var approved = false
        while (toHost.isNotEmpty() || toGuest.isNotEmpty() || (approval != null && !approved)) {
            toHost.removeFirstOrNull()?.let { onHost(host.onMessage(it)) }
            toGuest.removeFirstOrNull()?.let { onGuest(guest.onMessage(it)) }
            if (approval != null && !approved && toHost.isEmpty() && toGuest.isEmpty()) {
                approved = true
                onHost(if (approve) host.approve() else host.reject())
            }
        }
        return Run(hostResult, guestResult, hostFail, guestFail, approval)
    }

    @Test fun correctPinPairsAndBothSidesDeriveSameKeyAndIdentity() {
        val hostId = Identity.generate()
        val guestId = Identity.generate()
        val invite = PairingInvite.create(clock)
        val run = exchange(PairingHostSession(invite, hostId, "주인"), PairingGuestSession(invite.pin, guestId, "손님"))
        assertNotNull(run.hostOut)
        assertNotNull(run.guestOut)
        assertArrayEquals(run.hostOut!!.dmKey, run.guestOut!!.dmKey)
        assertTrue(run.hostOut.peer.supportsDirectChain)
        assertTrue(run.guestOut.peer.supportsDirectChain)
        assertArrayEquals(guestId.publicKey, run.hostOut.peer.publicKey)
        assertArrayEquals(hostId.publicKey, run.guestOut.peer.publicKey)
        assertEquals("손님", run.approval!!.nick)
        assertFalse(invite.isOpen)
    }

    @Test fun qrSecretUsesSameFlow() {
        val invite = PairingInvite.create(clock)
        val secret = PairCodes.parseQrPayload(PairCodes.qrPayload(invite.qrSecret))!!
        val run = exchange(PairingHostSession(invite, Identity.generate(), "h"), PairingGuestSession(secret, Identity.generate(), "g"))
        assertNotNull(run.hostOut)
        assertNotNull(run.guestOut)
    }

    @Test fun wrongPinFailsOnBothSidesAndLeaksNoIdentity() {
        val invite = PairingInvite.create(clock)
        val wrong = if (invite.pin == "0000") "0001" else "0000"
        val run = exchange(PairingHostSession(invite, Identity.generate(), "h"), PairingGuestSession(wrong, Identity.generate(), "g"))
        assertNull(run.hostOut)
        assertNull(run.guestOut)
        assertNull(run.approval)
        assertEquals(PairFailure.WRONG_CODE, run.hostFailure)
        assertEquals(PairFailure.WRONG_CODE, run.guestFailure)
    }

    @Test fun threeWrongAttemptsCloseTheInvite() {
        val invite = PairingInvite.create(clock)
        val wrong = if (invite.pin == "0000") "0001" else "0000"
        repeat(PairingInvite.MAX_ATTEMPTS) {
            assertTrue(invite.isOpen)
            exchange(PairingHostSession(invite, Identity.generate(), "h"), PairingGuestSession(wrong, Identity.generate(), "g"))
        }
        assertFalse(invite.isOpen)
        // 맞는 코드라도 소진된 초대로는 연결되지 않는다.
        val run = exchange(PairingHostSession(invite, Identity.generate(), "h"), PairingGuestSession(invite.pin, Identity.generate(), "g"))
        assertNull(run.hostOut)
        assertNull(run.guestOut)
    }

    @Test fun correctCodeOnTheLastAttemptStillCompletes() {
        val invite = PairingInvite.create(clock)
        val wrong = if (invite.pin == "0000") "0001" else "0000"
        repeat(PairingInvite.MAX_ATTEMPTS - 1) {
            exchange(PairingHostSession(invite, Identity.generate(), "h"), PairingGuestSession(wrong, Identity.generate(), "g"))
        }
        val run = exchange(PairingHostSession(invite, Identity.generate(), "h"), PairingGuestSession(invite.pin, Identity.generate(), "g"))
        assertNotNull(run.hostOut)
        assertNotNull(run.guestOut)
    }

    @Test fun refusalBeforeTheCodeIsUsedIsReportedAsBusy() {
        val guest = PairingGuestSession("1234", Identity.generate(), "g")
        guest.start()
        assertTrue(guest.onMessage(pairBusyMessage()).any { it is PairOut.Failed && it.reason == PairFailure.BUSY })
        assertFalse(guest.codeUsed)
    }

    @Test fun guestCountsAnAttemptOnceItAnswersAHost() {
        val invite = PairingInvite.create(clock)
        val host = PairingHostSession(invite, Identity.generate(), "h")
        val guest = PairingGuestSession("1234", Identity.generate(), "g")
        val r1 = (guest.start().single() as PairOut.Send).payload
        assertFalse(guest.codeUsed)
        guest.onMessage((host.onMessage(r1).single() as PairOut.Send).payload)
        assertTrue(guest.codeUsed)
    }

    @Test fun holdingASessionWithoutFinishingUsesUpTheInvite() {
        val invite = PairingInvite.create(clock)
        repeat(PairingInvite.MAX_ATTEMPTS) {
            val r1 = (PairingGuestSession("1234", Identity.generate(), "g").start().single() as PairOut.Send).payload
            PairingHostSession(invite, Identity.generate(), "h").onMessage(r1)
        }
        assertFalse(invite.isOpen)
    }

    @Test fun abandoningAfterRoundTwoStillConsumesAnAttempt() {
        val invite = PairingInvite.create(clock)
        repeat(PairingInvite.MAX_ATTEMPTS) {
            val host = PairingHostSession(invite, Identity.generate(), "h")
            val guest = PairingGuestSession("1234", Identity.generate(), "g")
            val r1 = (guest.start().single() as PairOut.Send).payload
            val hostR1 = (host.onMessage(r1).single() as PairOut.Send).payload
            val r2 = (guest.onMessage(hostR1).single() as PairOut.Send).payload
            host.onMessage(r2) // 공격자는 응답만 받고 사라진다.
        }
        assertFalse(invite.isOpen)
    }

    @Test fun expiredInviteIsRefused() {
        val invite = PairingInvite.create(clock)
        now[0] = PairingInvite.LIFETIME_MS + 1
        val run = exchange(PairingHostSession(invite, Identity.generate(), "h"), PairingGuestSession(invite.pin, Identity.generate(), "g"))
        assertEquals(PairFailure.EXPIRED, run.hostFailure)
        assertNull(run.guestOut)
    }

    @Test fun hostRejectionTellsGuestAndAddsNobody() {
        val invite = PairingInvite.create(clock)
        val run = exchange(PairingHostSession(invite, Identity.generate(), "h"), PairingGuestSession(invite.pin, Identity.generate(), "g"), approve = false)
        assertNull(run.hostOut)
        assertNull(run.guestOut)
        assertEquals(PairFailure.REJECTED, run.guestFailure)
    }

    @Test fun malformedMessagesFailCleanly() {
        val invite = PairingInvite.create(clock)
        val inputs = listOf(ByteArray(0), byteArrayOf(1), byteArrayOf(1, 0, 0, 5), byteArrayOf(99), ByteArray(4000) { 1 })
        inputs.forEach { bad ->
            val out = PairingHostSession(invite, Identity.generate(), "h").onMessage(bad)
            assertTrue(out.any { it is PairOut.Failed })
            val guest = PairingGuestSession("1234", Identity.generate(), "g")
            guest.start()
            assertTrue(guest.onMessage(bad).any { it is PairOut.Failed })
        }
    }

    @Test fun messagesOutOfOrderFail() {
        val invite = PairingInvite.create(clock)
        val host = PairingHostSession(invite, Identity.generate(), "h")
        val out = host.onMessage(byteArrayOf(3, 0, 1, 1))
        assertTrue(out.any { it is PairOut.Failed && it.reason == PairFailure.PROTOCOL })
    }

    @Test fun pinFormat() {
        repeat(50) { assertTrue(PairCodes.isPin(PairCodes.newPin())) }
        assertFalse(PairCodes.isPin("123"))
        assertFalse(PairCodes.isPin("12a4"))
        assertNull(PairCodes.parseQrPayload("http://evil"))
        assertNull(PairCodes.parseQrPayload("MCMESH1:short"))
    }

    @Test fun abortDetectionDoesNotMatchOtherMessages() {
        assertTrue(isPairAbort(pairBusyMessage()))
        assertFalse(isPairAbort(byteArrayOf(1, 2)))
    }
    // ---------- 게임 신호 ----------

    @Test fun gameSignalWorksInDmAndGroupWithoutTouchingChat() {
        val net = Network()
        val owner = net.node("owner")
        val members = listOf(net.node("m1"), net.node("m2"))
        members.forEach { net.befriend(owner, it); net.connect("owner", it.name) }
        fun dmId(x: Network.Node, y: Network.Node) = RoomIds.dm(x.engine.identity.publicKey, y.engine.identity.publicKey)
        val group = owner.engine.createGroup("게임방")
        members.forEach { owner.engine.addMember(group.id, dmId(owner, it)) }
        net.pump()
        assertTrue(members[0].engine.sendGameSignal(group.id, byteArrayOf(4, 0, 1)))
        net.pump()
        assertEquals(1, owner.gameSignals.size)
        assertEquals(1, members[1].gameSignals.size)
        assertTrue(owner.inbox.isEmpty())
        assertTrue(owner.engine.messages(group.id).isEmpty())
        val dm = dmId(owner, members[0])
        assertTrue(owner.engine.sendGameSignal(dm, byteArrayOf(9)))
        net.pump()
        assertEquals(1, members[0].gameSignals.size)
        assertEquals("a game signal never reaches the ranging channel", 0, members[0].signals.size)
    }

    @Test fun gameSignalRespectsSizeLimitAndRoomKind() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (ra, _) = net.befriend(a, b)
        net.connect("a", "b")
        assertFalse(a.engine.sendGameSignal(a.engine.sosRoomId(), byteArrayOf(1)))
        assertFalse(a.engine.sendGameSignal(ra.id, ByteArray(MeshEngine.MAX_SIGNAL_BYTES + 1)))
        assertTrue(a.engine.sendGameSignal(ra.id, ByteArray(MeshEngine.MAX_SIGNAL_BYTES)))
    }

    @Test fun gameSignalIsNotStoredForLaterPeers() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (ra, _) = net.befriend(a, b)
        a.engine.sendGameSignal(ra.id, byteArrayOf(1))
        net.connect("a", "b")
        net.pump()
        assertTrue(b.gameSignals.isEmpty())
    }

    // ---------- 일행 레이더 신호 ----------

    @Test fun rangingSignalReachesOnlyThePeerAndStaysOutOfChat() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val c = net.node("c")
        val (ra, _) = net.befriend(a, b)
        net.connect("a", "b")
        net.connect("a", "c")
        assertTrue(a.engine.sendRangingSignal(ra.id, byteArrayOf(1, 2, 3)))
        net.pump()
        assertEquals(1, b.signals.size)
        assertArrayEquals(byteArrayOf(1, 2, 3), b.signals[0])
        assertTrue(c.signals.isEmpty())
        assertTrue(b.inbox.isEmpty())
        assertTrue(a.engine.messages(ra.id).isEmpty())
    }

    @Test fun satelliteMessagesArriveStoredOrEphemeral() {
        val net = Network()
        val a = net.node("a")
        val relay = net.node("relay")
        val b = net.node("b")
        val (ra, _) = net.befriend(a, b)
        net.connect("a", "relay")
        assertTrue(a.engine.sendSatellite(ra.id, byteArrayOf(1), ephemeral = false))
        assertTrue(a.engine.sendSatellite(ra.id, byteArrayOf(2), ephemeral = true))
        net.pump()
        net.disconnect("a", "relay")
        net.connect("relay", "b")
        net.pump()
        // 보관하는 것만 나중에 닿는다. 위성 메시지는 대화 기록에 남지 않는다.
        assertEquals(listOf(1.toByte()), b.satellite.map { it[0] })
        assertTrue(b.inbox.isEmpty())
        net.connect("a", "b")
        assertTrue(a.engine.sendSatellite(ra.id, byteArrayOf(3), ephemeral = true))
        net.pump()
        assertEquals(listOf<Byte>(1, 3), b.satellite.map { it[0] })
        assertFalse(a.engine.sendSatellite(a.engine.sosRoomId(), byteArrayOf(1)))
    }

    @Test fun rangingSignalIsNotStoredForLaterPeers() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (ra, _) = net.befriend(a, b)
        a.engine.sendRangingSignal(ra.id, byteArrayOf(1))
        net.connect("a", "b") // 보낼 때 연결이 없었으면 사라진다. 대화 메시지와 다른 점이다.
        net.pump()
        assertTrue(b.signals.isEmpty())
    }

    @Test fun relayDoesNotStoreRangingSignalButKeepsChat() {
        val net = Network()
        val a = net.node("a")
        val relay = net.node("relay")
        val b = net.node("b")
        val (ra, _) = net.befriend(a, b)
        net.connect("a", "relay")
        a.engine.sendRangingSignal(ra.id, byteArrayOf(1))
        a.engine.sendText(ra.id, "hello")
        net.pump()
        net.disconnect("a", "relay")
        net.connect("relay", "b")
        net.pump()
        assertTrue("relay must not keep the signal", b.signals.isEmpty())
        assertEquals(listOf("hello"), b.inbox.map { it.text })
    }

    @Test fun rangingSignalIsLimitedToDirectMessagesAndSize() {
        val net = Network()
        val a = net.node("a")
        val b = net.node("b")
        val (ra, _) = net.befriend(a, b)
        assertFalse(a.engine.sendRangingSignal(a.engine.sosRoomId(), byteArrayOf(1)))
        assertFalse(a.engine.sendRangingSignal(ra.id, ByteArray(MeshEngine.MAX_SIGNAL_BYTES + 1)))
        assertTrue(a.engine.sendRangingSignal(ra.id, ByteArray(MeshEngine.MAX_SIGNAL_BYTES)))
        val radio = com.magicconch.survival.ranging.RadarSignal.Radio(1, 2, ByteArray(1024)).encode()
        assertTrue(a.engine.sendRangingSignal(ra.id, radio))
        assertFalse(a.engine.sendRangingSignal(ra.id, radio + 0))
        assertFalse(a.engine.sendRangingSignal(ra.id, com.magicconch.survival.ranging.RadarSignal.Radio(1, 0, ByteArray(90)).encode()))

    }

    @Test fun rangingSignalStopsAfterItsHopLimit() {
        val net = Network()
        val names = listOf("a", "r1", "r2", "b", "far")
        names.forEach { net.node(it) }
        val a = net.nodes["a"]!!
        val b = net.nodes["b"]!!
        val far = net.nodes["far"]!!
        val (ra, _) = net.befriend(a, b)
        val (rf, _) = net.befriend(a, far)
        names.zipWithNext().forEach { (x, y) -> net.connect(x, y) }
        a.engine.sendRangingSignal(ra.id, byteArrayOf(1))
        a.engine.sendRangingSignal(rf.id, byteArrayOf(2))
        net.pump()
        assertEquals("three hops away is delivered", 1, b.signals.size)
        assertTrue("four hops away is not", far.signals.isEmpty())
        assertEquals(3, MeshPacket.MAX_SIGNAL_TTL)
    }
}
