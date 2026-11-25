package com.magicconch.survival.game

import com.magicconch.survival.game.nest.Board
import com.magicconch.survival.game.nest.BigTwo
import com.magicconch.survival.game.nest.LobbyLink
import com.magicconch.survival.game.nest.NetMatch
import com.magicconch.survival.game.nest.NestGame
import com.magicconch.survival.game.nest.TicTacToe
import com.magicconch.survival.game.nest.Lbl
import com.magicconch.survival.game.nest.Msg
import com.magicconch.survival.game.nest.Ui
import com.magicconch.survival.game.net.GameCodec
import com.magicconch.survival.game.net.NestRules
import com.magicconch.survival.game.net.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 대기방·이탈·다시하기를 실제 바이트와 가상 시계로 시험한다. 방 안의 신호는 모두에게 간다. */
class NetMatchTest {
    /** 동시 게임 표본: 자리마다 수를 두고 [goal] 번째 수를 먼저 적용한 자리가 이긴다. */
    private class RaceState(val done: IntArray, val winner: Int)
    private class Race(val goal: Int) : NestGame<RaceState> {
        override val id = 250
        override val version = 1
        override val minPlayers = 2
        override val maxPlayers = 4
        override val simultaneous = true
        override fun initial(seed: Int, players: Int) = RaceState(IntArray(players), -1)
        override fun turn(s: RaceState) = if (s.winner >= 0) -1 else NestRules.ANY
        override fun apply(s: RaceState, seat: Int, move: ByteArray): RaceState? {
            if (s.winner >= 0) return null
            val d = s.done.copyOf().also { it[seat]++ }
            return RaceState(d, if (d[seat] >= goal) seat else -1)
        }
        override fun outcome(s: RaceState) = if (s.winner >= 0) Outcome(s.winner) else null
        override fun legal(s: RaceState) = listOf(byteArrayOf(1))
        override fun legalFor(s: RaceState, seat: Int) = if (s.winner < 0) legal(s) else emptyList()
        override fun ui(s: RaceState, viewer: Int, sel: Long, players: Int) = Ui(Lbl(Msg.NONE), emptyList())
    }

    private fun startedRace(goal: Int): Triple<Net<RaceState>, NetMatch<RaceState>, NetMatch<RaceState>> {
        val net = Net<RaceState>(Race(goal))
        val host = net.add(1, true)
        val guest = net.add(2, false)
        host.open(100, 7); guest.join(100); net.pump()
        assertTrue(host.start()); net.pump()
        return Triple(net, host, guest)
    }

    private fun seatMoves(p: NetMatch<RaceState>, seat: Int) = p.session!!.moves.count { it.first == seat }

    @Test fun simultaneous_game_recovers_a_move_lost_seven_moves_ago() {
        val (net, host, guest) = startedRace(100)
        net.dropOnce = GameCodec.Move::class.java
        repeat(8) { assertTrue(host.play(byteArrayOf(1))) }
        net.pump()
        net.run(4_000)
        assertEquals(8, seatMoves(guest, 0))
    }

    @Test fun simultaneous_game_catches_up_on_a_long_gap() {
        val (net, host, guest) = startedRace(100)
        net.cut += 2
        repeat(40) { assertTrue(host.play(byteArrayOf(1))) }
        net.pump()
        net.cut -= 2
        net.run(12_000)
        assertEquals(40, seatMoves(guest, 0))
    }

    @Test fun simultaneous_finish_shows_the_host_decision_on_every_device() {
        val (net, host, guest) = startedRace(1)
        // 서로의 수가 닿기 전에 양쪽이 완주한다. 각자 자기 승리로 본다.
        assertTrue(host.play(byteArrayOf(1)))
        assertTrue(guest.play(byteArrayOf(1)))
        assertEquals(0, host.outcome!!.winner)
        assertEquals(1, guest.session!!.outcome!!.winner)
        net.pump()
        net.run(4_000)
        assertEquals(0, guest.outcome!!.winner)
        assertEquals(0, host.outcome!!.winner)
    }

    @Test fun new_host_reissues_the_result_after_the_host_leaves() {
        val net = Net<RaceState>(Race(1))
        val host = net.add(1, true)
        val a = net.add(2, false)
        val b = net.add(3, false)
        host.open(100, 7); a.join(100); net.pump(); b.join(100); net.pump()
        host.start(); net.pump()
        net.cut += 1
        assertTrue(a.play(byteArrayOf(1)))
        assertTrue(b.play(byteArrayOf(1)))
        net.pump()
        net.peers.remove(1)
        b.onSignal(1, GameCodec.Leave(a.match, 0)); a.onSignal(1, GameCodec.Leave(a.match, 0))
        assertTrue(a.isHost)
        net.cut -= 1
        net.run(4_000)
        assertEquals(1, a.outcome!!.winner)
        assertEquals(1, b.outcome!!.winner)
    }

    @Test fun result_from_a_non_host_is_ignored() {
        val (net, host, guest) = startedRace(5)
        guest.onSignal(99, GameCodec.Result(guest.match, 0))
        host.onSignal(2, GameCodec.Result(host.match, 1))
        net.pump()
        assertFalse(guest.finished); assertFalse(host.finished)
    }

    @Test fun host_leaving_after_its_result_does_not_turn_into_a_forfeit_win() {
        val (net, _, guest) = startedRace(5)
        guest.onSignal(1, GameCodec.Result(guest.match, 0))
        guest.onSignal(1, GameCodec.Leave(guest.match, 0))
        net.pump()
        assertTrue(guest.finished)
        assertEquals(-1, guest.forfeitWinner)
        assertEquals(0, guest.outcome!!.winner)
    }

    @Test fun simultaneous_fingerprint_ignores_arrival_order() {
        val move = byteArrayOf(1)
        val a = com.magicconch.survival.game.net.MatchSession(Race(100), 1, 0, 2, 0)
        val b = com.magicconch.survival.game.net.MatchSession(Race(100), 1, 0, 2, 0)
        a.play(move); a.play(move); a.receive(GameCodec.Move(1, 1, 0, move))
        b.receive(GameCodec.Move(1, 1, 0, move)); b.play(move); b.play(move)
        assertFalse(a.diverged(b.beat()))
    }

    @Test fun waking_player_is_told_again_that_the_game_is_over() {
        val (net, host, guest) = started2()
        net.run(4_000)
        // 참가자의 앱이 얼어 판정 LEAVE 를 듣지 못한다.
        net.peers.remove(2)
        net.run(64_000)
        assertEquals(0, host.forfeitWinner)
        assertFalse(guest.removed)
        net.peers[2] = guest
        net.clock += 4_000
        guest.beat(); net.pump()
        assertTrue(guest.removed)
        assertEquals(0, host.forfeitWinner)
    }

    @Test fun waking_player_in_a_group_game_cannot_slip_a_move_in() {
        val net = Net(BigTwo)
        val host = net.add(1, true)
        val a = net.add(2, false)
        val b = net.add(3, false)
        host.open(100, 7); a.join(100); net.pump(); b.join(100); net.pump()
        host.start(); net.pump()
        net.run(4_000)
        net.peers.remove(2)
        net.run(64_000)
        assertTrue(a.mySeat in host.botSeats)
        val before = host.session!!.moveCount
        val legal = host.game.legalFor(host.session!!.state, a.mySeat).firstOrNull() ?: byteArrayOf(0)
        host.onSignal(2, GameCodec.Move(host.match, before, a.mySeat, legal))
        assertEquals(before, host.session!!.moveCount)
        net.peers[2] = a
        net.clock += 4_000
        a.beat(); net.pump()
        assertTrue(a.removed)
    }

    @Test fun leave_is_repeated_to_a_left_owner_only_at_the_limited_rate() {
        var clock = 0L
        val sent = ArrayList<GameCodec.Msg>()
        val host = NetMatch(BigTwo, true, 1, { clock }) { sent += it }
        host.open(100, 7)
        host.onSignal(2, GameCodec.Join(100, BigTwo.id, BigTwo.version)); host.onSignal(3, GameCodec.Join(100, BigTwo.id, BigTwo.version))
        host.start()
        host.onSignal(2, GameCodec.Leave(host.match, 1))
        sent.clear()
        host.onSignal(2, host.session!!.beat())
        host.onSignal(2, host.session!!.beat())
        assertEquals(1, sent.count { it is GameCodec.Leave })
        clock += NetMatch.RELEAVE_GAP_MS
        host.onSignal(2, host.session!!.beat())
        assertEquals(2, sent.count { it is GameCodec.Leave })
    }

    @Test fun version_mismatch_join_is_not_seated_and_guest_is_told() {
        val net = Net(TicTacToe)
        val host = net.add(1, true)
        host.open(100, 7)
        host.onSignal(2, GameCodec.Join(100, TicTacToe.id, TicTacToe.version + 1))
        host.onSignal(3, GameCodec.Join(100))
        host.onSignal(4, GameCodec.Join(100, TicTacToe.id + 1, TicTacToe.version))
        assertEquals(1, host.seatCount)
        val guest = net.add(5, false)
        guest.join(100)
        guest.onSignal(1, GameCodec.Open(100, TicTacToe.id, TicTacToe.version + 1, 2, 7))
        assertEquals(LobbyLink.VERSION_MISMATCH, guest.link())
    }

    @Test fun rejoining_player_recovers_its_own_past_moves() {
        val (net, host, guest) = started2()
        assertTrue(host.play(mv(0))); net.pump()
        assertTrue(guest.play(mv(3))); net.pump()
        assertTrue(host.play(mv(1))); net.pump()
        // 앱을 강제로 닫았다가 초대로 다시 들어온다.
        net.peers.remove(2)
        val back = net.add(2, false)
        back.join(host.match); net.pump()
        assertNotNull(back.session)
        assertEquals(0, back.session!!.moveCount)
        net.run(8_000)
        assertEquals(3, back.session!!.moveCount)
        assertTrue(back.play(mv(4))); net.pump()
        assertEquals(4, host.session!!.moveCount)
    }

    @Test fun same_count_with_different_moves_voids_the_game() {
        val (_, host, guest) = started2()
        host.session!!.play(mv(0))
        guest.session!!.mySeat = 0
        guest.session!!.play(mv(4))
        assertTrue(host.onSignal(2, guest.session!!.beat()))
        assertTrue(host.desynced); assertTrue(host.finished)
    }

    @Test fun repeated_sync_requests_are_rate_limited() {
        val sent = ArrayList<GameCodec.Msg>()
        var clock = 0L
        val host = NetMatch(BigTwo, true, 1, { clock }) { sent += it }
        host.open(100, 7)
        host.onSignal(2, GameCodec.Join(100, BigTwo.id, BigTwo.version)); host.onSignal(3, GameCodec.Join(100, BigTwo.id, BigTwo.version))
        host.start()
        sent.clear()
        host.onSignal(2, GameCodec.Beat(host.match, 9, 0))
        host.onSignal(3, GameCodec.Beat(host.match, 9, 0))
        assertEquals(1, sent.count { it is GameCodec.Sync })
        clock += NetMatch.SYNC_GAP_MS
        host.onSignal(2, GameCodec.Beat(host.match, 9, 0))
        assertEquals(2, sent.count { it is GameCodec.Sync })
    }

    @Test fun bot_hold_releases_when_everyone_has_beaten_with_no_newer_moves() {
        val sent = ArrayList<GameCodec.Msg>()
        var clock = 0L
        val host = NetMatch(BigTwo, true, 1, { clock }) { sent += it }
        host.open(100, 7)
        for (h in 2..3) host.onSignal(h, GameCodec.Join(100, BigTwo.id, BigTwo.version))
        host.start()
        host.onSignal(2, GameCodec.Leave(host.match, 1))
        assertTrue(host.botHoldMs() > 0)
        val mine = host.session!!.beat()
        host.onSignal(3, GameCodec.Beat(host.match, 5, mine.print))
        assertTrue(host.botHoldMs() > 0) // 더 많은 수를 안다고 하면 기다린다
        host.onSignal(3, GameCodec.Beat(host.match, 0, mine.print))
        assertEquals(0L, host.botHoldMs())
    }

    @Test fun idle_opponent_can_be_claimed_after_three_minutes() {
        val (net, host, guest) = started2()
        assertTrue(host.play(mv(0))); net.pump()
        net.run(96_000)
        assertEquals(1, host.idleSeat())
        assertFalse(host.canClaim)
        net.run(92_000)
        assertTrue(host.canClaim)
        assertFalse(guest.canClaim)
        assertTrue(host.claimWin()); net.pump()
        assertEquals(0, host.forfeitWinner)
        assertTrue(guest.removed)
    }

    private class Net<S>(val game: NestGame<S>) {
        var clock = 1_000L
        val inbox = ArrayDeque<Triple<Int, Int, ByteArray>>()
        val peers = LinkedHashMap<Int, NetMatch<S>>()
        /** 이 번호의 신호는 주고받지 못한다. */
        val cut = HashSet<Int>()
        /** 이 번호의 신호는 남에게 닿지 않지만, 남의 신호는 듣는다. */
        val muted = HashSet<Int>()
        /** 이 종류의 신호를 한 번 잃어버린다. */
        var dropOnce: Class<*>? = null

        fun add(hash: Int, host: Boolean): NetMatch<S> =
            NetMatch(game, host, hash, { clock }) { m -> post(hash, m) }.also { peers[hash] = it }

        fun post(from: Int, m: GameCodec.Msg) {
            if (from in cut || from in muted) return
            if (dropOnce == m.javaClass) { dropOnce = null; return }
            val bytes = GameCodec.encode(m)
            peers.keys.filter { it != from && it !in cut }.forEach { inbox.add(Triple(from, it, bytes)) }
        }

        fun pump() {
            var guard = 0
            while (inbox.isNotEmpty() && guard++ < 10_000) {
                val (from, to, bytes) = inbox.removeFirst()
                peers[to]?.onSignal(from, GameCodec.decode(bytes)!!)
            }
        }

        /** 시간을 흘리며 생존 신호를 돌린다. */
        fun run(ms: Long, step: Long = 4_000L) {
            var left = ms
            while (left > 0) {
                clock += step; left -= step
                peers.values.toList().forEach { it.beat() }
                pump()
            }
        }
    }

    private fun mv(i: Int) = byteArrayOf(i.toByte())

    private fun lobby2(): Triple<Net<Board>, NetMatch<Board>, NetMatch<Board>> {
        val net = Net(TicTacToe)
        val host = net.add(1, true)
        val guest = net.add(2, false)
        host.open(100, 7)
        guest.join(100)
        net.pump()
        return Triple(net, host, guest)
    }

    private fun started2(): Triple<Net<Board>, NetMatch<Board>, NetMatch<Board>> {
        val t = lobby2()
        assertTrue(t.second.start())
        t.first.pump()
        return t
    }

    @Test fun invite_join_seats_guest_directly_and_shows_who_is_there() {
        val net = Net(TicTacToe)
        val host = net.add(1, true)
        val guest = net.add(2, false)
        host.open(100, 7)
        net.pump()
        guest.join(100)
        assertEquals(LobbyLink.SEARCHING, guest.link())
        net.pump()
        assertEquals(LobbyLink.CONNECTED, guest.link())
        assertEquals(1, guest.mySeat)
        assertEquals(listOf(1, 2), guest.roster().map { it.hash })
        assertTrue(guest.roster()[0].host)
        assertTrue(guest.roster()[1].me)
        assertEquals(2, host.seatCount)
    }

    @Test fun lost_replies_recover_on_beat() {
        val net = Net(TicTacToe)
        val host = net.add(1, true)
        val guest = net.add(2, false)
        host.open(100, 7)
        net.pump()
        net.dropOnce = GameCodec.Join::class.java
        guest.join(100)
        net.pump()
        assertEquals(LobbyLink.SEARCHING, guest.link())
        net.run(8_000)
        assertEquals(LobbyLink.CONNECTED, guest.link())
    }

    @Test fun wrong_match_stays_searching_and_full_room_says_so() {
        val net = Net(TicTacToe)
        val host = net.add(1, true)
        val wrong = net.add(2, false)
        host.open(100, 7)
        wrong.join(999)
        net.run(8_000)
        assertEquals(LobbyLink.SEARCHING, wrong.link())
        assertEquals(1, host.seatCount)

        val g = net.add(3, false); g.join(100); net.pump()
        val late = net.add(4, false); late.join(100); net.pump()
        assertEquals(LobbyLink.CONNECTED, g.link())
        assertEquals(LobbyLink.NO_SEAT, late.link())
    }

    @Test fun lobby_leave_updates_everyone_and_host_close_is_reported() {
        val net = Net(BigTwo)
        val host = net.add(1, true)
        val a = net.add(2, false)
        val b = net.add(3, false)
        host.open(100, 7)
        a.join(100); net.pump()
        b.join(100); net.pump()
        assertEquals(3, a.seatCount)
        a.leave(); net.peers.remove(2); net.pump()
        assertEquals(2, host.seatCount)
        assertEquals(1, b.mySeat)
        assertEquals(listOf(1, 3), b.roster().map { it.hash })
        host.leave(); net.pump()
        assertEquals(LobbyLink.CLOSED, b.link())
    }

    @Test fun silent_guest_is_dropped_from_lobby_and_rejoins() {
        val (net, host, guest) = lobby2()
        assertEquals(2, host.seatCount)
        net.cut += 2
        net.run(44_000)
        assertEquals(1, host.seatCount)
        net.cut -= 2
        net.run(8_000)
        assertEquals(2, host.seatCount)
        assertEquals(LobbyLink.CONNECTED, guest.link())
    }

    @Test fun leaving_two_player_match_gives_forfeit_win() {
        val (net, host, guest) = started2()
        assertTrue(host.play(mv(0))); net.pump()
        assertTrue(guest.play(mv(3))); net.pump()
        guest.leave(); net.peers.remove(2); net.pump()
        assertEquals(0, host.forfeitWinner)
        assertTrue(host.finished)
        assertFalse(host.play(mv(1)))
    }

    @Test fun silence_forfeits_after_timeout_but_not_before() {
        val (net, host, guest) = started2()
        // 참가자의 신호만 끊긴다. 참가자는 방장 소식을 계속 들으므로 스스로 이겼다고 보지 않는다.
        net.muted += 2
        net.run(40_000)
        assertEquals(-1, host.forfeitWinner)
        val seat = host.roster().first { !it.me }
        assertNotNull(host.forfeitInMs(seat))
        net.run(24_000)
        assertEquals(0, host.forfeitWinner)
        // 끊긴 쪽도 자신이 기권 처리된 것을 안다.
        assertTrue(guest.removed)
        assertEquals(0, guest.forfeitWinner)
        assertFalse(guest.play(mv(1)))
        assertFalse(guest.voteRematch())
    }

    /** 양쪽이 서로 못 들으면 어느 쪽이 나갔는지 알 길이 없어 둘 다 판정승으로 본다. README 의 알려진 한계. */
    @Test fun full_partition_lets_both_sides_claim_and_neither_keeps_playing() {
        val (net, host, guest) = started2()
        net.cut += 1
        net.cut += 2
        net.run(64_000)
        assertEquals(host.mySeat, host.forfeitWinner)
        assertEquals(guest.mySeat, guest.forfeitWinner)
        assertTrue(host.finished); assertTrue(guest.finished)
        assertTrue(host.aloneNow); assertTrue(guest.aloneNow)
    }

    @Test fun one_finished_match_does_not_forfeit_and_offline_pauses_clock() {
        val (net, host, _) = started2()
        net.cut += 2
        repeat(10) { net.clock += 10_000; host.offline(); host.beat(); net.pump() }
        assertEquals(-1, host.forfeitWinner)
    }

    @Test fun outsider_cannot_remove_a_player_and_third_party_claim_alone_is_not_believed() {
        val net = Net(BigTwo)
        val host = net.add(1, true)
        val a = net.add(2, false)
        val b = net.add(3, false)
        host.open(100, 7)
        a.join(100); net.pump(); b.join(100); net.pump()
        host.start(); net.pump()
        // 자리가 없는 사람의 말은 듣지 않는다.
        a.onSignal(99, GameCodec.Leave(host.match, a.mySeat))
        assertFalse(a.removed)
        // a 가 듣지 못하는 사이 b 가 a 를 내보내려 해도, 방금 소식을 들은 방장은 믿지 않는다.
        host.onSignal(3, GameCodec.Leave(host.match, a.mySeat))
        assertTrue(host.roster().none { it.left })
    }

    @Test fun removed_player_tells_everyone_so_the_seat_is_taken_over() {
        val net = Net(BigTwo)
        val host = net.add(1, true)
        val a = net.add(2, false)
        val b = net.add(3, false)
        host.open(100, 7)
        a.join(100); net.pump(); b.join(100); net.pump()
        host.start(); net.pump()
        val seat = a.mySeat
        a.onSignal(3, GameCodec.Leave(host.match, seat))
        net.pump()
        assertTrue(a.removed)
        assertTrue(seat in host.botSeats); assertTrue(seat in b.botSeats)
        assertEquals(-1, host.forfeitWinner)
        assertTrue(host.botHoldMs() > 0)
        net.clock += NetMatch.BOT_HOLD_MS
        assertEquals(0L, host.botHoldMs())
    }

    @Test fun waking_from_a_freeze_does_not_eject_everyone() {
        val (net, host, guest) = started2()
        net.run(4_000)
        net.clock += 70_000
        guest.beat(); net.pump()
        host.beat(); net.pump()
        assertEquals(-1, host.forfeitWinner); assertEquals(-1, guest.forfeitWinner)
        assertFalse(host.removed); assertFalse(guest.removed)
    }

    @Test fun start_with_stale_roster_waits_for_the_new_one_instead_of_wrong_seats() {
        val net = Net(BigTwo)
        val host = net.add(1, true)
        val b = net.add(2, false)
        host.open(100, 7)
        b.join(100); net.pump()
        host.addBot(); net.pump()
        assertTrue(b.isBot(2))
        // b 가 못 듣는 사이 컴퓨터가 빠지고 c 가 앉는다. 자리 수는 그대로 3이다.
        net.cut += 2
        host.removeBot()
        val c = net.add(3, false); c.join(100); net.pump()
        net.cut -= 2
        net.dropOnce = GameCodec.Roster::class.java
        assertTrue(host.start()); net.pump()
        assertNull(b.session)
        net.run(4_000)
        assertNotNull(b.session)
        assertFalse(b.isBot(2))
        assertEquals(3, b.ownerOf(2))
    }

    @Test fun join_during_a_game_does_not_keep_a_seat_alive() {
        val (net, host, _) = started2()
        net.muted += 2
        repeat(16) {
            net.clock += 4_000
            host.onSignal(2, GameCodec.Join(host.match))
            host.beat(); net.pump()
        }
        assertEquals(0, host.forfeitWinner)
    }

    @Test fun leaving_before_first_roster_still_frees_the_seat() {
        val net = Net(TicTacToe)
        val host = net.add(1, true)
        val guest = net.add(2, false)
        host.open(100, 7)
        // 방장의 답이 참가자에게 닿지 않아 참가자는 자기 번호를 모른다.
        net.muted += 1
        guest.join(100); net.pump()
        assertEquals(2, host.seatCount)
        assertEquals(-1, guest.mySeat)
        guest.leave(); net.pump()
        assertEquals(1, host.seatCount)
    }

    @Test fun three_player_leave_is_replaced_by_computer_and_host_moves_on() {
        val net = Net(BigTwo)
        val host = net.add(1, true)
        val a = net.add(2, false)
        val b = net.add(3, false)
        host.open(100, 7)
        a.join(100); net.pump(); b.join(100); net.pump()
        assertTrue(host.start()); net.pump()
        assertNotNull(a.session); assertNotNull(b.session)

        // 방장이 나가면 가장 앞자리 사람이 방장이 되고, 나간 자리는 컴퓨터가 맡는다.
        host.leave(); net.peers.remove(1); net.pump()
        assertTrue(a.isHost); assertFalse(b.isHost)
        assertEquals(-1, a.forfeitWinner)
        assertTrue(0 in a.botSeats); assertTrue(0 in b.botSeats)
        assertFalse(a.finished)

        // 컴퓨터 자리의 수가 모두에게 반영된다.
        val s = a.session!!
        val game = a.game
        val turn = game.turn(s.state)
        if (turn == 0) {
            val m = game.legalFor(s.state, 0).first()
            assertTrue(a.playAs(0, m)); net.pump()
            assertEquals(s.moveCount, b.session!!.moveCount)
        }

        // 사람이 하나만 남으면 판정승이다.
        b.leave(); net.peers.remove(3); net.pump()
        assertEquals(a.mySeat, a.forfeitWinner)
        assertTrue(a.aloneNow)
    }

    private fun finish(net: Net<Board>, host: NetMatch<Board>, guest: NetMatch<Board>) {
        for ((p, c) in listOf(host to 0, guest to 3, host to 1, guest to 4, host to 2)) { assertTrue(p.play(mv(c))); net.pump() }
        assertTrue(host.finished); assertTrue(guest.finished)
    }

    @Test fun rematch_needs_everyone_then_restarts_with_fresh_match() {
        val (net, host, guest) = started2()
        assertFalse(host.voteRematch()) // 아직 끝나지 않음
        finish(net, host, guest)
        val old = host.match
        assertTrue(guest.voteRematch()); net.pump()
        assertEquals(1, host.rematchVotes)
        assertEquals(old, host.match)
        assertTrue(host.voteRematch()); net.pump()
        assertNotEquals(old, host.match)
        assertEquals(host.match, guest.match)
        assertEquals(host.seed, guest.seed)
        assertNotNull(host.session); assertNotNull(guest.session)
        assertEquals(0, guest.session!!.moveCount)
        assertNull(guest.session!!.outcome)
        assertFalse(host.finished)
        assertTrue(host.play(mv(4))); net.pump()
        assertEquals(1, guest.session!!.moveCount)
    }

    @Test fun lost_rematch_signal_recovers_from_repeated_vote() {
        val (net, host, guest) = started2()
        finish(net, host, guest)
        guest.voteRematch(); net.pump()
        net.dropOnce = GameCodec.Rematch::class.java
        host.voteRematch(); net.pump()
        assertNotEquals(host.match, guest.match)
        net.run(8_000)
        assertEquals(host.match, guest.match)
        assertNotNull(guest.session)
        assertFalse(guest.finished)
    }

    @Test fun rematch_when_alone_returns_to_open_lobby() {
        val (net, host, guest) = started2()
        guest.leave(); net.peers.remove(2); net.pump()
        assertEquals(0, host.forfeitWinner)
        assertTrue(host.aloneNow)
        val old = host.match
        assertTrue(host.voteRematch())
        assertNull(host.session)
        assertNotEquals(old, host.match)
        assertEquals(1, host.seatCount)
        assertEquals(-1, host.forfeitWinner)
        // 새 초대로 다시 모인다.
        val g2 = net.add(5, false); g2.join(host.match); net.pump()
        assertEquals(LobbyLink.CONNECTED, g2.link())
        assertTrue(host.canStart)
    }

    @Test fun guest_leaving_finished_game_lets_rematch_proceed() {
        val net = Net(BigTwo)
        val host = net.add(1, true)
        val a = net.add(2, false)
        val b = net.add(3, false)
        host.open(100, 7)
        a.join(100); net.pump(); b.join(100); net.pump()
        host.start(); net.pump()
        // 카드 게임을 끝까지 두지 않고, b 와 a 가 이탈해 판정승으로 끝낸 뒤 혼자 다시 연다.
        a.leave(); net.peers.remove(2); net.pump()
        b.leave(); net.peers.remove(3); net.pump()
        assertTrue(host.finished)
        assertTrue(host.voteRematch())
        assertNull(host.session)
        assertEquals(1, host.seatCount)
    }

    @Test fun bots_stay_on_rematch_and_removing_bot_keeps_seats_contiguous() {
        val net = Net(BigTwo)
        val host = net.add(1, true)
        host.open(100, 7)
        assertTrue(host.addBot())
        val a = net.add(2, false); a.join(100); net.pump()
        assertEquals(3, a.seatCount)
        assertTrue(a.isBot(1))
        assertEquals(2, a.mySeat)
        assertTrue(host.removeBot()); net.pump()
        assertEquals(2, host.seatCount)
        assertEquals(1, a.mySeat)
        assertFalse(a.isBot(1))
    }
}
