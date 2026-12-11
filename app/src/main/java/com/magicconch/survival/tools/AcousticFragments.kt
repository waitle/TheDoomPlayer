package com.magicconch.survival.tools

import com.magicconch.survival.mesh.MeshPacket
import com.magicconch.survival.mesh.Rlnc
import java.nio.ByteBuffer
import java.security.MessageDigest

/** Larger encrypted chat packets reuse the BLE mesh erasure code. Only one bounded assembly is kept. */
internal object AcousticFragments {
    private const val BLOCK = 192
    private const val DIGEST = 16
    private const val OVERHEAD = DIGEST + 2 + 2

    private fun digest(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data).copyOf(DIGEST)

    fun frames(packet: ByteArray): Sequence<AcousticCodec.Frame> {
        require(packet.size in 1..MeshPacket.MAX_SIZE)
        if (packet.size <= AcousticCodec.MAX) return sequenceOf(AcousticCodec.Frame(AcousticCodec.MESH, packet))
        val k = Rlnc.blocks(packet, BLOCK)
        val id = digest(packet)
        return (0 until k + 2).asSequence().map { seed ->
            val bytes = ByteBuffer.allocate(OVERHEAD + BLOCK)
                .put(id).putShort(packet.size.toShort()).putShort(seed.toShort())
                .put(Rlnc.encode(packet, BLOCK, seed)).array()
            AcousticCodec.Frame(AcousticCodec.FRAGMENT, bytes)
        }
    }

    class Assembly {
        private var id = ByteArray(0)
        private var length = 0
        private var decoder: Rlnc.Decoder? = null
        fun add(bytes: ByteArray): ByteArray? {
            if (bytes.size != BLOCK + OVERHEAD) return null
            val wire = ByteBuffer.wrap(bytes)
            val incomingId = ByteArray(DIGEST).also { wire.get(it) }
            val len = wire.short.toInt() and 65535
            if (len !in (AcousticCodec.MAX + 1)..MeshPacket.MAX_SIZE) return null
            val k = (len + BLOCK - 1) / BLOCK
            val seed = wire.short.toInt() and 65535
            if (seed >= k + 2) return null
            if (len != length || !id.contentEquals(incomingId)) {
                id = incomingId
                length = len
                decoder = Rlnc.Decoder(k, BLOCK)
            }
            val d = decoder ?: return null
            d.add(seed, ByteArray(BLOCK).also { wire.get(it) })
            val candidate = d.decode(length) ?: return null
            decoder = null
            length = 0
            return candidate.takeIf { digest(it).contentEquals(incomingId) }
        }
    }
}
