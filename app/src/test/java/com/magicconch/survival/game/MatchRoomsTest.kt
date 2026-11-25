package com.magicconch.survival.game

import com.magicconch.survival.game.nest.MatchRooms
import com.magicconch.survival.game.nest.NetMatch
import com.magicconch.survival.game.nest.NestGame
import com.magicconch.survival.game.net.GameCodec
import com.magicconch.survival.game.net.Outcome
import com.magicconch.survival.game.nest.Lbl
import com.magicconch.survival.game.nest.Msg
import com.magicconch.survival.game.nest.TicTacToe
import com.magicconch.survival.game.nest.Ui
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 대기방의 메시 방 묶음(초대·공개·옮겨 주기)과 RELAY 신호를 시험한다. */
class MatchRoomsTest {
    private val pub = "public"

    @Test fun new_lobby_has_no_rooms_until_invite_or_public() {
        val r = MatchRooms(pub)
        assertTrue(r.isEmpty)
        assertTrue(r.targets(GameCodec.Open(5, 1, 1, 2, 9)).isEmpty())
        assertTrue(r.add("dmA"))
        assertFalse(r.add("dmA"))
        assertEquals(listOf("dmA"), r.targets(GameCodec.Open(5, 1, 1, 2, 9)))
    }

    @Test fun public_lobby_is_advertised_on_the_public_channel_only_while_public() {
        val r = MatchRooms(pub)
        r.add("dmA")
        r.setPublic(true)
        val open = GameCodec.Open(5, 1, 1, 2, 9)
        assertEquals(setOf("dmA", pub), r.targets(open).toSet())
        assertTrue(r.accepts(pub))
        // 아무도 공개 채널로 들어오지 않았으면 끌 때 채널을 아예 뺀다.
        r.setPublic(false)
        assertEquals(listOf("dmA"), r.targets(open))
        assertFalse(r.accepts(pub))
    }

    @Test fun turning_public_off_keeps_moves_flowing_to_people_who_joined_from_it() {
        val r = MatchRooms(pub)
        r.setPublic(true)
        assertTrue(r.admit(pub, GameCodec.Join(5, 1, 1), seated = false))
        r.setPublic(false)
        // 대기방 안내는 멈추지만 수는 계속 간다.
        assertTrue(r.targets(GameCodec.Open(5, 1, 1, 2, 9)).isEmpty())
        assertEquals(listOf(pub), r.targets(GameCodec.Move(5, 0, 1, byteArrayOf(3))))
        // 새 사람은 못 들어오고, 이미 앉은 사람의 자리 요청은 받는다.
        assertFalse(r.admit(pub, GameCodec.Join(5, 1, 1), seated = false))
        assertTrue(r.admit(pub, GameCodec.Join(5, 1, 1), seated = true))
        assertTrue(r.admit(pub, GameCodec.Beat(5, 0), seated = false))
        assertTrue(r.admit("dmA", GameCodec.Join(5, 1, 1), seated = false))
    }

    @Test fun single_room_match_relays_nothing() {
        val r = MatchRooms(pub)
        r.add("group")
        assertTrue(r.relay("group", 7, 5, GameCodec.Move(5, 0, 1, byteArrayOf(1))).isEmpty())
    }

    @Test fun multi_room_match_relays_guest_signals_to_the_other_rooms_only() {
        val r = MatchRooms(pub)
        r.add("dmA"); r.add("dmB"); r.setPublic(true)
        val out = r.relay("dmA", 7, 5, GameCodec.Move(5, 2, 1, byteArrayOf(4)))
        assertEquals(setOf("dmB", pub), out.map { it.first }.toSet())
        val relay = GameCodec.decode(out[0].second) as GameCodec.Relay
        assertEquals(7, relay.from)
        val inner = relay.inner as GameCodec.Move
        assertEquals(2, inner.index); assertEquals(1, inner.seat); assertEquals(4, inner.payload[0].toInt())
        // 자리 요청·방장 신호·다른 판·모르는 방은 옮기지 않는다.
        assertTrue(r.relay("dmA", 7, 5, GameCodec.Join(5, 1, 1)).isEmpty())
        assertTrue(r.relay("dmA", 7, 5, GameCodec.Roster(5, intArrayOf(1, 7), 0)).isEmpty())
        assertTrue(r.relay("dmA", 7, 5, GameCodec.Move(6, 0, 1, byteArrayOf(1))).isEmpty())
        assertTrue(r.relay("elsewhere", 7, 5, GameCodec.Move(5, 0, 1, byteArrayOf(1))).isEmpty())
        // 머리말을 붙여 한도를 넘는 수는 옮기지 않는다.
        assertTrue(r.relay("dmA", 7, 5, GameCodec.Move(5, 0, 1, ByteArray(52))).isEmpty())
        assertEquals(2, r.relay("dmA", 7, 5, GameCodec.Move(5, 0, 1, ByteArray(51))).size)
    }

    @Test fun relay_codec_rejects_nested_or_mismatched_inner_signals() {
        val inner = GameCodec.encode(GameCodec.Vote(5))
        val ok = GameCodec.decode(GameCodec.encode(GameCodec.Relay(5, 0x01020304, GameCodec.Vote(5))))
        assertTrue(ok is GameCodec.Relay && ok.from == 0x01020304 && ok.inner is GameCodec.Vote)
        // 판 번호가 다른 속 신호
        val bad = GameCodec.encode(GameCodec.Relay(6, 1, GameCodec.Vote(6))).also { it[1] = 0; it[2] = 5 }
        assertNull(GameCodec.decode(bad))
        // RELAY 안의 RELAY
        val nested = byteArrayOf(GameCodec.RELAY.toByte(), 0, 5, 0, 0, 0, 1) + GameCodec.encode(GameCodec.Relay(5, 2, GameCodec.Vote(5)))
        assertNull(GameCodec.decode(nested))
        assertNotNull(GameCodec.decode(inner))
    }

    /** 두 사람이 서로 다른 1:1 방에서 초대받은 세 사람 판. 방장이 옮겨 주어야 서로의 수를 받는다. */
    private class TurnState(val moves: Int, val players: Int)
    private object Rotate : NestGame<TurnState> {
        override val id = 251
        override val version = 1
        override val minPlayers = 3
        override val maxPlayers = 3
        override fun initial(seed: Int, players: Int) = TurnState(0, players)
        override fun turn(s: TurnState) = if (s.moves >= 9) -1 else s.moves % s.players
        override fun apply(s: TurnState, seat: Int, move: ByteArray) = if (turn(s) == seat) TurnState(s.moves + 1, s.players) else null
        override fun outcome(s: TurnState): Outcome? = if (s.moves >= 9) Outcome(-1) else null
        override fun legal(s: TurnState) = listOf(byteArrayOf(1))
        override fun ui(s: TurnState, viewer: Int, sel: Long, players: Int) = Ui(Lbl(Msg.NONE), emptyList())
    }

    @Test fun guests_in_different_rooms_play_through_the_host_relay() {
        val pubRoom = "pub"
        val rooms = MatchRooms(pubRoom)
        rooms.add("dmA"); rooms.add("dmB")
        val inbox = ArrayDeque<Triple<String, Int, ByteArray>>() // 방, 보낸 사람, 내용
        val peers = LinkedHashMap<Int, NetMatch<TurnState>>()
        val roomOf = mapOf(2 to "dmA", 3 to "dmB")
        fun post(from: Int, m: GameCodec.Msg) {
            val body = GameCodec.encode(m)
            val targets = if (from == 1) rooms.targets(m) else listOf(roomOf.getValue(from))
            targets.forEach { inbox.add(Triple(it, from, body)) }
        }
        val host = NetMatch(Rotate, true, 1, { 1_000L }) { post(1, it) }.also { peers[1] = it }
        val a = NetMatch(Rotate, false, 2, { 1_000L }) { post(2, it) }.also { peers[2] = it }
        val b = NetMatch(Rotate, false, 3, { 1_000L }) { post(3, it) }.also { peers[3] = it }
        fun pump() {
            var guard = 0
            while (inbox.isNotEmpty() && guard++ < 10_000) {
                val (room, from, body) = inbox.removeFirst()
                val msg = GameCodec.decode(body)!!
                // 방장은 두 방 모두에 있고, 참가자는 자기 1:1 방에만 있다.
                if (from != 1) {
                    rooms.relay(room, from, host.match, msg).forEach { (r, relayed) -> inbox.add(Triple(r, 1, relayed)) }
                    host.onSignal(from, msg)
                }
                roomOf.forEach { (who, r) -> if (who != from && r == room) peers.getValue(who).onSignal(from, msg) }
            }
        }
        host.open(77, 5); a.join(77); b.join(77); pump()
        host.beat(); pump()
        assertEquals(3, host.seatCount)
        assertTrue(host.start()); pump()
        assertNotNull(a.session); assertNotNull(b.session)
        // 자리 0 방장 → 1 → 2 차례. A 의 수가 방장을 거쳐 B 에게 닿아야 B 가 둘 수 있다.
        val seatA = a.mySeat; val seatB = b.mySeat
        assertTrue(host.play(byteArrayOf(1))); pump()
        val first = if (seatA == 1) a else b
        val second = if (seatA == 1) b else a
        assertTrue(first.play(byteArrayOf(1))); pump()
        assertEquals(2, second.session!!.moveCount)
        assertTrue(second.play(byteArrayOf(1))); pump()
        assertEquals(3, first.session!!.moveCount)
        assertEquals(3, host.session!!.moveCount)
        assertTrue(seatA != seatB)
    }

    @Test fun relay_from_someone_other_than_the_host_is_ignored() {
        val sent = ArrayList<GameCodec.Msg>()
        val guest = NetMatch(TicTacToe, false, 2, { 1_000L }) { sent += it }
        guest.join(9)
        guest.onSignal(1, GameCodec.Open(9, TicTacToe.id, TicTacToe.version, 2, 3))
        guest.onSignal(1, GameCodec.Roster(9, intArrayOf(1, 2), 0))
        guest.onSignal(1, GameCodec.Start(9, 2, rosterPrint(intArrayOf(1, 2))))
        assertNotNull(guest.session)
        // 방장이 아닌 사람이 방장의 수인 척 옮긴 신호
        assertFalse(guest.onSignal(5, GameCodec.Relay(9, 1, GameCodec.Move(9, 0, 0, byteArrayOf(4)))))
        // 방장이 자기 자신을 보낸 사람으로 적은 신호
        assertFalse(guest.onSignal(1, GameCodec.Relay(9, 1, GameCodec.Move(9, 0, 0, byteArrayOf(4)))))
        assertEquals(0, guest.session!!.moveCount)
    }

    private fun rosterPrint(hashes: IntArray): Int = hashes.indices.fold(17) { h, seat -> 31 * (31 * h + hashes[seat]) }
}
