package com.magicconch.survival.transfer

import java.util.Base64

/** A small file is presented in numbered QR frames with an XOR repair frame per group of six.
 * Each frame carries the signed manifest, so a reader can start in the middle of the loop. */
internal object PackOptical {
    const val LIMIT = 64 * 1024
    private const val BLOCK = 512
    private const val GROUP = 6
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder = Base64.getUrlDecoder()
    private fun blocks(size: Int) = (size + BLOCK - 1) / BLOCK
    fun count(size: Int): Int {
        require(size in 1..LIMIT)
        val n = blocks(size)
        return n + (n + GROUP - 1) / GROUP
    }

    class Sender(val bytes: ByteArray, val index: PackIndex, val attestation: String) {
        init {
            require(bytes.size in 1..LIMIT && index.size == bytes.size.toLong() && index.verified(0, bytes))
            require(PackAttestation.verified(index.id, attestation))
        }
        private val header = "MC-QRF1/${encoder.encodeToString(index.wire)}/$attestation/"
        val count = count(bytes.size)
        fun frame(number: Int): String {
            require(number in 0 until count)
            val group = number / (GROUP + 1)
            val start = group * GROUP
            val span = minOf(GROUP, blocks(bytes.size) - start)
            val offset = number % (GROUP + 1)
            val payload = if (offset < span) {
                val at = (start + offset) * BLOCK
                bytes.copyOfRange(at, minOf(at + BLOCK, bytes.size))
            } else ByteArray(BLOCK).also { repair ->
                for (p in start * BLOCK until minOf((start + span) * BLOCK, bytes.size)) {
                    repair[p % BLOCK] = (repair[p % BLOCK].toInt() xor bytes[p].toInt()).toByte()
                }
            }
            return "$header$number/${encoder.encodeToString(payload)}"
        }
    }

    class Receiver {
        var index: PackIndex? = null
            private set
        private var signature: String? = null
        private val parts = mutableMapOf<Int, ByteArray>()
        val frames get() = parts.size
        val signer get() = signature?.take(64)?.let { com.magicconch.survival.mesh.fingerprintOf(it.chunked(2).map { s -> s.toInt(16).toByte() }.toByteArray()) }
        fun add(frame: String): Boolean {
            if (frame.length > 2600) return false
            val fields = frame.split('/')
            if (fields.size != 5 || fields[0] != "MC-QRF1") return false
            return runCatching {
                val raw = decoder.decode(fields[1])
                require(raw.size <= 820)
                val id = hex(PackIndex.digest(raw))
                val previous = index
                require(previous == null || (id == previous.id && signature == fields[2]))
                val meta = previous ?: PackIndex.read(raw, id).also {
                    require(it.size <= LIMIT && PackAttestation.verified(id, fields[2]))
                }
                val n = fields[3].toInt()
                val size = meta.size.toInt()
                require(n in 0 until count(size))
                val g = n / (GROUP + 1)
                val offset = n % (GROUP + 1)
                val start = g * GROUP
                val span = minOf(GROUP, blocks(size) - start)
                val expected = if (offset < span) minOf(BLOCK, size - (start + offset) * BLOCK) else BLOCK
                val payload = decoder.decode(fields[4])
                require(payload.size == expected)
                index = meta
                signature = fields[2]
                parts[n] = payload
                true
            }.getOrDefault(false)
        }
        fun verifiedFile(): ByteArray? {
            val meta = index ?: return null
            val out = ByteArray(meta.size.toInt())
            val total = blocks(out.size)
            for (start in 0 until total step GROUP) {
                val span = minOf(GROUP, total - start)
                val first = (start / GROUP) * (GROUP + 1)
                val absent = (0 until span).filter { first + it !in parts }
                if (absent.size > 1) return null
                val repair = if (absent.isEmpty()) null else parts[first + span]?.copyOf() ?: return null
                for (offset in 0 until span) {
                    val p = parts[first + offset] ?: continue
                    p.copyInto(out, (start + offset) * BLOCK)
                    if (repair != null) for (i in p.indices) repair[i] = (repair[i].toInt() xor p[i].toInt()).toByte()
                }
                if (repair != null) {
                    val at = (start + absent.single()) * BLOCK
                    repair.copyInto(out, at, 0, minOf(BLOCK, out.size - at))
                }
            }
            return out.takeIf { meta.verified(0, it) }
        }
    }
}
