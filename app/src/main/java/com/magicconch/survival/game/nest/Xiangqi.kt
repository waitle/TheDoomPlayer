package com.magicconch.survival.game.nest

import com.magicconch.survival.game.GameEngine
import com.magicconch.survival.game.net.NestBot
import com.magicconch.survival.game.net.Outcome
import kotlin.random.Random

/**
 * 중국 장기(샹치). 9×10 점에서 두고, 궁·사·상·마·차·포·병의 이동과 장군(자기 궁이 공격받는 수 금지),
 * 두 궁이 마주 보는 수 금지, 둘 곳이 없으면 패배를 따른다. 같은 국면 3회 또는 궁만 남으면 무승부. 수는 2바이트 [from, to] (행*9+열).
 * 0번 자리(붉은 쪽)가 아래에서 위로 둔다. 기물: 1 궁 2 사 3 상 4 마 5 차 6 포 7 병 (붉음 +, 검정 -).
 */
class XqState(
    val cells: IntArray, val turn: Int, val ply: Int = 0, val result: Int = Board.ONGOING, val last: Int = -1,
    val lastFrom: Int = -1, val hist: XqHist? = null,
)

/** 마지막으로 기물을 잡은 뒤의 지나온 국면(잡히면 같은 국면이 다시 올 수 없어 끊는다). */
class XqHist(val cells: IntArray, val turn: Int, val prev: XqHist?)

object Xiangqi : NestGame<XqState> {
    override val id = 6
    override val version = 2
    override val minPlayers = 2
    override val maxPlayers = 2
    private const val C = 9
    private const val R = 10
    private const val MAX_PLY = 300
    private val VALUE = intArrayOf(0, 0, 20, 20, 40, 90, 45, 10)
    private val ORTHO = listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)
    private val DIAG = listOf(-1 to -1, -1 to 1, 1 to -1, 1 to 1)
    private val ELEPHANT = listOf(-2 to -2, -2 to 2, 2 to -2, 2 to 2)
    private val HORSE = listOf(-2 to -1, -2 to 1, 2 to -1, 2 to 1, -1 to -2, 1 to -2, -1 to 2, 1 to 2)
    private val ORTHO_R = IntArray(4) { ORTHO[it].first }
    private val ORTHO_C = IntArray(4) { ORTHO[it].second }
    private val HORSE_R = IntArray(8) { HORSE[it].first }
    private val HORSE_C = IntArray(8) { HORSE[it].second }

    override fun initial(seed: Int, players: Int): XqState {
        val b = IntArray(90)
        val back = intArrayOf(5, 4, 3, 2, 1, 2, 3, 4, 5)
        for (c in 0 until C) { b[c] = -back[c]; b[9 * C + c] = back[c] }
        b[2 * C + 1] = -6; b[2 * C + 7] = -6; b[7 * C + 1] = 6; b[7 * C + 7] = 6
        for (c in 0 until C step 2) { b[3 * C + c] = -7; b[6 * C + c] = 7 }
        return XqState(b, 0)
    }

    override fun turn(s: XqState) = if (s.result == Board.ONGOING) s.turn else -1
    override fun outcome(s: XqState) = if (s.result == Board.ONGOING) null else Outcome(s.result)

    private fun sideOf(v: Int) = if (v > 0) 0 else 1
    private fun inPalace(side: Int, r: Int, c: Int) = c in 3..5 && (if (side == 0) r in 7..9 else r in 0..2)

    /**
     * 규칙상 갈 수 있는 곳(자기 궁이 위험한지는 따로 거른다). 반환은 [from, to] 쌍.
     * [only] 를 주면 그 칸의 기물이 갈 곳만 만든다(받은 수 하나를 확인할 때 판 전체를 훑지 않는다).
     */
    private fun pseudo(b: IntArray, side: Int, only: Int = -1): List<IntArray> {
        val out = ArrayList<IntArray>(48)
        fun add(f: Int, r: Int, c: Int) {
            if (r !in 0 until R || c !in 0 until C) return
            val t = r * C + c
            if (b[t] != 0 && sideOf(b[t]) == side) return
            out += intArrayOf(f, t)
        }
        for (f in (if (only in 0 until 90) only..only else 0 until 90)) {
            val v = b[f]
            if (v == 0 || sideOf(v) != side) continue
            val r = f / C
            val c = f % C
            when (Math.abs(v)) {
                1 -> for ((dr, dc) in ORTHO) if (inPalace(side, r + dr, c + dc)) add(f, r + dr, c + dc)
                2 -> for ((dr, dc) in DIAG) if (inPalace(side, r + dr, c + dc)) add(f, r + dr, c + dc)
                3 -> for ((dr, dc) in ELEPHANT) {
                    val nr = r + dr
                    val nc = c + dc
                    val ownHalf = if (side == 0) nr >= 5 else nr <= 4
                    if (nr in 0 until R && nc in 0 until C && ownHalf && b[(r + dr / 2) * C + c + dc / 2] == 0) add(f, nr, nc)
                }
                4 -> for ((dr, dc) in HORSE) {
                    val lr = r + if (Math.abs(dr) == 2) dr / 2 else 0
                    val lc = c + if (Math.abs(dc) == 2) dc / 2 else 0
                    if (r + dr in 0 until R && c + dc in 0 until C && b[lr * C + lc] == 0) add(f, r + dr, c + dc)
                }
                5, 6 -> for ((dr, dc) in ORTHO) {
                    var nr = r + dr
                    var nc = c + dc
                    var screen = false
                    val cannon = Math.abs(v) == 6
                    while (nr in 0 until R && nc in 0 until C) {
                        val t = b[nr * C + nc]
                        if (!cannon) {
                            add(f, nr, nc)
                            if (t != 0) break
                        } else if (!screen) {
                            if (t == 0) add(f, nr, nc) else screen = true
                        } else if (t != 0) {
                            if (sideOf(t) != side) out += intArrayOf(f, nr * C + nc)
                            break
                        }
                        nr += dr; nc += dc
                    }
                }
                7 -> {
                    val fwd = if (side == 0) -1 else 1
                    add(f, r + fwd, c)
                    val crossed = if (side == 0) r <= 4 else r >= 5
                    if (crossed) { add(f, r, c - 1); add(f, r, c + 1) }
                }
            }
        }
        return out
    }

    private fun generalSq(b: IntArray, side: Int): Int = b.indexOf(if (side == 0) 1 else -1)

    private fun inCheck(b: IntArray, side: Int): Boolean {
        val g = generalSq(b, side)
        if (g < 0) return true
        val og = generalSq(b, 1 - side)
        if (og >= 0 && og % C == g % C) { // 두 궁이 같은 줄에서 마주 봄
            val lo = minOf(g, og) / C
            val hi = maxOf(g, og) / C
            if ((lo + 1 until hi).all { b[it * C + g % C] == 0 }) return true
        }
        return attacked(b, g, 1 - side)
    }

    /**
     * 궁이 있는 [g] 를 [by] 쪽 기물이 잡을 수 있는지. 상대의 모든 수를 만들어 보지 않고 궁에서 거꾸로 훑는다.
     * 궁을 잡을 수 있는 기물은 차·포·마·병뿐이다(사·상·궁은 상대 궁성에 들어오지 못한다).
     * 탐색이 국면마다 수십 번 부르므로 여기서 배열을 만들지 않는다.
     */
    private fun attacked(b: IntArray, g: Int, by: Int): Boolean {
        val sign = if (by == 0) 1 else -1
        val gr = g / C
        val gc = g % C
        // 차: 줄에서 처음 만나는 기물. 포: 기물 하나를 넘어 처음 만나는 기물.
        for (d in 0 until 4) {
            val dr = ORTHO_R[d]
            val dc = ORTHO_C[d]
            var r = gr + dr
            var c = gc + dc
            var seen = 0
            while (r in 0 until R && c in 0 until C) {
                val v = b[r * C + c]
                if (v != 0) {
                    if (seen == 0 && v == sign * 5) return true
                    if (seen == 1 && v == sign * 6) return true
                    if (++seen == 2) break
                }
                r += dr; c += dc
            }
        }
        // 마: 궁에서 거꾸로 본 자리에 있고, 마 옆의 다리 칸이 비어 있어야 한다.
        for (d in 0 until 8) {
            val dr = HORSE_R[d]
            val dc = HORSE_C[d]
            val hr = gr - dr
            val hc = gc - dc
            if (hr !in 0 until R || hc !in 0 until C || b[hr * C + hc] != sign * 4) continue
            val lr = hr + if (dr == 2 || dr == -2) dr / 2 else 0
            val lc = hc + if (dc == 2 || dc == -2) dc / 2 else 0
            if (b[lr * C + lc] == 0) return true
        }
        // 병: 앞으로 한 칸, 강을 건넌 뒤에는 옆으로도 한 칸.
        val fwd = if (by == 0) -1 else 1
        val pr = gr - fwd
        if (pr in 0 until R && b[pr * C + gc] == sign * 7) return true
        if (if (by == 0) gr <= 4 else gr >= 5) {
            if (gc > 0 && b[g - 1] == sign * 7) return true
            if (gc < C - 1 && b[g + 1] == sign * 7) return true
        }
        return false
    }

    /** [b] 에서 [f]→[t] 를 두어 보고 자기 궁이 안전한지 본 뒤 되돌린다. [b] 는 호출한 쪽만 쓰는 사본이어야 한다. */
    private fun safeOn(b: IntArray, side: Int, f: Int, t: Int): Boolean {
        val moved = b[f]
        val taken = b[t]
        b[t] = moved; b[f] = 0
        val ok = !inCheck(b, side)
        b[f] = moved; b[t] = taken
        return ok
    }

    private fun safe(b: IntArray, side: Int, f: Int, t: Int): Boolean = safeOn(b.copyOf(), side, f, t)

    // 국면의 배열은 화면도 함께 읽으므로 건드리지 않고, 사본 하나에서 모든 수를 두었다 되돌린다.
    private fun legalMoves(s: XqState): List<IntArray> {
        val scratch = s.cells.copyOf()
        return pseudo(s.cells, s.turn).filter { safeOn(scratch, s.turn, it[0], it[1]) }
    }

    private fun hasLegal(s: XqState): Boolean {
        val scratch = s.cells.copyOf()
        return pseudo(s.cells, s.turn).any { safeOn(scratch, s.turn, it[0], it[1]) }
    }

    /** [b] 가 [turn] 차례로 이전에 두 번 나왔으면 이번이 세 번째다. */
    private fun repeated(b: IntArray, turn: Int, hist: XqHist?): Boolean {
        var seen = 0
        var h = hist
        while (h != null) {
            if (h.turn == turn && h.cells.contentEquals(b)) seen++
            h = h.prev
        }
        return seen >= 2
    }

    internal fun checked(s: XqState): Boolean = s.result == Board.ONGOING && inCheck(s.cells, s.turn)

    override fun legal(s: XqState) = if (s.result != Board.ONGOING) emptyList() else legalMoves(s).map { cellMove(it[0], it[1]) }

    override fun apply(s: XqState, seat: Int, move: ByteArray): XqState? {
        if (s.result != Board.ONGOING || seat != s.turn || move.size != 2) return null
        val f = move[0].toInt()
        val t = move[1].toInt()
        if (pseudo(s.cells, seat, f).none { it[0] == f && it[1] == t } || !safe(s.cells, seat, f, t)) return null
        val b = s.cells.copyOf()
        val hist = if (b[t] != 0) null else XqHist(s.cells, s.turn, s.hist)
        b[t] = b[f]; b[f] = 0
        val next = XqState(b, 1 - seat, s.ply + 1, Board.ONGOING, t, f, hist)
        val result = when {
            !hasLegal(next) -> seat
            b.count { it != 0 } == 2 || repeated(b, 1 - seat, hist) || s.ply + 1 >= MAX_PLY -> Board.DRAW
            else -> Board.ONGOING
        }
        return XqState(b, 1 - seat, s.ply + 1, result, t, f, hist)
    }

    override fun evaluate(s: XqState, seat: Int): Int {
        if (s.result != Board.ONGOING) return when (s.result) { seat -> 100_000; Board.DRAW -> 0; else -> -100_000 }
        var sc = 0
        for (i in 0 until 90) {
            val v = s.cells[i]
            if (v == 0) continue
            val a = Math.abs(v)
            var w = VALUE[a]
            if (a == 7) { val r = i / C; if (if (sideOf(v) == 0) r <= 4 else r >= 5) w += 10 }
            if (a == 4 || a == 5) w += 3 - Math.abs(i % C - 4) / 2
            sc += if (sideOf(v) == seat) w else -w
        }
        return sc
    }

    /** 탐색은 네이티브 모듈이 한다. 모듈을 올리지 못하면 같은 수를 고르는 Kotlin 탐색([NestBot])으로 둔다. */
    override fun bot(s: XqState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? =
        nativeBot(s, seat, rng, depth, nodes) ?: NestBot.choose(this, s, seat, depth, nodes, rng)

    internal fun nativeBot(s: XqState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? {
        if (!GameEngine.available || s.result != Board.ONGOING || seat != s.turn) return null
        var count = 0
        var h = s.hist
        while (h != null) { count++; h = h.prev }
        val hist = IntArray(count * 91)
        var at = 0
        h = s.hist
        while (h != null) {
            h.cells.copyInto(hist, at)
            hist[at + 90] = h.turn
            at += 91
            h = h.prev
        }
        val best = GameEngine.xiangqiSearch(s.cells, s.turn, s.ply, hist, depth, nodes) ?: return null
        if (best.isEmpty()) return null
        val pick = rng.nextInt(best.size / 2) * 2
        return byteArrayOf(best[pick], best[pick + 1])
    }

    private val GLYPH_RED =charArrayOf(' ', '帥', '仕', '相', '傌', '俥', '炮', '兵')
    private val GLYPH_BLACK = charArrayOf(' ', '將', '士', '象', '馬', '車', '砲', '卒')

    override fun ui(s: XqState, viewer: Int, sel: Long, players: Int): Ui {
        val can = s.result == Board.ONGOING && s.turn == viewer
        val moves = if (can) legalMoves(s) else emptyList()
        val picked = if (sel != 0L) java.lang.Long.numberOfTrailingZeros(sel) else -1
        val movable = moves.map { it[0] }.toSet()
        val cells = (0 until 90).map { i ->
            val v = s.cells[i]
            val target = picked >= 0 && moves.any { it[0] == picked && it[1] == i }
            UCell(
                if (v == 0) (if (target) "·" else "") else (if (v > 0) GLYPH_RED[v] else GLYPH_BLACK[-v]).toString(),
                if (target) Tone.HI else if (v > 0) Tone.P0 else Tone.NORMAL,
                if (i == picked) Bg.HI else if ((i / C + i % C) % 2 == 0) Bg.GREEN else Bg.NONE,
                move = if (target) cellMove(picked, i) else null,
                one = if (!target && i in movable) i else -1, fresh = i == s.last,
            )
        }
        return Ui(turnLabel(Board(IntArray(0), s.turn, s.result), viewer), listOf(Section(null, C, cells)))
    }
}
