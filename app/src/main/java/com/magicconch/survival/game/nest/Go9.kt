package com.magicconch.survival.game.nest

import com.magicconch.survival.R
import com.magicconch.survival.game.net.Outcome
import kotlin.random.Random

/**
 * 9×9 바둑. 따낸 돌 제거, 자살수 금지, 직전 판 되만들기(패) 금지, 연속 두 번 패스 뒤 계가 단계를 거쳐 집(영역) 계산 + 덤 6.5.
 * 수는 1바이트: 0~80 = 점, 81 = 패스. 흑(0번 자리)이 먼저 둔다.
 * 계가 단계: 차례인 사람이 돌을 눌러 무리의 사석 표시를 뒤집고(차례 유지, 상대 확인 취소), 82 = 확인(차례 넘김). 양쪽이 확인하면 끝난다.
 */
class GoState(
    val cells: IntArray, val turn: Int, val passes: Int = 0, val prev: IntArray? = null,
    val moveNo: Int = 0, val result: Int = Board.ONGOING, val last: Int = -1,
    /** 계가 단계면 칸별 사석 표시, 대국 중이면 null. */
    val dead: BooleanArray? = null, val confirmed: Int = 0, val scoreMoves: Int = 0,
)

object Go9 : NestGame<GoState> {
    override val id = 5
    override val version = 2
    override val minPlayers = 2
    override val maxPlayers = 2
    const val N = 9
    const val PASS = 81
    const val CONFIRM = 82
    const val MAX_SCORING = 60
    private const val MAX_MOVES = 250
    const val KOMI2 = 13 // 덤 6.5 의 두 배

    override fun initial(seed: Int, players: Int) = GoState(IntArray(81), 0)
    override fun turn(s: GoState) = if (s.result == Board.ONGOING) s.turn else -1
    override fun outcome(s: GoState) = if (s.result == Board.ONGOING) null else Outcome(s.result)

    private fun nbrs(i: Int): IntArray {
        val x = i % N; val y = i / N
        val l = ArrayList<Int>(4)
        if (x > 0) l += i - 1
        if (x < N - 1) l += i + 1
        if (y > 0) l += i - N
        if (y < N - 1) l += i + N
        return l.toIntArray()
    }

    /** i 가 속한 같은 색 무리와 그 무리의 활로 수. */
    private fun group(b: IntArray, i: Int): Pair<List<Int>, Int> {
        val color = b[i]
        val seen = HashSet<Int>(); val libs = HashSet<Int>(); val stack = ArrayDeque<Int>()
        stack += i; seen += i
        while (stack.isNotEmpty()) {
            val c = stack.removeLast()
            for (n in nbrs(c)) {
                if (b[n] == 0) libs += n
                else if (b[n] == color && seen.add(n)) stack += n
            }
        }
        return seen.toList() to libs.size
    }

    /** 점 [i] 에 [color] 를 둔 결과. 반칙이면 null. */
    private fun place(b: IntArray, i: Int, color: Int, prev: IntArray?): Pair<IntArray, Int>? {
        if (b[i] != 0) return null
        val nb = b.copyOf().also { it[i] = color }
        var captured = 0
        for (n in nbrs(i)) if (nb[n] == 3 - color) {
            val (g, libs) = group(nb, n)
            if (libs == 0) { g.forEach { nb[it] = 0 }; captured += g.size }
        }
        if (group(nb, i).second == 0) return null
        if (prev != null && nb.contentEquals(prev)) return null
        return nb to captured
    }

    override fun apply(s: GoState, seat: Int, move: ByteArray): GoState? {
        if (s.result != Board.ONGOING || seat != s.turn || move.size != 1) return null
        val m = move[0].toInt()
        s.dead?.let { return scoringMove(s, it, seat, m) }
        val color = seat + 1
        if (m == PASS) {
            val passes = s.passes + 1
            val limit = s.moveNo + 1 >= MAX_MOVES
            val dead = if (passes >= 2 && !limit) BooleanArray(81) else null
            return GoState(s.cells, 1 - seat, passes, s.cells, s.moveNo + 1, if (limit) scoreWinner(s.cells) else Board.ONGOING, -1, dead)
        }
        if (m !in 0 until 81) return null
        val (nb, _) = place(s.cells, m, color, s.prev) ?: return null
        val over = s.moveNo + 1 >= MAX_MOVES
        return GoState(nb, 1 - seat, 0, s.cells, s.moveNo + 1, if (over) scoreWinner(nb) else Board.ONGOING, m)
    }

    /** 계가 단계의 수. 상한에 닿으면 합의가 없는 것으로 보고 모든 돌을 산 돌로 계산한다. */
    private fun scoringMove(s: GoState, dead: BooleanArray, seat: Int, m: Int): GoState? {
        val n = s.scoreMoves + 1
        fun next(turn: Int, d: BooleanArray, confirmed: Int) =
            if (n >= MAX_SCORING) GoState(s.cells, turn, s.passes, s.prev, s.moveNo, scoreWinner(s.cells), -1, BooleanArray(81), confirmed, n)
            else GoState(s.cells, turn, s.passes, s.prev, s.moveNo, Board.ONGOING, -1, d, confirmed, n)
        if (m == CONFIRM) {
            val confirmed = s.confirmed or (1 shl seat)
            if (confirmed == 3) return GoState(s.cells, s.turn, s.passes, s.prev, s.moveNo, scoreWinner(liveCells(s)), -1, dead, confirmed, n)
            return next(1 - seat, dead, confirmed)
        }
        if (m !in 0 until 81 || s.cells[m] == 0) return null
        val nd = dead.copyOf()
        val mark = !dead[m]
        group(s.cells, m).first.forEach { nd[it] = mark }
        return next(seat, nd, 0)
    }

    /** 사석을 들어낸 판. 대국 중에는 판 그대로다. */
    fun liveCells(s: GoState): IntArray {
        val dead = s.dead ?: return s.cells
        return IntArray(81) { if (dead[it]) 0 else s.cells[it] }
    }

    /** 영역 점수 차(흑 - 백, 두 배 단위). */
    fun area2(b: IntArray): Int {
        var black = 0; var white = 0
        val seen = BooleanArray(81)
        for (i in 0 until 81) {
            when (b[i]) {
                1 -> black += 2
                2 -> white += 2
                else -> if (!seen[i]) {
                    val stack = ArrayDeque<Int>(); stack += i; seen[i] = true
                    var size = 0; var touchB = false; var touchW = false
                    while (stack.isNotEmpty()) {
                        val c = stack.removeLast(); size++
                        for (n in nbrs(c)) when (b[n]) {
                            0 -> if (!seen[n]) { seen[n] = true; stack += n }
                            1 -> touchB = true
                            else -> touchW = true
                        }
                    }
                    if (touchB && !touchW) black += size * 2 else if (touchW && !touchB) white += size * 2
                }
            }
        }
        return black - white - KOMI2
    }

    private fun scoreWinner(b: IntArray) = if (area2(b) > 0) 0 else 1

    override fun legal(s: GoState): List<ByteArray> {
        if (s.result != Board.ONGOING) return emptyList()
        if (s.dead != null) return (0 until 81).filter { s.cells[it] != 0 }.map { cellMove(it) } + cellMove(CONFIRM)
        val out = ArrayList<ByteArray>()
        for (i in 0 until 81) if (s.cells[i] == 0 && place(s.cells, i, s.turn + 1, s.prev) != null) out += cellMove(i)
        out += cellMove(PASS)
        return out
    }

    override fun evaluate(s: GoState, seat: Int) = 0

    /** 살아 있는 쪽 눈을 메우지 않고, 따낼 수 있으면 따고, 스스로 단수가 되는 곳은 피하는 가벼운 규칙 기반 수. */
    override fun bot(s: GoState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? {
        if (s.result != Board.ONGOING) return null
        if (s.dead != null) return cellMove(CONFIRM)
        val color = seat + 1
        var best = -1; var bestScore = Int.MIN_VALUE
        for (i in 0 until 81) {
            if (s.cells[i] != 0) continue
            val (nb, cap) = place(s.cells, i, color, s.prev) ?: continue
            val ns = nbrs(i)
            if (cap == 0 && ns.none { s.cells[it] == 3 - color } && ns.count { s.cells[it] == 0 } <= 1) continue // 내 눈 메우기 금지
            var score = cap * 12 + rng.nextInt(6)
            if (group(nb, i).second == 1) score -= 15
            if (ns.any { s.cells[it] == 3 - color }) score += 3
            if (ns.any { s.cells[it] == color }) score += 2
            val x = i % N; val y = i / N
            if (x == 0 || y == 0 || x == N - 1 || y == N - 1) score -= 4
            if (s.moveNo < 8 && x in 2..6 && y in 2..6) score += 3
            if (score > bestScore) { bestScore = score; best = i }
        }
        val leading = (if (seat == 0) area2(s.cells) else -area2(s.cells)) > 0
        if (best < 0 || bestScore < -6 || (s.passes > 0 && leading)) return cellMove(PASS)
        return cellMove(best)
    }

    override fun ui(s: GoState, viewer: Int, sel: Long, players: Int): Ui {
        val can = s.result == Board.ONGOING && s.turn == viewer
        val scoring = s.dead != null
        val cells = (0 until 81).map { i ->
            val v = s.cells[i]
            UCell(
                when (v) { 1 -> "⚫"; 2 -> "⚪"; else -> "+" }, if (v == 0) Tone.DIM else Tone.NORMAL, Bg.GREEN,
                move = when {
                    !can -> null
                    scoring -> if (v != 0) cellMove(i) else null
                    v == 0 && place(s.cells, i, s.turn + 1, s.prev) != null -> cellMove(i)
                    else -> null
                },
                fresh = i == s.last,
            )
        }
        val buttons = if (can) listOf(UCell(if (scoring) "OK" else "PASS", Tone.WARN, move = cellMove(if (scoring) CONFIRM else PASS), wide = true)) else emptyList()
        val status = when {
            s.result == Board.DRAW -> Lbl(Msg.DRAW)
            s.result >= 0 -> Lbl(Msg.WIN, s.result)
            scoring -> Lbl(Msg.RES, if (s.turn != viewer) R.string.ngx_board_go_score_wait else if (s.confirmed != 0) R.string.ngx_board_go_score_opp_ok else R.string.ngx_board_go_score_mark)
            s.turn == viewer -> Lbl(Msg.YOUR_TURN)
            else -> Lbl(Msg.TURN, s.turn)
        }
        return Ui(status, listOf(Section(null, N, cells), Section(null, 0, buttons)))
    }
}
