package com.magicconch.survival.tools

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.kb.place.PlaceFormat
import com.magicconch.survival.location.Geo
import com.magicconch.survival.map.TerrainAnalysis.Point
import com.magicconch.survival.ui.*
import java.util.Locale
import kotlin.math.*

private fun coord(lat: Double, lon: Double) = "%.6f, %.6f".format(Locale.US,lat,lon)
private fun position(text: String) = CoordParser.parse(text)?.takeIf { it.first in -90.0..90.0 && it.second in -180.0..180.0 }?.let { Point(it.first,it.second) }

@Composable
internal fun TerrainAnalysisScreen(form: DoubleArray?, onAnalyze: (Point, Point?, Double) -> Unit) {
    val app = LocalApp.current
    val gate = rememberLocGate()
    TrackLocation("terrain-analysis", 10000L, enabled = gate.granted.value)
    val fix by app.location.fix.collectAsStateWithLifecycle()
    val waypoints by app.waypoints.items.collectAsStateWithLifecycle()
    var from by rememberSaveable { mutableStateOf(if (form != null && form.size >= 3) coord(form[1], form[2]) else "") }
    var to by rememberSaveable { mutableStateOf(if (form != null && form.size == 5) coord(form[3], form[4]) else "") }
    var minimum by rememberSaveable { mutableStateOf((form?.firstOrNull() ?: 30.0).toString().removeSuffix(".0")) }
    var shelterLabel by rememberSaveable { mutableStateOf("") }
    var findShelter by remember { mutableStateOf(false) }
    var noShelter by remember { mutableStateOf(false) }
    val a = remember(from) { position(from) }
    val b = remember(to) { position(to) }
    val threshold = minimum.toDoubleOrNull()?.takeIf { it in -500.0..9000.0 }
    val distance = if (a != null && b != null) Geo.distance(a.lat,a.lon,b.lat,b.lon) else null
    LaunchedEffect(findShelter,from) {
        if (findShelter && a != null) {
            val place = app.places.nearest(a.lat,a.lon,PlaceFormat.SHELTER,1).firstOrNull()?.takeIf { it.meters in 1.0..20000.0 }?.place
            noShelter = place == null
            if (place != null) {
                to = coord(place.lat,place.lon)
                shelterLabel = place.name
            }
        }
        findShelter = false
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ToolTitle(stringResource(R.string.terrain_title))
        InfoCard {
            OutlinedTextField(from, { from = it.take(90); noShelter = false }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.terrain_origin)) }, isError = from.isNotBlank() && a == null)
            TextButton(onClick = {
                if (!gate.granted.value) gate.request() else fix?.let { from = coord(it.lat,it.lon) }
            }, enabled = !gate.granted.value || fix != null) { Text(stringResource(R.string.terrain_location)) }
            OutlinedTextField(to, { to = it.take(90); shelterLabel = ""; noShelter = false }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.terrain_target)) }, isError = to.isNotBlank() && (distance == null || distance !in 1.0..20000.0))
            TextButton(onClick = { findShelter = true }, enabled = a != null && !findShelter) { Text(stringResource(R.string.terrain_shelter)) }
            if (waypoints.isNotEmpty()) {
                var choosePlace by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { choosePlace = true }) { Text(stringResource(R.string.terrain_saved)) }
                    DropdownMenu(expanded = choosePlace, onDismissRequest = { choosePlace = false }) {
                        waypoints.forEach { w ->
                            DropdownMenuItem(text = { Text(w.name) }, onClick = {
                                to = coord(w.lat, w.lon)
                                shelterLabel = w.name
                                noShelter = false
                                choosePlace = false
                            })
                        }
                    }
                }
            }
            if (shelterLabel.isNotBlank()) Text(shelterLabel)
            if (noShelter) Text(stringResource(R.string.terrain_no_shelter))
            OutlinedTextField(minimum, { minimum = it.take(8) }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.terrain_threshold)) }, isError = threshold == null)
            Button(enabled = a != null && threshold != null && (to.isBlank() || distance != null && distance in 1.0..20000.0),
                onClick = { if (a != null && threshold != null) onAnalyze(a, b, threshold) }) { Text(stringResource(R.string.terrain_run)) }
        }
    }
}

@Composable
internal fun TerrainProfileLine(heights: List<Double>) {
    val ink = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(68.dp)) {
        val base = heights.min()
        val scale = max(1.0, heights.max()-base)
        fun point(i: Int) = Offset(size.width*i/heights.lastIndex,
            (size.height*(1.0-(heights[i]-base)/scale)).toFloat().coerceIn(1f,size.height-1f))
        for (i in 1..heights.lastIndex) drawLine(ink,point(i-1),point(i),2f)
    }
}
