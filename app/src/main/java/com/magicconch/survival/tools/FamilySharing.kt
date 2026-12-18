package com.magicconch.survival.tools

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.location.Geo
import com.magicconch.survival.location.TrackPoint
import com.magicconch.survival.location.Waypoint
import com.magicconch.survival.mesh.*
import com.magicconch.survival.ui.AlertDialog
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.SectionTitle
import com.magicconch.survival.ui.TrackLocation
import com.magicconch.survival.ui.rememberLocGate
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date
import java.util.UUID

private fun FamilyAssignment.label() = listOf(person, duty, supply).filter { it.isNotBlank() }.joinToString(" · ")

@Composable
internal fun FamilyAssignments(tasks: List<FamilyAssignment>, save: (List<FamilyAssignment>) -> Unit) {
    var edit by rememberSaveable { mutableIntStateOf(-1) }
    tasks.forEachIndexed { index, assignment ->
        TextButton(onClick = { edit = index }) { Text(assignment.label()) }
    }
    if (tasks.size < FamilyBundle.MAX_ASSIGNMENTS) {
        TextButton(onClick = { edit = tasks.size }) { Text(stringResource(R.string.family_assign)) }
    }
    if (edit !in 0..tasks.size) return
    val original = tasks.getOrNull(edit)
    var person by rememberSaveable(edit) { mutableStateOf(original?.person.orEmpty()) }
    var role by rememberSaveable(edit) { mutableStateOf(original?.duty.orEmpty()) }
    var supplies by rememberSaveable(edit) { mutableStateOf(original?.supply.orEmpty()) }
    AlertDialog(
        onDismissRequest = { edit = -1 },
        title = { Text(stringResource(R.string.family_assign)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(person, { person = it.take(FamilyBundle.FIELD_CHARS) }, singleLine = true,
                    label = { Text(stringResource(R.string.family_person)) })
                OutlinedTextField(role, { role = it.take(FamilyBundle.FIELD_CHARS) }, singleLine = true,
                    label = { Text(stringResource(R.string.family_role)) })
                OutlinedTextField(supplies, { supplies = it.take(FamilyBundle.FIELD_CHARS) }, singleLine = true,
                    label = { Text(stringResource(R.string.tool_supplies)) })
                if (original != null) TextButton(onClick = {
                    save(tasks.filterIndexed { i, _ -> i != edit })
                    edit = -1
                }) { Text(stringResource(R.string.common_delete)) }
            }
        },
        confirmButton = {
            TextButton(enabled = person.isNotBlank() && (role.isNotBlank() || supplies.isNotBlank()), onClick = {
                val item = FamilyAssignment(person.trim(), role.trim(), supplies.trim())
                save(tasks.toMutableList().apply { if (edit == size) add(item) else set(edit, item) })
                edit = -1
            }) { Text(stringResource(R.string.mp_save)) }
        },
        dismissButton = { TextButton(onClick = { edit = -1 }) { Text(stringResource(R.string.common_cancel)) } },
    )
}

@Composable
internal fun FamilyStatus(rooms: List<Room>, onNav: (String) -> Unit) {
    if (rooms.isEmpty()) return
    val app = LocalApp.current
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val room = rooms.firstOrNull { it.id == selected } ?: rooms.first()
    val mesh by app.mesh.status.collectAsStateWithLifecycle()
    val records by app.mesh.boardRecords.collectAsStateWithLifecycle()
    val battery by app.battery.state.collectAsStateWithLifecycle()
    val reading by app.location.fix.collectAsStateWithLifecycle()
    val gate = rememberLocGate()
    val now by produceState(System.currentTimeMillis()) {
        while (true) { delay(5_000); value = System.currentTimeMillis() }
    }
    val latest = remember(records, room, mesh.userPub, now) {
        records.filter { it.roomId == room.id && it.category == SituationRecord.STATUS && it.expires > now &&
            room.boardMember(it.author, mesh.userPub) }.sortedByDescending { it.created }.distinctBy { it.author }
    }
    InfoCard {
        SectionTitle(stringResource(R.string.sit_status))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            rooms.forEach { entry ->
                FilterChip(selected = room.id == entry.id, onClick = { selected = entry.id }, label = { Text(entry.displayName) })
            }
        }
        key(room.id) {
            var includeLocation by remember { mutableStateOf(false) }
            var sending by remember { mutableStateOf(false) }
            var failed by remember { mutableStateOf(false) }
            val batteryText = if (battery.percent in 0..100) stringResource(R.string.hm_alert_battery, battery.percent) else null
            val checkIn = listOfNotNull(stringResource(R.string.hm_beacon_quick_safe), batteryText).joinToString(" · ")
            TrackLocation("family-check-in", 5000L, includeLocation && gate.granted.value)
            val fix = reading?.takeIf { includeLocation && gate.granted.value && it.ageMs() in 0L..59_999L }
            Text(stringResource(R.string.sit_scope))
            FilterChip(selected = includeLocation, onClick = {
                includeLocation = !includeLocation
                if (includeLocation && !gate.granted.value) gate.request()
            }, label = { Text(if (fix != null) Geo.formatCoord(fix.lat, fix.lon, false) else stringResource(R.string.sit_attach)) })
            TextButton(enabled = !sending && (!includeLocation || fix != null), onClick = {
                if (sending || (includeLocation && (fix == null || !gate.granted.value || fix.ageMs() !in 0L..59_999L))) return@TextButton
                sending = true
                app.mesh.writeBoard(room.id, null, SituationRecord.STATUS, checkIn, fix?.lat, fix?.lon) { ok ->
                    sending = false
                    failed = !ok
                    if (ok) includeLocation = false
                }
            }) { Text(stringResource(R.string.sit_post) + " · " + checkIn) }
            if (!mesh.enabled) TextButton(onClick = { onNav("tool/mesh") }) { Text(stringResource(R.string.sit_offline)) }
            if (failed) Text(stringResource(R.string.sit_failed))
        }
        if (latest.isEmpty()) Text(stringResource(R.string.sit_empty))
        latest.forEach { row ->
            val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(row.created))
            Text("${row.nick} · $time")
            Text(row.text)
            if (row.lat != null && row.lon != null) Text(Geo.formatCoord(row.lat, row.lon, false))
        }
    }
}

@Composable
internal fun FamilyMessage(room: Room, message: ChatMessage) {
    val app = LocalApp.current
    val data = message.data ?: return
    val bundle = remember(message.id) { FamilyBundle.decode(data) } ?: return
    val routeTitle = stringResource(R.string.family_route_name)
    Text(stringResource(R.string.tool_family) + " · " + message.id.take(8))
    Text(bundle.label)
    if (bundle.route.isNotEmpty()) Text(routeTitle)
    bundle.assignments.forEach { Text(it.label()) }
    if (bundle.notes.isNotBlank()) Text(bundle.notes)
    if (message.mine || !message.trusted || !room.supportsBoard) return
    var show by remember(message.id) { mutableStateOf(false) }
    var saved by remember(message.id) { mutableStateOf(FamilyPlan.load(app.prefs).source == message.id) }
    androidx.lifecycle.compose.LifecycleResumeEffect(message.id) {
        saved = FamilyPlan.load(app.prefs).source == message.id
        onPauseOrDispose {}
    }
    var failed by remember(message.id) { mutableStateOf(false) }
    TextButton(enabled = !saved, onClick = { show = true }) {
        Text(stringResource(if (saved) R.string.family_saved else R.string.mp_save))
    }
    if (show) AlertDialog(
        onDismissRequest = { show = false },
        title = { Text(stringResource(R.string.tool_family)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.family_replace))
                listOf(bundle.near, bundle.alternate).forEach { Text(it.name + " · " + Geo.formatCoord(it.lat, it.lon, false)) }
                if (failed) Text(stringResource(R.string.family_save_failed))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (saved || !show) return@TextButton
                val current = app.mesh.rooms.value.firstOrNull { it.room.id == room.id }?.room
                if (current?.boardMember(message.senderPub, app.mesh.status.value.userPub) != true) {
                    show = false
                    return@TextButton
                }
                saved = runCatching { app.importFamily(bundle, message.id, routeTitle) }.isSuccess
                failed = !saved
                if (saved) {
                    show = false
                    app.mesh.confirmFamilySave(room.id, message.id)
                }
            }) { Text(stringResource(R.string.mp_save)) }
        },
        dismissButton = { TextButton(onClick = { show = false }) { Text(stringResource(R.string.common_cancel)) } },
    )
}

private fun SurvivalApp.importFamily(bundle: FamilyBundle, id: String, title: String) {
    val previous = FamilyPlan.load(prefs)
    val now = System.currentTimeMillis()
    fun FamilyPoint.waypoint() = Waypoint(UUID.randomUUID().toString(), name, lat, lon, 0.0, "기본", now)
    val nearPin = bundle.near.waypoint()
    val alternatePin = bundle.alternate.waypoint()
    val track = if (bundle.route.isEmpty()) null else checkNotNull(tracks.saveRoute(title,
        bundle.route.map { (lat, lon) -> TrackPoint(lat, lon, 0.0, now) }))
    try {
        waypoints.importMeetingPoints(nearPin, alternatePin) { near, alternate ->
            val next = FamilyPlan(near.id, alternate.id, bundle.notes, track?.name.orEmpty(), bundle.assignments, id)
            prefs.restore(mapOf(FamilyPlan.KEY to next.encode()))
        }
    } catch (failure: Exception) {
        prefs.putString(FamilyPlan.KEY, previous.encode())
        if (track != null) tracks.delete(track)
        throw failure
    }
}
