package com.magicconch.survival.ranging

import com.magicconch.survival.mesh.ByteReader
import com.magicconch.survival.mesh.ByteWriter
import com.magicconch.survival.mesh.WireException
import java.security.SecureRandom

/** UWB 세션을 열 때 두 기기가 같아야 하는 값. 주소는 UWB 단축 주소(16비트)다. */
data class UwbParams(
    val sessionId: Int,
    val channel: Int,
    val preamble: Int,
    /** STS 키 정보(공급자 ID 2바이트 + IV 6바이트). */
    val key: ByteArray,
    val controllerAddr: Int,
    val multicast: Boolean = false,
) {
    val tag: Int get() = sessionId and 0xFF

    companion object {
        const val KEY_SIZE = 8
        private val random = SecureRandom()

        fun newSessionId(): Int {
            while (true) random.nextInt().let { if (it != 0) return it }
        }

        /** 0으로 시작하는 공급자 ID를 거부하는 기기가 있을 수 있어 앞 두 바이트는 0이 아니게 만든다. */
        fun newKey(): ByteArray = ByteArray(KEY_SIZE).also {
            random.nextBytes(it)
            if (it[0].toInt() == 0) it[0] = 1
            if (it[1].toInt() == 0) it[1] = 1
        }
    }
}

/**
 * 찾는 사람이 SOS 기기에 UWB 측정을 요청하는 BLE 광고. SOS 기기는 모르는 사람의 요청도 받아야 하므로
 * 암호화하지 않는다. 듣는 사람이 키를 알 수 있어 측정값을 위조할 수 있지만, SOS 자체도 이미 거짓일 수 있다.
 */
object FindInviteCodec {
    const val MAGIC = 0xC6
    const val SIZE = 21

    fun encode(targetId: Int, p: UwbParams): ByteArray = ByteWriter()
        .u8(MAGIC).u32(targetId).u16(p.controllerAddr).u32(p.sessionId).u8(p.channel).u8(p.preamble).bytes(p.key)
        .toByteArray()

    fun decode(data: ByteArray?): Pair<Int, UwbParams>? {
        if (data == null || data.size != SIZE) return null
        return try {
            val r = ByteReader(data)
            if (r.u8() != MAGIC) return null
            val target = r.u32()
            val addr = r.u16()
            val session = r.u32()
            val channel = r.u8()
            val preamble = r.u8()
            val key = r.bytes(UwbParams.KEY_SIZE)
            if (session == 0) null else target to UwbParams(session, channel, preamble, key, addr)
        } catch (_: WireException) {
            null
        }
    }
}

/**
 * 일행 레이더에서 "이 신호가 그 사람"임을 알리는 BLE 광고. 메시 링크는 상대가 누구인지 드러내지 않아
 * 사람별 신호 세기를 잴 수 없으므로, 암호 채널로 나눈 세션 전용 토큰을 내보낸다.
 */
object RadarPresenceCodec {
    const val MAGIC = 0xC7
    const val TOKEN_SIZE = 8
    private val random = SecureRandom()

    fun newToken(): ByteArray = ByteArray(TOKEN_SIZE).also { random.nextBytes(it) }

    fun encode(token: ByteArray): ByteArray {
        require(token.size == TOKEN_SIZE)
        return byteArrayOf(MAGIC.toByte()) + token
    }

    fun decode(data: ByteArray?): ByteArray? {
        if (data == null || data.size != TOKEN_SIZE + 1 || (data[0].toInt() and 0xFF) != MAGIC) return null
        return data.copyOfRange(1, data.size)
    }
}

/** 메시 1:1 암호 채널로 오가는 레이더 신호. 저장·중계 보관하지 않는 패킷에 실린다. */
sealed class RadarSignal {
    abstract val sessionId: Int

    class Invite(override val sessionId: Int, val token: ByteArray) : RadarSignal()
    class Accept(override val sessionId: Int, val token: ByteArray, val uwbCapable: Boolean) : RadarSignal()

    /** [fixAgeSec]는 보내는 쪽 기준 위치의 나이다. 시각 대신 나이를 보내 두 기기의 시계가 달라도 맞는다. */
    class Position(override val sessionId: Int, val lat: Double, val lon: Double, val accuracyM: Int?, val fixAgeSec: Int) : RadarSignal()

    /** UWB 한 판을 여는 제안. [params]의 세션 번호가 판 번호다. */
    class UwbOffer(override val sessionId: Int, val params: UwbParams) : RadarSignal()
    class UwbAnswer(override val sessionId: Int, val round: Int, val addr: Int) : RadarSignal()
    class Radio(override val sessionId: Int, val round: Int, val frame: ByteArray) : RadarSignal()
    /** Displacements in centimetres from the explicitly agreed common starting point. */
    class Walk(override val sessionId: Int, val origin: Int, val tick: Int, val east: Int, val north: Int, val up: Int?) : RadarSignal()
    class End(override val sessionId: Int) : RadarSignal()

    fun encode(): ByteArray = when (this) {
        is Invite -> ByteWriter().u8(INVITE).u32(sessionId).bytes(token).toByteArray()
        is Accept -> ByteWriter().u8(ACCEPT).u32(sessionId).bytes(token).u8(if (uwbCapable) 1 else 0).toByteArray()
        is Position -> ByteWriter().u8(POSITION).u32(sessionId)
            .u32(Math.round(lat * COORD_SCALE).toInt()).u32(Math.round(lon * COORD_SCALE).toInt())
            .u16(accuracyM?.coerceIn(0, 0xFFFE) ?: NO_ACCURACY)
            .u16(fixAgeSec.coerceIn(0, 0xFFFF))
            .toByteArray()
        is UwbOffer -> ByteWriter().u8(UWB_OFFER).u32(sessionId).u32(params.sessionId)
            .u8(if (params.multicast) FLAG_MULTICAST else 0)
            .u8(params.channel).u8(params.preamble).bytes(params.key).u16(params.controllerAddr)
            .toByteArray()
        is UwbAnswer -> ByteWriter().u8(UWB_ANSWER).u32(sessionId).u32(round).u16(addr).toByteArray()
        is Radio -> ByteWriter().u8(RADIO).u32(sessionId).u32(round).bytes(frame).toByteArray()
        is Walk -> ByteWriter().u8(WALK).u32(sessionId).u32(origin).u32(tick)
            .u32(east).u32(north).u32(up ?: Int.MIN_VALUE).toByteArray()
        is End -> ByteWriter().u8(END).u32(sessionId).toByteArray()
    }

    companion object {
        private const val INVITE = 1
        private const val ACCEPT = 2
        private const val POSITION = 3
        private const val END = 4
        private const val UWB_OFFER = 5
        private const val UWB_ANSWER = 6
        // 7 was used by acoustic ranging and must not be reused.
        private const val RADIO = 8
        private const val WALK = 9
        private const val FLAG_MULTICAST = 1
        private const val NO_ACCURACY = 0xFFFF
        private const val COORD_SCALE = 1e7

        fun decode(body: ByteArray): RadarSignal? = try {
            val r = ByteReader(body)
            val kind = r.u8()
            val session = r.u32()
            val signal: RadarSignal? = when (kind) {
                INVITE -> Invite(session, r.bytes(RadarPresenceCodec.TOKEN_SIZE))
                ACCEPT -> {
                    val token = r.bytes(RadarPresenceCodec.TOKEN_SIZE)
                    Accept(session, token, r.u8() != 0)
                }
                POSITION -> {
                    val lat = r.u32() / COORD_SCALE
                    val lon = r.u32() / COORD_SCALE
                    val accuracy = r.u16().takeIf { it != NO_ACCURACY }
                    val age = r.u16()
                    if (lat !in -90.0..90.0 || lon !in -180.0..180.0) null else Position(session, lat, lon, accuracy, age)
                }
                UWB_OFFER -> {
                    val round = r.u32()
                    val flags = r.u8()
                    val channel = r.u8()
                    val preamble = r.u8()
                    val key = r.bytes(UwbParams.KEY_SIZE)
                    val addr = r.u16()
                    if (round == 0) null else UwbOffer(session, UwbParams(round, channel, preamble, key, addr, flags and FLAG_MULTICAST != 0))
                }
                UWB_ANSWER -> {
                    val round = r.u32()
                    val addr = r.u16()
                    if (round == 0) null else UwbAnswer(session, round, addr)
                }
                RADIO -> {
                    val round = r.u32()
                    if (round == 0 || r.remaining > 1024) null else Radio(session, round, r.rest())
                }
                WALK -> {
                    val origin = r.u32()
                    val tick = r.u32()
                    val east = r.u32()
                    val north = r.u32()
                    val up = r.u32().takeUnless { it == Int.MIN_VALUE }
                    if (origin == 0 || tick < 0 || east !in -1_000_000..1_000_000 || north !in -1_000_000..1_000_000 ||
                        up != null && up !in -100_000..100_000) null else Walk(session, origin, tick, east, north, up)
                }
                END -> End(session)
                else -> null
            }
            if (signal == null || session == 0 || r.remaining != 0) null else signal
        } catch (_: WireException) {
            null
        }
    }
}
