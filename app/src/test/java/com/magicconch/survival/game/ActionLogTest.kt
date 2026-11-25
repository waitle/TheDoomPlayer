package com.magicconch.survival.game

import com.magicconch.survival.game.nest.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ActionLogTest {
    private val games: List<NestGame<*>> = listOf(
        OldMaid, ColorCards, BombCards, LiarDeck, DaVinci, Hearts, BigTwo, DouDizhu, Holdem, TileRows,
        PropertyRace, HeroDuel, SnakeBattle, FlightChess, Werewolf, NumberBomb, MahjongGuang, MahjongSi,
    )

    /** 무작위로 끝까지 두며 모든 수를 설명해 본다. 재생과 설명은 예외 없이 끝나야 하고 판을 바꾸지 않아야 한다. */
    private fun <S> playOut(game: NestGame<S>, seed: Int, players: Int): Int {
        val rng = Random(seed)
        var s = game.initial(seed, players)
        val moves = ArrayList<Pair<Int, ByteArray>>()
        var described = 0
        repeat(1500) {
            if (game.outcome(s) != null) return@repeat
            val seat = game.turn(s)
            val legal = game.legal(s)
            if (seat < 0 || legal.isEmpty()) return@repeat
            val m = legal[rng.nextInt(legal.size)]
            val next = game.apply(s, seat, m)!!
            if (describeMove(s, seat, m, next) != null) described++
            moves += seat to m
            s = next
        }
        val log = ActionLog(game, seed, players)
        log.sync(moves)
        assertEquals(described, log.entries.size)
        log.sync(moves) // 같은 기록을 다시 줘도 늘지 않는다.
        assertEquals(described, log.entries.size)
        return described
    }

    @Test fun everyMoveIsDescribable() {
        for (g in games) for (seed in 1..12) {
            val n = g.minPlayers.coerceAtLeast(g.maxPlayers.coerceAtMost(4))
            assertTrue("${g::class.simpleName} seed $seed", playOut(g, seed, n) > 0)
        }
    }

    @Test fun oldMaidHidesCardsUntilTheEnd() {
        var s = OldMaid.initial(7, 4)
        var checked = 0
        while (OldMaid.outcome(s) == null) {
            val seat = OldMaid.turn(s)
            val m = OldMaid.legal(s).first()
            val n = OldMaid.apply(s, seat, m)!!
            val e = describeMove(s, seat, m, n)!!
            if (n.hands[seat].size > s.hands[seat].size) {
                // 짝이 없으면 누구에게서 뽑았는지만 드러난다.
                assertEquals(1, e.act.args.size)
                assertEquals(2, e.reveal!!.args.size)
                checked++
            }
            s = n
        }
        assertTrue(checked > 0)
    }

    @Test fun werewolfNightIsNotLogged() {
        var s = Werewolf.initial(3, 6)
        val rng = Random(3)
        while (Werewolf.outcome(s) == null) {
            val seat = Werewolf.turn(s)
            val l = Werewolf.legal(s)
            val m = l[rng.nextInt(l.size)]
            val n = Werewolf.apply(s, seat, m)!!
            val e = describeMove(s, seat, m, n)
            if (s.phase != 3) assertEquals(null, e) else assertTrue(e != null)
            s = n
        }
        assertFalse(Werewolf.outcome(s) == null)
    }
}
