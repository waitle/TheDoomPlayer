package com.magicconch.survival.tools

import com.magicconch.survival.mesh.ChatMessage
import com.magicconch.survival.mesh.LocationStamp
import com.magicconch.survival.mesh.MessageKind
import com.magicconch.survival.mesh.Room
import com.magicconch.survival.mesh.RoomKind
import com.magicconch.survival.mesh.SituationRecord
import com.magicconch.survival.mesh.boardMember
import com.magicconch.survival.mesh.supportsBoard
import org.json.JSONArray
import java.time.LocalDate

/** One signed board observation is the complete public-to-this-room snapshot of a member. */
internal object TeamStock {
    private const val PREFIX = "MC-stock/1 "
    const val MAX_BYTES = 640
    val categories = listOf("식수", "식량")

    fun encode(items: List<Supply>): String {
        val data = JSONArray()
        for (item in items) {
            data.put(JSONArray().put(item.name).put(item.category).put(item.qty)
                .put(item.unit).put(item.expiry).put(item.perDay))
        }
        return PREFIX + data.toString()
    }

    fun decode(row: SituationRecord): List<Supply>? {
        if (row.category != SituationRecord.SUPPLY || !row.text.startsWith(PREFIX)) return null
        return runCatching {
            require(row.text.toByteArray().size <= MAX_BYTES)
            val rows = JSONArray(row.text.removePrefix(PREFIX))
            List(rows.length()) { i ->
                val fields = rows.getJSONArray(i)
                require(fields.length() == 6)
                val name = fields.getString(0)
                val cat = fields.getString(1)
                val qty = fields.getDouble(2)
                val unit = fields.getString(3)
                val expiry = fields.getString(4)
                val rate = fields.getDouble(5)
                require(name.isNotBlank() && cat in categories && unit.isNotBlank())
                require(qty.isFinite() && qty >= 0 && rate.isFinite() && rate >= 0)
                if (expiry.isNotBlank()) LocalDate.parse(expiry)
                Supply("${row.key}:$i", name, cat, qty, unit, 0.0, expiry, perDay = rate)
            }
        }.getOrNull()
    }

    fun people(room: Room, self: String): Int = if (room.kind == RoomKind.DM) 2 else
        (room.members.map { it.pubHex } + self).toSet().size

    fun timeline(room: Room, self: String, records: List<SituationRecord>, messages: List<ChatMessage>, now: Long): List<TeamEvent> {
        if (!room.supportsBoard) return emptyList()
        val board = records.filter { it.roomId == room.id && it.expires > now && it.category != SituationRecord.WITHDRAWN &&
            room.boardMember(it.author, self) }.map {
            TeamEvent(it.created, it.nick, it.author, it.lat, it.lon, it, decode(it))
        }
        val locations = messages.mapNotNull { msg ->
            if (msg.roomId != room.id || msg.kind != MessageKind.LOCATION || !msg.trusted ||
                !room.boardMember(msg.senderPub, self) || msg.lat == null || msg.lon == null) return@mapNotNull null
            val at = LocationStamp.read(msg.text)?.measuredAt ?: return@mapNotNull null
            if (at !in (now - SituationRecord.LIFETIME + 1)..now) return@mapNotNull null
            TeamEvent(at, msg.senderNick, msg.senderPub, msg.lat, msg.lon)
        }
        return (board + locations).sortedByDescending { it.at }
    }

    fun latest(events: List<TeamEvent>) = events.filter { it.stock != null }.distinctBy { it.author }

    fun pins(events: List<TeamEvent>, now: Long): List<TeamEvent> {
        val latestStock = latest(events).mapNotNull { it.row?.key }.toSet()
        val positions = mutableSetOf<String>()
        return events.filter { event ->
            val row = event.row
            when {
                event.lat == null || event.lon == null -> false
                row == null || row.category == SituationRecord.STATUS -> positions.add(event.author)
                event.stock != null -> row.key in latestStock && event.stock.isNotEmpty()
                row.category == SituationRecord.OBSTRUCTION -> row.activeObstruction(now)
                else -> true
            }
        }
    }
}

internal data class TeamEvent(
    val at: Long, val nick: String, val author: String, val lat: Double?, val lon: Double?,
    val row: SituationRecord? = null, val stock: List<Supply>? = null,
)
