package com.magicconch.survival.game.net

/**
 * 게임 신호의 바이트 구조. 한 신호는 64바이트 이하(메시 신호 한도)이고 모두 1~13바이트 머리말 + 짧은 수 데이터다.
 *
 *  OPEN  [op][matchHi][matchLo][game][ver][maxPlayers][seed×4][proto] 대기실 안내(방장이 되풀이해 보냄)
 *  JOIN  [op][matchHi][matchLo][game][ver][proto]                    자리 요청(참가자). 게임·버전이 다르면 방장이 앉히지 않는다
 *  ROSTER [op][matchHi][matchLo][botMaskHi][botMaskLo][pubHash×4…]   자리 전체 목록(방장). pubHash 는 공개키 앞 4바이트, 순서가 곧 자리
 *  START [op][matchHi][matchLo][players][roster×4]                   방장: 시작. roster 는 자리 목록의 지문이라, 옛 목록을 가진 기기는 새 목록을 받을 때까지 기다린다
 *  MOVE  [op][matchHi][matchLo][idxHi][idxLo][seat][payload…]         수. idx 는 0부터 연속 번호
 *  SYNC  [op][matchHi][matchLo][fromHi][fromLo]                      idx 부터 다시 보내 달라는 요청
 *  BEAT  [op][matchHi][matchLo][countHi][countLo][print×4][seat×2…]  내가 아는 수의 개수와 수 목록의 지문. 동시 게임은 자리별 수 개수를 덧붙인다
 *  LEAVE [op][matchHi][matchLo][seat]                                 그 자리가 나감(스스로 나가거나, 오래 말이 없어 남이 알림)
 *  VOTE  [op][matchHi][matchLo]                                       끝난 판에서 다시하기를 누름
 *  REMATCH [op][matchHi][matchLo][newHi][newLo][seed×4]               방장: 모두 동의했으니 새 판 번호로 옮긴다
 *  SYNC_SEAT [op][matchHi][matchLo][seat][fromHi][fromLo]            동시 게임: 그 자리의 수를 from 번부터 다시 보내 달라는 요청
 *  RESULT [op][matchHi][matchLo][winner]                             방장: 동시 게임의 승자 확정(255 는 무승부)
 *  RELAY [op][matchHi][matchLo][fromHash×4][inner…]                   방장: 다른 메시 방에 있는 참가자의 신호를 옮겨 준다. inner 는 위 형식 그대로
 *
 * RELAY 는 한 판에 서로 다른 방(1:1 여러 개, 공개 방)으로 초대한 사람이 섞일 때만 나온다. 한 방에서만 하는 판의 신호는 그대로다.
 * 옛 기기는 모르는 op 를 버린다.
 *
 * 닉네임·시간·서명은 메시 바깥 봉투가 이미 갖고 있으므로 여기서는 싣지 않는다.
 * 같은 판 전체를 매번 보내던 GameNest 와 달리 한 수가 보통 8~12바이트라 BLE 한 번의 쓰기로 끝난다.
 */
object GameCodec {
    const val MAX_BODY = 64
    const val MAX_PAYLOAD = MAX_BODY - 6

    const val OPEN = 1
    const val JOIN = 2
    const val MOVE = 4
    const val SYNC = 5
    const val BEAT = 6
    const val START = 7
    const val ROSTER = 8
    const val LEAVE = 9
    const val VOTE = 10
    const val REMATCH = 11
    const val SYNC_SEAT = 12
    const val RESULT = 13
    const val RELAY = 14

    /** 대전 절차가 바뀌면 올린다. OPEN 길이나 이 값이 다르면 서로 대기실에 들어오지 못한다. */
    const val PROTO = 3

    sealed interface Msg {
        val match: Int
    }
    class Open(override val match: Int, val game: Int, val version: Int, val players: Int, val seed: Int) : Msg
    /** 3바이트 옛 형식이나 값이 빠진 JOIN 은 [game]·[version] 이 맞지 않아 거절된다. */
    class Join(override val match: Int, val game: Int = -1, val version: Int = -1, val proto: Int = PROTO) : Msg
    /** [hashes] 의 순서가 자리 번호다. [botMask] 의 비트가 켜진 자리는 컴퓨터다. */
    class Roster(override val match: Int, val hashes: IntArray, val botMask: Int) : Msg
    class Move(override val match: Int, val index: Int, val seat: Int, val payload: ByteArray) : Msg
    class Sync(override val match: Int, val from: Int) : Msg
    /** [seatCounts] 는 동시 게임에서만 싣는다. */
    class Beat(override val match: Int, val count: Int, val print: Int = 0, val seatCounts: IntArray? = null) : Msg
    class Start(override val match: Int, val players: Int, val roster: Int) : Msg
    class Leave(override val match: Int, val seat: Int) : Msg
    class Vote(override val match: Int) : Msg
    class Rematch(override val match: Int, val next: Int, val seed: Int) : Msg
    class SyncSeat(override val match: Int, val seat: Int, val from: Int) : Msg
    /** [winner] 가 -1 이면 무승부. */
    class Result(override val match: Int, val winner: Int) : Msg
    /** [from] 이 보낸 [inner] 를 방장이 옮겨 준 것. [inner] 는 RELAY 가 아니다. */
    class Relay(override val match: Int, val from: Int, val inner: Msg) : Msg

    /** RELAY 머리말 길이. 옮길 신호는 [MAX_BODY] 에서 이만큼 뺀 크기까지다. */
    const val RELAY_HEAD = 7

    private fun ByteArray.u8(i: Int) = this[i].toInt() and 0xFF
    private fun ByteArray.u16(i: Int) = (u8(i) shl 8) or u8(i + 1)

    private fun head(op: Int, match: Int, extra: Int) = ByteArray(3 + extra).also {
        it[0] = op.toByte(); it[1] = (match shr 8).toByte(); it[2] = match.toByte()
    }

    private fun ByteArray.put16(i: Int, v: Int) = also { this[i] = (v shr 8).toByte(); this[i + 1] = v.toByte() }

    private fun ByteArray.put32(i: Int, v: Int) = also { for (k in 0..3) this[i + k] = (v shr (24 - 8 * k)).toByte() }

    private fun ByteArray.i32(i: Int) = (0..3).fold(0) { a, k -> (a shl 8) or u8(i + k) }

    fun encode(m: Msg): ByteArray = when (m) {
        is Open -> head(OPEN, m.match, 8).also {
            it[3] = m.game.toByte(); it[4] = m.version.toByte(); it[5] = m.players.toByte()
            it.put32(6, m.seed)
            it[10] = PROTO.toByte()
        }
        is Join -> head(JOIN, m.match, 3).also { it[3] = m.game.toByte(); it[4] = m.version.toByte(); it[5] = m.proto.toByte() }
        is Roster -> head(ROSTER, m.match, 2 + 4 * m.hashes.size).put16(3, m.botMask).also {
            m.hashes.forEachIndexed { i, h -> it.put32(5 + 4 * i, h) }
        }
        is Move -> head(MOVE, m.match, 3 + m.payload.size).also {
            it.put16(3, m.index); it[5] = m.seat.toByte(); m.payload.copyInto(it, 6)
        }
        is Sync -> head(SYNC, m.match, 2).put16(3, m.from)
        is Beat -> head(BEAT, m.match, 6 + 2 * (m.seatCounts?.size ?: 0)).put16(3, m.count).put32(5, m.print).also {
            m.seatCounts?.forEachIndexed { i, c -> it.put16(9 + 2 * i, c) }
        }
        is Start -> head(START, m.match, 5).also { it[3] = m.players.toByte() }.put32(4, m.roster)
        is Leave -> head(LEAVE, m.match, 1).also { it[3] = m.seat.toByte() }
        is Vote -> head(VOTE, m.match, 0)
        is Rematch -> head(REMATCH, m.match, 6).put16(3, m.next).put32(5, m.seed)
        is SyncSeat -> head(SYNC_SEAT, m.match, 3).also { it[3] = m.seat.toByte() }.put16(4, m.from)
        is Result -> head(RESULT, m.match, 1).also { it[3] = m.winner.toByte() }
        is Relay -> encode(m.inner).let { inner -> head(RELAY, m.match, 4 + inner.size).put32(3, m.from).also { inner.copyInto(it, RELAY_HEAD) } }
    }

    /** 해독하지 못하는 다른 절차 번호의 OPEN 이면 그 판 번호. 참가자에게 앱 버전이 다르다고 알리는 데만 쓴다. */
    fun foreignOpenMatch(b: ByteArray): Int? =
        if (b.size == 11 && b[0].toInt() == OPEN && b.u8(10) != PROTO) b.u16(1) else null

    fun decode(b: ByteArray): Msg? {
        if (b.size < 3 || b.size > MAX_BODY) return null
        val match = b.u16(1)
        return when (b[0].toInt()) {
            OPEN -> if (b.size == 11 && b.u8(10) == PROTO) Open(match, b.u8(3), b.u8(4), b.u8(5), b.i32(6)) else null
            JOIN -> when (b.size) {
                3 -> Join(match, -1, -1, 0)
                6 -> Join(match, b.u8(3), b.u8(4), b.u8(5))
                else -> null
            }
            ROSTER -> if (b.size >= 9 && (b.size - 5) % 4 == 0) Roster(match, IntArray((b.size - 5) / 4) { b.i32(5 + 4 * it) }, b.u16(3)) else null
            MOVE -> if (b.size >= 6) Move(match, b.u16(3), b.u8(5), b.copyOfRange(6, b.size)) else null
            SYNC -> if (b.size == 5) Sync(match, b.u16(3)) else null
            BEAT -> if (b.size >= 9 && (b.size - 9) % 2 == 0) {
                Beat(match, b.u16(3), b.i32(5), if (b.size > 9) IntArray((b.size - 9) / 2) { b.u16(9 + 2 * it) } else null)
            } else null
            START -> if (b.size == 8) Start(match, b.u8(3), b.i32(4)) else null
            LEAVE -> if (b.size == 4) Leave(match, b.u8(3)) else null
            VOTE -> if (b.size == 3) Vote(match) else null
            REMATCH -> if (b.size == 9) Rematch(match, b.u16(3), b.i32(5)) else null
            SYNC_SEAT -> if (b.size == 6) SyncSeat(match, b.u8(3), b.u16(4)) else null
            RESULT -> if (b.size == 4) Result(match, b.u8(3).let { if (it == 255) -1 else it }) else null
            RELAY -> if (b.size > RELAY_HEAD) decode(b.copyOfRange(RELAY_HEAD, b.size))?.takeIf { it !is Relay && it.match == match }?.let { Relay(match, b.i32(3), it) } else null
            else -> null
        }
    }
}
