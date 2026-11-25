package com.magicconch.survival.game

import com.magicconch.survival.game.nest.Invite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class InviteTest {
    @Test fun round_trip_and_embedded_in_text() {
        val inv = Invite("ttt", 4821)
        val found = Invite.find("🎮 Tic\nline\n" + inv.uri(), "room1")
        assertNotNull(found)
        assertEquals("ttt", found!!.gameId); assertEquals(4821, found.match); assertEquals("room1", found.roomId)
    }

    @Test fun strip_hides_only_the_link() {
        val text = "🎮 틱택토\n" + Invite("ttt", 4821).uri()
        assertEquals("🎮 틱택토", Invite.strip(text))
        assertEquals("그냥 대화", Invite.strip("그냥 대화"))
        assertEquals("", Invite.strip(Invite("ttt", 1).uri()))
        // 초대 주소를 지워도 찾기는 원문으로 한다.
        assertNotNull(Invite.find(text))
    }

    @Test fun rejects_unknown_game_bad_numbers_and_garbage() {
        assertNull(Invite.find("conchgame://join?g=nosuchgame&m=5"))
        assertNull(Invite.find("conchgame://join?g=ttt&m=0"))
        assertNull(Invite.find("conchgame://join?g=ttt&m=70000"))
        assertNull(Invite.find("http://join?g=ttt&m=5"))
        assertNull(Invite.find("conchgame://join?g=ttt&m=99999999"))
    }
}
