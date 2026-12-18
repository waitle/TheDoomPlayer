package com.magicconch.survival.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.data.Prefs
import com.magicconch.survival.location.Geo
import com.magicconch.survival.location.TrackPoint
import com.magicconch.survival.location.Waypoint
import com.magicconch.survival.map.LatLong
import com.magicconch.survival.map.RouteOutcome
import com.magicconch.survival.mesh.supportsBoard
import com.magicconch.survival.mesh.FamilyAssignment
import com.magicconch.survival.mesh.FamilyBundle
import com.magicconch.survival.mesh.FamilyPoint
import androidx.lifecycle.compose.LifecycleResumeEffect
import org.json.JSONArray
import com.magicconch.survival.ui.Button
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.MapFocus
import com.magicconch.survival.ui.OutlinedButton
import com.magicconch.survival.ui.SectionTitle
import com.magicconch.survival.ui.ToolTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class FamilyPlan(
    val nearId: String = "",
    val alternateId: String = "",
    val notes: String = "",
    val trackName: String = "",
    val assignments: List<FamilyAssignment> = emptyList(),
    val source: String = "",
) {
    fun encode(): String = JSONObject()
        .put("near", nearId)
        .put("alternate", alternateId)
        .put("notes", notes)
        .put("track", trackName)
        .put("tasks", JSONArray(assignments.map { JSONArray(listOf(it.person, it.duty, it.supply)) }))
        .put("source", source)
        .toString()

    fun points(waypoints: List<Waypoint>): Pair<Waypoint?, Waypoint?> {
        val near = waypoints.find { it.id == nearId }
        val alternate = waypoints.find { it.id == alternateId && !sameMeetingPoint(it, near) }
        return near to alternate
    }

    fun select(alternate: Boolean, point: Waypoint?, other: Waypoint?): FamilyPlan {
        if (point != null && sameMeetingPoint(point, other)) return this
        val id = point?.id.orEmpty()
        return when {
            alternate && id != alternateId -> copy(alternateId = id, trackName = "")
            !alternate && id != nearId -> copy(nearId = id, trackName = "")
            else -> this
        }
    }

    companion object {
        const val KEY = "family_plan_v1"
        const val MAX_NOTE_CHARS = FamilyBundle.NOTE_CHARS

        fun load(prefs: Prefs): FamilyPlan = decode(prefs.getString(KEY))

        fun decode(encoded: String?): FamilyPlan = encoded?.let { raw ->
            runCatching {
                val data = JSONObject(raw)
                val tasks = data.optJSONArray("tasks")
                FamilyPlan(
                    nearId = data.optString("near").take(128),
                    alternateId = data.optString("alternate").take(128),
                    notes = data.optString("notes").take(MAX_NOTE_CHARS),
                    trackName = data.optString("track").take(128),
                    assignments = List(minOf(tasks?.length() ?: 0, FamilyBundle.MAX_ASSIGNMENTS)) { i ->
                        val task = requireNotNull(tasks).getJSONArray(i)
                        FamilyAssignment(task.getString(0).take(FamilyBundle.FIELD_CHARS),
                            task.getString(1).take(FamilyBundle.FIELD_CHARS), task.getString(2).take(FamilyBundle.FIELD_CHARS))
                    },
                    source = data.optString("source").take(32),
                )
            }.getOrNull()
        } ?: FamilyPlan()

        fun sameMeetingPoint(a: Waypoint, b: Waypoint?): Boolean = b != null &&
            (a.id == b.id || (a.lat == b.lat && a.lon == b.lon))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FamilyPlanScreen(onNav: (String) -> Unit) {
    val app = LocalApp.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val waypoints by app.waypoints.items.collectAsStateWithLifecycle()
    val rooms by app.mesh.rooms.collectAsStateWithLifecycle()
    val mesh by app.mesh.status.collectAsStateWithLifecycle()
    var plan by remember { mutableStateOf(FamilyPlan.load(app.prefs)) }
    LifecycleResumeEffect(app) {
        plan = FamilyPlan.load(app.prefs)
        onPauseOrDispose {}
    }
    val (near, alternate) = plan.points(waypoints)
    val trackName = plan.trackName
    val savedTrack = remember(trackName) {
        app.tracks.saved().firstOrNull { it.name == trackName }
    }
    var choosing by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var createPoint by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var editNotes by rememberSaveable { mutableStateOf(false) }
    var share by rememberSaveable { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var planning by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Int?>(null) }

    fun update(newPlan: FamilyPlan) {
        val edited = newPlan.copy(source = "")
        app.prefs.putString(FamilyPlan.KEY, edited.encode())
        plan = edited
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ToolTitle(stringResource(R.string.tool_family))
        Text(stringResource(R.string.family_hint))
        MeetingCard(
            R.string.family_near, near, { choosing = false },
            onMap = {
                MapFocus.pending.value = MapFocus.Place(it.id)
                onNav("tool/family/map")
            },
            onCompass = {
                CompassTargets.set(app.prefs, CoordTarget(it.lat, it.lon, it.name))
                CompassTargets.justPicked = true
                onNav("tool/compass")
            },
        )
        MeetingCard(
            R.string.family_alternate, alternate, { choosing = true },
            onMap = {
                MapFocus.pending.value = MapFocus.Place(it.id)
                onNav("tool/family/map")
            },
            onCompass = {
                CompassTargets.set(app.prefs, CoordTarget(it.lat, it.lon, it.name))
                CompassTargets.justPicked = true
                onNav("tool/compass")
            },
        )
        if (near != null && alternate != null) {
            if (savedTrack != null) {
                OutlinedButton(onClick = {
                    MapFocus.pending.value = MapFocus.Track(savedTrack.name)
                    onNav("tool/family/map")
                }) { Text(stringResource(R.string.family_open_route)) }
            } else {
                OutlinedButton(enabled = !planning, onClick = {
                    if (planning) return@OutlinedButton
                    message = null
                    planning = true
                    scope.launch {
                        try {
                            val start = LatLong(near.lat, near.lon)
                            val end = LatLong(alternate.lat, alternate.lon)
                            when (val result = app.routes.checkWalkingRoute(start, end)) {
                                is RouteOutcome.Found -> {
                                    // The result only belongs to the two places used in this calculation.
                                    if (plan.nearId == near.id && plan.alternateId == alternate.id) {
                                        val title = resources.getString(R.string.family_route_name)
                                        val file = withContext(Dispatchers.IO) {
                                            val time = System.currentTimeMillis()
                                            app.tracks.saveRoute(title, result.route.points.map {
                                                TrackPoint(it.latitude, it.longitude, 0.0, time)
                                            })
                                        }
                                        if (file != null && plan.nearId == near.id && plan.alternateId == alternate.id) {
                                            update(plan.copy(trackName = file.name))
                                        } else if (file == null) {
                                            message = R.string.family_save_failed
                                        }
                                    }
                                }
                                is RouteOutcome.NoData -> message = R.string.family_route_data
                                is RouteOutcome.NotFound -> message = R.string.family_route_unavailable
                            }
                        } finally {
                            planning = false
                        }
                    }
                }) { Text(stringResource(if (planning) R.string.family_planning else R.string.family_save_route)) }
            }
        }
        message?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
        InfoCard {
            SectionTitle(stringResource(R.string.family_notes))
            FamilyAssignments(plan.assignments) { update(plan.copy(assignments = it)) }
            Text(plan.notes.ifBlank { stringResource(R.string.family_notes_hint) })
            TextButton(onClick = { editNotes = true }) { Text(stringResource(R.string.family_edit_notes)) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { onNav("tool/supplies") }) { Text(stringResource(R.string.family_supplies)) }
            OutlinedButton(onClick = { onNav("tool/board") }) { Text(stringResource(R.string.sit_title)) }
            OutlinedButton(onClick = { onNav("tool/team") }) { Text(stringResource(R.string.team_title)) }
        }
        Button(onClick = { share = true }, enabled = near != null && alternate != null && !planning && !sending) {
            Text(stringResource(R.string.family_share))
        }
        FamilyStatus(rooms.map { it.room }.filter { it.supportsBoard }, onNav)
    }

    choosing?.let { isAlternate ->
        val current = if (isAlternate) alternate else near
        val other = if (isAlternate) near else alternate
        AlertDialog(
            onDismissRequest = { choosing = null },
            title = { Text(stringResource(if (isAlternate) R.string.family_alternate else R.string.family_near)) },
            text = {
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    val choices = waypoints.filter { !FamilyPlan.sameMeetingPoint(it, other) }
                    if (choices.isEmpty()) item { Text(stringResource(R.string.family_no_places)) }
                    items(choices, key = { it.id }) { place ->
                        TextButton(
                            onClick = { update(plan.select(isAlternate, place, other)); choosing = null },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(place.name, Modifier.fillMaxWidth()) }
                    }
                    if (current != null) item {
                        TextButton(onClick = { update(plan.select(isAlternate, null, other)); choosing = null }) {
                            Text(stringResource(R.string.family_clear_place))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { choosing = null; createPoint = isAlternate }) {
                    Text(stringResource(R.string.family_add_coordinates))
                }
            },
            dismissButton = {
                TextButton(onClick = { choosing = null }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }
    createPoint?.let { isAlternate ->
        val other = if (isAlternate) near else alternate
        NewMeetingPoint(
            other = other,
            onDismiss = { createPoint = null },
            onSave = { name, lat, lon ->
                val point = app.waypoints.add(name, lat, lon, 0.0, "기본")
                update(plan.select(isAlternate, point, other))
                createPoint = null
            },
        )
    }
    if (editNotes) {
        var notes by rememberSaveable { mutableStateOf(plan.notes) }
        AlertDialog(
            onDismissRequest = { editNotes = false },
            title = { Text(stringResource(R.string.family_notes)) },
            text = {
                OutlinedTextField(
                    notes,
                    { if (it.length <= FamilyPlan.MAX_NOTE_CHARS) notes = it },
                    label = { Text(stringResource(R.string.family_notes_hint)) },
                    maxLines = 4,
                )
            },
            confirmButton = {
                TextButton(onClick = { update(plan.copy(notes = notes.trim())); editNotes = false }) {
                    Text(stringResource(R.string.mp_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { editNotes = false }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }
    if (share && near != null && alternate != null) {
        val privateRooms = rooms.map { it.room }.filter { it.supportsBoard }
        AlertDialog(
            onDismissRequest = { if (!sending) share = false },
            title = { Text(stringResource(R.string.family_share)) },
            text = {
                LazyColumn(Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        Text(stringResource(R.string.family_bundle_hint))
                        if (savedTrack != null) Text(stringResource(R.string.family_route_name))
                    }
                    if (privateRooms.isEmpty()) item { Text(stringResource(R.string.sit_no_room)) }
                    if (privateRooms.isNotEmpty() && mesh.links == 0) item {
                        Text(stringResource(R.string.family_share_waiting))
                    }
                    items(privateRooms, key = { it.id }) { room ->
                        OutlinedButton(
                            enabled = !sending,
                            onClick = {
                                // Private rooms can be closed while the dialog is open.
                                if (app.mesh.rooms.value.none { it.room.id == room.id && it.room.supportsBoard }) {
                                    share = false
                                    return@OutlinedButton
                                }
                                if (sending) return@OutlinedButton
                                sending = true
                                message = null
                                scope.launch {
                                    val points = withContext(Dispatchers.IO) {
                                        savedTrack?.let { file -> app.tracks.readFile(file).map { it.lat to it.lon } }.orEmpty()
                                    }
                                    if (savedTrack != null && points.size < 2) {
                                        message = R.string.family_save_failed
                                        sending = false
                                        share = false
                                        return@launch
                                    }
                                    fun point(w: Waypoint) = FamilyPoint(w.name.take(FamilyBundle.PLACE_CHARS), w.lat, w.lon)
                                    val bundle = FamilyBundle(point(near), point(alternate), plan.notes, plan.assignments, points)
                                    app.mesh.sendFamilyPlan(room.id, bundle) { queued ->
                                        sending = false
                                        share = false
                                        if (queued && scope.coroutineContext[kotlinx.coroutines.Job]?.isActive == true) onNav("mesh/room/${room.id}")
                                        else message = R.string.sit_failed
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(room.displayName) }
                    }
                }
            },
            confirmButton = {
                if (privateRooms.isEmpty() || !mesh.enabled) TextButton(enabled = !sending, onClick = {
                    share = false
                    onNav("tool/mesh")
                }) { Text(stringResource(R.string.sit_messenger)) }
            },
            dismissButton = {
                TextButton(enabled = !sending, onClick = { share = false }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MeetingCard(
    title: Int,
    point: Waypoint?,
    onPick: () -> Unit,
    onMap: (Waypoint) -> Unit,
    onCompass: (Waypoint) -> Unit,
) {
    InfoCard {
        SectionTitle(stringResource(title))
        if (point != null) {
            Text(point.name, style = MaterialTheme.typography.titleMedium)
            Text(Geo.formatCoord(point.lat, point.lon, false), style = MaterialTheme.typography.bodySmall)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (point != null) {
                OutlinedButton(onClick = { onMap(point) }) { Text(stringResource(R.string.family_open_map)) }
                TextButton(onClick = { onCompass(point) }) { Text(stringResource(R.string.tool_compass)) }
            }
            TextButton(onClick = onPick) {
                Text(stringResource(if (point == null) R.string.family_pick_place else R.string.family_change_place))
            }
        }
    }
}

@Composable
private fun NewMeetingPoint(other: Waypoint?, onDismiss: () -> Unit, onSave: (String, Double, Double) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var coordinates by rememberSaveable { mutableStateOf("") }
    val position = remember(coordinates) { CoordParser.parse(coordinates) }
    val duplicate = position != null && other != null && other.lat == position.first && other.lon == position.second
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.family_add_coordinates)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(64) }, label = { Text(stringResource(R.string.family_place_name)) }, singleLine = true)
                OutlinedTextField(coordinates, { coordinates = it.take(180) },
                    label = { Text(stringResource(R.string.family_coordinates)) }, singleLine = true)
                if (duplicate) Text(stringResource(R.string.family_same_place), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && position != null && !duplicate, onClick = {
                position?.let { onSave(name.trim(), it.first, it.second) }
            }) { Text(stringResource(R.string.mp_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}
