package com.magicconch.survival.game.nest

import com.magicconch.survival.R
import com.magicconch.survival.game.net.NestBot
import com.magicconch.survival.game.net.NestRules
import com.magicconch.survival.game.net.Outcome
import kotlin.random.Random

/**
 * 두 사람이 번갈아 두는 판 게임 묶음. 규칙은 Android 에 의존하지 않는 순수 Kotlin 이다.
 * 판 상태는 칸 배열(0 빈칸, 1 = 0번 자리, 2 = 1번 자리) + 차례 + 결과.
 * 수는 1바이트(칸 또는 열 번호)라 한 수가 신호 하나에 헤더 포함 7바이트로 들어간다.
 * 규칙의 원형은 GameNest(Apache-2.0) 의 games 폴더의 JS 파일이며 구조를 Kotlin 으로 다시 썼다.
 */
class Board(val cells: IntArray, val turn: Int, val result: Int = ONGOING, val last: Int = -1, val passed: Int = -1) {
    companion object {
        const val ONGOING = -2
        const val DRAW = -1
    }
}

private fun Board.outcomeOrNull() = if (result == Board.ONGOING) null else Outcome(result)

private fun mark(seat: Int) = seat + 1

internal fun turnLabel(s: Board, viewer: Int) = when {
    s.result == Board.DRAW -> Lbl(Msg.DRAW)
    s.result >= 0 -> Lbl(Msg.WIN, s.result)
    s.passed >= 0 -> Lbl(Msg.RES, if (s.turn == viewer) R.string.ngx_board_flip_opp_passed else R.string.ngx_board_flip_you_passed)
    s.turn == viewer -> Lbl(Msg.YOUR_TURN)
    else -> Lbl(Msg.TURN, s.turn)
}

// ---------- 틱택토 ----------

object TicTacToe : NestGame<Board> {
    override val id = 1
    override val version = 1
    override val minPlayers = 2
    override val maxPlayers = 2
    private val LINES = listOf(
        intArrayOf(0, 1, 2), intArrayOf(3, 4, 5), intArrayOf(6, 7, 8), intArrayOf(0, 3, 6),
        intArrayOf(1, 4, 7), intArrayOf(2, 5, 8), intArrayOf(0, 4, 8), intArrayOf(2, 4, 6),
    )

    override fun initial(seed: Int, players: Int) = Board(IntArray(9), 0)
    override fun turn(s: Board) = if (s.result == Board.ONGOING) s.turn else -1
    override fun outcome(s: Board) = s.outcomeOrNull()

    override fun apply(s: Board, seat: Int, move: ByteArray): Board? {
        if (s.result != Board.ONGOING || seat != s.turn || move.size != 1) return null
        val i = move[0].toInt()
        if (i !in 0..8 || s.cells[i] != 0) return null
        val c = s.cells.copyOf().also { it[i] = mark(seat) }
        val won = LINES.any { l -> l.all { c[it] == mark(seat) } }
        val result = when {
            won -> seat
            c.none { it == 0 } -> Board.DRAW
            else -> Board.ONGOING
        }
        return Board(c, 1 - seat, result, i)
    }

    override fun legal(s: Board) = if (s.result != Board.ONGOING) emptyList() else s.cells.indices.filter { s.cells[it] == 0 }.map { byteArrayOf(it.toByte()) }

    /** 9칸뿐이라 절전 중에도 끝까지 읽는다. */
    override fun bot(s: Board, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? = NestBot.choose(this, s, seat, 9, 100_000, rng)

    override fun ui(s: Board, viewer: Int, sel: Long, players: Int): Ui {
        val can = s.result == Board.ONGOING && s.turn == viewer
        val cells = s.cells.mapIndexed { i, v ->
            UCell(if (v == 1) "X" else if (v == 2) "O" else "", Tone.player(v - 1), Bg.DARK,
                move = if (can && v == 0) cellMove(i) else null, fresh = i == s.last)
        }
        return Ui(turnLabel(s, viewer), listOf(Section(null, 3, cells)))
    }

    override fun evaluate(s: Board, seat: Int) = when (s.result) {
        Board.ONGOING, Board.DRAW -> 0
        seat -> 100
        else -> -100
    }
}

// ---------- 사목(Connect Four 류 중력 4목) ----------

object DropFour : NestGame<Board> {
    override val id = 2
    override val version = 1
    override val minPlayers = 2
    override val maxPlayers = 2
    const val COLS = 7
    const val ROWS = 6

    override fun initial(seed: Int, players: Int) = Board(IntArray(COLS * ROWS), 0)
    override fun turn(s: Board) = if (s.result == Board.ONGOING) s.turn else -1
    override fun outcome(s: Board) = s.outcomeOrNull()

    /** 첫 수마다 노드 예산을 똑같이 나눠, 뒤에 보는 열이 얕게 평가되지 않게 한다. */
    override fun bot(s: Board, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? {
        val moves = legal(s)
        if (moves.isEmpty()) return null
        val share = (nodes / moves.size).coerceAtLeast(1)
        val best = ArrayList<ByteArray>()
        var bestScore = Int.MIN_VALUE
        for (m in moves) {
            val next = apply(s, seat, m) ?: continue
            var used = 0
            fun search(st: Board, d: Int, alpha0: Int, beta0: Int): Int {
                if (st.result != Board.ONGOING) { val e = evaluate(st, seat); return e + Integer.signum(e) * d }
                if (d == 0 || ++used > share) return evaluate(st, seat)
                val maximizing = st.turn == seat
                var alpha = alpha0
                var beta = beta0
                var top = if (maximizing) Int.MIN_VALUE else Int.MAX_VALUE
                for (mv in legal(st)) {
                    val v = search(apply(st, st.turn, mv) ?: continue, d - 1, alpha, beta)
                    if (maximizing) { if (v > top) top = v; if (top > alpha) alpha = top }
                    else { if (v < top) top = v; if (top < beta) beta = top }
                    if (alpha >= beta) break
                }
                return top
            }
            val v = search(next, depth - 1, Int.MIN_VALUE, Int.MAX_VALUE)
            if (v > bestScore) { bestScore = v; best.clear() }
            if (v == bestScore) best += m
        }
        return if (best.isEmpty()) moves[0] else best[rng.nextInt(best.size)]
    }

    /** 아래에서 위로 쌓이므로 행 0 이 맨 아래다. */
    fun dropRow(c: IntArray, col: Int): Int = (0 until ROWS).firstOrNull { c[it * COLS + col] == 0 } ?: -1

    override fun apply(s: Board, seat: Int, move: ByteArray): Board? {
        if (s.result != Board.ONGOING || seat != s.turn || move.size != 1) return null
        val col = move[0].toInt()
        if (col !in 0 until COLS) return null
        val row = dropRow(s.cells, col)
        if (row < 0) return null
        val c = s.cells.copyOf().also { it[row * COLS + col] = mark(seat) }
        val result = when {
            connected(c, col, row, mark(seat)) -> seat
            c.none { it == 0 } -> Board.DRAW
            else -> Board.ONGOING
        }
        return Board(c, 1 - seat, result, row * COLS + col)
    }

    private fun connected(c: IntArray, col: Int, row: Int, m: Int): Boolean {
        for ((dx, dy) in listOf(1 to 0, 0 to 1, 1 to 1, 1 to -1)) {
            var n = 1
            for (sign in intArrayOf(1, -1)) {
                var x = col + dx * sign
                var y = row + dy * sign
                while (x in 0 until COLS && y in 0 until ROWS && c[y * COLS + x] == m) { n++; x += dx * sign; y += dy * sign }
            }
            if (n >= 4) return true
        }
        return false
    }

    override fun ui(s: Board, viewer: Int, sel: Long, players: Int): Ui {
        val can = s.result == Board.ONGOING && s.turn == viewer
        val cells = ArrayList<UCell>()
        for (y in 0 until ROWS) for (x in 0 until COLS) {
            val i = (ROWS - 1 - y) * COLS + x
            val v = s.cells[i]
            cells += UCell(if (v == 0) "" else "●", if (v == 0) Tone.NORMAL else Tone.player(v - 1), Bg.WATER,
                move = if (can && dropRow(s.cells, x) >= 0) cellMove(x) else null, fresh = i == s.last)
        }
        return Ui(turnLabel(s, viewer), listOf(Section(null, COLS, cells)))
    }

    override fun legal(s: Board) = if (s.result != Board.ONGOING) emptyList() else
        // 가운데 열부터 보면 가지치기가 잘 된다.
        listOf(3, 2, 4, 1, 5, 0, 6).filter { dropRow(s.cells, it) >= 0 }.map { byteArrayOf(it.toByte()) }

    override fun evaluate(s: Board, seat: Int): Int {
        when (s.result) {
            seat -> return 100_000
            Board.DRAW -> return 0
            Board.ONGOING -> {}
            else -> return -100_000
        }
        var score = 0
        val me = mark(seat)
        for (r in 0 until ROWS) if (s.cells[r * COLS + 3] == me) score += 3
        fun window(x: Int, y: Int, dx: Int, dy: Int) {
            var mine = 0; var theirs = 0
            for (k in 0..3) when (s.cells[(y + dy * k) * COLS + x + dx * k]) { 0 -> {}; me -> mine++; else -> theirs++ }
            if (mine > 0 && theirs > 0) return
            score += when (mine) { 3 -> 5; 2 -> 2; else -> 0 } - when (theirs) { 3 -> 5; 2 -> 2; else -> 0 }
        }
        for (y in 0 until ROWS) for (x in 0 until COLS) {
            if (x + 3 < COLS) window(x, y, 1, 0)
            if (y + 3 < ROWS) window(x, y, 0, 1)
            if (x + 3 < COLS && y + 3 < ROWS) window(x, y, 1, 1)
            if (x + 3 < COLS && y >= 3) window(x, y, 1, -1)
        }
        return score
    }
}

// ---------- 뒤집기(오델로 류) ----------

object FlipDisc : NestGame<Board> {
    override val id = 3
    override val version = 1
    override val minPlayers = 2
    override val maxPlayers = 2
    const val N = 8
    private val DIRS = listOf(-1 to -1, 0 to -1, 1 to -1, -1 to 0, 1 to 0, -1 to 1, 0 to 1, 1 to 1)

    override fun initial(seed: Int, players: Int) = Board(IntArray(N * N).also {
        it[3 * N + 3] = 2; it[4 * N + 4] = 2; it[3 * N + 4] = 1; it[4 * N + 3] = 1
    }, 0)

    override fun turn(s: Board) = if (s.result == Board.ONGOING) s.turn else -1
    override fun outcome(s: Board) = s.outcomeOrNull()

    private fun flips(c: IntArray, i: Int, m: Int): List<Int> {
        if (c[i] != 0) return emptyList()
        val out = ArrayList<Int>()
        for ((dx, dy) in DIRS) {
            val run = ArrayList<Int>()
            var x = i % N + dx
            var y = i / N + dy
            while (x in 0 until N && y in 0 until N && c[y * N + x] == 3 - m) { run += y * N + x; x += dx; y += dy }
            if (run.isNotEmpty() && x in 0 until N && y in 0 until N && c[y * N + x] == m) out += run
        }
        return out
    }

    /** 잎마다 양쪽 합법 수를 세면 비싸므로 얕은 탐색에서만 이동력을 본다. */
    private val withMobility: NestRules<Board> = object : NestRules<Board> by this@FlipDisc {
        override fun evaluate(s: Board, seat: Int): Int {
            val base = this@FlipDisc.evaluate(s, seat)
            if (s.result != Board.ONGOING) return base
            val mine = s.cells.indices.count { flips(s.cells, it, mark(seat)).isNotEmpty() }
            val theirs = s.cells.indices.count { flips(s.cells, it, mark(1 - seat)).isNotEmpty() }
            return base + 2 * (mine - theirs)
        }
    }

    override fun bot(s: Board, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? =
        NestBot.choose(if (depth <= 3) withMobility else this, s, seat, depth, nodes, rng)

    fun hasMove(c: IntArray, seat: Int) = c.indices.any { flips(c, it, mark(seat)).isNotEmpty() }

    override fun apply(s: Board, seat: Int, move: ByteArray): Board? {
        if (s.result != Board.ONGOING || seat != s.turn || move.size != 1) return null
        val i = move[0].toInt()
        if (i !in 0 until N * N) return null
        val f = flips(s.cells, i, mark(seat))
        if (f.isEmpty()) return null
        val c = s.cells.copyOf().also { it[i] = mark(seat); f.forEach { j -> it[j] = mark(seat) } }
        // 둘 곳이 없으면 자동으로 넘어간다(따로 '패스' 신호를 보내지 않는다). 둘 다 없으면 끝.
        return when {
            hasMove(c, 1 - seat) -> Board(c, 1 - seat, Board.ONGOING, i)
            hasMove(c, seat) -> Board(c, seat, Board.ONGOING, i, 1 - seat)
            else -> {
                val a = c.count { it == 1 }
                val b = c.count { it == 2 }
                Board(c, seat, if (a > b) 0 else if (b > a) 1 else Board.DRAW, i)
            }
        }
    }

    override fun ui(s: Board, viewer: Int, sel: Long, players: Int): Ui {
        val can = s.result == Board.ONGOING && s.turn == viewer
        val ok = if (can) legal(s).map { it[0].toInt() }.toSet() else emptySet()
        val cells = s.cells.mapIndexed { i, v ->
            when {
                v != 0 -> UCell("⬤", Tone.player(v - 1), Bg.GREEN, fresh = i == s.last)
                i in ok -> UCell("·", Tone.HI, Bg.GREEN, move = cellMove(i))
                else -> UCell("", Tone.NORMAL, Bg.GREEN)
            }
        }
        return Ui(turnLabel(s, viewer), listOf(Section(null, N, cells)))
    }

    override fun legal(s: Board) = if (s.result != Board.ONGOING) emptyList() else
        s.cells.indices.filter { flips(s.cells, it, mark(s.turn)).isNotEmpty() }.map { byteArrayOf(it.toByte()) }

    override fun evaluate(s: Board, seat: Int): Int {
        if (s.result != Board.ONGOING) return when (s.result) { seat -> 10_000; Board.DRAW -> 0; else -> -10_000 }
        val me = mark(seat)
        var score = 0
        for (i in s.cells.indices) {
            val v = s.cells[i]
            if (v == 0) continue
            val x = i % N; val y = i / N
            val corner = (x == 0 || x == N - 1) && (y == 0 || y == N - 1)
            val edge = x == 0 || x == N - 1 || y == 0 || y == N - 1
            val cornerAt = (if (y < N / 2) 0 else N - 1) * N + (if (x < N / 2) 0 else N - 1)
            val nearEmptyCorner = !corner && s.cells[cornerAt] == 0 && Math.abs(cornerAt % N - x) <= 1 && Math.abs(cornerAt / N - y) <= 1
            val w = if (corner) 25 else if (nearEmptyCorner) -8 else if (edge) 4 else 1
            score += if (v == me) w else -w
        }
        return score
    }
}

