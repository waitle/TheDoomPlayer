package com.magicconch.survival.transfer

import com.magicconch.survival.mesh.MeshCrypto
import com.magicconch.survival.mesh.Room
import com.magicconch.survival.mesh.RoomKind
import java.security.MessageDigest
import java.nio.ByteBuffer

/** Both devices must authorize the current private pairing. Each BLE link has new challenges. */
internal object MapSync {
    const val PREF = "trusted_catalog_map_sync_v1"
    fun token(room: Room): String? {
        if (room.kind != RoomKind.DM || room.closed || room.peerPub == null) return null
        return hex(MeshCrypto.hkdf(room.key, ("map-sync-consent:" + room.id).toByteArray()))
    }

    // Round zero retains the 0.3.1 wire format. Later attempts need fresh mutual consent.
    private fun suffix(round: Int): ByteArray =
        if (round == 0) byteArrayOf() else ByteBuffer.allocate(4).putInt(round).array()

    fun proof(room: Room, local: ByteArray, remote: ByteArray, round: Int = 0): ByteArray =
        MeshCrypto.hkdf(room.key, "map-sync-v1/proof".toByteArray() + local + remote + suffix(round))

    fun verified(room: Room, local: ByteArray, remote: ByteArray, received: ByteArray, round: Int = 0): Boolean =
        round >= 0 && MessageDigest.isEqual(received, proof(room, remote, local, round))

    fun code(room: Room, local: ByteArray, remote: ByteArray, host: Boolean, round: Int = 0): String {
        val challenges = if (host) local + remote else remote + local
        return hex(MeshCrypto.hkdf(room.key, "map-sync-v1/link".toByteArray() + challenges + suffix(round)))
    }

    /** Only built-in catalogue regions and their route tiles can leave this device automatically. */
    fun outgoing(files: List<TransferFile>, catalogue: Set<String>): List<TransferFile> {
        val maps = files.filter { it.item.kind == TransferItem.Kind.MAP && it.item.id in catalogue }
            .map { it.copy(item = it.item.copy(cells = emptyList())) }
        val tiles = maps.flatMap { it.item.routes }.toSet()
        return maps + files.filter { it.item.kind == TransferItem.Kind.ROUTING && it.item.id in tiles }
    }

    fun missing(offers: List<TransferManager.Offer>, catalogue: Set<String>) =
        offers.filter { it.missingMap && it.item.id in catalogue && it.item.bytes in 1..MAX_MAP_BYTES }

    private const val MAX_MAP_BYTES = 16L * 1024 * 1024 * 1024
}

/** One BLE link can outlive several Wi-Fi Direct groups. Accessed only on the mesh thread. */
internal class MapNegotiation {
    var round = 0
        private set
    private var running = false
    private var stopped = false
    private var complete = false
    private var retries = 0
    private var accepted = -1
    private var offeredAt: Long? = null

    val waiting get() = !running && !complete && !stopped
    val ready get() = waiting && accepted == round && offeredAt != null
    fun shouldOffer(now: Long) = waiting && (offeredAt?.let { now - it >= 10_000L } ?: true)
    fun offered(now: Long) { offeredAt = now }
    fun started() { running = true }

    fun accept(peerRound: Int) {
        if (stopped || peerRound < round || peerRound > round + 1) return
        if (peerRound > round && retries >= MAX_RETRIES) return
        accepted = maxOf(accepted, peerRound)
        if (!running && accepted > round) next()
    }

    fun finish(retryable: Boolean, success: Boolean) {
        running = false
        if (success && accepted <= round) complete = true
        else if ((success || retryable) && retries < MAX_RETRIES) next()
        else stop()
    }

    fun stop() { stopped = true }

    fun rearm(): MapNegotiation = MapNegotiation().also { fresh ->
        // Old completion callbacks must not overwrite a new approval.
        fresh.round = if (offeredAt != null) round + 1 else round
        if (fresh.round == round) fresh.accepted = accepted
    }

    private fun next() {
        round++
        retries++
        complete = false
        offeredAt = null
    }

    private companion object { const val MAX_RETRIES = 3 }
}
