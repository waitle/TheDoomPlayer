package com.magicconch.survival.mesh

/**
 * 가장자리 방송(edge broadcast)의 심볼 형식. 연결 없이 확장 광고(Coded PHY)에 실어 아무나 듣게 한다.
 *
 * 연결(GATT)은 1:1이라 멀리 있는 기기 하나의 약한 신호를 여러 기기가 나눠 들을 수 없다. 광고는 주변 모두가
 * 동시에 듣는다. 패킷을 RLNC 심볼로 쪼개 뿌리면, 가까이 모인 내 위성들이 각자 들은 심볼(일부는 CRC로 버려져도)을
 * 연결로 모아 원래 패킷을 되살린다. 하나만으로는 놓칠 거리에서도 받을 확률이 올라간다.
 *
 * 형식: magic(1) genId(4) totalLen(2) k(1) ttl(1) coef(k) block([BLOCK])
 *  - genId: 패킷 shortId 앞 4바이트. 다 푼 패킷의 shortId 로 검증하므로 쓰레기 심볼이 섞이면 버린다.
 *  - ttl: 이 방송을 들은 쪽이 패킷에 줄 남은 홉 수(연결로 받았을 때와 같은 값). 여러 송신기가 같은 바이트를 섞도록
 *    섞는 데이터에는 [CANON_TTL] 로 고정해 넣고, 실제 홉 수는 섞지 않는 이 칸으로 따로 전한다.
 *  - 계수를 직접 실어, 다 풀지 못한 중계기도 가진 심볼을 다시 섞어(recode) 보낼 수 있다.
 */
object EdgeWire {
    const val MAGIC = 0xE8

    /** ttl 칸이 없던 이전 형식. 들으면 [CANON_TTL] 로 본다. */
    const val MAGIC_V1 = 0xE7
    const val BLOCK = 180
    const val GEN_ID_SIZE = 4

    /** 광고 한 개(최대 251바이트, 서비스 UUID 머리 19바이트)에 들어가는 최대 k. */
    const val MAX_K = 14
    const val MAX_PACKET = BLOCK * MAX_K

    /** 여러 송신기가 같은 바이트를 섞도록 방송용 TTL을 하나로 맞춘다. */
    const val CANON_TTL = 4

    class Symbol(val genId: ByteArray, val totalLen: Int, val coef: IntArray, val block: ByteArray, val ttl: Int = CANON_TTL) {
        val k: Int get() = coef.size
        val key: String get() = "${genId.hex()}:$totalLen:$k"
    }

    fun encode(s: Symbol): ByteArray {
        val w = ByteWriter().u8(MAGIC).bytes(s.genId).u16(s.totalLen).u8(s.k).u8(s.ttl.coerceIn(1, 255))
        s.coef.forEach { w.u8(it) }
        return w.bytes(s.block).toByteArray()
    }

    fun decode(data: ByteArray): Symbol? = try {
        val r = ByteReader(data)
        val magic = r.u8()
        if (magic != MAGIC && magic != MAGIC_V1) null
        else {
            val gen = r.bytes(GEN_ID_SIZE)
            val len = r.u16()
            val k = r.u8()
            val ttl = if (magic == MAGIC) r.u8() else CANON_TTL
            if (k !in 1..MAX_K || len !in 1..k * BLOCK || len <= (k - 1) * BLOCK || ttl < 1) null
            else {
                val coef = IntArray(k) { r.u8() }
                val block = r.bytes(BLOCK)
                if (r.remaining != 0 || coef.all { it == 0 }) null else Symbol(gen, len, coef, block, ttl)
            }
        }
    } catch (_: WireException) {
        null
    }

    fun canonical(p: MeshPacket): ByteArray = p.encode(minOf(p.ttlCap, CANON_TTL))

    /** 방송으로 보낼 만한 패킷. 사진은 크고 1M 링크 전용이라 뺀다. */
    fun eligible(p: MeshPacket): Boolean = p.type != MeshPacket.TYPE_PHOTO && canonical(p).size <= MAX_PACKET

    fun genIdOf(p: MeshPacket): ByteArray = p.shortId.unhex().copyOf(GEN_ID_SIZE)
}

/**
 * 방송 심볼을 만들고 모으는 곳. 한 스레드에서만 호출한다.
 *
 * @param onDecoded 다 모아 검증한 패킷. 라우터에 외부 패킷으로 넣는다.
 */
class EdgeHub(
    private val clock: () -> Long,
    /** 되살린 패킷을 넘긴다. 받는 쪽이 지금 받지 못했으면(속도 제한) false 를 돌려 다음 심볼로 다시 모을 수 있게 한다. */
    private val onDecoded: (MeshPacket) -> Boolean,
    private val random: (Int) -> Int = { java.util.concurrent.ThreadLocalRandom.current().nextInt(it) },
    private val maxActive: Int = 24,
    private val keepMs: Long = 120_000L,
) {
    /** [ttl]: 들은 심볼들이 알린 남은 홉 수 가운데 가장 큰 것(가장 가까운 송신기 기준). */
    private class Gen(val decoder: Rlnc.Decoder, val totalLen: Int, val genId: ByteArray, var touched: Long, var ttl: Int)

    private val active = LinkedHashMap<String, Gen>()
    private val done = object : LinkedHashMap<String, Boolean>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > 4000
    }

    var decodedCount = 0
        private set
    var symbolCount = 0
        private set
    val activeCount: Int get() = active.size

    /** 라우터가 이미 가진 패킷. 그 세대 심볼은 더 모으지 않는다. */
    fun markKnown(shortId: String) {
        val gen = shortId.take(EdgeWire.GEN_ID_SIZE * 2)
        done[gen] = true
        active.keys.removeAll { it.startsWith(gen) }
    }

    /**
     * 내가 만든(또는 중계할) 패킷의 심볼 [count] 개. [systematic] 이면 앞 k개는 블록 그대로라,
     * 조건이 좋은 수신기는 섞지 않고도 바로 받는다.
     *
     * @param ttl 들은 쪽이 패킷에 줄 남은 홉 수. 내 패킷은 연결로 보낼 때와 같고, 중계는 받은 것보다 하나 적다.
     */
    fun symbolsFor(p: MeshPacket, count: Int, systematic: Boolean, ttl: Int = p.ttl.coerceIn(1, p.ttlCap)): List<ByteArray> {
        val data = EdgeWire.canonical(p)
        if (data.size > EdgeWire.MAX_PACKET) return emptyList()
        val k = Rlnc.blocks(data, EdgeWire.BLOCK)
        val gen = EdgeWire.genIdOf(p)
        markKnown(p.shortId)
        return List(count) { i ->
            val seed = if (systematic && i < k) i else k + random(Int.MAX_VALUE - k)
            val coef = Rlnc.coefficients(seed, k)
            EdgeWire.encode(EdgeWire.Symbol(gen, data.size, coef, Rlnc.encode(data, EdgeWire.BLOCK, seed), ttl))
        }
    }

    /**
     * 받은 심볼 하나. 새 정보였으면 그 바이트를 돌려준다(위성끼리 연결로 나눌 것).
     * 쓸모없거나 이미 아는 패킷이면 null.
     */
    fun receive(bytes: ByteArray): ByteArray? {
        val s = EdgeWire.decode(bytes) ?: return null
        val genHex = s.genId.hex()
        if (genHex in done) return null
        val now = clock()
        prune(now)
        val gen = active.getOrPut(s.key) {
            // 가득 차면 가장 덜 모은(같으면 오래된) 세대를 버린다. 쓰레기 세대를 많이 뿌려도 거의 다 모은 진짜 세대는 남는다.
            if (active.size >= maxActive) active.entries.minWithOrNull(compareBy({ it.value.decoder.rank }, { it.value.touched }))?.let { active.remove(it.key) }
            Gen(Rlnc.Decoder(s.k, EdgeWire.BLOCK), s.totalLen, s.genId, now, s.ttl)
        }
        gen.touched = now
        // 새 정보가 아니어도 더 가까운 송신기(더 큰 ttl)를 들었다는 사실은 남긴다.
        if (s.ttl > gen.ttl) gen.ttl = s.ttl
        if (!gen.decoder.addRow(s.coef, s.block)) return null
        symbolCount++
        if (gen.decoder.isComplete) {
            active.remove(s.key)
            val data = gen.decoder.decode(gen.totalLen) ?: return null
            val decoded = MeshPacket.decode(data)
            // 받은 바이트가 genId 와 맞지 않으면 누가 가짜 심볼을 섞은 것이다. 버리고 처음부터 다시 모은다.
            if (decoded == null || !decoded.shortId.startsWith(genHex)) return null
            // 섞은 데이터의 ttl 은 고정값이다. 송신기가 알린 실제 남은 홉 수로 바꿔 넣는다(패킷 허용치를 넘지 않게).
            val packet = decoded.withTtl(gen.ttl.coerceIn(1, decoded.ttlCap))
            if (!onDecoded(packet)) return null
            done[genHex] = true
            decodedCount++
            // 다 푼 패킷은 라우터가 연결로 퍼뜨리므로 심볼을 더 나눌 필요가 없다.
            return null
        }
        return bytes
    }

    /** 다 풀지 못한 세대 하나를 다시 섞은 심볼. 방송 중계기가 놓친 쪽을 돕는다. */
    fun recodeOne(): ByteArray? {
        val gen = active.values.filter { it.decoder.rank > 0 }.randomOrNull() ?: return null
        val (coef, block) = gen.decoder.recode(random) ?: return null
        if (coef.all { it == 0 }) return null
        return EdgeWire.encode(EdgeWire.Symbol(gen.genId, gen.totalLen, coef, block, gen.ttl))
    }

    private fun prune(now: Long) {
        active.entries.removeAll { now - it.value.touched > keepMs }
    }
}
