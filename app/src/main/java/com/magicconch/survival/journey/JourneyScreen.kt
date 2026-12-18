package com.magicconch.survival.journey

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.location.Fix
import com.magicconch.survival.location.Geo
import com.magicconch.survival.map.*
import com.magicconch.survival.mesh.boardMember
import com.magicconch.survival.tools.CoordParser
import com.magicconch.survival.tools.RainLevel
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.ToolTitle
import com.magicconch.survival.ui.TrackLocation
import com.magicconch.survival.ui.rememberGpsProviderOn
import com.magicconch.survival.ui.rememberLocGate
import com.magicconch.survival.ui.rememberNow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import kotlin.math.roundToInt

private const val MAP = "tool/journey/map"

@Composable
internal fun JourneyScreen(model: JourneyModel, onNav: (String) -> Unit) {
    val app = LocalApp.current
    val res = LocalResources.current
    val loc = rememberLocGate()
    val enabled by app.location.enabled.collectAsStateWithLifecycle()
    val gps = enabled && rememberGpsProviderOn()
    val fix by app.location.fix.collectAsStateWithLifecycle()
    val now = rememberNow(5000)
    val fresh = remember(now, fix, loc.granted.value, gps) {
        fix?.takeIf { canNavigate(loc.granted.value, gps, it.ageMs()) }
    }
    TrackLocation("journey", 10_000L, loc.granted.value && gps &&
        (model.following || model.editing && model.origin == null))
    val current = model.current
    val planning = model.stage
    val scroll = rememberScrollState()
    var share by remember { mutableStateOf(false) }
    LaunchedEffect(model.editing, planning != null, model.selected) { scroll.scrollTo(0) }
    BackHandler(enabled = planning != null) { model.cancel() }
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(14.dp).imePadding(),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ToolTitle(stringResource(R.string.jy_title))
        if (planning != null) {
            Text(stringResource(planning.label) + if (planning.number > 0) " · ${planning.number}/3" else "")
            LinearProgressIndicator(Modifier.fillMaxWidth())
            OutlinedButton(onClick = model::cancel) { Text(stringResource(R.string.common_cancel)) }
            return@Column
        }
        if (model.error != 0) Text(stringResource(model.error), color = MaterialTheme.colorScheme.error)
        if (model.missing.isNotEmpty()) {
            Text(stringResource(R.string.detour_readiness_tiles, model.missing))
            Button(onClick = { onNav("settings/maps") }) { Text(stringResource(R.string.rt_get_data)) }
        }
        if (model.editing || current == null) {
            if (current != null) TextButton(onClick = { model.editing = false }) { Text(stringResource(R.string.jy_previous)) }
            key(model.editId) { JourneySetup(model, fresh, loc.granted.value, loc.request, onNav) }
            ShareJourney(emptyList(), model::open)
        } else {
            val progress = ObserveJourney(model, current, if (model.following) fresh else null, now,
                loc.granted.value, loc.request)
            fun openMap(point: Stop?) {
                model.picking = null
                model.focus = point
                onNav(MAP)
            }
            JourneyResult(model.journeys, model.selected, progress,
                onSelect = { model.selected = it }, onMap = { openMap(null) }, onStop = ::openMap,
                onExclude = model::exclude, onReplan = { model.edit(true) }, onShare = { share = true },
                onAsk = {
                    val days = current.plan.days
                    val summary = listOf(
                        res.getString(R.string.jy_title),
                        res.getString(R.string.jy_summary, res.getString(current.input.priority.labelRes()),
                            current.distanceM / 1000.0, days.size, current.ascentM),
                        res.getString(R.string.jy_needs, current.plan.longestGapM / 1000.0, current.plan.requiredWaterL),
                        res.getString(R.string.jy_missing, days.count { it.camp == null && it.endM < current.distanceM },
                            days.count { it.waterShort }, days.count { it.daylightShort }),
                        res.getString(R.string.jy_cap) + " " + current.input.capacityL,
                        res.getString(R.string.jy_water) + " " + (current.input.waterL ?: "—"),
                        res.getString(R.string.jy_food) + " " + (current.input.foodDays ?: "—"),
                        res.getString(R.string.jy_battery) + " " + (current.input.batteryHours ?: "—"),
                        res.getString(R.string.jy_unsure),
                    ).joinToString("\n")
                    if (app.pendingForecast.compareAndSet(null, summary)) onNav("chat")
                }, onEdit = { model.edit() })
            PartySummary(current, model.packing)
            ShareJourney(listOf(current) + model.journeys.filterIndexed { i, _ -> i != model.selected },
                model::open, openShare = share, onShareHandled = { share = false })
        }
    }
}

@Composable
private fun ObserveJourney(
    model: JourneyModel, trip: Journey, fix: Fix?, now: Long, granted: Boolean, request: () -> Unit,
): Int? {
    val app = LocalApp.current
    val tracker = remember(trip.path) { RouteTracker(trip.asRoute()) }
    val progress = remember(fix, tracker) { fix?.let { tracker.progress(it.lat, it.lon) } }
    val meters = progress?.let { ((1.0 - it.remaining / tracker.length.coerceAtLeast(1.0)) * trip.distanceM)
        .roundToInt().coerceIn(0, trip.distanceM) }
    val reports by app.mesh.boardRecords.collectAsStateWithLifecycle()
    val rooms by app.mesh.rooms.collectAsStateWithLifecycle()
    val status by app.mesh.status.collectAsStateWithLifecycle()
    val rain by app.altimeter.outlook.collectAsStateWithLifecycle()
    val passed = progress?.index ?: 0
    val obstruction by produceState<LatLong?>(null, trip, reports, rooms, status.userPub, now, passed) {
        value = withContext(Dispatchers.Default) {
            reports.firstNotNullOfOrNull { record ->
                if (!record.activeObstruction(now) || rooms.none { it.room.id == record.roomId &&
                    it.room.boardMember(record.author, status.userPub) }) return@firstNotNullOfOrNull null
                LatLong(requireNotNull(record.lat), requireNotNull(record.lon)).takeIf {
                    routeEntersAvoidance(trip.path, it, passed)
                }
            }
        }
    }
    val installed by app.maps.installed.collectAsStateWithLifecycle()
    val covered by produceState(true, installed, trip.path) {
        value = withContext(Dispatchers.IO) {
            val headers = installed.mapNotNull { PmTiles.header(it) }
            trip.path.all { point -> headers.any { it.contains(point.latitude, point.longitude) } }
        }
    }
    if (!covered) Text(stringResource(R.string.jy_no_map), color = MaterialTheme.colorScheme.error)
    if (model.excluded.isNotEmpty()) TextButton(onClick = { model.exclude(null) }) {
        Text(stringResource(R.string.jy_exclude, model.excluded.size))
    }
    FilterChip(selected = model.following, onClick = {
        model.following = !model.following
        if (model.following && !granted) request()
    }, label = { Text(stringResource(R.string.jy_track)) })
    if (model.following) {
        val stage = trip.plan.days.firstOrNull { it.endM > (meters ?: 0) }
        when {
            progress == null -> Text(stringResource(R.string.jy_gps), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            progress.offRoute > 100 -> Text(stringResource(R.string.jy_offroute))
            stage != null && now > stage.arrival -> Text(stringResource(R.string.jy_late))
        }
    }
    if (rain?.let { it.level == RainLevel.LIKELY && now - it.at in 0..3_600_000L } == true) {
        Text(stringResource(R.string.jy_rain))
    }
    obstruction?.let { pin ->
        Text(stringResource(R.string.jy_closure) + " · " + Geo.formatCoord(pin.latitude, pin.longitude, false))
        OutlinedButton(onClick = { model.avoid = pin; model.edit(model.following) }) {
            Text(stringResource(R.string.jy_avoid))
        }
    }
    return meters
}

@Composable
private fun RouteEndpoint(start: Boolean, text: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.width(24.dp).fillMaxHeight().drawBehind {
            val edge = if (start) size.height else 0f
            val gap = if (start) 14.dp.toPx() else -14.dp.toPx()
            drawLine(colors.outline, Offset(center.x, center.y + gap), Offset(center.x, edge), 1.5.dp.toPx())
        }, contentAlignment = Alignment.Center) {
            Icon(if (start) Icons.Default.MyLocation else Icons.Default.Place, null,
                tint = if (start) colors.primary else colors.tertiary)
        }
        Text(text, Modifier.weight(1f).padding(vertical = 10.dp), style = MaterialTheme.typography.titleSmall)
        Icon(Icons.Default.Edit, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
    }
}

@Composable
private fun JourneySetup(model: JourneyModel, fresh: Fix?, granted: Boolean, request: () -> Unit, nav: (String) -> Unit) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val input = model.input
    var pick by rememberSaveable { mutableStateOf<Pick?>(null) }
    var team by rememberSaveable { mutableStateOf(false) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    val speed by produceState<Double?>(null) { value = runCatching { JourneyTerrain.learnPace(app) }.getOrNull() }
    val myPosition = stringResource(R.string.detour_my_location)
    if (model.replan) Text(stringResource(R.string.jy_recheck), color = MaterialTheme.colorScheme.primary)
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column {
            RouteEndpoint(true, stringResource(R.string.detour_origin, model.origin?.name ?: myPosition)) { pick = Pick.START }
            HorizontalDivider(Modifier.padding(start = 50.dp, end = 14.dp))
            RouteEndpoint(false, model.destination?.let { stringResource(R.string.detour_goal, it.name) }
                ?: stringResource(R.string.detour_pick_goal)) { pick = Pick.END }
        }
    }
    pick?.let { slot ->
        PlaceChooser(slot, onPick = {
            model.picking = slot
            if (it == null) model.origin = null else model.pick(it)
            pick = null
        }, onMap = {
            pick = null
            model.picking = slot
            nav(MAP)
        }, onDismiss = { pick = null })
    }
    if (model.origin == null && fresh == null) {
        Text(stringResource(R.string.jy_gps), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!granted) TextButton(onClick = request) { Text(stringResource(R.string.rd_location)) }
    }
    model.avoid?.let { point ->
        Text(Geo.formatCoord(point.latitude, point.longitude, false))
        TextButton(onClick = { model.avoid = null }) { Text(stringResource(R.string.jy_avoid_clear)) }
    }
    val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(input.startMillis))
    TextButton(onClick = {
        val time = Calendar.getInstance().apply { timeInMillis = input.startMillis }
        DatePickerDialog(ctx, { _, year, month, day ->
            time.set(year, month, day)
            TimePickerDialog(ctx, { _, hour, minute ->
                time.set(Calendar.HOUR_OF_DAY, hour)
                time.set(Calendar.MINUTE, minute)
                model.input = input.copy(startMillis = time.timeInMillis)
                model.packing = ""
            }, time.get(Calendar.HOUR_OF_DAY), time.get(Calendar.MINUTE), true).show()
        }, time.get(Calendar.YEAR), time.get(Calendar.MONTH), time.get(Calendar.DAY_OF_MONTH)).show()
    }, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Default.Schedule, null, Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(stringResource(R.string.jy_departure) + " · " + date, Modifier.weight(1f))
        Icon(Icons.Default.Edit, null, Modifier.size(16.dp))
    }

    val invalidKeys = remember { mutableStateMapOf<Int, Boolean>() }
    @Composable fun field(key: Int, initial: Double?, min: Double, max: Double, nullable: Boolean = false,
                          whole: Boolean = false, modifier: Modifier = Modifier.fillMaxWidth(), change: (Double?) -> JourneyInput) {
        var draft by rememberSaveable(key) { mutableStateOf(initial?.toString()?.removeSuffix(".0").orEmpty()) }
        var last by rememberSaveable(key) { mutableStateOf(initial) }
        LaunchedEffect(initial) {
            if (initial != last) {
                draft = initial?.toString()?.removeSuffix(".0").orEmpty()
                last = initial
                invalidKeys.remove(key)
            }
        }
        OutlinedTextField(value = draft, onValueChange = { raw ->
            draft = raw.take(10)
            val number = draft.trim().replace(',', '.').toDoubleOrNull()
            val valid = number != null && number in min..max && (!whole || number % 1.0 == 0.0)
            invalidKeys[key] = !(valid || nullable && draft.isBlank())
            if (invalidKeys[key] != true) {
                last = number
                model.input = change(number)
                model.packing = ""
            }
        }, label = { Text(stringResource(key)) }, modifier = modifier,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            singleLine = true, isError = invalidKeys[key] == true)
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth.value >= 320 * androidx.compose.ui.platform.LocalDensity.current.fontScale) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                field(R.string.jy_day, input.dailyKm, 1.0, 100.0, modifier = Modifier.weight(1f)) { model.input.copy(dailyKm = it!!) }
                field(R.string.jy_pace, input.speedKmh, 0.5, 12.0, modifier = Modifier.weight(1f)) { model.input.copy(speedKmh = it!!) }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                field(R.string.jy_day, input.dailyKm, 1.0, 100.0) { model.input.copy(dailyKm = it!!) }
                field(R.string.jy_pace, input.speedKmh, 0.5, 12.0) { model.input.copy(speedKmh = it!!) }
            }
        }
    }
    speed?.let { learned ->
        TextButton(onClick = { model.input = input.copy(speedKmh = learned); model.packing = "" }) {
            Text(stringResource(R.string.jy_learn, learned))
        }
    }
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        OutlinedButton(onClick = { team = true }, Modifier.weight(1f)) {
            Icon(Icons.Default.Group, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.jp_title) + " · " + input.people)
        }
        Spacer(Modifier.width(8.dp))
        FilterChip(selected = input.tent, onClick = { model.input = input.copy(tent = !input.tent) },
            leadingIcon = { Icon(if (input.tent) Icons.Default.Check else Icons.Default.Terrain, null, Modifier.size(18.dp)) },
            label = { Text(stringResource(R.string.jy_tent)) })
    }
    if (team) PartyDialog(input, { team = false }) { next, packing ->
        model.input = next
        model.packing = packing
        invalidKeys.clear()
        team = false
    }
    TextButton(onClick = { advanced = !advanced }, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Default.Tune, null, Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(stringResource(R.string.jy_advanced), Modifier.weight(1f))
        Icon(if (advanced) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
    }
    if (advanced) {
        Text(stringResource(R.string.jy_unknown), style = MaterialTheme.typography.bodySmall)
        field(R.string.jy_water, input.waterL, 0.0, 1000.0, true) { model.input.copy(waterL = it) }
        field(R.string.jy_cap, input.capacityL, 0.1, 1000.0) { model.input.copy(capacityL = it!!) }
        field(R.string.jy_daily, input.waterLPerDay, 0.1, 1000.0) { model.input.copy(waterLPerDay = it!!) }
        field(R.string.jy_food, input.foodDays, 0.0, 730.0, true) { model.input.copy(foodDays = it) }
        field(R.string.jy_battery, input.batteryHours, 0.0, 10000.0, true) { model.input.copy(batteryHours = it) }
        field(R.string.jy_load, input.packKg, 0.0, 100.0) { model.input.copy(packKg = it!!) }
        field(R.string.jy_hours, input.maxHours, 1.0, 16.0) { model.input.copy(maxHours = it!!) }
        field(R.string.jy_breaks, input.restMinPerHour.toDouble(), 0.0, 60.0, whole = true) { model.input.copy(restMinPerHour = it!!.toInt()) }
        field(R.string.jy_sunset, input.sunsetBufferMin.toDouble(), 0.0, 240.0, whole = true) { model.input.copy(sunsetBufferMin = it!!.toInt()) }
    }
    val valid = invalidKeys.values.none { it } && (input.waterL ?: 0.0) <= input.capacityL
    if (!valid) Text(stringResource(R.string.jy_bad), color = MaterialTheme.colorScheme.error)
    Button(onClick = {
        val start = model.origin ?: fresh?.takeIf { it.ageMs() in 0..60_000L }?.let {
            Place(myPosition, LatLong(it.lat, it.lon))
        }
        if (start != null) model.calculate(start, requireNotNull(model.destination), input)
        else model.error = R.string.jy_gps
    }, enabled = valid && model.destination != null && (model.origin != null || fresh != null),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
        Icon(Icons.Default.Route, null, Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.jy_plan))
    }
}

@Composable
private fun PlaceChooser(slot: Pick, onPick: (Place?) -> Unit, onMap: () -> Unit, onDismiss: () -> Unit) {
    val places by LocalApp.current.waypoints.items.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }
    val coords = remember(text) { CoordParser.parse(text) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(if (slot == Pick.START) R.string.jy_start else R.string.jy_end)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                if (slot == Pick.START) item {
                    TextButton(onClick = { onPick(null) }) { Text(stringResource(R.string.detour_my_location)) }
                }
                item {
                    TextButton(onClick = onMap) { Text(stringResource(R.string.jy_pick)) }
                    OutlinedTextField(value = text, onValueChange = { text = it.take(180) }, singleLine = true,
                        label = { Text(stringResource(R.string.jy_point)) }, placeholder = { Text("37.5663, 126.9779") })
                }
                items(places, key = { it.id }) { place ->
                    TextButton(onClick = { onPick(Place(place.name, LatLong(place.lat, place.lon))) }) {
                        Text(place.name)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = coords != null, onClick = {
                coords?.let { onPick(Place(Geo.formatCoord(it.first, it.second, false), LatLong(it.first, it.second))) }
            }) { Text(stringResource(R.string.jy_choose)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } })
}

