package com.magicconch.survival.game

import com.magicconch.survival.game.nest.DrawGuess
import com.magicconch.survival.game.nest.Holdem
import com.magicconch.survival.game.nest.Msg
import com.magicconch.survival.game.nest.NEST_GAMES
import com.magicconch.survival.game.nest.NestGame
import com.magicconch.survival.game.nest.Werewolf
import com.magicconch.survival.game.net.MatchSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** 게임 화면을 고치면서 드러난 규칙 문제들이 다시 생기지 않는지 확인한다. */
class GameLogicAuditTest {
    @Test
    fun holdemNeverAsksAPlayerWithNoChips() {
        for (seed in 1..40) for (n in listOf(2, 3, 4)) {
            val rng = Random(seed * 31 + n)
            var s = Holdem.initial(seed, n)
            var moves = 0
            while (Holdem.outcome(s) == null) {
                val t = Holdem.turn(s)
                assertTrue("seed=$seed n=$n: turn=$t", t in 0 until n)
                assertTrue("seed=$seed n=$n: seat $t has no chips but is asked", s.stack[t] > 0)
                val legal = Holdem.legalFor(s, t)
                assertTrue(legal.isNotEmpty())
                val next = Holdem.apply(s, t, legal[rng.nextInt(legal.size)])
                assertNotNull("legal move rejected", next)
                s = next!!
                assertTrue("seed=$seed n=$n did not end", ++moves < 20000)
            }
        }
    }

    @Test
    fun drawGuessArtFitsTheStrokeLimit() {
        assertEquals(16, DrawGuess.ART.size)
        for (art in DrawGuess.ART) {
            assertEquals(10, art.size)
            art.forEach { assertEquals(10, it.length) }
            val pixels = art.sumOf { row -> row.count { it == '#' } }
            assertTrue("too many pixels: $pixels", pixels in 1..40)
        }
    }

    /** 모든 게임이 봇끼리 끝까지 간다. 화면이 부르는 ui() 도 매 수마다 모두에게 그려 본다. */
    @Suppress("UNCHECKED_CAST")
    @Test
    fun everyGameUiRendersDuringAFullBotMatch() {
        for (info in NEST_GAMES) for (n in info.game.minPlayers..info.game.maxPlayers) playOut(info.id, info.game as NestGame<Any>, n)
    }

    private fun <S : Any> playOut(id: String, game: NestGame<S>, n: Int) {
        val rng = Random(7)
        val session = MatchSession(game, 1, 42, n, 0)
        assertEquals("$id: over before the first move", null, session.outcome)
        var moves = 0
        while (session.outcome == null && moves < 30000) {
            for (v in 0 until n) game.ui(session.state, v, 0L, n)
            val seat = (0 until n).firstOrNull { game.legalFor(session.state, it).isNotEmpty() }
            assertNotNull("$id: nobody can move after $moves moves", seat)
            val move = game.bot(session.state, seat!!, rng, 1, 2000) ?: game.legalFor(session.state, seat).first()
            session.mySeat = seat
            session.play(move)
            moves++
        }
        assertNotNull("$id: no result after $moves moves", session.outcome)
        // 끝난 뒤의 화면도 그릴 수 있어야 한다.
        for (v in 0 until n) game.ui(session.state, v, 0L, n)
    }

    @Test
    fun werewolfNightBannerDoesNotNameWhoIsActing() {
        for (seed in 1..20) {
            val rng = Random(seed)
            var s = Werewolf.initial(seed, 6)
            while (Werewolf.outcome(s) == null) {
                if (s.phase in 0..2) for (v in 0 until 6) if (v != s.turn) {
                    val ui = Werewolf.ui(s, v, 0L, 6)
                    assertEquals(Msg.WAIT, ui.status.code)
                    assertTrue(listOf("🐺", "🔮", "💊").none { it in ui.sections[0].title!!.s })
                }
                val seat = Werewolf.turn(s)
                s = Werewolf.apply(s, seat, Werewolf.bot(s, seat, rng, 1, 100)!!)!!
            }
        }
    }

    @Test
    fun werewolfShowsOnlyRealWolvesWhenTheGameEnds() {
        val rng = Random(3)
        var s = Werewolf.initial(9, 5)
        while (Werewolf.outcome(s) == null) {
            val seat = Werewolf.turn(s)
            s = Werewolf.apply(s, seat, Werewolf.bot(s, seat, rng, 1, 100)!!)!!
        }
        val cells = Werewolf.ui(s, 0, 0L, 5).sections[1].cells
        assertEquals(s.roles.count { it == 1 }, cells.count { "🐺" in it.text })
    }
}
