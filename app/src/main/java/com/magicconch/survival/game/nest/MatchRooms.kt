package com.magicconch.survival.game.nest

import com.magicconch.survival.game.net.GameCodec

/**
 * 한 판이 신호를 주고받는 메시 방들. 안드로이드를 모르는 순수 클래스라 JVM 에서 시험한다.
 *
 * 방장은 대기방을 먼저 열고, 초대할 때마다 그 채팅방(1:1·그룹)을 더한다. 공개로 켜면 [publicRoom](모두가 아는 공개 게임 채널)도 더해
 * 근처 사람이 초대 없이 대기방을 보고 들어올 수 있다. 참가자는 들어온 방 하나만 쓴다.
 *
 * 방이 여럿이면 서로 다른 방의 참가자는 서로의 신호를 못 듣는다. 그래서 방장이 참가자의 신호를 다른 방으로 옮겨 준다([relay]).
 * 방이 하나뿐인 판(예전처럼 채팅방 하나로 초대한 판)은 아무것도 옮기지 않으므로 신호가 예전과 같다.
 */
class MatchRooms(val publicRoom: String) {
    private val rooms = LinkedHashSet<String>()

    /** 공개 게임 채널에 대기방을 알리는 중인가. */
    var isPublic = false
        private set

    /** 공개 채널로 들어와 자리를 청한 사람이 있었는가. 있었다면 공개를 꺼도 그 채널로 판을 이어 간다. */
    private var publicJoined = false

    /** 대기방 안내 대상. 비어 있으면 아직 아무에게도 알리지 않은 대기방이다. */
    val all: Set<String> get() = rooms

    val isEmpty: Boolean get() = rooms.isEmpty()

    /** 이 방을 판에 더한다. 처음 더한 방이면 true. */
    fun add(room: String): Boolean = rooms.add(room)

    /**
     * 공개를 켜고 끈다. 공개 채널로 들어온 사람이 있었다면 끈 뒤에도 그 채널을 빼지 않는다. 그 사람에게 수가 가야 하기 때문이다.
     * 대신 대기방 안내(OPEN)를 그만 보내고, 새 사람의 자리 요청은 [admit] 가 막는다. 아무도 없었다면 채널을 아예 뺀다.
     */
    fun setPublic(on: Boolean) {
        isPublic = on
        if (on) rooms.add(publicRoom) else if (!publicJoined) rooms.remove(publicRoom)
    }

    fun accepts(room: String): Boolean = room in rooms

    /** [msg] 를 보낼 방들. 공개를 끈 뒤에는 공개 채널에 대기방 안내를 보내지 않는다. */
    fun targets(msg: GameCodec.Msg): List<String> =
        rooms.filter { it != publicRoom || isPublic || msg !is GameCodec.Open }

    /**
     * 방장: [room] 에서 온 [msg] 를 받을지. 공개를 끈 대기방은 공개 채널에서 온 새 사람을 앉히지 않는다.
     * [seated] 는 보낸 사람이 이미 자리를 가졌는가. 공개 채널에서 받은 자리 요청은 기억해 둔다.
     */
    fun admit(room: String, msg: GameCodec.Msg, seated: Boolean): Boolean {
        if (room != publicRoom || msg !is GameCodec.Join) return true
        if (!isPublic && !seated) return false
        publicJoined = true
        return true
    }

    /**
     * 방장: [fromRoom] 의 [sender] 가 보낸 [msg] 를 다른 방들로 옮길 신호. 방이 하나면 비어 있다.
     * 참가자끼리 들어야 하는 신호(수·재요청·생존·이탈·다시하기)만 옮긴다. 자리 요청이나 방장 신호는 옮기지 않는다.
     * 머리말을 붙여 메시 한도([GameCodec.MAX_BODY])를 넘는 신호(수 데이터가 51바이트를 넘는 수)는 옮길 수 없어 버린다.
     */
    fun relay(fromRoom: String, sender: Int, match: Int, msg: GameCodec.Msg): List<Pair<String, ByteArray>> {
        if (rooms.size < 2 || fromRoom !in rooms || msg.match != match || !relayed(msg)) return emptyList()
        val body = GameCodec.encode(GameCodec.Relay(match, sender, msg))
        if (body.size > GameCodec.MAX_BODY) return emptyList()
        return rooms.filter { it != fromRoom }.map { it to body }
    }

    private fun relayed(msg: GameCodec.Msg) = when (msg) {
        is GameCodec.Move, is GameCodec.Sync, is GameCodec.SyncSeat, is GameCodec.Beat, is GameCodec.Leave, is GameCodec.Vote -> true
        else -> false
    }

    companion object {
        /** 공개 대기방을 알리는 공개 게임 채널 이름. 이름에서 방 번호와 키가 나오므로 모든 기기가 같은 채널을 쓴다. */
        const val PUBLIC_CHANNEL = "__games__"
    }
}
