package com.magicconch.survival.mesh

import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject

/** Durable direct messages use a separate forward-only chain in each direction.
 * A bounded window retains keys for delayed mesh packets; no previous chain roots are stored.
 * This is a symmetric sending chain, with no post-compromise DH recovery. */
internal data class DirectChain(val secret: ByteArray, val index: Int = 0, val skipped: Map<Int, ByteArray> = emptyMap()) {
    data class Step(val key: ByteArray, val next: DirectChain)

    fun send(): Step {
        check(index < Int.MAX_VALUE)
        return Step(mac(secret, byteArrayOf(1)), DirectChain(mac(secret, byteArrayOf(2)), index + 1))
    }

    fun receive(wanted: Int): Step? {
        if (wanted < index) return skipped[wanted]?.let { Step(it, copy(skipped = skipped - wanted)) }
        if (wanted == Int.MAX_VALUE || wanted.toLong() - index > MAX_GAP) return null
        val keep = LinkedHashMap(skipped.filterKeys { it >= wanted - WINDOW })
        var chain = this
        while (chain.index < wanted) {
            val step = chain.send()
            if (chain.index >= wanted - WINDOW) keep[chain.index] = step.key
            chain = step.next
        }
        val step = chain.send()
        return Step(step.key, step.next.copy(skipped = keep))
    }

    fun json(): JSONObject = JSONObject().put("secret", secret.hex()).put("index", index)
        .put("skipped", JSONObject().also { out -> skipped.forEach { (i, k) -> out.put(i.toString(), k.hex()) } })

    companion object {
        private const val WINDOW = 128
        private const val MAX_GAP = 2048
        fun read(o: JSONObject): DirectChain {
            val index = o.getInt("index")
            val keys = o.getJSONObject("skipped")
            require(index >= 0 && keys.length() <= WINDOW)
            fun key(hex: String) = hex.unhex().also { require(it.size == 32) }
            val skipped = keys.keys().asSequence().associate {
                val number = it.toInt()
                require(number >= 0 && number < index)
                number to key(keys.getString(it))
            }
            return DirectChain(key(o.getString("secret")), index, skipped)
        }

        fun mac(key: ByteArray, data: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            doFinal(data)
        }
    }
}

internal class DirectSession(var send: DirectChain, var receive: DirectChain) {
    fun json() = JSONObject().put("send", send.json()).put("receive", receive.json())

    companion object {
        private fun derive(root: ByteArray, purpose: String) =
            MeshCrypto.hkdf(root, "mc-dm-chain-v1/$purpose".toByteArray())

        fun create(root: ByteArray, self: String, peer: String) =
            DirectSession(DirectChain(derive(root, self)), DirectChain(derive(root, peer)))

        // Kept for room functions (walkie, ephemeral signaling) and header lookup. Cannot derive chains.
        fun roomKey(root: ByteArray) = derive(root, "room")
        fun read(o: JSONObject) = DirectSession(DirectChain.read(o.getJSONObject("send")), DirectChain.read(o.getJSONObject("receive")))

        // Mask the counter and authenticate it before spending CPU on skipped message keys.
        // msgId is a fresh random 128-bit value. Relays continue to see opaque headers.
        fun nonce(roomKey: ByteArray, id: ByteArray, index: Int): ByteArray {
            val mask = ByteReader(DirectChain.mac(roomKey, byteArrayOf(1) + id)).u32()
            val head = ByteWriter().u32(index xor mask).toByteArray()
            return head + DirectChain.mac(roomKey, byteArrayOf(2) + id + head).copyOf(8)
        }

        fun counter(roomKey: ByteArray, packet: MeshPacket): Int? {
            val head = packet.nonce.copyOfRange(0, 4)
            val tag = DirectChain.mac(roomKey, byteArrayOf(2) + packet.msgId + head).copyOf(8)
            if (!MessageDigest.isEqual(tag, packet.nonce.copyOfRange(4, 12))) return null
            return ByteReader(head).u32() xor ByteReader(DirectChain.mac(roomKey, byteArrayOf(1) + packet.msgId)).u32()
        }
    }
}
