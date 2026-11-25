package com.magicconch.survival.walkie

import android.content.Context
import android.os.Build
import android.provider.Settings
import com.magicconch.survival.mesh.Room
import com.magicconch.survival.mesh.RoomKind

/** 스마트폰에 설정된 기기 이름. 이름을 따로 정하지 않은 사용자의 기본 이름으로 쓴다. */
object DeviceName {
    fun get(ctx: Context): String {
        val named = runCatching { Settings.Global.getString(ctx.contentResolver, "device_name") }.getOrNull()
        return clean(named).ifEmpty { clean(Build.MODEL) }
    }

    /** 제어 문자와 방향 조작 문자를 빼고 앞뒤 공백을 다듬는다. */
    fun clean(raw: String?): String =
        raw.orEmpty().filterNot { it.isISOControl() || it == '‮' || it == '‭' }.trim()
}

/**
 * 메신저 채팅방의 비공개 무전방. 이름은 방의 비밀 키에서 [PrivateRoom] 규칙으로 뽑으므로 방 멤버만 같은 이름을 만든다.
 * 멤버를 내보내 방 키가 바뀌면 이름도 바뀌어, 내보낸 사람은 새 방을 듣지 못한다.
 */
object RoomChannel {
    fun codeOf(room: Room): String = PrivateRoom.forRoomKey(room.key)

    fun isRoomCode(code: String): Boolean = PrivateRoom.isPrivate(code)

    /** 이 인원까지의 그룹은 장거리 모드로 연다. BLE 중심 기기 한 대가 음성을 무리 없이 전달하는 인원이다. */
    const val LONG_RANGE_MAX_MEMBERS = 3

    /** 품질 모드 그룹의 무전 인원 상한(중심 기기 포함). 블루투스 연결 한 대가 안정적으로 붙드는 상대가 6대 안팎이다. */
    const val QUALITY_MAX_MEMBERS = 7

    /**
     * 채팅방 무전을 어떤 방식으로 열지. 장거리 모드와 품질 모드는 서로를 찾지 못하므로 각자 고른 설정을 따르지 않고,
     * 방 멤버 모두가 같은 답을 얻는 방의 정보(종류와 멤버 수)로만 정한다.
     * 1:1, 3명 이하 그룹, 공개·SOS 방은 장거리 모드, 4명 이상 그룹은 품질 모드에 [QUALITY_MAX_MEMBERS]명까지다.
     */
    fun planOf(room: Room): RoomWalkiePlan {
        val mode = if (room.kind == RoomKind.GROUP && room.members.size > LONG_RANGE_MAX_MEMBERS) WalkieEngine.Mode.NEARBY else WalkieEngine.Mode.BLE
        return RoomWalkiePlan(mode, limitFor(mode))
    }

    /** 방식마다 들어올 수 있는 인원. 0이면 제한이 없다. */
    fun limitFor(mode: WalkieEngine.Mode): Int = if (mode == WalkieEngine.Mode.NEARBY) QUALITY_MAX_MEMBERS else 0

    /**
     * 방 멤버 수를 아직 다르게 알고 있으면 같은 방 사람이 서로 다른 방식으로 들어가 만나지 못한다.
     * 혼자 있는 기기가 근처에서 다른 방식의 같은 방 신호([heard])를 들으면 그쪽으로 옮겨 갈 방식을 돌려준다. 옮기지 않으면 null.
     *
     * - 참가 자리(중심 기기가 아닌) 신호는 이미 그룹이 있다는 뜻이므로 따라간다.
     * - 혼자인 중심 기기끼리는 [Election]처럼 ID가 작은 쪽이 남는다. 양쪽이 같은 규칙을 따르므로 한쪽만 옮긴다.
     * - 그룹 둘이 다른 방식으로 갈린 경우에는 누구도 혼자가 아니라 옮기지 않는다. 멤버 수가 맞춰지면 패널이 방의 방식으로 다시 들어간다.
     */
    fun followMode(myMode: WalkieEngine.Mode, myId: Int, alone: Boolean, heard: List<Presence>): WalkieEngine.Mode? {
        if (!alone) return null
        val others = heard.filter { it.status.mode != myMode && it.peer.id != myId }
        others.firstOrNull { !it.status.hub }?.let { return it.status.mode }
        return others.firstOrNull { Election.shouldYield(myId, it.peer.id) }?.status?.mode
    }
}

/** 채팅방 무전의 방식. [limit]은 들어올 수 있는 인원이고 0이면 제한이 없다. */
data class RoomWalkiePlan(val mode: WalkieEngine.Mode, val limit: Int)

/**
 * 채팅방에서 만든 채널에 붙는 사람이 읽을 이름. 코드는 알아볼 수 없는 문자열이라 목록에는 방 이름을 보여 준다.
 * 이름은 보여 주기만 하고 채널을 가르지는 않으므로 방 이름이 바뀌어도 같은 채널이다.
 */
class ChannelBook private constructor(private val labels: Map<String, String>) {
    fun labelOf(code: String): String? = labels[WalkieChannel.normalize(code)]

    fun with(code: String, label: String): ChannelBook {
        val clean = label.replace('\n', ' ').replace('\t', ' ').trim()
        return if (clean.isEmpty()) this else ChannelBook(labels + (WalkieChannel.normalize(code) to clean))
    }

    fun without(code: String): ChannelBook = ChannelBook(labels - WalkieChannel.normalize(code))

    /** 한 줄에 `코드<탭>이름`. */
    fun encode(): String = labels.entries.joinToString("\n") { "${it.key}\t${it.value}" }

    companion object {
        val EMPTY = ChannelBook(emptyMap())

        fun decode(saved: String?): ChannelBook = ChannelBook(
            saved.orEmpty().lineSequence().mapNotNull { line ->
                val at = line.indexOf('\t')
                if (at <= 0 || at == line.lastIndex) null else line.substring(0, at) to line.substring(at + 1)
            }.toMap(),
        )

        fun load(ctx: Context): ChannelBook = decode(WalkiePrefs.of(ctx).getString(WalkiePrefs.KEY_BOOK, null))
    }
}

/** 무전 화면이 쓰는 저장값. 채팅방 화면에서도 채널을 미리 골라 둘 수 있도록 한곳에 둔다. */
object WalkiePrefs {
    const val PREFS = "walkie"
    const val KEY_NICK = "nick"
    const val KEY_CHANNEL = "channel"
    const val KEY_CHANNELS = "channels"
    const val KEY_MODE = "mode"
    const val KEY_OUTPUT = "output"
    const val KEY_BOOK = "channel_book"

    fun of(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 채널을 사람이 읽을 이름으로 적어 둔다. 무전 화면과 떠 있는 위젯이 코드 대신 이 이름을 보여 준다. */
    fun label(ctx: Context, code: String, label: String) {
        val prefs = of(ctx)
        prefs.edit().putString(KEY_BOOK, ChannelBook.decode(prefs.getString(KEY_BOOK, null)).with(code, label).encode()).apply()
    }
}
