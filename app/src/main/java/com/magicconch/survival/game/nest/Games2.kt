package com.magicconch.survival.game.nest

import com.magicconch.survival.R
import com.magicconch.survival.game.net.NestRules
import com.magicconch.survival.game.net.Outcome
import kotlin.random.Random

/** 진행형·파티 게임 묶음. 실시간 물리 대신 한 수씩 두는 규칙으로 바꿔 BLE 의 느린 신호에서도 같은 판이 나온다. */

// ───────────── 뱀 대결 ─────────────

/** 12×12 판에서 돌아가며 한 칸씩 방향을 정해 간다. 벽·다른 뱀·내 몸에 부딪히면 탈락, 먹이를 먹으면 길어진다. 마지막 생존자(또는 600수에 가장 긴 뱀)가 승리. 수 = [방향 0↑1→2↓3←]. */
class SnState(
    val snakes: Array<IntArray>, val food: IntArray, val alive: Int, val turn: Int, val n: Int, val seed: Int,
    val count: Int, val result: Int = Board.ONGOING, val last: Int = -1, val crashed: Boolean = false,
)

object SnakeBattle : NestGame<SnState> {
    override val id = 25
    override val botPace = 500L
    override val version = 1
    override val minPlayers = 2
    override val maxPlayers = 4
    private const val W = 12
    private const val MAX = 600
    private val DX = intArrayOf(0, 1, 0, -1)
    private val DY = intArrayOf(-1, 0, 1, 0)

    private fun cell(x: Int, y: Int) = y * W + x
    private fun spawn(snakes: Array<IntArray>, food: IntArray, seed: Int, count: Int, salt: Int): Int {
        val taken = HashSet<Int>()
        snakes.forEach { s -> s.forEach { taken += it } }
        food.forEach { if (it >= 0) taken += it }
        val free = (0 until W * W).filter { it !in taken }
        return if (free.isEmpty()) -1 else free[pick(free.size, seed, count, salt)]
    }

    override fun initial(seed: Int, players: Int): SnState {
        val starts = arrayOf(intArrayOf(cell(2, 1), cell(1, 1), cell(0, 1)), intArrayOf(cell(9, 10), cell(10, 10), cell(11, 10)),
            intArrayOf(cell(2, 10), cell(1, 10), cell(0, 10)), intArrayOf(cell(9, 1), cell(10, 1), cell(11, 1)))
        val snakes = Array(players) { starts[it] }
        val food = intArrayOf(-1, -1)
        food[0] = spawn(snakes, food, seed, 0, 1)
        food[1] = spawn(snakes, food, seed, 0, 2)
        return SnState(snakes, food, (1 shl players) - 1, 0, players, seed, 0)
    }

    override fun turn(s: SnState) = if (s.result == Board.ONGOING) s.turn else -1
    override fun outcome(s: SnState) = if (s.result == Board.ONGOING) null else Outcome(s.result)
    private fun nextAlive(alive: Int, from: Int, n: Int) = nextWith({ alive and (1 shl it) != 0 }, from, n)

    override fun legal(s: SnState): List<ByteArray> {
        if (s.result != Board.ONGOING) return emptyList()
        val sn = s.snakes[s.turn]
        val neck = sn[1]
        return (0..3).filter { d -> val nx = sn[0] % W + DX[d]; val ny = sn[0] / W + DY[d]; !(nx in 0 until W && ny in 0 until W && cell(nx, ny) == neck) }.map { cellMove(it) }
    }

    override fun apply(s: SnState, seat: Int, move: ByteArray): SnState? {
        if (s.result != Board.ONGOING || seat != s.turn || move.size != 1) return null
        val d = move[0].toInt()
        if (d !in 0..3) return null
        val sn = s.snakes[seat]
        val nx = sn[0] % W + DX[d]; val ny = sn[0] / W + DY[d]
        val inside = nx in 0 until W && ny in 0 until W
        val nc = if (inside) cell(nx, ny) else -1
        if (inside && nc == sn[1]) return null
        val eat = s.food.indexOf(nc).let { if (nc >= 0) it else -1 }
        val occupied = HashSet<Int>()
        for (p in 0 until s.n) if (s.alive and (1 shl p) != 0) {
            val body = s.snakes[p]
            val upto = if (p == seat && eat < 0) body.size - 1 else body.size
            for (i in 0 until upto) occupied += body[i]
        }
        val count = s.count + 1
        var alive = s.alive
        var snakes = s.snakes
        var food = s.food
        if (!inside || nc in occupied) {
            alive = alive and (1 shl seat).inv()
            snakes = snakes.with(seat, IntArray(0))
        } else {
            val body = if (eat >= 0) intArrayOf(nc) + sn else intArrayOf(nc) + sn.copyOf(sn.size - 1)
            snakes = snakes.with(seat, body)
            if (eat >= 0) { food = food.copyOf(); food[eat] = -1; food[eat] = spawn(snakes, food, s.seed, count, 3 + eat) }
        }
        val result = when {
            Integer.bitCount(alive) == 1 -> Integer.numberOfTrailingZeros(alive)
            count >= MAX -> {
                val best = (0 until s.n).filter { alive and (1 shl it) != 0 }.maxOf { snakes[it].size }
                val tops = (0 until s.n).filter { alive and (1 shl it) != 0 && snakes[it].size == best }
                if (tops.size == 1) tops[0] else Board.DRAW
            }
            else -> Board.ONGOING
        }
        return SnState(snakes, food, alive, if (result == Board.ONGOING) nextAlive(alive, seat, s.n) else seat, s.n, s.seed, count, result, nc, alive != s.alive)
    }

    override fun bot(s: SnState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? {
        val all = legal(s)
        if (all.isEmpty()) return null
        val safe = all.filter { m -> apply(s, seat, m)?.let { it.alive and (1 shl seat) != 0 } == true }
        if (safe.isEmpty()) return all[rng.nextInt(all.size)]
        fun dist(m: ByteArray): Int {
            val h = apply(s, seat, m)!!.snakes[seat][0]
            return s.food.filter { it >= 0 }.minOfOrNull { Math.abs(it % W - h % W) + Math.abs(it / W - h / W) } ?: 0
        }
        /** 이동한 뒤 머리에서 닿을 수 있는 빈 칸 수. */
        fun room(m: ByteArray): Int {
            val ns = apply(s, seat, m)!!
            val blocked = BooleanArray(W * W)
            for (p in 0 until s.n) ns.snakes[p].forEach { blocked[it] = true }
            val q = ArrayDeque<Int>()
            q.add(ns.snakes[seat][0])
            var open = 0
            while (q.isNotEmpty()) {
                val c = q.removeFirst()
                for (d in 0..3) {
                    val nx = c % W + DX[d]; val ny = c / W + DY[d]
                    if (nx in 0 until W && ny in 0 until W && !blocked[cell(nx, ny)]) { blocked[cell(nx, ny)] = true; open++; q.add(cell(nx, ny)) }
                }
            }
            return open
        }
        val len = s.snakes[seat].size
        val roomy = safe.filter { room(it) >= len }.ifEmpty { safe }
        val best = roomy.minOf { dist(it) }
        val pool = roomy.filter { dist(it) == best }
        return pool[rng.nextInt(pool.size)]
    }

    override fun ui(s: SnState, viewer: Int, sel: Long, players: Int): Ui {
        val me = viewer.coerceIn(0, s.n - 1)
        val can = s.result == Board.ONGOING && s.turn == me
        val owner = IntArray(W * W) { -1 }
        for (p in 0 until s.n) s.snakes[p].forEach { owner[it] = p }
        val cells = (0 until W * W).map { c ->
            when {
                owner[c] >= 0 -> UCell(if (s.snakes[owner[c]][0] == c) "◉" else "●", Tone.player(owner[c]), Bg.DARK, fresh = c == s.last)
                c in s.food -> UCell("🍎", Tone.NORMAL, Bg.DARK)
                else -> UCell("", Tone.NORMAL, Bg.DARK)
            }
        }
        val open = if (can) legal(s).filter { m -> apply(s, me, m)?.let { it.alive and (1 shl me) != 0 } == true }.ifEmpty { legal(s) }.map { it[0].toInt() } else emptyList()
        val arrows = listOf("↑", "→", "↓", "←").mapIndexed { d, t -> UCell(t, Tone.HI, Bg.NONE, move = if (d in open) cellMove(d) else null) }
        val secs = arrayListOf(Section(null, W, cells), Section(null, 0, arrows))
        for (p in 0 until s.n) secs += Section(if (s.alive and (1 shl p) == 0) Lbl(Msg.OUT, p) else Lbl(Msg.SCORE, p, s.snakes[p].size), 0, emptyList())
        return Ui(status(outcome(s), s.turn, me), secs)
    }
}

// ───────────── 과일 합치기 ─────────────

/**
 * 6×7 판에 차례로 나오는 과일을 열에 떨어뜨린다. 같은 과일이 맞닿으면 한 단계 큰 과일로 합쳐지고(연쇄 가능), 가장 큰 과일(🍉)을 먼저 만들면 승리.
 * 각자 같은 순서의 과일을 따로 쌓는 경주형이다. 칸이 모두 차면 탈락, 모두 막히면 점수가 높은 사람, 같으면 무승부. 수 = [열].
 */
class FmState(
    val board: Array<IntArray>, val score: IntArray, val count: IntArray, val dead: Int, val seed: Int, val n: Int,
    val result: Int = Board.ONGOING, val last: Int = -1,
)

object FruitMerge : NestGame<FmState> {
    override val id = 26
    override val version = 2
    override val minPlayers = 2
    override val maxPlayers = 6
    override val simultaneous = true
    override val hidden = true
    override val botPace = 900L
    private const val W = 6
    private const val H = 7
    private const val GOAL = 6
    internal val FRUIT = arrayOf("🍒", "🍓", "🍇", "🍊", "🍎", "🍐", "🍉")

    private fun nextLevel(seed: Int, seat: Int, k: Int) = pick(100, seed, seat, k).let { if (it < 50) 0 else if (it < 80) 1 else if (it < 95) 2 else 3 }

    /** 열에 떨어뜨리고 합치기를 끝까지 한다. 얻은 점수와 새 판을 돌려주고, 열이 가득 차면 null. */
    private fun drop(b: IntArray, col: Int, level: Int): Pair<IntArray, Int>? {
        val nb = b.copyOf()
        val row = (0 until H).firstOrNull { nb[it * W + col] == 0 } ?: return null
        nb[row * W + col] = level + 1
        var score = 0
        while (true) {
            var merged = false
            val seen = BooleanArray(W * H)
            loop@ for (start in 0 until W * H) {
                val v = nb[start]
                if (v == 0 || v > GOAL || seen[start]) continue
                val group = ArrayList<Int>()
                val q = ArrayDeque<Int>()
                q.add(start); seen[start] = true
                while (q.isNotEmpty()) {
                    val c = q.removeFirst(); group += c
                    val x = c % W; val y = c / W
                    for ((dx, dy) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)) {
                        val ax = x + dx; val ay = y + dy
                        if (ax in 0 until W && ay in 0 until H && !seen[ay * W + ax] && nb[ay * W + ax] == v) { seen[ay * W + ax] = true; q.add(ay * W + ax) }
                    }
                }
                if (group.size >= 2) {
                    group.forEach { nb[it] = 0 }
                    nb[group.min()] = v + 1
                    score += 1 shl v
                    for (cx in 0 until W) { // 중력
                        val stack = (0 until H).map { nb[it * W + cx] }.filter { it != 0 }
                        for (r in 0 until H) nb[r * W + cx] = stack.getOrElse(r) { 0 }
                    }
                    merged = true
                    break@loop
                }
            }
            if (!merged) break
        }
        return nb to score
    }

    override fun initial(seed: Int, players: Int) =
        FmState(Array(players) { IntArray(W * H) }, IntArray(players), IntArray(players), 0, seed, players)

    override fun turn(s: FmState) = if (s.result == Board.ONGOING) NestRules.ANY else -1
    override fun outcome(s: FmState) = if (s.result == Board.ONGOING) null else Outcome(s.result)
    override fun legal(s: FmState): List<ByteArray> = emptyList()
    override fun legalFor(s: FmState, seat: Int): List<ByteArray> {
        if (s.result != Board.ONGOING || seat !in 0 until s.n || s.dead and (1 shl seat) != 0) return emptyList()
        return (0 until W).filter { s.board[seat][(H - 1) * W + it] == 0 }.map { cellMove(it) }
    }

    override fun apply(s: FmState, seat: Int, move: ByteArray): FmState? {
        if (s.result != Board.ONGOING || seat !in 0 until s.n || s.dead and (1 shl seat) != 0 || move.size != 1) return null
        val col = move[0].toInt()
        if (col !in 0 until W) return null
        val (nb, gain) = drop(s.board[seat], col, nextLevel(s.seed, seat, s.count[seat])) ?: return null
        val score = s.score.with(seat, s.score[seat] + gain)
        var dead = s.dead
        if ((0 until W).none { nb[(H - 1) * W + it] == 0 }) dead = dead or (1 shl seat)
        val won = if (nb.any { it == GOAL + 1 }) seat else -1
        var result = raceResult(won, dead, s.n)
        if (result == Board.DRAW) result = topOrDraw(score)
        return FmState(s.board.with(seat, nb), score, s.count.with(seat, s.count[seat] + 1), dead, s.seed, s.n, result, col)
    }

    override fun bot(s: FmState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? {
        val level = nextLevel(s.seed, seat, s.count[seat])
        var best: Int = -1
        var bestV = Int.MIN_VALUE
        for (c in 0 until W) {
            val (nb, gain) = drop(s.board[seat], c, level) ?: continue
            val v = gain * 10 + nb.count { it == 0 } + (if (nb.any { it == GOAL + 1 }) 1000 else 0) - (if ((0 until W).none { nb[(H - 1) * W + it] == 0 }) 500 else 0) + rng.nextInt(3)
            if (v > bestV) { bestV = v; best = c }
        }
        return if (best < 0) null else cellMove(best)
    }

    override fun ui(s: FmState, viewer: Int, sel: Long, players: Int): Ui {
        val me = viewer.coerceIn(0, s.n - 1)
        val alive = s.result == Board.ONGOING && s.dead and (1 shl me) == 0
        val b = s.board[me]
        val cells = (H - 1 downTo 0).flatMap { r ->
            (0 until W).map { c ->
                val v = b[r * W + c]
                UCell(if (v == 0) "" else FRUIT[v - 1], Tone.NORMAL, Bg.DARK, move = if (alive && r == H - 1 && b[(H - 1) * W + c] == 0) cellMove(c) else null)
            }
        }
        val drops = (0 until W).map { c -> UCell("▼", Tone.HI, Bg.NONE, move = if (alive && b[(H - 1) * W + c] == 0) cellMove(c) else null) }
        val next = FRUIT[nextLevel(s.seed, me, s.count[me])]
        val secs = arrayListOf(Section(Lbl(Msg.TEXT, s = "▶ $next"), 0, emptyList()), Section(null, W, drops), Section(null, W, cells))
        for (p in 0 until s.n) secs += Section(Lbl(Msg.SCORE, p, s.score[p]), 0, emptyList())
        val st = if (s.dead and (1 shl me) != 0 && s.result == Board.ONGOING) Lbl(Msg.RES, a = R.string.ngx_party_blocked) else if (s.result == Board.ONGOING) Lbl(Msg.CHOOSE) else status(outcome(s), -1, viewer)
        return Ui(st, secs)
    }
}

// ───────────── 그림 맞히기 ─────────────

/**
 * 돌아가며 그리는 사람이 비밀 그림(이모지)을 10×10 점판에 찍어 그린다(점을 눌러 켜고 끔, 40번까지). 나머지는 차례로 여섯 보기 중 하나를 고른다.
 * 맞히면 맞힌 사람 +2, 그린 사람 +1. 모두 한 번씩 그리면 점수가 높은 사람이 승리. 수 = [점 0~99](그리기), [200, 점...](한 번에 그린 칸들), [100] 그리기 끝, [보기 0~5](맞히기).
 */
data class DgState(
    val round: Int, val phase: Int, val pixels: BooleanArray, val strokes: Int, val guessed: Int, val scores: IntArray,
    val n: Int, val seed: Int, val result: Int = Board.ONGOING, val lastRight: Int = -1, val lastSecret: Int = -1,
)

object DrawGuess : NestGame<DgState> {
    override val id = 27
    override val version = 2
    override val minPlayers = 2
    override val maxPlayers = 6
    override val hidden = true
    private const val W = 10
    internal const val MAX_STROKES = 40
    private const val BATCH = 200
    internal val ICON = arrayOf("🐱", "🐶", "🐟", "🏠", "🌳", "🚗", "⭐", "🍎", "🌙", "☂", "🔑", "🎈", "🐢", "🦋", "🚲", "🍕")

    internal fun secret(seed: Int, round: Int) = pick(16, seed, round, 1)
    /** 보기 여섯 개. 정답 위치는 시드로 정한다. */
    internal fun choices(seed: Int, round: Int): IntArray {
        val sec = secret(seed, round)
        val others = shuffledIdx(16, mix(seed, round, 17)).filter { it != sec }.take(5).toMutableList()
        others.add(pick(6, seed, round, 18), sec)
        return others.toIntArray()
    }
    /** 컴퓨터가 그리는 그림. ICON 과 같은 순서이고 MAX_STROKES 칸을 넘지 않는다. */
    internal val ART = arrayOf(
        arrayOf("..#....#..", ".###..###.", ".########.", ".#.####.#.", ".########.", ".###..###.", "...####...", "..........", "..........", ".........."),
        arrayOf("##......##", "##.####.##", "##.####.##", "...#..#...", "...####...", "....##....", "...####...", "..........", "..........", ".........."),
        arrayOf("..........", "...####...", "..######.#", ".#.#####.#", ".########.", "..#####.##", "...####..#", "..........", "..........", ".........."),
        arrayOf("....##....", "...####...", "..######..", ".########.", "..#....#..", "..#.##.#..", "..#.##.#..", "..######..", "..........", ".........."),
        arrayOf("...####...", "..######..", ".########.", "..######..", "...####...", "....##....", "....##....", "...####...", "..........", ".........."),
        arrayOf("..........", "..........", "...####...", "..#....#..", ".########.", "##########", ".##....##.", "..........", "..........", ".........."),
        arrayOf("....#.....", "....#.....", "...###....", "#########.", ".#######..", "..#####...", "..##.##...", ".##...##..", "..........", ".........."),
        arrayOf(".....#....", "....#.....", "..##.###..", ".#######..", ".#######..", ".#######..", "..#####...", "...#.#....", "..........", ".........."),
        arrayOf("...###....", "..###.....", ".###......", ".###......", ".###......", ".####...#.", "..#######.", "...#####..", "..........", ".........."),
        arrayOf("....##....", "..######..", ".########.", "##########", "....##....", "....##....", "....##....", ".#..##....", "..###.....", ".........."),
        arrayOf("..###.....", ".#...#....", ".#...#....", "..###.....", "...#......", "...#......", "...###....", "...#......", "...###....", ".........."),
        arrayOf("...####...", "..######..", "..######..", "..######..", "...####...", "....##....", ".....#....", "....#.....", ".....#....", ".........."),
        arrayOf("..........", "...####...", "..######.#", ".########.", ".########.", "..#....#..", "..........", "..........", "..........", ".........."),
        arrayOf("##.....##.", "###...###.", "####.####.", "..#####...", "...###....", "..#####...", "###.#.###.", ".#.....#..", "..........", ".........."),
        arrayOf("..........", "......##..", ".....#....", ".###.###..", "#...#.#..#", "#...#..#.#", ".###....#.", "..........", "..........", ".........."),
        arrayOf(".#######..", "#.#.#.#.#.", ".#.##.##..", ".######...", "..#.##.#..", "..#####...", "...##.#...", "...###....", "....#.....", ".........."),
    )
    private fun rounds(n: Int) = n

    override fun initial(seed: Int, players: Int) = DgState(0, 0, BooleanArray(W * W), 0, 0, IntArray(players), players, seed)
    internal fun drawer(s: DgState) = s.round % s.n
    override fun turn(s: DgState) = if (s.result != Board.ONGOING) -1 else if (s.phase == 0) drawer(s) else (drawer(s) + 1 + s.guessed) % s.n
    override fun outcome(s: DgState) = if (s.result == Board.ONGOING) null else Outcome(s.result)

    override fun legal(s: DgState): List<ByteArray> {
        if (s.result != Board.ONGOING) return emptyList()
        if (s.phase == 0) {
            val out = arrayListOf(cellMove(100))
            if (s.strokes < MAX_STROKES) for (c in 0 until W * W) out += cellMove(c)
            return out
        }
        return (0 until 6).map { cellMove(it) }
    }

    private fun endRound(s: DgState, scores: IntArray, right: Int): DgState {
        val round = s.round + 1
        val top = scores.max()
        val tops = scores.indices.filter { scores[it] == top }
        val result = if (round < rounds(s.n)) Board.ONGOING else if (tops.size == 1) tops[0] else Board.DRAW
        return DgState(round, 0, BooleanArray(W * W), 0, 0, scores, s.n, s.seed, result, right, secret(s.seed, s.round))
    }

    override fun apply(s: DgState, seat: Int, move: ByteArray): DgState? {
        if (s.result != Board.ONGOING || seat != turn(s) || move.isEmpty()) return null
        if (s.phase == 0 && move.size > 1 && (move[0].toInt() and 0xFF) == BATCH) {
            val k = move.size - 1
            if (s.strokes + k > MAX_STROKES) return null
            val px = s.pixels.copyOf()
            for (i in 1..k) {
                val c = move[i].toInt()
                if (c !in 0 until W * W) return null
                px[c] = !px[c]
            }
            return s.copy(pixels = px, strokes = s.strokes + k)
        }
        if (move.size != 1) return null
        val m = move[0].toInt()
        if (s.phase == 0) {
            if (m == 100) return s.copy(phase = 1, guessed = 0)
            if (m !in 0 until W * W || s.strokes >= MAX_STROKES) return null
            return s.copy(pixels = s.pixels.copyOf().also { it[m] = !it[m] }, strokes = s.strokes + 1)
        }
        if (m !in 0 until 6) return null
        val right = choices(s.seed, s.round)[m] == secret(s.seed, s.round)
        if (right) {
            val sc = s.scores.with(seat, s.scores[seat] + 2).let { it.with(drawer(s), it[drawer(s)] + 1) }
            return endRound(s, sc, seat)
        }
        if (s.guessed + 1 >= s.n - 1) return endRound(s, s.scores, -1)
        return s.copy(guessed = s.guessed + 1)
    }

    override fun bot(s: DgState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? {
        if (s.phase == 0) {
            // 정답 그림을 한 칸씩 그린다. 수는 네트워크로 전해지므로 규칙 재현성과 무관하다.
            val art = ART[secret(s.seed, s.round)]
            val next = (0 until W * W).firstOrNull { art[it / W][it % W] == '#' && !s.pixels[it] }
            return if (next != null && s.strokes < MAX_STROKES) cellMove(next) else cellMove(100)
        }
        return cellMove(rng.nextInt(6))
    }

    override fun ui(s: DgState, viewer: Int, sel: Long, players: Int): Ui {
        val me = viewer.coerceIn(0, s.n - 1)
        val live = s.result == Board.ONGOING
        val isDrawer = live && drawer(s) == me
        val grid = (0 until W * W).map { c ->
            UCell("", Tone.NORMAL, if (s.pixels[c]) Bg.HI else Bg.DARK, move = if (isDrawer && s.phase == 0 && (s.strokes < MAX_STROKES)) cellMove(c) else null)
        }
        val secs = arrayListOf<Section>()
        if (isDrawer) secs += Section(Lbl(Msg.TEXT, s = "✏ ${ICON[secret(s.seed, s.round)]}"), 0, emptyList())
        secs += Section(Lbl(Msg.ROUND, s.round + 1), W, grid)
        if (isDrawer && s.phase == 0) secs += Section(null, 0, listOf(btn("✔", cellMove(100), Tone.GOOD)))
        if (live && s.phase == 1 && !isDrawer) {
            val ch = choices(s.seed, s.round)
            secs += Section(Lbl(Msg.CHOOSE), 0, ch.mapIndexed { i, e -> UCell(ICON[e], Tone.NORMAL, Bg.LIGHT, move = if (turn(s) == me) cellMove(i) else null) })
        }
        for (p in 0 until s.n) secs += Section(Lbl(Msg.SCORE, p, s.scores[p]), 0, emptyList())
        return Ui(status(outcome(s), turn(s), me), secs)
    }
}

// ───────────── 진실 혹은 도전 ─────────────

/** 돌아가며 "진실"이나 "도전" 중 하나를 고르면 시드로 정한 질문·미션이 모두에게 나온다. 하고 나면 다음 사람. 승패는 없고 두 바퀴(인원×2번) 돌면 끝난다. 사람마다 한 번은 나온 질문을 건너뛸 수 있다. 수 = [0] 진실, [1] 도전, [2] 했다, [3] 건너뛰기. */
class TdState(val round: Int, val kind: Int, val prompt: Int, val n: Int, val seed: Int, val result: Int = Board.ONGOING, val skipped: Int = 0)

object TruthDare : NestGame<TdState> {
    override val id = 28
    override val version = 2
    override val minPlayers = 2
    override val maxPlayers = 8
    const val PROMPTS = 12

    override fun initial(seed: Int, players: Int) = TdState(0, -1, 0, players, seed)
    override fun turn(s: TdState) = if (s.result == Board.ONGOING) s.round % s.n else -1
    override fun outcome(s: TdState) = if (s.result == Board.ONGOING) null else Outcome(Board.DRAW)
    private fun canSkip(s: TdState, seat: Int) = s.skipped and (1 shl seat) == 0

    override fun legal(s: TdState): List<ByteArray> =
        if (s.result != Board.ONGOING) emptyList()
        else if (s.kind < 0) listOf(cellMove(0), cellMove(1))
        else if (canSkip(s, turn(s))) listOf(cellMove(2), cellMove(3))
        else listOf(cellMove(2))

    override fun apply(s: TdState, seat: Int, move: ByteArray): TdState? {
        if (s.result != Board.ONGOING || seat != turn(s) || move.size != 1) return null
        val m = move[0].toInt()
        if (s.kind < 0) {
            if (m !in 0..1) return null
            return TdState(s.round, m, pick(PROMPTS, s.seed, s.round, m), s.n, s.seed, skipped = s.skipped)
        }
        if (m != 2 && (m != 3 || !canSkip(s, seat))) return null
        val round = s.round + 1
        val skipped = if (m == 3) s.skipped or (1 shl seat) else s.skipped
        return TdState(round, -1, 0, s.n, s.seed, if (round >= s.n * 2) Board.DRAW else Board.ONGOING, skipped)
    }

    override fun ui(s: TdState, viewer: Int, sel: Long, players: Int): Ui {
        val me = viewer.coerceIn(0, s.n - 1)
        val can = s.result == Board.ONGOING && turn(s) == me
        val secs = arrayListOf(Section(Lbl(Msg.ROUND, s.round + 1), 0, emptyList()))
        if (s.kind >= 0) secs += Section(Lbl(if (s.kind == 0) Msg.TRUTH else Msg.DARE, s.prompt), 0, emptyList())
        if (can) secs += Section(null, 0, if (s.kind < 0) listOf(btn("🙊", cellMove(0)), btn("🔥", cellMove(1), Tone.BAD)) else listOfNotNull(btn("✔", cellMove(2), Tone.GOOD), if (canSkip(s, me)) btn("⏭", cellMove(3), Tone.WARN) else null))
        return Ui(status(outcome(s), turn(s), me), secs)
    }
}

// ───────────── 비행기 말판 ─────────────

/**
 * 말 네 개를 52칸 둘레길로 돌려 보내 도착시키는 주사위 말판. 6이 나와야 격납고에서 출발하고, 6이 나오면 움직이지 못해도 한 번 더 굴린다. 6이 연속 세 번이면 그 수로 차례가 끝난다.
 * 상대 말이 있는 칸에 닿으면 그 말은 격납고로 돌아간다. 마지막 5칸 안쪽 길은 정확한 눈으로만 도착한다. 주사위는 시드로 정해 모두 같다.
 * 수 = [말 0~3], 움직일 말이 없으면 [255].
 */
class FcState(
    val planes: Array<IntArray>, val turn: Int, val roll: Int, val n: Int, val seed: Int, val count: Int,
    val result: Int = Board.ONGOING, val last: Int = -1, val sixes: Int = 0,
)

object FlightChess : NestGame<FcState> {
    override val id = 29
    override val version = 2
    override val minPlayers = 2
    override val maxPlayers = 4
    private const val RING = 52
    private const val GOAL = 56
    private const val MAX_SIXES = 3

    private fun roll(seed: Int, count: Int) = 1 + pick(6, seed, count, 6)
    private fun ringAt(n: Int, seat: Int, p: Int) = (seat * (if (n == 2) 26 else 13) + p) % RING

    override fun initial(seed: Int, players: Int) = FcState(Array(players) { IntArray(4) { -1 } }, 0, roll(seed, 0), players, seed, 0)
    override fun turn(s: FcState) = if (s.result == Board.ONGOING) s.turn else -1
    override fun outcome(s: FcState) = if (s.result == Board.ONGOING) null else Outcome(s.result)

    private fun movable(s: FcState, seat: Int) = (0 until 4).filter { j ->
        val p = s.planes[seat][j]
        if (p == -1) s.roll == 6 else p < GOAL && p + s.roll <= GOAL
    }

    override fun legal(s: FcState): List<ByteArray> {
        if (s.result != Board.ONGOING) return emptyList()
        val m = movable(s, s.turn)
        return if (m.isEmpty()) listOf(cellMove(255)) else m.map { cellMove(it) }
    }

    override fun apply(s: FcState, seat: Int, move: ByteArray): FcState? {
        if (s.result != Board.ONGOING || seat != s.turn || move.size != 1) return null
        val mv = movable(s, seat)
        val count = s.count + 1
        val nextRoll = roll(s.seed, count)
        val again = s.roll == 6 && s.sixes + 1 < MAX_SIXES
        val nextSeat = if (again) seat else (seat + 1) % s.n
        val sixes = if (again) s.sixes + 1 else 0
        if ((move[0].toInt() and 0xFF) == 255) {
            if (mv.isNotEmpty()) return null
            return FcState(s.planes, nextSeat, nextRoll, s.n, s.seed, count, sixes = sixes)
        }
        val j = move[0].toInt()
        if (j !in mv) return null
        val np = if (s.planes[seat][j] == -1) 0 else s.planes[seat][j] + s.roll
        var planes = s.planes.with(seat, s.planes[seat].with(j, np))
        if (np <= 50) {
            val at = ringAt(s.n, seat, np)
            for (o in 0 until s.n) if (o != seat) {
                val moved = planes[o].map { q -> if (q in 0..50 && ringAt(s.n, o, q) == at) -1 else q }.toIntArray()
                if (!moved.contentEquals(planes[o])) planes = planes.with(o, moved)
            }
        }
        if (planes[seat].all { it == GOAL }) return FcState(planes, seat, nextRoll, s.n, s.seed, count, seat, j)
        return FcState(planes, nextSeat, nextRoll, s.n, s.seed, count, Board.ONGOING, j, sixes)
    }

    override fun bot(s: FcState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? {
        val mv = movable(s, seat)
        if (mv.isEmpty()) return cellMove(255)
        fun score(j: Int): Int {
            val ns = apply(s, seat, cellMove(j)) ?: return -1
            val captured = (0 until s.n).sumOf { o -> if (o == seat) 0 else ns.planes[o].count { it == -1 } - s.planes[o].count { it == -1 } }
            val p = s.planes[seat][j]
            return captured * 100 + (if (p == -1) 60 else 0) + (if (p + s.roll == GOAL) 80 else 0) + p + rng.nextInt(5)
        }
        return cellMove(mv.maxByOrNull { score(it) }!!)
    }

    override fun ui(s: FcState, viewer: Int, sel: Long, players: Int): Ui {
        val me = viewer.coerceIn(0, s.n - 1)
        val can = s.result == Board.ONGOING && s.turn == me
        val mv = if (can) movable(s, me) else emptyList()
        val ring = (0 until RING).map { i ->
            val occ = (0 until s.n).filter { o -> s.planes[o].any { q -> q in 0..50 && ringAt(s.n, o, q) == i } }
            val cnt = (0 until s.n).sumOf { o -> s.planes[o].count { q -> q in 0..50 && ringAt(s.n, o, q) == i } }
            if (occ.isEmpty()) UCell("", Tone.NORMAL, Bg.DARK) else UCell(if (cnt > 1) "●$cnt" else "●", Tone.player(occ[0]), Bg.LIGHT, fresh = false)
        }
        fun planeText(p: Int) = when { p == -1 -> "🏠"; p == GOAL -> "🏁"; p > 50 -> "L${p - 50}"; else -> "$p" }
        val secs = arrayListOf(Section(Lbl(Msg.TEXT, s = "🎲 ${s.roll}"), 13, ring))
        for (p in 0 until s.n) {
            secs += Section(Lbl(Msg.TURN, p), 0, (0 until 4).map { j ->
                UCell(planeText(s.planes[p][j]), Tone.player(p), Bg.LIGHT, move = if (p == me && j in mv) cellMove(j) else null)
            })
        }
        if (can && mv.isEmpty()) secs += Section(null, 0, listOf(btn("⏭", cellMove(255), Tone.WARN)))
        return Ui(status(outcome(s), s.turn, me), secs)
    }
}

// ───────────── 마을 늑대 ─────────────

/**
 * 늑대 대 마을. 밤에는 늑대가 한 명을 노리고, 예언자가 한 명의 정체를 알아보고, 의사(6명 이상)가 한 명을 지킨다. 낮에는 모두가 한 명씩 지목해 가장 많은 표를 받은 사람이 추방된다(동률이면 없음).
 * 늑대가 모두 사라지면 마을이, 늑대가 마을 사람 수 이상이 되면 늑대가 이긴다. 12일이 지나도 결판이 안 나면 무승부.
 * 늑대·예언자의 선택은 늑대 한 명(번호가 가장 낮은 생존 늑대)이 대표로 한다. 수 = [대상], 낮 투표는 [255] 기권.
 */
class WwState(
    val roles: IntArray, val alive: Int, val phase: Int, val turn: Int, val victim: Int, val saved: Int, val seen: Int,
    val votes: IntArray, val day: Int, val lastDead: Int, val lastLynch: Int, val n: Int, val seed: Int,
    val result: Int = Board.ONGOING, val win: Int = -1,
)

object Werewolf : NestGame<WwState> {
    override val id = 30
    override val version = 2
    override val minPlayers = 5
    override val maxPlayers = 8
    override val hidden = true
    private const val VILLAGER = 0
    private const val WOLF = 1
    private const val SEER = 2
    private const val DOCTOR = 3
    private const val MAX_DAYS = 12

    private fun nextAlive(alive: Int, from: Int, n: Int) = nextWith({ alive and (1 shl it) != 0 }, from, n)

    override fun initial(seed: Int, players: Int): WwState {
        val order = shuffledIdx(players, seed)
        val wolves = maxOf(1, players / 3)
        val roles = IntArray(players)
        var i = 0
        repeat(wolves) { roles[order[i++]] = WOLF }
        roles[order[i++]] = SEER
        if (players >= 6) roles[order[i++]] = DOCTOR
        val alive = (1 shl players) - 1
        return night(roles, alive, 0, 0, players, seed, Board.ONGOING, -1, -1)
    }

    private fun roleSeat(roles: IntArray, alive: Int, role: Int) = roles.indices.firstOrNull { roles[it] == role && alive and (1 shl it) != 0 } ?: -1

    private fun night(roles: IntArray, alive: Int, seen: Int, day: Int, n: Int, seed: Int, result: Int, lastDead: Int, lastLynch: Int) =
        WwState(roles, alive, 0, roleSeat(roles, alive, WOLF), -1, -1, seen, IntArray(n) { -1 }, day, lastDead, lastLynch, n, seed, result)

    private fun winner(roles: IntArray, alive: Int, n: Int): Int {
        val wolves = (0 until n).count { roles[it] == WOLF && alive and (1 shl it) != 0 }
        val others = Integer.bitCount(alive) - wolves
        return if (wolves == 0) 0 else if (wolves >= others) 1 else -1
    }

    private fun finish(s: WwState, alive: Int, team: Int, lastDead: Int, lastLynch: Int): WwState {
        val first = (0 until s.n).first { (s.roles[it] == WOLF) == (team == 1) }
        return WwState(s.roles, alive, 4, first, s.victim, s.saved, s.seen, s.votes, s.day, lastDead, lastLynch, s.n, s.seed, first, team)
    }

    override fun turn(s: WwState) = if (s.result == Board.ONGOING) s.turn else -1
    override fun outcome(s: WwState): Outcome? {
        if (s.result == Board.ONGOING) return null
        if (s.win == 2) return Outcome(Board.DRAW)
        return Outcome(s.result, IntArray(s.n) { if ((s.roles[it] == WOLF) == (s.win == 1)) 0 else 1 })
    }

    private fun alives(s: WwState) = (0 until s.n).filter { s.alive and (1 shl it) != 0 }

    override fun legal(s: WwState): List<ByteArray> {
        if (s.result != Board.ONGOING) return emptyList()
        val a = alives(s)
        return when (s.phase) {
            0 -> a.filter { s.roles[it] != WOLF }.map { cellMove(it) }
            1 -> a.filter { it != s.turn }.map { cellMove(it) }
            2 -> a.map { cellMove(it) }
            else -> a.filter { it != s.turn }.map { cellMove(it) } + cellMove(255)
        }
    }

    override fun apply(s: WwState, seat: Int, move: ByteArray): WwState? {
        if (s.result != Board.ONGOING || seat != s.turn || move.size != 1) return null
        if (legal(s).none { it[0] == move[0] }) return null
        val t = move[0].toInt() and 0xFF
        when (s.phase) {
            0 -> {
                val seer = roleSeat(s.roles, s.alive, SEER)
                val next = if (seer >= 0) WwState(s.roles, s.alive, 1, seer, t, -1, s.seen, s.votes, s.day, s.lastDead, s.lastLynch, s.n, s.seed)
                else toDoctorOrDay(s, t, s.seen)
                return next
            }
            1 -> return toDoctorOrDay(s, s.victim, s.seen or (1 shl t))
            2 -> return resolveNight(s, s.victim, t, s.seen)
            else -> {
                val votes = s.votes.with(seat, if (t == 255) -2 else t)
                val voters = alives(s)
                val nextVoter = voters.firstOrNull { votes[it] == -1 }
                if (nextVoter != null) return WwState(s.roles, s.alive, 3, nextVoter, s.victim, s.saved, s.seen, votes, s.day, s.lastDead, s.lastLynch, s.n, s.seed)
                val tally = IntArray(s.n)
                votes.forEach { if (it >= 0) tally[it]++ }
                val top = tally.max()
                val leaders = tally.indices.filter { tally[it] == top }
                val lynch = if (top > 0 && leaders.size == 1) leaders[0] else -1
                val alive = if (lynch >= 0) s.alive and (1 shl lynch).inv() else s.alive
                val team = winner(s.roles, alive, s.n)
                if (team >= 0) return finish(WwState(s.roles, alive, 3, 0, s.victim, s.saved, s.seen, votes, s.day, s.lastDead, lynch, s.n, s.seed), alive, team, s.lastDead, lynch)
                if (s.day + 1 >= MAX_DAYS) return finish(WwState(s.roles, alive, 3, 0, s.victim, s.saved, s.seen, votes, s.day, s.lastDead, lynch, s.n, s.seed), alive, 2, s.lastDead, lynch)
                return night(s.roles, alive, s.seen, s.day + 1, s.n, s.seed, Board.ONGOING, s.lastDead, lynch)
            }
        }
    }

    private fun toDoctorOrDay(s: WwState, victim: Int, seen: Int): WwState {
        val doc = roleSeat(s.roles, s.alive, DOCTOR)
        if (doc >= 0) return WwState(s.roles, s.alive, 2, doc, victim, -1, seen, s.votes, s.day, s.lastDead, s.lastLynch, s.n, s.seed)
        return resolveNight(s, victim, -1, seen)
    }

    private fun resolveNight(s: WwState, victim: Int, saved: Int, seen: Int): WwState {
        val died = if (victim != saved) victim else -1
        val alive = if (died >= 0) s.alive and (1 shl died).inv() else s.alive
        val base = WwState(s.roles, alive, 3, 0, victim, saved, seen, IntArray(s.n) { -1 }, s.day, died, -1, s.n, s.seed)
        val team = winner(s.roles, alive, s.n)
        if (team >= 0) return finish(base, alive, team, died, -1)
        val first = (0 until s.n).first { alive and (1 shl it) != 0 }
        return WwState(s.roles, alive, 3, first, victim, saved, seen, IntArray(s.n) { -1 }, s.day, died, -1, s.n, s.seed)
    }

    override fun bot(s: WwState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? {
        val all = legal(s)
        if (all.isEmpty()) return null
        val role = s.roles[seat]
        val targets = all.filter { (it[0].toInt() and 0xFF) != 255 }
        if (s.phase == 3) {
            val good = when (role) {
                WOLF -> targets.filter { s.roles[it[0].toInt()] != WOLF }
                SEER -> targets.filter { (s.seen and (1 shl it[0].toInt()) != 0) && s.roles[it[0].toInt()] == WOLF }
                else -> targets
            }
            val pool = good.ifEmpty { targets }
            return if (pool.isEmpty()) cellMove(255) else pool[rng.nextInt(pool.size)]
        }
        if (s.phase == 1) {
            val unseen = targets.filter { s.seen and (1 shl it[0].toInt()) == 0 }
            return (unseen.ifEmpty { targets })[rng.nextInt(unseen.ifEmpty { targets }.size)]
        }
        return targets[rng.nextInt(targets.size)]
    }

    override fun ui(s: WwState, viewer: Int, sel: Long, players: Int): Ui {
        val me = viewer.coerceIn(0, s.n - 1)
        val can = s.result == Board.ONGOING && s.turn == me
        val valid = if (can) legal(s).map { it[0].toInt() and 0xFF }.toSet() else emptySet()
        val myRole = s.roles[me]
        val over = s.result != Board.ONGOING
        val cells = (0 until s.n).map { i ->
            val dead = s.alive and (1 shl i) == 0
            var mark = ""
            if (dead) mark = "✕"
            else if (i == me) mark = "★"
            if (s.roles[i] == WOLF && (over || (myRole == WOLF && i != me))) mark += "🐺"
            if (!over && myRole == SEER && s.seen and (1 shl i) != 0) mark += if (s.roles[i] == WOLF) "🐺" else "🙂"
            if (over && s.roles[i] != WOLF) mark += when (s.roles[i]) { SEER -> "🔮"; DOCTOR -> "💊"; else -> "" }
            val voted = if (s.phase == 3 && s.votes[i] >= 0) "→${s.votes[i] + 1}" else ""
            UCell("P${i + 1}$mark$voted", if (dead) Tone.DIM else Tone.player(i), Bg.LIGHT, move = if (i in valid) cellMove(i) else null)
        }
        val role = txt(when (myRole) { WOLF -> "🐺"; SEER -> "🔮"; DOCTOR -> "💊"; else -> "🙂" }, Tone.HI, Bg.HI)
        val phaseIcon = when { s.phase in 0..2 && s.turn != me -> "🌙"; s.phase == 0 -> "🌙🐺"; s.phase == 1 -> "🌙🔮"; s.phase == 2 -> "🌙💊"; else -> "☀🗳" }
        val secs = arrayListOf(Section(Lbl(Msg.TEXT, s = "$phaseIcon  ${s.day + 1}"), 0, listOf(role)), Section(null, 4, cells))
        val news = ArrayList<UCell>()
        if (s.lastDead >= 0) news += txt("🌙 ✕ P${s.lastDead + 1}", Tone.BAD)
        if (s.lastLynch >= 0) news += txt("☀ ✕ P${s.lastLynch + 1}", Tone.WARN)
        if (news.isNotEmpty()) secs += Section(null, 0, news)
        if (can && s.phase == 3) secs += Section(null, 0, listOf(btn("⏭", cellMove(255), Tone.WARN)))
        // 밤에는 누가 움직이는지 보이면 늑대·예언자·의사가 드러난다.
        val secret = outcome(s) == null && s.phase in 0..2 && s.turn != me
        return Ui(if (secret) Lbl(Msg.WAIT) else status(outcome(s), s.turn, me), secs)
    }
}
