package com.magicconch.survival.game

import kotlin.random.Random

enum class MinesStatus { PLAYING, WON, LOST }

/** 지뢰찾기. 첫 칸과 그 주변에는 지뢰를 두지 않도록 첫 탭 때 지뢰를 놓는다([mines] 는 그 전까지 null). */
class Minesweeper(
    val w: Int,
    val h: Int,
    val total: Int,
    val mines: BooleanArray?,
    val opened: BooleanArray,
    val flags: BooleanArray,
    val status: MinesStatus = MinesStatus.PLAYING,
    val hit: Int = -1,
) {
    val flagsLeft: Int get() = total - flags.count { it }

    /** [LEVELS] 의 번호. 표에 없는 크기면 -1. */
    val level: Int get() = LEVELS.indexOf(Triple(w, h, total))

    fun number(i: Int): Int {
        val m = mines ?: return 0
        var n = 0
        forEachNeighbor(i) { if (m[it]) n++ }
        return n
    }

    fun toggleFlag(i: Int): Minesweeper {
        if (status != MinesStatus.PLAYING || opened[i]) return this
        return copy(flags = flags.copyOf().also { it[i] = !it[i] })
    }

    /** 칸을 연다. 이미 열린 숫자 칸이고 주변 깃발 수가 맞으면 나머지 주변 칸을 한꺼번에 연다. */
    fun open(i: Int, rnd: Random): Minesweeper {
        if (status != MinesStatus.PLAYING || flags[i]) return this
        val m = mines ?: placeMines(i, rnd)
        val board = if (mines == null) copy(mines = m) else this
        if (!opened[i]) return board.reveal(listOf(i), m)
        val around = ArrayList<Int>(8)
        var flagged = 0
        forEachNeighbor(i) { if (flags[it]) flagged++ else if (!opened[it]) around += it }
        return if (around.isNotEmpty() && flagged == number(i)) board.reveal(around, m) else this
    }

    private fun reveal(starts: List<Int>, m: BooleanArray): Minesweeper {
        val open = opened.copyOf()
        val stack = ArrayDeque(starts)
        var boom = -1
        while (stack.isNotEmpty()) {
            val c = stack.removeLast()
            if (open[c] || flags[c]) continue
            open[c] = true
            if (m[c]) {
                boom = c
                continue
            }
            var near = 0
            forEachNeighbor(c) { if (m[it]) near++ }
            if (near == 0) forEachNeighbor(c) { if (!open[it]) stack.addLast(it) }
        }
        val status = when {
            boom >= 0 -> MinesStatus.LOST
            open.count { it } == w * h - total -> MinesStatus.WON
            else -> MinesStatus.PLAYING
        }
        return copy(opened = open, flags = if (status == MinesStatus.WON) m.copyOf() else flags, status = status, hit = boom)
    }

    private fun placeMines(safe: Int, rnd: Random): BooleanArray {
        val keepClear = HashSet<Int>().apply {
            add(safe)
            forEachNeighbor(safe) { add(it) }
        }
        val m = BooleanArray(w * h)
        (0 until w * h).filter { it !in keepClear }.shuffled(rnd).take(total).forEach { m[it] = true }
        return m
    }

    private inline fun forEachNeighbor(i: Int, action: (Int) -> Unit) {
        val x = i % w
        val y = i / w
        for (dy in -1..1) for (dx in -1..1) {
            val nx = x + dx
            val ny = y + dy
            if ((dx != 0 || dy != 0) && nx in 0 until w && ny in 0 until h) action(ny * w + nx)
        }
    }

    private fun copy(
        mines: BooleanArray? = this.mines,
        opened: BooleanArray = this.opened,
        flags: BooleanArray = this.flags,
        status: MinesStatus = this.status,
        hit: Int = this.hit,
    ) = Minesweeper(w, h, total, mines, opened, flags, status, hit)

    fun encode(): String = "$w,$h,$total,${status.ordinal},$hit;${mines?.bits() ?: "-"};${opened.bits()};${flags.bits()}"

    companion object {
        /** 쉬움·보통·어려움의 (가로, 세로, 지뢰). */
        val LEVELS = listOf(Triple(9, 9, 10), Triple(11, 14, 24), Triple(13, 18, 45))

        fun new(level: Int): Minesweeper {
            val (w, h, total) = LEVELS[level.coerceIn(LEVELS.indices)]
            return Minesweeper(w, h, total, null, BooleanArray(w * h), BooleanArray(w * h))
        }

        fun decode(s: String): Minesweeper? {
            val parts = s.split(";")
            if (parts.size != 4) return null
            val head = parts[0].split(",").map { it.toIntOrNull() ?: return null }
            if (head.size != 5) return null
            val (w, h, total) = head
            if (w !in 5..40 || h !in 5..40 || total !in 1..(w * h - 9)) return null
            val size = w * h
            val mines = if (parts[1] == "-") null else parts[1].toBits(size) ?: return null
            if (mines != null && mines.count { it } != total) return null
            val opened = parts[2].toBits(size) ?: return null
            val flags = parts[3].toBits(size) ?: return null
            val status = MinesStatus.entries.getOrNull(head[3]) ?: return null
            if (mines == null && (status != MinesStatus.PLAYING || opened.any { it })) return null
            if (mines != null && status == MinesStatus.PLAYING && mines.indices.any { mines[it] && opened[it] }) return null
            return Minesweeper(w, h, total, mines, opened, flags, status, head[4].takeIf { it in 0 until size } ?: -1)
        }
    }
}

internal fun BooleanArray.bits(): String = buildString(size) { this@bits.forEach { append(if (it) '1' else '0') } }

internal fun String.toBits(size: Int): BooleanArray? {
    if (length != size || any { it != '0' && it != '1' }) return null
    return BooleanArray(size) { this[it] == '1' }
}
