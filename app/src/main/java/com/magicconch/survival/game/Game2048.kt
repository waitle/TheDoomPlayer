package com.magicconch.survival.game

import kotlin.random.Random

enum class Dir2048 { UP, DOWN, LEFT, RIGHT }

/** 타일 하나의 이동. 화면이 이전 칸에서 새 칸으로 미끄러지게 그릴 때 쓴다. */
data class Slide(val value: Int, val from: Int, val to: Int)

/** [merged] 는 이번 턴에 합쳐진 타일이 놓인 칸이다. */
class Turn2048(val game: Game2048, val slides: List<Slide>, val spawn: Int, val merged: List<Int> = emptyList())

/** 4×4 2048. [cells] 의 값은 0(빈칸) 또는 2의 거듭제곱이다. */
data class Game2048(val cells: List<Int>, val score: Int = 0, val best: Int = 0) {
    val reached: Boolean get() = cells.any { it >= 2048 }

    val over: Boolean
        get() = cells.none { it == 0 } &&
            (0 until 16).none { i -> (i % 4 < 3 && cells[i] == cells[i + 1]) || (i < 12 && cells[i] == cells[i + 4]) }

    /** 움직일 수 없는 방향이면 null. 한 번 합쳐진 타일은 같은 턴에 다시 합쳐지지 않는다. */
    fun move(dir: Dir2048, rnd: Random): Turn2048? {
        val next = IntArray(16)
        val slides = ArrayList<Slide>(16)
        val merged = ArrayList<Int>(8)
        var gained = 0
        for (line in LINES.getValue(dir)) {
            var filled = 0
            var mergeable = false
            for (src in line) {
                val v = cells[src]
                if (v == 0) continue
                if (mergeable && next[line[filled - 1]] == v) {
                    next[line[filled - 1]] = v * 2
                    gained += v * 2
                    slides += Slide(v, src, line[filled - 1])
                    merged += line[filled - 1]
                    mergeable = false
                } else {
                    next[line[filled]] = v
                    slides += Slide(v, src, line[filled])
                    filled++
                    mergeable = true
                }
            }
        }
        if (next.toList() == cells) return null
        val spawn = spawnInto(next, rnd)
        val total = score + gained
        return Turn2048(Game2048(next.toList(), total, maxOf(best, total)), slides, spawn, merged)
    }

    /** [before] 로 한 수 되돌린다. 이미 달성한 최고점은 그대로 둔다. */
    fun undoTo(before: Game2048): Game2048 = before.copy(best = maxOf(best, before.best))

    fun encode(): String = (listOf(score, best) + cells).joinToString(",")

    companion object {
        private val LINES: Map<Dir2048, List<List<Int>>> = run {
            val rows = (0 until 4).map { r -> (0 until 4).map { c -> r * 4 + c } }
            val cols = (0 until 4).map { c -> (0 until 4).map { r -> r * 4 + c } }
            mapOf(
                Dir2048.LEFT to rows,
                Dir2048.RIGHT to rows.map { it.reversed() },
                Dir2048.UP to cols,
                Dir2048.DOWN to cols.map { it.reversed() },
            )
        }

        fun new(rnd: Random, best: Int = 0): Game2048 {
            val cells = IntArray(16)
            repeat(2) { spawnInto(cells, rnd) }
            return Game2048(cells.toList(), 0, best)
        }

        fun decode(s: String): Game2048? {
            val n = s.split(",").map { it.toIntOrNull() ?: return null }
            if (n.size != 18 || n[0] < 0 || n[1] < 0) return null
            val cells = n.drop(2)
            if (cells.any { it < 0 || it == 1 || it and (it - 1) != 0 }) return null
            return Game2048(cells, n[0], n[1])
        }

        private fun spawnInto(cells: IntArray, rnd: Random): Int {
            val empty = cells.indices.filter { cells[it] == 0 }
            val at = empty[rnd.nextInt(empty.size)]
            cells[at] = if (rnd.nextInt(10) == 0) 4 else 2
            return at
        }
    }
}
