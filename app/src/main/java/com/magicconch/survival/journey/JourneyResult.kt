package com.magicconch.survival.journey

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.magicconch.survival.R
import com.magicconch.survival.location.Geo
import com.magicconch.survival.ui.Button
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.OutlinedButton
import com.magicconch.survival.ui.SectionTitle
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import java.util.Locale

@StringRes
internal fun Priority.labelRes() = when (this) {
    Priority.SHORT -> R.string.jr_short
    Priority.SUPPLY -> R.string.jr_supply
    Priority.EASY -> R.string.jr_easy
}

@StringRes
internal fun StopKind.labelRes() = when (this) {
    StopKind.WATER -> R.string.lg_water
    StopKind.UNVERIFIED_WATER -> R.string.jr_water_unknown
    StopKind.SHOP -> R.string.lg_mart
    StopKind.CAMP -> R.string.lg_camp
    StopKind.LODGING -> R.string.lg_lodging
    StopKind.SHELTER -> R.string.lg_shelter
    StopKind.TRANSIT -> R.string.jr_transit
    StopKind.SETTLEMENT -> R.string.jr_town
    StopKind.FLAT -> R.string.jr_flat
    StopKind.SAVED -> R.string.ux3_my_places
}

private fun distance(meters: Int) = Geo.formatDistance(meters.toDouble())

@Composable
private fun duration(millis: Long): String {
    val minutes = (millis.coerceAtLeast(0) + 59_999) / 60_000
    return if (minutes < 60) stringResource(R.string.rt_min, minutes.toInt())
    else stringResource(R.string.rt_hour_min, (minutes / 60).toInt(), (minutes % 60).toInt())
}

private fun liters(value: Double, locale: Locale) =
    NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 2 }.format(value) + " L"

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun JourneyResult(
    journeys: List<Journey>,
    selectedIndex: Int,
    progressM: Int?,
    onSelect: (Int) -> Unit,
    onMap: () -> Unit,
    onStop: (Stop) -> Unit,
    onExclude: (Stop) -> Unit,
    onReplan: () -> Unit,
    onShare: () -> Unit,
    onAsk: () -> Unit,
    onEdit: () -> Unit,
) {
    if (journeys.isEmpty()) return
    val active = selectedIndex.coerceIn(0, journeys.lastIndex)
    val trip = journeys[active]
    val samePaths = remember(journeys) {
        journeys.mapIndexed { index, option ->
            (0 until index).firstOrNull { journeys[it].path == option.path }
        }
    }
    val locale = LocalResources.current.configuration.locales[0]
    val plan = trip.plan
    val days = plan.days
    val position = progressM?.coerceIn(0, trip.distanceM)
    val currentDay = days.indexOfFirst { it.endM > (position ?: 0) }.let { if (it < 0) days.lastIndex else it }
    var expanded by rememberSaveable(selectedIndex, trip.input.startMillis, currentDay) { mutableIntStateOf(currentDay) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val overview: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Endpoint(Icons.Default.TripOrigin, trip.origin)
                Endpoint(Icons.Default.Flag, trip.destination)
                RouteOptions(journeys, active, samePaths, onSelect)
                if (position != null) {
                    Text("${distance(position)} / ${distance(trip.distanceM)}")
                    LinearProgressIndicator(progress = { position.toFloat() / trip.distanceM.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onMap) { Text(stringResource(R.string.family_open_map)) }
                    OutlinedButton(onClick = onReplan) { Text(stringResource(R.string.jr_replan)) }
                    TextButton(onClick = onEdit) { Text(stringResource(R.string.dy_edit)) }
                }
            }
        }
        val profile: @Composable () -> Unit = {
            InfoCard {
                val gapEnd = plan.gapStartM + plan.longestGapM
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.WaterDrop, null, Modifier.size(19.dp), tint = MaterialTheme.colorScheme.tertiary)
                    Text(stringResource(R.string.jr_gap, distance(plan.longestGapM)), fontWeight = FontWeight.Bold)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(12.dp).background(MaterialTheme.colorScheme.error.copy(alpha = .5f), RoundedCornerShape(3.dp)))
                    Text("${distance(plan.gapStartM)} → ${distance(gapEnd)}", style = MaterialTheme.typography.labelLarge)
                }
                ElevationProfile(trip, onStop)
                HorizontalDivider()
                if (days.isNotEmpty()) {
                    val needed = plan.requiredWaterL
                    val capacity = trip.input.capacityL
                    Text(stringResource(R.string.jr_required, liters(needed, locale)))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.jy_cap), style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1.3f))
                        Meter(Modifier.weight(1f), capacity, needed, capacity < needed)
                        Text("${liters(capacity, locale)} / ${liters(needed, locale)}", style = MaterialTheme.typography.labelLarge)
                    }
                }
                if (plan.roundTripM > 0) Text(stringResource(R.string.jr_return, distance(plan.roundTripM)))
                val input = trip.input
                val unknown = listOfNotNull(
                    if (input.waterL == null) stringResource(R.string.hg_sup_water) else null,
                    if (input.foodDays == null) stringResource(R.string.hg_sup_food) else null,
                    if (input.batteryHours == null) stringResource(R.string.hm_status_battery) else null,
                )
                if (unknown.isNotEmpty()) Text(unknown.joinToString(" · ") + " · " + stringResource(R.string.sf_unknown))
                if (days.isEmpty() || days.last().endM < trip.distanceM) Notice(R.string.jr_partial)
                if (days.any { it.waterShort } || plan.requiredWaterL > input.capacityL) Notice(R.string.jr_dry)
                if (days.any { it.daylightShort }) Notice(R.string.jr_late)
                if (days.any { it.camp == null && it.endM < trip.distanceM }) Notice(R.string.jr_no_camp)
                if (input.foodDays != null && input.foodDays < days.size) Notice(R.string.jr_food)
                if (input.batteryHours != null && days.isNotEmpty() &&
                    input.batteryHours * 3_600_000 < days.last().arrival - input.startMillis) Notice(R.string.jr_battery)
                Text(stringResource(R.string.jr_verify), style = MaterialTheme.typography.bodySmall)
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 800.dp) {
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Column(Modifier.weight(1f)) { overview() }
                    Column(Modifier.weight(1f)) { profile() }
                }
            } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { overview(); profile() }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onAsk) { Text(stringResource(R.string.hg_w_ai_desc)) }
            OutlinedButton(onClick = onShare) { Text(stringResource(R.string.jy_share)) }
        }
        val date = remember(locale) { DateFormat.getDateInstance(DateFormat.MEDIUM, locale) }
        val clock = remember(locale) { DateFormat.getTimeInstance(DateFormat.SHORT, locale) }
        days.forEachIndexed { index, leg ->
            val open = index == expanded
            val day = stringResource(R.string.gt_day, index + 1)
            val place = leg.camp?.name?.takeIf { it.isNotBlank() } ?: when {
                leg.endM >= trip.distanceM -> trip.destination
                leg.camp != null -> stringResource(leg.camp.kind.labelRes())
                else -> stringResource(R.string.jr_no_camp)
            }
            InfoCard {
                Row(
                    Modifier.fillMaxWidth().clickable(
                        role = Role.Button,
                        onClickLabel = stringResource(if (open) R.string.dg_collapse else R.string.dg_expand),
                    ) { expanded = if (open) -1 else index }.heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("$day · ${date.format(Date(leg.departure))} · ${distance(leg.endM - leg.startM)}",
                            style = MaterialTheme.typography.bodySmall)
                        Text("${clock.format(Date(leg.arrival))}  $place", fontWeight = FontWeight.Bold)
                    }
                    Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
                }
                DayStrip(leg, trip.distanceM, locale)
                if (leg.waterShort) Notice(R.string.jr_dry)
                if (leg.daylightShort) Notice(R.string.jr_late)
                if (open) {
                    Text("${clock.format(Date(leg.departure))} → ${clock.format(Date(leg.arrival))} · ${duration(leg.arrival - leg.departure)} · ↑ ${leg.ascentM} m")
                    Text(stringResource(R.string.sky_sunset) + " " + (leg.sunset?.let { clock.format(Date(it)) } ?: stringResource(R.string.sf_unknown)))
                    val primary = listOfNotNull(leg.camp)
                    StopGroup(R.string.jr_night, primary, onStop, onExclude)
                    StopGroup(R.string.jr_spares, leg.alternates, onStop, onExclude)
                    StopGroup(R.string.jr_refill, leg.water, onStop, onExclude)
                    StopGroup(R.string.jr_exit, listOfNotNull(leg.exit), onStop, onExclude)
                    OtherStops(trip, leg, onStop, onExclude)
                }
            }
        }
    }
}

/** All other POIs can be inspected without expanding hundreds of urban map entries by default. */
@Composable
private fun OtherStops(journey: Journey, leg: Leg, onStop: (Stop) -> Unit, onExclude: (Stop) -> Unit) {
    val groups = remember(journey.stops, leg) {
        val shown = (leg.water + leg.alternates + listOfNotNull(leg.camp, leg.exit)).mapTo(hashSetOf()) { it.id }
        journey.stops.asSequence()
            .filter { it.meters in leg.startM..leg.endM && it.id !in shown }
            .distinctBy { it.id }
            .sortedBy { it.meters }
            .groupBy { it.kind }
    }
    if (groups.isEmpty()) return
    var expanded by rememberSaveable(leg.startM) { mutableStateOf<StopKind?>(null) }
    HorizontalDivider()
    SectionTitle(stringResource(R.string.jr_others))
    groups.forEach { (kind, places) ->
        val visible = expanded == kind
        TextButton(onClick = { expanded = if (visible) null else kind }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(kind.labelRes()) + " (${places.size})", modifier = Modifier.weight(1f))
            Icon(if (visible) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
        }
        if (visible) key(kind) {
            var count by rememberSaveable { mutableIntStateOf(5) }
            places.take(count).forEach { StopRow(it, onStop, onExclude) }
            if (places.size > count) TextButton(onClick = { count += 5 }) { Text(stringResource(R.string.ui_more)) }
        }
    }
}

@Composable
private fun Notice(@StringRes message: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val color = MaterialTheme.colorScheme.error
        Icon(Icons.Default.WarningAmber, null, Modifier.size(17.dp), tint = color)
        Text(stringResource(message), color = color, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun StopGroup(@StringRes title: Int, stops: List<Stop>, onStop: (Stop) -> Unit, onExclude: (Stop) -> Unit) {
    if (stops.isEmpty()) return
    HorizontalDivider()
    SectionTitle(stringResource(title))
    stops.forEach { StopRow(it, onStop, onExclude) }
}

@Composable
private fun StopRow(stop: Stop, onStop: (Stop) -> Unit, onExclude: (Stop) -> Unit) {
    val kind = stringResource(stop.kind.labelRes())
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(
            Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = stringResource(R.string.family_open_map)) {
                onStop(stop)
            }.heightIn(min = 48.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Place, null, Modifier.size(18.dp))
                Text(stop.name.ifBlank { kind }, fontWeight = FontWeight.Medium)
            }
            if (stop.name.isNotBlank() && stop.name != kind) Text(kind, style = MaterialTheme.typography.bodySmall)
            val access = stop.detour?.let { stringResource(R.string.jr_detour, distance(it)) }
                ?: stringResource(R.string.jr_offset, distance(stop.offset))
            Text("${distance(stop.meters)} · $access", style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = { onExclude(stop) }) { Text(stringResource(R.string.jr_exclude)) }
    }
}

@Composable
private fun Endpoint(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        Text(title, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun Meter(modifier: Modifier, value: Double, maximum: Double, short: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val fraction = if (maximum > 0) (value / maximum).coerceIn(0.0, 1.0).toFloat() else 0f
    Box(modifier.height(7.dp).clip(RoundedCornerShape(8.dp)).background(colors.onSurface.copy(alpha = .13f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(if (short) colors.error else colors.tertiary))
    }
}

@Composable
private fun RouteOptions(options: List<Journey>, active: Int, duplicates: List<Int?>, select: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    val maxGap = options.maxOf { it.plan.longestGapM }.toDouble()
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.WaterDrop, null, Modifier.size(15.dp), tint = colors.tertiary)
            Text(stringResource(R.string.jr_gap, "").trim(), style = MaterialTheme.typography.labelMedium)
        }
        options.forEachIndexed { index, option ->
            val selected = index == active
            val stages = option.plan.days
            val accent = if (selected) colors.primary else colors.onSurface
            Row(Modifier.fillMaxWidth().clip(shape)
                .background(if (selected) colors.primary.copy(alpha = .09f) else colors.surfaceVariant)
                .border(1.dp, if (selected) accent else colors.outline.copy(alpha = .25f), shape)
                .selectable(selected, role = Role.RadioButton, onClick = { select(index) })
                .padding(horizontal = 10.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(if (selected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                    null, Modifier.size(18.dp), tint = accent)
                Column(Modifier.weight(2.25f)) {
                    val title = stringResource(option.input.priority.labelRes())
                    Text("$title · ${distance(option.distanceM)} · ${stringResource(R.string.hg_sup_days, stages.size.toString())}",
                        color = accent, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text("${duration(stages.sumOf { it.arrival - it.departure })}  ·  ↑ ${option.ascentM} m",
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    duplicates[index]?.let {
                        Text(stringResource(R.string.jr_same, stringResource(options[it].input.priority.labelRes())),
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(distance(option.plan.longestGapM), color = colors.tertiary, style = MaterialTheme.typography.labelLarge)
                    Meter(Modifier.fillMaxWidth(), option.plan.longestGapM.toDouble(), maxGap)
                }
            }
        }
    }
}

@Composable
private fun DayStrip(leg: Leg, total: Int, locale: Locale) {
    val colors = MaterialTheme.colorScheme
    val end = leg.endM >= total
    val missing = !end && leg.camp == null
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Default.TripOrigin, null, Modifier.size(16.dp), tint = colors.primary)
        androidx.compose.foundation.Canvas(Modifier.weight(1f).height(20.dp)) {
            val y = size.height / 2
            drawLine(colors.onSurface.copy(alpha = .35f), androidx.compose.ui.geometry.Offset(0f,y),
                androidx.compose.ui.geometry.Offset(size.width,y), 2.dp.toPx())
            leg.water.forEach { stop ->
                val ratio = (stop.meters - leg.startM).toFloat() / (leg.endM - leg.startM).coerceAtLeast(1)
                val x = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) 1 - ratio else ratio
                drawCircle(colors.tertiary, 4.dp.toPx(), androidx.compose.ui.geometry.Offset(size.width * x.coerceIn(0f,1f), y))
            }
        }
        Icon(when { end -> Icons.Default.Flag; missing -> Icons.Default.WarningAmber; else -> Icons.Default.Hotel },
            null, Modifier.size(20.dp), tint = if (missing) colors.error else colors.primary)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Icons.Default.WaterDrop, null, Modifier.size(16.dp), tint = colors.tertiary)
        Text(stringResource(R.string.jr_refill) + " · " + leg.water.size, style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.jr_water_use, liters(leg.waterL, locale)), style = MaterialTheme.typography.bodySmall)
    }
}
