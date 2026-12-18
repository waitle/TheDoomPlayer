package com.magicconch.survival.tools

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.location.Geo
import com.magicconch.survival.mesh.Room
import com.magicconch.survival.mesh.SituationRecord
import com.magicconch.survival.mesh.supportsBoard
import com.magicconch.survival.ui.*
import java.text.DateFormat
import java.time.LocalDate
import java.util.Date

@Composable
internal fun teamStockLabel(items: List<Supply>): String {
    val res = LocalResources.current
    if (items.isEmpty()) return stringResource(R.string.team_cleared)
    return items.joinToString(" · ") { it.name + " " + qtyText(res, it.qty, it.unit) }
}

@Composable
fun TeamScreen(onNav: (String) -> Unit) {
    val mesh = LocalApp.current.mesh
    val rooms by mesh.rooms.collectAsStateWithLifecycle()
    val privateRooms = rooms.map { it.room }.filter { it.supportsBoard }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val room = privateRooms.firstOrNull { it.id == selected } ?: privateRooms.firstOrNull().takeIf { selected == null }
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ToolTitle(stringResource(R.string.team_title))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            privateRooms.forEach { r ->
                FilterChip(selected = r.id == room?.id, onClick = { selected = r.id }, label = { Text(r.displayName) })
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = { onNav("tool/team/map?room=" + (room?.id ?: "local")) }) { Text(stringResource(R.string.team_map)) }
            OutlinedButton(onClick = { onNav("tool/family") }) { Text(stringResource(R.string.tool_family)) }
            OutlinedButton(onClick = { onNav("tool/board") }) { Text(stringResource(R.string.sit_title)) }
        }
        if (room == null) {
            Text(stringResource(R.string.sit_no_room))
            Button(onClick = { onNav("tool/mesh") }) { Text(stringResource(R.string.sit_messenger)) }
        } else key(room.id) { RoomDashboard(room, onNav) }
    }
}

@Composable
private fun RoomDashboard(room: Room, nav: (String) -> Unit) {
    val app = LocalApp.current
    val mesh = app.mesh
    val state by mesh.status.collectAsStateWithLifecycle()
    val board by mesh.boardRecords.collectAsStateWithLifecycle()
    val messages by mesh.messages.collectAsStateWithLifecycle()
    val now = rememberNow(30_000L)
    val events = remember(room, state.userPub, board, messages, now) {
        TeamStock.timeline(room, state.userPub, board, messages[room.id].orEmpty(), now)
    }
    val formula by app.supplies.formula.collectAsStateWithLifecycle()
    val people = TeamStock.people(room, state.userPub)
    val latest = TeamStock.latest(events).filter { !it.stock.isNullOrEmpty() }
    val totals = latest.flatMap { it.stock.orEmpty() }
    val today = LocalDate.now()
    val days = SupplyMath.categoryDays(totals, SupplyFormula(adults = people), today).toMap()
    val usable = totals.filter { it.expiry.isBlank() || !LocalDate.parse(it.expiry).isBefore(today) }
    val res = LocalResources.current
    var sharing by rememberSaveable { mutableStateOf(false) }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!state.enabled) item {
            TextButton(onClick = { nav("tool/mesh") }) { Text(stringResource(R.string.sit_offline)) }
        }
        item {
            InfoCard {
                SectionTitle(stringResource(R.string.team_summary, latest.size, people))
                Text(stringResource(R.string.tl_sup_survival_goal, formula.targetDays))
                TeamStock.categories.forEach { category ->
                    val count = days[category]
                    val value = if (count == null) stringResource(R.string.sf_unknown)
                        else stringResource(R.string.sf_days, fmtDays(count))
                    val short = count != null && count < formula.targetDays
                    val grouped = usable.filter { it.category == category }.groupBy { it.name to it.unit }
                    Text(categoryLabel(category) + " · " + value + if (short) " · " + stringResource(R.string.tl_sup_low_warn) else "",
                        color = if (short) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                    if (grouped.isNotEmpty()) Text(stringResource(R.string.tl_sup_pack_total, grouped.entries.joinToString(" · ") { (key, rows) ->
                        key.first + " " + qtyText(res, rows.sumOf { it.qty }, key.second)
                    }))
                }
                val unknown = usable.count { it.perDay <= 0.0 && it.qty > 0 }
                if (unknown > 0) Text(stringResource(R.string.sf_missing_rates, unknown))
                val expired = totals.size - usable.size
                if (expired > 0) Text(stringResource(R.string.sf_expired, expired))
                latest.forEach { entry ->
                    Text(entry.nick + " · " + teamStockLabel(entry.stock.orEmpty()) + " · " + teamTime(entry.at))
                }
                OutlinedButton(onClick = { sharing = true }) { Text(stringResource(R.string.team_publish)) }
            }
        }
        item { SectionTitle(stringResource(R.string.team_timeline)) }
        if (events.isEmpty()) item { Text(stringResource(R.string.sit_empty)) }
        items(events) { event ->
            InfoCard {
                val type = when (event.row?.category) {
                    SituationRecord.OBSTRUCTION -> R.string.sit_obstruction
                    SituationRecord.SUPPLY -> R.string.sit_water
                    SituationRecord.SHELTER -> R.string.sit_shelter
                    SituationRecord.STATUS -> R.string.sit_status
                    else -> R.string.ms_preview_location
                }
                SectionTitle(stringResource(type) + " · " + event.nick + " · " + teamTime(event.at))
                if (event.stock != null) Text(teamStockLabel(event.stock))
                else event.row?.let { Text(it.text) }
                if (event.lat != null && event.lon != null) Text(Geo.formatCoord(event.lat, event.lon, false))
                if (event.row?.category == SituationRecord.OBSTRUCTION && !event.row.activeObstruction(now)) {
                    Text(stringResource(R.string.obstruction_archive))
                }
            }
        }
    }
    if (sharing) StockDialog(room, latest.any { it.author == state.userPub }) { sharing = false }
}

internal fun teamTime(at: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(at))

@Composable
private fun StockDialog(room: Room, canClear: Boolean, close: () -> Unit) {
    val app = LocalApp.current
    val all by app.supplies.items.collectAsStateWithLifecycle()
    val places by app.waypoints.items.collectAsStateWithLifecycle()
    val eligible = all.filter { it.category in TeamStock.categories && it.qty.isFinite() && it.qty > 0 &&
        it.perDay.isFinite() && it.perDay >= 0 && (it.expiry.isBlank() ||
        runCatching { !LocalDate.parse(it.expiry).isBefore(LocalDate.now()) }.getOrDefault(false)) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var pinId by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val chosen = eligible.filter { it.id in selected }
    val body = TeamStock.encode(chosen)
    val fits = body.toByteArray().size <= TeamStock.MAX_BYTES
    val pin = places.firstOrNull { it.id == pinId }
    AlertDialog(
        onDismissRequest = { if (!sending) close() },
        title = { Text(room.displayName + " · " + stringResource(R.string.team_publish)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 390.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                item { Text(stringResource(R.string.team_consent)) }
                item { Text(stringResource(R.string.sit_scope)) }
                if (eligible.isEmpty()) item { Text(stringResource(R.string.drill_need_food)) }
                items(eligible, key = { it.id }) { item ->
                    val checked = item.id in selected
                    FilterChip(selected = checked, enabled = !sending, onClick = {
                        selected = if (checked) selected - item.id else selected + item.id
                    }, label = {
                        val rate = if (item.perDay > 0) qtyText(item.perDay, item.unit) else "—"
                        Text(listOf(item.name, qtyText(item.qty, item.unit), item.expiry, stringResource(R.string.team_rate, rate))
                            .filter(String::isNotBlank).joinToString(" · "))
                    })
                }
                if (chosen.isNotEmpty() && places.isNotEmpty()) item {
                    SectionTitle(stringResource(R.string.team_pin))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        places.forEach { place ->
                            FilterChip(selected = place.id == pinId, enabled = !sending,
                                onClick = { pinId = place.id.takeUnless { it == pinId } },
                                label = { Text(place.name + " · " + Geo.formatCoord(place.lat, place.lon, false)) })
                        }
                    }
                }
                if (!fits) item { Text(stringResource(R.string.team_limit), color = MaterialTheme.colorScheme.error) }
                if (failed) item { Text(stringResource(R.string.sit_failed), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = !sending && fits && (chosen.isNotEmpty() || canClear && selected.isEmpty()),
                onClick = {
                    if (sending) return@TextButton
                    sending = true
                    val location = pin.takeIf { chosen.isNotEmpty() }
                    app.mesh.writeBoard(room.id, null, SituationRecord.SUPPLY, body, location?.lat, location?.lon) { ok ->
                        sending = false
                        failed = !ok
                        if (ok) close()
                    }
                }) { Text(stringResource(if (chosen.isEmpty() && canClear) R.string.team_clear else R.string.sit_post)) }
        },
        dismissButton = { TextButton(enabled = !sending, onClick = close) { Text(stringResource(R.string.common_cancel)) } },
    )
}
