package com.magicconch.survival.mesh

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Confined to the mesh handler, including storage. Only the visible snapshot crosses threads. */
internal class SituationSync(
    private val loadBytes: () -> ByteArray?,
    private val saveBytes: (ByteArray) -> Unit,
    private val engine: () -> MeshEngine,
    private val clock: () -> Long,
) {
    private val ledger = SituationLedger()
    private val snapshot = MutableStateFlow<List<SituationRecord>>(emptyList())
    val records = snapshot.asStateFlow()
    private val limited = mutableMapOf<String, Long>()
    private var lastInventory: Long? = null

    fun load() {
        val bytes = loadBytes() ?: return
        val r = ByteReader(bytes)
        val count = r.u16()
        require(count <= SituationLedger.TOTAL_LIMIT)
        repeat(count) {
            SituationRecord.decode(r.lp16(), clock())?.takeIf(::allowed)?.let(ledger::merge)
        }
        require(r.remaining == 0)
        publish()
    }

    private fun allowed(r: SituationRecord): Boolean {
        val e = engine()
        return r.expires > clock() && e.room(r.roomId)?.boardMember(r.author, e.identity.publicHex) == true
    }

    private fun publish() {
        snapshot.value = ledger.all.filter { it.category != SituationRecord.WITHDRAWN }
            .sortedWith(compareByDescending<SituationRecord> { it.created }.thenBy { it.key })
    }

    private fun save() {
        val entries = ledger.all
        val out = ByteWriter().u16(entries.size)
        entries.forEach { out.lp16(it.encode()) }
        saveBytes(out.toByteArray())
        publish()
    }

    fun prune() {
        change { ledger.prune(::allowed) }
    }

    private inline fun change(action: () -> Boolean): Boolean {
        val before = ledger.all
        if (!action()) return false
        try {
            save()
        } catch (error: Exception) {
            ledger.prune { false }
            before.forEach(ledger::merge)
            throw error
        }
        return true
    }

    fun edit(roomId: String, id: String?, category: Int, text: String, lat: Double?, lon: Double?, nick: String): Boolean {
        val e = engine()
        if (e.room(roomId)?.supportsBoard != true || category !in 0..4 || (category != 0 && text.isBlank()) ||
            text.toByteArray().size > 640 || (lat == null) != (lon == null) ||
            lat != null && lat !in -90.0..90.0 || lon != null && lon !in -180.0..180.0) return false
        prune()
        val old = if (id != null) ledger.all.firstOrNull { it.roomId == roomId && it.id == id &&
            it.author == e.identity.publicHex && it.category != 0 } ?: return false else null
        if (old == null && (category == 0 || ledger.all.count { it.roomId == roomId } >= SituationLedger.ROOM_LIMIT)) return false
        val created = old?.created ?: clock()
        val record = SituationRecord(roomId, e.identity.publicHex, id ?: SituationRecord.newId(created),
            created, (old?.revision ?: 0) + 1, category, sanitizeNick(nick), text,
            lat, lon, byteArrayOf()).sign(e.identity)
        if (!change { ledger.merge(record) }) return false
        // The durable write is the user's save point. A later inventory repairs a failed first send.
        runCatching { e.sendBoard(roomId, byteArrayOf(RECORD) + record.encode(), false) }
        return true
    }

    /** Zero after announcing, or the delay until a reconnect can announce again. */
    fun announce(): Long {
        val now = clock()
        val sinceLast = lastInventory?.let { now - it }
        if (sinceLast != null && sinceLast in 0 until SYNC_INTERVAL_MS) return SYNC_INTERVAL_MS - sinceLast
        lastInventory = now
        ledger.all.groupBy { it.roomId }.forEach { (roomId, rows) ->
            engine().sendBoard(roomId, byteArrayOf(SUMMARY) + summary(rows), true)
        }
        return 0
    }

    fun receive(room: Room, peer: String, bytes: ByteArray) {
        val e = engine()
        if (!room.boardMember(peer, e.identity.publicHex) || bytes.isEmpty()) return
        val r = ByteReader(bytes)
        when (r.u8().toByte()) {
            RECORD -> {
                val row = SituationRecord.decode(r.rest(), clock()) ?: return
                if (row.roomId == room.id && allowed(row)) change { ledger.merge(row) }
            }
            SUMMARY -> {
                if (r.remaining != BUCKETS * HASH || !permit("summary/$peer/${room.id}")) return
                val local = summary(ledger.all.filter { it.roomId == room.id })
                var mask = 0
                repeat(BUCKETS) { b ->
                    if (!r.bytes(HASH).contentEquals(local.copyOfRange(b * HASH, (b + 1) * HASH))) mask = mask or (1 shl b)
                }
                if (mask != 0) e.sendBoard(room.id, ByteWriter().u8(RANGES.toInt()).bytes(peer.unhex()).u8(mask).toByteArray(), true)
            }
            RANGES -> {
                if (r.remaining != 33 || !r.bytes(32).contentEquals(e.identity.publicKey) || !permit("ranges/$peer/${room.id}")) return
                val mask = r.u8()
                val response = ByteWriter().u8(INVENTORY.toInt())
                val missingRanges = ledger.all.filter { it.roomId == room.id && (mask and (1 shl bucket(it))) != 0 }
                if (missingRanges.isNotEmpty()) {
                    missingRanges.forEach { response.bytes(it.digest.unhex()) }
                    e.sendBoard(room.id, response.toByteArray(), true)
                }
            }
            INVENTORY -> {
                if (r.remaining !in 12..(12 * SituationLedger.ROOM_LIMIT) || r.remaining % 12 != 0 ||
                    !permit("inv/$peer/${room.id}")) return
                val have = ledger.all.filter { it.roomId == room.id }.mapTo(hashSetOf()) { it.digest }
                val missing = List(r.remaining / 12) { r.bytes(12).hex() }.filter { it !in have }.distinct()
                if (missing.isEmpty()) return
                val request = ByteWriter().u8(WANT.toInt()).bytes(peer.unhex())
                missing.shuffled().take(8).forEach { request.bytes(it.unhex()) }
                e.sendBoard(room.id, request.toByteArray(), true)
            }
            WANT -> {
                if (r.remaining !in 44..128 || (r.remaining - 32) % 12 != 0 || !r.bytes(32).contentEquals(e.identity.publicKey) ||
                    !permit("want/$peer/${room.id}")) return
                val wanted = List(r.remaining / 12) { r.bytes(12).hex() }.toSet()
                ledger.all.filter { it.roomId == room.id && it.digest in wanted && allowed(it) }.forEach {
                    e.sendBoard(room.id, byteArrayOf(RECORD) + it.encode(), false)
                }
            }
        }
    }

    private fun permit(key: String): Boolean {
        val now = clock()
        limited.entries.removeAll { now - it.value !in 0..14_999 }
        if (key in limited || limited.size >= 128) return false
        limited[key] = now
        return true
    }

    private fun bucket(r: SituationRecord) = r.digest.first().digitToInt(16) / 2

    private fun summary(rows: List<SituationRecord>): ByteArray {
        val out = ByteWriter()
        repeat(BUCKETS) { index ->
            val range = ByteWriter()
            rows.filter { bucket(it) == index }.map { it.digest }.sorted().forEach { range.bytes(it.unhex()) }
            out.bytes(MeshCrypto.sha256(range.toByteArray()).copyOf(HASH))
        }
        return out.toByteArray()
    }

    companion object {
        private const val BUCKETS = 8
        private const val SYNC_INTERVAL_MS = 15_000L
        private const val HASH = 8
        private const val SUMMARY: Byte = 4
        private const val RANGES: Byte = 5
        const val RECORD: Byte = 1
        private const val INVENTORY: Byte = 2
        private const val WANT: Byte = 3
    }
}
