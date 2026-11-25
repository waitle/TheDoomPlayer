package com.magicconch.survival.game

import com.magicconch.survival.game.nest.NEST_GAMES
import com.magicconch.survival.game.nest.NestGame
import com.magicconch.survival.game.net.GameCodec
import com.magicconch.survival.game.net.MatchSession
import com.magicconch.survival.game.net.NestRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** 등록된 모든 대전 게임에 같은 검사를 돌린다. 게임을 추가하면 자동으로 여기에 걸린다. */
class NestAllGamesTest {

    @Suppress("UNCHECKED_CAST")
    private fun <S> g(info: com.magicconch.survival.game.nest.GameInfo) = info.game as NestGame<S>

    private fun <S> playout(game: NestGame<S>, players: Int, seed: Int, rng: Random): Pair<S, List<Pair<Int, ByteArray>>> {
        var s = game.initial(seed, players)
        val log = ArrayList<Pair<Int, ByteArray>>()
        var guard = 0
        while (game.outcome(s) == null && guard++ < 5000) {
            val seats = (0 until players).filter { game.legalFor(s, it).isNotEmpty() }
            if (seats.isEmpty()) break
            val seat = seats[rng.nextInt(seats.size)]
            val moves = game.legalFor(s, seat)
            val m = moves[rng.nextInt(moves.size)]
            s = game.apply(s, seat, m) ?: error("${game.id}: legal move rejected")
            assertTrue("${game.id}: payload too big", m.size <= GameCodec.MAX_PAYLOAD)
            log += seat to m
        }
        return s to log
    }

    @Test fun ids_are_unique() {
        assertEquals(NEST_GAMES.size, NEST_GAMES.map { it.game.id }.toSet().size)
        assertEquals(NEST_GAMES.size, NEST_GAMES.map { it.id }.toSet().size)
    }

    @Test fun random_playouts_finish_and_replay_identically() {
        for (info in NEST_GAMES) {
            fun <S> run(game: NestGame<S>) {
                val players = game.minPlayers
                for (seed in 1..3) {
                    val (end, log) = playout(game, players, seed, Random(seed))
                    assertNotNull("${info.id} seed $seed did not finish", game.outcome(end))
                    var s = game.initial(seed, players)
                    for ((seat, m) in log) s = game.apply(s, seat, m) ?: error("${info.id}: replay rejected")
                    assertEquals("${info.id}: replay differs", game.outcome(end)?.winner, game.outcome(s)?.winner)
                }
            }
            run(g<Any>(info))
        }
    }

    @Test fun ui_renders_for_every_viewer_midgame() {
        for (info in NEST_GAMES) {
            fun <S> run(game: NestGame<S>) {
                val players = game.minPlayers
                val rng = Random(7)
                var s = game.initial(5, players)
                repeat(40) {
                    for (v in 0 until players) {
                        val ui = game.ui(s, v, 0L, players)
                        assertTrue("${info.id}: empty ui", ui.sections.isNotEmpty() || game.outcome(s) != null)
                    }
                    val seats = (0 until players).filter { game.legalFor(s, it).isNotEmpty() }
                    if (seats.isEmpty()) return
                    val seat = seats[rng.nextInt(seats.size)]
                    val ms = game.legalFor(s, seat)
                    s = game.apply(s, seat, ms[rng.nextInt(ms.size)]) ?: return
                }
            }
            run(g<Any>(info))
        }
    }

    @Test fun bots_return_legal_moves() {
        for (info in NEST_GAMES) {
            fun <S> run(game: NestGame<S>) {
                val rng = Random(3)
                var s = game.initial(11, game.minPlayers)
                var n = 0
                while (game.outcome(s) == null && n++ < 12) {
                    val seat = (0 until game.minPlayers).first { game.legalFor(s, it).isNotEmpty() }
                    val m = game.bot(s, seat, rng, 2, 3000) ?: break
                    s = game.apply(s, seat, m) ?: error("${info.id}: bot played illegal move")
                }
            }
            run(g<Any>(info))
        }
    }

    @Test fun lossy_link_converges() {
        for (info in NEST_GAMES) {
            fun <S> run(game: NestGame<S>) {
                val players = game.minPlayers
                val sessions = (0 until players).map { MatchSession(game as NestRules<S>, 1, 9, players, it) }
                val rng = Random(21)
                var guard = 0
                while (sessions.any { it.outcome == null } && guard++ < 4000) {
                    for (actor in sessions) {
                        if (actor.outcome != null || !actor.myTurn) continue
                        val ms = game.legalFor(actor.state, actor.mySeat)
                        if (ms.isEmpty()) continue
                        val msg = actor.play(ms[rng.nextInt(ms.size)]) ?: continue
                        for (o in sessions) if (o !== actor && rng.nextInt(10) >= 3) o.receive(msg)?.let { r -> (r as? GameCodec.Sync)?.let { sy -> actor.answer(sy).forEach { o.receive(it) } } }
                    }
                    // 주기적 생존 신호와 다시 보내기로 놓친 수를 메운다.
                    for (a in sessions) for (b in sessions) if (a !== b) {
                        if (game.simultaneous) a.resend(listOf(a.mySeat)).forEach { b.receive(it) }
                        else (b.onBeat(a.beat()) as? GameCodec.Sync)?.let { sy -> a.answer(sy).forEach { b.receive(it) } }
                    }
                }
                for (s in sessions) assertNotNull("${info.id}: session never finished", s.outcome)
                if (!game.simultaneous) {
                    val w = sessions[0].outcome?.winner
                    for (s in sessions) assertEquals("${info.id}: diverged", w, s.outcome?.winner)
                }
            }
            run(g<Any>(info))
        }
    }
}
