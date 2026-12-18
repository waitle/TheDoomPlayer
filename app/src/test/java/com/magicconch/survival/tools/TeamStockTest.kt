package com.magicconch.survival.tools

import com.magicconch.survival.mesh.*
import org.junit.Assert.*
import org.junit.Test

class TeamStockTest {
    private val now = 1_800_000_000_000L
    private val room = Room("room", RoomKind.DM, "Friends", ByteArray(32), peerPub = "b")
    private val water = Supply("local", "Water", "식수", 12.0, "L", 0.0, "", location = "secret shelf", note = "private note", perDay = 3.0)
    private fun record(author: String, age: Long, stock: List<Supply>) = SituationRecord(
        room.id, author, "$age", now - age, 1, SituationRecord.SUPPLY, author, TeamStock.encode(stock), 37.0, 127.0, byteArrayOf(),
    )

    @Test fun sharingDoesNotExposePersonalMetadataOrDoubleCount() {
        val before = record("b", 30, listOf(water))
        assertFalse(before.text.contains(water.location))
        assertFalse(before.text.contains(water.note))
        val mine = record("a", 1, listOf(water))
        val theirs = record("b", 10, listOf(water.copy(qty = 6.0)))
        val history = TeamStock.timeline(room, "a", listOf(before, mine, theirs,
            record("x", 2, listOf(water)), mine.copy(roomId = "other"), record("b", SituationRecord.LIFETIME, listOf(water))), emptyList(), now)
        assertEquals(3, history.size)
        val actual = TeamStock.latest(history)
        assertEquals(2, actual.size)
        val days = SupplyMath.categoryDays(actual.flatMap { it.stock.orEmpty() }, SupplyFormula(adults = TeamStock.people(room, "a")))
        assertEquals("식수" to 3.0, days.single())
        val cleared = TeamStock.timeline(room, "a", listOf(before, theirs, record("b", 0, emptyList())), emptyList(), now)
        assertTrue(TeamStock.latest(cleared).single().stock!!.isEmpty())
        assertTrue(TeamStock.pins(cleared, now).isEmpty())
    }

    @Test fun rejectsUntrustedPositionsAndExpiredObstructions() {
        val pin = record("b", 20L, listOf(water)).copy(category = SituationRecord.STATUS, text = "ok")
        val older = pin.copy(created = now - 120000L)
        val expired = pin.copy(category = SituationRecord.OBSTRUCTION, created = now - SituationRecord.OBSTRUCTION_WINDOW)
        val position = ChatMessage("1", room.id, "b", "Nick", now, 1, MessageKind.LOCATION,
            LocationStamp(now - 5, 3).wireText(), 36.0, 128.0, trusted = true)
        val history = TeamStock.timeline(room, "a", listOf(pin, older, expired), listOf(position, position.copy(trusted = false)), now)
        assertEquals(4, history.size)
        assertEquals(36.0, TeamStock.pins(history, now).single().lat!!, 0.001)
        assertTrue(TeamStock.timeline(room.copy(kind = RoomKind.PUBLIC), "a", listOf(pin), listOf(position), now).isEmpty())
        assertNull(TeamStock.decode(pin.copy(category = SituationRecord.SUPPLY, text = "MC-stock/1 [[1]]")))
        assertNull(TeamStock.decode(pin.copy(category = SituationRecord.SUPPLY, text = "MC-stock/1 " + "X".repeat(641))))
    }
}
