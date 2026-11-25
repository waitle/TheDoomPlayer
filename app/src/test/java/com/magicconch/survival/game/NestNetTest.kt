package com.magicconch.survival.game

import com.magicconch.survival.game.nest.Board
import com.magicconch.survival.game.nest.DropFour
import com.magicconch.survival.game.nest.FlipDisc
import com.magicconch.survival.game.nest.TicTacToe
import com.magicconch.survival.game.net.GameCodec
import com.magicconch.survival.game.net.MatchSession
import com.magicconch.survival.game.net.NestBot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class NestNetTest {
    private fun mv(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

    @Test fun codecRoundTripsEveryMessageAndStaysTiny() {
        val msgs = listOf(
            GameCodec.Open(513, 3, 1, 2, -123456789), GameCodec.Join(65535), GameCodec.Roster(7, intArrayOf(0x1234_5678, -2), 2),
            GameCodec.Move(9, 300, 1, mv(42)), GameCodec.Sync(9, 12), GameCodec.Beat(9, 77),
            GameCodec.Leave(9, 3), GameCodec.Vote(9), GameCodec.Rematch(9, 40000, -7),
        )
        for (m in msgs) {
            val bytes = GameCodec.encode(m)
            assertTrue(bytes.size <= 13)
            val back = GameCodec.decode(bytes)!!
            assertEquals(m.match, back.match)
            assertEquals(m::class, back::class)
        }
        val open = GameCodec.decode(GameCodec.encode(msgs[0])) as GameCodec.Open
        assertEquals(-123456789, open.seed)
        assertEquals(3, open.game)
        val move = GameCodec.decode(GameCodec.encode(msgs[3])) as GameCodec.Move
        assertEquals(300, move.index)
        assertEquals(42, move.payload[0].toInt())
        val roster = GameCodec.decode(GameCodec.encode(msgs[2])) as GameCodec.Roster
        assertTrue(roster.hashes.contentEquals(intArrayOf(0x1234_5678, -2)))
        assertEquals(2, roster.botMask)
        val rematch = GameCodec.decode(GameCodec.encode(msgs[8])) as GameCodec.Rematch
        assertEquals(40000, rematch.next)
        assertEquals(-7, rematch.seed)
    }

    @Test fun newSignalsRoundTrip() {
        val join = GameCodec.decode(GameCodec.encode(GameCodec.Join(9, 12, 3))) as GameCodec.Join
        assertEquals(12, join.game); assertEquals(3, join.version); assertEquals(GameCodec.PROTO, join.proto)
        assertEquals(-1, (GameCodec.decode(mv(GameCodec.JOIN, 0, 9)) as GameCodec.Join).game)
        val beat = GameCodec.decode(GameCodec.encode(GameCodec.Beat(9, 5, -77, intArrayOf(2, 300)))) as GameCodec.Beat
        assertEquals(-77, beat.print); assertTrue(beat.seatCounts!!.contentEquals(intArrayOf(2, 300)))
        assertNull((GameCodec.decode(GameCodec.encode(GameCodec.Beat(9, 5, 1))) as GameCodec.Beat).seatCounts)
        val ss = GameCodec.decode(GameCodec.encode(GameCodec.SyncSeat(9, 2, 400))) as GameCodec.SyncSeat
        assertEquals(2, ss.seat); assertEquals(400, ss.from)
        assertEquals(-1, (GameCodec.decode(GameCodec.encode(GameCodec.Result(9, -1))) as GameCodec.Result).winner)
        assertEquals(3, (GameCodec.decode(GameCodec.encode(GameCodec.Result(9, 3))) as GameCodec.Result).winner)
        val foreign = GameCodec.encode(GameCodec.Open(77, 1, 1, 2, 5)).also { it[10] = 99 }
        assertEquals(77, GameCodec.foreignOpenMatch(foreign))
        assertNull(GameCodec.foreignOpenMatch(GameCodec.encode(GameCodec.Open(77, 1, 1, 2, 5))))
    }

    @Test fun beatFingerprintDetectsSameCountDifferentMoves() {
        val a = MatchSession(TicTacToe, 1, 0, 2, 0)
        val b = MatchSession(TicTacToe, 1, 0, 2, 0)
        val c = MatchSession(TicTacToe, 1, 0, 2, 0)
        a.play(mv(0)); b.play(mv(0)); c.play(mv(4))
        assertTrue(!a.diverged(b.beat()))
        assertTrue(a.diverged(c.beat()))
    }

    @Test fun badPayloadIsRejectedNotCrash() {
        val s = MatchSession(TicTacToe, 1, 0, 2, 1)
        s.receive(GameCodec.Move(1, 0, 0, ByteArray(0)))
        s.receive(GameCodec.Move(1, 0, 0, mv(200)))
        assertEquals(0, s.moveCount)
    }

    @Test fun maxPlayersRosterFitsOneSignal() {
        val bytes = GameCodec.encode(GameCodec.Roster(1, IntArray(8) { it }, 0))
        assertTrue(bytes.size <= GameCodec.MAX_BODY)
    }

    @Test fun openFromOlderProtocolIsIgnored() {
        val bytes = GameCodec.encode(GameCodec.Open(1, 1, 1, 2, 5))
        assertNull(GameCodec.decode(bytes.copyOf(10)))
        assertNull(GameCodec.decode(bytes.copyOf().also { it[10] = 1 }))
    }

    @Test fun codecRejectsGarbage() {
        assertNull(GameCodec.decode(ByteArray(0)))
        assertNull(GameCodec.decode(mv(99, 0, 0)))
        assertNull(GameCodec.decode(mv(GameCodec.SYNC, 0, 0, 1)))
        assertNull(GameCodec.decode(ByteArray(65)))
    }

    @Test fun ticTacToeWinAndIllegal() {
        var s = TicTacToe.initial(0, 2)
        assertNull(TicTacToe.apply(s, 1, mv(0))) // 차례가 아님
        for ((seat, cell) in listOf(0 to 0, 1 to 3, 0 to 1, 1 to 4, 0 to 2)) s = TicTacToe.apply(s, seat, mv(cell))!!
        assertEquals(0, TicTacToe.outcome(s)!!.winner)
        assertEquals(-1, TicTacToe.turn(s))
        assertNull(TicTacToe.apply(s, 1, mv(8)))
    }

    @Test fun dropFourVerticalWinAndFullColumn() {
        var s = DropFour.initial(0, 2)
        for (i in 0..6) s = DropFour.apply(s, i % 2, mv(if (i % 2 == 0) 0 else 1))!!
        assertEquals(0, DropFour.outcome(s)!!.winner)
        var t = DropFour.initial(0, 2)
        repeat(6) { t = DropFour.apply(t, t.turn, mv(6)) ?: t }
        if (t.result == Board.ONGOING) assertNull(DropFour.apply(t, t.turn, mv(6)))
    }

    @Test fun flipDiscOpeningMovesAndAutoPass() {
        val s = FlipDisc.initial(0, 2)
        assertEquals(4, FlipDisc.legal(s).size)
        val next = FlipDisc.apply(s, 0, mv(2 * 8 + 3))!!
        assertEquals(1, next.turn)
        assertEquals(4, next.cells.count { it == 1 })
        assertNull(FlipDisc.apply(s, 0, mv(0)))
    }

    @Test fun randomPlayoutsAlwaysTerminateWithConsistentOutcome() {
        val rng = Random(11)
        for (rules in listOf(TicTacToe, DropFour, FlipDisc)) {
            repeat(20) {
                var s = rules.initial(0, 2)
                var guard = 0
                while (rules.outcome(s) == null && guard++ < 200) {
                    val moves = rules.legal(s)
                    assertTrue(moves.isNotEmpty())
                    s = rules.apply(s, rules.turn(s), moves[rng.nextInt(moves.size)])!!
                }
                assertNotNull(rules.outcome(s))
            }
        }
    }

    @Test fun botBlocksAndTakesWinningMove() {
        // X(0) 가 0,1 을 두었고 O(1) 이 3,4 를 둔 뒤 X 차례: 2 에서 바로 이긴다.
        var s = TicTacToe.initial(0, 2)
        for ((seat, cell) in listOf(0 to 0, 1 to 3, 0 to 1, 1 to 4)) s = TicTacToe.apply(s, seat, mv(cell))!!
        assertEquals(2, NestBot.choose(TicTacToe, s, 0, 4)!![0].toInt())
        // O 차례로 바꿔 보면 5 에서 이긴다.
        var t = TicTacToe.initial(0, 2)
        for ((seat, cell) in listOf(0 to 0, 1 to 3, 0 to 1, 1 to 4, 0 to 8)) t = TicTacToe.apply(t, seat, mv(cell))!!
        assertEquals(5, NestBot.choose(TicTacToe, t, 1, 4)!![0].toInt())
    }

    @Test fun botHonoursNodeBudget() {
        val s = FlipDisc.initial(0, 2)
        val m = NestBot.choose(FlipDisc, s, 0, 8, maxNodes = 500)
        assertNotNull(m)
    }

    /** 유실·중복·순서 뒤바뀜이 있는 링크에서도 두 기기가 같은 판에 수렴해야 한다. */
    @Test fun sessionsConvergeOverLossyLink() {
        val rng = Random(5)
        val a = MatchSession(DropFour, 1, 99, 2, 0)
        val b = MatchSession(DropFour, 1, 99, 2, 1)
        val inboxA = ArrayDeque<GameCodec.Msg>()
        val inboxB = ArrayDeque<GameCodec.Msg>()
        fun send(to: ArrayDeque<GameCodec.Msg>, m: GameCodec.Msg) {
            val bytes = GameCodec.encode(m) // 실제 바이트를 거친다.
            if (rng.nextInt(100) < 35) return // 유실
            to.add(GameCodec.decode(bytes)!!)
            if (rng.nextInt(100) < 15) to.add(GameCodec.decode(bytes)!!) // 중복
            if (to.size > 1 && rng.nextInt(100) < 20) to.addFirst(to.removeLast()) // 순서 바뀜
        }
        fun pump(me: MatchSession<Board>, inbox: ArrayDeque<GameCodec.Msg>, other: ArrayDeque<GameCodec.Msg>) {
            while (inbox.isNotEmpty()) {
                when (val m = inbox.removeFirst()) {
                    is GameCodec.Move -> me.receive(m)?.let { send(other, it) }
                    is GameCodec.Sync -> me.answer(m).forEach { send(other, it) }
                    is GameCodec.Beat -> me.onBeat(m)?.let { send(other, it) }
                    else -> {}
                }
            }
        }
        var rounds = 0
        while ((a.outcome == null || b.outcome == null) && rounds++ < 5000) {
            for ((me, inboxMe, other) in listOf(Triple(a, inboxA, inboxB), Triple(b, inboxB, inboxA))) {
                if (me.myTurn) {
                    val legal = DropFour.legal(me.state)
                    me.play(legal[rng.nextInt(legal.size)])?.let { send(other, it) }
                }
                send(other, me.beat())
                pump(me, inboxMe, other)
            }
        }
        assertEquals(a.moveCount, b.moveCount)
        assertTrue(a.outcome != null && b.outcome != null)
        assertEquals(a.outcome!!.winner, b.outcome!!.winner)
        assertTrue(a.state.cells.contentEquals(b.state.cells))
    }

    @Test fun sessionRejectsForgedOrOffTurnMoves() {
        val b = MatchSession(TicTacToe, 1, 0, 2, 1)
        b.receive(GameCodec.Move(1, 0, 1, mv(4))) // 0번 차례인데 1번이 둠
        assertEquals(0, b.moveCount)
        b.receive(GameCodec.Move(2, 0, 0, mv(4))) // 다른 판
        assertEquals(0, b.moveCount)
        b.receive(GameCodec.Move(1, 0, 0, mv(4)))
        assertEquals(1, b.moveCount)
        b.receive(GameCodec.Move(1, 1, 1, mv(4))) // 이미 찬 칸
        assertEquals(1, b.moveCount)
    }
}
