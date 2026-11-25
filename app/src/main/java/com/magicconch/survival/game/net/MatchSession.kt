package com.magicconch.survival.game.net

import kotlin.random.Random

/** 승부 결과. [winner] 가 -1 이면 무승부. 여럿이 겨루는 게임은 [ranks] 에 자리별 순위(0이 1등)를 담는다. */
class Outcome(val winner: Int, val ranks: IntArray? = null)

/**
 * 순수 규칙. 같은 시드와 같은 수 목록이면 어느 기기에서나 같은 판이 나온다(결정적).
 * 수는 짧은 바이트열이며 해석은 각 게임이 정한다.
 * 카드 게임처럼 숨겨진 정보가 있어도 상태에는 모두 들어 있고, 화면이 자기 자리의 것만 보여 준다(고지식한 방식).
 */
interface NestRules<S> {
    val id: Int
    /** 규칙이 바뀌어 옛 기기와 판이 어긋날 수 있을 때 올린다. 다르면 같은 판에 들어오지 못한다. */
    val version: Int
    val minPlayers: Int
    val maxPlayers: Int
    /** 차례 없이 모두가 동시에 두는 게임(경주형). 이때 [apply] 는 수의 도착 순서와 상관없이 같은 결과여야 한다. */
    val simultaneous: Boolean get() = false

    fun initial(seed: Int, players: Int): S
    /** 지금 둘 차례의 자리. 끝난 판이면 -1. 동시 게임은 [ANY]. */
    fun turn(s: S): Int
    /** 반칙이면 null. */
    fun apply(s: S, seat: Int, move: ByteArray): S?
    fun outcome(s: S): Outcome?
    /** 지금 차례가 둘 수 있는 수 전부. */
    fun legal(s: S): List<ByteArray>
    /** [seat] 가 둘 수 있는 수. 동시 게임은 이것을 재정의한다. */
    fun legalFor(s: S, seat: Int): List<ByteArray> = if (turn(s) == seat) legal(s) else emptyList()
    /** [seat] 쪽에서 본 판의 유리한 정도(클수록 유리). 두 사람이 겨루는 게임의 탐색에 쓴다. */
    fun evaluate(s: S, seat: Int): Int = 0

    /** 컴퓨터의 수. 기본은 두 사람 게임이면 알파-베타, 아니면 무작위 합법 수. 절전 중에는 [depth]·[nodes] 가 줄어든다. */
    fun bot(s: S, seat: Int, rng: Random, depth: Int, nodes: Int): ByteArray? =
        if (minPlayers == 2 && maxPlayers == 2 && !simultaneous) NestBot.choose(this, s, seat, depth, nodes, rng)
        else legalFor(s, seat).let { if (it.isEmpty()) null else it[rng.nextInt(it.size)] }

    companion object {
        const val ANY = -2
    }
}

/** 알파-베타 탐색. [maxNodes] 로 계산량을 묶어 절전 중에는 얕고 가볍게 둔다. */
object NestBot {
    fun <S> choose(rules: NestRules<S>, s: S, seat: Int, depth: Int, maxNodes: Int = 40_000, rng: Random? = null): ByteArray? {
        val moves = rules.legal(s)
        if (moves.isEmpty()) return null
        var nodes = 0
        fun search(st: S, d: Int, alpha0: Int, beta: Int): Int {
            // 끝난 판은 남은 깊이만큼 가산해 빨리 이기고 늦게 지는 수를 고른다.
            rules.outcome(st)?.let { val e = rules.evaluate(st, seat); return e + Integer.signum(e) * d }
            if (d == 0 || ++nodes > maxNodes) return rules.evaluate(st, seat)
            val turn = rules.turn(st)
            val maximizing = turn == seat
            var alpha = alpha0
            var best = if (maximizing) Int.MIN_VALUE else Int.MAX_VALUE
            var hi = beta
            for (m in rules.legal(st)) {
                val next = rules.apply(st, turn, m) ?: continue
                val v = search(next, d - 1, alpha, hi)
                if (maximizing) { if (v > best) best = v; if (best > alpha) alpha = best }
                else { if (v < best) best = v; if (best < hi) hi = best }
                if (alpha >= hi) break
            }
            return if (best == Int.MIN_VALUE || best == Int.MAX_VALUE) rules.evaluate(st, seat) else best
        }
        val best = ArrayList<ByteArray>()
        var bestScore = Int.MIN_VALUE
        for (m in moves) {
            val next = rules.apply(s, seat, m) ?: continue
            val v = search(next, depth - 1, Int.MIN_VALUE, Int.MAX_VALUE)
            if (v > bestScore) { bestScore = v; best.clear() }
            if (v == bestScore) best += m
        }
        return if (best.isEmpty()) moves[0] else if (rng == null) best[0] else best[rng.nextInt(best.size)]
    }
}

/**
 * 한 판의 수 기록을 들고 있는 결정적 동기화기. 네트워크는 모른다 — 보낼 신호를 돌려줄 뿐이다.
 *
 * 신호는 보관되지 않으므로 유실될 수 있다. 그래서
 *  - 수마다 0부터 이어지는 번호를 붙이고, 번호가 건너뛰면 [GameCodec.Sync] 로 빠진 수를 요청하며,
 *  - 건너뛰어 먼저 도착한 수는 [MAX_AHEAD] 개까지 쌓아 두었다가 이어 붙인다.
 * 동시 게임은 자리별로 번호를 매겨 [GameCodec.SyncSeat] 로 자리별로 요청하고, 주기적으로 내 최근 수도 다시 보낸다.
 * 생존 신호의 지문이 같은 개수에서 다르면 판이 갈라진 것이다.
 */
class MatchSession<S>(
    val rules: NestRules<S>,
    val match: Int,
    val seed: Int,
    val players: Int,
    /** 한 폰을 번갈아 쓰는 모드에서는 차례마다 바뀐다. */
    var mySeat: Int,
) {
    var state: S = rules.initial(seed, players)
        private set
    private val log = ArrayList<Pair<Int, ByteArray>>()
    private val ahead = HashMap<Int, GameCodec.Move>()
    private val seatCount = IntArray(players)
    private val seatAhead = Array(players) { HashMap<Int, GameCodec.Move>() }
    private val sim = rules.simultaneous
    /** 생존 신호로 들은 가장 큰 수 개수. 내가 이보다 적으면 따라잡기 전에는 두지 않는다. */
    private var knownCount = 0
    private val knownSeat = IntArray(players)
    /** 이 번호까지는 이미 요청했다. 받은 수마다 다시 요청하지 않게 한다. */
    private var requestedTo = 0
    private val seatRequestedTo = IntArray(players)
    private var print = 17
    private val seatPrint = IntArray(players) { 17 }

    val moveCount: Int get() = log.size
    val moves: List<Pair<Int, ByteArray>> get() = log
    val outcome: Outcome? get() = rules.outcome(state)
    val myTurn: Boolean get() = outcome == null && rules.turn(state).let { it == mySeat || (sim && it == NestRules.ANY) }

    /** 내가 둔다. 내 차례가 아니거나 반칙이면 null, 아니면 퍼뜨릴 신호. */
    fun play(move: ByteArray): GameCodec.Move? {
        if (!myTurn || move.size > GameCodec.MAX_PAYLOAD || mySeat !in 0 until players || behind(mySeat)) return null
        val next = rules.apply(state, mySeat, move) ?: return null
        val msg = GameCodec.Move(match, if (sim) seatCount[mySeat] else log.size, mySeat, move)
        record(mySeat, move)
        state = next
        return msg
    }

    /** 받은 수를 반영한다. 돌려주는 값은 답으로 보낼 신호(빠진 수를 요청하는 SYNC)이거나 null. */
    fun receive(m: GameCodec.Move): GameCodec.Msg? {
        if (m.match != match || m.seat !in 0 until players) return null
        if (sim) {
            val seat = m.seat
            val have = seatCount[seat]
            return when {
                m.index < have -> null
                m.index == have -> {
                    accept(m)
                    while (true) accept(seatAhead[seat].remove(seatCount[seat]) ?: break)
                    if (seatCount[seat] < knownSeat[seat] && seatCount[seat] >= seatRequestedTo[seat]) requestSeat(seat) else null
                }
                outcome != null -> null
                m.index - have > MAX_AHEAD -> requestSeat(seat)
                else -> { seatAhead[seat][m.index] = m; requestSeat(seat) }
            }
        }
        return when {
            m.index < log.size -> null // 이미 아는 수
            m.index == log.size -> {
                accept(m)
                drain()
                if (log.size < knownCount && log.size >= requestedTo) requestAll() else null
            }
            m.index - log.size > MAX_AHEAD -> requestAll()
            else -> { ahead[m.index] = m; requestAll() }
        }
    }

    private fun requestAll(): GameCodec.Sync {
        requestedTo = log.size + SYNC_BATCH
        return GameCodec.Sync(match, log.size)
    }

    private fun requestSeat(seat: Int): GameCodec.SyncSeat {
        seatRequestedTo[seat] = seatCount[seat] + SYNC_BATCH
        return GameCodec.SyncSeat(match, seat, seatCount[seat])
    }

    private fun record(seat: Int, move: ByteArray) {
        log += seat to move
        seatCount[seat]++
        print = mix(print, seat, move)
        seatPrint[seat] = mix(seatPrint[seat], seat, move)
    }

    private fun mix(h: Int, seat: Int, move: ByteArray): Int = 31 * move.fold(31 * h + seat) { a, b -> 31 * a + b } + move.size

    private fun accept(m: GameCodec.Move) {
        if (!sim && rules.turn(state) != m.seat) return
        if (sim && rules.outcome(state) != null) return
        val next = runCatching { rules.apply(state, m.seat, m.payload) }.getOrNull() ?: return
        record(m.seat, m.payload)
        state = next
    }

    private fun drain() {
        while (true) accept(ahead.remove(log.size) ?: return)
    }

    /** SYNC 요청에 답할 수들. 한 번에 [SYNC_BATCH] 개까지만 보내 병목을 막는다. */
    fun answer(s: GameCodec.Sync): List<GameCodec.Move> {
        if (sim || s.match != match || s.from < 0 || s.from >= log.size) return emptyList()
        return (s.from until minOf(log.size, s.from + SYNC_BATCH)).map { GameCodec.Move(match, it, log[it].first, log[it].second) }
    }

    /** 동시 게임의 자리별 요청에 답할 수들. 끝난 판에서도 답한다. */
    fun answerSeat(s: GameCodec.SyncSeat): List<GameCodec.Move> {
        if (!sim || s.match != match || s.seat !in 0 until players) return emptyList()
        val own = log.filter { it.first == s.seat }
        if (s.from < 0 || s.from >= own.size) return emptyList()
        return (s.from until minOf(own.size, s.from + SYNC_BATCH)).map { GameCodec.Move(match, it, s.seat, own[it].second) }
    }

    /** 동시 게임에서 [seats] 가 둔 수를 번호와 함께 다시 보낼 목록. */
    fun resend(seats: Collection<Int>): List<GameCodec.Move> {
        val counter = IntArray(players)
        val out = ArrayList<GameCodec.Move>()
        for ((seat, payload) in log) {
            if (seat in seats) out += GameCodec.Move(match, counter[seat], seat, payload)
            counter[seat]++
        }
        return out.takeLast(RESEND_MAX)
    }

    /** 느슨한 주기로 보내는 생존 신호. 마지막 수를 놓친 쪽이 이것으로 알아챈다. */
    fun beat() = GameCodec.Beat(match, log.size, fingerprint(), if (sim) seatCount.copyOf() else null)

    private fun fingerprint(): Int = if (sim) seatPrint.fold(17) { a, v -> 31 * a + v } else print

    /** 내가 들은 것보다 그 자리의 수(차례제는 전체 수)를 덜 가졌는가. */
    fun behind(seat: Int): Boolean =
        if (sim) seat in 0 until players && knownSeat[seat] > seatCount[seat] else knownCount > log.size

    /** 생존 신호로 알게 된 빠진 수의 요청들. */
    fun requests(b: GameCodec.Beat): List<GameCodec.Msg> {
        if (b.match != match) return emptyList()
        if (!sim) {
            knownCount = maxOf(knownCount, b.count)
            return if (b.count > log.size) listOf(requestAll()) else emptyList()
        }
        val counts = b.seatCounts?.takeIf { it.size == players } ?: return emptyList()
        for (seat in 0 until players) knownSeat[seat] = maxOf(knownSeat[seat], counts[seat])
        if (outcome != null) return emptyList()
        return (0 until players).filter { counts[it] > seatCount[it] }.map { requestSeat(it) }
    }

    fun onBeat(b: GameCodec.Beat): GameCodec.Msg? = requests(b).firstOrNull()

    /** 같은 수 개수인데 수 내용이 다른가. 그러면 판이 갈라졌다. */
    fun diverged(b: GameCodec.Beat): Boolean =
        b.match == match && b.count == log.size && b.print != fingerprint() &&
            (!sim || b.seatCounts?.contentEquals(seatCount) == true)

    companion object {
        const val MAX_AHEAD = 32
        const val SYNC_BATCH = 8
        const val RESEND_MAX = 6
    }
}
