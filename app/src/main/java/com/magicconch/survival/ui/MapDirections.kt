package com.magicconch.survival.ui

import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.coerceIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Adjust
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.TurnLeft
import androidx.compose.material.icons.filled.TurnRight
import androidx.compose.material.icons.filled.TurnSharpLeft
import androidx.compose.material.icons.filled.TurnSharpRight
import androidx.compose.material.icons.filled.TurnSlightLeft
import androidx.compose.material.icons.filled.TurnSlightRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsBike
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.ForkLeft
import androidx.compose.material.icons.filled.ForkRight
import androidx.compose.material.icons.filled.RoundaboutRight
import androidx.compose.material.icons.filled.Straight
import androidx.compose.material.icons.filled.UTurnLeft
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material3.VerticalDivider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.location.Fix
import com.magicconch.survival.location.Geo
import com.magicconch.survival.map.LatLong
import com.magicconch.survival.map.Route
import com.magicconch.survival.map.RouteOutcome
import com.magicconch.survival.map.RouteProgress
import com.magicconch.survival.map.RouteStep
import com.magicconch.survival.map.RouteTracker
import com.magicconch.survival.map.TravelMode
import com.magicconch.survival.map.Turn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

internal sealed interface DirStatus {
    data object ChooseDestination : DirStatus
    data object Finding : DirStatus
    data object NoFix : DirStatus
    data object NoData : DirStatus
    data object NotFound : DirStatus
    class Ready(val tracker: RouteTracker) : DirStatus
}

internal enum class RouteEndpoint(val labelRes: Int) {
    FROM(R.string.rt_from), TO(R.string.rt_to),
}

/** 지도 화면의 길찾기 상태: 목적지, 이동 수단, 찾은 경로와 지금의 진행. */
@Stable
internal class Directions {
    var active by mutableStateOf(false)
        private set
    var navigating by mutableStateOf(false)
        private set
    var origin by mutableStateOf<Pair<LatLong, String>?>(null)
        private set
    var goal by mutableStateOf<Pair<LatLong, String>?>(null)
        private set
    var mode by mutableStateOf(TravelMode.WALK)
        private set
    var status by mutableStateOf<DirStatus>(DirStatus.ChooseDestination)
    var progress by mutableStateOf<RouteProgress?>(null)
    /** Only a detour explicitly accepted for this destination affects navigation. */
    var avoidance by mutableStateOf<LatLong?>(null)
        private set
    var reportDigest by mutableStateOf<String?>(null)
        private set
    var comparingDetour by mutableStateOf(false)
    /** 경로를 벗어나 다시 찾는 중. 다시 찾는 동안에도 앞 경로를 그대로 보인다. */
    var rerouting by mutableStateOf(false)
    internal var reroute by mutableIntStateOf(0)
    internal var lastReroute = 0L
    /** 다음에 찾은 경로에 화면을 맞출지(새로 시작하거나 수단을 바꿨을 때). */
    var fitNext = false
    /** 길찾기 카드의 높이(px). 경로를 맞출 때 카드에 가리지 않게 한다. */
    var panelPx by mutableIntStateOf(0)
    /** 길찾기 카드의 폭(px). 카드가 한쪽에만 있으면 그 옆으로 경로를 맞춘다. */
    var panelWidthPx by mutableIntStateOf(0)
    /** 이미 진동으로 알린 안내의 경로 점 번호. 같은 회전을 두 번 알리지 않는다. */
    internal var alerted = -1

    /** 목적지에 다 왔는지. */
    val arrived get() = progress?.arrived == true

    val route get() = if (!active) null else (status as? DirStatus.Ready)?.tracker?.route

    fun open(to: Pair<LatLong, String>? = null) {
        active = true
        origin = null
        goal = to
        resetPreview()
    }

    fun setEndpoint(endpoint: RouteEndpoint, place: Pair<LatLong, String>?) {
        when (endpoint) {
            RouteEndpoint.FROM -> origin = place
            RouteEndpoint.TO -> goal = place
        }
        resetPreview()
    }

    fun swapEndpoints(currentLocation: Pair<LatLong, String>?) {
        val from = origin ?: currentLocation ?: return
        origin = goal ?: return
        goal = from
        resetPreview()
    }

    fun selectMode(next: TravelMode) {
        if (mode == next) return
        mode = next
        resetPreview()
    }

    fun begin(fix: Fix) {
        val ready = status as? DirStatus.Ready ?: return
        val to = goal?.first ?: return
        if (origin != null) return
        lastReroute = 0L
        alerted = -1
        progress = ready.tracker.progress(fix.lat, fix.lon, to)
        navigating = true
    }

    fun endGuidance() {
        navigating = false
        progress = null
        comparingDetour = false
        if (rerouting) {
            rerouting = false
            retry()
        } else {
            fitNext = true
        }
    }

    fun retry() {
        fitNext = true
        status = if (goal == null) DirStatus.ChooseDestination else DirStatus.Finding
        reroute++
    }

    fun choosePreview(route: Route) {
        fitNext = true
        status = DirStatus.Ready(RouteTracker(route))
    }

    private fun resetPreview() {
        navigating = false
        progress = null
        rerouting = false
        avoidance = null
        reportDigest = null
        comparingDetour = false
        retry()
    }

    fun stop() {
        active = false
        origin = null
        goal = null
        panelPx = 0
        panelWidthPx = 0
        resetPreview()
    }

    fun acceptDetour(point: DetourPoint, route: Route, fix: Fix) {
        avoidance = point.at
        reportDigest = point.report?.digest
        fitNext = true
        rerouting = false
        status = DirStatus.Ready(RouteTracker(route)).also { progress = it.tracker.progress(fix.lat, fix.lon, requireNotNull(goal).first) }
        alerted = -1
    }

    fun clearDetour() {
        avoidance = null
        reportDigest = null
        comparingDetour = false
        fitNext = true
        status = DirStatus.Finding
        reroute++
    }
}

/** 길찾기를 돌린다. 목적지·수단·길찾기 데이터가 바뀌거나 경로를 벗어나면 다시 찾는다. */
@Composable
internal fun rememberDirections(fix: Fix?): Directions {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val vib = remember { runCatching { ctx.getSystemService(Vibrator::class.java) }.getOrNull() }
    val d = remember { Directions() }
    val version by app.routes.version.collectAsStateWithLifecycle()
    val latest by rememberUpdatedState(fix)
    val sourceAvailable = d.origin != null || fix != null
    LaunchedEffect(d.goal, d.origin, d.mode, version, d.reroute, sourceAvailable) {
        val (to, _) = d.goal ?: return@LaunchedEffect
        val from = d.origin?.first ?: latest?.let { LatLong(it.lat, it.lon) }
        if (from == null) { d.status = DirStatus.NoFix; d.progress = null; d.rerouting = false; return@LaunchedEffect }
        if (d.status !is DirStatus.Ready || !d.rerouting) d.status = DirStatus.Finding
        val out = app.routes.route(from, to, d.mode, avoid = d.avoidance)
        val next = when (out) {
            is RouteOutcome.Found -> DirStatus.Ready(withContext(Dispatchers.Default) { RouteTracker(out.route) })
            is RouteOutcome.NoData -> DirStatus.NoData
            is RouteOutcome.NotFound -> DirStatus.NotFound
        }
        d.rerouting = false
        d.alerted = -1
        d.progress = null
        d.status = next
    }
    LaunchedEffect(fix, d.status, d.comparingDetour, d.navigating) {
        if (!d.navigating) return@LaunchedEffect
        val s = d.status as? DirStatus.Ready ?: return@LaunchedEffect
        val f = fix ?: return@LaunchedEffect
        val p = s.tracker.progress(f.lat, f.lon, d.goal?.first ?: return@LaunchedEffect)
        d.progress = p
        // 회전이 가까워지거나 도착하면 한 번 진동한다. 화면을 보지 않고 걸어도 알 수 있게.
        val cue = when {
            d.arrived -> ARRIVE_CUE
            p.next != null && p.toNext < alertDistance(d.mode) -> p.next.index
            else -> -1
        }
        if (cue != -1 && cue != d.alerted) {
            d.alerted = cue
            runCatching { vib?.vibrate(VibrationEffect.createWaveform(if (cue == ARRIVE_CUE) ARRIVE_BUZZ else TURN_BUZZ, -1)) }
        }
        if (d.arrived) return@LaunchedEffect
        val now = System.currentTimeMillis()
        // 경로를 벗어났으면 지금 자리에서 다시 찾는다. 위치가 튀어 잇달아 다시 찾지 않게 간격을 둔다.
        if (!d.comparingDetour && !d.rerouting && p.offRoute > RouteTracker.offRouteLimit(d.mode, f.accuracy.toDouble()) && now - d.lastReroute > REROUTE_GAP_MS) {
            d.lastReroute = now
            d.rerouting = true
            d.reroute++
        }
    }
    return d
}

/** 남는 높이가 모자랄 때도 안내 목록이 차지하는 최소 높이(두어 줄). */
private val STEP_LIST_MIN = 96.dp
private const val REROUTE_GAP_MS = 15_000L
private const val ARRIVE_CUE = -2
private val TURN_BUZZ = longArrayOf(0, 120, 120, 120)
private val ARRIVE_BUZZ = longArrayOf(0, 400)

/** 회전을 미리 알리는 거리(m). 빠를수록 일찍 알린다. */
private fun alertDistance(m: TravelMode) = when (m) {
    TravelMode.WALK -> 30.0
    TravelMode.BIKE -> 60.0
    TravelMode.CAR -> 150.0
}

@Composable
internal fun DirectionsPlannerBar(
    d: Directions,
    canSwap: Boolean,
    onEdit: (RouteEndpoint) -> Unit,
    onSwap: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier.widthIn(max = PANEL_MAX_WIDTH).fillMaxWidth(),
        shape = RoundedCornerShape(20.dp), color = colors.surface, shadowElevation = 4.dp,
    ) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    DirectionEndpointField(
                        RouteEndpoint.FROM, d.origin?.second ?: stringResource(R.string.mp_my_location),
                        Icons.Default.Adjust, colors.primary, onEdit,
                    )
                    DirectionEndpointField(
                        RouteEndpoint.TO, d.goal?.second, Icons.Default.Place, colors.error, onEdit,
                    )
                }
                IconButton(onClick = onSwap, enabled = canSwap && d.goal != null) {
                    Icon(Icons.Default.SwapVert, stringResource(R.string.rt_swap))
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (mode in listOf(TravelMode.CAR, TravelMode.WALK, TravelMode.BIKE)) {
                    val selected = d.mode == mode
                    val shape = RoundedCornerShape(12.dp)
                    Row(
                        Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                            .background(if (selected) colors.primaryContainer else colors.surface, shape)
                            .selectable(selected, role = Role.Tab, onClick = { d.selectMode(mode) })
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        val tint = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant
                        Icon(modeIcon(mode), null, Modifier.size(18.dp), tint = tint)
                        Spacer(Modifier.width(5.dp))
                        Text(stringResource(modeLabel(mode)), color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelMedium, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
private fun DirectionEndpointField(
    endpoint: RouteEndpoint,
    place: String?,
    icon: ImageVector,
    tint: Color,
    onEdit: (RouteEndpoint) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = { onEdit(endpoint) }, shape = RoundedCornerShape(12.dp), color = colors.surfaceContainerLow) {
        Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon, null, Modifier.size(19.dp), tint = tint)
            Column(Modifier.padding(vertical = 4.dp)) {
                Text(stringResource(endpoint.labelRes), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                Text(place ?: stringResource(R.string.rt_choose_destination),
                    style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun DirectionsPreview(
    d: Directions,
    fix: Fix?,
    onBegin: () -> Unit,
    onFit: () -> Unit,
    onShowStep: (LatLong) -> Unit,
    onGetData: () -> Unit,
    maxHeight: Dp,
) {
    if (d.status == DirStatus.ChooseDestination) return
    val ready = d.status as? DirStatus.Ready
    var showSteps by remember(ready) { mutableStateOf(false) }
    var showAlternate by remember(ready) { mutableStateOf(false) }
    val configuration = LocalConfiguration.current
    val stepsInDialog = configuration.screenHeightDp < 540 && configuration.screenWidthDp > configuration.screenHeightDp
    if (showSteps && stepsInDialog && ready != null) {
        AlertDialog(
            onDismissRequest = { showSteps = false },
            title = { Text(stringResource(R.string.rt_details)) },
            text = { StepList(d, ready.tracker, onShowStep = { at -> showSteps = false; onShowStep(at) }) },
            confirmButton = { TextButton(onClick = { showSteps = false }) { Text(stringResource(R.string.rt_hide_steps)) } },
        )
    }
    if (showAlternate && ready != null) {
        AlertDialog(
            onDismissRequest = { showAlternate = false },
            title = { Text(stringResource(R.string.route_alternate)) },
            text = {
                AlternateRoute(ready.tracker.route, d.goal?.second.orEmpty(), onApply = { route ->
                    showAlternate = false
                    d.choosePreview(route)
                })
            },
            confirmButton = { TextButton(onClick = { showAlternate = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    val colors = MaterialTheme.colorScheme
    val inlineSteps = showSteps && !stepsInDialog
    Surface(
        Modifier.widthIn(max = PANEL_MAX_WIDTH).fillMaxWidth().heightIn(max = if (inlineSteps) maxHeight else Dp.Unspecified)
            .onSizeChanged { d.panelPx = it.height; d.panelWidthPx = it.width },
        shape = RoundedCornerShape(20.dp), color = colors.surface, shadowElevation = 4.dp,
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (inlineSteps && ready != null) {
                StepList(d, ready.tracker, onShowStep, Modifier.weight(1f, fill = false))
                HorizontalDivider()
            }
            when (val status = d.status) {
                DirStatus.ChooseDestination -> Unit
                DirStatus.Finding -> {
                    Text(stringResource(R.string.rt_finding), style = MaterialTheme.typography.titleSmall)
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 5.dp))
                }
                DirStatus.NoFix -> Text(stringResource(R.string.rt_no_fix), Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
                DirStatus.NoData -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.rt_no_data), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = onGetData) { Text(stringResource(R.string.rt_get_data)) }
                }
                DirStatus.NotFound -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.rt_not_found), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = d::retry) { Text(stringResource(R.string.rt_search_again)) }
                }
                is DirStatus.Ready -> {
                    val route = status.tracker.route
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(durationText(route.seconds), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = colors.primary)
                            val ascent = if (route.mode != TravelMode.CAR && route.ascend > 0) " · ↗${route.ascend} m" else ""
                            Text(Geo.formatDistance(route.meters.toDouble()) + ascent, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                        }
                        IconButton(onClick = { showAlternate = true }) { Icon(Icons.AutoMirrored.Filled.AltRoute, stringResource(R.string.route_alternate)) }
                        IconButton(onClick = onFit) { Icon(Icons.Default.ZoomOutMap, stringResource(R.string.mp_fit)) }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        val canNavigateFromHere = d.origin == null
                        OutlinedButton(onClick = { showSteps = !showSteps }, modifier = Modifier.weight(1f)) {
                            Text(stringResource(if (inlineSteps) R.string.rt_hide_steps else R.string.rt_details))
                        }
                        if (canNavigateFromHere) Button(onClick = onBegin, enabled = fix != null, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Navigation, null, Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.rt_start_guidance))
                        }
                    }
                }
            }
        }
    }
}

/** 지도 아래에 뜨는 길찾기 카드. 넓은 화면에서는 한쪽에 붙어 지도를 덜 가린다. */
@Composable
internal fun DirectionsPanel(
    d: Directions,
    fix: Fix?,
    maxHeight: Dp = Dp.Unspecified,
    following: Boolean,
    onFollow: () -> Unit,
    onFit: () -> Unit,
    onShowStep: (LatLong) -> Unit,
    onGetData: () -> Unit,
    onEnd: () -> Unit,
    detourCount: Int,
    reportExpired: Boolean,
    onReports: () -> Unit,
) {
    var showSteps by rememberSaveable { mutableStateOf(false) }
    val (to, label) = d.goal ?: return
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val ready = d.status as? DirStatus.Ready
    val guiding = ready != null && !d.arrived
    var alternateStart by remember(ready) { mutableStateOf<LatLong?>(null) }
    val start = alternateStart
    if (start != null && guiding && ready != null && fix != null) {
        val app = LocalApp.current
        var finding by remember(start) { mutableStateOf(true) }
        var original by remember(start) { mutableStateOf<Route?>(null) }
        LaunchedEffect(start) {
            val found = app.routes.previewRoute(start, to, d.mode, d.avoidance)
            original = (found as? RouteOutcome.Found)?.route
            finding = false
        }
        val current = original
        val moved = Geo.distance(start.latitude, start.longitude, fix.lat, fix.lon) > 40.0
        AlertDialog(
            title = { Text(stringResource(R.string.route_alternate)) },
            onDismissRequest = { alternateStart = null },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    when {
                        moved -> Text(stringResource(R.string.route_move_retry))
                        finding -> LinearProgressIndicator()
                        current == null -> Text(stringResource(R.string.rt_not_found))
                        else -> {
                            Text(stringResource(R.string.rt_directions) + " · " + Geo.formatDistance(current.meters.toDouble()))
                            AlternateRoute(current, label, d.avoidance, onApply = { route ->
                                alternateStart = null
                                if (fix.ageMs() <= 60_000 && !d.rerouting && d.status === ready) {
                                    d.fitNext = true
                                    d.alerted = -1
                                    d.status = DirStatus.Ready(RouteTracker(route)).also {
                                        d.progress = it.tracker.progress(fix.lat, fix.lon, to)
                                    }
                                }
                            })
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { alternateStart = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    // 높이를 묶는 것은 안내 목록을 펼쳤을 때뿐이다. 목록이 없을 때 묶으면 아래 버튼 줄이 잘린다.
    // 남는 높이가 모자라도 목록은 두어 줄은 보이게 접힌 카드 높이에 그만큼을 더한다.
    var collapsedPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val listOpen = showSteps && ready != null && guiding
    // 낮고 넓은 화면(폰 가로)에서는 위로 펼칠 높이가 없어 목록을 카드 옆에 펼친다.
    val cfg = LocalConfiguration.current
    val sideList = cfg.screenHeightDp < 540 && cfg.screenWidthDp > cfg.screenHeightDp
    val cap = if (listOpen && !sideList && maxHeight != Dp.Unspecified && collapsedPx > 0)
        maxOf(maxHeight, with(density) { collapsedPx.toDp() } + STEP_LIST_MIN) else Dp.Unspecified
    Surface(
        Modifier.widthIn(max = if (listOpen && sideList) PANEL_MAX_WIDTH * 2 else PANEL_MAX_WIDTH).fillMaxWidth().heightIn(max = cap).onSizeChanged {
            d.panelPx = it.height; d.panelWidthPx = it.width
            if (!listOpen) collapsedPx = it.height
        },
        shape = RoundedCornerShape(20.dp), color = MapChrome, contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 4.dp,
    ) {
      Row {
        Column(Modifier.weight(1f).padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // 안내 목록은 카드 위쪽으로 펼친다. 아래의 버튼이 제자리에 있어 같은 자리를 눌러 다시 접는다.
            if (listOpen && !sideList && ready != null) {
                // 낮은 화면에서는 남는 높이만큼만 차지해 아래 줄이 잘리지 않게 한다.
                StepList(d, ready.tracker, onShowStep, Modifier.weight(1f, fill = false))
                HorizontalDivider(Modifier.padding(end = 8.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                when (d.status) {
                    DirStatus.ChooseDestination -> Unit
                    DirStatus.Finding -> {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.rt_finding), Modifier.weight(1f), fontSize = 16.sp)
                    }
                    DirStatus.NoFix -> Text(stringResource(R.string.detour_readiness_no_fix), Modifier.weight(1f), fontSize = 16.sp, color = Amber)
                    DirStatus.NoData -> {
                        Text(stringResource(R.string.rt_no_data), Modifier.weight(1f), fontSize = 16.sp, color = Amber)
                        TextButton(onClick = onGetData) { Text(stringResource(R.string.rt_get_data)) }
                    }
                    DirStatus.NotFound -> Text(
                        stringResource(if (d.avoidance == null) R.string.rt_not_found else R.string.detour_unavailable),
                        Modifier.weight(1f), fontSize = 16.sp, color = Amber,
                    )
                    is DirStatus.Ready -> if (d.arrived) {
                        Icon(Icons.Default.Flag, null, Modifier.size(36.dp), tint = Amber)
                        Text(stringResource(R.string.rt_arrived), Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Amber)
                    } else {
                        val tracker = ready!!.tracker
                        val p = d.progress
                        val next = p?.next ?: tracker.route.steps.lastOrNull()
                        if (next != null) {
                            // 화살표와 남은 거리가 가장 크게 보인다. 걸으면서 흘끗 봐도 읽힌다.
                            Icon(turnIcon(next.turn), null, Modifier.size(46.dp), tint = Amber)
                            Column(Modifier.weight(1f)) {
                                Text(Geo.formatDistance(p?.toNext ?: tracker.length), fontSize = 26.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, color = Amber, maxLines = 1)
                                Text(stepText(next), fontSize = 15.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            // 그다음 회전과 그 사이 거리를 미리 보인다.
                            val then = tracker.route.steps.firstOrNull { it.index > next.index && it.turn != Turn.STRAIGHT }
                            if (then != null) Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)) {
                                Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(stringResource(R.string.rt_then), fontSize = 12.sp, color = dim)
                                        Icon(turnIcon(then.turn), stepText(then), Modifier.size(22.dp))
                                    }
                                    Text(Geo.formatDistance(tracker.along(then.index) - tracker.along(next.index)), fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        } else Spacer(Modifier.weight(1f))
                    }
                }
                IconButton(onClick = onEnd) { Icon(Icons.Default.Close, stringResource(R.string.rt_end)) }
            }
            if (ready != null) {
                val route = ready.tracker.route
                val total = ready.tracker.length
                val left = d.progress?.remaining ?: total
                LinearProgressIndicator(
                    progress = { if (total > 0) (1 - left / total).toFloat().coerceIn(0f, 1f) else 0f },
                    Modifier.fillMaxWidth().padding(end = 8.dp).height(4.dp), color = Amber, drawStopIndicator = {},
                )
                val seconds = if (total > 0) route.seconds * (left / total) else route.seconds.toDouble()
                val eta = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(System.currentTimeMillis() + (seconds * 1000).toLong()))
                val duration = durationText(seconds.toInt())
                val arrive = stringResource(R.string.rt_eta, eta)
                Text(buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 17.sp)) { append(Geo.formatDistance(left)); append("  ·  "); append(duration) }
                    withStyle(SpanStyle(color = dim)) {
                        append("  ·  "); append(arrive)
                        // 걷거나 자전거로 갈 때는 오르막이 힘을 많이 쓰므로 같이 보인다.
                        if (route.mode != TravelMode.CAR && route.ascend > 0) append("  ·  ↗${route.ascend} m")
                    }
                }, Modifier.padding(end = 8.dp), fontSize = 14.sp, maxLines = 2)
            }
            // 목적지 이름과 지금 자리에서 본 방향. 길이 굽어도 어느 쪽으로 가는지 안다.
            Row(Modifier.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (d.rerouting) Text(stringResource(R.string.rt_off_route), fontSize = 13.sp, color = Sos, maxLines = 1, overflow = TextOverflow.Ellipsis)
                else {
                    if (guiding) {
                        TextButton(enabled = !d.rerouting && fix != null, onClick = { alternateStart = fix?.let { LatLong(it.lat, it.lon) } }) {
                            Text(stringResource(R.string.route_alternate), maxLines = 1)
                        }
                    } else Icon(Icons.Default.Flag, null, Modifier.size(15.dp), tint = dim)
                    Text(label.ifBlank { stringResource(R.string.mp_pending_title) }, Modifier.weight(1f, fill = false), fontSize = 13.sp, color = dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (fix != null && !d.arrived) {
                        val b = Geo.bearing(fix.lat, fix.lon, to.latitude, to.longitude)
                        Text("· " + stringResource(R.string.mp_dist_dir_deg, Geo.formatDistance(Geo.distance(fix.lat, fix.lon, to.latitude, to.longitude)), Geo.cardinal(b), b.toInt()),
                            fontSize = 13.sp, color = dim, maxLines = 1)
                    }
                }
            }
            if (d.avoidance != null) {
                if (reportExpired) Text(stringResource(R.string.obstruction_recheck), color = Amber, fontSize = 13.sp)
                TextButton(onClick = { d.clearDetour() }) { Text(stringResource(R.string.detour_clear)) }
            } else if (detourCount > 0 && guiding) {
                TextButton(onClick = onReports, enabled = !d.rerouting && fix != null) {
                    Text(stringResource(R.string.detour_reports, detourCount))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(modeIcon(d.mode), null, Modifier.size(18.dp), tint = dim)
                    Text(stringResource(modeLabel(d.mode)), color = dim, fontSize = 13.sp)
                }
                if (guiding) {
                    val primary = MaterialTheme.colorScheme.primary
                    IconButton(onClick = onFollow) { Icon(Icons.Default.Navigation, stringResource(R.string.rt_follow), tint = if (following) primary else LocalContentColor.current) }
                    IconButton(onClick = onFit) { Icon(Icons.Default.ZoomOutMap, stringResource(R.string.mp_fit)) }
                    IconButton(onClick = { showSteps = !showSteps }) {
                        Icon(Icons.AutoMirrored.Filled.FormatListBulleted, stringResource(R.string.rt_steps), tint = if (showSteps) primary else LocalContentColor.current)
                    }
                }
            }
        }
        if (listOpen && sideList && ready != null) {
            VerticalDivider(Modifier.padding(vertical = 12.dp).height(with(density) { collapsedPx.toDp() } - 24.dp))
            StepList(d, ready.tracker, onShowStep, Modifier.weight(1f).height(with(density) { collapsedPx.toDp() }).padding(start = 8.dp, top = 6.dp, bottom = 6.dp))
        }
      }
    }
}

/** 회전 안내 목록. 직진은 목록을 길게만 하므로 뺀다. 지난 안내는 흐리게, 다음 안내는 강조하고 그 줄로 스크롤한다. */
@Composable
private fun StepList(d: Directions, tracker: RouteTracker, onShowStep: (LatLong) -> Unit, modifier: Modifier = Modifier) {
    val steps = remember(tracker) { tracker.route.steps.filter { it.turn != Turn.STRAIGHT } }
    val here = d.progress?.index ?: 0
    val nextIndex = d.progress?.next?.index
    val cur = steps.indexOfFirst { it.index == nextIndex }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = cur.coerceAtLeast(0))
    LaunchedEffect(cur) { if (cur >= 0) state.animateScrollToItem(cur) }
    val total = tracker.length
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.36f).dp.coerceIn(60.dp, 340.dp)
    LazyColumn(modifier.fillMaxWidth().heightIn(max = maxHeight).padding(end = 8.dp), state = state) {
        items(steps, key = { it.index }) { step ->
            val current = step.index == nextIndex
            val done = d.navigating && step.index <= here
            val tint = when {
                current -> Amber
                done -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
                else -> MaterialTheme.colorScheme.onSurface
            }
            Row(
                Modifier.fillMaxWidth()
                    .background(if (current) Amber.copy(alpha = 0.12f) else Color.Transparent, RoundedCornerShape(10.dp))
                    .clickable { onShowStep(step.at) }.padding(horizontal = 6.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(turnIcon(step.turn), null, Modifier.size(24.dp), tint = tint)
                Text(stepText(step), Modifier.weight(1f), fontSize = 15.sp, color = tint, fontWeight = if (current) FontWeight.Bold else null, maxLines = 1, overflow = TextOverflow.Ellipsis)
                // 지금 자리에서 그 안내까지의 길과 걸리는 시간.
                if (!done) {
                    val ahead = (tracker.along(step.index) - total + (d.progress?.remaining ?: total)).coerceAtLeast(0.0)
                    Text(Geo.formatDistance(ahead), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = tint, maxLines = 1)
                    if (total > 0) Text(durationText((tracker.route.seconds * ahead / total).toInt()), Modifier.widthIn(min = 44.dp), fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, textAlign = TextAlign.End)
                }
            }
        }
    }
}

/** 길찾기 카드의 가장 넓은 폭. 태블릿·가로 화면에서 카드가 지도를 다 덮지 않게 한다. */
internal val PANEL_MAX_WIDTH = 440.dp

@Composable
private fun durationText(seconds: Int): String {
    val min = ((seconds + 59) / 60).coerceAtLeast(1)
    return if (min < 60) stringResource(R.string.rt_min, min) else stringResource(R.string.rt_hour_min, min / 60, min % 60)
}

private fun modeLabel(m: TravelMode) = when (m) {
    TravelMode.WALK -> R.string.rt_walk
    TravelMode.BIKE -> R.string.rt_bike
    TravelMode.CAR -> R.string.rt_car
}

@Suppress("DEPRECATION")
private fun modeIcon(m: TravelMode): ImageVector = when (m) {
    TravelMode.WALK -> Icons.Default.DirectionsWalk
    TravelMode.BIKE -> Icons.Default.DirectionsBike
    TravelMode.CAR -> Icons.Default.DirectionsCar
}

@Composable
private fun stepText(s: RouteStep): String = when (s.turn) {
    Turn.STRAIGHT -> stringResource(R.string.rt_turn_straight)
    Turn.LEFT -> stringResource(R.string.rt_turn_left)
    Turn.SLIGHT_LEFT -> stringResource(R.string.rt_turn_slight_left)
    Turn.SHARP_LEFT -> stringResource(R.string.rt_turn_sharp_left)
    Turn.RIGHT -> stringResource(R.string.rt_turn_right)
    Turn.SLIGHT_RIGHT -> stringResource(R.string.rt_turn_slight_right)
    Turn.SHARP_RIGHT -> stringResource(R.string.rt_turn_sharp_right)
    Turn.KEEP_LEFT -> stringResource(R.string.rt_turn_keep_left)
    Turn.KEEP_RIGHT -> stringResource(R.string.rt_turn_keep_right)
    Turn.U_TURN -> stringResource(R.string.rt_turn_u)
    Turn.ROUNDABOUT -> stringResource(R.string.rt_turn_roundabout, s.exit.coerceAtLeast(1))
    Turn.EXIT_LEFT -> stringResource(R.string.rt_turn_exit_left)
    Turn.EXIT_RIGHT -> stringResource(R.string.rt_turn_exit_right)
    Turn.ARRIVE -> stringResource(R.string.rt_turn_arrive)
}

private fun turnIcon(t: Turn): ImageVector = when (t) {
    Turn.STRAIGHT -> Icons.Default.Straight
    Turn.LEFT -> Icons.Default.TurnLeft
    Turn.SLIGHT_LEFT -> Icons.Default.TurnSlightLeft
    Turn.SHARP_LEFT -> Icons.Default.TurnSharpLeft
    Turn.RIGHT -> Icons.Default.TurnRight
    Turn.SLIGHT_RIGHT -> Icons.Default.TurnSlightRight
    Turn.SHARP_RIGHT -> Icons.Default.TurnSharpRight
    Turn.KEEP_LEFT, Turn.EXIT_LEFT -> Icons.Default.ForkLeft
    Turn.KEEP_RIGHT, Turn.EXIT_RIGHT -> Icons.Default.ForkRight
    Turn.U_TURN -> Icons.Default.UTurnLeft
    Turn.ROUNDABOUT -> Icons.Default.RoundaboutRight
    Turn.ARRIVE -> Icons.Default.Flag
}
