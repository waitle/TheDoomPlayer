package com.magicconch.survival.mesh

/**
 * 플러딩 + 저장 후 전달(store-and-forward) 라우터.
 *
 * 내용은 볼 수 없고 msgId·ttl만 다룬다. 스레드 안전하지 않으므로 한 스레드에서만 호출한다.
 * 연결이 새로 생기면 가진 패킷 목록(INV)을 건네 상대에게 없는 것만(WANT) 보낸다.
 */
class MeshRouter(
    private val send: (linkId: String, frame: ByteArray) -> Boolean,
    private val clock: () -> Long,
    private val onPacket: (MeshPacket) -> Unit,
    private val onForwarded: (msgIdHex: String) -> Unit = {},
    private val onStoreChanged: () -> Unit = {},
    /** 그 링크로 이 타입의 패킷을 실어도 되는지. 사진 조각은 1M PHY 링크에만 싣는다. */
    private val linkCarries: (linkId: String, type: Int) -> Boolean = { _, _ -> true },
    private val config: Config = Config(),
    /** 처음 본(또는 내가 만든) 패킷의 shortId. 방송 수신기가 이미 아는 세대를 그만 모으게 한다. */
    private val onSeen: (shortId: String) -> Unit = {},
    private val verifiedLink: (String) -> Boolean = { false },
    private val onDiscarded: (msgIdHex: String) -> Unit = {},
    private val onRelay: (source: String, destination: String) -> Unit = { _, _ -> },
) {
    data class Config(
        val retentionMs: Long = 24 * 60 * 60 * 1000L,
        val maxStored: Int = 1000,
        val maxStoredBytes: Int = 1_000_000,
        val maxSeen: Int = 10_000,
        val maxInventory: Int = 200,
        val burstPerLink: Double = 200.0,
        val refillPerSecond: Double = 20.0,
    )

    private class Stored(var packet: MeshPacket, val expiresAt: Long)
    private class LinkState(var tokens: Double, var refilledAt: Long)

    private val links = LinkedHashMap<String, LinkState>()
    private val control = HashMap<String, LinkState>()
    private val strangers = LinkState(config.burstPerLink, clock())
    private val seen = object : LinkedHashMap<String, Boolean>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > config.maxSeen
    }
    private val store = LinkedHashMap<String, Stored>()
    private var storedBytes = 0

    val linkCount: Int get() = links.size
    val storedCount: Int get() = store.size

    internal fun storedMessageIds(): Set<String> = store.values.mapTo(hashSetOf()) { it.packet.idHex }

    fun linkUp(linkId: String) {
        val now = clock()
        control[linkId] = LinkState(config.burstPerLink, now)
        links[linkId] = LinkState(config.burstPerLink, now)
        purgeExpired(now)
        sendInventory(linkId)
    }

    /** 링크의 PHY가 1M으로 바뀌는 등 실을 수 있는 패킷이 늘었을 때 목록을 다시 건넨다. */
    fun refreshLink(linkId: String) {
        if (linkId in links) sendInventory(linkId)
    }

    private fun sendInventory(linkId: String) {
        val inventory = store.entries.filter { linkCarries(linkId, it.value.packet.type) }.map { it.key }.takeLast(config.maxInventory)
        if (inventory.isNotEmpty()) send(linkId, LinkFrame.ids(LinkFrame.INV, inventory))
    }

    fun linkDown(linkId: String) {
        links.remove(linkId)
        control.remove(linkId)
    }

    /** 내가 만든 패킷을 내보낸다. 돌려주는 값은 넘겨준 인접 링크 수. */
    fun publish(packet: MeshPacket): Int {
        seen[packet.shortId] = true
        onSeen(packet.shortId)
        val ttl = packet.ttl.coerceIn(1, packet.ttlCap)
        val clamped = packet.withTtl(ttl)
        if (!clamped.isEphemeral) remember(clamped)
        return flood(clamped, exclude = null)
    }

    /** PACKET·INV·WANT 프레임을 처리한다. */
    fun onFrame(linkId: String, type: Int, reader: ByteReader) {
        if (linkId !in links) return
        when (type) {
            LinkFrame.PACKET -> onPacketFrame(linkId, reader)
            LinkFrame.INV -> onInventory(linkId, reader)
            LinkFrame.WANT -> onWant(linkId, reader)
        }
    }

    fun tick() = purgeExpired(clock())

    private fun onPacketFrame(linkId: String, reader: ByteReader) {
        val packet = MeshPacket.decode(reader.rest()) ?: return
        if (packet.shortId in seen) return
        if (!takeToken(linkId)) return // 표시하지 않고 버려서 다음 동기화 때 다시 받을 수 있게 한다.
        accept(packet, exclude = linkId)
    }

    /**
     * 연결이 아닌 곳(방송 RLNC 복원)에서 얻은 패킷. 처음 보는 것이면 받고 연결로 퍼뜨린다.
     * 가까운 아무 기기나 방송할 수 있으므로 연결 하나와 같은 몫의 토큰만 쓴다.
     */
    fun inject(packet: MeshPacket): Boolean {
        if (packet.shortId in seen) return false
        if (!takeToken(INJECT_LINK)) return false
        accept(packet, exclude = null)
        return true
    }

    /** 이 패킷을 이미 아는지. */
    fun knows(shortId: String): Boolean = shortId in seen

    /** A user-selected chat item may be carried across a disconnected link until its normal expiry. */
    fun exportRoomPacket(messageId: String): ByteArray? {
        purgeExpired(clock())
        return store.values.firstOrNull { it.packet.idHex == messageId && it.packet.type == MeshPacket.TYPE_ROOM }
            ?.packet?.encode()
    }

    private fun accept(packet: MeshPacket, exclude: String?) {
        seen[packet.shortId] = true
        onSeen(packet.shortId)
        onPacket(packet)
        if (packet.type == MeshPacket.TYPE_CARRIER) {
            if (packet.ttl > 0) {
                val copy = packet.withTtl(packet.ttl.coerceAtMost(MeshPacket.MAX_COPIES))
                remember(copy)
                flood(copy, exclude)
            }
            return
        }
        val nextTtl = packet.ttl.coerceAtMost(packet.ttlCap) - 1
        if (nextTtl <= 0) return
        val relay = packet.withTtl(nextTtl)
        if (!relay.isEphemeral) remember(relay)
        flood(relay, exclude = exclude)
    }

    private fun onInventory(linkId: String, reader: ByteReader) {
        if (!takeControl(linkId)) return
        val ids = LinkFrame.parseIds(reader, config.maxInventory) ?: return
        val wanted = ids.filter { it !in seen }
        if (wanted.isNotEmpty()) send(linkId, LinkFrame.ids(LinkFrame.WANT, wanted))
    }

    private fun onWant(linkId: String, reader: ByteReader) {
        val ids = LinkFrame.parseIds(reader, config.maxInventory) ?: return
        if (!takeControl(linkId)) return
        ids.distinct().forEach { id ->
            val stored = store[id] ?: return@forEach
            if (!linkCarries(linkId, stored.packet.type)) return@forEach
            if (!takeControl(linkId)) return
            val sent = if (stored.packet.type == MeshPacket.TYPE_CARRIER) sendCarrier(linkId, stored)
                else send(linkId, LinkFrame.packet(stored.packet.encode()))
            if (sent) onForwarded(stored.packet.idHex)
        }
    }

    private fun flood(packet: MeshPacket, exclude: String?): Int {
        if (packet.type == MeshPacket.TYPE_CARRIER) {
            val stored = store[packet.shortId] ?: return 0
            return links.keys.count { id ->
                val queued = id != exclude && linkCarries(id, packet.type) && sendCarrier(id, stored)
                if (queued && exclude != null) onRelay(exclude, id)
                queued
            }
        }
        val frame = LinkFrame.packet(packet.encode())
        var sent = 0
        for (id in links.keys) {
            if (id == exclude || !linkCarries(id, packet.type) || !send(id, frame)) continue
            sent++
            if (exclude != null) onRelay(exclude, id)
        }
        if (sent > 0) onForwarded(packet.idHex)
        return sent
    }

    private fun sendCarrier(link: String, stored: Stored): Boolean {
        val packet = stored.packet
        val given = packet.ttl / 2
        if (!send(link, LinkFrame.packet(packet.encode(given)))) return false
        if (given > 0) {
            stored.packet = packet.withTtl(packet.ttl - given)
            onStoreChanged()
        }
        return true
    }

    private fun remember(packet: MeshPacket) {
        val size = packet.ciphertext.size
        store.remove(packet.shortId)?.let { storedBytes -= it.packet.ciphertext.size }
        store[packet.shortId] = Stored(packet, clock() + config.retentionMs)
        storedBytes += size
        while (store.size > config.maxStored || storedBytes > config.maxStoredBytes) {
            val eldest = store.entries.first()
            storedBytes -= eldest.value.packet.ciphertext.size
            store.remove(eldest.key)
            onDiscarded(eldest.value.packet.idHex)
        }
        onStoreChanged()
    }

    private fun purgeExpired(now: Long) {
        val iterator = store.entries.iterator()
        var removed = false
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.value.expiresAt <= now) {
                storedBytes -= entry.value.packet.ciphertext.size
                iterator.remove()
                removed = true
                onDiscarded(entry.value.packet.idHex)
            }
        }
        if (removed) onStoreChanged()
    }

    private val injectState = LinkState(config.burstPerLink / 4, clock())

    private fun takeControl(linkId: String): Boolean {
        val state = control[linkId] ?: return false
        return spend(state, config.burstPerLink, config.refillPerSecond)
    }

    private fun takeToken(linkId: String): Boolean {
        val state = if (linkId == INJECT_LINK) injectState else links[linkId] ?: return false
        val burst = if (linkId == INJECT_LINK) config.burstPerLink / 4 else config.burstPerLink
        val rate = if (linkId == INJECT_LINK) config.refillPerSecond / 4 else config.refillPerSecond
        if (!spend(state, burst, rate)) return false
        return linkId == INJECT_LINK || verifiedLink(linkId) || spend(strangers, config.burstPerLink, config.refillPerSecond)
    }

    private fun spend(state: LinkState, burst: Double, rate: Double): Boolean {
        val now = clock()
        val elapsed = (now - state.refilledAt).coerceAtLeast(0) / 1000.0
        state.tokens = (state.tokens + elapsed * rate).coerceAtMost(burst)
        state.refilledAt = now
        if (state.tokens < 1.0) return false
        state.tokens -= 1.0
        return true
    }

    /** 재시작해도 잠시 보관 중인 패킷을 이어서 전달할 수 있도록 직렬화한다. */
    fun snapshot(): ByteArray {
        val w = ByteWriter().u32(store.size)
        store.values.forEach { w.u64(it.expiresAt).lp16(it.packet.encode()) }
        return w.toByteArray()
    }

    fun restore(data: ByteArray) {
        try {
            val r = ByteReader(data)
            val count = r.u32()
            repeat(count.coerceAtMost(config.maxStored)) {
                val expiresAt = r.u64()
                val packet = MeshPacket.decode(r.lp16()) ?: return@repeat
                if (expiresAt > clock() && packet.shortId !in store) {
                    store[packet.shortId] = Stored(packet, expiresAt)
                    storedBytes += packet.ciphertext.size
                    seen[packet.shortId] = true
                }
            }
        } catch (_: WireException) {
            // 손상된 스냅샷은 읽은 데까지만 쓴다. 보관본은 없어도 메시지 자체의 안전에는 영향이 없다.
        }
    }

    private companion object {
        /** 방송 복원 몫의 토큰 통. 실제 링크 id(주소)와 겹치지 않는다. */
        const val INJECT_LINK = "\u0000edge"
    }
}
