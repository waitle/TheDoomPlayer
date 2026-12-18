package com.magicconch.survival.mesh

import java.io.ByteArrayOutputStream

class WireException(message: String) : Exception(message)

class ByteWriter {
    private val out = ByteArrayOutputStream()
    fun u8(v: Int) = apply { out.write(v and 0xFF) }
    fun u16(v: Int) = apply { u8(v shr 8); u8(v) }
    fun u32(v: Int) = apply { u16(v ushr 16); u16(v) }
    fun u64(v: Long) = apply { u32((v ushr 32).toInt()); u32(v.toInt()) }
    fun bytes(v: ByteArray) = apply { out.write(v) }
    fun lp8(v: ByteArray) = apply { require(v.size <= 0xFF); u8(v.size); bytes(v) }
    fun lp16(v: ByteArray) = apply { require(v.size <= 0xFFFF); u16(v.size); bytes(v) }
    fun toByteArray(): ByteArray = out.toByteArray()
}

class ByteReader(private val data: ByteArray) {
    private var pos = 0
    val remaining: Int get() = data.size - pos

    fun u8(): Int {
        need(1)
        return data[pos++].toInt() and 0xFF
    }

    fun u16(): Int = (u8() shl 8) or u8()
    fun u32(): Int = (u16() shl 16) or u16()
    fun u64(): Long = (u32().toLong() shl 32) or (u32().toLong() and 0xFFFFFFFFL)

    fun bytes(size: Int): ByteArray {
        need(size)
        return data.copyOfRange(pos, pos + size).also { pos += size }
    }

    fun lp8(): ByteArray = bytes(u8())
    fun lp16(): ByteArray = bytes(u16())
    fun rest(): ByteArray = bytes(remaining)

    private fun need(size: Int) {
        if (size < 0 || size > remaining) throw WireException("truncated")
    }
}

/**
 * 메시를 떠도는 패킷. 중계에 필요한 필드만 공개하고,
 * 보낸 사람·방·본문은 모두 [ciphertext] 안에 있다.
 */
class MeshPacket(
    val ttl: Int,
    val msgId: ByteArray,
    val nonce: ByteArray,
    val ciphertext: ByteArray,
    val version: Int = VERSION,
    val type: Int = TYPE_ROOM,
) {
    /**
     * 중복 제거와 동기화에 쓰는 ID. 내용 전체의 해시라서, 남의 msgId를 베낀 쓰레기가
     * 진짜 패킷을 막지 못한다. 홉마다 바뀌는 TTL은 넣지 않는다.
     */
    val shortId: String by lazy { MeshCrypto.sha256(msgId + nonce + ciphertext).copyOf(SHORT_ID_SIZE).hex() }
    val idHex: String get() = msgId.hex()

    fun aad(): ByteArray = ByteWriter().u8(version).u8(type).bytes(msgId).toByteArray()

    fun encode(ttlOverride: Int = ttl): ByteArray =
        ByteWriter().u8(version).u8(type).u8(ttlOverride).bytes(msgId).bytes(nonce).bytes(ciphertext).toByteArray()

    fun withTtl(newTtl: Int) = MeshPacket(newTtl, msgId, nonce, ciphertext, version, type)

    /** 이 패킷이 갈 수 있는 최대 홉 수. */
    val ttlCap: Int get() = when (type) {
        TYPE_PHOTO -> MAX_PHOTO_TTL
        TYPE_SIGNAL -> MAX_SIGNAL_TTL
        TYPE_CARRIER -> MAX_COPIES
        else -> MAX_TTL
    }

    /** 곧 낡아 버리는 패킷. 보관하지 않아 저장 후 전달 칸을 대화 메시지와 다투지 않는다. */
    val isEphemeral: Boolean get() = type == TYPE_SIGNAL

    companion object {
        const val VERSION = 1
        const val TYPE_ROOM = 1

        /** 사진 조각. 1M PHY 링크로만 중계하고 [MAX_PHOTO_TTL] 홉까지만 간다. 타입은 AAD에 들어가 위조할 수 없다. */
        const val TYPE_PHOTO = 2
        const val MAX_PHOTO_TTL = 7

        /** 일행 레이더 신호. 가까운 사람끼리 주고받으므로 몇 홉만 가고 보관하지 않는다. 이 값을 모르는 이전 버전은 중계하지 않는다. */
        const val TYPE_SIGNAL = 3
        /** For board records the mutable hop byte is the remaining carrier budget (zero means deliver only). */
        const val TYPE_CARRIER = 4
        const val MAX_COPIES = 8
        const val MAX_SIGNAL_TTL = 3
        const val ID_SIZE = 16
        const val SHORT_ID_SIZE = 8
        const val MAX_SIZE = 4096
        const val MAX_TTL = 12

        fun decode(data: ByteArray): MeshPacket? {
            if (data.size > MAX_SIZE) return null
            return try {
                val r = ByteReader(data)
                val version = r.u8()
                val type = r.u8()
                if (version != VERSION || (type != TYPE_ROOM && type != TYPE_PHOTO && type != TYPE_SIGNAL && type != TYPE_CARRIER)) return null
                val ttl = r.u8()
                val msgId = r.bytes(ID_SIZE)
                val nonce = r.bytes(MeshCrypto.NONCE_SIZE)
                val ciphertext = r.rest()
                if (ciphertext.size < MeshCrypto.TAG_SIZE) return null
                MeshPacket(ttl, msgId, nonce, ciphertext, version, type)
            } catch (_: WireException) {
                null
            }
        }
    }
}

object MessageKind {
    const val TEXT = 1
    const val LOCATION = 2
    const val SOS = 3
    const val RECEIPT = 4
    const val ROSTER = 5
    const val GROUP_KEY = 6
    const val GROUP_REMOVED = 7
    const val LEFT = 8
    const val PLACE = 9
    const val ROUTE = 10
    const val IMAGE = 11

    /** 여러 조각으로 나뉜 사진의 한 조각. 받는 쪽이 모아서 [IMAGE] 메시지 하나로 만든다. */
    const val IMAGE_PART = 12

    /** 일행 레이더 신호. 대화 기록에 남지 않는다. */
    const val RANGING = 13

    /** 게임 신호(수·동기화 요청). 대화 기록에 남지 않고 1:1·그룹 방 모두에서 쓴다. */
    const val GAME = 14

    /**
     * 짧은 음성 메모(AMR-NB). 사진처럼 [IMAGE_PART] 조각으로 보내고 포맷 바이트가 [PhotoFormat.AMR] 이다.
     * 직접 이 종류로 오는 패킷은 받지 않는다. 옛 버전은 모르는 포맷이라 조각을 버린다.
     */
    const val VOICE = 15

    /** 주인과 위성 기기 사이의 제어·상태·이벤트. 1:1 방에서만 쓰고 대화 기록에 남지 않는다. 옛 버전은 모르는 종류라 무시한다. */
    const val SATELLITE = 16
    const val BOARD = 17
    const val FAMILY_PLAN = 18
    const val FAMILY_SAVED = 19
}

/** 암호문 안쪽 내용. 서명은 [signedBytes] 전체를 덮으므로 다른 방으로 옮겨 재전송할 수 없다. */
class InnerMessage(
    val senderPub: ByteArray,
    val nick: String,
    val timestamp: Long,
    val seq: Int,
    val kind: Int,
    val roomId: ByteArray,
    val body: ByteArray,
    val signature: ByteArray = ByteArray(0),
) {
    private fun unsigned(): ByteArray = ByteWriter()
        .bytes(senderPub)
        .lp8(nick.toByteArray(Charsets.UTF_8))
        .u64(timestamp)
        .u32(seq)
        .u8(kind)
        .bytes(roomId)
        .lp16(body)
        .toByteArray()

    fun signedBytes(packetAad: ByteArray): ByteArray =
        ByteWriter().bytes(SIG_DOMAIN).lp8(packetAad).bytes(unsigned()).toByteArray()

    fun encode(): ByteArray = ByteWriter().bytes(unsigned()).bytes(signature).toByteArray()

    fun withSignature(sig: ByteArray) = InnerMessage(senderPub, nick, timestamp, seq, kind, roomId, body, sig)

    fun verify(packetAad: ByteArray): Boolean = MeshCrypto.verify(senderPub, signedBytes(packetAad), signature)

    companion object {
        const val ROOM_ID_SIZE = 16
        const val MAX_NICK_BYTES = 30
        private val SIG_DOMAIN = "mc-mesh-sig-v1".toByteArray()

        fun decode(data: ByteArray): InnerMessage? = try {
            val r = ByteReader(data)
            val pub = r.bytes(MeshCrypto.PUB_SIZE)
            val nickRaw = r.lp8()
            if (nickRaw.size > MAX_NICK_BYTES) throw WireException("nick")
            val timestamp = r.u64()
            val seq = r.u32()
            val kind = r.u8()
            val room = r.bytes(ROOM_ID_SIZE)
            val body = r.lp16()
            val sig = r.bytes(MeshCrypto.SIG_SIZE)
            if (r.remaining != 0) throw WireException("trailing")
            InnerMessage(pub, nickRaw.toString(Charsets.UTF_8), timestamp, seq, kind, room, body, sig)
        } catch (_: WireException) {
            null
        }
    }
}

/** 인접 기기 사이에서만 오가는 프레임. 중계되지 않는다. */
object LinkFrame {
    const val HELLO = 1
    const val PACKET = 2
    const val INV = 3
    const val WANT = 4
    const val PAIR = 5

    /** 방송으로 들은 RLNC 심볼([EdgeWire]). 받은 기기만 쓰고 더 넘기지 않는다. */
    const val AUTH = 8
    const val MAP_SYNC = 9
    const val EDGE = 6
    const val MAX_SIZE = 8192
    const val EPHEMERAL_SIZE = 8
    const val FLAG_PAIRING = 0x01

    fun hello(ephemeral: ByteArray, flags: Int, challenge: ByteArray = byteArrayOf()): ByteArray =
        ByteWriter().u8(HELLO).bytes(ephemeral).u8(flags).bytes(challenge).toByteArray()

    fun packet(encoded: ByteArray): ByteArray = ByteWriter().u8(PACKET).bytes(encoded).toByteArray()

    fun ids(type: Int, shortIds: List<String>): ByteArray {
        val w = ByteWriter().u8(type).u16(shortIds.size)
        shortIds.forEach { w.bytes(it.unhex()) }
        return w.toByteArray()
    }

    fun pair(payload: ByteArray): ByteArray = ByteWriter().u8(PAIR).bytes(payload).toByteArray()

    fun edge(symbol: ByteArray): ByteArray = ByteWriter().u8(EDGE).bytes(symbol).toByteArray()

    fun parseIds(r: ByteReader, maxCount: Int): List<String>? = try {
        val count = r.u16()
        if (count > maxCount) null
        else List(count) { r.bytes(MeshPacket.SHORT_ID_SIZE).hex() }
    } catch (_: WireException) {
        null
    }
}

/** GATT는 한 번에 MTU만큼만 보내므로 프레임 앞에 길이를 붙여 조각낸다. 링크 안에서 순서가 보장된다는 전제다. */
object LinkFramer {
    fun chunks(frame: ByteArray, chunkSize: Int): List<ByteArray> {
        require(frame.size <= LinkFrame.MAX_SIZE) { "frame too large" }
        require(chunkSize > 0)
        val stream = ByteWriter().u16(frame.size).bytes(frame).toByteArray()
        return (stream.indices step chunkSize).map { start ->
            stream.copyOfRange(start, minOf(start + chunkSize, stream.size))
        }
    }
}

class LinkDeframer {
    private var buffer = ByteArray(0)

    /** 완성된 프레임들을 돌려준다. 잘못된 길이면 [WireException] — 호출 측은 링크를 끊어야 한다. */
    fun feed(chunk: ByteArray): List<ByteArray> {
        if (buffer.size + chunk.size > LinkFrame.MAX_SIZE + 2) throw WireException("frame overflow")
        buffer += chunk
        val frames = mutableListOf<ByteArray>()
        while (buffer.size >= 2) {
            val length = ((buffer[0].toInt() and 0xFF) shl 8) or (buffer[1].toInt() and 0xFF)
            if (length == 0 || length > LinkFrame.MAX_SIZE) throw WireException("bad frame length")
            if (buffer.size < 2 + length) break
            frames += buffer.copyOfRange(2, 2 + length)
            buffer = buffer.copyOfRange(2 + length, buffer.size)
        }
        return frames
    }
}
