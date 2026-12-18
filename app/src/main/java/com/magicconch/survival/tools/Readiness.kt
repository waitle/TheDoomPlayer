package com.magicconch.survival.tools

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Warning
import com.magicconch.survival.ui.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.llm.ModelManager
import com.magicconch.survival.location.Geo
import com.magicconch.survival.location.Waypoint
import com.magicconch.survival.map.LatLong
import com.magicconch.survival.map.Route
import com.magicconch.survival.map.canNavigate
import com.magicconch.survival.ui.AlternateRoute
import com.magicconch.survival.ui.MapFocus
import com.magicconch.survival.ui.rememberGpsProviderOn
import com.magicconch.survival.ui.rememberNow
import com.magicconch.survival.map.PmTiles
import com.magicconch.survival.map.RouteOutcome
import com.magicconch.survival.ui.Button
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.TrackLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class ReadyLevel { OK, WARN, FAIL }

enum class ReadyItem { MAP, MODEL, LOCATION, GPS_FIX, BLUETOOTH, NOTIFICATIONS, BATTERY, MEDICAL, CONTACT, PLACES, SUPPLIES }

/** 점검에 쓰는 기기·앱 상태 한 장. 화면과 떼어 놓아 판정을 단위 테스트한다. */
data class ReadySnapshot(
    val maps: Int,
    val modelInstalled: Boolean,
    val locationPermission: Boolean,
    val gpsEnabled: Boolean,
    /** 마지막 위치를 받은 지 지난 시간. 받은 적이 없으면 null. */
    val fixAgeMs: Long?,
    val bluetoothOn: Boolean,
    val blePermission: Boolean,
    val notifications: Boolean,
    val batteryPercent: Int,
    val charging: Boolean,
    val medicalFilled: Boolean,
    val contacts: Int,
    val placePack: Boolean,
    val supplies: Int,
    val suppliesLow: Int,
    val suppliesExpiring: Int,
)

data class ReadyRow(val item: ReadyItem, val level: ReadyLevel)

object ReadinessLogic {
    const val FIX_FRESH_MS = 60_000L
    const val BATTERY_WARN = 50
    const val BATTERY_FAIL = 20

    /**
     * 통신이 끊긴 뒤에는 고칠 수 없는 것(지도·권한·위치)이 FAIL, 없어도 앱의 핵심은 돌아가는 것이 WARN 이다.
     * 순서는 화면에 보여 주는 순서다.
     */
    fun evaluate(s: ReadySnapshot): List<ReadyRow> = listOf(
        ReadyRow(ReadyItem.MAP, if (s.maps > 0) ReadyLevel.OK else ReadyLevel.FAIL),
        ReadyRow(ReadyItem.LOCATION, if (s.locationPermission && s.gpsEnabled) ReadyLevel.OK else ReadyLevel.FAIL),
        ReadyRow(
            ReadyItem.GPS_FIX,
            when {
                !s.locationPermission || !s.gpsEnabled -> ReadyLevel.FAIL
                s.fixAgeMs != null && s.fixAgeMs in 0..FIX_FRESH_MS -> ReadyLevel.OK
                else -> ReadyLevel.WARN
            },
        ),
        ReadyRow(
            ReadyItem.BATTERY,
            when {
                s.batteryPercent < BATTERY_FAIL && !s.charging -> ReadyLevel.FAIL
                s.batteryPercent < BATTERY_WARN -> ReadyLevel.WARN
                else -> ReadyLevel.OK
            },
        ),
        ReadyRow(ReadyItem.BLUETOOTH, if (s.bluetoothOn && s.blePermission) ReadyLevel.OK else ReadyLevel.WARN),
        ReadyRow(ReadyItem.NOTIFICATIONS, if (s.notifications) ReadyLevel.OK else ReadyLevel.WARN),
        ReadyRow(ReadyItem.MEDICAL, if (s.medicalFilled) ReadyLevel.OK else ReadyLevel.WARN),
        ReadyRow(ReadyItem.CONTACT, if (s.contacts > 0) ReadyLevel.OK else ReadyLevel.WARN),
        ReadyRow(ReadyItem.MODEL, if (s.modelInstalled) ReadyLevel.OK else ReadyLevel.WARN),
        ReadyRow(ReadyItem.PLACES, if (s.placePack) ReadyLevel.OK else ReadyLevel.WARN),
        ReadyRow(
            ReadyItem.SUPPLIES,
            if (s.supplies > 0 && s.suppliesLow == 0 && s.suppliesExpiring == 0) ReadyLevel.OK else ReadyLevel.WARN,
        ),
    )

    fun worst(rows: List<ReadyRow>): ReadyLevel = rows.maxOfOrNull { it.level } ?: ReadyLevel.OK

    fun count(rows: List<ReadyRow>, level: ReadyLevel): Int = rows.count { it.level == level }

    /** 항목을 눌렀을 때 고치러 가는 화면. */
    fun route(item: ReadyItem): String? = when (item) {
        ReadyItem.MAP -> "settings/maps"
        ReadyItem.MODEL -> "settings/ai/model"
        ReadyItem.LOCATION, ReadyItem.GPS_FIX -> "locate"
        ReadyItem.BLUETOOTH -> "tool/beacon"
        ReadyItem.NOTIFICATIONS -> "tool/checkin"
        ReadyItem.BATTERY -> "tool/optimize"
        ReadyItem.MEDICAL, ReadyItem.CONTACT -> "tool/medical"
        ReadyItem.PLACES -> "settings/data/places"
        ReadyItem.SUPPLIES -> "tool/supplies"
    }
}

private fun title(item: ReadyItem): Int = when (item) {
    ReadyItem.MAP -> R.string.rd_map
    ReadyItem.MODEL -> R.string.rd_model
    ReadyItem.LOCATION -> R.string.rd_location
    ReadyItem.GPS_FIX -> R.string.rd_fix
    ReadyItem.BLUETOOTH -> R.string.rd_bluetooth
    ReadyItem.NOTIFICATIONS -> R.string.rd_notifications
    ReadyItem.BATTERY -> R.string.rd_battery
    ReadyItem.MEDICAL -> R.string.rd_medical
    ReadyItem.CONTACT -> R.string.rd_contact
    ReadyItem.PLACES -> R.string.rd_places
    ReadyItem.SUPPLIES -> R.string.rd_supplies
}

@Composable
private fun detail(row: ReadyRow, s: ReadySnapshot): String = when (row.item) {
    ReadyItem.MAP -> if (s.maps > 0) stringResource(R.string.rd_map_ok, s.maps) else stringResource(R.string.rd_map_fail)
    ReadyItem.MODEL -> stringResource(if (s.modelInstalled) R.string.rd_model_ok else R.string.rd_model_warn)
    ReadyItem.LOCATION -> stringResource(
        when {
            !s.locationPermission -> R.string.rd_location_perm
            !s.gpsEnabled -> R.string.rd_location_off
            else -> R.string.rd_location_ok
        },
    )
    ReadyItem.GPS_FIX -> when {
        row.level == ReadyLevel.OK -> stringResource(R.string.rd_fix_ok)
        row.level == ReadyLevel.FAIL -> stringResource(R.string.rd_fix_fail)
        s.fixAgeMs == null -> stringResource(R.string.rd_fix_none)
        else -> stringResource(R.string.rd_fix_old, (s.fixAgeMs / 60_000L).toInt())
    }
    ReadyItem.BLUETOOTH -> stringResource(
        when {
            !s.blePermission -> R.string.rd_bluetooth_perm
            !s.bluetoothOn -> R.string.rd_bluetooth_off
            else -> R.string.rd_bluetooth_ok
        },
    )
    ReadyItem.NOTIFICATIONS -> stringResource(if (s.notifications) R.string.rd_notifications_ok else R.string.rd_notifications_warn)
    ReadyItem.BATTERY -> stringResource(
        when (row.level) {
            ReadyLevel.OK -> R.string.rd_battery_ok
            ReadyLevel.WARN -> R.string.rd_battery_warn
            ReadyLevel.FAIL -> R.string.rd_battery_fail
        },
        s.batteryPercent,
    )
    ReadyItem.MEDICAL -> stringResource(if (s.medicalFilled) R.string.rd_medical_ok else R.string.rd_medical_warn)
    ReadyItem.CONTACT -> if (s.contacts > 0) stringResource(R.string.rd_contact_ok, s.contacts) else stringResource(R.string.rd_contact_warn)
    ReadyItem.PLACES -> stringResource(if (s.placePack) R.string.rd_places_ok else R.string.rd_places_warn)
    ReadyItem.SUPPLIES -> when {
        s.supplies == 0 -> stringResource(R.string.rd_supplies_none)
        row.level == ReadyLevel.OK -> stringResource(R.string.rd_supplies_ok, s.supplies)
        else -> stringResource(R.string.rd_supplies_warn, s.suppliesLow, s.suppliesExpiring)
    }
}

@Composable
fun ReadinessScreen(onNav: (String) -> Unit) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    // 설정 화면에 다녀오면 권한·GPS 상태가 바뀌어 있을 수 있어 돌아올 때마다 다시 읽는다.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LifecycleResumeEffect(Unit) {
        now = System.currentTimeMillis()
        onPauseOrDispose {}
    }
    val locationPermission = remember(now) { app.location.hasPermission() }
    TrackLocation("readiness", 5_000L, locationPermission)

    val maps by app.maps.installed.collectAsStateWithLifecycle()
    val model by app.models.state.collectAsStateWithLifecycle(ModelManager.State.NotInstalled)
    val fix by app.location.fix.collectAsStateWithLifecycle()
    val btOn by app.beacon.btOn.collectAsStateWithLifecycle()
    val battery by app.battery.state.collectAsStateWithLifecycle()
    val card by app.medical.card.collectAsStateWithLifecycle()
    val pack by app.places.info.collectAsStateWithLifecycle()
    val supplies by app.supplies.items.collectAsStateWithLifecycle()
    val places by app.waypoints.items.collectAsStateWithLifecycle()
    val routeVersion by app.routes.version.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var originId by rememberSaveable { mutableStateOf<String?>(null) }
    var goalId by rememberSaveable { mutableStateOf<String?>(null) }
    val origin = places.firstOrNull { it.id == originId }
    val goal = places.firstOrNull { it.id == goalId }
    val gpsWanted by app.location.enabled.collectAsStateWithLifecycle()
    val providerOn = rememberGpsProviderOn()
    val gpsEnabled = providerOn && gpsWanted
    val tick = rememberNow(5_000)
    val usable = remember(fix, gpsEnabled, locationPermission, tick) {
        fix?.takeIf { canNavigate(locationPermission, gpsEnabled, it.ageMs()) }
    }
    var checkedFrom by remember(origin, goal, maps, routeVersion) { mutableStateOf<LatLong?>(null) }
    val stillHere = origin != null || usable != null && checkedFrom?.let { point ->
        Geo.distance(point.latitude, point.longitude, usable.lat, usable.lon) < 40.0
    } != false
    var routeCheck by remember(origin, goal, maps, routeVersion) { mutableStateOf<WalkCheck?>(null) }
    LaunchedEffect(stillHere) {
        if (!stillHere && checkedFrom != null) {
            checkedFrom = null
            routeCheck = null
        }
    }
    var checking by remember { mutableStateOf(false) }

    val snapshot = ReadySnapshot(
        maps = maps.size,
        modelInstalled = model is ModelManager.State.Installed,
        locationPermission = locationPermission,
        gpsEnabled = gpsEnabled,
        fixAgeMs = fix?.ageMs(),
        bluetoothOn = btOn,
        blePermission = remember(now) { app.beacon.hasBlePermission() },
        notifications = remember(now) {
            NotificationManagerCompat.from(ctx).areNotificationsEnabled()
        },
        batteryPercent = battery.percent,
        charging = battery.charging,
        medicalFilled = !card.isEmpty,
        contacts = card.contacts.size,
        placePack = pack != null,
        supplies = supplies.size,
        suppliesLow = supplies.count { SupplyLogic.isLow(it) },
        suppliesExpiring = app.prefs.supplyExpiryDays.toLong().let { days -> supplies.count { SupplyLogic.isExpiring(it, days = days) } },
    )
    val rows = ReadinessLogic.evaluate(snapshot)
    val fails = ReadinessLogic.count(rows, ReadyLevel.FAIL) + if (routeCheck?.failed == true) 1 else 0
    val warns = ReadinessLogic.count(rows, ReadyLevel.WARN) + if (routeCheck == null) 1 else 0

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        com.magicconch.survival.ui.ToolTitle(stringResource(R.string.tool_readiness))
        com.magicconch.survival.ui.ToolBarActions {
            TextButton(onClick = { onNav("tool/diagnostics") }) { Text(stringResource(R.string.diag_title)) }
        }
        Text(
            when {
                fails > 0 -> stringResource(R.string.rd_summary_fail, fails)
                warns > 0 -> stringResource(R.string.rd_summary_warn, warns)
                else -> stringResource(R.string.rd_summary_ok)
            },
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = if (fails > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { onNav("tool/journey") }) { Text(stringResource(R.string.jy_title)) }
                Text(stringResource(R.string.detour_readiness_title), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                if (places.isEmpty()) {
                    Text(stringResource(R.string.detour_readiness_save_place))
                    TextButton(onClick = { onNav("map") }) { Text(stringResource(R.string.detour_readiness_map)) }
                } else {
                    WaypointPicker(
                        places = places.filter { it.id != goalId },
                        label = stringResource(R.string.detour_origin, origin?.name ?: stringResource(R.string.detour_my_location)),
                        extra = stringResource(R.string.detour_my_location),
                        enabled = !checking,
                        select = { originId = it?.id },
                    )
                    WaypointPicker(
                        places = places.filter { it.id != originId },
                        label = goal?.let { stringResource(R.string.detour_goal, it.name) } ?: stringResource(R.string.detour_pick_goal),
                        enabled = !checking,
                        select = { goalId = it?.id },
                    )
                    Button(enabled = goal != null && !checking, onClick = {
                        val to = goal ?: return@Button
                        val start = origin?.let { LatLong(it.lat, it.lon) }
                            ?: usable?.takeIf { canNavigate(app.location.hasPermission(), gpsEnabled, it.ageMs()) }
                                ?.let { LatLong(it.lat, it.lon) }
                        if (start == null) {
                            routeCheck = WalkCheck.NoFix
                            return@Button
                        }
                        checkedFrom = start
                        routeCheck = null
                        val end = LatLong(to.lat, to.lon)
                        checking = true
                        scope.launch {
                            try {
                                val result = withContext(Dispatchers.IO) {
                                    val headers = maps.mapNotNull { PmTiles.header(it) }
                                    fun contains(at: LatLong) = headers.any { it.contains(at.latitude, at.longitude) }
                                    if (!contains(start) || !contains(end)) WalkCheck.CoverageMissing
                                    else when (val route = app.routes.checkWalkingRoute(start, end)) {
                                        is RouteOutcome.Found -> if (route.route.points.all(::contains)) {
                                            WalkCheck.Passed(route.route)
                                        } else WalkCheck.CoverageMissing
                                        is RouteOutcome.NoData -> WalkCheck.DataMissing(route.tiles)
                                        is RouteOutcome.NotFound -> WalkCheck.NoRoute
                                    }
                                }
                                if (checkedFrom == start && app.routes.version.value == routeVersion && app.maps.installed.value == maps &&
                                    app.waypoints.items.value.contains(to) && (origin == null || app.waypoints.items.value.contains(origin))) {
                                    routeCheck = result
                                }
                            } finally {
                                checking = false
                            }
                        }
                    }) { Text(stringResource(if (checking) R.string.rt_finding else R.string.detour_check_route)) }
                    val check = routeCheck
                    if (check != null) {
                        Text(
                            when (check) {
                                WalkCheck.NoFix -> stringResource(R.string.detour_readiness_no_fix)
                                WalkCheck.CoverageMissing -> stringResource(R.string.detour_readiness_no_map)
                                is WalkCheck.DataMissing -> stringResource(R.string.detour_readiness_tiles, check.tiles.joinToString(", "))
                                WalkCheck.NoRoute -> stringResource(R.string.rt_not_found)
                                is WalkCheck.Passed -> stringResource(R.string.detour_readiness_ready, Geo.formatDistance(check.route.meters.toDouble()))
                            }
                        )
                        if (check is WalkCheck.Passed) {
                            AlternateRoute(check.route, goal?.name.orEmpty(), onOpen = { name ->
                                MapFocus.pending.value = MapFocus.Track(name)
                                onNav("map")
                            })
                        }
                        if (check is WalkCheck.DataMissing || check == WalkCheck.CoverageMissing) {
                            TextButton(onClick = { onNav("settings/maps") }) { Text(stringResource(R.string.rt_get_data)) }
                        }
                    }
                }
            }
        }
        rows.forEach { row ->
            val route = ReadinessLogic.route(row.item)
            Card(Modifier.fillMaxWidth().clickable(enabled = route != null) { route?.let(onNav) }) {
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        when (row.level) {
                            ReadyLevel.OK -> Icons.Default.CheckCircle
                            ReadyLevel.WARN -> Icons.Default.Warning
                            ReadyLevel.FAIL -> Icons.Default.Error
                        },
                        contentDescription = stringResource(
                            when (row.level) {
                                ReadyLevel.OK -> R.string.rd_level_ok
                                ReadyLevel.WARN -> R.string.rd_level_warn
                                ReadyLevel.FAIL -> R.string.rd_level_fail
                            },
                        ),
                        modifier = Modifier.size(28.dp),
                        tint = when (row.level) {
                            ReadyLevel.OK -> MaterialTheme.colorScheme.primary
                            ReadyLevel.WARN -> MaterialTheme.colorScheme.tertiary
                            ReadyLevel.FAIL -> MaterialTheme.colorScheme.error
                        },
                    )
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(title(row.item)), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text(detail(row, snapshot), fontSize = 14.sp)
                    }
                }
            }
        }
    }
}

private sealed interface WalkCheck {
    val failed get() = this !is Passed
    data object NoFix : WalkCheck
    data object CoverageMissing : WalkCheck
    data class DataMissing(val tiles: List<String>) : WalkCheck
    data object NoRoute : WalkCheck
    data class Passed(val route: Route) : WalkCheck
}

@Composable
private fun WaypointPicker(places: List<Waypoint>, label: String, enabled: Boolean, extra: String? = null, select: (Waypoint?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(enabled = enabled && (extra != null || places.isNotEmpty()), onClick = { open = true }) { Text(label) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (extra != null) DropdownMenuItem(text = { Text(extra) }, onClick = { select(null); open = false })
            for (place in places) DropdownMenuItem(text = { Text(place.name) }, onClick = { select(place); open = false })
        }
    }
}
