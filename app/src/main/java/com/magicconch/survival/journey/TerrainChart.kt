package com.magicconch.survival.journey

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.magicconch.survival.R
import com.magicconch.survival.location.Geo
import kotlin.math.roundToInt

@Composable
internal fun ElevationProfile(journey: Journey, onStop: (Stop) -> Unit) {
    val samples = journey.profile.samples
    val elevations = remember(samples) { samples.mapNotNull { it.elevation } }
    val days = journey.plan.days.dropLast(1).map { it.endM }
    val taps = journey.stops.filter { it.kind == StopKind.WATER }.map { it.meters }
    val ink = MaterialTheme.colorScheme.onSurface
    val line = MaterialTheme.colorScheme.primary
    val water = MaterialTheme.colorScheme.tertiary
    val gap = MaterialTheme.colorScheme.error
    val legend = stringResource(R.string.jt_legend, days.size, taps.size)
    val low = elevations.minOrNull() ?: 0.0
    val high = elevations.maxOrNull() ?: low
    val grade = remember(samples) {
        samples.zipWithNext().mapNotNull { (a, b) ->
            if (a.elevation == null || b.elevation == null || b.meters <= a.meters) null
            else 100 * (b.elevation - a.elevation) / (b.meters - a.meters)
        }.maxOrNull()?.coerceAtLeast(0.0)
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (grade != null) {
            Text(stringResource(R.string.jt_stats, low.roundToInt(), high.roundToInt(), grade),
                style = MaterialTheme.typography.bodyMedium)
        }
        if (grade == null || elevations.size < samples.size) {
            Text(stringResource(if (grade == null) R.string.terrain_no_dem else R.string.jt_incomplete),
                style = MaterialTheme.typography.bodySmall)
        }
        Canvas(Modifier.fillMaxWidth().padding(horizontal = 4.dp).height(if (grade == null) 32.dp else 94.dp)
            .semantics { contentDescription = legend }) {
            fun x(m: Int) = size.width * (m.toFloat() / journey.distanceM.coerceAtLeast(1)).coerceIn(0f, 1f)
            val base = size.height - 5.dp.toPx()
            val top = 4.dp.toPx()
            fun y(z: Double) = base - (base - top) * ((z - low) / (high - low).coerceAtLeast(1.0)).toFloat()
            val start = x(journey.plan.gapStartM)
            val finish = x(journey.plan.gapStartM + journey.plan.longestGapM)
            val span = androidx.compose.ui.geometry.Size((finish - start).coerceAtLeast(0f), base - top)
            drawRect(gap.copy(alpha = .14f), Offset(start, top), span)
            drawLine(gap, Offset(start, top), Offset(finish, top), 2.dp.toPx())
            drawLine(ink.copy(alpha = 0.35f), Offset(0f, base), Offset(size.width, base), 1.dp.toPx())
            days.forEach { m ->
                drawLine(ink.copy(alpha = 0.6f), Offset(x(m), top), Offset(x(m), base), 1.dp.toPx())
            }
            for (i in 1 until samples.size) {
                val a = samples[i - 1]
                val b = samples[i]
                if (a.elevation == null || b.elevation == null) continue
                drawLine(line, Offset(x(a.meters), y(a.elevation)), Offset(x(b.meters), y(b.elevation)), 2.dp.toPx())
            }
            taps.forEach { drawCircle(water, 3.dp.toPx(), Offset(x(it), base)) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("0", style = MaterialTheme.typography.bodySmall)
            Text(Geo.formatDistance(journey.distanceM / 2.0), style = MaterialTheme.typography.bodySmall)
            Text(Geo.formatDistance(journey.distanceM.toDouble()), style = MaterialTheme.typography.bodySmall)
        }
        Text(legend, style = MaterialTheme.typography.bodySmall)
        val flats = journey.profile.flats
        if (flats.isNotEmpty()) {
            var expanded by remember(flats) { mutableStateOf(false) }
            TextButton(onClick = { expanded = !expanded }) {
                Text(stringResource(R.string.jt_flats, flats.size))
            }
            if (expanded) {
                Text(stringResource(R.string.jt_warning), style = MaterialTheme.typography.bodySmall)
                flats.forEach { site ->
                    TextButton(onClick = { onStop(site) }) {
                        Text(Geo.formatDistance(site.meters.toDouble()) + " · " + Geo.formatCoord(site.at.latitude, site.at.longitude, false))
                    }
                }
            }
        }
    }
}
