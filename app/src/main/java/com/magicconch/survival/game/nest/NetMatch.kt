package com.magicconch.survival.game.nest

import com.magicconch.survival.game.net.GameCodec
import com.magicconch.survival.game.net.MatchSession
import com.magicconch.survival.game.net.Outcome
import kotlin.random.Random

/** 참가자 쪽에서 본 대기방 연결 상태. */
enum class LobbyLink {
    /** 방장의 응답을 아직 못 들음. */
    SEARCHING,
    /** 방장을 찾았고 자리를 기다리는 중. */
    JOINING,
    /** 자리를 받았고 방장과 통신 중(방장 자신도 이 상태). */
    CONNECTED,
    /** 자리를 받았지만 방장이 한동안 조용함. */
    HOST_SILENT,
    /** 자리가 없거나 이미 시작한 판. */
    NO_SEAT,
    /** 방장이 대기방을 닫음. */
    CLOSED,
    /** 방장과 앱 버전(또는 게임 규칙 버전)이 달라 들어갈 수 없음. */
    VERSION_MISMATCH,
}

/** 화면에 보여 줄 한 자리. [silentMs] 는 마지막 신호 뒤 지난 시간. */
class SeatView(val seat: Int, val hash: Int, val bot: Boolean, val me: Boolean, val host: Boolean, val left: Boolean, val silentMs: Long)

/**
 * 블루투스(메시) 대전 한 판의 대기방·자리·동기화·이탈·다시하기. 안드로이드와 메시를 모르는 순수 클래스라 JVM 에서 시험한다.
 * [send] 가 신호를 방에 내보낸다. 신호는 보관되지 않으므로 [beat] 를 느슨한 주기로 불러 유실을 메운다.
 *
 * 흐름: 방장이 대기방을 열고(OPEN 되풀이) → 참가자가 판 번호로 JOIN → 방장이 ROSTER 로 자리 전체를 알림
 * → 방장이 START → 모두 같은 시드로 같은 판을 만들고 수(MOVE)만 주고받는다.
 * 수는 자리의 주인이 보낸 것만 받는다. 컴퓨터 자리는 방장이 둔다.
 *
 * 나가기: 판이 끝나기 전에 사람이 혼자 남으면 그 사람의 판정승이다. 사람이 둘 이상 남으면 나간 자리를 컴퓨터가 잇고,
 * 방장이 나갔다면 남은 사람 중 가장 앞자리가 방장이 된다. 모두가 같은 규칙으로 정하므로 따로 알리지 않는다.
 * 다시하기: 남은 사람이 모두 누르면 방장이 새 판 번호로 옮긴다. 혼자 남았으면 새 대기방으로 돌아간다.
 */
class NetMatch<S>(
    val game: NestGame<S>,
    host: Boolean,
    private val myHash: Int,
    private val now: () -> Long = System::currentTimeMillis,
    private val send: (GameCodec.Msg) -> Unit,
) {
    var isHost = host
        private set
    var match = 0
        private set
    var seed = 0
        private set
    var mySeat = -1
        private set
    var session: MatchSession<S>? = null
        private set

    /** 판정승한 자리. 없으면 -1. */
    var forfeitWinner = -1
        private set

    /** 내가 연결이 끊겨 기권 처리되었는가. */
    var removed = false
        private set

    /** 수 내용이 기기끼리 달라져 판을 무효로 끝냈는가. */
    var desynced = false
        private set

    /** 방금 나간 자리들(화면 안내용). */
    private val left = HashSet<Int>()
    /** 나가서 컴퓨터가 잇는 자리. 다시하기 때 빠진다. */
    private val replaced = HashSet<Int>()

    /** 자리 → 주인 해시. 컴퓨터 자리의 값은 쓰지 않는다. */
    private val owner = HashMap<Int, Int>()
    private val bots = HashSet<Int>()
    private val lastSeen = HashMap<Int, Long>()
    private val votes = HashSet<Int>()
    private var startPlayers = 0
    private var hostHash = 0
    private var heardHost = false
    private var rosterSeen = false
    private var startSeen = false
    private var closed = false
    private var voted = false
    private var joinedAt = 0L
    private var lateBeats = 0
    private var prevMatch = 0
    private var startRoster = 0
    private var lastBeat = 0L
    private var replacedAt = 0L
    private var versionMismatch = false
    /** 방장이 확정한 동시 게임 승자. [NO_RESULT] 이면 아직 없음. */
    private var resultWinner = NO_RESULT
    private var resultSent = false
    private var progressCount = -1
    private var progressAt = 0L
    /** 인계 뒤에 사람별로 들은 수 개수. */
    private val beatsSinceReplace = HashMap<Int, Int>()
    private val syncSentAt = HashMap<Int, Long>()
    private val reLeaveAt = HashMap<Int, Long>()

    val seatCount: Int get() = owner.size
    val started: Boolean get() = session != null
    val botSeats: Set<Int> get() = bots
    fun isBot(seat: Int) = seat in bots
    fun isMine(seat: Int) = !removed && (seat == mySeat || (isHost && seat in bots))
    fun ownerOf(seat: Int): Int? = owner[seat]

    /** 판이 끝났는가(규칙으로든 판정승으로든). */
    val finished: Boolean get() = session.let { s -> s != null && (s.outcome != null || forfeitWinner >= 0 || desynced || resultWinner != NO_RESULT) }

    /** 화면에 보일 결과. 동시 게임은 방장이 확정한 승자가 내 기기의 판단보다 우선한다. */
    val outcome: Outcome? get() {
        val local = session?.outcome
        return if (resultWinner == NO_RESULT || local?.winner == resultWinner) local else Outcome(resultWinner)
    }

    private fun humans(): List<Int> = owner.keys.filter { it !in bots && it !in left }.sorted()

    /** 판이 끝난 뒤 다시하기를 누른 사람 수와 남은 사람 수. */
    val rematchVotes: Int get() = humans().count { owner[it] in votes }
    val rematchNeeded: Int get() = humans().size
    val iVoted: Boolean get() = voted

    /** 사람이 나 혼자 남아 다시하기가 곧 새 대기방이 되는가. */
    val aloneNow: Boolean get() = humans().let { it.size == 1 && it[0] == mySeat }

    /** 방장: 대기방 열기. */
    fun open(match: Int, seed: Int) {
        check(isHost)
        this.match = match; this.seed = seed
        owner.clear(); bots.clear(); lastSeen.clear(); resetRound()
        owner[0] = myHash; mySeat = 0; hostHash = myHash
        send(openMsg())
    }

    /** 참가자: 초대받은 판 번호로 들어가기. 방장이 듣는 즉시 자리를 준다. */
    fun join(match: Int) {
        check(!isHost)
        this.match = match
        joinedAt = now()
        send(joinMsg())
    }

    private fun joinMsg() = GameCodec.Join(match, game.id, game.version)

    private fun openMsg() = GameCodec.Open(match, game.id, game.version, game.maxPlayers, seed)

    private fun resetRound() {
        session = null
        startPlayers = 0; startRoster = 0; startSeen = false; rosterSeen = false
        forfeitWinner = -1; removed = false; voted = false; lateBeats = 0
        left.clear(); replaced.clear(); votes.clear()
        desynced = false; resultWinner = NO_RESULT; resultSent = false; progressCount = -1
        beatsSinceReplace.clear(); syncSentAt.clear(); reLeaveAt.clear()
    }

    fun addBot(): Boolean {
        if (!isHost || started || owner.size >= game.maxPlayers) return false
        val seat = owner.size
        owner[seat] = myHash; bots += seat
        announce()
        return true
    }

    fun removeBot(): Boolean {
        if (!isHost || started || bots.isEmpty()) return false
        val seat = bots.max()
        bots -= seat; owner.remove(seat)
        compact()
        announce()
        return true
    }

    /** 빠진 자리를 메워 번호를 0부터 다시 잇는다. */
    private fun compact() {
        val order = owner.keys.sorted()
        val hashes = order.map { owner.getValue(it) }
        val newBots = order.indices.filter { order[it] in bots }
        owner.clear(); bots.clear()
        hashes.forEachIndexed { i, h -> owner[i] = h }
        bots += newBots
        mySeat = order.indices.firstOrNull { it !in bots && owner[it] == myHash } ?: -1
    }

    val canStart: Boolean get() = isHost && !started && owner.size >= game.minPlayers

    fun start(): Boolean {
        if (!canStart) return false
        startPlayers = owner.size
        session = MatchSession(game, match, seed, startPlayers, mySeat)
        touchAll()
        announce()
        send(startMsg())
        return true
    }

    private fun startMsg() = GameCodec.Start(match, startPlayers, if (isHost && startRoster == 0) rosterHash().also { startRoster = it } else startRoster)

    /** 자리 목록의 지문. 시작 신호와 맞아야 판을 만든다. 신호가 유실·역전되어도 기기마다 자리가 달라지지 않게 한다. */
    private fun rosterHash(): Int = owner.keys.sorted().fold(17) { h, seat ->
        31 * (31 * h + owner.getValue(seat)) + (if (seat in bots) 1 else 0)
    }

    private fun announce() {
        val order = owner.keys.sorted()
        var mask = 0
        order.forEach { if (it in bots) mask = mask or (1 shl it) }
        send(GameCodec.Roster(match, IntArray(order.size) { owner.getValue(order[it]) }, mask))
    }

    private fun maybeBuild() {
        if (session != null || startPlayers == 0 || !heardHost || !rosterSeen || mySeat < 0 || owner.size != startPlayers || rosterHash() != startRoster) return
        session = MatchSession(game, match, seed, startPlayers, mySeat)
        touchAll()
    }

    private fun touchAll() {
        val t = now()
        owner.forEach { (seat, h) -> if (seat !in bots) lastSeen[h] = t }
        lastSeen[hostHash] = t
        progressAt = t
    }

    /** 메시가 꺼져 있는 동안에는 남을 이탈로 보지 않는다. */
    fun offline() = touchAll()

    private fun silentFor(hash: Int): Long = now() - (lastSeen[hash] ?: now())

    /** 받은 신호를 반영한다. 화면을 다시 그려야 하면 true. */
    fun onSignal(senderHash: Int, msg: GameCodec.Msg): Boolean {
        if (senderHash == myHash) return false
        if (msg is GameCodec.Open) return onOpen(senderHash, msg)
        if (msg is GameCodec.Relay) return onRelay(senderHash, msg)
        // 다시하기 신호를 놓쳐 옛 판 번호에 남은 사람을 새 판으로 데려온다.
        if (isHost && prevMatch != 0 && msg.match == prevMatch && msg is GameCodec.Vote) {
            send(GameCodec.Rematch(prevMatch, match, seed))
            announce()
            if (started) send(startMsg())
            return false
        }
        if (msg.match != match || match == 0) return false
        // 판 중의 JOIN 은 살아 있다는 뜻이 아니다. 판에 못 들어온 사람의 자리가 끝없이 비지 않게 한다.
        if (session == null || msg !is GameCodec.Join) lastSeen[senderHash] = now()
        return when (msg) {
            is GameCodec.Join -> onJoin(senderHash, msg)
            is GameCodec.Roster -> onRoster(senderHash, msg)
            is GameCodec.Start -> {
                if (isHost || senderHash != hostHash || msg.players !in game.minPlayers..game.maxPlayers) return false
                startPlayers = msg.players; startRoster = msg.roster; startSeen = true
                maybeBuild()
                true
            }
            is GameCodec.Move -> {
                val s = session ?: return false
                if (senderHash !in owner.values && senderHash != hostHash) return false
                // 나간 것으로 처리된 사람이 아직 두고 있다면 그 사람만 모르는 것이다. 수는 받지 않고 다시 알린다.
                if (msg.seat in left && owner[msg.seat] == senderHash) { reLeave(msg.seat); return false }
                // 앱을 다시 켠 뒤에는 내 자리의 지난 수도 남에게서 받아야 한다.
                val recovering = msg.seat == mySeat && s.behind(mySeat) && senderHash in owner.values
                if (msg.seat !in bots && msg.seat !in left && owner[msg.seat] != senderHash && !recovering) return false
                s.receive(msg)?.let { sendSync(it) }
                announceResult()
                true
            }
            is GameCodec.Sync -> {
                val s = session ?: return false
                if (senderHash !in owner.values) return false
                s.answer(msg).filter { canAnswer(it.seat, senderHash) }.forEach { send(it) }
                false
            }
            is GameCodec.SyncSeat -> {
                val s = session ?: return false
                if (senderHash !in owner.values) return false
                s.answerSeat(msg).filter { canAnswer(it.seat, senderHash) }.forEach { send(it) }
                false
            }
            is GameCodec.Beat -> {
                val s = session ?: return false
                if (senderHash !in owner.values) return false
                owner.entries.firstOrNull { it.value == senderHash && it.key in left }?.let { reLeave(it.key); return false }
                if (replaced.isNotEmpty()) beatsSinceReplace[senderHash] = msg.count
                if (!finished && s.diverged(msg)) { desynced = true; return true }
                s.requests(msg).forEach { sendSync(it) }
                true
            }
            is GameCodec.Result -> {
                val s = session ?: return false
                if (!game.simultaneous || isHost || senderHash != hostHash) return false
                if (msg.winner != -1 && msg.winner !in 0 until s.players) return false
                resultWinner = msg.winner
                true
            }
            is GameCodec.Leave -> onLeave(senderHash, msg.seat)
            is GameCodec.Vote -> {
                if (senderHash !in owner.values) return false
                votes += senderHash
                if (isHost) tryRematch()
                true
            }
            is GameCodec.Rematch -> {
                if (isHost || senderHash != hostHash) return false
                match = msg.next; seed = msg.seed
                owner.clear(); bots.clear(); resetRound()
                mySeat = -1
                joinedAt = now()
                send(joinMsg())
                true
            }
            else -> false
        }
    }

    /**
     * 방장이 다른 방의 참가자 신호를 옮겨 준 것. 방장만 옮길 수 있고, 원래 보낸 사람이 보낸 것으로 받는다.
     * 방장이 보낸 것처럼 꾸민 신호(from 이 방장)나 내 신호는 받지 않는다.
     */
    private fun onRelay(senderHash: Int, msg: GameCodec.Relay): Boolean {
        if (isHost || !heardHost || senderHash != hostHash || msg.match != match || match == 0) return false
        if (msg.from == hostHash || msg.from == myHash) return false
        lastSeen[senderHash] = now()
        return onSignal(msg.from, msg.inner)
    }

    /** 이 사람이 지금 대기방이나 판에 자리를 갖고 있는가(컴퓨터 자리 제외). */
    fun hasSeat(hash: Int): Boolean = owner.entries.any { it.key !in bots && it.value == hash }

    private fun onOpen(senderHash: Int, msg: GameCodec.Open): Boolean {
        if (isHost || msg.match != match) return false
        if (msg.game != game.id || msg.version != game.version) {
            if (heardHost) return false
            versionMismatch = true
            return true
        }
        if (msg.players < game.minPlayers) return false
        lastSeen[senderHash] = now()
        if (heardHost) return true
        seed = msg.seed; hostHash = senderHash; heardHost = true
        send(joinMsg())
        maybeBuild()
        return true
    }

    /** 절차 번호가 달라 해독하지 못한 내 판의 OPEN 을 들었다. 화면을 다시 그려야 하면 true. */
    fun onForeignProto(): Boolean {
        if (isHost || heardHost || versionMismatch) return false
        versionMismatch = true
        return true
    }

    private fun onJoin(senderHash: Int, msg: GameCodec.Join): Boolean {
        if (!isHost) return false
        if (msg.game != game.id || msg.version != game.version || msg.proto != GameCodec.PROTO) {
            // 앉히지 않는다. OPEN 을 들으면 참가자 화면에 버전이 다르다고 나온다.
            send(openMsg())
            return false
        }
        val known = owner.entries.any { it.key !in bots && it.value == senderHash }
        if (!known && !started && owner.size < game.maxPlayers) owner[owner.size] = senderHash
        if (started) send(openMsg())
        else if (!known) send(openMsg())
        announce()
        if (started) send(startMsg())
        return true
    }

    private fun onRoster(senderHash: Int, msg: GameCodec.Roster): Boolean {
        if (isHost || senderHash != hostHash || msg.hashes.isEmpty() || msg.hashes.size > game.maxPlayers) return false
        if (session != null) return false
        owner.clear(); bots.clear()
        msg.hashes.forEachIndexed { i, h -> owner[i] = h; if (msg.botMask and (1 shl i) != 0) bots += i }
        mySeat = owner.entries.firstOrNull { it.key !in bots && it.value == myHash }?.key ?: -1
        rosterSeen = true
        val t = now()
        owner.forEach { (seat, h) -> if (seat !in bots && h != myHash && h !in lastSeen) lastSeen[h] = t }
        maybeBuild()
        return true
    }

    private fun onLeave(senderHash: Int, seat: Int): Boolean {
        if (session == null) {
            // 대기방에서는 자리 번호가 밀렸을 수 있어 보낸 사람으로 찾는다.
            if (isHost) {
                val mine = owner.entries.firstOrNull { it.key !in bots && it.value == senderHash }?.key ?: return false
                owner.remove(mine)
                compact()
                announce()
                return true
            }
            if (senderHash == hostHash) { closed = true; return true }
            return false
        }
        val who = owner[seat] ?: return false
        if (seat in bots) return false
        // 이미 결과를 본 판에서는 늦게 온 이탈 신호로 내 결과를 지우지 않는다.
        if (who == myHash && finished) return false
        // 남의 이탈을 알리는 신호는, 나도 그 사람의 소식을 한동안 못 들었을 때만 믿는다.
        val seated = senderHash in owner.values
        val stalled = session?.let { game.turn(it.state) == seat && idleMs() >= CLAIM_MS / 2 } == true
        val legit = who == senderHash || (seated && (who == myHash || silentFor(who) >= FORFEIT_MS / 2 || stalled))
        if (!legit) return false
        val fresh = seat !in left
        markLeft(seat)
        // 내가 쫓겨났다면 다른 사람들도 알게 직접 알린다. 그러지 않으면 내 생존 신호 때문에 아무도 내 자리를 잇지 않아 판이 멈춘다.
        if (fresh && who == myHash) send(GameCodec.Leave(match, seat))
        return true
    }

    private fun markLeft(seat: Int) {
        if (seat in left || seat !in owner || seat in bots) return
        left += seat
        if (seat == mySeat) removed = true
        val s = session
        val remaining = humans()
        if (s != null && !finished) {
            if (remaining.size == 1) forfeitWinner = remaining[0]
            else if (remaining.size > 1) { bots += seat; replaced += seat; replacedAt = now(); beatsSinceReplace.clear() }
        }
        // 방장이 나갔으면 남은 사람 중 가장 앞자리가 잇는다. 모두 같은 답을 내므로 따로 알리지 않는다.
        if (owner[seat] == hostHash && remaining.isNotEmpty()) {
            hostHash = owner.getValue(remaining[0])
            isHost = hostHash == myHash && !removed
        }
        if (isHost && finished) tryRematch()
    }

    /** 내 자리의 수. 내 차례가 아니거나 반칙이면 false. */
    fun play(move: ByteArray): Boolean = playAs(mySeat, move)

    /** 컴퓨터 자리(방장만)나 내 자리로 둔다. */
    fun playAs(seat: Int, move: ByteArray): Boolean {
        val s = session ?: return false
        if (finished || !isMine(seat)) return false
        val keep = s.mySeat
        s.mySeat = seat
        val out = s.play(move)
        s.mySeat = keep
        out?.let { send(it); announceResult() }
        return out != null
    }

    /** 다시하기 누르기. 혼자 남았으면 곧바로 새 대기방이 된다. */
    fun voteRematch(): Boolean {
        if (!finished || removed) return false
        voted = true
        votes += myHash
        send(GameCodec.Vote(match))
        if (isHost) tryRematch()
        return true
    }

    private fun tryRematch() {
        if (!isHost || !finished) return
        val present = humans()
        if (present.isEmpty() || present.any { owner[it] !in votes }) return
        val keepBots = (bots - replaced).sorted()
        val old = match
        val hashes = present.map { owner.getValue(it) } + keepBots.map { myHash }
        val botStart = present.size
        prevMatch = old
        match = nextMatch(old)
        seed = Random.nextInt()
        owner.clear(); bots.clear(); resetRound()
        hashes.forEachIndexed { i, h -> owner[i] = h; if (i >= botStart) bots += i }
        hostHash = myHash
        mySeat = (0 until botStart).first { owner[it] == myHash }
        send(GameCodec.Rematch(old, match, seed))
        announce()
        if (present.size > 1 && owner.size >= game.minPlayers) start()
    }

    private fun nextMatch(old: Int): Int {
        var m = old
        while (m == old) m = Random.nextInt(1, 0x10000)
        return m
    }

    /** 나간다. 이 객체는 더 쓰지 않는다. */
    fun leave() {
        if (match == 0) return
        // 자리 목록을 받기 전이면 내 번호를 모른다. 대기방의 방장은 보낸 사람으로 찾고, 판 중이면 없는 번호라 무시된다.
        val seat = if (mySeat >= 0) mySeat else NO_SEAT
        // 신호는 유실될 수 있어 두 번 보낸다. 그래도 놓치면 상대 쪽 시간 제한이 처리한다.
        repeat(2) { send(GameCodec.Leave(match, seat)) }
    }

    /**
     * 사람이 나간 직후에는 컴퓨터가 잠시 두지 않는다. 나간 사람의 마지막 수를 내가 놓쳤다면 생존 신호로 먼저 받아 와야
     * 같은 차례에 다른 수를 두어 기기마다 판이 갈라지지 않는다.
     */
    fun botHoldMs(): Long {
        if (replaced.isEmpty()) return 0L
        val rest = (replacedAt + BOT_HOLD_MS - now()).coerceAtLeast(0L)
        val count = session?.moveCount ?: return rest
        val others = humans().map { owner.getValue(it) }.filter { it != myHash }
        return if (others.all { h -> beatsSinceReplace[h]?.let { it <= count } == true }) 0L else rest
    }

    private fun canAnswer(seat: Int, requester: Int) =
        seat == mySeat || (isHost && seat in bots) || seat in left || owner[seat] == requester

    /** 같은 위치의 재요청은 [SYNC_GAP_MS] 에 한 번만 보낸다. 혼잡할 때 응답 폭주가 유실을 키우지 않게 한다. */
    private fun sendSync(m: GameCodec.Msg) {
        val key = when (m) {
            is GameCodec.Sync -> m.from
            is GameCodec.SyncSeat -> ((m.seat + 1) shl 16) or m.from
            else -> { send(m); return }
        }
        val t = now()
        if (syncSentAt[key]?.let { t - it < SYNC_GAP_MS } == true) return
        if (syncSentAt.size > 64) syncSentAt.clear()
        syncSentAt[key] = t
        send(m)
    }

    private fun reLeave(seat: Int) {
        val t = now()
        if (reLeaveAt[seat]?.let { t - it < RELEAVE_GAP_MS } == true) return
        reLeaveAt[seat] = t
        send(GameCodec.Leave(match, seat))
    }

    /** 방장: 동시 게임의 승자를 확정해 알린다. 첫 결과 때와 생존 신호마다 보낸다. */
    private fun announceResult() {
        val s = session ?: return
        if (!isHost || !game.simultaneous || resultSent || forfeitWinner >= 0 || desynced) return
        val winner = if (resultWinner != NO_RESULT) resultWinner else s.outcome?.winner ?: return
        resultWinner = winner
        resultSent = true
        send(GameCodec.Result(match, winner))
    }

    private fun idleMs(): Long {
        val s = session ?: return 0L
        if (s.moveCount != progressCount) { progressCount = s.moveCount; progressAt = now() }
        return now() - progressAt
    }

    /** 차례제에서 [IDLE_HINT_MS] 넘게 두지 않는 사람의 자리. 없으면 -1. */
    fun idleSeat(): Int {
        val s = session ?: return -1
        if (game.simultaneous || finished || removed) return -1
        val turn = game.turn(s.state)
        return if (turn in 0 until s.players && turn !in bots && turn !in left && idleMs() >= IDLE_HINT_MS) turn else -1
    }

    /** 멈춘 시간(초). [idleSeat] 안내에 쓴다. */
    val idleSeconds: Int get() = (idleMs() / 1000).toInt()

    /** 상대가 살아 있지만 오래 두지 않아 판정승을 요청할 수 있는가. */
    val canClaim: Boolean get() = idleSeat().let { it >= 0 && it != mySeat } && idleMs() >= CLAIM_MS

    /** 두지 않는 자리를 내보낸다. 사람이 둘 이상 남으면 컴퓨터가 잇고, 혼자 남으면 판정승이다. */
    fun claimWin(): Boolean {
        if (!canClaim) return false
        val seat = idleSeat()
        send(GameCodec.Leave(match, seat))
        markLeft(seat)
        return true
    }

    /** 느슨한 주기로 부른다. 대기방 안내 / 입장 재요청 / 수 개수 알림 / 이탈 판정. */
    fun beat() {
        // 절전 등으로 내 앱이 멈춰 있었다면 못 들은 것은 내 탓이다. 남을 내보내지 않고 시계만 다시 맞춘다.
        val t = now()
        if (lastBeat != 0L && t - lastBeat >= FROZEN_MS) touchAll()
        lastBeat = t
        idleMs()
        checkSilence()
        val s = session
        when {
            s == null && isHost -> send(openMsg())
            s == null -> if (!closed && !versionMismatch) send(joinMsg())
            else -> {
                // 끝난 뒤에도 생존 신호는 보낸다. 다시하기 때 누가 남아 있는지 알아야 한다.
                val sim = game.simultaneous && (s.outcome == null || lateBeats++ < 3)
                if (sim) s.resend(mySeats()).forEach { send(it) }
                send(s.beat())
                resultSent = false
                announceResult()
                if (voted && !isHost) send(GameCodec.Vote(match))
            }
        }
    }

    private fun checkSilence() {
        if (session == null) {
            if (!isHost) return
            val gone = owner.entries.filter { it.key !in bots && it.value != myHash && silentFor(it.value) >= LOBBY_DROP_MS }.map { it.key }
            if (gone.isNotEmpty()) {
                gone.forEach { owner.remove(it) }
                compact()
                announce()
            }
            return
        }
        if (removed) return
        owner.keys.toList().forEach { seat ->
            val hash = owner.getValue(seat)
            if (seat !in bots && seat !in left && hash != myHash && silentFor(hash) >= FORFEIT_MS) {
                send(GameCodec.Leave(match, seat))
                markLeft(seat)
            }
        }
    }

    /** 참가자의 연결 상태. */
    fun link(): LobbyLink = when {
        isHost || session != null -> LobbyLink.CONNECTED
        versionMismatch -> LobbyLink.VERSION_MISMATCH
        closed -> LobbyLink.CLOSED
        !heardHost -> LobbyLink.SEARCHING
        rosterSeen && mySeat < 0 && (startSeen || owner.size >= game.maxPlayers) -> LobbyLink.NO_SEAT
        !rosterSeen || mySeat < 0 -> LobbyLink.JOINING
        silentFor(hostHash) >= STALE_MS -> LobbyLink.HOST_SILENT
        else -> LobbyLink.CONNECTED
    }

    /** 대기방에 들어온 뒤 방장을 못 찾은 시간. */
    fun searchingMs(): Long = if (heardHost) 0 else now() - joinedAt

    /** 자리 목록. */
    fun roster(): List<SeatView> = owner.keys.sorted().map { seat ->
        val h = owner.getValue(seat)
        val bot = seat in bots && seat !in replaced
        val me = seat == mySeat
        SeatView(seat, h, bot, me, !bot && h == hostHash, seat in left, if (bot || me) 0 else silentFor(h))
    }

    /** 나간 지 오래되어 곧 판정이 나는 사람까지 남은 시간. 없으면 null. */
    fun forfeitInMs(seat: SeatView): Long? =
        if (seat.bot || seat.me || seat.left || seat.silentMs < STALE_MS || session == null || finished) null
        else (FORFEIT_MS - seat.silentMs).coerceAtLeast(0)

    private fun mySeats(): Set<Int> = if (isHost) bots + mySeat else setOf(mySeat)

    companion object {
        /** 이만큼 조용하면 연결이 불안정하다고 보여 준다. 절전 중 생존 신호 간격(10초)의 두 배 반. */
        const val STALE_MS = 25_000L
        /** 대기방에서 이만큼 조용하면 자리를 비운다. 돌아오면 다시 앉는다. */
        const val LOBBY_DROP_MS = 40_000L
        /** 판 중에 이만큼 조용하면 나간 것으로 본다. */
        const val FORFEIT_MS = 60_000L
        /** 생존 신호 주기(최대 10초)가 이만큼 밀리면 내 앱이 멈춰 있었다고 본다. */
        const val FROZEN_MS = 30_000L
        /** 나간 자리를 컴퓨터가 잇기 전에 남은 사람의 생존 신호를 기다리는 상한. */
        const val BOT_HOLD_MS = 30_000L
        /** 같은 위치의 수 재요청 간격. */
        const val SYNC_GAP_MS = 1_500L
        /** 나간 자리의 주인에게 이탈을 다시 알리는 간격. */
        const val RELEAVE_GAP_MS = 3_000L
        /** 같은 수에서 이만큼 멈추면 안내한다. */
        const val IDLE_HINT_MS = 90_000L
        /** 같은 수에서 이만큼 멈추면 판정승을 요청할 수 있다. */
        const val CLAIM_MS = 180_000L
        private const val NO_RESULT = -2
        private const val NO_SEAT = 255

        fun hashOf(pubHex: String): Int = pubHex.take(8).toLong(16).toInt()
    }
}
