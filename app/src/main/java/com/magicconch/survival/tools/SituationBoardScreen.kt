package com.magicconch.survival.tools

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.map.LatLong
import com.magicconch.survival.mesh.SituationRecord
import com.magicconch.survival.mesh.supportsBoard
import com.magicconch.survival.ui.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.text.DateFormat
import java.util.Date

private val categoryLabels = listOf(R.string.sit_status, R.string.sit_obstruction, R.string.sit_water, R.string.sit_shelter)

internal object SituationBoardPin {
    val pending = MutableStateFlow<LatLong?>(null)
}

@Composable
fun SituationBoardScreen() {
    val app = LocalApp.current
    val now = rememberNow(30_000L)
    val nav = LocalNav.current
    val mesh = app.mesh
    val rooms by mesh.rooms.collectAsStateWithLifecycle()
    val status by mesh.status.collectAsStateWithLifecycle()
    val entries by mesh.boardRecords.collectAsStateWithLifecycle()
    val privateRooms = rooms.map { it.room }.filter { it.supportsBoard }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val room = privateRooms.find { it.id == selected } ?: privateRooms.firstOrNull()
    val gate = rememberLocGate()
    val fix by app.location.fix.collectAsStateWithLifecycle()
    val pendingPin by SituationBoardPin.pending.collectAsStateWithLifecycle()
    var pinLat by rememberSaveable { mutableStateOf<Double?>(null) }
    var pinLon by rememberSaveable { mutableStateOf<Double?>(null) }
    LaunchedEffect(pendingPin) {
        pendingPin?.let { point ->
            pinLat = point.latitude
            pinLon = point.longitude
            SituationBoardPin.pending.compareAndSet(point, null)
        }
    }
    key(room?.id) {
        var category by rememberSaveable { mutableIntStateOf(SituationRecord.STATUS) }
        var edit by rememberSaveable { mutableStateOf<String?>(null) }
        var input by rememberSaveable { mutableStateOf("") }
        var lat by rememberSaveable { mutableStateOf<Double?>(null) }
        var lon by rememberSaveable { mutableStateOf<Double?>(null) }
        var askLocation by remember { mutableStateOf(false) }
        var waiting by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        LaunchedEffect(pinLat, pinLon) {
            if (pinLat != null && pinLon != null) {
                edit = null
                category = SituationRecord.OBSTRUCTION
                lat = pinLat
                lon = pinLon
                askLocation = false
            }
        }
        TrackLocation("situation", 5000, enabled = askLocation && gate.granted.value)
        LaunchedEffect(askLocation, gate.granted.value, fix) {
            val f = fix
            if (askLocation && gate.granted.value && f != null && f.ageMs() < 60_000) {
                lat = f.lat; lon = f.lon; askLocation = false
            }
        }

        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 14.dp)) {
            item { ToolTitle(stringResource(R.string.sit_title)) }
            item { TextButton(onClick = { nav("tool/team") }) { Text(stringResource(R.string.team_title)) } }
            if (room == null || !status.enabled) item {
                InfoCard {
                    Text(stringResource(if (room == null) R.string.sit_no_room else R.string.sit_offline))
                    OutlinedButton(onClick = { nav("tool/mesh") }) { Text(stringResource(R.string.sit_messenger)) }
                }
            }
            if (room != null) {
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        privateRooms.forEach {
                            FilterChip(it.id == room.id, { selected = it.id }, { Text(it.displayName) })
                        }
                    }
                }
                item {
                    InfoCard {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            categoryLabels.forEachIndexed { index, title ->
                                FilterChip(category == index + 1, { category = index + 1 }, { Text(stringResource(title)) })
                            }
                        }
                        OutlinedTextField(input, { if (it.toByteArray().size <= 640) input = it },
                            Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.sit_note)) }, maxLines = 4)
                        TextButton(onClick = {
                            if (lat != null || askLocation) {
                                lat = null; lon = null; askLocation = false; pinLat = null; pinLon = null
                            }
                            else { askLocation = true; if (!gate.granted.value) gate.request() }
                        }) { Text(if (lat != null) stringResource(R.string.sit_detach, lat ?: 0.0, lon ?: 0.0)
                            else stringResource(if (askLocation) R.string.sit_cancel_fix else R.string.sit_attach)) }
                        if (category == SituationRecord.OBSTRUCTION) {
                            Text(stringResource(R.string.obstruction_window, SituationRecord.OBSTRUCTION_WINDOW / 3_600_000),
                                style = MaterialTheme.typography.bodySmall)
                        }
                        Text(stringResource(R.string.sit_scope), style = MaterialTheme.typography.bodySmall)
                        Row {
                            Button(enabled = input.isNotBlank() && !waiting && !askLocation, onClick = {
                                waiting = true
                                mesh.writeBoard(room.id, edit, category, input.trim(), lat, lon) { ok ->
                                    waiting = false; failed = !ok
                                    if (ok) { input = ""; edit = null; lat = null; lon = null; pinLat = null; pinLon = null }
                                }
                            }) { Text(stringResource(if (edit == null) R.string.sit_post else R.string.sit_save)) }
                            if (edit != null) TextButton(onClick = { edit = null; input = ""; lat = null; lon = null; askLocation = false }) {
                                Text(stringResource(R.string.sit_cancel))
                            }
                        }
                        if (failed) Text(stringResource(R.string.sit_failed), color = MaterialTheme.colorScheme.error)
                    }
                }
                val visible = entries.filter { it.roomId == room.id && it.expires > now }
                if (visible.isEmpty()) item { Text(stringResource(R.string.sit_empty)) }
                items(visible, key = { it.key }) { row ->
                    InfoCard {
                        SectionTitle(stringResource(categoryLabels[row.category - 1]) + " · " + row.nick)
                        val supplies = TeamStock.decode(row)
                        Text(if (supplies == null) row.text else teamStockLabel(supplies))
                        if (row.category == SituationRecord.OBSTRUCTION && row.lat != null) {
                            val deadline = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                .format(Date(row.suggestUntil))
                            Text(if (row.activeObstruction(now)) stringResource(R.string.obstruction_until, deadline)
                                else stringResource(R.string.obstruction_archive), style = MaterialTheme.typography.bodySmall)
                        }
                        Text(stringResource(R.string.sit_until, DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                            .format(Date(row.expires))), style = MaterialTheme.typography.bodySmall)
                        if (row.lat != null && (row.category != SituationRecord.OBSTRUCTION || row.activeObstruction(now))) TextButton(onClick = {
                            MapFocus.pending.value = MapFocus.Report(room.id, row.key)
                            nav("map")
                        }) { Text(stringResource(R.string.sit_view_map)) }
                        // Clearing the snapshot in place preserves the ordering that prevents older quantities from resurfacing.
                        if (row.author == status.userPub && !supplies.isNullOrEmpty()) {
                            TextButton(onClick = {
                                mesh.writeBoard(room.id, row.id, SituationRecord.SUPPLY, TeamStock.encode(emptyList()), null, null) {
                                    failed = !it
                                }
                            }) { Text(stringResource(R.string.sit_withdraw)) }
                        }
                        if (row.author == status.userPub && supplies == null) Row {
                            TextButton(onClick = {
                                pinLat = null; pinLon = null
                                category = row.category; edit = row.id; input = row.text
                                lat = row.lat; lon = row.lon; askLocation = false
                            }) { Text(stringResource(R.string.sit_edit)) }
                            TextButton(onClick = { mesh.writeBoard(room.id, row.id, 0, "", null, null) { failed = !it } }) {
                                Text(stringResource(R.string.sit_withdraw))
                            }
                        }
                    }
                }
            }
        }
    }
}
