package com.magicconch.survival.walkie

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** 채널 코드가 같은 기기만 서로 발견하도록 코드에서 Nearby serviceId를 만든다. */
object WalkieChannel {
    private const val PREFIX = "com.magicconch.survival.walkie."

    fun normalize(code: String): String = code.trim().lowercase()

    fun serviceId(code: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(normalize(code).toByteArray(Charsets.UTF_8))
        return PREFIX + digest.copyOf(16).joinToString("") { "%02x".format(it) }
    }

    /** BLE 광고와 GATT 서비스에 쓰는 채널별 UUID. */
    fun bleServiceUuid(code: String): UUID {
        val b = ByteBuffer.wrap(derive("uuid", code))
        return UUID(b.getLong(), b.getLong())
    }

    fun key(code: String): ByteArray = derive("key", code).copyOf(16)

    /** 채널에 있다고 알리는 신호([PresenceCodec]) 앞에 붙는 16비트 꼬리표. 듣는 쪽이 저장된 채널의 신호만 거르는 데 쓴다. */
    fun presenceTag(code: String): Int = ByteBuffer.wrap(derive("presence", code)).getShort().toInt() and 0xFFFF

    /** 앞 16바이트는 암호화, 뒤 16바이트는 인증에 쓴다. */
    fun presenceKey(code: String): ByteArray = derive("presence-key", code)

    private fun derive(purpose: String, code: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest("magicconch-walkie-v1|$purpose|${normalize(code)}".toByteArray(Charsets.UTF_8))
}

/**
 * BLE 프레임 암호화(AES-GCM). 평문 BLE는 근처 누구나 들을 수 있어 채널 코드에서 만든 키로 감싼다.
 * 비밀성은 코드의 추측 난이도만큼이고, 재전송 공격은 막지 않는다. 메인 스레드에서만 호출한다.
 */
class WalkieCipher(code: String, random: SecureRandom = SecureRandom()) {
    private val key = SecretKeySpec(WalkieChannel.key(code), "AES")
    private val session = random.nextInt()
    private var counter = 0

    fun seal(plain: ByteArray): ByteArray {
        val shortNonce = ByteBuffer.allocate(NONCE_BYTES).putInt(session).putInt(counter++).array()
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, shortNonce.copyOf(12)))
        return shortNonce + cipher.doFinal(plain)
    }

    /** 키가 다르거나 변조되었으면 null. */
    fun open(sealed: ByteArray): ByteArray? {
        if (sealed.size < NONCE_BYTES + TAG_BITS / 8) return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed.copyOf(NONCE_BYTES).copyOf(12)))
            cipher.doFinal(sealed, NONCE_BYTES, sealed.size - NONCE_BYTES)
        }.getOrNull()
    }

    private companion object {
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val NONCE_BYTES = 8 // 세션 난수 4바이트 + 카운터 4바이트. 전파 시간을 아끼려 12바이트 중 8바이트만 보낸다.
        const val TAG_BITS = 96
    }
}

/** AMR-NB 프레임 묶음. 저대역 무선에 맞춰 20ms 프레임 3개를 한 패킷으로 보낸다. */
object Amr {
    const val FRAMES_PER_PACKET = 3

    // 프레임 유형별 본문 길이(첫 바이트 제외). 4.75~12.2kbps, 8은 무음 설명 프레임, 15는 데이터 없음.
    private val BODY_BYTES = intArrayOf(12, 13, 15, 17, 19, 20, 26, 31, 5, -1, -1, -1, -1, -1, -1, 0)

    fun join(frames: List<ByteArray>): ByteArray = frames.fold(ByteArray(0)) { all, frame -> all + frame }

    /** 형식이 맞지 않으면 null. */
    fun split(packet: ByteArray): List<ByteArray>? {
        val frames = ArrayList<ByteArray>(FRAMES_PER_PACKET)
        var at = 0
        while (at < packet.size) {
            val body = BODY_BYTES[(packet[at].toInt() shr 3) and 0x0F]
            if (body < 0 || at + 1 + body > packet.size) return null
            frames += packet.copyOfRange(at, at + 1 + body)
            at += 1 + body
        }
        return frames
    }
}

/** Nearby 엔드포인트 이름에 기기 ID와 닉네임을 함께 싣는다. */
data class WalkiePeer(val id: Int, val nick: String) {
    fun endpointName(): String = "%08x:%s".format(id, nick.take(MAX_NICK))

    companion object {
        const val MAX_NICK = 20

        fun parse(name: String): WalkiePeer? {
            if (name.length < 9 || name[8] != ':') return null
            val id = name.substring(0, 8).toLongOrNull(16)?.toInt() ?: return null
            return if (id == 0) null else WalkiePeer(id, name.substring(9))
        }
    }
}

/** 중심 기기가 둘이면 ID가 작은 쪽만 남는다. 양쪽이 같은 규칙을 따르므로 한 그룹으로 합쳐진다. */
object Election {
    fun shouldYield(myId: Int, otherHubId: Int): Boolean = Integer.compareUnsigned(otherHubId, myId) < 0
}

/** 한 번에 한 명만 말하도록 중심 기기가 발언권을 관리한다. */
class FloorArbiter(private val clock: () -> Long, private val timeoutMs: Long = 3_000L) {
    var holder = 0
        private set
    var holderNick = ""
        private set
    private var lastAudioAt = 0L

    fun request(id: Int, nick: String): Boolean {
        if (holder != 0 && holder != id) return false
        holder = id
        holderNick = nick
        lastAudioAt = clock()
        return true
    }

    fun release(id: Int): Boolean {
        if (holder != id || id == 0) return false
        clear()
        return true
    }

    fun onAudio(id: Int): Boolean {
        if (holder != id || id == 0) return false
        lastAudioAt = clock()
        return true
    }

    /** 음성이 끊긴 채 발언권을 쥐고 있으면 풀어 준다. 상태가 바뀌었으면 true. */
    fun expire(): Boolean {
        if (holder == 0 || clock() - lastAudioAt < timeoutMs) return false
        clear()
        return true
    }

    private fun clear() {
        holder = 0
        holderNick = ""
    }
}

sealed interface WalkieFrame {
    class Audio(val talker: Int, val predictor: Int, val index: Int, val data: ByteArray) : WalkieFrame
    data object FloorRequest : WalkieFrame
    data object FloorRelease : WalkieFrame
    data class FloorState(val holder: Int, val members: Int, val nick: String) : WalkieFrame
    class AmrAudio(val talker: Int, val data: ByteArray) : WalkieFrame
    data class Hello(val id: Int, val nick: String) : WalkieFrame
    data object Bye : WalkieFrame

    /** 중심 기기가 자리가 없어 받지 않았다. [max]는 이 채널에 들어올 수 있는 인원(중심 기기 포함)이다. */
    data class Full(val max: Int) : WalkieFrame

    companion object {
        private const val AUDIO: Byte = 1
        private const val REQUEST: Byte = 2
        private const val RELEASE: Byte = 3
        private const val STATE: Byte = 4
        private const val AMR: Byte = 5
        private const val HELLO: Byte = 6
        private const val BYE: Byte = 7
        private const val FULL: Byte = 8
        private const val MAX_AUDIO_BYTES = 4096

        fun encode(frame: WalkieFrame): ByteArray = when (frame) {
            is Audio -> ByteBuffer.allocate(8 + frame.data.size)
                .put(AUDIO).putInt(frame.talker).putShort(frame.predictor.toShort()).put(frame.index.toByte()).put(frame.data).array()
            FloorRequest -> byteArrayOf(REQUEST)
            FloorRelease -> byteArrayOf(RELEASE)
            Bye -> byteArrayOf(BYE)
            is Full -> byteArrayOf(FULL, frame.max.coerceIn(0, 255).toByte())
            is AmrAudio -> ByteBuffer.allocate(5 + frame.data.size).put(AMR).putInt(frame.talker).put(frame.data).array()
            is Hello -> {
                val nick = frame.nick.take(WalkiePeer.MAX_NICK).toByteArray(Charsets.UTF_8)
                ByteBuffer.allocate(5 + nick.size).put(HELLO).putInt(frame.id).put(nick).array()
            }
            is FloorState -> {
                val nick = frame.nick.take(WalkiePeer.MAX_NICK).toByteArray(Charsets.UTF_8)
                ByteBuffer.allocate(7 + nick.size)
                    .put(STATE).putInt(frame.holder).put(frame.members.coerceIn(0, 255).toByte()).put(nick.size.toByte()).put(nick).array()
            }
        }

        /** 형식이 맞지 않으면 null. */
        fun decode(bytes: ByteArray): WalkieFrame? {
            if (bytes.isEmpty()) return null
            val b = ByteBuffer.wrap(bytes)
            return when (b.get()) {
                AUDIO -> {
                    if (bytes.size < 8 || bytes.size - 8 > MAX_AUDIO_BYTES) return null
                    val talker = b.getInt()
                    val predictor = b.getShort().toInt()
                    val index = b.get().toInt()
                    if (index !in 0..Adpcm.MAX_INDEX) return null
                    Audio(talker, predictor, index, ByteArray(b.remaining()).also(b::get))
                }
                REQUEST -> FloorRequest.takeIf { bytes.size == 1 }
                RELEASE -> FloorRelease.takeIf { bytes.size == 1 }
                BYE -> Bye.takeIf { bytes.size == 1 }
                FULL -> if (bytes.size == 2) Full(b.get().toInt() and 0xFF) else null
                AMR -> {
                    if (bytes.size < 5 || bytes.size - 5 > MAX_AUDIO_BYTES) return null
                    AmrAudio(b.getInt(), ByteArray(b.remaining()).also(b::get))
                }
                HELLO -> {
                    if (bytes.size < 5 || bytes.size - 5 > WalkiePeer.MAX_NICK * 4) return null
                    Hello(b.getInt(), ByteArray(b.remaining()).also(b::get).toString(Charsets.UTF_8))
                }
                STATE -> {
                    if (bytes.size < 7) return null
                    val holder = b.getInt()
                    val members = b.get().toInt() and 0xFF
                    val size = b.get().toInt() and 0xFF
                    if (size != b.remaining()) return null
                    FloorState(holder, members, ByteArray(size).also(b::get).toString(Charsets.UTF_8))
                }
                else -> null
            }
        }
    }
}

/**
 * IMA ADPCM(4비트). 음성을 1/4로 줄인다. 프레임마다 시작 상태를 함께 보내므로
 * 앞 프레임을 잃어도 다음 프레임부터 정상으로 복원된다.
 */
object Adpcm {
    const val MAX_INDEX = 88

    private val STEPS = intArrayOf(
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118,
        130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963, 1060,
        1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484,
        7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767,
    )
    private val INDEX_DELTA = intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8)

    class State(var predictor: Int = 0, var index: Int = 0)

    private fun advance(state: State, nibble: Int) {
        val step = STEPS[state.index]
        var delta = step shr 3
        if (nibble and 4 != 0) delta += step
        if (nibble and 2 != 0) delta += step shr 1
        if (nibble and 1 != 0) delta += step shr 2
        val next = if (nibble and 8 != 0) state.predictor - delta else state.predictor + delta
        state.predictor = next.coerceIn(-32768, 32767)
        state.index = (state.index + INDEX_DELTA[nibble and 7]).coerceIn(0, MAX_INDEX)
    }

    /** [samples]를 인코딩하고 [state]를 다음 프레임 시작 상태로 옮긴다. */
    fun encode(samples: ShortArray, state: State): ByteArray {
        val out = ByteArray((samples.size + 1) / 2)
        samples.forEachIndexed { i, sample ->
            var diff = sample - state.predictor
            var nibble = 0
            if (diff < 0) { nibble = 8; diff = -diff }
            var step = STEPS[state.index]
            if (diff >= step) { nibble = nibble or 4; diff -= step }
            step = step shr 1
            if (diff >= step) { nibble = nibble or 2; diff -= step }
            step = step shr 1
            if (diff >= step) nibble = nibble or 1
            advance(state, nibble)
            val packed = out[i / 2].toInt() or (if (i % 2 == 0) nibble else nibble shl 4)
            out[i / 2] = packed.toByte()
        }
        return out
    }

    fun decode(data: ByteArray, predictor: Int, index: Int): ShortArray {
        val state = State(predictor, index)
        val out = ShortArray(data.size * 2)
        data.forEachIndexed { i, byte ->
            val value = byte.toInt() and 0xFF
            advance(state, value and 0x0F)
            out[i * 2] = state.predictor.toShort()
            advance(state, value shr 4)
            out[i * 2 + 1] = state.predictor.toShort()
        }
        return out
    }
}
