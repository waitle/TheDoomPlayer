package com.magicconch.survival.game.nest

import com.magicconch.survival.game.net.Outcome
import kotlin.random.Random

/**
 * 카드·패 게임 묶음 1 (GameNest, Apache-2.0 의 같은 이름 게임을 규칙만 옮김).
 * 숨은 정보는 모든 기기의 상태에 들어 있고 화면은 자기 자리의 것만 보여 준다(고지식한 방식) — 고친 앱이면 엿볼 수 있다.
 */
internal const val RANKS = "A23456789TJQK"
internal const val SUITS = "♠♥♦♣"
internal fun cardText(id: Int) = if (id == 52) "🃏" else RANKS[id % 13].toString().replace("T", "10") + SUITS[id / 13]
internal fun suitTone(id: Int) = if (id == 52) Tone.WARN else if (id / 13 == 1 || id / 13 == 2) Tone.BAD else Tone.NORMAL

internal fun nextWith(has: (Int) -> Boolean, from: Int, n: Int): Int {
    for (i in 1..n) { val k = Math.floorMod(from + i, n); if (has(k)) return k }
    return -1
}

// ───────────── 도둑잡기 ─────────────

/** 같은 숫자 쌍을 버리다 마지막에 조커를 든 사람이 진다. 내 차례에 다음 사람 패 한 장을 뽑는다. 수 = [뽑을 자리]. */
class OmState(
    val hands: Array<IntArray>, val turn: Int, val n: Int, val seed: Int, val count: Int,
    val first: Int, val result: Int = Board.ONGOING, val last: Int = -1,
    /** 마지막으로 뽑은 사람과 뽑힌 사람. 화면 표시용. */
    val by: Int = -1, val from: Int = -1,
)

object OldMaid : NestGame<OmState> {
    override val id = 16
    override val version = 2
    override val minPlayers = 2
    override val maxPlayers = 6
    override val hidden = true

    private fun rank(c: Int) = if (c == 52) 99 else c % 13
    private fun dropPairs(h: IntArray): IntArray {
        val keep = h.groupBy { rank(it) }.filter { it.value.size % 2 == 1 }.map { it.value.last() }.toSet()
        return h.filter { it in keep }.toIntArray()
    }
    private fun finish(hands: Array<IntArray>): Int {
        val ne = hands.indices.filter { hands[it].isNotEmpty() }
        return if (ne.size <= 1) (ne.firstOrNull() ?: Board.DRAW) else Board.ONGOING
    }
    private fun nextCards(hands: Array<IntArray>, from: Int) = nextWith({ hands[it].isNotEmpty() }, from, hands.size)

    override fun initial(seed: Int, players: Int): OmState {
        val deck = shuffledIdx(53, seed)
        val hands = Array(players) { p -> dropPairs(deck.filterIndexed { i, _ -> i % players == p }.toIntArray()) }
        val first = hands.indices.firstOrNull { hands[it].isEmpty() } ?: -1
        return OmState(hands, maxOf(0, nextCards(hands, players - 1)), players, seed, 0, first, finish(hands))
    }

    override fun turn(s: OmState) = if (s.result == Board.ONGOING) s.turn else -1
    /** 조커를 든 사람(s.result)만 진다. */
    override fun outcome(s: OmState) =
        if (s.result == Board.ONGOING) null else Outcome(maxOf(s.first, 0), IntArray(s.n) { if (it == s.result) 1 else 0 })

    private fun victim(s: OmState) = nextCards(s.hands, s.turn)

    override fun legal(s: OmState): List<ByteArray> =
        if (s.result != Board.ONGOING) emptyList() else s.hands[victim(s)].indices.map { cellMove(it) }

    override fun apply(s: OmState, seat: Int, move: ByteArray): OmState? {
        if (s.result != Board.ONGOING || seat != s.turn || move.size != 1) return null
        val v = victim(s)
        val k = move[0].toInt()
        if (v < 0 || v == seat || k !in s.hands[v].indices) return null
        val card = s.hands[v][k]
        val rest = s.hands[v].filterIndexed { i, _ -> i != k }.toIntArray()
        val perm = shuffledIdx(rest.size, mix(s.seed, s.count))
        val newV = IntArray(rest.size) { rest[perm[it]] }
        val kept = dropPairs(s.hands[seat] + card)
        val myPerm = shuffledIdx(kept.size, mix(s.seed, s.count, 1))
        val mine = IntArray(kept.size) { kept[myPerm[it]] }
        val hands = s.hands.with(v, newV).with(seat, mine)
        val first = when {
            s.first >= 0 -> s.first
            mine.isEmpty() -> seat
            newV.isEmpty() -> v
            else -> -1
        }
        val result = finish(hands)
        return OmState(hands, if (result == Board.ONGOING) nextCards(hands, seat) else seat, s.n, s.seed, s.count + 1, first, result, card, seat, v)
    }

    override fun ui(s: OmState, viewer: Int, sel: Long, players: Int): Ui {
        val me = viewer.coerceIn(0, s.n - 1)
        val can = s.result == Board.ONGOING && s.turn == me
        val v = if (s.result == Board.ONGOING) victim(s) else -1
        val own = s.hands[me].map { UCell(cardText(it), suitTone(it), Bg.LIGHT) }
        val secs = arrayListOf(Section(Lbl(Msg.HAND), 0, own))
        if (v >= 0 && can) secs += Section(Lbl(Msg.TARGET, v), 0, s.hands[v].indices.map { UCell("🂠", Tone.HI, Bg.DARK, move = cellMove(it)) })
        for (p in 0 until s.n) if (p != me) secs += Section(Lbl(Msg.SCORE, p, s.hands[p].size), 0, emptyList())
        val st = if (s.result == Board.ONGOING) status(null, s.turn, me) else Lbl(Msg.TEXT, s = "🃏 P${s.result + 1}")
        return Ui(st, secs)
    }
}

// ───────────── 색깔 카드 ─────────────

/**
 * 같은 색·같은 모양을 이어 내서 손패를 먼저 비운다(108장). 건너뛰기·방향 바꾸기·+2·와일드·와일드 +4.
 * 못 낼 때는 한 장 뽑고, 그 카드를 낼 수 있으면 이어서 낼 수 있다. 수 = [손패 번호(, 고른 색)] 내기, [255] 뽑기, [254] 넘기기.
 * 마지막 카드의 효과도 그대로 적용한다. 더미를 다시 섞어도 뽑을 카드가 없고 아무도 낼 수 없으면 패 점수 합이 가장 낮은 사람이 승리, 같으면 무승부.
 */
class UnState(
    val hands: Array<IntArray>, val pile: IntArray, val disc: IntArray, val turn: Int, val dir: Int, val color: Int,
    val pending: Boolean, val n: Int, val seed: Int, val count: Int, val result: Int = Board.ONGOING, val last: Int = -1,
    /** 최근 행동을 한 자리와 종류(ColorCards.ACT_*). 화면 표시용. */
    val by: Int = -1, val act: Int = 0,
    /** 카드가 바닥나 점수로 끝났는지. */
    val stuck: Boolean = false,
)

object ColorCards : NestGame<UnState> {
    override val id = 17
    override val version = 2
    internal const val ACT_PLAY = 1
    internal const val ACT_DRAW = 2
    internal const val ACT_PASS = 3
    override val minPlayers = 2
    override val maxPlayers = 6
    override val hidden = true

    private fun colorOf(c: Int) = if (c >= 100) -1 else c / 25
    private fun kindOf(c: Int): Int = when {
        c >= 104 -> 14
        c >= 100 -> 13
        else -> when (val k = c % 25) { 0 -> 0; in 1..18 -> (k + 1) / 2; in 19..20 -> 10; in 21..22 -> 11; else -> 12 }
    }
    private fun playable(c: Int, top: Int, color: Int) = c >= 100 || colorOf(c) == color || kindOf(c) == kindOf(top)

    /** 더미에서 k 장. 더미가 비면 맨 위 한 장만 남기고 버린 더미를 섞어 쓴다. */
    private fun drawN(pile: IntArray, disc: IntArray, seed: Int, count: Int, k: Int): Triple<IntArray, IntArray, IntArray> {
        var p = pile; var d = disc
        val got = ArrayList<Int>()
        repeat(k) {
            if (p.isEmpty() && d.size > 1) {
                val rest = d.copyOfRange(0, d.size - 1)
                val perm = shuffledIdx(rest.size, mix(seed, count, 3))
                p = IntArray(rest.size) { rest[perm[it]] }
                d = intArrayOf(d.last())
            }
            if (p.isNotEmpty()) { got += p[0]; p = p.copyOfRange(1, p.size) }
        }
        return Triple(got.toIntArray(), p, d)
    }

    override fun initial(seed: Int, players: Int): UnState {
        val deck = shuffledIdx(108, seed)
        val hands = Array(players) { p -> IntArray(7) { deck[p * 7 + it] } }
        val rest = deck.drop(players * 7)
        val startIdx = rest.indexOfFirst { it < 100 && kindOf(it) < 10 }
        val start = rest[startIdx]
        val pile = rest.filterIndexed { i, _ -> i != startIdx }.toIntArray()
        return UnState(hands, pile, intArrayOf(start), 0, 1, colorOf(start), false, players, seed, 0)
    }

    override fun turn(s: UnState) = if (s.result == Board.ONGOING) s.turn else -1
    override fun outcome(s: UnState) = if (s.result == Board.ONGOING) null else Outcome(s.result)

    private fun step(from: Int, dir: Int, n: Int, k: Int = 1) = Math.floorMod(from + dir * k, n)

    override fun legal(s: UnState): List<ByteArray> {
        if (s.result != Board.ONGOING) return emptyList()
        val h = s.hands[s.turn]
        val top = s.disc.last()
        val out = ArrayList<ByteArray>()
        val range = if (s.pending) listOf(h.size - 1) else h.indices.toList()
        for (i in range) if (playable(h[i], top, s.color)) {
            if (h[i] >= 100) for (c in 0..3) out += cellMove(i, c) else out += cellMove(i)
        }
        out += if (s.pending) cellMove(254) else cellMove(255)
        return out
    }

    /** 숫자는 그 값, 기능 카드는 20, 와일드는 50점. */
    private fun cardPoints(c: Int): Int { val k = kindOf(c); return if (k <= 9) k else if (k <= 12) 20 else 50 }
    internal fun handPoints(h: IntArray): Int = h.sumOf { cardPoints(it) }

    /** 뽑을 카드도 낼 카드도 없는 교착이면 패 점수로 끝낸다. */
    private fun settle(s: UnState): UnState {
        if (s.result != Board.ONGOING || s.pending || s.pile.isNotEmpty() || s.disc.size > 1) return s
        val top = s.disc.last()
        if (s.hands.any { h -> h.any { playable(it, top, s.color) } }) return s
        val pts = IntArray(s.n) { handPoints(s.hands[it]) }
        val low = pts.min()
        val best = pts.indices.filter { pts[it] == low }
        return UnState(s.hands, s.pile, s.disc, s.turn, s.dir, s.color, false, s.n, s.seed, s.count, if (best.size == 1) best[0] else Board.DRAW, s.last, s.by, s.act, true)
    }

    override fun apply(s: UnState, seat: Int, move: ByteArray): UnState? = play(s, seat, move)?.let { settle(it) }

    private fun play(s: UnState, seat: Int, move: ByteArray): UnState? {
        if (s.result != Board.ONGOING || seat != s.turn || move.isEmpty() || move.size > 2) return null
        val h = s.hands[seat]
        val b0 = move[0].toInt() and 0xFF
        if (b0 == 255) {
            if (s.pending || move.size != 1) return null
            val (got, pile, disc) = drawN(s.pile, s.disc, s.seed, s.count, 1)
            val nh = h + got
            val can = got.isNotEmpty() && playable(got[0], s.disc.last(), s.color)
            val hands = s.hands.with(seat, nh)
            val act = if (got.isEmpty()) ACT_PASS else ACT_DRAW
            return if (can) UnState(hands, pile, disc, seat, s.dir, s.color, true, s.n, s.seed, s.count + 1, Board.ONGOING, -1, seat, act)
            else UnState(hands, pile, disc, step(seat, s.dir, s.n), s.dir, s.color, false, s.n, s.seed, s.count + 1, Board.ONGOING, -1, seat, act)
        }
        if (b0 == 254) {
            if (!s.pending || move.size != 1) return null
            return UnState(s.hands, s.pile, s.disc, step(seat, s.dir, s.n), s.dir, s.color, false, s.n, s.seed, s.count + 1, Board.ONGOING, -1, seat, ACT_PASS)
        }
        if (b0 !in h.indices || (s.pending && b0 != h.size - 1)) return null
        val card = h[b0]
        if (!playable(card, s.disc.last(), s.color)) return null
        val wild = card >= 100
        if (wild != (move.size == 2)) return null
        val chosen = if (wild) move[1].toInt() else colorOf(card)
        if (chosen !in 0..3) return null
        val nh = h.filterIndexed { i, _ -> i != b0 }.toIntArray()
        var hands = s.hands.with(seat, nh)
        var disc = s.disc + card
        var dir = s.dir
        var pile = s.pile
        val nextSeat = step(seat, dir, s.n)
        var turn = nextSeat
        when (kindOf(card)) {
            10 -> turn = step(seat, dir, s.n, 2)
            11 -> { dir = -dir; turn = if (s.n == 2) seat else step(seat, dir, s.n) }
            12, 14 -> {
                val k = if (kindOf(card) == 12) 2 else 4
                val (got, p2, d2) = drawN(pile, disc, s.seed, s.count, k)
                pile = p2; disc = d2
                hands = hands.with(nextSeat, hands[nextSeat] + got)
                turn = step(seat, dir, s.n, 2)
            }
        }
        val won = nh.isEmpty()
        return UnState(hands, pile, disc, if (won) seat else turn, dir, chosen, false, s.n, s.seed, s.count + 1, if (won) seat else Board.ONGOING, card, seat, ACT_PLAY)
    }

    override fun bot(s: UnState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? {
        val all = legal(s)
        if (all.isEmpty()) return null
        val plays = all.filter { (it[0].toInt() and 0xFF) < 254 }
        if (plays.isEmpty()) return all[0]
        val plain = plays.filter { it.size == 1 }
        val pool = if (plain.isNotEmpty()) plain else plays
        val m = pool[rng.nextInt(pool.size)]
        if (m.size == 2) { // 와일드는 손에 가장 많은 색으로
            val h = s.hands[seat]
            val best = (0..3).maxByOrNull { c -> h.count { colorOf(it) == c } } ?: 0
            return cellMove(m[0].toInt(), best)
        }
        return m
    }

    private fun faceText(c: Int) = when (kindOf(c)) { 10 -> "⊘"; 11 -> "⇄"; 12 -> "+2"; 13 -> "★"; 14 -> "+4"; else -> "${kindOf(c)}" }

    override fun ui(s: UnState, viewer: Int, sel: Long, players: Int): Ui {
        val me = viewer.coerceIn(0, s.n - 1)
        val can = s.result == Board.ONGOING && s.turn == me
        val h = s.hands[me]
        val top = s.disc.last()
        val pickedColor = if (Integer.bitCount(sel.toInt() and 0xF) == 1) Integer.numberOfTrailingZeros(sel.toInt() and 0xF) else -1
        val hand = h.indices.map { i ->
            val c = h[i]
            val ok = can && playable(c, top, s.color) && (!s.pending || i == h.size - 1)
            val wild = c >= 100
            UCell(faceText(c), if (wild) Tone.WARN else Tone.player(colorOf(c)), Bg.LIGHT,
                move = if (ok && (!wild || pickedColor >= 0)) (if (wild) cellMove(i, pickedColor) else cellMove(i)) else null)
        }
        val colors = (0..3).map { UCell("●", Tone.player(it), Bg.NONE, one = it) }
        val table = listOf(UCell(faceText(top), if (top >= 100) Tone.WARN else Tone.player(colorOf(top)), Bg.HI, fresh = s.last >= 0), UCell("●", Tone.player(s.color), Bg.NONE))
        val actions = ArrayList<UCell>()
        if (can) actions += if (s.pending) btn("⏭", cellMove(254)) else btn("🂠", cellMove(255))
        val secs = arrayListOf(Section(Lbl(Msg.TABLE), 0, table), Section(Lbl(Msg.HAND), 0, hand), Section(null, 0, colors))
        if (actions.isNotEmpty()) secs += Section(null, 0, actions)
        for (p in 0 until s.n) if (p != me) secs += Section(Lbl(Msg.SCORE, p, s.hands[p].size), 0, emptyList())
        return Ui(status(outcome(s), s.turn, me), secs)
    }
}

// ───────────── 폭탄 카드 ─────────────

/**
 * 차례마다 더미에서 한 장 뽑는다. 폭탄이 나오면 해체 카드로 막고, 없으면 탈락. 건너뛰기·공격(다음 사람이 두 번)·섞기·엿보기 카드를 낼 수 있다.
 * 수 = [손패 번호] 카드 내기, [255] 뽑기. 마지막까지 남은 사람이 승리.
 */
class BkState(
    val hands: Array<IntArray>, val pile: IntArray, val turn: Int, val left: Int, val alive: Int, val n: Int,
    val seed: Int, val count: Int, val peek: Int, val result: Int = Board.ONGOING, val last: Int = -1,
    /** last 를 만든 사람. 화면 표시용. */
    val by: Int = -1,
)

object BombCards : NestGame<BkState> {
    override val id = 18
    override val version = 3
    override val minPlayers = 2
    override val maxPlayers = 4
    override val hidden = true
    private const val BOMB = 0
    private const val DEFUSE = 1
    private const val SKIP = 2
    private const val ATTACK = 3
    private const val SHUFFLE = 4
    private const val PEEK = 5

    override fun initial(seed: Int, players: Int): BkState {
        val base = ArrayList<Int>()
        repeat(4) { base += SKIP; base += ATTACK; base += SHUFFLE }
        repeat(5) { base += PEEK }
        val order = shuffledIdx(base.size, seed)
        val deck = order.map { base[it] }
        val hands = Array(players) { p -> intArrayOf(DEFUSE) + IntArray(4) { deck[p * 4 + it] } }
        val rest = deck.drop(players * 4) + List(6 - players) { DEFUSE } + List(players - 1) { BOMB }
        val perm = shuffledIdx(rest.size, seed xor 0x3c6ef372)
        return BkState(hands, IntArray(rest.size) { rest[perm[it]] }, 0, 1, (1 shl players) - 1, players, seed, 0, -1)
    }

    override fun turn(s: BkState) = if (s.result == Board.ONGOING) s.turn else -1
    override fun outcome(s: BkState) = if (s.result == Board.ONGOING) null else Outcome(s.result)
    private fun nextAlive(alive: Int, from: Int, n: Int) = nextWith({ alive and (1 shl it) != 0 }, from, n)

    override fun legal(s: BkState): List<ByteArray> {
        if (s.result != Board.ONGOING) return emptyList()
        val out = ArrayList<ByteArray>()
        s.hands[s.turn].forEachIndexed { i, c -> if (c >= SKIP) out += cellMove(i) }
        out += cellMove(255)
        return out
    }

    override fun apply(s: BkState, seat: Int, move: ByteArray): BkState? {
        if (s.result != Board.ONGOING || seat != s.turn || move.size != 1) return null
        val h = s.hands[seat]
        val b = move[0].toInt() and 0xFF
        val count = s.count + 1
        if (b == 255) {
            if (s.pile.isEmpty()) return BkState(s.hands, s.pile, nextAlive(s.alive, seat, s.n), 1, s.alive, s.n, s.seed, count, -1)
            val card = s.pile[0]
            val rest = s.pile.copyOfRange(1, s.pile.size)
            if (card == BOMB) {
                val di = h.indexOf(DEFUSE)
                if (di >= 0) {
                    val nh = h.filterIndexed { i, _ -> i != di }.toIntArray()
                    val at = pick(rest.size + 1, s.seed, count, 5)
                    val pile = rest.take(at).toIntArray() + BOMB + rest.drop(at).toIntArray()
                    return after(s, s.hands.with(seat, nh), pile, seat, count, DEFUSE)
                }
                val alive = s.alive and (1 shl seat).inv()
                val hands = s.hands.with(seat, IntArray(0))
                if (Integer.bitCount(alive) == 1) return BkState(hands, rest, seat, 1, alive, s.n, s.seed, count, -1, Integer.numberOfTrailingZeros(alive), card, seat)
                return BkState(hands, rest, nextAlive(alive, seat, s.n), 1, alive, s.n, s.seed, count, -1, Board.ONGOING, card, seat)
            }
            return after(s, s.hands.with(seat, h + card), rest, seat, count)
        }
        if (b !in h.indices || h[b] < SKIP) return null
        val card = h[b]
        val hands = s.hands.with(seat, h.filterIndexed { i, _ -> i != b }.toIntArray())
        return when (card) {
            SKIP -> {
                val left = s.left - 1
                if (left > 0) BkState(hands, s.pile, seat, left, s.alive, s.n, s.seed, count, -1, Board.ONGOING, card, seat)
                else BkState(hands, s.pile, nextAlive(s.alive, seat, s.n), 1, s.alive, s.n, s.seed, count, -1, Board.ONGOING, card, seat)
            }
            ATTACK -> BkState(hands, s.pile, nextAlive(s.alive, seat, s.n), 2, s.alive, s.n, s.seed, count, -1, Board.ONGOING, card, seat)
            SHUFFLE -> {
                val perm = shuffledIdx(s.pile.size, mix(s.seed, count, 11))
                BkState(hands, IntArray(s.pile.size) { s.pile[perm[it]] }, seat, s.left, s.alive, s.n, s.seed, count, -1, Board.ONGOING, card, seat)
            }
            else -> BkState(hands, s.pile, seat, s.left, s.alive, s.n, s.seed, count, seat, Board.ONGOING, card, seat)
        }
    }

    /** 카드를 뽑아 끝낸 뒤: 남은 뽑을 횟수가 있으면 같은 사람이 이어서. */
    private fun after(s: BkState, hands: Array<IntArray>, pile: IntArray, seat: Int, count: Int, last: Int = -1): BkState {
        val left = s.left - 1
        return if (left > 0) BkState(hands, pile, seat, left, s.alive, s.n, s.seed, count, -1, Board.ONGOING, last, seat)
        else BkState(hands, pile, nextAlive(s.alive, seat, s.n), 1, s.alive, s.n, s.seed, count, -1, Board.ONGOING, last, seat)
    }

    /** 대개 뽑는다. 엿본 다음 장이 폭탄인데 해체가 없으면 넘기는 카드부터 쓴다. */
    override fun bot(s: BkState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? {
        val all = legal(s)
        if (all.isEmpty()) return null
        val h = s.hands[seat]
        if (s.peek == seat && s.pile.firstOrNull() == BOMB && DEFUSE !in h) {
            h.indices.firstOrNull { h[it] == SKIP || h[it] == ATTACK || h[it] == SHUFFLE }?.let { return cellMove(it) }
        }
        return if (rng.nextInt(10) < 8) cellMove(255) else all[rng.nextInt(all.size)]
    }

    private val FACE = arrayOf("💣", "🛡", "⏭", "⚔", "🔀", "👁")

    override fun ui(s: BkState, viewer: Int, sel: Long, players: Int): Ui {
        val me = viewer.coerceIn(0, s.n - 1)
        val can = s.result == Board.ONGOING && s.turn == me
        val hand = s.hands[me].mapIndexed { i, c -> UCell(FACE[c], if (c == DEFUSE) Tone.GOOD else Tone.NORMAL, Bg.LIGHT, move = if (can && c >= SKIP) cellMove(i) else null) }
        val secs = arrayListOf(Section(Lbl(Msg.HAND), 0, hand))
        val acts = ArrayList<UCell>()
        if (can) acts += btn("🂠 ${s.pile.size}", cellMove(255))
        if (s.peek == me) s.pile.take(3).forEach { acts += txt(FACE[it], Tone.WARN, Bg.HI) }
        if (acts.isNotEmpty()) secs += Section(null, 0, acts)
        for (p in 0 until s.n) if (p != me) secs += Section(if (s.alive and (1 shl p) == 0) Lbl(Msg.OUT, p) else Lbl(Msg.SCORE, p, s.hands[p].size), 0, emptyList())
        return Ui(status(outcome(s), s.turn, me), secs)
    }
}

// ───────────── 거짓말쟁이 카드 ─────────────

/**
 * 탁자 카드(A/K/Q)가 정해지면 돌아가며 손패 1~3장을 엎어 내며 "전부 탁자 카드"라고 주장한다(조커는 어떤 카드로도 침).
 * 다음 사람은 그대로 이어 내거나 "거짓말!" 을 외친다. 틀린 쪽이 여섯 칸 탄창(총알 1발)의 방아쇠를 당긴다.
 * 수 = [손패 번호 1~3개] 내기, [255] 거짓말!. 마지막 생존자가 승리.
 */
class LdState(
    val hands: Array<IntArray>, val table: Int, val play: IntArray, val playBy: Int, val turn: Int, val alive: Int,
    val pulls: IntArray, val bullet: IntArray, val round: Int, val seed: Int, val n: Int,
    val reveal: IntArray, val loser: Int, val result: Int = Board.ONGOING,
    /** reveal 을 낼 때의 탁자 카드. 화면 표시용. */
    val revealTable: Int = -1,
)

object LiarDeck : NestGame<LdState> {
    override val id = 19
    override val version = 1
    override val minPlayers = 2
    override val maxPlayers = 4
    override val hidden = true
    private val FACE = arrayOf("A", "K", "Q", "🃏")

    private fun typeOf(id: Int) = if (id < 18) id / 6 else 3
    private fun deal(seed: Int, round: Int, alive: Int, n: Int): Array<IntArray> {
        val d = shuffledIdx(20, mix(seed, round, 1))
        var at = 0
        return Array(n) { p -> if (alive and (1 shl p) != 0) IntArray(5) { typeOf(d[at++]) } else IntArray(0) }
    }
    private fun nextAlive(alive: Int, from: Int, n: Int) = nextWith({ alive and (1 shl it) != 0 }, from, n)

    override fun initial(seed: Int, players: Int): LdState {
        val alive = (1 shl players) - 1
        return LdState(deal(seed, 0, alive, players), pick(3, seed, 0, 9), IntArray(0), -1, 0, alive, IntArray(players),
            IntArray(players) { 1 + pick(6, seed, it, 3) }, 0, seed, players, IntArray(0), -1)
    }

    override fun turn(s: LdState) = if (s.result == Board.ONGOING) s.turn else -1
    override fun outcome(s: LdState) = if (s.result == Board.ONGOING) null else Outcome(s.result)

    override fun legal(s: LdState): List<ByteArray> {
        if (s.result != Board.ONGOING) return emptyList()
        val h = s.hands[s.turn]
        val out = ArrayList<ByteArray>()
        if (s.play.isNotEmpty()) out += cellMove(255)
        if (s.play.isNotEmpty() && h.isEmpty()) return out
        for (a in h.indices) {
            out += cellMove(a)
            for (b in a + 1 until h.size) { out += cellMove(a, b); for (c in b + 1 until h.size) out += cellMove(a, b, c) }
        }
        return out
    }

    override fun apply(s: LdState, seat: Int, move: ByteArray): LdState? {
        if (s.result != Board.ONGOING || seat != s.turn || move.isEmpty() || move.size > 3) return null
        val h = s.hands[seat]
        if ((move[0].toInt() and 0xFF) == 255) {
            if (move.size != 1 || s.play.isEmpty()) return null
            val truth = s.play.all { it == s.table || it == 3 }
            val loser = if (truth) seat else s.playBy
            val pulls = s.pulls.with(loser, s.pulls[loser] + 1)
            val dies = pulls[loser] >= s.bullet[loser]
            val alive = if (dies) s.alive and (1 shl loser).inv() else s.alive
            if (Integer.bitCount(alive) == 1) {
                return LdState(s.hands, s.table, IntArray(0), -1, loser, alive, pulls, s.bullet, s.round, s.seed, s.n, s.play, loser, Integer.numberOfTrailingZeros(alive), s.table)
            }
            val round = s.round + 1
            val start = if (alive and (1 shl loser) != 0) loser else nextAlive(alive, loser, s.n)
            return LdState(deal(s.seed, round, alive, s.n), pick(3, s.seed, round, 9), IntArray(0), -1, start, alive, pulls, s.bullet, round, s.seed, s.n, s.play, loser, Board.ONGOING, s.table)
        }
        if (s.play.isNotEmpty() && h.isEmpty()) return null
        val idx = move.map { it.toInt() }
        if (idx.any { it !in h.indices } || idx.toSet().size != idx.size || idx != idx.sorted()) return null
        val nh = h.filterIndexed { i, _ -> i !in idx }.toIntArray()
        return LdState(s.hands.with(seat, nh), s.table, IntArray(idx.size) { h[idx[it]] }, seat, nextAlive(s.alive, seat, s.n), s.alive,
            s.pulls, s.bullet, s.round, s.seed, s.n, s.reveal, s.loser, Board.ONGOING, s.revealTable)
    }

    /** 내 손패만 보고 판단한다. 낸 장수가 남은 진짜 카드(탁자 6장 + 조커 2장)보다 많으면 반드시 잡는다. */
    override fun bot(s: LdState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? {
        val h = s.hands[seat]
        val real = h.indices.filter { h[it] == s.table || h[it] == 3 }
        if (s.play.isNotEmpty()) {
            val call = h.isEmpty() || s.play.size > 8 - real.size || rng.nextInt(10) < 1 + s.play.size
            if (call) return cellMove(255)
        }
        if (h.isEmpty()) return legal(s).firstOrNull()
        val idx = if (real.isNotEmpty()) real.take(1 + rng.nextInt(minOf(3, real.size))) else h.indices.take(1 + rng.nextInt(minOf(2, h.size)))
        return ByteArray(idx.size) { idx[it].toByte() }
    }

    override fun ui(s: LdState, viewer: Int, sel: Long, players: Int): Ui {
        val me = viewer.coerceIn(0, s.n - 1)
        val can = s.result == Board.ONGOING && s.turn == me
        val h = s.hands[me]
        val chosen = h.indices.filter { sel and (1L shl it) != 0L }
        val hand = h.mapIndexed { i, c -> UCell(FACE[c], if (c == 3) Tone.WARN else Tone.NORMAL, Bg.LIGHT, tog = if (can) i else -1) }
        val forced = can && s.play.isNotEmpty() && h.isEmpty()
        val acts = ArrayList<UCell>()
        if (can && !forced) acts += btn("▶", if (chosen.size in 1..3) ByteArray(chosen.size) { chosen[it].toByte() } else null)
        if (can && s.play.isNotEmpty()) acts += btn("🤥", cellMove(255), Tone.BAD)
        val secs = arrayListOf(
            Section(Lbl(Msg.TABLE), 0, listOf(txt(FACE[s.table], Tone.HI, Bg.HI), txt("×${s.play.size}", Tone.NORMAL))),
            Section(Lbl(Msg.HAND), 0, hand),
        )
        if (acts.isNotEmpty()) secs += Section(null, 0, acts)
        if (s.reveal.isNotEmpty()) secs += Section(Lbl(Msg.TEXT, s = "🤥 P${s.loser + 1} 🔫"), 0, s.reveal.map { txt(FACE[it], Tone.DIM) })
        for (p in 0 until s.n) if (p != me) secs += Section(if (s.alive and (1 shl p) == 0) Lbl(Msg.OUT, p) else Lbl(Msg.SCORE, p, s.hands[p].size), 0, emptyList())
        return Ui(status(outcome(s), s.turn, me), secs)
    }
}

// ───────────── 숫자 코드 ─────────────

/**
 * 검은·흰 숫자 패(0~11)를 오름차순으로 엎어 두고, 차례에 한 장 뽑아 상대 패의 숫자를 맞힌다. 맞히면 그 패가 공개되고 더 맞히거나 멈출 수 있다.
 * 틀리면 방금 뽑은 패가 공개된 채 내 줄에 들어간다. 더미가 비어 뽑은 패가 없으면 내 숨은 패 하나를 골라 공개한다. 패가 모두 공개된 사람은 탈락, 마지막 생존자가 승리.
 * 수 = [상대, 칸, 숫자] 맞히기, [255] 멈추기, [254, 칸] 틀린 뒤 공개할 내 패 고르기.
 */
class DvState(
    val tiles: Array<IntArray>, val rev: Array<BooleanArray>, val pile: IntArray, val held: Int, val turn: Int,
    val alive: Int, val n: Int, val okOnce: Boolean, val result: Int = Board.ONGOING, val last: Int = -1,
    /** 방금 틀린 추측 [누가, 누구의, 몇 번째, 부른 숫자]. 화면 표시용. */
    val miss: IntArray? = null,
    /** 틀렸는데 뽑은 패가 없어 공개할 내 패를 골라야 하는 단계. */
    val revealing: Boolean = false,
)

object DaVinci : NestGame<DvState> {
    override val id = 20
    override val version = 2
    override val minPlayers = 2
    override val maxPlayers = 4
    override val hidden = true

    override fun initial(seed: Int, players: Int): DvState {
        val deck = shuffledIdx(24, seed)
        val each = if (players == 4) 3 else 4
        val tiles = Array(players) { p -> IntArray(each) { deck[p * each + it] }.sortedArray() }
        var pile = deck.drop(players * each).toIntArray()
        val held = if (pile.isNotEmpty()) pile[0] else -1
        if (pile.isNotEmpty()) pile = pile.copyOfRange(1, pile.size)
        return DvState(tiles, Array(players) { BooleanArray(each) }, pile, held, 0, (1 shl players) - 1, players, false)
    }

    override fun turn(s: DvState) = if (s.result == Board.ONGOING) s.turn else -1
    override fun outcome(s: DvState) = if (s.result == Board.ONGOING) null else Outcome(s.result)
    private fun nextAlive(alive: Int, from: Int, n: Int) = nextWith({ alive and (1 shl it) != 0 }, from, n)

    override fun legal(s: DvState): List<ByteArray> {
        if (s.result != Board.ONGOING) return emptyList()
        if (s.revealing) return s.tiles[s.turn].indices.filter { !s.rev[s.turn][it] }.map { cellMove(254, it) }
        val out = ArrayList<ByteArray>()
        for (t in 0 until s.n) if (t != s.turn && s.alive and (1 shl t) != 0) {
            for (p in s.tiles[t].indices) if (!s.rev[t][p]) for (num in 0..11) out += cellMove(t, p, num)
        }
        if (s.okOnce) out += cellMove(255)
        return out
    }

    private fun insert(tiles: IntArray, rev: BooleanArray, id: Int, revealed: Boolean): Pair<IntArray, BooleanArray> {
        val at = tiles.indexOfFirst { it > id }.let { if (it < 0) tiles.size else it }
        val nt = tiles.take(at).toIntArray() + id + tiles.drop(at).toIntArray()
        val nr = rev.take(at).toBooleanArray() + revealed + rev.drop(at).toBooleanArray()
        return nt to nr
    }

    private fun endTurn(s: DvState, tiles: Array<IntArray>, rev: Array<BooleanArray>, alive: Int, seat: Int, last: Int, miss: IntArray? = null): DvState {
        if (Integer.bitCount(alive) == 1) return DvState(tiles, rev, s.pile, -1, seat, alive, s.n, false, Integer.numberOfTrailingZeros(alive), last, miss)
        val next = nextAlive(alive, seat, s.n)
        val held = if (s.pile.isNotEmpty()) s.pile[0] else -1
        val pile = if (s.pile.isNotEmpty()) s.pile.copyOfRange(1, s.pile.size) else s.pile
        return DvState(tiles, rev, pile, held, next, alive, s.n, false, Board.ONGOING, last, miss)
    }

    override fun apply(s: DvState, seat: Int, move: ByteArray): DvState? {
        if (s.result != Board.ONGOING || seat != s.turn) return null
        if (s.revealing) {
            if (move.size != 2 || (move[0].toInt() and 0xFF) != 254) return null
            val at = move[1].toInt()
            if (at !in s.tiles[seat].indices || s.rev[seat][at]) return null
            val shown = s.rev[seat].copyOf().also { it[at] = true }
            val left = if (shown.all { it }) s.alive and (1 shl seat).inv() else s.alive
            return endTurn(s, s.tiles, s.rev.with(seat, shown), left, seat, seat * 16 + at, s.miss)
        }
        if (move.size == 1) {
            if ((move[0].toInt() and 0xFF) != 255 || !s.okOnce) return null
            if (s.held < 0) return endTurn(s, s.tiles, s.rev, s.alive, seat, -1)
            val (nt, nr) = insert(s.tiles[seat], s.rev[seat], s.held, false)
            return endTurn(s, s.tiles.with(seat, nt), s.rev.with(seat, nr), s.alive, seat, -1)
        }
        if (move.size != 3) return null
        val t = move[0].toInt(); val p = move[1].toInt(); val num = move[2].toInt()
        if (t !in 0 until s.n || t == seat || s.alive and (1 shl t) == 0 || p !in s.tiles[t].indices || s.rev[t][p] || num !in 0..11) return null
        if (s.tiles[t][p] / 2 == num) {
            val rv = s.rev[t].copyOf().also { it[p] = true }
            var alive = s.alive
            if (rv.all { it }) alive = alive and (1 shl t).inv()
            val rev = s.rev.with(t, rv)
            if (Integer.bitCount(alive) == 1) return DvState(s.tiles, rev, s.pile, s.held, seat, alive, s.n, true, Integer.numberOfTrailingZeros(alive), t * 16 + p)
            return DvState(s.tiles, rev, s.pile, s.held, seat, alive, s.n, true, Board.ONGOING, t * 16 + p)
        }
        // 틀림: 뽑은 패가 공개된 채 내 줄로. 뽑은 패가 없으면 공개할 패를 고른다(숨은 패가 하나면 그 패).
        var tiles = s.tiles; var rev = s.rev
        val shownAt: Int
        if (s.held >= 0) {
            val (nt, nr) = insert(tiles[seat], rev[seat], s.held, true)
            tiles = tiles.with(seat, nt); rev = rev.with(seat, nr)
            shownAt = nt.indexOf(s.held)
        } else {
            if (rev[seat].count { !it } > 1) return DvState(s.tiles, s.rev, s.pile, -1, seat, s.alive, s.n, false, Board.ONGOING, s.last, intArrayOf(seat, t, p, num), true)
            val own = rev[seat].indexOfFirst { !it }
            if (own >= 0) rev = rev.with(seat, rev[seat].copyOf().also { it[own] = true })
            shownAt = own
        }
        var alive = s.alive
        if (rev[seat].all { it }) alive = alive and (1 shl seat).inv()
        return endTurn(s, tiles, rev, alive, seat, if (shownAt >= 0) seat * 16 + shownAt else -1, intArrayOf(seat, t, p, num))
    }

    /** 이웃한 공개 패로 범위를 좁힌 숫자를 찍는다. 한 번 맞히면 절반쯤은 멈춘다. */
    override fun bot(s: DvState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? {
        if (s.revealing) return legal(s).let { it[rng.nextInt(it.size)] }
        if (s.okOnce && rng.nextInt(2) == 0) return cellMove(255)
        val own = s.tiles[seat].toSet()
        val cand = ArrayList<IntArray>()
        for (t in 0 until s.n) if (t != seat && s.alive and (1 shl t) != 0) {
            for (p in s.tiles[t].indices) if (!s.rev[t][p]) {
                var lo = 0; var hi = 11
                for (q in p - 1 downTo 0) if (s.rev[t][q]) { lo = s.tiles[t][q] / 2; break }
                for (q in p + 1 until s.tiles[t].size) if (s.rev[t][q]) { hi = s.tiles[t][q] / 2; break }
                cand += intArrayOf(t, p, lo, hi)
            }
        }
        if (cand.isEmpty()) return if (s.okOnce) cellMove(255) else null
        val c = cand.minByOrNull { it[3] - it[2] + rng.nextInt(3) }!!
        val known = own + (0 until s.n).flatMap { q -> s.tiles[q].filterIndexed { i, _ -> s.rev[q][i] } } + listOf(s.held)
        val color = s.tiles[c[0]][c[1]] % 2
        val choices = (c[2]..c[3]).filter { n -> (n * 2 + color) !in known }
            .ifEmpty { (c[2]..c[3]).filter { n -> !(own.contains(n * 2) && own.contains(n * 2 + 1)) } }
            .ifEmpty { (c[2]..c[3]).toList() }
        return cellMove(c[0], c[1], choices[rng.nextInt(choices.size)])
    }

    override fun ui(s: DvState, viewer: Int, sel: Long, players: Int): Ui {
        val me = viewer.coerceIn(0, s.n - 1)
        val can = s.result == Board.ONGOING && s.turn == me
        fun face(id: Int) = "${id / 2}"
        val secs = ArrayList<Section>()
        val target = if (sel != 0L) java.lang.Long.numberOfTrailingZeros(sel) else -1
        val tSeat = if (target >= 0) target / 16 else -1
        val tPos = if (target >= 0) target % 16 else -1
        for (p in 0 until s.n) {
            val dead = s.alive and (1 shl p) == 0
            val cells = s.tiles[p].mapIndexed { i, id ->
                val white = id % 2 == 1
                val shown = p == me || s.rev[p][i] || s.result != Board.ONGOING
                val bg = if (white) Bg.LIGHT else Bg.DARK
                val pickable = can && !s.revealing && p != me && !dead && !s.rev[p][i] && i < 16
                UCell(if (shown) face(id) else "▮", if (shown && p == me && !s.rev[p][i]) Tone.DIM else Tone.NORMAL, if (p == tSeat && i == tPos) Bg.HI else bg,
                    move = if (can && s.revealing && p == me && !s.rev[p][i]) cellMove(254, i) else null,
                    one = if (pickable) p * 16 + i else -1, fresh = s.last == p * 16 + i)
            }
            secs += Section(if (p == me) Lbl(Msg.HAND) else if (dead) Lbl(Msg.OUT, p) else Lbl(Msg.TARGET, p), 0, cells)
        }
        if (can) {
            if (s.held >= 0) secs += Section(Lbl(Msg.DRAW_CARD), 0, listOf(txt(face(s.held), Tone.WARN, if (s.held % 2 == 1) Bg.LIGHT else Bg.DARK)))
            if (tSeat >= 0 && !s.revealing) secs += Section(null, 0, (0..11).map { n -> btn("$n", cellMove(tSeat, tPos, n)) })
            if (s.okOnce) secs += Section(null, 0, listOf(btn("✋", cellMove(255), Tone.GOOD)))
        }
        return Ui(status(outcome(s), s.turn, me), secs)
    }
}
