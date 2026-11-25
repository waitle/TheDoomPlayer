package com.magicconch.survival.game

import kotlin.random.Random

/** 9×9 스도쿠. 퍼즐은 해답이 하나뿐일 때만 숫자를 지워 만든다. [notes] 는 칸별 후보 숫자 비트(1~9번 비트)다. */
class Sudoku(
    val level: Int,
    val given: BooleanArray,
    val solution: IntArray,
    val cells: IntArray,
    val notes: IntArray,
) {
    val solved: Boolean get() = cells.contentEquals(solution)

    /** 같은 행·열·칸에 같은 숫자가 있으면 true. 정답과 비교하지 않으므로 틀린 수를 미리 알려 주지는 않는다. */
    fun conflict(i: Int): Boolean = cells[i] != 0 && PEERS[i].any { cells[it] == cells[i] }

    /** 정답과 다른 숫자가 놓여 있으면 true. 실수 표시를 켰을 때만 화면에 드러낸다. */
    fun wrong(i: Int): Boolean = cells[i] != 0 && cells[i] != solution[i]

    /** 숫자를 놓는다. 같은 숫자를 다시 누르면 지운다. 놓은 숫자는 주변 칸의 후보에서 뺀다. */
    fun place(i: Int, v: Int): Sudoku {
        if (given[i]) return this
        val c = cells.copyOf()
        val n = notes.copyOf()
        c[i] = if (c[i] == v) 0 else v
        n[i] = 0
        if (c[i] != 0) PEERS[i].forEach { n[it] = n[it] and (1 shl v).inv() }
        return Sudoku(level, given, solution, c, n)
    }

    fun toggleNote(i: Int, v: Int): Sudoku {
        if (given[i] || cells[i] != 0) return this
        return Sudoku(level, given, solution, cells, notes.copyOf().also { it[i] = it[i] xor (1 shl v) })
    }

    fun erase(i: Int): Sudoku {
        if (given[i]) return this
        return Sudoku(level, given, solution, cells.copyOf().also { it[i] = 0 }, notes.copyOf().also { it[i] = 0 })
    }

    /** [preferred] 칸이 비었거나 틀렸으면 그 칸을, 아니면 앞에서부터 비었거나 틀린 첫 칸을 정답으로 채운다. */
    fun hint(preferred: Int): Pair<Sudoku, Int> {
        val at = if (preferred in cells.indices && !given[preferred] && cells[preferred] != solution[preferred]) preferred
        else cells.indices.firstOrNull { cells[it] != solution[it] } ?: return this to preferred
        val placed = Sudoku(level, given, solution, cells.copyOf().also { it[at] = 0 }, notes).place(at, solution[at])
        return placed to at
    }

    fun encode(): String =
        "$level;${given.bits()};${solution.joinToString("")};${cells.joinToString("")};${notes.joinToString(",")}"

    companion object {
        /** 쉬움·보통·어려움에서 남기려는 숫자 수. 해답이 하나로 유지되는 한도까지만 지운다. */
        private val CLUES = intArrayOf(42, 34, 27)

        /** 칸마다 같은 행·열·3×3 칸에 속한 다른 칸들. */
        val PEERS: Array<IntArray> = Array(81) { i ->
            (0 until 81).filter { j ->
                j != i && (j / 9 == i / 9 || j % 9 == i % 9 || (j / 27 == i / 27 && (j % 9) / 3 == (i % 9) / 3))
            }.toIntArray()
        }

        fun new(level: Int, rnd: Random): Sudoku {
            val lv = level.coerceIn(CLUES.indices)
            val solution = IntArray(81)
            solve(solution, rnd, 1)
            val puzzle = solution.copyOf()
            var clues = 81
            for (i in (0 until 81).shuffled(rnd)) {
                if (clues <= CLUES[lv]) break
                val keep = puzzle[i]
                puzzle[i] = 0
                if (countSolutions(puzzle, 2) == 1) clues-- else puzzle[i] = keep
            }
            return Sudoku(lv, BooleanArray(81) { puzzle[it] != 0 }, solution, puzzle, IntArray(81))
        }

        /** 해답 수를 [limit] 까지 센다. */
        fun countSolutions(grid: IntArray, limit: Int): Int = solve(grid.copyOf(), null, limit)

        /**
         * 후보가 가장 적은 칸부터 채우는 백트래킹. 해답을 [limit] 개 찾으면 [g] 를 마지막 해답으로 둔 채 멈춘다.
         * [rnd] 가 있으면 후보 순서를 섞어 빈 판에서 무작위 완성판을 만든다.
         */
        private fun solve(g: IntArray, rnd: Random?, limit: Int): Int {
            var best = -1
            var bestMask = 0
            var bestCount = 10
            for (i in 0 until 81) {
                if (g[i] != 0) continue
                var used = 0
                for (p in PEERS[i]) used = used or (1 shl g[p])
                val mask = 0x3FE and used.inv()
                val count = Integer.bitCount(mask)
                if (count < bestCount) {
                    best = i
                    bestMask = mask
                    bestCount = count
                    if (count <= 1) break
                }
            }
            if (best < 0) return 1
            val digits = (1..9).filter { bestMask and (1 shl it) != 0 }.let { if (rnd != null) it.shuffled(rnd) else it }
            var found = 0
            for (d in digits) {
                g[best] = d
                found += solve(g, rnd, limit - found)
                if (found >= limit) return found
            }
            g[best] = 0
            return found
        }

        fun decode(s: String): Sudoku? {
            val p = s.split(";")
            if (p.size != 5) return null
            val level = p[0].toIntOrNull()?.takeIf { it in CLUES.indices } ?: return null
            val given = p[1].toBits(81) ?: return null
            val solution = p[2].digits() ?: return null
            val cells = p[3].digits() ?: return null
            val notes = p[4].split(",").map { it.toIntOrNull()?.takeIf { n -> n in 0..0x3FE } ?: return null }
            if (notes.size != 81 || solution.any { it == 0 }) return null
            if ((0 until 81).any { given[it] && cells[it] != solution[it] }) return null
            return Sudoku(level, given, solution, cells, notes.toIntArray())
        }

        private fun String.digits(): IntArray? {
            if (length != 81 || any { it !in '0'..'9' }) return null
            return IntArray(81) { this[it] - '0' }
        }
    }
}
