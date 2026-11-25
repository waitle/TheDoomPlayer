package com.magicconch.survival.game.nest

import com.magicconch.survival.R
import com.magicconch.survival.game.Sudoku
import com.magicconch.survival.game.net.NestRules
import com.magicconch.survival.game.net.Outcome
import kotlin.random.Random

/**
 * 파티·숫자 게임 묶음. GameNest(Apache-2.0)의 같은 이름 게임을 규칙만 옮겼다.
 * 경주형(동시에 두는) 게임은 자리마다 따로 판을 갖고, 무작위는 시드와 자리·번호로 정해 어느 기기에서나 같다.
 */
internal fun raceResult(won: Int, dead: Int, n: Int): Int =
    if (won >= 0) won else if (dead == (1 shl n) - 1) Board.DRAW else Board.ONGOING

/** 최고값이 한 자리뿐이면 그 자리, 아니면 무승부. */
internal fun topOrDraw(score: IntArray): Int {
    val top = score.max()
    return score.indices.singleOrNull { score[it] == top } ?: Board.DRAW
}

// ───────────── 숫자 폭탄 ─────────────

/** 1~100 중 숨은 폭탄 숫자를 피해 부르는 게임. 부른 수가 작으면 아래가, 크면 위가 잘려 범위가 좁아진다. 폭탄을 부르면 탈락. */
class NbState(
    val bomb: Int, val lo: Int, val hi: Int, val turn: Int, val alive: Int, val round: Int,
    val seed: Int, val n: Int, val result: Int = Board.ONGOING, val last: Int = -1, val boomSeat: Int = -1,
)

object NumberBomb : NestGame<NbState> {
    override val id = 10
    override val version = 1
    override val minPlayers = 2
    override val maxPlayers = 6

    private fun bombOf(seed: Int, round: Int) = 1 + pick(100, seed, round, 7)
    private fun nextAlive(alive: Int, from: Int, n: Int): Int {
        for (i in 1..n) { val k = (from + i) % n; if (alive and (1 shl k) != 0) return k }
        return from
    }

    override fun initial(seed: Int, players: Int) = NbState(bombOf(seed, 0), 0, 101, 0, (1 shl players) - 1, 0, seed, players)
    override fun turn(s: NbState) = if (s.result == Board.ONGOING) s.turn else -1
    override fun outcome(s: NbState) = if (s.result == Board.ONGOING) null else Outcome(s.result)
    override fun legal(s: NbState) =
        if (s.result != Board.ONGOING) emptyList() else (s.lo + 1 until s.hi).map { cellMove(it) }

    override fun apply(s: NbState, seat: Int, move: ByteArray): NbState? {
        if (s.result != Board.ONGOING || seat != s.turn || move.size != 1) return null
        val g = move[0].toInt()
        if (g <= s.lo || g >= s.hi) return null
        if (g != s.bomb) {
            return NbState(s.bomb, if (g < s.bomb) g else s.lo, if (g > s.bomb) g else s.hi, nextAlive(s.alive, seat, s.n), s.alive, s.round, s.seed, s.n, Board.ONGOING, g)
        }
        val alive = s.alive and (1 shl seat).inv()
        if (Integer.bitCount(alive) == 1) return NbState(s.bomb, s.lo, s.hi, seat, alive, s.round, s.seed, s.n, Integer.numberOfTrailingZeros(alive), g, seat)
        return NbState(bombOf(s.seed, s.round + 1), 0, 101, nextAlive(alive, seat, s.n), alive, s.round + 1, s.seed, s.n, Board.ONGOING, g, seat)
    }

    override fun ui(s: NbState, viewer: Int, sel: Long, players: Int): Ui {
        val can = s.result == Board.ONGOING && s.turn == viewer
        val cells = (1..100).map { g ->
            val inside = g > s.lo && g < s.hi
            UCell("$g", if (!inside) Tone.DIM else Tone.NORMAL, if (inside) Bg.HI else Bg.NONE,
                move = if (can && inside) cellMove(g) else null, fresh = g == s.last)
        }
        val out = (0 until s.n).filter { s.alive and (1 shl it) == 0 }.map { txt("P${it + 1} ✕", Tone.DIM) }
        val secs = arrayListOf(Section(Lbl(Msg.ROUND, s.round + 1), 10, cells))
        if (out.isNotEmpty()) secs += Section(null, 0, out)
        return Ui(status(outcome(s), turn(s), viewer), secs)
    }
}

// ───────────── 24 점 ─────────────

/** 네 숫자를 +,×,−,÷ 로 한 쌍씩 합쳐 24 를 먼저 만든 사람이 이긴다. 각자 따로 풀고(동시), 수 = [i, 연산, j], [255] 처음으로, [254] 한 수 되돌리기. */
class TfState(
    val puzzle: IntArray, val hand: Array<IntArray>, val total: Int, val n: Int, val result: Int = Board.ONGOING,
    val hist: Array<List<IntArray>> = Array(hand.size) { emptyList() },
)

object TwentyFour : NestGame<TfState> {
    override val id = 11
    override val version = 2
    override val minPlayers = 2
    override val maxPlayers = 6
    override val simultaneous = true
    override val hidden = true
    override val botPace = 1400L
    /** 한 사람당 수 상한. 전체 상한은 인원수를 곱한다. */
    private const val MAX_MOVES = 600
    private const val RESET = 255
    private const val UNDO = 254

    private fun gcd(a: Int, b: Int): Int = if (b == 0) Math.abs(a) else gcd(b, a % b)
    private fun frac(n: Int, d: Int): IntArray? {
        if (d == 0) return null
        val g = gcd(n, d).coerceAtLeast(1)
        val sign = if (d < 0) -1 else 1
        return intArrayOf(sign * n / g, sign * d / g)
    }

    private fun comb(an: Int, ad: Int, bn: Int, bd: Int, op: Int): IntArray? = when (op) {
        0 -> frac(an * bd + bn * ad, ad * bd)
        1 -> frac(an * bn, ad * bd)
        2 -> frac(an * bd - bn * ad, ad * bd)
        3 -> frac(bn * ad - an * bd, ad * bd)
        4 -> if (bn == 0) null else frac(an * bd, ad * bn)
        5 -> if (an == 0) null else frac(bn * ad, bd * an)
        else -> null
    }

    private fun reduce(h: IntArray, i: Int, j: Int, op: Int): IntArray? {
        val k = h.size / 2
        val r = comb(h[2 * i], h[2 * i + 1], h[2 * j], h[2 * j + 1], op) ?: return null
        val out = IntArray(2 * (k - 1))
        var p = 0
        for (x in 0 until k) if (x != i && x != j) { out[p++] = h[2 * x]; out[p++] = h[2 * x + 1] }
        out[p++] = r[0]; out[p] = r[1]
        return out
    }

    private fun solvable(h: IntArray): Boolean {
        val k = h.size / 2
        if (k == 1) return h[0] == 24 && h[1] == 1
        for (i in 0 until k) for (j in i + 1 until k) for (op in 0..5) {
            val nh = reduce(h, i, j, op) ?: continue
            if (solvable(nh)) return true
        }
        return false
    }

    private fun findExpr(h: IntArray, ex: List<String>): String? {
        val k = h.size / 2
        if (k == 1) return if (h[0] == 24 && h[1] == 1) ex[0] else null
        for (i in 0 until k) for (j in i + 1 until k) for (op in 0..5) {
            val nh = reduce(h, i, j, op) ?: continue
            val a = ex[i]; val b = ex[j]
            val joined = when (op) { 0 -> "($a+$b)"; 1 -> "($a×$b)"; 2 -> "($a−$b)"; 3 -> "($b−$a)"; 4 -> "($a÷$b)"; else -> "($b÷$a)" }
            findExpr(nh, ex.filterIndexed { x, _ -> x != i && x != j } + joined)?.let { return it }
        }
        return null
    }

    /** 문제의 풀이 하나를 식으로 돌려준다. 판이 끝난 뒤 화면에서만 쓴다. */
    internal fun solution(s: TfState): String? =
        findExpr(s.puzzle, List(s.puzzle.size / 2) { show(s.puzzle[2 * it], s.puzzle[2 * it + 1]) })?.removeSurrounding("(", ")")

    private fun puzzleOf(seed: Int): IntArray {
        var k = 0
        while (true) {
            val nums = IntArray(4) { 1 + pick(13, seed, k, it) }
            val h = IntArray(8) { if (it % 2 == 0) nums[it / 2] else 1 }
            if (solvable(h)) return h
            k++
        }
    }

    override fun initial(seed: Int, players: Int): TfState {
        val p = puzzleOf(seed)
        return TfState(p, Array(players) { p }, 0, players)
    }

    override fun turn(s: TfState) = if (s.result == Board.ONGOING) NestRules.ANY else -1
    override fun outcome(s: TfState) = if (s.result == Board.ONGOING) null else Outcome(s.result)
    override fun legal(s: TfState): List<ByteArray> = emptyList()

    override fun legalFor(s: TfState, seat: Int): List<ByteArray> {
        if (s.result != Board.ONGOING || seat !in 0 until s.n) return emptyList()
        val h = s.hand[seat]
        val k = h.size / 2
        val out = ArrayList<ByteArray>()
        for (i in 0 until k) for (j in i + 1 until k) for (op in 0..5) if (comb(h[2 * i], h[2 * i + 1], h[2 * j], h[2 * j + 1], op) != null) out += cellMove(i, op, j)
        if (k < 4) out += cellMove(RESET)
        if (s.hist[seat].isNotEmpty()) out += cellMove(UNDO)
        return out
    }

    override fun apply(s: TfState, seat: Int, move: ByteArray): TfState? {
        if (s.result != Board.ONGOING || seat !in 0 until s.n) return null
        val h = s.hand[seat]
        val k = h.size / 2
        val past = s.hist[seat]
        val nh: IntArray
        val nextPast: List<IntArray>
        if (move.size == 1) {
            when (move[0].toInt() and 0xFF) {
                RESET -> { if (k >= 4) return null; nh = s.puzzle; nextPast = emptyList() }
                UNDO -> { if (past.isEmpty()) return null; nh = past.last(); nextPast = past.dropLast(1) }
                else -> return null
            }
        } else {
            if (move.size != 3) return null
            val i = move[0].toInt(); val op = move[1].toInt(); val j = move[2].toInt()
            if (i < 0 || j >= k || i >= j || op !in 0..5) return null
            nh = reduce(h, i, j, op) ?: return null
            nextPast = past + h
        }
        val total = s.total + 1
        val result = when {
            nh.size == 2 && nh[0] == 24 && nh[1] == 1 -> seat
            total >= MAX_MOVES * s.n -> Board.DRAW
            else -> Board.ONGOING
        }
        return TfState(s.puzzle, s.hand.with(seat, nh), total, s.n, result, s.hist.with(seat, nextPast))
    }

    /** 풀이로 이어지는 수를 일부 확률로만 고른다. 막힌 손은 처음으로 되돌린다. */
    override fun bot(s: TfState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? {
        val all = legalFor(s, seat)
        if (all.isEmpty()) return null
        val h = s.hand[seat]
        val k = h.size / 2
        val steps = all.filter { it.size == 3 && reduce(h, it[0].toInt(), it[2].toInt(), it[1].toInt())?.let { r -> solvable(r) } == true }
        if (steps.isEmpty()) return if (k < 4) cellMove(RESET) else all[rng.nextInt(all.size)]
        val pool = if (rng.nextInt(100) < (if (k == 2) 90 else 40)) steps else all.filter { it.size == 3 }
        return pool[rng.nextInt(pool.size)]
    }

    private fun show(n: Int, d: Int) = if (d == 1) "$n" else "$n/$d"

    override fun ui(s: TfState, viewer: Int, sel: Long, players: Int): Ui {
        val me = viewer.coerceIn(0, s.n - 1)
        val h = s.hand[me]
        val k = h.size / 2
        val live = s.result == Board.ONGOING
        val nums = (0 until k).map { UCell(show(h[2 * it], h[2 * it + 1]), Tone.HI, Bg.DARK, tog = if (live) it else -1) }
        val chosen = (0 until k).filter { sel and (1L shl it) != 0L }
        val ops = listOf("a+b", "a×b", "a−b", "b−a", "a÷b", "b÷a")
        val opCells = ops.mapIndexed { op, t ->
            UCell(t, Tone.NORMAL, Bg.NONE, move = if (live && chosen.size == 2) cellMove(chosen[0], op, chosen[1]) else null)
        } + UCell("↺", Tone.WARN, Bg.NONE, move = if (live && k < 4) cellMove(RESET) else null) +
            UCell("↶", Tone.WARN, Bg.NONE, move = if (live && s.hist[me].isNotEmpty()) cellMove(UNDO) else null)
        val st = if (s.result == Board.ONGOING) Lbl(Msg.TEXT, s = "🎯 24") else status(outcome(s), -1, viewer)
        return Ui(st, listOf(Section(Lbl(Msg.TEXT, s = "24"), 4, nums), Section(null, 0, opCells)))
    }
}

// ───────────── 타일 줄이기 ─────────────

/** 여덟 더미에서 맨 위 타일을 칸 일곱 개짜리 트레이로 옮겨, 같은 그림 셋이 모이면 지운다. 트레이가 차면 탈락, 먼저 모두 지운 사람이 승리. */
class StState(
    val layout: IntArray, val taken: Array<IntArray>, val tray: Array<IntArray>, val cleared: IntArray,
    val dead: Int, val n: Int, val result: Int = Board.ONGOING,
)

object TileSheep : NestGame<StState> {
    override val id = 12
    override val version = 2
    override val minPlayers = 2
    override val maxPlayers = 6
    override val simultaneous = true
    override val hidden = true
    override val botPace = 1200L
    private const val STACKS = 8
    internal const val HEIGHT = 6
    internal const val TRAY = 7
    internal val ICON = arrayOf("🍎", "🍊", "🍋", "🍇", "🍓", "🍒", "🥝", "🍑")

    override fun initial(seed: Int, players: Int): StState {
        val order = shuffledIdx(STACKS * HEIGHT, seed)
        val layout = IntArray(STACKS * HEIGHT) { order[it] % STACKS }
        return StState(layout, Array(players) { IntArray(STACKS) }, Array(players) { IntArray(0) }, IntArray(players), 0, players)
    }

    override fun turn(s: StState) = if (s.result == Board.ONGOING) NestRules.ANY else -1
    override fun outcome(s: StState) = if (s.result == Board.ONGOING) null else Outcome(s.result)
    override fun legal(s: StState): List<ByteArray> = emptyList()

    private fun top(s: StState, seat: Int, stack: Int): Int {
        val t = s.taken[seat][stack]
        return if (t >= HEIGHT) -1 else s.layout[stack * HEIGHT + (HEIGHT - 1 - t)]
    }

    override fun legalFor(s: StState, seat: Int): List<ByteArray> {
        if (s.result != Board.ONGOING || seat !in 0 until s.n || s.dead and (1 shl seat) != 0) return emptyList()
        return (0 until STACKS).filter { top(s, seat, it) >= 0 }.map { cellMove(it) }
    }

    override fun apply(s: StState, seat: Int, move: ByteArray): StState? {
        if (s.result != Board.ONGOING || seat !in 0 until s.n || s.dead and (1 shl seat) != 0 || move.size != 1) return null
        val st = move[0].toInt()
        if (st !in 0 until STACKS) return null
        val type = top(s, seat, st)
        if (type < 0) return null
        var tray = s.tray[seat] + type
        var cleared = s.cleared[seat]
        if (tray.count { it == type } >= 3) { tray = tray.filter { it != type }.toIntArray(); cleared += 3 }
        var dead = s.dead
        if (tray.size >= TRAY) dead = dead or (1 shl seat)
        val left = ((1 shl s.n) - 1) and dead.inv()
        val won = if (cleared == STACKS * HEIGHT) seat else if (dead != s.dead && Integer.bitCount(left) == 1) Integer.numberOfTrailingZeros(left) else -1
        val taken = s.taken.with(seat, s.taken[seat].with(st, s.taken[seat][st] + 1))
        return StState(s.layout, taken, s.tray.with(seat, tray), s.cleared.with(seat, cleared), dead, s.n, raceResult(won, dead, s.n))
    }

    override fun bot(s: StState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? {
        val all = legalFor(s, seat)
        if (all.isEmpty()) return null
        fun held(m: ByteArray) = s.tray[seat].count { it == top(s, seat, m[0].toInt()) }
        val most = all.maxOf { held(it) }
        val pool = all.filter { held(it) == most }
        return pool[rng.nextInt(pool.size)]
    }

    override fun ui(s: StState, viewer: Int, sel: Long, players: Int): Ui {
        val me = viewer.coerceIn(0, s.n - 1)
        val alive = s.result == Board.ONGOING && s.dead and (1 shl me) == 0
        val stacks = (0 until STACKS).map { st ->
            val t = top(s, me, st)
            UCell(if (t < 0) "" else ICON[t], Tone.NORMAL, if (t < 0) Bg.NONE else Bg.DARK, move = if (alive && t >= 0) cellMove(st) else null)
        }
        val tray = (0 until TRAY).map { i -> UCell(if (i < s.tray[me].size) ICON[s.tray[me][i]] else "", Tone.NORMAL, Bg.LIGHT) }
        val secs = arrayListOf(Section(null, STACKS, stacks), Section(Lbl(Msg.TEXT, s = "🧺"), TRAY, tray))
        for (p in 0 until s.n) secs += Section(Lbl(Msg.SCORE, p, s.cleared[p]), 0, emptyList())
        val st = if (s.dead and (1 shl me) != 0 && s.result == Board.ONGOING) Lbl(Msg.LOSE) else status(outcome(s), NestRules.ANY, viewer).let { if (s.result == Board.ONGOING) Lbl(Msg.CHOOSE) else it }
        return Ui(st, secs)
    }
}

// ───────────── 지뢰 찾기 경주 ─────────────

/** 같은 지뢰판(시드)을 각자 따로 푼다. 먼저 안전한 칸을 모두 연 사람이 승리, 지뢰를 열면 탈락. 전원 탈락이면 안전한 칸을 많이 연 사람이 승리, 같으면 무승부. 수 = [칸] 열기, [칸, 1] 깃발. */
class MnState(
    val mines: BooleanArray, val shown: Array<BooleanArray>, val flag: Array<BooleanArray>,
    val dead: Int, val n: Int, val result: Int = Board.ONGOING,
)

object MineRace : NestGame<MnState> {
    override val id = 13
    override val version = 2
    override val minPlayers = 2
    override val maxPlayers = 6
    override val simultaneous = true
    override val hidden = true
    override val botPace = 1300L
    private const val W = 9
    private const val MINES = 10

    private fun neighbors(c: Int): List<Int> {
        val x = c % W; val y = c / W
        val out = ArrayList<Int>(8)
        for (dy in -1..1) for (dx in -1..1) {
            if (dx == 0 && dy == 0) continue
            val nx = x + dx; val ny = y + dy
            if (nx in 0 until W && ny in 0 until W) out += ny * W + nx
        }
        return out
    }

    private fun count(m: BooleanArray, c: Int) = neighbors(c).count { m[it] }

    private fun flood(m: BooleanArray, shown: BooleanArray, from: Int) {
        val q = ArrayDeque<Int>()
        q.add(from)
        while (q.isNotEmpty()) {
            val c = q.removeFirst()
            if (shown[c]) continue
            shown[c] = true
            if (count(m, c) == 0) neighbors(c).forEach { if (!shown[it] && !m[it]) q.add(it) }
        }
    }

    override fun initial(seed: Int, players: Int): MnState {
        val start = pick(W * W, seed, 1)
        val safe = neighbors(start).toSet() + start
        val mines = BooleanArray(W * W)
        shuffledIdx(W * W, seed).filter { it !in safe }.take(MINES).forEach { mines[it] = true }
        val base = BooleanArray(W * W).also { flood(mines, it, start) }
        return MnState(mines, Array(players) { base.copyOf() }, Array(players) { BooleanArray(W * W) }, 0, players)
    }

    override fun turn(s: MnState) = if (s.result == Board.ONGOING) NestRules.ANY else -1
    override fun outcome(s: MnState) = if (s.result == Board.ONGOING) null else Outcome(s.result)
    override fun legal(s: MnState): List<ByteArray> = emptyList()

    override fun legalFor(s: MnState, seat: Int): List<ByteArray> {
        if (s.result != Board.ONGOING || seat !in 0 until s.n || s.dead and (1 shl seat) != 0) return emptyList()
        return (0 until W * W).filter { !s.shown[seat][it] && !s.flag[seat][it] }.map { cellMove(it) }
    }

    override fun apply(s: MnState, seat: Int, move: ByteArray): MnState? {
        if (s.result != Board.ONGOING || seat !in 0 until s.n || s.dead and (1 shl seat) != 0) return null
        if (move.isEmpty() || move.size > 2) return null
        val c = move[0].toInt()
        if (c !in 0 until W * W || s.shown[seat][c]) return null
        if (move.size == 2) {
            if (move[1].toInt() != 1) return null
            val f = s.flag[seat].copyOf().also { it[c] = !it[c] }
            return MnState(s.mines, s.shown, s.flag.with(seat, f), s.dead, s.n, s.result)
        }
        if (s.flag[seat][c]) return null
        val shown = s.shown[seat].copyOf()
        var dead = s.dead
        if (s.mines[c]) { shown[c] = true; dead = dead or (1 shl seat) } else flood(s.mines, shown, c)
        val won = if ((0 until W * W).all { shown[it] || s.mines[it] }) seat else -1
        val allShown = s.shown.with(seat, shown)
        var result = raceResult(won, dead, s.n)
        if (result == Board.DRAW) result = topOrDraw(IntArray(s.n) { p -> (0 until W * W).count { allShown[p][it] && !s.mines[it] } })
        return MnState(s.mines, allShown, s.flag, dead, s.n, result)
    }

    /** 숫자와 열린 이웃만으로 확실히 안전한 칸을 먼저 연다. 없으면 지뢰로 확정되지 않은 칸 중 무작위. */
    override fun bot(s: MnState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? {
        val all = legalFor(s, seat)
        if (all.isEmpty()) return null
        val sh = s.shown[seat]
        val sure = HashSet<Int>()
        for (c in 0 until W * W) if (sh[c] && !s.mines[c]) {
            val n = count(s.mines, c)
            val hidden = neighbors(c).filter { !sh[it] }
            if (n > 0 && hidden.size == n) sure += hidden
        }
        val safe = ArrayList<Int>()
        for (c in 0 until W * W) if (sh[c] && !s.mines[c]) {
            val n = count(s.mines, c)
            val hidden = neighbors(c).filter { !sh[it] }
            if (n > 0 && hidden.count { it in sure } == n) safe += hidden.filter { it !in sure }
        }
        safe.firstOrNull { !s.flag[seat][it] }?.let { return cellMove(it) }
        val rest = all.filter { it[0].toInt() !in sure }
        val pool = if (rest.isNotEmpty()) rest else all
        return pool[rng.nextInt(pool.size)]
    }

    override fun ui(s: MnState, viewer: Int, sel: Long, players: Int): Ui {
        val me = viewer.coerceIn(0, s.n - 1)
        val alive = s.result == Board.ONGOING && s.dead and (1 shl me) == 0
        val flagMode = sel and 1L != 0L
        val over = !alive
        val cells = (0 until W * W).map { c ->
            val shown = s.shown[me][c]
            when {
                shown && s.mines[c] -> UCell("💥", Tone.BAD, Bg.NONE)
                shown -> count(s.mines, c).let { n -> UCell(if (n == 0) "" else "$n", Tone.player(n - 1), Bg.LIGHT) }
                over && s.mines[c] -> UCell("●", Tone.DIM, Bg.DARK)
                s.flag[me][c] -> UCell("⚑", Tone.BAD, Bg.DARK, move = if (alive) cellMove(c, 1) else null)
                else -> UCell("", Tone.NORMAL, Bg.DARK, move = if (alive) (if (flagMode) cellMove(c, 1) else cellMove(c)) else null)
            }
        }
        val secs = arrayListOf(Section(null, W, cells), Section(null, 0, listOf(UCell("⚑", Tone.WARN, Bg.NONE, tog = 0, wide = true))))
        val st = if (s.dead and (1 shl me) != 0 && s.result == Board.ONGOING) Lbl(Msg.LOSE) else if (s.result == Board.ONGOING) Lbl(Msg.CHOOSE) else status(outcome(s), -1, viewer)
        return Ui(st, secs)
    }
}

// ───────────── 스도쿠 경주 ─────────────

/** 같은 스도쿠(시드)를 각자 따로 채운다. 먼저 모두 맞게 채운 사람이 승리. 틀린 숫자는 받아들여지지 않는다. 수 = [칸, 숫자]. */
class SdState(val solution: IntArray, val given: BooleanArray, val cur: Array<IntArray>, val n: Int, val result: Int = Board.ONGOING)

object SudokuRace : NestGame<SdState> {
    override val id = 14
    override val version = 2
    override val minPlayers = 2
    override val maxPlayers = 6
    override val simultaneous = true
    override val hidden = true
    override val botPace = 4200L

    override fun initial(seed: Int, players: Int): SdState {
        val rng = Random(seed)
        fun mixGroups(): List<Int> = (0..2).shuffled(rng).flatMap { g -> (0..2).shuffled(rng).map { g * 3 + it } }
        val rows = mixGroups(); val cols = mixGroups(); val digits = (1..9).shuffled(rng)
        val sol = IntArray(81) { c -> digits[(3 * (rows[c / 9] % 3) + rows[c / 9] / 3 + cols[c % 9]) % 9] }
        val order = shuffledIdx(81, seed xor 0x5bd1e995)
        val given = BooleanArray(81)
        order.take(42).forEach { given[it] = true }
        // 해가 하나가 될 때까지 시드 순서대로 공개 칸을 더한다. 맞는 숫자가 오답이 되지 않게 한다.
        fun clues() = IntArray(81) { if (given[it]) sol[it] else 0 }
        var next = 42
        while (next < 81 && Sudoku.countSolutions(clues(), 2) > 1) given[order[next++]] = true
        val start = clues()
        return SdState(sol, given, Array(players) { start }, players)
    }

    override fun turn(s: SdState) = if (s.result == Board.ONGOING) NestRules.ANY else -1
    override fun outcome(s: SdState) = if (s.result == Board.ONGOING) null else Outcome(s.result)
    override fun legal(s: SdState): List<ByteArray> = emptyList()
    override fun legalFor(s: SdState, seat: Int): List<ByteArray> {
        if (s.result != Board.ONGOING || seat !in 0 until s.n) return emptyList()
        return (0 until 81).filter { s.cur[seat][it] == 0 }.map { cellMove(it, s.solution[it]) }
    }

    override fun apply(s: SdState, seat: Int, move: ByteArray): SdState? {
        if (s.result != Board.ONGOING || seat !in 0 until s.n || move.size != 2) return null
        val c = move[0].toInt(); val d = move[1].toInt()
        if (c !in 0 until 81 || d !in 1..9 || s.cur[seat][c] != 0 || s.solution[c] != d) return null
        val cur = s.cur[seat].with(c, d)
        return SdState(s.solution, s.given, s.cur.with(seat, cur), s.n, if (cur.all { it != 0 }) seat else Board.ONGOING)
    }

    override fun ui(s: SdState, viewer: Int, sel: Long, players: Int): Ui {
        val me = viewer.coerceIn(0, s.n - 1)
        val live = s.result == Board.ONGOING
        val digit = if (sel != 0L) java.lang.Long.numberOfTrailingZeros(sel) + 1 else 0
        val cells = (0 until 81).map { c ->
            val v = s.cur[me][c]
            val box = (c / 27) * 3 + (c % 9) / 3
            UCell(
                if (v == 0) "" else "$v", if (s.given[c]) Tone.NORMAL else Tone.HI, if (box % 2 == 0) Bg.DARK else Bg.LIGHT,
                move = if (live && v == 0 && digit != 0) cellMove(c, digit) else null,
            )
        }
        val pad = (1..9).map { UCell("$it", Tone.HI, Bg.NONE, one = if (live) it - 1 else -1) }
        val filled = IntArray(s.n) { p -> s.cur[p].indices.count { s.cur[p][it] != 0 && !s.given[it] } }
        val secs = arrayListOf(Section(null, 9, cells), Section(null, 0, pad))
        for (p in 0 until s.n) secs += Section(Lbl(Msg.SCORE, p, filled[p]), 0, emptyList())
        return Ui(if (live) Lbl(Msg.CHOOSE) else status(outcome(s), -1, viewer), secs)
    }
}

// ───────────── 2048 경주 ─────────────

/** 같은 시드의 새 타일 순서로 각자 2048 을 민다. 512 를 먼저 만든 사람이 승리, 모두 막히면 점수가 높은 사람, 같으면 무승부. 수 = [방향 0←1→2↑3↓]. */
class QgState(
    val board: Array<IntArray>, val score: IntArray, val count: IntArray,
    val dead: Int, val seed: Int, val n: Int, val result: Int = Board.ONGOING,
)

object Race2048 : NestGame<QgState> {
    override val id = 15
    override val version = 2
    override val minPlayers = 2
    override val maxPlayers = 6
    override val simultaneous = true
    override val hidden = true
    override val botPace = 900L
    private const val GOAL = 9 // 2^9 = 512

    private fun slide(line: IntArray): Pair<IntArray, Int> {
        val v = line.filter { it != 0 }
        val out = ArrayList<Int>(4)
        var score = 0
        var i = 0
        while (i < v.size) {
            if (i + 1 < v.size && v[i] == v[i + 1]) { out += v[i] + 1; score += 1 shl (v[i] + 1); i += 2 } else { out += v[i]; i++ }
        }
        while (out.size < 4) out += 0
        return out.toIntArray() to score
    }

    private fun shift(b: IntArray, dir: Int): Pair<IntArray, Int>? {
        val nb = IntArray(16)
        var sc = 0
        for (k in 0 until 4) {
            val idx = IntArray(4) { when (dir) { 0 -> k * 4 + it; 1 -> k * 4 + 3 - it; 2 -> it * 4 + k; else -> (3 - it) * 4 + k } }
            val (res, s) = slide(IntArray(4) { b[idx[it]] })
            for (t in 0 until 4) nb[idx[t]] = res[t]
            sc += s
        }
        return if (nb.contentEquals(b)) null else nb to sc
    }

    private fun spawn(b: IntArray, seed: Int, seat: Int, k: Int) {
        val empty = (0 until 16).filter { b[it] == 0 }
        if (empty.isEmpty()) return
        b[empty[pick(empty.size, seed, seat, k)]] = if (pick(10, seed, seat, k + 100000) == 0) 2 else 1
    }

    override fun initial(seed: Int, players: Int): QgState {
        val boards = Array(players) { seat -> IntArray(16).also { spawn(it, seed, seat, -1); spawn(it, seed, seat, -2) } }
        return QgState(boards, IntArray(players), IntArray(players), 0, seed, players)
    }

    override fun turn(s: QgState) = if (s.result == Board.ONGOING) NestRules.ANY else -1
    override fun outcome(s: QgState) = if (s.result == Board.ONGOING) null else Outcome(s.result)
    override fun legal(s: QgState): List<ByteArray> = emptyList()
    override fun legalFor(s: QgState, seat: Int): List<ByteArray> {
        if (s.result != Board.ONGOING || seat !in 0 until s.n || s.dead and (1 shl seat) != 0) return emptyList()
        return (0..3).filter { shift(s.board[seat], it) != null }.map { cellMove(it) }
    }

    override fun apply(s: QgState, seat: Int, move: ByteArray): QgState? {
        if (s.result != Board.ONGOING || seat !in 0 until s.n || s.dead and (1 shl seat) != 0 || move.size != 1) return null
        val dir = move[0].toInt()
        if (dir !in 0..3) return null
        val (nb, gain) = shift(s.board[seat], dir) ?: return null
        spawn(nb, s.seed, seat, s.count[seat])
        val score = s.score.with(seat, s.score[seat] + gain)
        var dead = s.dead
        if ((0..3).all { shift(nb, it) == null }) dead = dead or (1 shl seat)
        val won = if (nb.any { it >= GOAL }) seat else -1
        var result = raceResult(won, dead, s.n)
        if (result == Board.DRAW) result = topOrDraw(score) // 모두 막힘 → 점수 순, 같으면 무승부
        return QgState(s.board.with(seat, nb), score, s.count.with(seat, s.count[seat] + 1), dead, s.seed, s.n, result)
    }

    override fun bot(s: QgState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? {
        var best = -1
        var bestV = Int.MIN_VALUE
        for (d in 0..3) {
            val (nb, gain) = shift(s.board[seat], d) ?: continue
            // 새 타일은 보지 않고 다음 한 번의 밀기까지만 본다. 후보가 많아도 밀기 20번이다.
            val follow = (0..3).mapNotNull { e -> shift(nb, e)?.let { (b2, g2) -> g2 * 2 + b2.count { it == 0 } * 6 } }.maxOrNull() ?: -60
            val v = gain * 4 + nb.count { it == 0 } * 12 + (if (nb[0] == nb.max()) 40 else 0) + follow + rng.nextInt(8)
            if (v > bestV) { bestV = v; best = d }
        }
        return if (best < 0) null else cellMove(best)
    }

    override fun ui(s: QgState, viewer: Int, sel: Long, players: Int): Ui {
        val me = viewer.coerceIn(0, s.n - 1)
        val alive = s.result == Board.ONGOING && s.dead and (1 shl me) == 0
        val cells = (0 until 16).map { i ->
            val e = s.board[me][i]
            UCell(if (e == 0) "" else "${1 shl e}", if (e >= 7) Tone.WARN else if (e >= 4) Tone.HI else Tone.NORMAL, if (e == 0) Bg.DARK else Bg.LIGHT)
        }
        val arrows = listOf("←", "→", "↑", "↓").mapIndexed { d, t -> UCell(t, Tone.HI, Bg.NONE, move = if (alive && shift(s.board[me], d) != null) cellMove(d) else null) }
        val secs = arrayListOf(Section(null, 4, cells), Section(null, 0, arrows))
        for (p in 0 until s.n) secs += Section(Lbl(Msg.SCORE, p, s.score[p]), 0, emptyList())
        val st = if (s.dead and (1 shl me) != 0 && s.result == Board.ONGOING) Lbl(Msg.RES, a = R.string.ngx_party_blocked) else if (s.result == Board.ONGOING) Lbl(Msg.CHOOSE) else status(outcome(s), -1, viewer)
        return Ui(st, secs)
    }
}
