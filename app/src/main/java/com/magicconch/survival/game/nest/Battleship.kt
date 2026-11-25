package com.magicconch.survival.game.nest

import com.magicconch.survival.game.net.Outcome
import kotlin.random.Random

/**
 * 군함 맞히기(10×10). 먼저 각자 함선 5척(5·4·3·3·2칸)을 차례로 놓고, 번갈아 한 칸씩 쏜다.
 * 배치는 상대 화면에 나오지 않지만 규칙 상태에는 들어 있다(고지식한 방식 — 고친 앱이면 엿볼 수 있음).
 * 수: 배치 [칸, 가로(1)/세로(0)] 2바이트, 사격 [칸] 1바이트.
 */
class BsState(
    val ships: Array<IntArray>, val shots: Array<IntArray>, val placed: IntArray,
    val turn: Int, val result: Int = Board.ONGOING, val last: Int = -1,
)

object Battleship : NestGame<BsState> {
    override val id = 9
    override val version = 1
    override val minPlayers = 2
    override val maxPlayers = 2
    override val hidden = true
    override val keepSel = true
    private const val N = 10
    private val LEN = intArrayOf(5, 4, 3, 3, 2)
    private const val TOTAL = 17

    override fun initial(seed: Int, players: Int) =
        BsState(Array(2) { IntArray(100) }, Array(2) { IntArray(100) }, IntArray(2), 0)

    private fun placing(s: BsState) = s.placed[0] < 5 || s.placed[1] < 5
    override fun turn(s: BsState) = when {
        s.result != Board.ONGOING -> -1
        s.placed[0] < 5 -> 0
        s.placed[1] < 5 -> 1
        else -> s.turn
    }
    override fun outcome(s: BsState) = if (s.result == Board.ONGOING) null else Outcome(s.result)

    private fun cellsOf(cell: Int, horiz: Boolean, len: Int): IntArray? {
        val x = cell % N; val y = cell / N
        if (if (horiz) x + len > N else y + len > N) return null
        return IntArray(len) { if (horiz) cell + it else cell + it * N }
    }

    private fun canPlace(s: BsState, seat: Int, cell: Int, horiz: Boolean): IntArray? {
        val n = s.placed[seat]
        if (n >= 5) return null
        val cs = cellsOf(cell, horiz, LEN[n]) ?: return null
        return if (cs.all { s.ships[seat][it] == 0 }) cs else null
    }

    override fun apply(s: BsState, seat: Int, move: ByteArray): BsState? {
        if (s.result != Board.ONGOING || seat != turn(s)) return null
        if (placing(s)) {
            if (move.size != 2) return null
            val cell = move[0].toInt()
            if (cell !in 0 until 100) return null
            val cs = canPlace(s, seat, cell, move[1].toInt() == 1) ?: return null
            val ships = Array(2) { s.ships[it].copyOf() }
            cs.forEach { ships[seat][it] = s.placed[seat] + 1 }
            val placed = s.placed.copyOf().also { it[seat]++ }
            return BsState(ships, s.shots, placed, 0, Board.ONGOING, -1)
        }
        if (move.size != 1) return null
        val cell = move[0].toInt()
        val target = 1 - seat
        if (cell !in 0 until 100 || s.shots[target][cell] != 0) return null
        val shots = Array(2) { s.shots[it].copyOf() }
        val hit = s.ships[target][cell] != 0
        shots[target][cell] = if (hit) 2 else 1
        val won = hit && shots[target].count { it == 2 } >= TOTAL
        return BsState(s.ships, shots, s.placed, 1 - seat, if (won) seat else Board.ONGOING, cell)
    }

    override fun legal(s: BsState): List<ByteArray> {
        if (s.result != Board.ONGOING) return emptyList()
        val seat = turn(s)
        if (placing(s)) {
            val out = ArrayList<ByteArray>()
            for (c in 0 until 100) for (h in 0..1) if (canPlace(s, seat, c, h == 1) != null) out += cellMove(c, h)
            return out
        }
        return (0 until 100).filter { s.shots[1 - seat][it] == 0 }.map { cellMove(it) }
    }

    private fun sunk(s: BsState, owner: Int, shipId: Int) =
        (0 until 100).none { s.ships[owner][it] == shipId && s.shots[owner][it] != 2 }

    override fun bot(s: BsState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? {
        val all = legal(s)
        if (all.isEmpty() || placing(s)) return if (all.isEmpty()) null else all[rng.nextInt(all.size)]
        val target = 1 - seat
        // 맞혔지만 아직 가라앉지 않은 배의 이웃 칸을 먼저 쏜다.
        val near = ArrayList<Int>()
        val ends = ArrayList<Int>()
        fun hot(c: Int) = s.shots[target][c] == 2 && !sunk(s, target, s.ships[target][c])
        fun step(c: Int, d: Int): Int {
            val n = c + d
            return if (n !in 0 until 100 || (Math.abs(d) == 1 && n / N != c / N)) -1 else n
        }
        for (c in 0 until 100) if (hot(c)) {
            for (d in intArrayOf(-1, 1, -N, N)) {
                val n = step(c, d)
                if (n < 0) continue
                if (s.shots[target][n] == 0) near += n
                else if (hot(n)) {
                    // 명중이 한 줄로 이어지면 그 줄의 끝을 먼저 쏜다.
                    var e = n
                    while (e >= 0 && hot(e)) e = step(e, d)
                    if (e >= 0 && s.shots[target][e] == 0) ends += e
                }
            }
        }
        val chase = if (ends.isNotEmpty()) ends else near
        if (chase.isNotEmpty()) return cellMove(chase[rng.nextInt(chase.size)])
        val parity = all.filter { (it[0] % N + it[0] / N) % 2 == 0 }
        val pool = if (parity.isNotEmpty()) parity else all
        return pool[rng.nextInt(pool.size)]
    }

    override fun ui(s: BsState, viewer: Int, sel: Long, players: Int): Ui {
        val enemy = 1 - viewer
        val fleet = (0 until 100).map { i ->
            val ship = s.ships[viewer][i]
            val shot = s.shots[viewer][i]
            val valid = placing(s) && turn(s) == viewer && canPlace(s, viewer, i, sel and 1L == 0L) != null
            UCell(
                when { shot == 2 -> "✕"; ship != 0 -> "■"; shot == 1 -> "•"; else -> "" },
                if (shot == 2) Tone.BAD else if (ship != 0) Tone.P1 else Tone.DIM, Bg.WATER,
                move = if (valid) cellMove(i, if (sel and 1L == 0L) 1 else 0) else null, fresh = i == s.last,
            )
        }
        val sections = ArrayList<Section>()
        val can = s.result == Board.ONGOING && turn(s) == viewer
        if (placing(s)) {
            if (can) sections += Section(null, 0, listOf(UCell(if (sel and 1L == 0L) "→" else "↓", Tone.HI, tog = 0, wide = true)))
        } else {
            val radar = (0 until 100).map { i ->
                val shot = s.shots[enemy][i]
                UCell(
                    when (shot) { 2 -> "✕"; 1 -> "•"; else -> "" }, if (shot == 2) Tone.BAD else Tone.DIM, Bg.WATER,
                    move = if (can && shot == 0) cellMove(i) else null, fresh = i == s.last,
                )
            }
            sections += Section(Lbl(Msg.ENEMY), N, radar)
        }
        sections += Section(Lbl(Msg.FLEET), N, fleet)
        val st = when {
            s.result >= 0 -> Lbl(Msg.WIN, s.result)
            can -> Lbl(Msg.YOUR_TURN)
            else -> Lbl(Msg.TURN, turn(s))
        }
        return Ui(st, sections)
    }
}
