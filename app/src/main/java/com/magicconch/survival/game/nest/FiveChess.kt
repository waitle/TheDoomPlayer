package com.magicconch.survival.game.nest

import com.magicconch.survival.R
import com.magicconch.survival.game.ChessAi
import com.magicconch.survival.game.ChessMove
import com.magicconch.survival.game.ChessPos
import com.magicconch.survival.game.GameOpponent
import com.magicconch.survival.game.Gomoku
import com.magicconch.survival.game.GomokuAi
import com.magicconch.survival.game.Piece
import com.magicconch.survival.game.net.Outcome
import kotlin.random.Random

/** 15×15 오목(자유룰). 수는 칸 번호 1바이트(0~224, 부호 없이 읽음). 기존 [Gomoku] 규칙·컴퓨터 상대를 그대로 쓴다. */
class FiveState(val moves: List<Int>, val result: Int = Board.ONGOING)

object FiveInRow : NestGame<FiveState> {
    override val id = 7
    override val version = 1
    override val minPlayers = 2
    override val maxPlayers = 2
    private const val N = Gomoku.SIZE

    override fun initial(seed: Int, players: Int) = FiveState(emptyList())
    override fun turn(s: FiveState) = if (s.result == Board.ONGOING) s.moves.size % 2 else -1
    override fun outcome(s: FiveState) = if (s.result == Board.ONGOING) null else Outcome(s.result)

    private fun asGame(moves: List<Int>) = Gomoku(moves, GameOpponent.NORMAL, true)

    override fun apply(s: FiveState, seat: Int, move: ByteArray): FiveState? {
        if (s.result != Board.ONGOING || seat != s.moves.size % 2 || move.size != 1) return null
        val i = move[0].toInt() and 0xFF
        if (i !in 0 until N * N || i in s.moves) return null
        val g = asGame(s.moves + i)
        return FiveState(g.moves, if (g.winLine.isNotEmpty()) seat else if (g.draw) Board.DRAW else Board.ONGOING)
    }

    override fun legal(s: FiveState): List<ByteArray> =
        if (s.result != Board.ONGOING) emptyList() else (0 until N * N).filter { it !in s.moves }.map { cellMove(it) }

    override fun bot(s: FiveState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? =
        GomokuAi.bestMove(Gomoku(s.moves, if (depth >= 3) GameOpponent.HARD else GameOpponent.NORMAL, true), rng)?.let { cellMove(it) }

    override fun ui(s: FiveState, viewer: Int, sel: Long, players: Int): Ui {
        val can = s.result == Board.ONGOING && s.moves.size % 2 == viewer
        val owner = IntArray(N * N).also { b -> s.moves.forEachIndexed { n, i -> b[i] = n % 2 + 1 } }
        val line = if (s.result >= 0) asGame(s.moves).winLine.toSet() else emptySet()
        val last = s.moves.lastOrNull() ?: -1
        val cells = (0 until N * N).map { i ->
            val v = owner[i]
            UCell(
                if (v == 0) "" else "⬤", if (v == 0) Tone.NORMAL else if (v == 1) Tone.NORMAL else Tone.HI,
                if (i in line) Bg.HI else Bg.GREEN, move = if (can && v == 0) cellMove(i) else null, fresh = i == last,
            )
        }
        val st = if (s.result == Board.DRAW) Lbl(Msg.DRAW) else if (s.result >= 0) Lbl(Msg.WIN, s.result)
        else if (can) Lbl(Msg.YOUR_TURN) else Lbl(Msg.TURN, s.moves.size % 2)
        return Ui(st, listOf(Section(null, N, cells)))
    }
}

/** 국제 체스. 규칙 엔진은 기존 [ChessPos]. 수는 3바이트 [from, to, promo]. */
class ChessSt(val pos: ChessPos, val keys: List<String>, val last: Int = -1, val result: Int = Board.ONGOING, val lastFrom: Int = -1)

object ChessNest : NestGame<ChessSt> {
    override val id = 8
    override val version = 3
    override val minPlayers = 2
    override val maxPlayers = 2

    override fun initial(seed: Int, players: Int): ChessSt = ChessPos.start().let { ChessSt(it, listOf(it.positionKey())) }
    override fun turn(s: ChessSt) = if (s.result == Board.ONGOING) (if (s.pos.whiteToMove) 0 else 1) else -1
    override fun outcome(s: ChessSt) = if (s.result == Board.ONGOING) null else Outcome(s.result)

    private fun moves(s: ChessSt): List<ChessMove> = s.pos.legalMoves()

    override fun legal(s: ChessSt) = if (s.result != Board.ONGOING) emptyList() else moves(s).map { cellMove(it.from, it.to, it.promo) }

    override fun apply(s: ChessSt, seat: Int, move: ByteArray): ChessSt? {
        if (s.result != Board.ONGOING || seat != turn(s) || move.size != 3) return null
        val m = moves(s).firstOrNull { it.from == move[0].toInt() && it.to == move[1].toInt() && it.promo == move[2].toInt() } ?: return null
        val pos = s.pos.apply(m)
        val key = pos.positionKey()
        val keys = s.keys + key
        val result = when {
            pos.legalMoves().isEmpty() -> if (pos.inCheck(pos.whiteToMove)) seat else Board.DRAW
            pos.insufficientMaterial() || pos.halfmove >= 100 || keys.count { it == key } >= 3 -> Board.DRAW
            else -> Board.ONGOING
        }
        return ChessSt(pos, keys, m.to, result, m.from)
    }

    override fun bot(s: ChessSt, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? =
        ChessAi.bestMove(s.pos, depth, rng, 0f, nodes)?.let { cellMove(it.from, it.to, it.promo) }

    private val WHITE = "·♙♘♗♖♕♔"
    private val BLACK = "·♟♞♝♜♛♚"

    override fun ui(s: ChessSt, viewer: Int, sel: Long, players: Int): Ui {
        val can = s.result == Board.ONGOING && turn(s) == viewer
        val mv = if (can) moves(s) else emptyList()
        val picked = if (sel != 0L) java.lang.Long.numberOfTrailingZeros(sel) else -1
        val movable = mv.map { it.from }.toSet()
        val inCheck = s.result == Board.ONGOING && s.pos.inCheck(s.pos.whiteToMove)
        // 화면은 위가 8번째 줄. 칸 번호는 a1 = 0.
        val cells = (0 until 64).map { k ->
            val sq = (7 - k / 8) * 8 + k % 8
            val v = s.pos.board[sq]
            val target = picked >= 0 && mv.any { it.from == picked && it.to == sq }
            val glyph = if (v == 0) (if (target) "·" else "") else (if (v > 0) WHITE[v] else BLACK[-v]).toString()
            val dark = (sq / 8 + sq % 8) % 2 == 0
            // 승급 수는 화면이 퀸으로 먼저 내고, 스킨이 말을 고르게 한다.
            val promo = if (mv.any { it.from == picked && it.to == sq && it.promo != 0 }) Piece.QUEEN else 0
            UCell(
                glyph, if (target) Tone.HI else if (inCheck && Math.abs(v) == Piece.KING && (v > 0) == s.pos.whiteToMove) Tone.BAD else if (v > 0) Tone.P2 else Tone.NORMAL,
                if (sq == picked) Bg.HI else if (dark) Bg.DARK else Bg.LIGHT,
                move = if (target) cellMove(picked, sq, promo) else null,
                one = if (!target && sq in movable) sq else -1, fresh = sq == s.last,
            )
        }
        val white = s.pos.whiteToMove
        val st = when {
            s.result == Board.DRAW -> Lbl(Msg.DRAW)
            s.result >= 0 -> Lbl(Msg.WIN, s.result)
            inCheck -> Lbl(Msg.RES, if (white) R.string.ngx_board_chess_check_white else R.string.ngx_board_chess_check_black)
            can -> Lbl(Msg.RES, if (white) R.string.ngx_board_chess_your_white else R.string.ngx_board_chess_your_black)
            else -> Lbl(Msg.RES, if (white) R.string.ngx_board_chess_move_white else R.string.ngx_board_chess_move_black)
        }
        return Ui(st, listOf(Section(null, 8, cells)))
    }
}
