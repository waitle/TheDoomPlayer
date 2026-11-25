package com.magicconch.survival.game.nest

import com.magicconch.survival.game.net.Outcome
import kotlin.random.Random

/**
 * 마작 4인(한 판). 패는 종류 번호(0~8 만, 9~17 통, 18~26 삭, 27~30 바람, 31~33 삼원)로만 다루므로 수가 한 바이트다.
 * 단순화: 한 판에 첫 화료가 나면 끝난다(연속 판·점수 정산 없음), 가림은 보여 줄 때만 한다. 손패에서 직접 하는 암깡·가깡은 없다.
 * 광동식: 숫자·바람·삼원 136장, 치(순서 가져오기)·퐁·깡·론·쯔모 가능, 모든 패 모양 허용(패 값은 번 수로 단순 계산).
 * 사천식: 숫자 3종 108장, 먼저 버릴 "빠질 무늬"를 정하고(남은 그 무늬 패를 먼저 버려야 함), 치 없음, 그 무늬가 손에 있으면 화료 불가.
 */
data class MjState(
    val hands: Array<IntArray>, val melds: Array<IntArray>, val wall: IntArray, val pos: Int, val tail: Int,
    val discards: IntArray, val lastTile: Int, val lastBy: Int, val phase: Int, val turn: Int, val queue: IntArray,
    val lack: IntArray, val sichuan: Boolean, val seed: Int,
    val result: Int = Board.ONGOING, val score: Int = 0,
    /** discards 와 같은 순서로 버린 사람. 화면 표시용. */
    val discBy: IntArray = IntArray(0),
)

internal const val PH_LACK = 0
internal const val PH_DISCARD = 1
private const val PH_CLAIM = 2

internal const val M_WIN = 250
internal const val M_PONG = 251
internal const val M_KONG = 252
internal const val M_PASS = 254
private const val M_CHOW = 240 // 240+k

internal fun suitOfType(t: Int) = if (t < 27) t / 9 else 3
internal fun tileText(t: Int): String = when {
    t < 9 -> "${t + 1}萬"
    t < 18 -> "${t - 8}筒"
    t < 27 -> "${t - 17}條"
    t < 31 -> "東南西北"[t - 27].toString()
    else -> "中發白"[t - 31].toString()
}

private fun toneOf(t: Int) = when (suitOfType(t)) { 0 -> Tone.P0; 1 -> Tone.P1; 2 -> Tone.P3; else -> if (t >= 31) Tone.WARN else Tone.NORMAL }

private fun decomposes(c: IntArray, from: Int): Boolean {
    var i = from
    while (i < 34 && c[i] == 0) i++
    if (i == 34) return true
    if (c[i] >= 3) { c[i] -= 3; val ok = decomposes(c, i); c[i] += 3; if (ok) return true }
    if (i < 27 && i % 9 <= 6 && c[i + 1] > 0 && c[i + 2] > 0) {
        c[i]--; c[i + 1]--; c[i + 2]--
        val ok = decomposes(c, i)
        c[i]++; c[i + 1]++; c[i + 2]++
        if (ok) return true
    }
    return false
}

private fun tripletsOnly(c: IntArray, from: Int): Boolean {
    var i = from
    while (i < 34 && c[i] == 0) i++
    if (i == 34) return true
    if (c[i] == 3) { c[i] = 0; val ok = tripletsOnly(c, i); c[i] = 3; return ok }
    return false
}

internal fun mjComplete(counts: IntArray, meldN: Int): Boolean {
    if (meldN == 0 && counts.sum() == 14 && counts.count { it == 2 } == 7) return true
    for (p in 0 until 34) if (counts[p] >= 2) {
        counts[p] -= 2
        val ok = decomposes(counts, 0)
        counts[p] += 2
        if (ok) return true
    }
    return false
}

private fun countsOf(h: IntArray) = IntArray(34).also { c -> h.forEach { c[it]++ } }

object MahjongGuang : MjRules(false, 31)
object MahjongSi : MjRules(true, 32)

abstract class MjRules(private val si: Boolean, override val id: Int) : NestGame<MjState> {
    override val version = 1
    override val minPlayers = 4
    override val maxPlayers = 4
    override val hidden = true
    override val botPace = 700L

    override fun initial(seed: Int, players: Int): MjState {
        val kinds = if (si) 27 else 34
        val base = IntArray(kinds * 4) { it / 4 }
        val perm = shuffledIdx(base.size, seed)
        val wall = IntArray(base.size) { base[perm[it]] }
        val hands = Array(4) { p -> IntArray(13) { wall[p * 13 + it] }.sortedArray() }
        val s = MjState(hands, Array(4) { IntArray(0) }, wall, 52, wall.size - (if (si) 0 else 14), IntArray(0), -1, -1,
            if (si) PH_LACK else PH_DISCARD, 0, IntArray(0), IntArray(4) { -1 }, si, seed)
        return if (si) s else draw(s, 0)
    }

    /** [seat] 가 한 장 뽑아 버릴 차례가 된다. 패가 바닥나면 유국. */
    private fun draw(s: MjState, seat: Int): MjState {
        if (s.pos >= s.tail) return s.copy(result = Board.DRAW, turn = seat)
        val h = (s.hands[seat] + s.wall[s.pos]).sortedArray()
        return s.copy(hands = s.hands.with(seat, h), pos = s.pos + 1, phase = PH_DISCARD, turn = seat, queue = IntArray(0), lastTile = -1)
    }

    override fun turn(s: MjState) = if (s.result == Board.ONGOING) s.turn else -1
    override fun outcome(s: MjState) = if (s.result == Board.ONGOING) null else Outcome(s.result)

    private fun lackOk(s: MjState, seat: Int, hand: IntArray) = !s.sichuan || hand.none { suitOfType(it) == s.lack[seat] }

    private fun canWin(s: MjState, seat: Int, hand: IntArray) = lackOk(s, seat, hand) && mjComplete(countsOf(hand), s.melds[seat].size)

    /** 13장 꼴 손패가 기다리는 패. 손패와 내 묶음에서 이미 4장이 보이는 패는 뺀다. */
    internal fun waits(s: MjState, seat: Int, hand: IntArray): List<Int> {
        if (hand.size % 3 != 1) return emptyList()
        val seen = countsOf(hand)
        for (m in s.melds[seat]) {
            val t = m % 64
            val tiles = when (m / 64) { 0 -> listOf(t, t + 1, t + 2); 1 -> listOf(t, t, t); else -> listOf(t, t, t, t) }
            for (x in tiles) seen[x]++
        }
        val kinds = if (si) 27 else 34
        return (0 until kinds).filter { seen[it] < 4 && canWin(s, seat, hand + it) }
    }

    private fun fan(s: MjState, seat: Int, hand: IntArray, tsumo: Boolean): Int {
        var f = 1
        val all = hand.toList() + s.melds[seat].flatMap { m -> val t = m % 64; when (m / 64) { 0 -> listOf(t, t + 1, t + 2); 1 -> listOf(t, t, t); else -> listOf(t, t, t, t) } }
        val suits = all.map { suitOfType(it) }.toSet()
        val honors = suits.contains(3)
        val numeric = suits - 3
        if (numeric.size == 1 && !honors) f *= 4 else if (numeric.size == 1 && honors) f *= 2
        val c = countsOf(hand)
        if (s.melds[seat].all { it / 64 >= 1 }) {
            val pair = (0 until 34).firstOrNull { c[it] >= 2 && run { c[it] -= 2; val ok = tripletsOnly(c, 0); c[it] += 2; ok } }
            if (pair != null) f *= 2
        }
        if (s.melds[seat].isEmpty() && hand.size == 14 && c.count { it == 2 } == 7) f *= 2
        if (tsumo) f *= 2
        return f
    }

    private fun chowOptions(h: IntArray, t: Int): List<Int> {
        if (si || t >= 27) return emptyList()
        val c = countsOf(h)
        val r = t % 9
        val out = ArrayList<Int>()
        if (r >= 2 && c[t - 2] > 0 && c[t - 1] > 0) out += 0
        if (r in 1..7 && c[t - 1] > 0 && c[t + 1] > 0) out += 1
        if (r <= 6 && c[t + 1] > 0 && c[t + 2] > 0) out += 2
        return out
    }

    private fun buildQueue(s: MjState, by: Int, t: Int): IntArray {
        val q = ArrayList<Int>()
        for (k in 1..3) { val p = (by + k) % 4; if (canWin(s, p, s.hands[p] + t)) q += 0 * 4 + p }
        for (k in 1..3) {
            val p = (by + k) % 4
            if (s.hands[p].count { it == t } >= 2 && !(s.sichuan && suitOfType(t) == s.lack[p])) q += 1 * 4 + p
        }
        val next = (by + 1) % 4
        if (chowOptions(s.hands[next], t).isNotEmpty()) q += 2 * 4 + next
        return q.toIntArray()
    }

    override fun legal(s: MjState): List<ByteArray> {
        if (s.result != Board.ONGOING) return emptyList()
        val seat = s.turn
        when (s.phase) {
            PH_LACK -> return (0..2).map { cellMove(it) }
            PH_DISCARD -> {
                val h = s.hands[seat]
                val out = ArrayList<ByteArray>()
                if (canWin(s, seat, h)) out += cellMove(M_WIN)
                val forced = if (s.sichuan) h.filter { suitOfType(it) == s.lack[seat] }.toSet() else emptySet()
                (if (forced.isNotEmpty()) forced else h.toSet()).forEach { out += cellMove(it) }
                return out
            }
            else -> {
                val tier = s.queue[0] / 4
                val t = s.lastTile
                val out = ArrayList<ByteArray>()
                when (tier) {
                    0 -> out += cellMove(M_WIN)
                    1 -> { out += cellMove(M_PONG); if (s.hands[seat].count { it == t } >= 3) out += cellMove(M_KONG) }
                    else -> chowOptions(s.hands[seat], t).forEach { out += cellMove(M_CHOW + it) }
                }
                out += cellMove(M_PASS)
                return out
            }
        }
    }

    override fun apply(s: MjState, seat: Int, move: ByteArray): MjState? {
        if (s.result != Board.ONGOING || seat != s.turn || move.size != 1) return null
        val m = move[0].toInt() and 0xFF
        if (legal(s).none { (it[0].toInt() and 0xFF) == m }) return null
        when (s.phase) {
            PH_LACK -> {
                val lack = s.lack.with(seat, m)
                return if (seat < 3) s.copy(lack = lack, turn = seat + 1) else draw(s.copy(lack = lack), 0)
            }
            PH_DISCARD -> {
                if (m == M_WIN) return s.copy(result = seat, score = fan(s, seat, s.hands[seat], true))
                val h = s.hands[seat].toMutableList().also { it.remove(m) }.toIntArray()
                val ns = s.copy(hands = s.hands.with(seat, h), discards = s.discards + m, discBy = s.discBy + seat, lastTile = m, lastBy = seat)
                val q = buildQueue(ns, seat, m)
                return if (q.isEmpty()) draw(ns, (seat + 1) % 4) else ns.copy(phase = PH_CLAIM, turn = q[0] % 4, queue = q)
            }
            else -> {
                val t = s.lastTile
                if (m == M_PASS) {
                    val q = s.queue.copyOfRange(1, s.queue.size)
                    return if (q.isEmpty()) draw(s.copy(queue = q), (s.lastBy + 1) % 4) else s.copy(turn = q[0] % 4, queue = q)
                }
                if (m == M_WIN) return s.copy(result = seat, score = fan(s, seat, s.hands[seat] + t, false))
                val h = s.hands[seat].toMutableList()
                val meld: Int
                if (m == M_PONG || m == M_KONG) {
                    val k = if (m == M_PONG) 2 else 3
                    repeat(k) { h.remove(t) }
                    meld = (if (m == M_PONG) 1 else 2) * 64 + t
                } else {
                    val kind = m - M_CHOW
                    val start = t - 2 + kind
                    for (x in start..start + 2) if (x != t) h.remove(x)
                    meld = 0 * 64 + start
                }
                val ns = s.copy(hands = s.hands.with(seat, h.toIntArray()), melds = s.melds.with(seat, s.melds[seat] + meld), lastTile = -1, queue = IntArray(0),
                    discards = s.discards.copyOf(s.discards.size - 1), discBy = s.discBy.copyOf(s.discBy.size - 1), lastBy = -1)
                return if (m == M_KONG) draw(ns, seat) else ns.copy(phase = PH_DISCARD, turn = seat)
            }
        }
    }

    override fun bot(s: MjState, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? {
        val all = legal(s)
        if (all.isEmpty()) return null
        fun has(b: Int) = all.firstOrNull { (it[0].toInt() and 0xFF) == b }
        has(M_WIN)?.let { return it }
        when (s.phase) {
            PH_LACK -> {
                // 장수만이 아니라 쌍·이웃 패까지 따져 가장 쓸모없는 무늬를 버린다.
                val c = countsOf(s.hands[seat])
                fun worth(suit: Int) = (0 until 9).sumOf { r ->
                    val t = suit * 9 + r
                    c[t] * 2 + (if (c[t] >= 2) 2 else 0) + (if (r < 8 && c[t] > 0 && c[t + 1] > 0) 1 else 0)
                }
                return cellMove((0..2).minByOrNull { worth(it) }!!)
            }
            PH_CLAIM -> {
                // 이미 텐파이면 손 모양을 깨지 않는다.
                if (waits(s, seat, s.hands[seat]).isNotEmpty()) return has(M_PASS)
                has(M_KONG)?.let { return it }
                has(M_PONG)?.let {
                    val t = s.lastTile
                    val c = countsOf(s.hands[seat])
                    val inRun = t < 27 && ((t % 9 >= 1 && c[t - 1] > 0) || (t % 9 <= 7 && c[t + 1] > 0))
                    val odds = when { t >= 27 -> 9; s.sichuan -> 8; inRun -> 3; else -> 7 }
                    if (rng.nextInt(10) < odds) return it
                }
                all.firstOrNull { (it[0].toInt() and 0xFF) in M_CHOW..M_CHOW + 2 }?.let { if (rng.nextInt(10) < 3) return it }
                return has(M_PASS)
            }
        }
        val c = countsOf(s.hands[seat])
        fun keep(t: Int): Double {
            var v = c[t] * 3.0
            if (t >= 27 && c[t] == 1) v -= 2.0
            if (t < 27) {
                val r = t % 9
                if (r >= 1) v += c[t - 1] * 1.5
                if (r <= 7) v += c[t + 1] * 1.5
                if (r >= 2) v += c[t - 2] * 0.7
                if (r <= 6) v += c[t + 2] * 0.7
            }
            return v
        }
        return all.filter { (it[0].toInt() and 0xFF) < 34 }.minByOrNull { keep(it[0].toInt() and 0xFF) + rng.nextDouble() * 0.4 }
    }

    private fun meldCells(m: Int): List<UCell> {
        val t = m % 64
        val ts = when (m / 64) { 0 -> listOf(t, t + 1, t + 2); 1 -> listOf(t, t, t); else -> listOf(t, t, t, t) }
        return ts.map { UCell(tileText(it), toneOf(it), Bg.DARK) }
    }

    override fun ui(s: MjState, viewer: Int, sel: Long, players: Int): Ui {
        val me = viewer.coerceIn(0, 3)
        val can = s.result == Board.ONGOING && s.turn == me
        val secs = ArrayList<Section>()
        if (s.phase == PH_LACK && s.result == Board.ONGOING) {
            secs += Section(Lbl(Msg.HAND), 0, s.hands[me].map { UCell(tileText(it), toneOf(it), Bg.LIGHT) })
            if (can) secs += Section(Lbl(Msg.CHOOSE), 0, listOf("萬", "筒", "條").mapIndexed { i, t -> btn("✕ $t", cellMove(i), Tone.player(if (i == 2) 3 else i)) })
            return Ui(status(outcome(s), s.turn, me), secs)
        }
        val ok = if (can) legal(s) else emptyList()
        val discardable = ok.map { it[0].toInt() and 0xFF }.filter { it < 34 }.toSet()
        val pile = s.discards.takeLast(14).mapIndexed { i, t -> UCell(tileText(t), toneOf(t), Bg.HI, fresh = i == 13 && s.lastTile == t) }
        secs += Section(Lbl(Msg.TABLE), 0, pile)
        for (p in 0 until 4) if (s.melds[p].isNotEmpty()) secs += Section(Lbl(Msg.TURN, p), 0, s.melds[p].flatMap { meldCells(it) })
        val hand = s.hands[me].map { UCell(tileText(it), toneOf(it), Bg.LIGHT, move = if (s.phase == PH_DISCARD && it in discardable) cellMove(it) else null) }
        secs += Section(Lbl(Msg.HAND), 0, hand)
        val acts = ArrayList<UCell>()
        for (m in ok) {
            val b = m[0].toInt() and 0xFF
            if (b >= 34) acts += when (b) {
                M_WIN -> btn("胡", m, Tone.GOOD)
                M_PONG -> btn("碰", m)
                M_KONG -> btn("槓", m)
                M_PASS -> btn("⏭", m, Tone.WARN)
                else -> btn("吃${b - M_CHOW + 1}", m)
            }
        }
        if (s.phase == PH_CLAIM && s.lastTile >= 0) secs += Section(null, 0, listOf(txt(tileText(s.lastTile), toneOf(s.lastTile), Bg.HI)))
        if (acts.isNotEmpty()) secs += Section(null, 0, acts)
        if (s.sichuan) secs += Section(Lbl(Msg.TEXT, s = "✕ " + s.lack.joinToString(" ") { if (it < 0) "?" else "萬筒條"[it].toString() }), 0, emptyList())
        if (s.result >= 0) secs += Section(Lbl(Msg.SCORE, s.result, s.score), 0, emptyList())
        return Ui(status(outcome(s), s.turn, me), secs)
    }
}
