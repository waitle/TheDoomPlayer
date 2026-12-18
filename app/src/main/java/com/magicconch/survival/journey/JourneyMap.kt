package com.magicconch.survival.journey

import androidx.compose.material3.Text
import androidx.core.view.doOnLayout
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.magicconch.survival.R
import com.magicconch.survival.location.Geo
import com.magicconch.survival.map.*
import com.magicconch.survival.ui.LocalNav
import com.magicconch.survival.ui.toast

@Composable
internal fun JourneyAction(at: LatLong, label: String, back: (() -> Unit)?) {
    val model = LocalJourney.current
    val nav = LocalNav.current
    if (back != null && model.picking == null) return
    TextButton(onClick = {
        if (back == null) model.picking = Pick.END
        model.pick(Place(label.ifBlank { Geo.formatCoord(at.latitude, at.longitude, false) }, at))
        if (back == null) nav("tool/journey") else back()
    }) { Text(stringResource(if (back == null) R.string.jy_title else R.string.jy_choose)) }
}

@Composable
internal fun JourneyLayer(controller: MapController, centered: Boolean, onCenter: () -> Unit, onPin: (LatLong) -> Unit) {
    val model = LocalJourney.current
    val context = LocalContext.current
    val hint = stringResource(R.string.jy_longpress)
    val trip = model.current
    val focus = model.focus
    val pick = model.picking
    // The initial center can be stored before MapLibre has a viewport for fitting bounds.
    var ready by remember(controller) { mutableStateOf(false) }
    DisposableEffect(controller) {
        var active = true
        controller.mapView.getMapAsync {
            if (active) controller.mapView.doOnLayout { if (active) ready = true }
        }
        onDispose { active = false }
    }
    LaunchedEffect(centered, ready, trip, focus, pick) {
        if (!centered || !ready) return@LaunchedEffect
        onCenter()
        if (pick != null) {
            val target = if (pick == Pick.START) model.origin else model.destination ?: model.origin
            target?.let { controller.moveTo(it.at, 14) }
            context.toast(hint)
        } else if (trip != null) {
            val pins = buildList {
                add(MapController.TeamPin(trip.path.first(), "🟢", trip.origin))
                add(MapController.TeamPin(trip.path.last(), "🏁", trip.destination))
                trip.plan.days.forEachIndexed { i, day ->
                    day.camp?.let { add(MapController.TeamPin(it.at, "🏕️", "${i + 1} · ${it.name}")) }
                    day.water.forEach { add(MapController.TeamPin(it.at, "🚰", it.name)) }
                    day.exit?.let { add(MapController.TeamPin(it.at, "🚉", it.name)) }
                }
                if (focus != null) add(MapController.TeamPin(focus.at, "📍", focus.name))
            }
            controller.updateTeam(pins, trip.path)
            if (focus != null) {
                controller.moveTo(focus.at, 16)
                onPin(focus.at)
            } else {
                val margin = minOf(controller.mapView.height / 10, (48 * context.resources.displayMetrics.density).toInt())
                controller.fit(trip.path + pins.map { it.at }, topPx = margin, bottomPx = margin)
            }
        }
    }
}

