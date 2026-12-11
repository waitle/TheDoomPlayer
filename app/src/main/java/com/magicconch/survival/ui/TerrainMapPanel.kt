package com.magicconch.survival.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.magicconch.survival.R
import com.magicconch.survival.location.Geo
import com.magicconch.survival.map.LatLong
import com.magicconch.survival.map.TerrainAnalysis
import com.magicconch.survival.map.TerrainAnalysis.Point
import com.magicconch.survival.map.TerrainResult
import com.magicconch.survival.tools.TerrainProfileLine
import kotlin.math.ceil
import kotlin.math.roundToInt

internal enum class TerrainPick { ORIGIN, TARGET, DONE }

internal data class TerrainSelection(
    val active: Boolean = false,
    val origin: Point? = null,
    val target: Point? = null,
    val threshold: Double = 30.0,
    val picking: TerrainPick = TerrainPick.ORIGIN,
    val walking: Boolean = false,
) {
    fun select(point: Point): TerrainSelection? {
        fun valid(a: Point, b: Point) = Geo.distance(a.lat, a.lon, b.lat, b.lon) in 1.0..20000.0
        return when (picking) {
            TerrainPick.ORIGIN -> copy(origin = point, target = target?.takeIf { valid(point, it) }, picking = TerrainPick.TARGET)
            TerrainPick.TARGET -> origin?.takeIf { valid(it, point) }?.let { copy(target = point, picking = TerrainPick.DONE) }
            TerrainPick.DONE -> this
        }
    }

    companion object {
        val Saver = mapSaver(
            save = { s: TerrainSelection -> mapOf("active" to s.active, "fromLat" to s.origin?.lat,
                "fromLon" to s.origin?.lon, "toLat" to s.target?.lat, "toLon" to s.target?.lon,
                "height" to s.threshold, "pick" to s.picking.name, "walk" to s.walking) },
            restore = {
                fun point(lat: String, lon: String): Point? {
                    val a = it[lat] as? Double ?: return null
                    val b = it[lon] as? Double ?: return null
                    return Point(a, b)
                }
                TerrainSelection(it["active"] as Boolean, point("fromLat", "fromLon"), point("toLat", "toLon"),
                    it["height"] as Double, TerrainPick.valueOf(it["pick"] as String), it["walk"] as Boolean)
            },
        )
    }
}

internal fun LatLong.terrainPoint() = Point(latitude, longitude)

@Composable
internal fun TerrainMapPanel(
    selection: TerrainSelection, result: TerrainResult?, failed: Boolean,
    onChange: (TerrainSelection) -> Unit, onClose: () -> Unit, onCoordinates: () -> Unit,
    onSettings: () -> Unit,
) {
    val compact = LocalConfiguration.current.screenHeightDp < 500
    var details by remember(selection.origin, selection.target) { mutableStateOf(false) }
    MapInfoCard(stringResource(R.string.terrain_title), onClose) {
        Column(Modifier.heightIn(max = if (compact) 105.dp else 245.dp).verticalScroll(rememberScrollState())) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                FilterChip(selection.picking == TerrainPick.ORIGIN,
                    { onChange(selection.copy(picking = TerrainPick.ORIGIN)) },
                    { Text(stringResource(R.string.terrain_pin_a)) })
                FilterChip(selection.picking == TerrainPick.TARGET,
                    { onChange(selection.copy(picking = TerrainPick.TARGET)) },
                    { Text(stringResource(R.string.terrain_pin_b)) }, enabled = selection.origin != null)
                TextButton(onClick = onCoordinates) { Text(stringResource(R.string.terrain_enter_coordinates)) }
            }
            if (selection.picking != TerrainPick.DONE) Text(stringResource(
                if (selection.picking == TerrainPick.ORIGIN) R.string.terrain_tap_a else R.string.terrain_tap_b),
                style = MaterialTheme.typography.bodySmall)
            if (selection.origin == null) return@Column
            if (result == null && !failed) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                return@Column
            }
            if (failed || result?.area == null || (selection.target != null && result.profile == null)) {
                Text(stringResource(R.string.terrain_no_dem), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onSettings) { Text(stringResource(R.string.mp_get_maps)) }
            }
            if (result?.area != null) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    FilterChip(!selection.walking, { onChange(selection.copy(walking = false)) },
                        { Text(stringResource(R.string.terrain_sight)) })
                    FilterChip(selection.walking, { onChange(selection.copy(walking = true)) },
                        { Text(stringResource(R.string.terrain_time)) })
                }
                val legend = if (selection.walking) {
                    stringResource(R.string.terrain_map_time_key, TerrainAnalysis.WALK_METERS / 1000)
                } else {
                    stringResource(R.string.terrain_map_sight_key, TerrainAnalysis.SIGHT_METERS / 1000)
                }
                Text(legend, style = MaterialTheme.typography.bodySmall)
            }
            if (result != null && (result.area != null || result.profile != null)) {
                TextButton(onClick = { details = !details }) {
                    Text(stringResource(if (details) R.string.swarm_collapse else R.string.ui_more))
                }
                if (details) {
                    result.profile?.let { profile ->
                        Text(stringResource(R.string.terrain_stats, Geo.formatDistance(profile.distance),
                            profile.ascent.roundToInt(), ceil(profile.minutes).toInt()), style = MaterialTheme.typography.bodySmall)
                        Text(stringResource(if (profile.visible) R.string.terrain_clear else R.string.terrain_blocked),
                            style = MaterialTheme.typography.bodySmall)
                        TerrainProfileLine(profile.heights)
                    }
                    result.area?.let { area ->
                        val high = area.high
                        val minutes = area.highMinutes
                        Text(if (high != null && minutes != null) stringResource(R.string.terrain_high,
                            Geo.formatCoord(high.lat, high.lon, false), ceil(minutes).toInt())
                            else stringResource(R.string.terrain_no_high), style = MaterialTheme.typography.bodySmall)
                    }
                    Text(stringResource(R.string.terrain_limits), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
