package com.magicconch.survival.game.nest

import com.magicconch.survival.R
import com.magicconch.survival.game.net.Outcome

/**
 * 8×8 체커(영국식 드래프트): 어두운 칸만 쓰고, 잡을 수 있으면 반드시 잡으며(연속 잡기 포함), 끝줄에 닿으면 킹이 된다.
 * 칸: 0 빈칸, 1 = 0번 자리 말, 2 = 1번 자리 말, 3 = 0번 킹, 4 = 1번 킹. 0번 자리가 아래에서 위로 간다.
 * 수는 2바이트 [from, to].
 */
class CkState(
    val cells: IntArray, val turn: Int, val must: Int = -1, val quiet: Int = 0,
    val result: Int = Board.ONGOING, val last: Int = -1, val lastFrom: Int = -1,
)

object Checkers : NestGame<CkState> {
    override val id = 4
    override val version = 1
    override val minPlayers = 2
    override val maxPlayers = 2
    const val DRAW_QUIET = 80

    private fun side(v: Int) = if (v == 0) -1 else (v - 1) % 2
    private fun king(v: Int) = v >= 3

    override fun initial(seed: Int, players: Int) = CkState(IntArray(64).also {
        for (r in 0 until 8) for (c in 0 until 8) if ((r + c) % 2 == 1) {
            if (r <= 2) it[r * 8 + c] = 2 else if (r >= 5) it[r * 8 + c] = 1
        }
    }, 0)

    override fun turn(s: CkState) = if (s.result == Board.ONGOING) s.turn else -1
    override fun outcome(s: CkState) = if (s.result == Board.ONGOING) null else Outcome(s.result)

    private fun dirs(v: Int): List<Int> = if (king(v)) listOf(-9, -7, 7, 9) else if (side(v) == 0) listOf(-9, -7) else listOf(7, 9)

    private fun step(from: Int, d: Int): Int {
        val r = from / 8 + (if (d < 0) -1 else 1)
        val c = from % 8 + (if (d == -9 || d == 7) -1 else 1)
        return if (r in 0..7 && c in 0..7) r * 8 + c else -1
    }

    private fun jumpsFrom(b: IntArray, from: Int): List<IntArray> {
        val v = b[from]
        val out = ArrayList<IntArray>()
        for (d in dirs(v)) {
            val m = step(from, d)
            if (m < 0 || b[m] == 0 || side(b[m]) == side(v)) continue
            val to = step(m, d)
            if (to >= 0 && b[to] == 0) out += intArrayOf(from, to)
        }
        return out
    }

    private fun movesOf(s: CkState): List<IntArray> {
        val jumps = ArrayList<IntArray>()
        val steps = ArrayList<IntArray>()
        for (i in 0 until 64) {
            if (side(s.cells[i]) != s.turn) continue
            if (s.must >= 0 && i != s.must) continue
            jumps += jumpsFrom(s.cells, i)
            if (s.must < 0) for (d in dirs(s.cells[i])) {
                val t = step(i, d)
                if (t >= 0 && s.cells[t] == 0) steps += intArrayOf(i, t)
            }
        }
        return if (jumps.isNotEmpty()) jumps else steps
    }

    override fun legal(s: CkState) = if (s.result != Board.ONGOING) emptyList() else movesOf(s).map { cellMove(it[0], it[1]) }

    override fun apply(s: CkState, seat: Int, move: ByteArray): CkState? {
        if (s.result != Board.ONGOING || seat != s.turn || move.size != 2) return null
        val from = move[0].toInt(); val to = move[1].toInt()
        if (movesOf(s).none { it[0] == from && it[1] == to }) return null
        val b = s.cells.copyOf()
        var v = b[from]
        b[from] = 0
        val jumped = Math.abs(to / 8 - from / 8) == 2
        if (jumped) b[(from + to) / 2] = 0
        val promote = !king(v) && ((side(v) == 0 && to / 8 == 0) || (side(v) == 1 && to / 8 == 7))
        if (promote) v += 2
        b[to] = v
        val quiet = if (jumped || !king(s.cells[from])) 0 else s.quiet + 1
        // 이어서 더 잡을 수 있으면 같은 말로 계속 둔다(방금 킹이 된 말은 멈춘다).
        if (jumped && !promote && jumpsFrom(b, to).isNotEmpty()) return CkState(b, s.turn, to, 0, Board.ONGOING, to, from)
        val next = CkState(b, 1 - s.turn, -1, quiet, Board.ONGOING, to)
        val result = when {
            movesOf(next).isEmpty() -> s.turn
            quiet >= DRAW_QUIET -> Board.DRAW
            else -> Board.ONGOING
        }
        return CkState(b, next.turn, -1, quiet, result, to, from)
    }

    override fun evaluate(s: CkState, seat: Int): Int {
        if (s.result != Board.ONGOING) return when (s.result) { seat -> 10_000; Board.DRAW -> 0; else -> -10_000 }
        var sc = 0
        for (i in 0 until 64) {
            val v = s.cells[i]
            if (v == 0) continue
            val adv = if (side(v) == 0) 7 - i / 8 else i / 8
            val home = !king(v) && adv == 0
            val center = i / 8 in 3..4 && i % 8 in 2..5
            val w = (if (king(v)) 50 else 30) + (if (king(v)) 0 else adv) + (if (home) 5 else 0) + (if (center) 3 else 0)
            sc += if (side(v) == seat) w else -w
        }
        return sc
    }

    override fun ui(s: CkState, viewer: Int, sel: Long, players: Int): Ui {
        val can = s.result == Board.ONGOING && s.turn == viewer
        val moves = if (can) movesOf(s) else emptyList()
        val picked = if (can && s.must >= 0) s.must else if (sel != 0L) java.lang.Long.numberOfTrailingZeros(sel) else -1
        val movable = moves.map { it[0] }.toSet()
        val cells = (0 until 64).map { i ->
            val v = s.cells[i]
            val dark = (i / 8 + i % 8) % 2 == 1
            val glyph = if (v == 0) "" else if (king(v)) "♛" else "⬤"
            val tone = if (v == 0) Tone.NORMAL else Tone.player(side(v))
            val target = picked >= 0 && moves.any { it[0] == picked && it[1] == i }
            UCell(
                if (target && v == 0) "·" else glyph, if (target) Tone.HI else tone,
                if (i == picked) Bg.HI else if (dark) Bg.DARK else Bg.LIGHT,
                move = if (target) cellMove(picked, i) else null,
                one = if (!target && i in movable) i else -1, fresh = i == s.last,
            )
        }
        val status = when {
            can && s.must >= 0 -> Lbl(Msg.RES, R.string.ngx_board_ck_continue)
            moves.any { Math.abs(it[1] / 8 - it[0] / 8) == 2 } -> Lbl(Msg.RES, R.string.ngx_board_ck_must_jump)
            else -> turnLabel(Board(IntArray(0), s.turn, s.result), viewer)
        }
        return Ui(status, listOf(Section(null, 8, cells)))
    }
}
