package com.magicconch.survival.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.location.Geo
import com.magicconch.survival.map.MapController
import com.magicconch.survival.map.MapDisplay
import com.magicconch.survival.map.MapLayerKey
import com.magicconch.survival.map.hiddenLegend
import com.magicconch.survival.walkie.WalkieDashChannels
import com.magicconch.survival.walkie.walkieDashStatus
import com.magicconch.survival.map.LatLong

/** 머리 줄이 있는 위젯 칸(작은 지도·무전). 머리 줄 전체가 그 기능의 전체 화면으로 가는 버튼이다. */
@Composable
internal fun DashPanel(
    title: String,
    modifier: Modifier = Modifier,
    status: String? = null,
    statusColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onOpen: () -> Unit,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.background, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen).heightIn(min = 48.dp).padding(start = 14.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(
                    status.orEmpty(), Modifier.weight(1f), fontSize = 12.sp, color = statusColor,
                    textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 8.dp)) { content() }
        }
    }
}

// ---------- 무전 ----------

@Composable
internal fun WalkiePanel(modifier: Modifier, onNav: (String) -> Unit) {
    val (text, color) = walkieDashStatus()
    DashPanel(stringResource(R.string.wk_title), modifier, status = text, statusColor = color, onOpen = { onNav("tool/walkie") }) {
        WalkieDashChannels(onOpen = { onNav("tool/walkie") })
    }
}

// ---------- 작은 지도 ----------

@Composable
internal fun MapPanel(modifier: Modifier, onNav: (String) -> Unit) {
    val app = LocalApp.current
    val installed by app.maps.installed.collectAsStateWithLifecycle()
    val saver by app.power.active.collectAsStateWithLifecycle()
    val fix by app.location.fix.collectAsStateWithLifecycle()
    val f = fix
    DashPanel(
        stringResource(R.string.tab_map), modifier,
        status = f?.let { Geo.formatCoord(it.lat, it.lon, app.prefs.coordDms) },
        onOpen = { onNav("map") },
    ) {
        val shape = RoundedCornerShape(12.dp)
        when {
            installed.isEmpty() -> MapPlaceholder(stringResource(R.string.hm_alert_missing_map)) { onNav("settings/data/maps") }
            // 벡터 타일을 그리는 일은 전기를 많이 쓴다. 절전 중에는 지도 탭에서만 그린다.
            saver -> MapPlaceholder(stringResource(R.string.set_saver)) { onNav("map") }
            else -> Box(Modifier.fillMaxSize().clip(shape)) { MiniMap(onOpen = { onNav("map") }) }
        }
    }
}

@Composable
private fun MapPlaceholder(text: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(Icons.Default.Map, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(text, fontSize = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

/**
 * 홈에 놓는 작은 지도. 내 위치·저장한 장소·받은 비콘만 얹고, 끌고 확대하는 것까지만 된다. 저장·검색·기록은 지도 탭에서 한다.
 * 홈은 위치를 새로 받지 않으므로 마지막으로 잡힌 위치를 그대로 보여 준다.
 * 표시 설정과 숨긴 범례는 지도 탭과 똑같이 맞춰 두 화면의 지도가 같은 모양으로 보이게 한다.
 */
@Composable
private fun MiniMap(onOpen: () -> Unit) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val installed by app.maps.installed.collectAsStateWithLifecycle()
    val fix by app.location.fix.collectAsStateWithLifecycle()
    val waypoints by app.waypoints.items.collectAsStateWithLifecycle()
    val beacons by app.beacon.sightings.collectAsStateWithLifecycle()
    val hidden = remember { app.prefs.mapHidden }
    var centered by remember { mutableStateOf(false) }

    val controller = remember {
        MapController(ctx, app.power.isActive).also { c ->
            c.setLook(AppLook.black, mapMono())
            c.demDir = app.maps.hills.dir
            c.setDisplay(MapDisplay.load(app.prefs))
            c.setHiddenPoi(hiddenLegend(hidden))
            c.compactScaleBar()
        }
    }
    DisposableEffect(Unit) { onDispose { controller.destroy() } }
    LaunchedEffect(AppLook.black, AppLook.red, AppLook.green) { controller.setLook(AppLook.black, mapMono()) }
    // 앱이 뒤로 가면 지도 그리기(GPU)를 멈추고, 돌아오면 다시 시작한다.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, controller) {
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> controller.resume()
                Lifecycle.Event.ON_STOP -> controller.pause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val saver by app.power.active.collectAsStateWithLifecycle()
    LaunchedEffect(saver) { controller.applyPowerSaver(saver) }

    LaunchedEffect(installed) {
        controller.setMaps(installed)
        if (!centered) {
            centered = true
            val f = fix
            val last = app.prefs.mapLastCenter.split(',').mapNotNull { it.toDoubleOrNull() }.takeIf { it.size == 2 }
            when {
                f != null -> controller.moveTo(LatLong(f.lat, f.lon), MINI_MAP_ZOOM)
                last != null -> controller.moveTo(LatLong(last[0], last[1]), MINI_MAP_ZOOM)
                else -> controller.moveTo(controller.mapCenter() ?: LatLong(37.5665, 126.9780), 9)
            }
        }
    }
    LaunchedEffect(fix) { controller.updateMe(fix) }
    LaunchedEffect(waypoints) { controller.updateWaypoints(if (MapLayerKey.WAYPOINT in hidden) emptyList() else waypoints) }
    LaunchedEffect(beacons) { controller.updateBeacons(if (MapLayerKey.BEACON in hidden) emptyList() else beacons, System.currentTimeMillis()) }

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { controller.mapView }, modifier = Modifier.fillMaxSize())
        MapRoundButton(Icons.Default.OpenInFull, stringResource(R.string.tab_map), onClick = onOpen, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp))
        Column(
            Modifier.align(Alignment.BottomEnd).padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MapZoomControl(onIn = { controller.zoomBy(1) }, onOut = { controller.zoomBy(-1) })
            val f = fix
            if (f != null) MapRoundButton(Icons.Default.MyLocation, stringResource(R.string.mp_my_location), onClick = { controller.moveTo(LatLong(f.lat, f.lon)) })
        }
    }
}

private const val MINI_MAP_ZOOM = 14
