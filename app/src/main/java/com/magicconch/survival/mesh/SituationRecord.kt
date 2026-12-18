package com.magicconch.survival.mesh

/** Each author owns their observations. Withdrawal and edits retain the original expiry. */
data class SituationRecord(
    val roomId: String, val author: String, val id: String, val created: Long,
    val revision: Int, val category: Int, val nick: String, val text: String,
    val lat: Double?, val lon: Double?, val signature: ByteArray,
) {
    val expires get() = created + LIFETIME
    val suggestUntil get() = created + OBSTRUCTION_WINDOW
    fun activeObstruction(now: Long): Boolean =
        category == OBSTRUCTION && lat != null && lon != null && now in created until suggestUntil
    val key get() = "$roomId/$author/$id"
    val digest: String by lazy { MeshCrypto.sha256(signature).copyOf(12).hex() }

    private fun body(): ByteArray {
        val out = ByteWriter().bytes(roomId.unhex()).bytes(author.unhex()).bytes(id.unhex())
            .u64(created).u32(revision).u8(category).lp8(nick.toByteArray()).lp16(text.toByteArray())
            .u8(if (lat == null) 0 else 1)
        if (lat != null && lon != null) out.u32(lat.toBitsE6()).u32(lon.toBitsE6())
        return out.toByteArray()
    }

    fun sign(identity: Identity) = copy(signature = identity.sign(DOMAIN + body()))
    fun encode(): ByteArray = body() + signature

    companion object {
        const val WITHDRAWN = 0
        const val STATUS = 1
        const val OBSTRUCTION = 2
        const val SUPPLY = 3
        const val SHELTER = 4
        const val OBSTRUCTION_WINDOW = 6 * 60 * 60 * 1000L
        const val LIFETIME = 72 * 60 * 60 * 1000L
        private val DOMAIN = "mc-situation-v1".toByteArray()
        private fun Double.toBitsE6() = kotlin.math.round(this * 1e6).toInt()

        fun newId(created: Long): String = ByteWriter().u64(created).bytes(MeshCrypto.random(4)).toByteArray().hex()

        fun decode(raw: ByteArray, now: Long): SituationRecord? = runCatching {
            require(raw.size in 140..1024)
            val r = ByteReader(raw)
            val room = r.bytes(16).hex()
            val pub = r.bytes(32)
            val idBytes = r.bytes(12)
            val id = idBytes.hex()
            val created = r.u64()
            require(ByteReader(idBytes).u64() == created)
            val rev = r.u32()
            val kind = r.u8()
            require(created > now - LIFETIME && created <= now + 300_000L && rev > 0 && kind in 0..4)
            val nick = r.lp8().also { require(it.size <= 60) }.decodeToString(throwOnInvalidSequence = true)
            val text = r.lp16().also { require(it.size <= 640) }.decodeToString(throwOnInvalidSequence = true)
            require(kind == WITHDRAWN || text.isNotBlank())
            val location = r.u8()
            require(location in 0..1)
            val lat = if (location == 1) (r.u32() / 1e6).also { require(it in -90.0..90.0) } else null
            val lon = if (location == 1) (r.u32() / 1e6).also { require(it in -180.0..180.0) } else null
            val sig = r.bytes(MeshCrypto.SIG_SIZE)
            require(r.remaining == 0 && MeshCrypto.verify(pub, DOMAIN + raw.copyOf(raw.size - sig.size), sig))
            SituationRecord(room, pub.hex(), id, created, rev, kind, nick, text, lat, lon, sig)
        }.getOrNull()
    }
}

internal val Room.supportsBoard get() = !closed && !device && (kind == RoomKind.DM || kind == RoomKind.GROUP)

internal fun Room.boardMember(pub: String, self: String): Boolean = supportsBoard &&
    (pub == self || if (kind == RoomKind.DM) pub == peerPub else members.any { it.pubHex == pub })

internal class SituationLedger {
    private val entries = mutableMapOf<String, SituationRecord>()
    val all get() = entries.values.toList()

    fun merge(r: SituationRecord): Boolean {
        val old = entries[r.key]
        if (old != null && (old.created != r.created || old.revision > r.revision ||
                (old.revision == r.revision && old.digest >= r.digest))) return false
        entries[r.key] = r
        // Keep the same newest entries on every replica, independent of arrival order.
        val byAge = compareBy<SituationRecord>({ it.created }, { it.key })
        val room = entries.values.filter { it.roomId == r.roomId }
        if (room.size > ROOM_LIMIT) entries.remove(room.minWith(byAge).key)
        if (entries.size > TOTAL_LIMIT) entries.remove(entries.values.minWith(byAge).key)
        return entries[r.key] === r
    }

    fun prune(keep: (SituationRecord) -> Boolean): Boolean = entries.values.removeAll { !keep(it) }

    companion object {
        const val ROOM_LIMIT = 64
        const val TOTAL_LIMIT = 512
    }
}
