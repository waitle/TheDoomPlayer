package com.magicconch.survival.game.nest

import com.magicconch.survival.game.net.Outcome
import kotlin.random.Random

// ───────────────────────── 타일 줄 맞추기(루미큐브류) ─────────────────────────
/** 타일 번호 = 색*13 + (숫자-1), 0..51 이 두 벌. 같은 색 연속 3장 이상(런) 또는 같은 숫자 다른 색 3~4장(그룹)을 만든다. */
data class RkState(
    val hands: Array<IntArray>, val table: Array<IntArray>, val deck: IntArray, val pos: Int, val opened: IntArray,
    val turn: Int, val played: Boolean, val stall: Int, val result: Int = Board.ONGOING,
)

internal fun rkNum(t: Int) = t % 13 + 1
internal fun rkColor(t: Int) = t / 13

internal fun rkIsMeld(ts: IntArray): Boolean {
    if (ts.size < 3) return false
    val s = ts.sortedArray()
    if (s.all { rkNum(it) == rkNum(s[0]) }) return s.size <= 4 && s.map { rkColor(it) }.toSet().size == s.size
    if (s.any { rkColor(it) != rkColor(s[0]) }) return false
    for (i in 1 until s.size) if (s[i] != s[i - 1] + 1) return false
    return true
}

internal fun rkSum(ts: IntArray) = ts.sumOf { rkNum(it) }

object TileRows : NestGame<RkState> {
    override val id = 33
    override val version = 2
    override val minPlayers = 2
    override val maxPlayers = 4
    override val hidden = true
    override val botPace = 700L

    override fun initial(seed: Int, players: Int): RkState {
        val perm = shuffledIdx(104, seed)
        val deck = IntArray(104) { perm[it] % 52 }
        val hands = Array(players) { p -> IntArray(14) { deck[p * 14 + it] }.sortedArray() }
        return RkState(hands, emptyArray(), deck, players * 14, IntArray(players), 0, false, 0)
    }

    override fun turn(s: RkState) = if (s.result == Board.ONGOING) s.turn else -1
    override fun outcome(s: RkState) = if (s.result == Board.ONGOING) null else Outcome(s.result)

    private fun melds(hand: IntArray, opened: Boolean): List<IntArray> {
        val c = IntArray(52).also { a -> hand.forEach { a[it]++ } }
        val out = ArrayList<IntArray>()
        for (col in 0..3) for (n in 0..10) {
            var len = 0
            while (n + len < 13 && c[col * 13 + n + len] > 0) {
                len++
                if (len >= 3) out += IntArray(len) { col * 13 + n + it }
            }
        }
        for (n in 0..12) {
            val cols = (0..3).filter { c[it * 13 + n] > 0 }
            if (cols.size >= 3) {
                for (skip in -1 until cols.size) if (skip == -1 || cols.size == 4) {
                    out += cols.filterIndexed { i, _ -> i != skip }.map { it * 13 + n }.toIntArray()
                }
            }
        }
        return out.filter { opened || rkSum(it) >= 30 }.distinctBy { it.toList() }
    }

    override fun legal(s: RkState): List<ByteArray> {
        if (s.result != Board.ONGOING) return emptyList()
        val seat = s.turn
        val hand = s.hands[seat]
        val out = ArrayList<ByteArray>()
        val opened = s.opened[seat] == 1
        melds(hand, opened).forEach { out += ByteArray(it.size + 1) { i -> if (i == 0) 1 else it[i - 1].toByte() } }
        if (opened) for (m in s.table.indices) for (t in hand.toSet()) if (rkIsMeld(s.table[m] + t)) out += cellMove(2, m, t)
        out += if (s.played) cellMove(3) else cellMove(0)
        return out
    }

    override fun apply(s: RkState, seat: Int, move: ByteArray): RkState? {
        if (s.result != Board.ONGOING || seat != s.turn || move.isEmpty()) return null
        if (legal(s).none { it.contentEquals(move) }) return null
        val hand = s.hands[seat].toMutableList()
        fun removeAll(ts: List<Int>) = ts.forEach { hand.remove(it) }
        fun finish(ns: RkState): RkState = ns.copy(result = if (hand.isEmpty()) seat else Board.ONGOING)
        fun next(base: RkState): RkState = base.copy(turn = (seat + 1) % s.hands.size, played = false)
        when (move[0].toInt()) {
            0 -> {
                var ns = s
                if (s.pos < s.deck.size) {
                    hand += s.deck[s.pos]
                    ns = s.copy(pos = s.pos + 1, stall = 0)
                } else ns = s.copy(stall = s.stall + 1)
                ns = ns.copy(hands = s.hands.with(seat, hand.sorted().toIntArray()))
                ns = next(ns)
                if (ns.stall >= s.hands.size * 2) {
                    val sizes = ns.hands.map { it.size }
                    val best = sizes.min()
                    ns = ns.copy(result = if (sizes.count { it == best } == 1) sizes.indexOf(best) else Board.DRAW)
                }
                return ns
            }
            1 -> {
                val ts = move.drop(1).map { it.toInt() }
                removeAll(ts)
                val ns = s.copy(hands = s.hands.with(seat, hand.toIntArray()), table = s.table + ts.sorted().toIntArray(),
                    opened = s.opened.with(seat, 1), played = true, stall = 0)
                return finish(ns)
            }
            2 -> {
                val m = move[1].toInt(); val t = move[2].toInt()
                removeAll(listOf(t))
                val ns = s.copy(hands = s.hands.with(seat, hand.toIntArray()), table = s.table.with(m, (s.table[m] + t).sortedArray()), played = true, stall = 0)
                return finish(ns)
            }
            else -> return next(s)
        }
    }

    override fun bot(s: RkState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? {
        val all = legal(s)
        if (all.isEmpty()) return null
        all.filter { it[0].toInt() == 1 }.maxWithOrNull(compareBy({ it.size }, { m -> m.drop(1).sumOf { rkNum(it.toInt()) } }))?.let { return it }
        all.firstOrNull { it[0].toInt() == 2 }?.let { return it }
        return all.last()
    }

    private fun tc(t: Int) = Tone.P0 + rkColor(t)

    override fun ui(s: RkState, viewer: Int, sel: Long, players: Int): Ui {
        val me = viewer.coerceIn(0, s.hands.size - 1)
        val can = s.result == Board.ONGOING && s.turn == me
        val secs = ArrayList<Section>()
        secs += Section(Lbl(Msg.TEXT, s = s.hands.indices.joinToString("  ") { "P${it + 1}:${s.hands[it].size}" } + "  🎴${s.deck.size - s.pos}"), 0, emptyList())
        s.table.forEachIndexed { i, m -> secs += Section(Lbl(Msg.TEXT, s = "#${i + 1}"), 0, m.map { UCell("${rkNum(it)}", tc(it), Bg.DARK) }) }
        val hand = s.hands[me]
        secs += Section(Lbl(Msg.HAND), 0, hand.mapIndexed { i, t -> UCell("${rkNum(t)}", tc(t), Bg.LIGHT, tog = if (can && i < 64) i else -1) })
        if (can) {
            val picked = hand.filterIndexed { i, _ -> i < 64 && (sel shr i) and 1L == 1L }.toIntArray()
            val acts = ArrayList<UCell>()
            val legal = legal(s)
            if (picked.size >= 3) {
                val mv = ByteArray(picked.size + 1) { i -> if (i == 0) 1 else picked.sortedArray()[i - 1].toByte() }
                if (legal.any { it.contentEquals(mv) }) acts += btn("▶", mv, Tone.GOOD)
            }
            if (picked.size == 1) for (m in s.table.indices) {
                val mv = cellMove(2, m, picked[0])
                if (legal.any { it.contentEquals(mv) }) acts += btn("+#${m + 1}", mv)
            }
            acts += if (s.played) btn("⏭", cellMove(3), Tone.WARN) else btn("🎴", cellMove(0), Tone.WARN)
            secs += Section(null, 0, acts)
        }
        return Ui(status(outcome(s), s.turn, me), secs)
    }
}

// ───────────────────────── 땅 사기 경주(보드 한 바퀴 놀이) ─────────────────────────
data class PrState(
    val pos: IntArray, val cash: IntArray, val owner: IntArray, val alive: IntArray, val turn: Int, val phase: Int,
    val rolls: Int, val round: Int, val seed: Int, val dice: Int = 0, val result: Int = Board.ONGOING,
)

object PropertyRace : NestGame<PrState> {
    override val id = 34
    override val version = 2
    override val minPlayers = 2
    override val maxPlayers = 4
    private const val SQ = 24
    internal const val MAX_ROUND = 40
    internal fun price(i: Int) = 60 + 10 * i
    private fun isProp(i: Int) = i != 0 && i != 6 && i != 12 && i != 18
    override val botPace = 900L

    override fun initial(seed: Int, players: Int) =
        PrState(IntArray(players), IntArray(players) { 700 }, IntArray(SQ) { -1 }, IntArray(players) { 1 }, 0, 0, 0, 0, seed)

    override fun turn(s: PrState) = if (s.result == Board.ONGOING) s.turn else -1
    override fun outcome(s: PrState) = if (s.result == Board.ONGOING) null else Outcome(s.result)
    private fun worth(s: PrState, p: Int) = s.cash[p] + (0 until SQ).filter { s.owner[it] == p }.sumOf { price(it) }

    override fun legal(s: PrState): List<ByteArray> {
        if (s.result != Board.ONGOING) return emptyList()
        return if (s.phase == 0) listOf(cellMove(0)) else if (s.cash[s.turn] >= price(s.pos[s.turn])) listOf(cellMove(1), cellMove(2)) else listOf(cellMove(2))
    }

    private fun endTurn(s: PrState): PrState {
        val n = s.pos.size
        if (s.alive.sum() <= 1) return s.copy(result = s.alive.indexOf(1))
        var t = s.turn; var r = s.round
        do { t = (t + 1) % n; if (t == 0) r++ } while (s.alive[t] == 0)
        if (r >= MAX_ROUND) {
            val top = (0 until n).filter { s.alive[it] == 1 }.maxOf { worth(s, it) }
            val best = (0 until n).filter { s.alive[it] == 1 && worth(s, it) == top }
            return s.copy(turn = t, round = r, phase = 0, result = if (best.size == 1) best[0] else Board.DRAW)
        }
        return s.copy(turn = t, round = r, phase = 0)
    }

    override fun apply(s: PrState, seat: Int, move: ByteArray): PrState? {
        if (s.result != Board.ONGOING || seat != s.turn || move.size != 1) return null
        if (legal(s).none { it.contentEquals(move) }) return null
        if (s.phase == 1) {
            if (move[0].toInt() == 1) {
                val sq = s.pos[seat]
                return endTurn(s.copy(cash = s.cash.with(seat, s.cash[seat] - price(sq)), owner = s.owner.with(sq, seat)))
            }
            return endTurn(s)
        }
        val d1 = pick(6, s.seed, s.rolls, 1) + 1
        val d2 = pick(6, s.seed, s.rolls, 2) + 1
        val np = s.pos[seat] + d1 + d2
        var cash = s.cash.with(seat, s.cash[seat] + if (np >= SQ) 100 else 0)
        val sq = np % SQ
        var ns = s.copy(pos = s.pos.with(seat, sq), cash = cash, rolls = s.rolls + 1, dice = d1 * 10 + d2)
        when {
            sq == 6 -> cash = cash.with(seat, cash[seat] - 100)
            sq == 18 -> cash = cash.with(seat, cash[seat] + 100)
            isProp(sq) && ns.owner[sq] == -1 -> { ns = ns.copy(cash = cash); return if (cash[seat] >= price(sq)) ns.copy(phase = 1) else endTurn(ns) }
            isProp(sq) && ns.owner[sq] != seat -> {
                val rent = price(sq) / 2
                val paid = minOf(rent, cash[seat])
                cash = cash.with(seat, cash[seat] - rent).with(ns.owner[sq], cash[ns.owner[sq]] + paid)
            }
        }
        ns = ns.copy(cash = cash)
        if (cash[seat] < 0) {
            val owner = ns.owner.map { if (it == seat) -1 else it }.toIntArray()
            ns = ns.copy(alive = ns.alive.with(seat, 0), owner = owner, cash = cash.with(seat, 0))
        }
        return endTurn(ns)
    }

    override fun bot(s: PrState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? {
        val all = legal(s)
        if (all.size < 2) return all.firstOrNull()
        val left = s.cash[seat] - price(s.pos[seat])
        return if (left >= 100 || (left >= 80 && rng.nextInt(3) == 0)) cellMove(1) else cellMove(2)
    }

    override fun ui(s: PrState, viewer: Int, sel: Long, players: Int): Ui {
        val me = viewer.coerceIn(0, s.pos.size - 1)
        val cells = (0 until SQ).map { i ->
            val here = s.pos.indices.filter { s.alive[it] == 1 && s.pos[it] == i }.joinToString("") { "①②③④"[it].toString() }
            val base = when (i) { 0 -> "🏁"; 6 -> "💸"; 12 -> "☕"; 18 -> "🎁"; else -> "${price(i)}" }
            val o = s.owner[i]
            UCell(if (here.isEmpty()) base else "$base\n$here", if (o >= 0) Tone.player(o) else Tone.NORMAL,
                if (here.isNotEmpty()) Bg.HI else Bg.LIGHT, fresh = here.isNotEmpty() && s.turn.let { s.pos[it] == i })
        }
        val secs = ArrayList<Section>()
        secs += Section(null, 6, cells)
        secs += Section(Lbl(Msg.TEXT, s = s.cash.indices.joinToString("  ") { "${"①②③④"[it]}${if (s.alive[it] == 1) s.cash[it] else "✕"}" } + if (s.dice > 0) "   🎲${s.dice / 10}+${s.dice % 10}" else ""), 0, emptyList())
        if (s.result == Board.ONGOING && s.turn == me) {
            secs += Section(null, 0, legal(s).map {
                when (it[0].toInt()) { 0 -> btn("🎲", it, Tone.GOOD); 1 -> btn("💰 ${price(s.pos[me])}", it, Tone.GOOD); else -> btn("⏭", it, Tone.WARN) }
            })
        }
        return Ui(status(outcome(s), s.turn, me), secs)
    }
}

// ───────────────────────── 영웅 결투(삼국류 단순화 카드 대결) ─────────────────────────
/** 카드 3종(공격·회피·회복)과 체력만 쓴다. 특정 작품의 인물·기술은 쓰지 않는다. */
data class HdState(
    val hp: IntArray, val hand: Array<IntArray>, val turn: Int, val phase: Int, val attacker: Int, val used: Boolean,
    val draws: Int, val round: Int, val seed: Int, val result: Int = Board.ONGOING,
    val lastEvent: Int = 0, val lastTarget: Int = -1,
)

object HeroDuel : NestGame<HdState> {
    override val id = 35
    override val version = 2
    override val minPlayers = 2
    override val maxPlayers = 4
    override val hidden = true
    private const val MAX_HP = 4
    private const val MAX_ROUND = 60
    /** 이 라운드(0부터)부터 라운드가 시작될 때마다 살아 있는 모두가 체력 1을 잃는다. */
    internal const val FATIGUE_ROUND = 20
    internal const val EVENT_FATIGUE = 3
    private const val HAND_CAP = 8

    private fun card(seed: Int, n: Int): Int { val k = pick(10, seed, n); return if (k < 5) 0 else if (k < 8) 1 else 2 }

    private fun drawN(hand: IntArray, seed: Int, from: Int, n: Int): Pair<IntArray, Int> {
        val h = hand.copyOf(); var d = from
        repeat(n) { val c = card(seed, d++); if (h.sum() < HAND_CAP) h[c]++ }
        return h to d
    }

    override fun initial(seed: Int, players: Int): HdState {
        var d = 0
        val hands = Array(players) { val (h, nd) = drawN(IntArray(3), seed, d, 4); d = nd; h }
        val (h0, d2) = drawN(hands[0], seed, d, 2)
        return HdState(IntArray(players) { MAX_HP }, hands.with(0, h0), 0, 0, 0, false, d2, 0, seed)
    }

    override fun turn(s: HdState) = if (s.result == Board.ONGOING) s.turn else -1
    override fun outcome(s: HdState) = if (s.result == Board.ONGOING) null else Outcome(s.result)

    override fun legal(s: HdState): List<ByteArray> {
        if (s.result != Board.ONGOING) return emptyList()
        val h = s.hand[s.turn]
        if (s.phase == 1) return (if (h[1] > 0) listOf(cellMove(1)) else emptyList()) + cellMove(2)
        val out = ArrayList<ByteArray>()
        if (!s.used && h[0] > 0) s.hp.indices.filter { it != s.turn && s.hp[it] > 0 }.forEach { out += cellMove(0, it) }
        if (h[2] > 0 && s.hp[s.turn] < MAX_HP) out += cellMove(3)
        out += cellMove(4)
        return out
    }

    private fun finishIfDone(s: HdState): HdState {
        val alive = s.hp.indices.filter { s.hp[it] > 0 }
        return if (alive.size <= 1) s.copy(result = alive.firstOrNull() ?: Board.DRAW) else s
    }

    override fun apply(s: HdState, seat: Int, move: ByteArray): HdState? {
        if (s.result != Board.ONGOING || seat != s.turn || move.isEmpty()) return null
        if (legal(s).none { it.contentEquals(move) }) return null
        val h = s.hand[seat].copyOf()
        if (s.phase == 1) {
            if (move[0].toInt() == 1) { h[1]--; return s.copy(hand = s.hand.with(seat, h), phase = 0, turn = s.attacker, lastEvent = 1, lastTarget = seat) }
            val hp = s.hp.with(seat, s.hp[seat] - 1)
            return finishIfDone(s.copy(hp = hp, phase = 0, turn = s.attacker, lastEvent = 2, lastTarget = seat))
        }
        when (move[0].toInt()) {
            0 -> { h[0]--; return s.copy(hand = s.hand.with(seat, h), used = true, phase = 1, attacker = seat, turn = move[1].toInt(), lastEvent = 0) }
            3 -> { h[2]--; return s.copy(hand = s.hand.with(seat, h), hp = s.hp.with(seat, s.hp[seat] + 1)) }
            else -> {
                val n = s.hp.size
                var t = seat; var r = s.round
                do { t = (t + 1) % n; if (t == 0) r++ } while (s.hp[t] <= 0)
                val tired = r > s.round && r >= FATIGUE_ROUND
                val hp = if (tired) IntArray(n) { maxOf(0, s.hp[it] - 1) } else s.hp
                if (hp.count { it > 0 } >= 2) while (hp[t] <= 0) t = (t + 1) % n
                val (nh, d) = drawN(s.hand[t], s.seed, s.draws, 2)
                val ns = finishIfDone(s.copy(hp = hp, hand = s.hand.with(t, nh), turn = t, used = false, draws = d, round = r, lastEvent = if (tired) EVENT_FATIGUE else 0, lastTarget = -1))
                if (ns.result == Board.ONGOING && r >= MAX_ROUND) return ns.copy(result = topOrDraw(hp))
                return ns
            }
        }
    }

    override fun bot(s: HdState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? {
        val all = legal(s)
        if (all.isEmpty()) return null
        if (s.phase == 1) return all.first()
        val heal = all.firstOrNull { it[0].toInt() == 3 }
        if (heal != null && s.hp[seat] <= 2) return heal
        val strikes = all.filter { it[0].toInt() == 0 }
        if (strikes.isNotEmpty()) return strikes.minByOrNull { s.hp[it[1].toInt()] }
        return heal ?: all.last()
    }

    override fun ui(s: HdState, viewer: Int, sel: Long, players: Int): Ui {
        val me = viewer.coerceIn(0, s.hp.size - 1)
        val secs = ArrayList<Section>()
        for (p in s.hp.indices) secs += Section(Lbl(Msg.TEXT, s = "${"①②③④"[p]} " + (if (s.hp[p] > 0) "❤".repeat(s.hp[p]) else "✕") + "  🃏${s.hand[p].sum()}"), 0, emptyList())
        val h = s.hand[me]
        secs += Section(Lbl(Msg.HAND), 0, listOf(txt("⚔×${h[0]}", Tone.BAD, Bg.LIGHT), txt("🛡×${h[1]}", Tone.P1, Bg.LIGHT), txt("💊×${h[2]}", Tone.GOOD, Bg.LIGHT)))
        if (s.result == Board.ONGOING && s.turn == me) {
            secs += Section(null, 0, legal(s).map {
                when (it[0].toInt()) {
                    0 -> btn("⚔→${"①②③④"[it[1].toInt()]}", it, Tone.BAD)
                    1 -> btn("🛡", it, Tone.GOOD)
                    2 -> btn("💔", it, Tone.WARN)
                    3 -> btn("💊", it, Tone.GOOD)
                    else -> btn("⏭", it, Tone.WARN)
                }
            })
        }
        return Ui(status(outcome(s), s.turn, me), secs)
    }
}
