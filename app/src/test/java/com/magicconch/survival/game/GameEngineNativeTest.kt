package com.magicconch.survival.game

import com.magicconch.survival.game.nest.Board
import com.magicconch.survival.game.nest.Xiangqi
import com.magicconch.survival.game.nest.XqState
import com.magicconch.survival.game.net.NestBot
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * 네이티브 탐색 모듈(game-engine/)이 Kotlin 탐색과 같은 수를 고르는지 본다.
 * 둘이 어긋나면 모듈을 올리지 못한 기기와 올린 기기가 다른 수를 두게 된다.
 */
class GameEngineNativeTest {
    @Test
    fun libraryLoads() {
        assertTrue("game-engine 을 빌드한 라이브러리를 올리지 못했다", GameEngine.available)
    }

    @Test
    fun chessPicksTheSameMoveAsKotlin() {
        var compared = 0
        for (game in 0 until 12) {
            val rnd = Random(game)
            var g = ChessGame.new(GameOpponent.HARD, true)
            repeat(70) {
                if (g.status != ChessStatus.PLAYING) return@repeat
                val seen = g.fens.mapNotNull { ChessPos.fromFen(it)?.positionKey() }.toSet()
                // 깊이·노드 예산(중간에 끊기는 경우 포함)·되풀이 회피를 바꿔 가며 견준다.
                val depth = 1 + (it + game) % 3
                val nodes = when (it % 4) {
                    0 -> 150_000
                    1 -> 40_000
                    2 -> 3_000
                    else -> 500
                }
                val avoid = if (it % 2 == 0) seen else emptySet()
                val seed = game * 1000 + it
                val kotlin = ChessAi.bestMove(g.pos, depth, Random(seed), 0f, nodes, avoid, native = false)
                val native = ChessAi.bestMove(g.pos, depth, Random(seed), 0f, nodes, avoid, native = true)
                assertEquals("판 $game 수 $it ${g.pos.fen()} 깊이 $depth 노드 $nodes", kotlin, native)
                compared++
                // 탐색이 고른 수와 무작위 수를 섞어 여러 모양의 국면을 지나간다.
                g = g.play(if (rnd.nextInt(3) == 0) g.legal[rnd.nextInt(g.legal.size)] else requireNotNull(kotlin))
            }
        }
        assertTrue(compared > 300)
    }

    @Test
    fun chessHonoursPromotionsCastlingAndEnPassant() {
        val fens = listOf(
            "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1",
            "r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq - 0 1",
            "8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - 0 1",
            "rnbqkbnr/ppp1p1pp/8/3pPp2/8/8/PPPP1PPP/RNBQKBNR w KQkq f6 0 3",
            "8/P6k/8/8/8/8/6Kp/8 b - - 0 1",
            "7k/5Q2/6K1/8/8/8/8/8 b - - 0 1",
            "8/8/8/8/8/5k2/6q1/7K w - - 99 80",
        )
        for (fen in fens) for (depth in 1..4) {
            val pos = requireNotNull(ChessPos.fromFen(fen))
            assertEquals(
                "$fen 깊이 $depth",
                ChessAi.bestMove(pos, depth, Random(depth), native = false),
                ChessAi.bestMove(pos, depth, Random(depth), native = true),
            )
        }
    }

    @Test
    fun chessStopsWhenAsked() {
        val pos = requireNotNull(ChessPos.fromFen("r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1"))
        for (native in listOf(false, true)) {
            var asked = 0
            val move = ChessAi.bestMove(pos, 6, Random(1), maxNodes = Int.MAX_VALUE, native = native) { asked++; true }
            assertEquals("native=$native", 1, asked)
            assertTrue(move in pos.legalMoves())
        }
        // 멈추라는 답을 들은 시점까지 찾은 수도 같아야 한다.
        fun stopAfter(native: Boolean): ChessMove? {
            var asked = 0
            return ChessAi.bestMove(pos, 6, Random(1), maxNodes = Int.MAX_VALUE, native = native) { ++asked >= 20 }
        }
        assertEquals(stopAfter(false), stopAfter(true))
    }

    @Test
    fun xiangqiPicksTheSameMoveAsKotlin() {
        var compared = 0
        var withHistory = 0
        for (game in 0 until 10) {
            val rnd = Random(100 + game)
            var s: XqState = Xiangqi.initial(0, 2)
            repeat(90) {
                val seat = Xiangqi.turn(s)
                if (seat < 0) return@repeat
                val depth = 1 + (it + game) % 3
                val nodes = when (it % 3) {
                    0 -> 150_000
                    1 -> 40_000
                    else -> 400
                }
                val seed = game * 1000 + it
                val kotlin = requireNotNull(NestBot.choose(Xiangqi, s, seat, depth, nodes, Random(seed)))
                val native = Xiangqi.nativeBot(s, seat, Random(seed), depth, nodes)
                assertArrayEquals("판 $game 수 $it 깊이 $depth 노드 $nodes", kotlin, native)
                compared++
                if (s.hist != null) withHistory++
                val legal = Xiangqi.legal(s)
                s = requireNotNull(Xiangqi.apply(s, seat, if (rnd.nextInt(3) == 0) legal[rnd.nextInt(legal.size)] else kotlin))
            }
        }
        assertTrue(compared > 300)
        assertTrue(withHistory > 100)
    }

    @Test
    fun xiangqiSeesRepetitionTheSameWay() {
        // 차를 왔다 갔다 해 같은 국면을 두 번 지나간 뒤, 한 바퀴 더 돌면 세 번째가 되는 자리들에서 견준다.
        var s: XqState = Xiangqi.initial(0, 2)
        val shuffle = listOf(81 to 72, 0 to 9, 72 to 81, 9 to 0)
        for ((f, t) in shuffle) s = requireNotNull(Xiangqi.apply(s, Xiangqi.turn(s), byteArrayOf(f.toByte(), t.toByte())))
        for (step in 0 until 4) {
            val seat = Xiangqi.turn(s)
            for (depth in 1..3) {
                assertArrayEquals(
                    "되풀이 $step 깊이 $depth",
                    NestBot.choose(Xiangqi, s, seat, depth, 150_000, Random(7)),
                    Xiangqi.nativeBot(s, seat, Random(7), depth, 150_000),
                )
            }
            val (f, t) = shuffle[step]
            s = requireNotNull(Xiangqi.apply(s, seat, byteArrayOf(f.toByte(), t.toByte())))
        }
        assertEquals(Board.DRAW, s.result)
    }

    /** 같은 일을 시켜 걸린 시간을 견준다. 숫자는 출력만 하고, 네이티브가 더 느리지 않은지만 확인한다. */
    @Test
    fun nativeSearchIsNotSlowerThanKotlin() {
        val chess = requireNotNull(ChessPos.fromFen("r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1"))
        var xq: XqState = Xiangqi.initial(0, 2)
        repeat(6) { xq = requireNotNull(Xiangqi.apply(xq, Xiangqi.turn(xq), requireNotNull(NestBot.choose(Xiangqi, xq, Xiangqi.turn(xq), 2, 40_000, Random(it))))) }
        fun time(block: () -> Unit): Long {
            repeat(3) { block() }
            val t = System.nanoTime()
            repeat(5) { block() }
            return (System.nanoTime() - t) / 5_000
        }
        val chessKotlin = time { ChessAi.bestMove(chess, 4, Random(1), native = false) }
        val chessNative = time { ChessAi.bestMove(chess, 4, Random(1), native = true) }
        val xqKotlin = time { NestBot.choose(Xiangqi, xq, Xiangqi.turn(xq), 3, 150_000, Random(1)) }
        val xqNative = time { Xiangqi.nativeBot(xq, Xiangqi.turn(xq), Random(1), 3, 150_000) }
        println("BENCH chess depth4 kotlin=${chessKotlin}us native=${chessNative}us | xiangqi depth3 kotlin=${xqKotlin}us native=${xqNative}us")
        assertTrue(chessNative <= chessKotlin)
        assertTrue(xqNative <= xqKotlin)
    }

    @Test
    fun gomokuPicksTheSameMoveAsKotlin() {
        var compared = 0
        for (level in listOf(GameOpponent.EASY, GameOpponent.NORMAL, GameOpponent.HARD, GameOpponent.FRIEND)) {
            for (game in 0 until 8) {
                val rnd = Random(game)
                var g = Gomoku.new(level, true)
                repeat(120) {
                    if (g.over) return@repeat
                    val seed = game * 1000 + it
                    val kotlin = requireNotNull(GomokuAi.bestMove(g, Random(seed), native = false))
                    val native = GomokuAi.bestMove(g, Random(seed), native = true)
                    assertEquals("$level 판 $game 수 $it ${g.moves}", kotlin, native)
                    compared++
                    val empty = g.board.indices.filter { i -> g.board[i] == 0 }
                    g = g.play(if (rnd.nextInt(4) == 0) empty[rnd.nextInt(empty.size)] else kotlin)
                }
            }
        }
        assertTrue(compared > 500)
    }
}
