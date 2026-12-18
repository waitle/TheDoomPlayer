package com.magicconch.survival.ui

import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.location.Waypoint
import com.magicconch.survival.map.LatLong
import com.magicconch.survival.map.MapController
import com.magicconch.survival.map.MapLayerKey
import com.magicconch.survival.mesh.Room
import com.magicconch.survival.mesh.SituationRecord
import com.magicconch.survival.tools.FamilyPlan
import com.magicconch.survival.tools.TeamStock
import com.magicconch.survival.tools.teamTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun TeamLayers(
    controller: MapController, room: Room?, records: List<SituationRecord>, places: List<Waypoint>,
    now: Long, centered: Boolean, hidden: Set<String>, stopFollowing: () -> Unit,
) {
    val app = LocalApp.current
    val messages by app.mesh.messages.collectAsStateWithLifecycle()
    val state by app.mesh.status.collectAsStateWithLifecycle()
    val plan = remember(app) { FamilyPlan.load(app.prefs) }
    val (near, alternate) = plan.points(places)
    LaunchedEffect(places, hidden, near, alternate) {
        // The labeled meeting markers already occupy these two positions.
        controller.updateWaypoints(if (MapLayerKey.WAYPOINT in hidden) emptyList() else places.filterNot { it == near || it == alternate })
    }
    val primary = stringResource(R.string.family_near)
    val secondary = stringResource(R.string.family_alternate)
    val route by produceState<List<LatLong>>(emptyList(), plan.trackName, near, alternate, hidden) {
        value = if (MapLayerKey.TRACK in hidden || near == null || alternate == null || plan.trackName.isBlank()) emptyList()
        else withContext(Dispatchers.IO) {
            app.tracks.saved().firstOrNull { it.name == plan.trackName }
                ?.let { app.tracks.readFileCached(it) }.orEmpty().map { LatLong(it.lat, it.lon) }
        }
    }
    val pins = remember(room, records, messages, state.userPub, now, places, hidden, primary, secondary) {
        buildList {
            if (MapLayerKey.WAYPOINT in hidden) return@buildList
            near?.let { add(MapController.TeamPin(LatLong(it.lat, it.lon), "①", primary + " · " + it.name)) }
            alternate?.let { add(MapController.TeamPin(LatLong(it.lat, it.lon), "②", secondary + " · " + it.name)) }
            if (room == null) return@buildList
            val events = TeamStock.timeline(room, state.userPub, records, messages[room.id].orEmpty(), now)
            TeamStock.pins(events, now).forEach { event ->
                val icon = when (event.row?.category) {
                    SituationRecord.OBSTRUCTION -> "⚠"
                    SituationRecord.SUPPLY -> "📦"
                    SituationRecord.SHELTER -> "🏠"
                    else -> "👤"
                }
                val details = event.stock?.joinToString { it.name } ?: event.row?.text.orEmpty()
                val label = listOf(event.nick, teamTime(event.at), details).filter { it.isNotBlank() }.joinToString(" · ")
                add(MapController.TeamPin(LatLong(checkNotNull(event.lat), checkNotNull(event.lon)), icon, label))
            }
        }
    }
    var fitted by remember(controller) { mutableStateOf(false) }
    LaunchedEffect(pins, route, centered) {
        controller.updateTeam(pins, route)
        if (centered && !fitted && (pins.isNotEmpty() || route.isNotEmpty())) {
            fitted = true
            stopFollowing()
            controller.fit(pins.map { it.at } + route)
        }
    }
}
