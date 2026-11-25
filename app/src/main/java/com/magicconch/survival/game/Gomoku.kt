package com.magicconch.survival.game

import kotlin.random.Random

/** 대국 상대. 쉬움·보통·어려움은 컴퓨터, [FRIEND] 는 한 폰을 번갈아 쓰는 사람이다. */
enum class GameOpponent { FRIEND, EASY, NORMAL, HARD }

/**
 * 15×15 오목(자유룰: 다섯 개 이상 이으면 승리, 금수 없음). 흑이 먼저 둔다.
 * [moves] 는 둔 순서대로의 칸 번호이고 판은 여기서 계산한다.
 */
class Gomoku(val moves: List<Int>, val opponent: GameOpponent, val humanBlack: Boolean) {
    val board: IntArray = IntArray(SIZE * SIZE).also { b -> moves.forEachIndexed { n, i -> b[i] = if (n % 2 == 0) BLACK else WHITE } }
    val blackToMove: Boolean get() = moves.size % 2 == 0

    /** 승리한 다섯(이상)의 칸. 승부가 안 났으면 빈 목록. */
    val winLine: List<Int> by lazy(LazyThreadSafetyMode.NONE) { moves.lastOrNull()?.let { findLine(board, it) }.orEmpty() }
    val draw: Boolean get() = winLine.isEmpty() && moves.size == SIZE * SIZE
    val over: Boolean get() = winLine.isNotEmpty() || draw
    val computerToMove: Boolean get() = opponent != GameOpponent.FRIEND && !over && blackToMove != humanBlack

    fun play(i: Int): Gomoku = if (over || i !in board.indices || board[i] != 0) this else Gomoku(moves + i, opponent, humanBlack)

    /** 혼자 둘 때는 컴퓨터의 수까지 함께 되돌린다. 되돌릴 수가 없으면 null. */
    fun undo(): Gomoku? {
        // 차례로 정한다. 내가 두어 끝난 판이면 그 한 수만 되돌린다.
        val back = if (opponent == GameOpponent.FRIEND || blackToMove != humanBlack) 1 else 2
        val keep = moves.size - back
        if (keep < 0 || (opponent != GameOpponent.FRIEND && !humanBlack && keep < 1)) return null
        return Gomoku(moves.take(keep), opponent, humanBlack)
    }

    fun encode(): String = "${opponent.name};$humanBlack;${moves.joinToString(",")}"

    companion object {
        const val SIZE = 15
        const val BLACK = 1
        const val WHITE = -1
        private val DIRS = listOf(1 to 0, 0 to 1, 1 to 1, 1 to -1)

        fun new(opponent: GameOpponent, humanBlack: Boolean) = Gomoku(emptyList(), opponent, humanBlack)

        fun decode(s: String): Gomoku? {
            val p = s.split(";")
            if (p.size != 3) return null
            val opponent = GameOpponent.entries.firstOrNull { it.name == p[0] } ?: return null
            val moves = if (p[2].isEmpty()) emptyList() else p[2].split(",").map { it.toIntOrNull() ?: return null }
            if (moves.any { it !in 0 until SIZE * SIZE } || moves.distinct().size != moves.size) return null
            return Gomoku(moves, opponent, p[1].toBooleanStrictOrNull() ?: return null)
        }

        private fun findLine(b: IntArray, last: Int): List<Int> {
            val color = b[last]
            for ((dx, dy) in DIRS) {
                val line = ArrayDeque<Int>().apply { add(last) }
                for (sign in intArrayOf(1, -1)) {
                    var x = last % SIZE + dx * sign
                    var y = last / SIZE + dy * sign
                    while (x in 0 until SIZE && y in 0 until SIZE && b[y * SIZE + x] == color) {
                        if (sign > 0) line.addLast(y * SIZE + x) else line.addFirst(y * SIZE + x)
                        x += dx * sign
                        y += dy * sign
                    }
                }
                if (line.size >= 5) return line.toList()
            }
            return emptyList()
        }

        /**
         * 칸을 지나는 모든 다섯 칸 창을 보고 점수를 매긴다. 상대 돌이 없는 창은 공격 점수, 내 돌이 없는 창은 수비 점수가 된다.
         * 창으로 세므로 띄엄띄엄 놓인 돌(X_XX)도 같은 위협으로 잡힌다.
         */
        internal fun cellScore(b: IntArray, i: Int, me: Int): Long {
            var score = 0L
            val x = i % SIZE
            val y = i / SIZE
            for ((dx, dy) in DIRS) for (back in 0..4) {
                val sx = x - dx * back
                val sy = y - dy * back
                val ex = sx + dx * 4
                val ey = sy + dy * 4
                if (sx !in 0 until SIZE || sy !in 0 until SIZE || ex !in 0 until SIZE || ey !in 0 until SIZE) continue
                var mine = 0
                var theirs = 0
                for (n in 0..4) {
                    val c = b[(sy + dy * n) * SIZE + sx + dx * n]
                    if (c == me) mine++ else if (c == -me) theirs++
                }
                if (theirs == 0) score += ATTACK[mine]
                if (mine == 0) score += DEFEND[theirs]
            }
            return score
        }

        /** 창 점수에 복합 위협을 더한 점수. 다섯을 만들거나 막는 점수(1,000,000 이상)보다는 항상 낮다. */
        internal fun moveScore(b: IntArray, i: Int, me: Int): Long =
            cellScore(b, i, me) + threatScore(b, i, me) + threatScore(b, i, -me) * 9 / 10

        /** [i] 에 [me] 를 두면 생기는 위협의 점수. 열린 넷·겹친 넷·넷과 셋은 사실상 승리이고, 쌍삼과 열린 셋이 그다음이다. */
        private fun threatScore(b: IntArray, i: Int, me: Int): Long {
            b[i] = me
            var openFours = 0
            var fours = 0
            var threes = 0
            for ((dx, dy) in DIRS) {
                val done = completions(b, i, me, dx, dy)
                when {
                    done >= 2 -> openFours++
                    done == 1 -> fours++
                    makesOpenFour(b, i, me, dx, dy) -> threes++
                }
            }
            b[i] = 0
            return when {
                openFours > 0 || fours >= 2 || (fours == 1 && threes > 0) -> 400_000L
                threes >= 2 -> 80_000L
                threes == 1 -> 3_000L
                else -> 0L
            }
        }

        /** [i] 를 지나는 다섯 칸 창 중 한 칸만 채우면 다섯이 되는 창의 수. 빈 칸이 모두 같으면 1 이다. */
        private fun completions(b: IntArray, i: Int, me: Int, dx: Int, dy: Int): Int {
            var first = -1
            var count = 0
            for (back in 0..4) {
                val sx = i % SIZE - dx * back
                val sy = i / SIZE - dy * back
                val ex = sx + dx * 4
                val ey = sy + dy * 4
                if (sx !in 0 until SIZE || sy !in 0 until SIZE || ex !in 0 until SIZE || ey !in 0 until SIZE) continue
                var mine = 0
                var hole = -1
                for (n in 0..4) {
                    val at = (sy + dy * n) * SIZE + sx + dx * n
                    if (b[at] == me) mine++ else if (b[at] == 0) hole = at else mine = -9
                }
                if (mine == 4 && hole != first) {
                    if (count == 0) first = hole
                    count++
                }
            }
            return count
        }

        private fun makesOpenFour(b: IntArray, i: Int, me: Int, dx: Int, dy: Int): Boolean {
            for (step in -4..4) {
                val x = i % SIZE + dx * step
                val y = i / SIZE + dy * step
                if (step == 0 || x !in 0 until SIZE || y !in 0 until SIZE || b[y * SIZE + x] != 0) continue
                b[y * SIZE + x] = me
                val open = completions(b, i, me, dx, dy) >= 2
                b[y * SIZE + x] = 0
                if (open) return true
            }
            return false
        }

        private val ATTACK = longArrayOf(1, 10, 120, 1_500, 10_000_000)
        private val DEFEND = longArrayOf(1, 8, 100, 1_200, 1_000_000)
    }
}

object GomokuAi {
    private const val LOOKAHEAD_WIDTH = 8

    /**
     * 쉬움은 좋은 칸 몇 개 중 무작위로, 보통은 복합 위협까지 따져 가장 점수가 높은 칸에, 어려움은 후보마다 상대의 최선 응수까지 보고 둔다.
     * 후보는 돌에서 두 칸 안쪽으로만 잡아 계산량을 줄인다.
     */
    fun bestMove(g: Gomoku, rnd: Random, native: Boolean = GameEngine.available): Int? {
        if (g.over) return null
        if (g.moves.isEmpty()) return Gomoku.SIZE * Gomoku.SIZE / 2
        val b = g.board.copyOf()
        val me = if (g.blackToMove) Gomoku.BLACK else Gomoku.WHITE
        val easy = g.opponent == GameOpponent.EASY
        val shuffled = candidates(b).shuffled(rnd)
        // 점수 계산은 네이티브 모듈이 한다. 아래 Kotlin 계산은 모듈을 올리지 못한 기기를 위한 것이고, 둘은 같은 수를 고른다.
        if (native) {
            val level = if (easy) 0 else if (g.opponent == GameOpponent.HARD) 2 else 1
            val order = GameEngine.gomokuRank(b, me, shuffled.toIntArray(), level)
            if (order != null && order.isNotEmpty()) return if (easy) order[rnd.nextInt(minOf(5, order.size))] else order[0]
        }
        val ranked = shuffled
            .map { it to if (easy) Gomoku.cellScore(b, it, me) else Gomoku.moveScore(b, it, me) }
            .sortedByDescending { it.second }.map { it.first }
        return when (g.opponent) {
            GameOpponent.EASY -> ranked[rnd.nextInt(minOf(5, ranked.size))]
            GameOpponent.HARD -> lookahead(b, ranked.take(LOOKAHEAD_WIDTH), me)
            else -> ranked[0]
        }
    }

    private fun lookahead(b: IntArray, tops: List<Int>, me: Int): Int {
        // 한 수로 이기거나 상대의 다섯을 막아야 하면 바로 둔다. 응수를 따져 볼 필요가 없다.
        val first = tops[0]
        if (Gomoku.cellScore(b, first, me) >= 1_000_000) return first
        return tops.maxByOrNull { c ->
            val own = Gomoku.moveScore(b, c, me)
            b[c] = me
            val reply = candidates(b).maxOfOrNull { Gomoku.moveScore(b, it, -me) } ?: 0L
            b[c] = 0
            own - reply * 4 / 5
        } ?: first
    }

    private fun candidates(b: IntArray): List<Int> = b.indices.filter { i ->
        if (b[i] != 0) return@filter false
        val x = i % Gomoku.SIZE
        val y = i / Gomoku.SIZE
        for (dy in -2..2) for (dx in -2..2) {
            val nx = x + dx
            val ny = y + dy
            if (nx in 0 until Gomoku.SIZE && ny in 0 until Gomoku.SIZE && b[ny * Gomoku.SIZE + nx] != 0) return@filter true
        }
        false
    }
}
