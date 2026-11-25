package com.magicconch.survival.game.nest

import com.magicconch.survival.game.net.Outcome
import kotlin.random.Random

/** 카드 게임 묶음 2: 트릭·족보·베팅 게임. 숨은 패는 고지식한 방식(모든 기기에 있고 화면이 가림). */

private fun suitOf(c: Int) = c / 13
private fun rankIdx(c: Int) = c % 13 // 0=A, 1=2, … 12=K

// ───────────── 하트 ─────────────

/**
 * 4명이 겨루는 트릭 게임. 하트는 1점, 스페이드 퀸은 13점이며 점수가 낮을수록 좋다. 한 사람이 26점을 모두 가져가면(슛 더 문) 나머지가 26점.
 * 카드 교환은 없다. 누군가 누적 50점에 이르면 끝나고 가장 낮은 사람이 승리. 수 = [카드].
 */
class HtState(
    val hands: Array<IntArray>, val trick: IntArray, val lead: Int, val turn: Int, val pts: IntArray, val total: IntArray,
    val broken: Boolean, val tricks: Int, val round: Int, val seed: Int, val result: Int = Board.ONGOING, val last: Int = -1,
    /** 방금 끝난 트릭. 다음 카드가 나올 때까지 화면에 남긴다. */
    val lastTrick: IntArray = IntArray(0), val lastLead: Int = -1,
)

object Hearts : NestGame<HtState> {
    override val id = 21
    override val version = 2
    override val minPlayers = 4
    override val maxPlayers = 4
    override val hidden = true
    private const val QS = 11
    private const val TWO_CLUBS = 40
    private const val LIMIT = 50

    private fun value(c: Int) = if (rankIdx(c) == 0) 14 else rankIdx(c) + 1
    private fun points(c: Int) = (if (suitOf(c) == 1) 1 else 0) + (if (c == QS) 13 else 0)
    private fun sorted(h: IntArray) = h.sortedWith(compareBy({ suitOf(it) }, { -value(it) })).toIntArray()

    /** 네 장이 다 나온 트릭을 가져갈 자리. */
    internal fun trickWinner(trick: IntArray, lead: Int): Int {
        val ls = suitOf(trick[0])
        return (lead + trick.indices.filter { suitOf(trick[it]) == ls }.maxByOrNull { value(trick[it]) }!!) % 4
    }

    private fun deal(seed: Int, round: Int): Array<IntArray> {
        val d = shuffledIdx(52, mix(seed, round, 2))
        return Array(4) { p -> sorted(IntArray(13) { d[p * 13 + it] }) }
    }

    override fun initial(seed: Int, players: Int): HtState {
        val hands = deal(seed, 0)
        val start = hands.indexOfFirst { TWO_CLUBS in it }
        return HtState(hands, IntArray(0), start, start, IntArray(4), IntArray(4), false, 0, 0, seed)
    }

    override fun turn(s: HtState) = if (s.result == Board.ONGOING) s.turn else -1
    override fun outcome(s: HtState) = if (s.result == Board.ONGOING) null else Outcome(s.result)

    private fun legalCards(s: HtState, seat: Int): List<Int> {
        val h = s.hands[seat].toList()
        if (s.trick.isEmpty()) {
            if (s.tricks == 0 && TWO_CLUBS in h) return listOf(TWO_CLUBS)
            val calm = h.filter { suitOf(it) != 1 }
            return if (!s.broken && calm.isNotEmpty()) calm else h
        }
        val follow = h.filter { suitOf(it) == suitOf(s.trick[0]) }
        if (follow.isNotEmpty()) return follow
        if (s.tricks == 0) { val safe = h.filter { points(it) == 0 }; if (safe.isNotEmpty()) return safe }
        return h
    }

    override fun legal(s: HtState): List<ByteArray> =
        if (s.result != Board.ONGOING) emptyList() else legalCards(s, s.turn).map { cellMove(it) }

    override fun apply(s: HtState, seat: Int, move: ByteArray): HtState? {
        if (s.result != Board.ONGOING || seat != s.turn || move.size != 1) return null
        val c = move[0].toInt()
        if (c !in legalCards(s, seat)) return null
        val hands = s.hands.with(seat, s.hands[seat].filter { it != c }.toIntArray())
        val trick = s.trick + c
        val broken = s.broken || suitOf(c) == 1
        if (trick.size < 4) return HtState(hands, trick, s.lead, (seat + 1) % 4, s.pts, s.total, broken, s.tricks, s.round, s.seed, Board.ONGOING, c)
        val winner = trickWinner(trick, s.lead)
        val pts = s.pts.with(winner, s.pts[winner] + trick.sumOf { points(it) })
        val tricks = s.tricks + 1
        if (tricks < 13) return HtState(hands, IntArray(0), winner, winner, pts, s.total, broken, tricks, s.round, s.seed, Board.ONGOING, c, trick, s.lead)
        val moon = pts.indexOfFirst { it == 26 }
        val total = IntArray(4) { s.total[it] + if (moon >= 0) (if (it == moon) 0 else 26) else pts[it] }
        if (total.any { it >= LIMIT }) {
            val lows = total.indices.filter { total[it] == total.min() }
            return HtState(hands, IntArray(0), winner, winner, IntArray(4), total, broken, 13, s.round, s.seed, if (lows.size == 1) lows[0] else Board.DRAW, c, trick, s.lead)
        }
        val round = s.round + 1
        val nh = deal(s.seed, round)
        val start = nh.indexOfFirst { TWO_CLUBS in it }
        return HtState(nh, IntArray(0), start, start, IntArray(4), total, false, 0, round, s.seed, Board.ONGOING, c, trick, s.lead)
    }

    /** 공개된 트릭과 내 손패만 본다. 스페이드 퀸을 피하고, 한 사람이 점수를 독식하려 하면 막는다. */
    override fun bot(s: HtState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? {
        val ok = legalCards(s, seat)
        if (ok.isEmpty()) return null
        val h = s.hands[seat]
        val moonThreat = s.pts.count { it > 0 } == 1 && s.pts.indices.any { it != seat && s.pts[it] >= 16 }
        fun bigSpade(c: Int) = suitOf(c) == 0 && value(c) >= 12
        val pick: Int = if (s.trick.isEmpty()) ok.minByOrNull { c ->
            value(c) + (if (suitOf(c) == 1) 8 else 0) + (if (suitOf(c) == 0 && QS in h) 15 else 0) + (if (bigSpade(c)) 20 else 0)
        }!!
        else {
            val ls = suitOf(s.trick[0])
            val follow = ok.filter { suitOf(it) == ls }
            if (follow.isEmpty()) {
                if (moonThreat) ok.filter { points(it) == 0 }.maxByOrNull { value(it) } ?: ok.minByOrNull { points(it) }!!
                else {
                    val shortest = ok.groupBy { suitOf(it) }.minByOrNull { it.value.size }!!.value
                    ok.firstOrNull { it == QS } ?: ok.firstOrNull { bigSpade(it) } ?: ok.filter { suitOf(it) == 1 }.maxByOrNull { value(it) } ?: shortest.maxByOrNull { value(it) }!!
                }
            } else {
                val top = s.trick.filter { suitOf(it) == ls }.maxOf { value(it) }
                val clean = s.trick.none { points(it) > 0 }
                when {
                    moonThreat -> follow.maxByOrNull { value(it) }!!
                    s.trick.size == 3 && clean -> follow.filter { it != QS }.maxByOrNull { value(it) } ?: follow[0]
                    else -> follow.filter { value(it) < top }.maxByOrNull { value(it) } ?: follow.minByOrNull { value(it) }!!
                }
            }
        }
        return cellMove(pick)
    }

    override fun ui(s: HtState, viewer: Int, sel: Long, players: Int): Ui {
        val me = viewer.coerceIn(0, 3)
        val can = s.result == Board.ONGOING && s.turn == me
        val ok = if (can) legalCards(s, me) else emptyList()
        val hand = s.hands[me].map { UCell(cardText(it), suitTone(it), Bg.LIGHT, move = if (it in ok) cellMove(it) else null) }
        val table = s.trick.mapIndexed { i, c -> UCell(cardText(c), suitTone(c), Bg.HI, fresh = c == s.last && i == s.trick.size - 1) }
        val secs = arrayListOf(Section(Lbl(Msg.TABLE), 0, table), Section(Lbl(Msg.HAND), 0, hand))
        for (p in 0 until 4) secs += Section(Lbl(Msg.SCORE, p, s.total[p] + s.pts[p]), 0, emptyList())
        return Ui(status(outcome(s), s.turn, me), secs)
    }
}

// ───────────── 빅 투 ─────────────

/**
 * 가장 약한 패(♦3)를 가진 사람이 먼저 내고, 같은 종류(한 장·둘·셋·다섯 장 족보)로 더 센 패를 내며 이어 간다. 손패를 먼저 비우면 승리.
 * 숫자 세기는 3<…<K<A<2, 무늬는 ♦<♣<♥<♠. 다섯 장은 스트레이트<플러시<풀하우스<포카드<스트레이트 플러시. 수 = [카드들], [255] 패스.
 */
class BtState(
    val hands: Array<IntArray>, val last: IntArray, val lastBy: Int, val turn: Int, val n: Int, val start: Int,
    val firstDone: Boolean, val result: Int = Board.ONGOING,
)

object BigTwo : NestGame<BtState> {
    override val id = 22
    override val version = 1
    override val minPlayers = 2
    override val maxPlayers = 4
    override val hidden = true

    private val SUIT_STR = intArrayOf(3, 2, 0, 1) // ♠♥♦♣ → 세기
    internal fun strength(c: Int) = ((rankIdx(c) + 11) % 13) * 4 + SUIT_STR[suitOf(c)]
    internal class Combo(val size: Int, val kind: Int, val key: Int)

    internal fun evalCombo(cards: IntArray): Combo? {
        val st = cards.map { strength(it) }.sorted()
        val rv = st.map { it / 4 }
        return when (cards.size) {
            1 -> Combo(1, 0, st[0])
            2 -> if (rv[0] == rv[1]) Combo(2, 0, st[1]) else null
            3 -> if (rv[0] == rv[2]) Combo(3, 0, st[2]) else null
            5 -> {
                val flush = cards.all { suitOf(it) == suitOf(cards[0]) }
                val straight = (1 until 5).all { rv[it] == rv[it - 1] + 1 }
                val counts = rv.groupingBy { it }.eachCount()
                when {
                    straight && flush -> Combo(5, 5, st[4])
                    counts.containsValue(4) -> Combo(5, 4, counts.entries.first { it.value == 4 }.key)
                    counts.containsValue(3) && counts.containsValue(2) -> Combo(5, 3, counts.entries.first { it.value == 3 }.key)
                    flush -> Combo(5, 2, st[4])
                    straight -> Combo(5, 1, st[4])
                    else -> null
                }
            }
            else -> null
        }
    }

    internal fun beats(a: Combo, b: Combo) = a.size == b.size && (a.kind > b.kind || (a.kind == b.kind && a.key > b.key))

    override fun initial(seed: Int, players: Int): BtState {
        val d = shuffledIdx(52, seed)
        val hands = Array(players) { p -> IntArray(13) { d[p * 13 + it] }.sortedBy { strength(it) }.toIntArray() }
        val startCard = hands.flatMap { it.toList() }.minByOrNull { strength(it) }!!
        return BtState(hands, IntArray(0), -1, hands.indexOfFirst { startCard in it }, players, startCard, false)
    }

    override fun turn(s: BtState) = if (s.result == Board.ONGOING) s.turn else -1
    override fun outcome(s: BtState) = if (s.result == Board.ONGOING) null else Outcome(s.result)

    private fun subsets(h: IntArray, k: Int): List<IntArray> {
        val out = ArrayList<IntArray>()
        fun rec(from: Int, acc: IntArray, d: Int) {
            if (d == k) { out += acc.copyOf(); return }
            for (i in from until h.size) { acc[d] = h[i]; rec(i + 1, acc, d + 1) }
        }
        if (k <= h.size) rec(0, IntArray(k), 0)
        return out
    }

    private fun plays(s: BtState): List<IntArray> {
        val h = s.hands[s.turn]
        val lastCombo = if (s.last.isEmpty()) null else evalCombo(s.last)
        return listOf(1, 2, 3, 5).flatMap { subsets(h, it) }.filter { c ->
            val e = evalCombo(c) ?: return@filter false
            (s.firstDone || s.start in c) && (lastCombo == null || beats(e, lastCombo))
        }
    }

    override fun legal(s: BtState): List<ByteArray> {
        if (s.result != Board.ONGOING) return emptyList()
        val out = plays(s).map { c -> ByteArray(c.size) { c[it].toByte() } }.toMutableList()
        if (s.last.isNotEmpty()) out += cellMove(255)
        return out
    }

    override fun apply(s: BtState, seat: Int, move: ByteArray): BtState? {
        if (s.result != Board.ONGOING || seat != s.turn || move.isEmpty() || move.size > 5) return null
        if (move.size == 1 && (move[0].toInt() and 0xFF) == 255) {
            if (s.last.isEmpty()) return null
            val next = (seat + 1) % s.n
            return BtState(s.hands, if (next == s.lastBy) IntArray(0) else s.last, s.lastBy, next, s.n, s.start, s.firstDone)
        }
        val cards = IntArray(move.size) { move[it].toInt() }
        if (cards.toSet().size != cards.size || cards.any { it !in s.hands[seat] }) return null
        val e = evalCombo(cards) ?: return null
        if (!s.firstDone && s.start !in cards) return null
        if (s.last.isNotEmpty() && !beats(e, evalCombo(s.last)!!)) return null
        val nh = s.hands[seat].filter { it !in cards }.toIntArray()
        val hands = s.hands.with(seat, nh)
        if (nh.isEmpty()) return BtState(hands, cards, seat, seat, s.n, s.start, true, seat)
        return BtState(hands, cards, seat, (seat + 1) % s.n, s.n, s.start, true)
    }

    override fun bot(s: BtState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? {
        val p = plays(s)
        if (p.isEmpty()) return if (s.last.isNotEmpty()) cellMove(255) else null
        val best = if (s.last.isEmpty()) p.sortedWith(compareBy({ c -> c.minOf { strength(it) } }, { -it.size }, { evalCombo(it)!!.kind }, { evalCombo(it)!!.key })).first()
        else p.sortedWith(compareBy({ evalCombo(it)!!.kind }, { evalCombo(it)!!.key })).first()
        return ByteArray(best.size) { best[it].toByte() }
    }

    override fun ui(s: BtState, viewer: Int, sel: Long, players: Int): Ui {
        val me = viewer.coerceIn(0, s.n - 1)
        val can = s.result == Board.ONGOING && s.turn == me
        val h = s.hands[me]
        val hand = h.mapIndexed { i, c -> UCell(cardText(c), suitTone(c), Bg.LIGHT, tog = if (can) i else -1) }
        val chosen = h.indices.filter { sel and (1L shl it) != 0L }.map { h[it] }
        val cards = chosen.toIntArray()
        val valid = can && cards.isNotEmpty() && evalCombo(cards) != null && (s.firstDone || s.start in cards) &&
            (s.last.isEmpty() || beats(evalCombo(cards)!!, evalCombo(s.last)!!))
        val acts = ArrayList<UCell>()
        if (can) {
            acts += btn("▶", if (valid) ByteArray(cards.size) { cards[it].toByte() } else null)
            if (s.last.isNotEmpty()) acts += btn("⏭", cellMove(255), Tone.WARN)
        }
        val secs = arrayListOf(
            Section(Lbl(Msg.TABLE), 0, s.last.map { UCell(cardText(it), suitTone(it), Bg.HI) }),
            Section(Lbl(Msg.HAND), 0, hand),
        )
        if (acts.isNotEmpty()) secs += Section(null, 0, acts)
        for (p in 0 until s.n) if (p != me) secs += Section(Lbl(Msg.SCORE, p, s.hands[p].size), 0, emptyList())
        return Ui(status(outcome(s), s.turn, me), secs)
    }
}

// ───────────── 땅주인 잡기(3인 카드) ─────────────

/**
 * 세 사람, 54장. 한 번씩 0~3 점을 부르는 경매로 땅주인(1명)이 정해지고 밑패 3장을 받아 20장으로 시작한다. 땅주인 대 나머지 둘(농부)의 대결.
 * 한 장·쌍·세 장·세 장+한 장·세 장+쌍·순서(5장 이상)·연속 쌍(3쌍 이상)·비행기(세 장 연속 2개 이상)·네 장+둘·네 장+두 쌍·폭탄·왕 쌍(로켓)을 낼 수 있다.
 * 손패를 먼저 비운 쪽이 이긴다. 수 = [부름 0~3](경매 중), [카드들], [255] 패스.
 */
class DdState(
    val hands: Array<IntArray>, val bottom: IntArray, val bids: IntArray, val landlord: Int, val last: IntArray, val lastBy: Int,
    val turn: Int, val seed: Int, val winner: Int = -1, val result: Int = Board.ONGOING,
)

object DouDizhu : NestGame<DdState> {
    override val id = 23
    override val version = 3
    override val minPlayers = 3
    override val maxPlayers = 3
    override val hidden = true

    internal fun rv(c: Int) = when (c) { 52 -> 13; 53 -> 14; else -> (rankIdx(c) + 11) % 13 }
    private fun sorted(h: IntArray) = h.sortedWith(compareBy({ rv(it) }, { it })).toIntArray()

    internal class DCombo(val cls: Int, val type: Int, val len: Int, val key: Int, val size: Int)

    internal fun evalCombo(cards: IntArray): DCombo? {
        val n = cards.size
        if (n == 0) return null
        val cnt: Map<Int, Int> = cards.toList().groupingBy { rv(it) }.eachCount()
        val ranks = cnt.keys.sorted()
        fun run(ks: List<Int>) = ks.size >= 1 && ks.last() <= 11 && (1 until ks.size).all { ks[it] == ks[it - 1] + 1 }
        if (n == 2 && 13 in cnt && 14 in cnt) return DCombo(2, 10, 1, 14, 2)
        if (n == 4 && cnt.size == 1) return DCombo(1, 9, 1, ranks[0], 4)
        if (n == 1) return DCombo(0, 1, 1, ranks[0], 1)
        if (n == 2 && cnt.size == 1) return DCombo(0, 2, 1, ranks[0], 2)
        if (n == 3 && cnt.size == 1) return DCombo(0, 3, 1, ranks[0], 3)
        if (n == 4 && cnt.values.sorted() == listOf(1, 3)) return DCombo(0, 4, 1, cnt.entries.first { it.value == 3 }.key, 4)
        if (n == 5 && cnt.values.sorted() == listOf(2, 3)) return DCombo(0, 5, 1, cnt.entries.first { it.value == 3 }.key, 5)
        val four = cnt.entries.firstOrNull { it.value == 4 }?.key
        if (n == 6 && four != null && !(13 in cnt && 14 in cnt)) return DCombo(0, 11, 1, four, 6)
        if (n == 8 && four != null && cnt.values.sorted() == listOf(2, 2, 4)) return DCombo(0, 12, 1, four, 8)
        if (n >= 5 && cnt.values.all { it == 1 } && run(ranks)) return DCombo(0, 6, n, ranks.last(), n)
        if (n >= 6 && n % 2 == 0 && cnt.values.all { it == 2 } && run(ranks)) return DCombo(0, 7, n / 2, ranks.last(), n)
        if (n >= 6 && n % 3 == 0 && cnt.values.all { it == 3 } && run(ranks)) return DCombo(0, 8, n / 3, ranks.last(), n)
        return null
    }

    internal fun beats(a: DCombo, b: DCombo): Boolean = when {
        a.cls != b.cls -> a.cls > b.cls
        a.cls == 2 -> false
        a.cls == 1 -> a.key > b.key
        else -> a.type == b.type && a.size == b.size && a.key > b.key
    }

    override fun initial(seed: Int, players: Int): DdState {
        val d = shuffledIdx(54, seed)
        val hands = Array(3) { p -> sorted(IntArray(17) { d[p * 17 + it] }) }
        return DdState(hands, IntArray(3) { d[51 + it] }, IntArray(3) { -1 }, -1, IntArray(0), -1, pick(3, seed, 0, 7), seed)
    }

    override fun turn(s: DdState) = if (s.result == Board.ONGOING) s.turn else -1
    override fun outcome(s: DdState): Outcome? {
        if (s.result == Board.ONGOING) return null
        val farmersWin = s.winner != s.landlord
        return Outcome(s.winner, IntArray(3) { if ((it == s.landlord) != farmersWin) 0 else 1 })
    }

    private fun isBidding(s: DdState) = s.landlord < 0

    private fun maxBid(s: DdState) = s.bids.maxOrNull()!!.coerceAtLeast(0)

    /** 손패에서 낼 수 있는 대표 수들(무늬는 같은 숫자 중 앞에서부터 고른다). */
    private fun candidates(h: IntArray): List<IntArray> {
        val by = h.groupBy { rv(it) }.toSortedMap()
        fun take(r: Int, k: Int) = by[r]!!.take(k)
        val out = ArrayList<IntArray>()
        for ((r, v) in by) {
            out += intArrayOf(v[0])
            if (v.size >= 2) out += take(r, 2).toIntArray()
            if (v.size >= 3) {
                out += take(r, 3).toIntArray()
                for ((r2, v2) in by) if (r2 != r) {
                    out += (take(r, 3) + v2[0]).toIntArray()
                    if (v2.size >= 2) out += (take(r, 3) + take(r2, 2)).toIntArray()
                }
            }
            if (v.size == 4) {
                out += take(r, 4).toIntArray()
                val rest = by.keys.filter { it != r }
                for (i in rest.indices) {
                    val a = rest[i]
                    if (by[a]!!.size >= 2) out += (v + take(a, 2)).toIntArray()
                    for (j in i + 1 until rest.size) {
                        val b = rest[j]
                        if (a != 13 || b != 14) out += (v + by[a]!![0] + by[b]!![0]).toIntArray()
                        if (by[a]!!.size >= 2 && by[b]!!.size >= 2) out += (v + take(a, 2) + take(b, 2)).toIntArray()
                    }
                }
            }
        }
        if (13 in by && 14 in by) out += intArrayOf(by[13]!![0], by[14]!![0])
        for (width in 1..3) {
            val minLen = when (width) { 1 -> 5; 2 -> 3; else -> 2 }
            val rs = by.filter { it.value.size >= width && it.key <= 11 }.keys.toList()
            for (a in rs.indices) {
                var b = a
                while (b + 1 < rs.size && rs[b + 1] == rs[b] + 1) b++
                for (e in a + minLen - 1..b) out += (a..e).flatMap { take(rs[it], width) }.toIntArray()
            }
        }
        return out
    }

    private fun plays(s: DdState): List<IntArray> {
        val lastC = if (s.last.isEmpty()) null else evalCombo(s.last)
        return candidates(s.hands[s.turn]).filter { c -> val e = evalCombo(c); e != null && (lastC == null || beats(e, lastC)) }
    }

    /** 폭탄을 쓰지 않는 수. 네 장+둘은 폭탄을 헐어 내므로 뺀다. */
    private fun isPlain(c: IntArray) = evalCombo(c)!!.let { it.cls == 0 && it.type < 11 }

    /** 지금 낼 수 있는 가장 약한 일반 수. 폭탄·로켓은 일반 수가 없을 때만. */
    internal fun hint(s: DdState): IntArray? {
        val p = plays(s)
        return p.filter { isPlain(it) }.minByOrNull { evalCombo(it)!!.key } ?: p.firstOrNull()
    }

    override fun legal(s: DdState): List<ByteArray> {
        if (s.result != Board.ONGOING) return emptyList()
        if (isBidding(s)) return (0..3).filter { it == 0 || it > maxBid(s) }.map { cellMove(it) }
        val out = plays(s).map { c -> ByteArray(c.size) { c[it].toByte() } }.toMutableList()
        if (s.last.isNotEmpty()) out += cellMove(255)
        return out
    }

    override fun apply(s: DdState, seat: Int, move: ByteArray): DdState? {
        if (s.result != Board.ONGOING || seat != s.turn || move.isEmpty() || move.size > 20) return null
        if (isBidding(s)) {
            if (move.size != 1) return null
            val b = move[0].toInt()
            if (b !in 0..3 || (b != 0 && b <= maxBid(s))) return null
            val bids = s.bids.with(seat, b)
            val done = b == 3 || bids.none { it < 0 }
            if (!done) return DdState(s.hands, s.bottom, bids, -1, s.last, -1, (seat + 1) % 3, s.seed)
            val top = bids.max()
            val lord = if (top <= 0) pick(3, s.seed, 0, 5) else bids.indexOf(top)
            val hands = s.hands.with(lord, sorted(s.hands[lord] + s.bottom))
            return DdState(hands, s.bottom, bids, lord, IntArray(0), -1, lord, s.seed)
        }
        if (move.size == 1 && (move[0].toInt() and 0xFF) == 255) {
            if (s.last.isEmpty()) return null
            val next = (seat + 1) % 3
            return DdState(s.hands, s.bottom, s.bids, s.landlord, if (next == s.lastBy) IntArray(0) else s.last, s.lastBy, next, s.seed)
        }
        val cards = IntArray(move.size) { move[it].toInt() and 0xFF }
        if (cards.toSet().size != cards.size || cards.any { it !in s.hands[seat] }) return null
        val e = evalCombo(cards) ?: return null
        if (s.last.isNotEmpty() && !beats(e, evalCombo(s.last)!!)) return null
        val nh = s.hands[seat].filter { it !in cards }.toIntArray()
        val hands = s.hands.with(seat, nh)
        if (nh.isEmpty()) return DdState(hands, s.bottom, s.bids, s.landlord, cards, seat, seat, s.seed, seat, seat)
        return DdState(hands, s.bottom, s.bids, s.landlord, cards, seat, (seat + 1) % 3, s.seed)
    }

    override fun bot(s: DdState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? {
        if (isBidding(s)) {
            val h = s.hands[seat]
            val strong = h.count { rv(it) >= 12 } + (if (h.any { it == 53 }) 2 else 0) + (if (h.any { it == 52 }) 1 else 0)
            val want = when { strong >= 7 -> 3; strong >= 5 -> 2; strong >= 3 -> 1; else -> 0 }
            return cellMove(if (want > maxBid(s)) want else 0)
        }
        val p = plays(s)
        if (p.isEmpty()) return if (s.last.isNotEmpty()) cellMove(255) else null
        fun cost(c: IntArray): List<Int> { val e = evalCombo(c)!!; return listOf(e.cls, e.key) }
        p.firstOrNull { it.size == s.hands[seat].size }?.let { return ByteArray(it.size) { i -> it[i].toByte() } }
        // 같은 편 농민의 패는 덮지 않는다.
        if (s.last.isNotEmpty() && seat != s.landlord && s.lastBy >= 0 && s.lastBy != s.landlord) return cellMove(255)
        val normal = p.filter { isPlain(it) }
        val foes = (0 until 3).filter { if (seat == s.landlord) it != seat else it == s.landlord }
        val pressed = foes.any { s.hands[it].size <= 5 }
        val pool = if (s.last.isEmpty()) normal.ifEmpty { p } else normal.ifEmpty { if (pressed) p else emptyList() }
        if (pool.isEmpty()) return cellMove(255)
        val pick = if (s.last.isEmpty()) pool.sortedWith(compareBy({ -it.size }, { cost(it)[1] })).first()
        else pool.sortedWith(compareBy({ cost(it)[0] }, { cost(it)[1] })).first()
        return ByteArray(pick.size) { pick[it].toByte() }
    }

    private fun faceText(c: Int) = when (c) {
        52 -> "🃏"; 53 -> "🃟"
        else -> cardText(c)
    }

    override fun ui(s: DdState, viewer: Int, sel: Long, players: Int): Ui {
        val me = viewer.coerceIn(0, 2)
        val can = s.result == Board.ONGOING && s.turn == me
        val secs = ArrayList<Section>()
        if (isBidding(s)) {
            secs += Section(Lbl(Msg.HAND), 0, s.hands[me].map { UCell(faceText(it), suitTone(it), Bg.LIGHT) })
            if (can) secs += Section(Lbl(Msg.CHOOSE), 0, (0..3).filter { it == 0 || it > maxBid(s) }.map { btn("$it", cellMove(it)) })
            for (p in 0 until 3) if (s.bids[p] >= 0) secs += Section(Lbl(Msg.SCORE, p, s.bids[p]), 0, emptyList())
        } else {
            val h = s.hands[me]
            val chosen = h.indices.filter { sel and (1L shl it) != 0L }.map { h[it] }.toIntArray()
            val e = if (chosen.isEmpty()) null else evalCombo(chosen)
            val valid = can && e != null && (s.last.isEmpty() || beats(e, evalCombo(s.last)!!))
            secs += Section(Lbl(Msg.TABLE), 0, s.last.map { UCell(faceText(it), suitTone(it), Bg.HI) })
            secs += Section(Lbl(Msg.HAND), 0, h.mapIndexed { i, c -> UCell(faceText(c), suitTone(c), Bg.LIGHT, tog = if (can && i < 63) i else -1) })
            if (can) {
                val acts = arrayListOf(btn("▶", if (valid) ByteArray(chosen.size) { chosen[it].toByte() } else null))
                if (s.last.isNotEmpty()) acts += btn("⏭", cellMove(255), Tone.WARN)
                secs += Section(null, 0, acts)
            }
            for (p in 0 until 3) if (p != me) secs += Section(Lbl(Msg.SCORE, p, s.hands[p].size), 0, listOf(txt(if (p == s.landlord) "👑" else "🌾")))
        }
        return Ui(status(outcome(s), s.turn, me), secs)
    }
}

// ───────────── 텍사스 홀덤 ─────────────

/**
 * 2~6명, 칩 1000개씩으로 시작해 최대 8판. 작은 블라인드 10, 큰 블라인드 20. 최소 레이즈는 직전 완전 레이즈 크기이고, 그보다 작은 올인은 이미 행동한 사람에게 레이즈를 다시 열어 주지 않는다.
 * 사이드 팟을 계산한다. 한 사람만 칩이 남거나 8판이 끝나면 칩이 가장 많은 사람이 승리.
 * 수 = [0] 접기, [1] 체크/콜, [2, k] 20×k 만큼 올리기(k는 1~10), [3] 올인, [4, 1] 팟 절반 올리기, [4, 2] 팟만큼 올리기.
 */
class TxState(
    val stack: IntArray, val hole: Array<IntArray>, val board: IntArray, val stage: Int, val bets: IntArray, val total: IntArray,
    val folded: Int, val allIn: Int, val acted: Int, val turn: Int, val dealer: Int, val hand: Int, val seed: Int, val n: Int,
    val result: Int = Board.ONGOING, val lastWin: Int = -1,
    /** 지난 판을 쇼다운으로 끝냈다면 그때의 패·보드·접은 사람. 화면에서 공개하는 데만 쓴다. */
    val lastHole: Array<IntArray>? = null, val lastBoard: IntArray? = null, val lastFolded: Int = 0,
    /** 이번 스트리트의 최소 레이즈 크기와, 마지막 완전 레이즈 뒤 이미 행동해 레이즈할 수 없는 자리 비트. */
    val raiseBy: Int = 20, val fullActed: Int = 0,
)

object Holdem : NestGame<TxState> {
    override val id = 24
    override val version = 5
    override val minPlayers = 2
    override val maxPlayers = 6
    override val hidden = true
    override val botPace = 700L
    private const val START = 1000
    private const val SB = 10
    internal const val BB = 20
    private const val MAX_HANDS = 8
    private const val MAX_K = 10
    internal const val POT_HALF = "½"
    internal const val POT_FULL = "POT"

    private fun v(c: Int) = if (rankIdx(c) == 0) 14 else rankIdx(c) + 1

    private fun rank5(c: IntArray): Long {
        val vals = c.map { v(it) }.sortedDescending()
        val flush = c.all { suitOf(it) == suitOf(c[0]) }
        val distinct = vals.toSet().size == 5
        var straightHigh = 0
        if (distinct && vals[0] - vals[4] == 4) straightHigh = vals[0]
        else if (distinct && vals == listOf(14, 5, 4, 3, 2)) straightHigh = 5
        val groups = vals.groupingBy { it }.eachCount().entries.sortedWith(compareBy({ -it.value }, { -it.key }))
        val shape = groups.map { it.value }
        val cat = when {
            straightHigh > 0 && flush -> 8
            shape[0] == 4 -> 7
            shape == listOf(3, 2) -> 6
            flush -> 5
            straightHigh > 0 -> 4
            shape[0] == 3 -> 3
            shape == listOf(2, 2, 1) -> 2
            shape[0] == 2 -> 1
            else -> 0
        }
        val order = if (straightHigh > 0) listOf(straightHigh) else groups.map { it.key }
        var key = cat.toLong()
        for (i in 0 until 5) key = key * 16 + (order.getOrNull(i) ?: 0)
        return key
    }

    private fun best(cards: List<Int>): Long {
        var best = -1L
        val n = cards.size
        if (n < 5) return -1
        for (a in 0 until n) for (b in a + 1 until n) for (c in b + 1 until n) for (d in c + 1 until n) for (e in d + 1 until n) {
            val r = rank5(intArrayOf(cards[a], cards[b], cards[c], cards[d], cards[e]))
            if (r > best) best = r
        }
        return best
    }

    /** 쇼다운 화면의 족보 번호(0 하이카드 ~ 8 스트레이트 플러시). */
    internal fun handCat(cards: List<Int>) = (best(cards) shr 20).toInt()

    private fun bit(i: Int) = 1 shl i
    private fun nextWithStack(stack: IntArray, from: Int, n: Int) = nextWith({ stack[it] > 0 }, from, n)

    private fun startHand(stack: IntArray, hand: Int, prevDealer: Int, seed: Int, n: Int): TxState {
        val active = (0 until n).filter { stack[it] > 0 }
        val dealer = if (hand == 0) active.first() else nextWithStack(stack, prevDealer, n)
        val deck = shuffledIdx(52, mix(seed, hand, 4))
        val hole = Array(n) { intArrayOf(deck[it * 2], deck[it * 2 + 1]) }
        val board = IntArray(5) { deck[n * 2 + it] }
        var folded = 0
        for (i in 0 until n) if (stack[i] == 0) folded = folded or bit(i)
        val sbSeat: Int; val bbSeat: Int; val first: Int
        if (active.size == 2) { sbSeat = dealer; bbSeat = nextWithStack(stack, dealer, n); first = dealer }
        else { sbSeat = nextWithStack(stack, dealer, n); bbSeat = nextWithStack(stack, sbSeat, n); first = nextWithStack(stack, bbSeat, n) }
        val st = stack.copyOf(); val bets = IntArray(n); val total = IntArray(n)
        var allIn = 0
        for ((seat, amt) in listOf(sbSeat to SB, bbSeat to BB)) {
            val pay = minOf(amt, st[seat]); st[seat] -= pay; bets[seat] += pay; total[seat] += pay
            if (st[seat] == 0) allIn = allIn or bit(seat)
        }
        // 블라인드를 내다 올인한 사람에게는 묻지 않는다. 물을 사람이 없으면 endHand 가 바로 쇼다운으로 넘긴다.
        val turn = if (allIn and bit(first) == 0) first else nextWith({ folded and bit(it) == 0 && allIn and bit(it) == 0 }, first, n)
        return TxState(st, hole, board, 0, bets, total, folded, allIn, 0, turn, dealer, hand, seed, n)
    }

    override fun initial(seed: Int, players: Int) = startHand(IntArray(players) { START }, 0, 0, seed, players)
    override fun turn(s: TxState) = if (s.result == Board.ONGOING) s.turn else -1
    override fun outcome(s: TxState) = if (s.result == Board.ONGOING) null else Outcome(s.result)

    private fun cur(s: TxState) = s.bets.max()
    private fun inHand(s: TxState, i: Int) = s.folded and bit(i) == 0
    private fun canAct(s: TxState, i: Int) = inHand(s, i) && s.allIn and bit(i) == 0
    private fun canRaise(s: TxState, i: Int) = s.fullActed and bit(i) == 0

    /** 팟 비례 레이즈 폭(part 1 절반, 2 전액). 콜한 뒤의 팟 기준이며 20 단위로 내리고 최소 레이즈보다 작지 않다. */
    internal fun potRaise(s: TxState, seat: Int, part: Int): Int {
        val pot = s.total.sum() + cur(s) - s.bets[seat]
        val raw = if (part == 1) pot / 2 else pot
        return maxOf(raw - raw % BB, s.raiseBy)
    }

    /** 올인한 사람의 금액을 경계로 나눈 팟들(맨 앞이 메인). 올인이 없거나 혼자 돌려받는 몫은 세지 않는다. */
    internal fun sidePots(s: TxState): List<Int> {
        val caps = (0 until s.n).filter { inHand(s, it) && s.allIn and bit(it) != 0 }.map { s.total[it] }.distinct().sorted()
        if (caps.isEmpty()) return emptyList()
        val out = ArrayList<Int>()
        var prev = 0
        for (lv in caps + s.total.max()) {
            if (lv <= prev) continue
            val floor = prev
            val amt = (0 until s.n).sumOf { minOf(s.total[it], lv) - minOf(s.total[it], floor) }
            if ((0 until s.n).count { inHand(s, it) && s.total[it] > floor } >= 2) out += amt
            prev = lv
        }
        return out
    }

    override fun legal(s: TxState): List<ByteArray> {
        if (s.result != Board.ONGOING) return emptyList()
        val me = s.turn
        val toCall = cur(s) - s.bets[me]
        val out = arrayListOf(cellMove(1))
        if (toCall > 0) out += cellMove(0)
        if (canRaise(s, me)) {
            for (k in 1..MAX_K) if (k * BB >= s.raiseBy && toCall + k * BB <= s.stack[me]) out += cellMove(2, k)
            for (part in 1..2) if (toCall + potRaise(s, me, part) <= s.stack[me]) out += cellMove(4, part)
            if (s.stack[me] > toCall) out += cellMove(3)
        }
        return out
    }

    override fun apply(s: TxState, seat: Int, move: ByteArray): TxState? {
        if (s.result != Board.ONGOING || seat != s.turn || move.isEmpty()) return null
        val toCall = cur(s) - s.bets[seat]
        val stack = s.stack.copyOf(); val bets = s.bets.copyOf(); val total = s.total.copyOf()
        var folded = s.folded; var allIn = s.allIn; var acted = s.acted or bit(seat)
        var raiseBy = s.raiseBy; var fullActed = s.fullActed or bit(seat)
        fun pay(amount: Int) { stack[seat] -= amount; bets[seat] += amount; total[seat] += amount; if (stack[seat] == 0) allIn = allIn or bit(seat) }
        fun fullRaise(amount: Int) { raiseBy = amount; fullActed = bit(seat) }
        when (move[0].toInt()) {
            0 -> { if (move.size != 1 || toCall <= 0) return null; folded = folded or bit(seat) }
            1 -> { if (move.size != 1) return null; pay(minOf(toCall, stack[seat])) }
            2 -> {
                if (move.size != 2) return null
                val k = move[1].toInt()
                if (k !in 1..MAX_K || !canRaise(s, seat) || k * BB < s.raiseBy || toCall + k * BB > stack[seat]) return null
                pay(toCall + k * BB); acted = bit(seat); fullRaise(k * BB)
            }
            3 -> {
                if (move.size != 1 || !canRaise(s, seat) || stack[seat] <= toCall) return null
                val amount = stack[seat] - toCall
                pay(stack[seat]); acted = bit(seat)
                if (amount >= s.raiseBy) fullRaise(amount)
            }
            4 -> {
                if (move.size != 2 || !canRaise(s, seat) || move[1].toInt() !in 1..2) return null
                val amount = potRaise(s, seat, move[1].toInt())
                if (toCall + amount > stack[seat]) return null
                pay(toCall + amount); acted = bit(seat); fullRaise(amount)
            }
            else -> return null
        }
        return advance(s, stack, bets, total, folded, allIn, acted, seat, raiseBy, fullActed)
    }

    private fun advance(s: TxState, stack: IntArray, bets: IntArray, total: IntArray, folded: Int, allIn: Int, acted0: Int, seat: Int, raiseBy: Int, fullActed: Int): TxState {
        val n = s.n
        fun left() = (0 until n).filter { folded and bit(it) == 0 }
        if (left().size == 1) return endHand(s, stack, total, folded, left()[0], null)
        val live = (0 until n).filter { folded and bit(it) == 0 && allIn and bit(it) == 0 }
        val cb = bets.max()
        val settled = live.all { acted0 and bit(it) != 0 && bets[it] == cb }
        if (!settled) {
            val nxt = nextWith({ it in live && !(acted0 and bit(it) != 0 && bets[it] == cb) }, seat, n)
            return TxState(stack, s.hole, s.board, s.stage, bets, total, folded, allIn, acted0, nxt, s.dealer, s.hand, s.seed, n, Board.ONGOING, s.lastWin, s.lastHole, s.lastBoard, s.lastFolded, raiseBy, fullActed)
        }
        if (s.stage >= 3 || live.size <= 1) {
            // 한 명만 남아 더 베팅할 수 없으면 보드를 끝까지 깔고 쇼다운.
            return endHand(s, stack, total, folded, -1, s.board)
        }
        val nxt = nextWith({ it in live }, s.dealer, n)
        return TxState(stack, s.hole, s.board, s.stage + 1, IntArray(n), total, folded, allIn, 0, nxt, s.dealer, s.hand, s.seed, n, Board.ONGOING, s.lastWin, s.lastHole, s.lastBoard, s.lastFolded)
    }

    private fun endHand(s: TxState, stack: IntArray, total: IntArray, folded: Int, soleWinner: Int, board: IntArray?): TxState {
        val n = s.n
        val st = stack.copyOf()
        var lastWin = soleWinner
        if (soleWinner >= 0) st[soleWinner] += total.sum()
        else {
            val strength = LongArray(n) { if (folded and bit(it) == 0) best(s.hole[it].toList() + board!!.toList()) else -1 }
            val levels = total.filter { it > 0 }.distinct().sorted()
            var prev = 0
            var contested = false
            for (lv in levels) {
                val pot = (0 until n).sumOf { minOf(total[it], lv) - minOf(total[it], prev) }
                val elig = (0 until n).filter { folded and bit(it) == 0 && total[it] >= lv }
                if (elig.isNotEmpty()) {
                    val top = elig.maxOf { strength[it] }
                    val winners = elig.filter { strength[it] == top }
                    winners.forEach { st[it] += pot / winners.size }
                    st[nextWith({ it in winners }, s.dealer, n)] += pot % winners.size
                    // 혼자만 낸 위쪽 금액은 되돌려 받는 돈이므로 승자로 치지 않는다.
                    if (!contested) lastWin = winners.first()
                    if (elig.size > 1) contested = true
                } else st[(0 until n).first { total[it] > 0 }] += pot
                prev = lv
            }
        }
        val alive = (0 until n).filter { st[it] > 0 }
        val over = alive.size <= 1 || s.hand + 1 >= MAX_HANDS
        val shownHole = if (soleWinner < 0) s.hole else null
        val shownBoard = if (soleWinner < 0) s.board else null
        if (over) {
            val tops = (0 until n).filter { st[it] == st.max() }
            val top = if (tops.size == 1) tops[0] else Board.DRAW
            return TxState(st, s.hole, s.board, if (soleWinner >= 0) s.stage else 4, IntArray(n), IntArray(n), folded, 0, 0, s.turn, s.dealer, s.hand, s.seed, n, top, lastWin, shownHole, shownBoard, folded)
        }
        val next = startHand(st, s.hand + 1, s.dealer, s.seed, n)
        val dealt = TxState(next.stack, next.hole, next.board, 0, next.bets, next.total, next.folded, next.allIn, 0, next.turn, next.dealer, next.hand, s.seed, n, Board.ONGOING, lastWin, shownHole, shownBoard, folded)
        // 블라인드만으로 모두 올인이면(또는 한 명만 남아 더 낼 돈이 없으면) 물을 것이 없다.
        val live = (0 until n).filter { dealt.folded and bit(it) == 0 && dealt.allIn and bit(it) == 0 }
        if (live.isEmpty() || (live.size == 1 && dealt.bets[live[0]] >= dealt.bets.max())) return endHand(dealt, dealt.stack, dealt.total, dealt.folded, -1, dealt.board)
        return dealt
    }

    private fun shown(stage: Int) = when (stage) { 0 -> 0; 1 -> 3; 2 -> 4; else -> 5 }

    override fun bot(s: TxState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? {
        val toCall = cur(s) - s.bets[seat]
        val known = s.hole[seat].toList() + s.board.take(shown(s.stage))
        val power: Int = if (known.size < 5) {
            val a = v(known[0]); val b = v(known[1])
            when { a == b -> 3 + (if (a >= 10) 2 else 0); maxOf(a, b) >= 13 -> 2; maxOf(a, b) >= 10 && Math.abs(a - b) <= 2 -> 2; suitOf(known[0]) == suitOf(known[1]) -> 1; else -> 0 }
        } else (best(known) shr 20).toInt().let { cat -> if (cat >= 3) 5 else if (cat >= 1) 3 else 1 }
        val pot = s.total.sum()
        val roll = rng.nextInt(10)
        val all = legal(s)
        fun has(b0: Int) = all.firstOrNull { (it[0].toInt()) == b0 }
        return when {
            power >= 5 && roll < 6 -> all.firstOrNull { it[0].toInt() == 2 && it[1].toInt() == 2 } ?: has(2) ?: has(3) ?: has(1)
            power >= 3 && roll < 3 -> all.firstOrNull { it[0].toInt() == 2 && it[1].toInt() == 1 } ?: has(1)
            toCall == 0 -> has(1)
            toCall > pot / 2 && power < 3 -> has(0) ?: has(1)
            power == 0 && roll < 7 && toCall > BB -> has(0) ?: has(1)
            else -> has(1)
        }
    }

    override fun ui(s: TxState, viewer: Int, sel: Long, players: Int): Ui {
        val me = viewer.coerceIn(0, s.n - 1)
        val can = s.result == Board.ONGOING && s.turn == me
        val toCall = cur(s) - s.bets[me]
        val own = s.hole[me].map { UCell(cardText(it), suitTone(it), Bg.LIGHT) }
        val shown = shown(s.stage)
        val board = (0 until 5).map { i -> if (i < shown) UCell(cardText(s.board[i]), suitTone(s.board[i]), Bg.HI) else UCell("·", Tone.DIM, Bg.DARK) }
        val acts = ArrayList<UCell>()
        if (can) {
            if (toCall > 0) acts += btn("✗", cellMove(0), Tone.BAD)
            acts += btn(if (toCall > 0) "✓ ${minOf(toCall, s.stack[me])}" else "✓", cellMove(1), Tone.GOOD)
            if (canRaise(s, me)) {
                val minK = (s.raiseBy + BB - 1) / BB
                for (k in listOf(minK, 1, 2, 5, MAX_K).filter { it >= minK }.distinct().sorted()) if (k <= MAX_K && toCall + k * BB <= s.stack[me]) acts += btn("+${k * BB}", cellMove(2, k))
                for (part in 1..2) if (toCall + potRaise(s, me, part) <= s.stack[me]) acts += btn(if (part == 1) POT_HALF else POT_FULL, cellMove(4, part))
                if (s.stack[me] > toCall) acts += btn("ALL", cellMove(3), Tone.WARN)
            }
        }
        val secs = arrayListOf(
            Section(Lbl(Msg.TEXT, s = "🪙 ${s.total.sum()}"), 0, board),
            Section(Lbl(Msg.HAND), 0, own),
        )
        if (acts.isNotEmpty()) secs += Section(null, 0, acts)
        for (p in 0 until s.n) secs += Section(if (s.stack[p] == 0 && s.total[p] == 0) Lbl(Msg.OUT, p) else Lbl(Msg.SCORE, p, s.stack[p]), 0,
            if (s.folded and bit(p) != 0 && s.stack[p] > 0) listOf(txt("✗", Tone.DIM)) else emptyList())
        return Ui(status(outcome(s), s.turn, me), secs)
    }
}
