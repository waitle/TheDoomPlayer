package com.magicconch.survival.game.nest

import android.net.Uri
import com.magicconch.survival.game.GameCatalog
import com.magicconch.survival.game.PlayMode

/**
 * 채팅으로 보내는 대전 초대 주소. 예) conchgame://join?g=ttt&m=4821
 * g = 게임 id(규칙이 여럿이면 규칙까지 정해진 id), m = 방장이 연 판 번호(1~65535).
 * 대기방 입장은 방의 메시 신호로 하므로 주소에는 방 정보를 싣지 않는다.
 * 채팅 안에서 누르면 그 방에서 바로 대기방으로 들어가고, 밖에서(다른 앱 등) 열리면 판 번호가 맞는 방을 스스로 찾는다.
 * 주소는 기계가 읽는 값이라 채팅 화면에는 [strip] 으로 지워서 보여 주고 참가 버튼만 둔다.
 */
class Invite(val gameId: String, val match: Int, val roomId: String? = null) {
    fun uri(): String = "$SCHEME://join?g=$gameId&m=$match"

    /** 이 초대를 받을 게임 화면 주소. */
    fun route(): String = GameCatalog.route(GameCatalog.entryOfNest(gameId)?.id ?: gameId, PlayMode.MULTI)

    companion object {
        const val SCHEME = "conchgame"
        private val RX = Regex("""conchgame://join\?g=([a-z0-9]{1,16})&m=(\d{1,8})""")

        /** 글 어디에 있어도 첫 초대 주소를 찾는다. 모르는 게임이거나 번호가 범위 밖이면 null. */
        fun find(text: String, roomId: String? = null): Invite? {
            val m = RX.find(text) ?: return null
            val id = m.groupValues[1]
            val match = m.groupValues[2].toIntOrNull() ?: return null
            if (match !in 1..0xFFFF || nestGame(id) == null) return null
            return Invite(id, match, roomId)
        }

        fun fromUri(uri: Uri?): Invite? = uri?.takeIf { it.scheme == SCHEME }?.let { find(it.toString()) }

        /** 사람에게 보여 줄 글. 초대 주소를 지운다. */
        fun strip(text: String): String = if (SCHEME !in text) text else RX.replace(text, "").trim()
    }
}
