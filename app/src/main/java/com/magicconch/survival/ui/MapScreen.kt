package com.magicconch.survival.ui

import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Add

import androidx.compose.foundation.layout.imePadding

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Gesture
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LineWeight
import androidx.compose.material.icons.filled.LocationSearching
import androidx.compose.material.icons.filled.LocationDisabled
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.ZoomOutMap
import com.magicconch.survival.ui.AlertDialog
import com.magicconch.survival.ui.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.i18n.localized
import com.magicconch.survival.kb.PlacePackManager
import com.magicconch.survival.location.Geo
import com.magicconch.survival.location.TrackPoint
import com.magicconch.survival.location.TrackService
import com.magicconch.survival.location.WaypointTypes
import com.magicconch.survival.map.GeoPt
import com.magicconch.survival.map.GpxIO
import com.magicconch.survival.map.LegendItem
import com.magicconch.survival.map.MapController
import com.magicconch.survival.map.MapDisplay
import com.magicconch.survival.map.MapLayerKey
import com.magicconch.survival.map.PinThin
import com.magicconch.survival.map.routeEntersAvoidance
import com.magicconch.survival.mesh.SituationRecord
import com.magicconch.survival.mesh.boardMember
import com.magicconch.survival.map.PlaceLegend
import com.magicconch.survival.map.ShelterType
import com.magicconch.survival.map.PoiHit
import com.magicconch.survival.map.PoiSearch
import com.magicconch.survival.map.SafetyPin
import com.magicconch.survival.map.SafetyPins
import com.magicconch.survival.map.hiddenLegend
import com.magicconch.survival.map.matchLegend
import com.magicconch.survival.map.waypointType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import com.magicconch.survival.map.TerrainResult
import com.magicconch.survival.map.analyzeTerrain
import com.magicconch.survival.map.LatLong
import com.magicconch.survival.map.Turn
import com.magicconch.survival.location.viewShowsFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private sealed interface Target {
    data object None : Target
    data class Wp(val id: String) : Target
    /** 검색으로 찾은 장소. */
    data class Poi(val hit: PoiHit) : Target
}

/**
 * 지도에 늘 올리는 핀을 솎는 칸의 크기(dp). 종류마다 한 칸에 한 곳만 보인다. 이름표가 붙은 핀이라 너무 촘촘하면 지도를 가린다.
 * 재난 모드에서는 더 촘촘히 보인다.
 */
private const val SAFETY_CELL_DP = 72.0
private const val SAFETY_CELL_DP_CALM = 96.0
/** 지도에 늘 올리는 곳은 화면 근처만 읽는다. 지도를 많이 축소해도 이 반경 밖은 올리지 않는다. */
private const val SAFETY_MAX_KM = 40.0
/** 지도를 옮기는 동안, 읽어 둔 핀의 범위를 벗어나려 하는지 살피는 간격. */
private const val SAFETY_CHECK_MS = 120L
/** 범례를 고른 채 지도를 옮겼을 때, 지도가 멈추고 이만큼 지나면 다시 찾는다(지도 파일을 읽는 일이라 움직이는 동안은 하지 않는다). */
private const val RESEARCH_IDLE_MS = 350L
/** 범례 검색 결과 수와, 위치 팩에서 찾는 최대 반경. */
private const val SEARCH_LIMIT = 60
private const val PACK_SEARCH_KM = 50.0

/**
 * 위치 팩(공공 데이터)에서 지도에 늘 올리는 범례와, 평소에 보이기 시작하는 배율(이 화면의 배율 단위).
 * 지도 그림의 생존 우선순위 단계(MapExtras.SURVIVAL_TIERS)와 맞춰 대피소를 먼저, AED 를 그다음에 보인다. 재난 모드에서는 배율과 상관없이 모두 보인다.
 */
private val SAFETY_LAYERS = listOf(LegendItem.EVAC to 11, LegendItem.AED to 12)

/**
 * 지도에 늘 올려 둘 대피소·AED 핀을 [center] 에서 [radius] 미터 안에서 읽는다. 좌표만 먼저 훑어 화면 칸마다 한 곳씩 솎고,
 * 남은 곳의 이름과 설명만 읽는다. 지금 배율([zoom], MapLibre 정수 배율)의 한 단계 아래부터 한 단계 위까지 보일 곳을 담아 두어,
 * 확대·축소하면 다시 읽기를 기다리지 않고 바로 보인다. 팩을 읽지 못하면 예외를 던진다.
 */
private suspend fun loadSafetyPins(
    places: PlacePackManager, kinds: List<Pair<LegendItem, Int>>, center: LatLong, radius: Double, zoom: Int, disaster: Boolean,
): List<SafetyPin> = withContext(Dispatchers.Default) {
    val cell = if (disaster) SAFETY_CELL_DP else SAFETY_CELL_DP_CALM
    kinds.flatMap { (item, screenZoom) ->
        // 이 화면의 배율은 MapLibre 배율보다 1 크다. 재난 모드에서는 배율과 상관없이 보인다.
        val from = if (disaster) 0 else screenZoom - 1
        val kind = PlaceLegend.kindOf(item)
        // 한 단계 더 확대하면 보일 종류까지만 미리 읽는다.
        if (kind == null || zoom + 1 < from) return@flatMap emptyList()
        var zooms = IntArray(0)
        val spots = places.spotsPicked(center.latitude, center.longitude, kind, radius / 1000.0) { refs ->
            val all = SafetyPins.minZooms(
                DoubleArray(refs.size) { refs[it].lat }, DoubleArray(refs.size) { refs[it].lon }, center, radius, cell, zoom, from,
            )
            val kept = refs.indices.filter { all[it] != PinThin.NEVER }
            zooms = IntArray(kept.size) { all[kept[it]] }
            kept.map { refs[it] }
        }
        // 고른 자리 가운데 내용을 읽지 못한 곳이 있으면 자리와 배율이 어긋난다. 그 종류는 올리지 않는다.
        if (spots.size != zooms.size) emptyList() else spots.mapIndexed { i, spot -> SafetyPin(PlaceLegend.hitOf(item, spot), zooms[i]) }
    }
}

/** 지도 위 빠른 찾기 칩. 생존 상황에서 먼저 찾는 순서로 둔다. */
private val QUICK_SEARCH = listOf(
    LegendItem.EVAC, LegendItem.HOSPITAL, LegendItem.PHARMACY, LegendItem.AED, LegendItem.WATER,
    LegendItem.FUEL, LegendItem.MART, LegendItem.TOILET, LegendItem.FOOD, LegendItem.SHELTER,
)

/** 지도 탭을 떠날 때 보던 중심과 배율. 프로세스가 살아 있는 동안만 기억한다. */
private object LastMapView {
    var center: LatLong? = null
    var zoom: Int = 15
}

/** 그리던 동선의 점을 위도, 경도 순서의 한 줄 목록으로 저장한다. */
private val RoutePointsSaver = listSaver<SnapshotStateList<LatLong>, Double>(
    save = { pts -> pts.flatMap { listOf(it.latitude, it.longitude) } },
    restore = { v -> mutableStateListOf<LatLong>().apply { v.chunked(2).forEach { add(LatLong(it[0], it[1])) } } },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen(
    onOpenSettings: () -> Unit,
    onOpenCompass: () -> Unit = {},
    startTerrain: Boolean = false,
    onTerrainCoordinates: (DoubleArray) -> Unit,
    onTerrainExit: (() -> Unit)? = null,
    terrainOrigin: LatLong? = null,
    terrainTarget: LatLong? = null,
    terrainThreshold: Double = 30.0,
    onTerrainSeedConsumed: () -> Unit = {},
    teamRoomId: String? = null,
    journeyBack: (() -> Unit)? = null,
) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    var terrain by rememberSaveable(stateSaver = TerrainSelection.Saver) { mutableStateOf(TerrainSelection(active = startTerrain)) }
    val nav = LocalNav.current
    val res = LocalResources.current
    val gate = rememberLocGate()
    val granted by gate.granted
    TrackLocation("map", 2_000L, enabled = granted)

    val lastFix by app.location.fix.collectAsStateWithLifecycle()
    // 앱에서 GPS 를 껐거나 기기 위치 설정이 꺼져 있으면 위치가 오지 않는다. 그때 "찾는 중"이라고 하지 않는다.
    val gpsWanted by app.location.enabled.collectAsStateWithLifecycle()
    val providerOn = rememberGpsProviderOn()
    val gpsOff = granted && (!gpsWanted || !providerOn)
    val clock = rememberNow(5_000L)
    val fix = remember(clock, lastFix, granted, gpsOff) {
        lastFix?.takeIf { com.magicconch.survival.map.canNavigate(granted, !gpsOff, it.ageMs()) }
    }
    val directions = rememberDirections(fix)
    var routeSearch by remember { mutableStateOf<RouteEndpoint?>(null) }
    var routeMapPick by remember { mutableStateOf<RouteEndpoint?>(null) }
    fun canOpenMapCard() = !directions.active || directions.navigating
    val installed by app.maps.installed.collectAsStateWithLifecycle()
    val waypoints by app.waypoints.items.collectAsStateWithLifecycle()
    val track by app.tracks.points.collectAsStateWithLifecycle()
    val recording by app.tracks.recording.collectAsStateWithLifecycle()

    var renaming by remember { mutableStateOf<String?>(null) }
    // 나침반에서 "지도에서 고르기"로 왔는지. 이 동안 위에 안내 줄을 띄운다.
    val compassPicking by com.magicconch.survival.tools.CompassTargets.picking.collectAsStateWithLifecycle()
    // 고르지 않고 지도를 떠나면 안내 줄을 거둔다.
    DisposableEffect(Unit) { onDispose { com.magicconch.survival.tools.CompassTargets.picking.value = false } }
    fun aimCompass(lat: Double, lon: Double, name: String) {
        com.magicconch.survival.tools.CompassTargets.set(app.prefs, com.magicconch.survival.tools.CoordTarget(lat, lon, name))
        com.magicconch.survival.tools.CompassTargets.justPicked = true
        com.magicconch.survival.tools.CompassTargets.picking.value = false
        ctx.tick()
        onOpenCompass()
    }
    // 다른 탭에 다녀와도 그리던 동선을 이어 가도록 저장 가능한 상태로 둔다.
    var routeMode by rememberSaveable { mutableStateOf(false) }
    val routePts = rememberSaveable(saver = RoutePointsSaver) { mutableStateListOf<LatLong>() }
    var showRouteSave by remember { mutableStateOf(false) }
    var showShare by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<Target>(Target.None) }
    var follow by remember { mutableStateOf(false) }
    var showList by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    var listTab by remember { mutableIntStateOf(0) }
    var routeTick by remember { mutableIntStateOf(0) }
    var delWp by remember { mutableStateOf<String?>(null) }
    var delRoute by remember { mutableStateOf<java.io.File?>(null) }
    var renRoute by remember { mutableStateOf<java.io.File?>(null) }
    /** 기록을 막 멈춘 경로. 이름을 붙여 저장하도록 묻는다. */
    var nameTrack by remember { mutableStateOf<java.io.File?>(null) }
    var confirmClearDrawings by remember { mutableStateOf(false) }
    var centered by remember { mutableStateOf(false) }
    val strokes by app.drawings.items.collectAsStateWithLifecycle()
    var drawMode by remember { mutableStateOf(false) }
    // 도크의 그리기 버튼을 누르면 위로 경로·펜 고르기가 열린다.
    var drawPick by remember { mutableStateOf(false) }
    var renDrawing by remember { mutableStateOf<String?>(null) }
    var drawColor by remember { mutableStateOf(DRAW_COLORS[0]) }
    var drawWidth by remember { mutableStateOf(6f) }
    // 길게 눌러 고른 자리(저장 전), 눌러서 고른 그림·화면의 경로.
    var pending by remember { mutableStateOf<LatLong?>(null) }
    var namingPending by remember { mutableStateOf<LatLong?>(null) }
    var selDrawing by remember { mutableStateOf<String?>(null) }
    var trackSel by remember { mutableStateOf(false) }
    var delDrawing by remember { mutableStateOf<String?>(null) }
    val defaultWpName = stringResource(R.string.mp_wp_default)
    // 지도 표시: 회전 방식, 글자 크기, 어두운 지도, 음영기복(고도 파일)
    var display by remember { mutableStateOf(MapDisplay.load(app.prefs)) }

    // 지도 레이어: 지도 그림 속 생활 시설(주유소·식당·마트)과 비콘으로 받은 사람들의 위치를 켜고 끈다.
    var hidden by remember { mutableStateOf(app.prefs.mapHidden) }
    var showLayers by remember { mutableStateOf(false) }
    var beaconSel by remember { mutableStateOf<Int?>(null) }
    val beacons by app.beacon.sightings.collectAsStateWithLifecycle()

    // 범례·장소 검색: 지도 중심 근처의 범례(주유소·약국 …)나 이름을 설치된 지도에서 찾는다.
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<PoiHit>>(emptyList()) }
    var searchBusy by remember { mutableStateOf(false) }
    var searchMsg by remember { mutableStateOf<String?>(null) }
    var searchHead by remember { mutableStateOf<String?>(null) }
    var searchItem by remember { mutableStateOf<LegendItem?>(null) }
    var searchName by remember { mutableStateOf<String?>(null) }
    var searchShelter by remember { mutableStateOf<ShelterType?>(null) }
    // 마지막으로 찾은 자리. 지도를 옮기거나 확대·축소해서 이 자리를 벗어나면 같은 범례를 다시 찾는다.
    var searchedCenter by remember { mutableStateOf<LatLong?>(null) }
    var searchedZoom by remember { mutableStateOf(0) }
    // 지도가 움직였다는 알림. 화면을 움직이는 동안 매 프레임 오므로 상태로 두지 않는다(상태로 두면 프레임마다 이 화면 전체를 다시 짠다).
    // 받는 쪽이 바쁘면 마지막 알림 하나만 남는다.
    val cameraMoves = remember { MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val legendLabels = remember { LegendItem.entries.associateWith { res.getString(it.labelRes) } }
    BeaconListenWhileVisible()
    val runBeaconPerm = rememberBeaconPermissionRunner()

    val gpxPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val r = GpxIO.import(app, uri)
            ctx.toast(if (r == null) res.getString(R.string.toast_gpx_fail) else if (r.empty) res.getString(R.string.toast_gpx_empty) else res.getString(R.string.toast_gpx_ok, r.describe(ctx)))
            routeTick++ // 가져온 경로가 목록에 바로 보이게 한다. 실행 시점이 아니라 파일을 읽은 뒤에 올려야 한다.
        }
    }
    fun shareMapData() {
        val f = GpxIO.export(ctx, waypoints, track, strokes)
        if (f == null) ctx.toast(res.getString(R.string.mp_share_none)) else shareToQuickShare(ctx, f)
    }

    // 지도를 길게 누르면 그 자리에 임시 핀을 꽂고 정보 카드를 연다. 저장은 카드의 저장 버튼을 눌러야 한다.
    fun pickAt(ll: LatLong) {
        target = Target.None; beaconSel = null; selDrawing = null; trackSel = false
        pending = ll
        follow = false
        runCatching {
            ctx.getSystemService(android.os.Vibrator::class.java)
                ?.vibrate(android.os.VibrationEffect.createOneShot(40, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }
    // 고른 자리를 저장한다. 이름은 저장 버튼을 누를 때 묻는다(종류는 나중에 바꿀 수 있다).
    fun savePending(ll: LatLong, name: String) {
        val w = app.waypoints.add(name, ll.latitude, ll.longitude, 0.0, "기본")
        pending = null
        target = Target.Wp(w.id)
        ctx.tick()
        ctx.toast(res.getString(R.string.mp_saved_here))
    }

    val controller = remember {
        MapController(ctx, app.power.isActive).also { c ->
            c.setLook(AppLook.black, mapMono())
            // 동선을 그리는 동안 길게 누르면 지점이 저장되고 목표까지 바뀌므로 무시한다.
            c.onLongPress = { ll -> if (!terrain.active && !routeMode && !drawMode && canOpenMapCard()) pickAt(ll) }
            // 동선·그리기 중에는 정보 카드를 열지 않는다(아래 패널이 차지하고 있다).
            c.onTapWaypoint = { id -> if (!routeMode && !drawMode && canOpenMapCard()) target = Target.Wp(id) }
            c.onTapDrawing = { id ->
                if (!routeMode && !drawMode && canOpenMapCard()) { target = Target.None; beaconSel = null; pending = null; trackSel = false; selDrawing = id; follow = false }
            }
            c.onTapTrack = {
                if (!routeMode && !drawMode && canOpenMapCard()) { target = Target.None; beaconSel = null; pending = null; selDrawing = null; trackSel = true; follow = false }
            }
            // 그리기 펜으로 한 획을 마치면 그때의 색·굵기로 저장한다.
            c.onStrokeDone = { pts -> app.drawings.add(drawColor.toArgb(), drawWidth, pts.map { GeoPt(it.latitude, it.longitude) }) }
            // 손으로 지도를 옮기면 내 위치 따라가기를 푼다. 안 그러면 다음 GPS 갱신 때 화면이 되돌아간다.
            c.onUserPan = { follow = false }
            c.demDir = app.maps.hills.dir
            c.setDisplay(display)
            // 지도를 올리기 전에 숨긴 범례를 알려야 첫 타일을 두 번 그리지 않고, 남겨 둔 타일도 그대로 쓴다.
            c.setHiddenPoi(hiddenLegend(hidden))
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            // 설정 화면에서 고도 파일을 받을 위치로 쓰도록 마지막으로 보던 중심을 남긴다.
            runCatching { controller.currentCenter().let { app.prefs.mapLastCenter = "${it.latitude},${it.longitude}" } }
            // 다른 탭에 다녀왔을 때 보던 자리와 배율 그대로 돌아오게 한다.
            runCatching { LastMapView.center = controller.currentCenter(); LastMapView.zoom = controller.currentZoom() }
            controller.destroy()
        }
    }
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
    LaunchedEffect(display) { controller.setDisplay(display) }
    // 화면 모드(완전 검정·단색)가 바뀌면 지도 색도 맞춰 다시 칠한다.
    LaunchedEffect(AppLook.black, AppLook.red, AppLook.green) { controller.setLook(AppLook.black, mapMono()) }
    // 내 방향이 위 모드에서만 방위 센서를 켠다. 그리기·동선 찍기 중에는 지도를 북쪽 위로 고정한다.
    // 방위는 1초에 여러 번 바뀌므로 화면 전체를 다시 그리지 않도록 화면에서 읽지 않고 흘려보낸다.
    val heading = rememberDeviceHeading(display.rotation == MapDisplay.HEADING && !drawMode && !routeMode)
    LaunchedEffect(heading, drawMode, routeMode) {
        if (!drawMode && !routeMode) snapshotFlow { heading.value }.collect { controller.setHeading(it) }
    }
    LaunchedEffect(drawMode, routeMode) {
        controller.setTiltAllowed(!drawMode && !routeMode)
        if (drawMode || routeMode) { controller.resetNorth(); controller.resetTilt() }
    }
    // 손가락으로 돌린 각도는 지도 쪽에서만 알기 때문에 나침반 아이콘이 따라 돌도록 지도가 움직일 때 읽는다(가만히 있을 때는 깨어나지 않는다).
    // 화면에서는 읽지 않고 나침반 아이콘을 그릴 때와 누를 때만 읽어, 지도가 돌 때 화면 전체가 다시 구성되지 않게 한다.
    val mapRotation = produceState(0f, display.rotation) {
        value = controller.rotationDegrees()
        cameraMoves.collect {
            val r = controller.rotationDegrees()
            if (r != value && (kotlin.math.abs(r - value) >= 0.5f || r == 0f)) value = r
        }
    }
    // 지도를 보는 중에 절전이 바뀌면 타일 그리기 설정을 바로 바꾼다.
    val saver by app.power.active.collectAsStateWithLifecycle()
    LaunchedEffect(saver) { controller.applyPowerSaver(saver) }

    // 레이어 시트를 닫은 뒤에 고도 파일 받기가 끝나도 음영기복을 다시 그린다.
    LaunchedEffect(Unit) { app.maps.hillsVersion.drop(1).collect { controller.reloadMaps() } }
    // 낮은 화면(가로)에서는 위아래 버튼 묶음이 겹치지 않도록 세로로 쌓지 않는다.
    val compactHeight = LocalConfiguration.current.screenHeightDp < 540

    // 새 검색이나 지우기가 진행 중인 검색을 이기도록 작업을 들고 있는다.
    var searchJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    // [item] 범례나 [nameQuery] 이름이 든 곳을 지도 중심에서 가까운 순으로 찾아 지도에 올린다.
    // [auto] 는 지도를 옮겨서 다시 찾는 경우다. 보이던 결과를 지우지 않고, 화면도 옮기지 않고, 빈 결과를 토스트로 알리지 않는다.
    fun runSearch(item: LegendItem?, nameQuery: String?, auto: Boolean = false, shelter: ShelterType? = null) {
        searchJob?.cancel()
        searchBusy = false
        focus.clearFocus()
        // 검색 화면이 닫혀 있으면(지도 위 칩) 결과를 알릴 곳이 없으니 토스트로 알린다.
        fun report(msg: String) { searchMsg = msg; if (!searchOpen && !auto) ctx.toast(msg) }
        val packKind = PlaceLegend.kindOf(item)
        // 대피소·AED·급수는 앱에 내장된 데이터로도 찾으므로 지도 파일이 없어도 검색한다.
        if (installed.isEmpty() && packKind == null) { report(res.getString(R.string.lg_need_map)); return }
        if (PlaceLegend.packOnly(item) && app.places.info.value == null) { report(res.getString(R.string.ux3_not_installed) + " · " + res.getString(R.string.pl_data_title)); return }
        val c = controller.currentCenter()
        val lang = res.configuration.locales[0].language
        searchBusy = true; searchMsg = null; searchItem = item; searchName = nameQuery; searchShelter = shelter
        if (!auto) { hits = emptyList(); if (target is Target.Poi) target = Target.None }
        searchedCenter = c; searchedZoom = controller.currentZoom()
        searchHead = shelter?.let { "${it.emoji} ${res.getString(it.labelRes)}" }
            ?: item?.let { "${it.emoji} ${legendLabels.getValue(it)}" } ?: nameQuery
        searchJob = scope.launch {
            // 위치 팩(대피소·AED·급수·병원)은 색인된 공공 데이터라 빠르니 먼저 찾아 바로 보여 준다.
            val packResult = if (packKind == null) null else withContext(Dispatchers.IO) {
                runCatching {
                    app.places.nearestSpots(c.latitude, c.longitude, packKind, SEARCH_LIMIT, PACK_SEARCH_KM) {
                        shelter == null || ShelterType.of(it.note) == shelter
                    }.map { PlaceLegend.hitOf(item, it) }
                }
            }
            val pack = packResult?.getOrNull().orEmpty()
            if (pack.isNotEmpty()) hits = pack
            // 지도 파일은 설치된 전체에서 지도 중심에서 가까운 순으로 찾는다. 팩에서 찾았으면 그보다 먼 곳은 읽지 않는다.
            // AED·급수처럼 지도 파일에 드문 기호는 이 경계가 없으면 지도 전체를 읽느라 한참 걸린다.
            val bound = when {
                pack.isEmpty() -> Double.POSITIVE_INFINITY
                pack.size >= SEARCH_LIMIT -> pack.last().meters
                else -> maxOf(pack.last().meters, PACK_SEARCH_KM * 1000.0)
            }
            var osm: PoiSearch.Result? = null
            var osmFailed = false
            if (installed.isNotEmpty() && !PlaceLegend.packOnly(item)) {
                PoiSearch.updates(installed, c, lang, item, nameQuery, { legendLabels.getValue(it) }, maxMeters = bound)
                    .catch { osmFailed = true }
                    .collect { result ->
                        osm = result
                        val found = PlaceLegend.merge(result.hits, pack)
                        if (found.isNotEmpty()) hits = found
                    }
            }
            searchBusy = false
            val merged = PlaceLegend.merge(osm?.hits.orEmpty(), pack)
            hits = merged
            when {
                merged.isEmpty() && (packResult?.isFailure == true || osmFailed) ->
                    report(res.getString(R.string.lg_failed))
                installed.isNotEmpty() && osm?.covered == false && pack.isEmpty() -> report(res.getString(R.string.lg_not_covered))
                merged.isEmpty() -> report(res.getString(R.string.lg_none_all))
            }
            if (!auto && merged.isNotEmpty() && target !is Target.Poi && !directions.active) {
                // 가까운 5곳이 화면에 들어올 만큼만 확대한다.
                val d = merged[minOf(4, merged.lastIndex)].meters
                val z = when { d < 500 -> 16; d < 1200 -> 15; d < 2500 -> 14; d < 5000 -> 13; else -> 12 }
                controller.moveTo(c, z)
                searchedCenter = controller.currentCenter(); searchedZoom = controller.currentZoom()
                follow = false
            }
        }
    }
    fun submitSearch() {
        val shelter = ShelterType.matching(query) { res.getString(it.labelRes) }
        if (shelter != null) {
            runSearch(LegendItem.EVAC, null, shelter = shelter)
            return
        }
        val m = matchLegend(query) { legendLabels.getValue(it) }
        if (m.isNotEmpty()) runSearch(m.first(), null) else if (query.isNotBlank()) runSearch(null, query.trim())
    }
    fun clearSearch() {
        searchJob?.cancel(); searchBusy = false
        hits = emptyList(); query = ""; searchMsg = null; searchHead = null; searchItem = null; searchName = null; searchShelter = null; searchedCenter = null
        if (target is Target.Poi) target = Target.None
    }
    DisposableEffect(controller) {
        controller.setOnCameraChanged { cameraMoves.tryEmit(Unit) }
        onDispose { controller.setOnCameraChanged(null) }
    }
    // 범례를 고른 채 지도를 옮기거나 확대·축소하면 새로 보이는 곳 기준으로 자동으로 다시 찾는다.
    val researchNow by rememberUpdatedState<(LegendItem?, String?, ShelterType?) -> Unit> { item, name, shelter ->
        runSearch(item, name, auto = true, shelter = shelter)
    }
    LaunchedEffect(Unit) {
        cameraMoves.collectLatest {
            if ((searchItem == null && searchName == null) || searchedCenter == null) return@collectLatest
            delay(RESEARCH_IDLE_MS) // 손가락이 움직이는 동안은 기다렸다가 멈춘 뒤 한 번만 찾는다.
            val item = searchItem
            val name = searchName
            val last = searchedCenter
            if ((item == null && name == null) || last == null) return@collectLatest
            val c = controller.currentCenter()
            val z = controller.currentZoom()
            // 화면 폭의 1/4 정도 옮겼거나 배율이 바뀌었을 때만 다시 찾는다.
            val metersPerPx = 156_543.0 * Math.cos(Math.toRadians(c.latitude)) / (1 shl z)
            val moved = Geo.distance(last.latitude, last.longitude, c.latitude, c.longitude) > 100 * metersPerPx
            if (moved || z != searchedZoom) researchNow(item, name, searchShelter)
        }
    }
    // 탭 레이어가 맨 위에 있으므로, 동선을 그릴 때만 탭을 받아야 지점 마커 탭이 막히지 않는다.
    LaunchedEffect(routeMode) {
        controller.onMapTap = if (routeMode) { ll -> routePts.add(ll) } else null
    }

    DisposableEffect(terrain.active, controller) {
        controller.onTerrainTap = if (terrain.active) { ll ->
            val next = terrain.select(ll.terrainPoint())
            if (next == null) ctx.toast(res.getString(R.string.terrain_tap_b)) else {
                follow = false
                if (terrain.origin == null && controller.currentZoom() < 13) controller.moveTo(ll, 14)
                terrain = next
            }
        } else null
        onDispose { controller.onTerrainTap = null }
    }
    val hillsVersion by app.maps.hillsVersion.collectAsStateWithLifecycle()
    val mapVersion by app.maps.mapVersion.collectAsStateWithLifecycle()
    var terrainResult by remember(terrain.active, terrain.origin, terrain.target, terrain.threshold, hillsVersion, installed, mapVersion) {
        mutableStateOf<TerrainResult?>(null)
    }
    var terrainFailed by remember(terrain.active, terrain.origin, terrain.target, terrain.threshold, hillsVersion, installed, mapVersion) {
        mutableStateOf(false)
    }
    LaunchedEffect(terrain.active, terrain.origin, terrain.target, terrain.threshold, hillsVersion, installed, mapVersion) {
        val a = terrain.origin ?: return@LaunchedEffect
        if (!terrain.active) return@LaunchedEffect
        try {
            terrainResult = analyzeTerrain(app, a, terrain.target, terrain.threshold)
        } catch (_: java.io.IOException) {
            terrainFailed = true
        }
    }
    LaunchedEffect(controller, terrain, terrainResult) {
        controller.updateTerrain(terrain.origin.takeIf { terrain.active }, terrain.target.takeIf { terrain.active },
            terrainResult?.area, terrainResult?.profile, terrain.walking)
    }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { TrackService.start(ctx) }

    LaunchedEffect(installed) {
        controller.setMaps(installed)
        if (!centered) {
            val f = fix
            val lastRoutePt = routePts.lastOrNull()
            val seen = LastMapView.center
            when {
                // 이번 실행에서 지도를 본 적이 있으면 그 자리로 돌아온다.
                seen != null -> controller.moveTo(seen, LastMapView.zoom)
                // 프로세스가 다시 시작돼 기억이 없으면 그리던 동선의 끝, 내 위치, 지도 중심 순으로 잡는다.
                lastRoutePt != null -> controller.moveTo(lastRoutePt, 15)
                f != null -> controller.moveTo(LatLong(f.lat, f.lon), 15)
                else -> controller.moveTo(controller.mapCenter() ?: LatLong(37.5665, 126.9780), 9)
            }
            centered = true
        }
    }
    LaunchedEffect(centered, terrainOrigin, terrainTarget, terrainThreshold) {
        if (!centered || terrainOrigin == null) return@LaunchedEffect
        terrain = TerrainSelection(active = true, origin = terrainOrigin.terrainPoint(), target = terrainTarget?.terrainPoint(),
            threshold = terrainThreshold, picking = if (terrainTarget == null) TerrainPick.TARGET else TerrainPick.DONE)
        follow = false
        controller.moveTo(terrainOrigin, 14)
        if (terrainTarget != null && kotlin.math.abs(terrainOrigin.longitude - terrainTarget.longitude) < 180) {
            val d = Geo.distance(terrainOrigin.latitude, terrainOrigin.longitude, terrainTarget.latitude, terrainTarget.longitude)
            if (d > 2000) controller.fit(listOf(terrainOrigin, terrainTarget))
        }
        onTerrainSeedConsumed()
    }
    LaunchedEffect(fix, follow) {
        controller.updateMe(fix)
        val f = fix
        if (follow && f != null) controller.moveTo(LatLong(f.lat, f.lon))
    }
    val boardRows by app.mesh.boardRecords.collectAsStateWithLifecycle()
    var boardRoom by remember(teamRoomId) { mutableStateOf(teamRoomId ?: app.prefs.getString("situation_map_room")) }
    val rooms by app.mesh.rooms.collectAsStateWithLifecycle()
    val meshStatus by app.mesh.status.collectAsStateWithLifecycle()
    val currentRooms = remember(rooms) { rooms.associate { it.room.id to it.room } }
    val liveReports = remember(currentRooms, boardRows, meshStatus.userPub, clock) {
        boardRows.mapNotNull { row ->
            val lat = row.lat
            val lon = row.lon
            if (row.activeObstruction(clock) && lat != null && lon != null &&
                currentRooms[row.roomId]?.boardMember(row.author, meshStatus.userPub) == true) {
                DetourPoint(LatLong(lat, lon), row, currentRooms.getValue(row.roomId).displayName)
            } else null
        }
    }
    if (journeyBack != null) {
        com.magicconch.survival.journey.JourneyLayer(controller, centered,
            onCenter = { follow = false },
            onPin = { point -> pending = point; follow = false })
    }
    val focusRequest by MapFocus.pending.collectAsStateWithLifecycle()
    LaunchedEffect(centered, focusRequest, terrain.active) {
        val request = focusRequest ?: return@LaunchedEffect
        if (!centered || terrain.active) return@LaunchedEffect
        when (request) {
            is MapFocus.Place -> waypoints.firstOrNull { it.id == request.id }?.let { place ->
                pending = null; selDrawing = null; trackSel = false; beaconSel = null
                target = Target.Wp(place.id)
                controller.moveTo(LatLong(place.lat, place.lon), 16)
                follow = false
            }
            is MapFocus.Track -> if (recording) {
                ctx.toast(res.getString(R.string.ui_busy_recording))
            } else {
                val points = withContext(Dispatchers.IO) {
                    app.tracks.saved().firstOrNull { it.name == request.fileName }?.let { app.tracks.readFileCached(it) }.orEmpty()
                }
                if (points.isNotEmpty()) {
                    pending = null; selDrawing = null; beaconSel = null; target = Target.None
                    app.tracks.setView(points)
                    trackSel = true
                    controller.fit(points.map { LatLong(it.lat, it.lon) })
                    follow = false
                }
            }
            is MapFocus.Report -> boardRows.firstOrNull { it.roomId == request.roomId && it.key == request.key }?.let { row ->
                val lat = row.lat
                val lon = row.lon
                if (lat != null && lon != null && row.expires > System.currentTimeMillis()) {
                    boardRoom = row.roomId
                    app.prefs.putString("situation_map_room", row.roomId)
                    pending = null; selDrawing = null; trackSel = false; beaconSel = null; target = Target.None
                    controller.moveTo(LatLong(lat, lon), 16)
                    follow = false
                }
            }
        }
        MapFocus.pending.compareAndSet(request, null)
    }
    if (teamRoomId != null) {
        TeamLayers(controller, currentRooms[teamRoomId], boardRows, waypoints, clock, centered, hidden) { follow = false }
    } else LaunchedEffect(boardRows, boardRoom, hidden, clock, currentRooms, meshStatus.userPub) {
        val pins = boardRows.filter { it.roomId == boardRoom && it.lat != null && it.expires > clock &&
            (it.category != SituationRecord.OBSTRUCTION || it.activeObstruction(clock)) &&
            currentRooms[it.roomId]?.boardMember(it.author, meshStatus.userPub) == true }
        controller.updateSituation(if (MapLayerKey.WAYPOINT in hidden) emptyList() else pins)
    }
    if (teamRoomId == null) LaunchedEffect(waypoints, hidden) {
        controller.updateWaypoints(if (MapLayerKey.WAYPOINT in hidden) emptyList() else waypoints)
    }
    LaunchedEffect(hidden) { controller.setHiddenPoi(hiddenLegend(hidden)) }
    LaunchedEffect(beacons, hidden, clock) {
        controller.updateBeacons(if (MapLayerKey.BEACON in hidden) emptyList() else beacons, clock)
    }
    LaunchedEffect(Unit) { controller.onTapBeacon = { id -> if (!routeMode && !drawMode && canOpenMapCard()) beaconSel = id } }
    // 위치 팩을 받았으면 찾지 않아도 화면 근처의 대피소와 AED 를 올린다(지도 파일에는 AED 가 없다). 직접 검색한 결과가 있으면 그쪽이 우선이다.
    // 평소에는 배율에 따라 대피소부터 차례로 보이고, 범례에서 끈 종류는 올리지 않는다. 재난 모드에서는 배율과 상관없이 더 촘촘히 보인다.
    val disasterOn by app.disasterMode.active.collectAsStateWithLifecycle()
    val placePack by app.places.info.collectAsStateWithLifecycle()
    val safetyKinds = SAFETY_LAYERS.filter { it.first.name !in hidden }
    val safetyOn = hits.isEmpty()
    // 화면보다 넓은 범위의 핀을 한 번에 읽어 지도에 올려 둔다. 그 안에서 옮기거나 확대·축소할 때는 다시 찾지 않고 지도가 바로 그린다.
    // 읽어 둔 범위의 가장자리로 다가가거나 배율 단계가 바뀔 때만 다시 읽는다(화면에 빈 곳이 보이기 전에 미리).
    LaunchedEffect(disasterOn, placePack, safetyKinds, safetyOn) {
        if (placePack == null || !safetyOn || safetyKinds.isEmpty()) { controller.updateSafety(emptyList()); return@LaunchedEffect }
        var area: SafetyPins.Area? = null
        suspend fun refresh() {
            val c = controller.currentCenter()
            val zoom = controller.styleZoom()
            if (!SafetyPins.stale(area, c, zoom)) return
            val level = SafetyPins.zoomLevel(zoom)
            val radius = SafetyPins.loadRadius(controller.viewRadiusMeters(), zoom, SAFETY_MAX_KM * 1000.0)
            // 읽지 못하면 올려 둔 핀을 그대로 두고, 지도가 다시 움직일 때 또 읽어 본다.
            val pins = try {
                loadSafetyPins(app.places, safetyKinds, c, radius, level, disasterOn)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return
            }
            area = SafetyPins.Area(c, radius, level)
            controller.updateSafety(pins)
        }
        refresh()
        cameraMoves.collect { refresh(); delay(SAFETY_CHECK_MS) }
    }
    val tgtPoi = (target as? Target.Poi)?.hit
    // 검색 결과가 없는데 고른 곳이 있으면 늘 올려 둔 핀을 누른 것이다. 고른 표시(▶)가 붙게 그 한 곳을 검색 결과 자리에 올린다.
    val shownHits = hits.ifEmpty { listOfNotNull(tgtPoi) }
    LaunchedEffect(shownHits) {
        controller.onTapPoi = { i -> if (canOpenMapCard()) shownHits.getOrNull(i)?.let { target = Target.Poi(it); follow = false } }
    }
    LaunchedEffect(Unit) {
        controller.onTapSafety = { hit ->
            // 핀에 든 거리는 읽을 때의 지도 중심에서 잰 값이라, 누른 때의 중심에서 다시 잰다.
            if (canOpenMapCard()) {
                val c = controller.currentCenter()
                target = Target.Poi(hit.copy(meters = Geo.distance(c.latitude, c.longitude, hit.lat, hit.lon)))
                follow = false
            }
        }
    }
    LaunchedEffect(shownHits, tgtPoi) { controller.updateSearch(shownHits, tgtPoi?.let { t -> shownHits.indexOfFirst { it === t }.takeIf { it >= 0 } }) }
    LaunchedEffect(track, hidden) { controller.updateTrack(if (MapLayerKey.TRACK in hidden) emptyList() else track) }
    LaunchedEffect(strokes, hidden) { controller.updateDrawings(if (MapLayerKey.DRAWING in hidden) emptyList() else strokes) }
    // 그리기 중에는 지도가 직접 한 손가락 터치를 선으로 받는다. 두 손가락은 지도 이동·확대다.
    LaunchedEffect(drawMode, drawColor, drawWidth) { controller.setDrawPen(if (drawMode) drawColor.toArgb() else null, drawWidth) }
    val pendingLabel = stringResource(R.string.mp_pending_title)
    LaunchedEffect(pending) { controller.updatePending(pending, pendingLabel) }
    // 다른 것을 고르면(장소·비콘) 길게 눌러 고른 자리와 고른 선은 닫는다.
    LaunchedEffect(target, beaconSel) { if (target != Target.None || beaconSel != null) { pending = null; selDrawing = null; trackSel = false } }
    val selStroke = selDrawing?.let { id -> strokes.firstOrNull { it.id == id } }?.takeIf { MapLayerKey.DRAWING !in hidden }
    val selTrack = trackSel && track.size >= 2 && MapLayerKey.TRACK !in hidden
    // 화면의 경로가 저장한 경로 파일이면 그 이름·날짜를 보여 주고 지울 수 있게 한다.
    val trackFile by produceState<java.io.File?>(null, selTrack, track, routeTick, recording) {
        value = if (!selTrack || recording) null else withContext(Dispatchers.IO) {
            runCatching { app.tracks.saved().firstOrNull { viewShowsFile(track, app.tracks.readFile(it)) } }.getOrNull()
        }
    }
    val draft = routePts.toList()
    LaunchedEffect(draft) { controller.updateDraft(draft) }

    val tgtWp = (target as? Target.Wp)?.let { t -> waypoints.firstOrNull { it.id == t.id } }
    LaunchedEffect(fix, tgtWp, tgtPoi) {
        val to = when {
            tgtWp != null -> LatLong(tgtWp.lat, tgtWp.lon)
            tgtPoi != null -> LatLong(tgtPoi.lat, tgtPoi.lon)
            else -> null
        }
        controller.updateTargetLine(fix, to)
    }
    val dirRoute = directions.route
    val planning = directions.active && !directions.navigating
    val density = androidx.compose.ui.platform.LocalDensity.current
    val layoutDirection = androidx.compose.ui.platform.LocalLayoutDirection.current
    // 아래 상태 알약(좌표 등)의 높이와, 위 검색줄·칩이 끝나는 곳과 아래 겹침 영역이 끝나는 곳(화면 기준 px).
    var bottomPillPx by remember { mutableIntStateOf(0) }
    var topChromeEnd by remember { mutableIntStateOf(0) }
    var plannerHeaderPx by remember { mutableIntStateOf(0) }
    var plannerWidthPx by remember { mutableIntStateOf(0) }
    var bottomAreaEnd by remember { mutableIntStateOf(0) }
    // 오른쪽 위 레이어 버튼이 끝나는 곳, 아래 상태 줄이 끝나는 곳(화면 기준 px)과 확대·내 위치 버튼 묶음의 높이.
    var layerEnd by remember { mutableIntStateOf(0) }
    var pillRowBottom by remember { mutableIntStateOf(0) }
    var zoomColPx by remember { mutableIntStateOf(0) }
    // 위의 검색줄·분류 칩과 아래의 길찾기 카드에 가리지 않게 경로를 맞춘다.
    fun fitRoute(points: List<LatLong>) {
        // 카드가 한쪽에만 있으면(넓은 화면) 카드 위가 아니라 옆으로 비켜 맞추는 편이 지도를 더 넓게 쓴다.
        val w = controller.mapView.width; val h = controller.mapView.height
        val pw = if (planning) maxOf(directions.panelWidthPx, plannerWidthPx) else directions.panelWidthPx
        val ph = directions.panelPx
        val sideBySide = planning && w > h && pw < w * 0.6f
        val beside = sideBySide || w > 0 && h > 0 && pw.toFloat() / w < ph.toFloat() / h
        val rtl = layoutDirection == LayoutDirection.Rtl
        // 카드가 아래를 다 덮으면 그 위의 좌표 알약도 지도를 가린다. 낮은 화면에서는 알약 줄이 숨는다.
        val pills = if (compactHeight) 0 else bottomPillPx + with(density) { 8.dp.roundToPx() }
        val top = if (planning && !beside) plannerHeaderPx else 0
        controller.fit(points, topPx = top, bottomPx = if (beside) 0 else ph + pills,
            leftPx = if (beside && !rtl) pw else 0, rightPx = if (beside && rtl) pw else 0)
        follow = false
    }
    val landscape = LocalConfiguration.current.screenWidthDp > LocalConfiguration.current.screenHeightDp
    LaunchedEffect(dirRoute, planning, landscape) {
        // 새로 찾은 경로는 한눈에 보이게 맞춘다. 벗어나 다시 찾은 경로는 보던 화면을 그대로 둔다.
        if (dirRoute != null && (planning || directions.fitNext)) {
            // 길을 빨리 찾으면 카드가 아직 자리를 잡기 전이다. 카드 크기를 알고 나서 맞춰야 카드 밑으로 들어가지 않는다.
            withFrameNanos { }
            withTimeoutOrNull(500) { snapshotFlow { directions.panelPx }.first { it > 0 } }
            directions.fitNext = false
            fitRoute(dirRoute.points)
        }
    }
    // 지나온 길은 지우고 남은 길만 그린다.
    val passed = directions.progress?.index ?: 0
    val reportsAlongRoute by produceState(emptyList<DetourPoint>(), dirRoute, liveReports, passed) {
        val path = dirRoute?.points
        value = if (path == null || liveReports.isEmpty()) emptyList() else withContext(Dispatchers.Default) {
            liveReports.filter { routeEntersAvoidance(path, it.at, passed) }
        }
    }
    var showDetourReports by remember { mutableStateOf(false) }
    var checkDetour by remember { mutableStateOf<Pair<DetourPoint, com.magicconch.survival.location.Fix>?>(null) }
    fun openDetour(point: DetourPoint) {
        val here = fix ?: return
        if (!directions.navigating || directions.route == null || directions.rerouting || directions.arrived) return
        directions.comparingDetour = true
        checkDetour = point to here
    }
    if (showDetourReports && directions.navigating) {
        DetourReportsDialog(reportsAlongRoute, onSelect = {
            showDetourReports = false
            openDetour(it)
        }, onDismiss = { showDetourReports = false })
    }
    checkDetour?.takeIf { directions.navigating }?.let { (point, start) ->
        val report = point.report
        DetourPreviewDialog(
            directions, point, start, fix,
            reportStillAvailable = report == null || liveReports.any { it.report?.digest == report.digest },
            onDismiss = { checkDetour = null; directions.comparingDetour = false },
        )
    }
    val routeEnd = directions.goal?.first
    val routeStart = if (planning) directions.origin?.first ?: dirRoute?.points?.firstOrNull() else null
    LaunchedEffect(dirRoute, passed, directions.navigating, routeStart, routeEnd) {
        val pts = dirRoute?.points ?: emptyList()
        controller.updateRoute(if (passed in 1 until pts.lastIndex) pts.subList(passed, pts.size) else pts)
        // 앞으로 돌 자리와 도착점을 경로 위에 찍는다.
        val turns = if (directions.navigating) dirRoute?.steps.orEmpty().filter { it.index > passed && it.turn != Turn.STRAIGHT && it.turn != Turn.ARRIVE }.map { it.at } else emptyList()
        controller.updateRouteMarks(turns, routeEnd, routeStart)
    }
    fun openDirections(to: LatLong? = null, label: String = "") {
        pending = null; target = Target.None; selDrawing = null; trackSel = false; beaconSel = null
        drawPick = false; follow = false
        directions.open(to?.let { it to label.ifBlank { res.getString(R.string.mp_pending_title) } })
        if (to == null) routeSearch = RouteEndpoint.TO
    }
    fun endGuidance() {
        showDetourReports = false; checkDetour = null
        directions.endGuidance()
        follow = false
    }

    fun toggleRecord() {
        if (recording) {
            val f = app.tracks.activeFile()?.takeIf { track.size >= 2 }
            TrackService.stop(ctx)
            nameTrack = f
            return
        }
        if (!granted) { gate.request(); return }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) else TrackService.start(ctx)
    }
    fun closeTerrain() {
        terrain = TerrainSelection()
        onTerrainExit?.invoke()
    }
    fun clearPicks() { pending = null; selDrawing = null; trackSel = false }
    fun startDraw() { drawPick = false; drawMode = true; clearPicks(); target = Target.None; follow = false; routeMode = false }
    fun startRoute() { drawPick = false; routeMode = true; drawMode = false; clearPicks(); target = Target.None; follow = false }
    fun saveCurrent() {
        val ff = fix
        if (ff == null) ctx.toast(res.getString(R.string.mp_locating)) else {
            val w = app.waypoints.add(res.getString(R.string.mp_wp_default_n, waypoints.size + 1), ff.lat, ff.lon, ff.alt, "기본")
            target = Target.Wp(w.id)
            ctx.tick()
            ctx.toast(res.getString(R.string.mp_saved_current))
        }
    }
    fun openList(tab: Int) { drawPick = false; listTab = tab; showList = true }

    // 찍어 둔 점은 저장 전까지 되살릴 수 없으므로 버리기 전에 묻는다.
    var routeDiscard by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun leaveRouteMode() {
        val leave = { routeMode = false; routePts.clear() }
        if (routePts.isEmpty()) leave() else routeDiscard = leave
    }
    routeDiscard?.let { discard ->
        AlertDialog(
            onDismissRequest = { routeDiscard = null },
            title = { Text(stringResource(R.string.ui_route_discard)) },
            confirmButton = { TextButton(onClick = { discard(); routeDiscard = null }) { Text(stringResource(R.string.common_delete)) } },
            dismissButton = { TextButton(onClick = { routeDiscard = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }

    val selBeacon = beaconSel?.let { id -> beacons.firstOrNull { it.id == id } }
    // 뒤로 가기는 앱을 떠나기 전에 지도 위에 열린 것부터 닫는다.
    BackHandler(enabled = terrain.active || drawPick || drawMode || routeMode || directions.active || target != Target.None || selBeacon != null || pending != null || selStroke != null || selTrack || hits.isNotEmpty()) {
        when {
            terrain.active -> closeTerrain()
            drawPick -> drawPick = false
            drawMode -> drawMode = false
            routeMode -> leaveRouteMode()
            routeMapPick != null -> routeMapPick = null
            pending != null -> pending = null
            selStroke != null -> selDrawing = null
            selTrack -> trackSel = false
            selBeacon != null -> beaconSel = null
            target != Target.None -> target = Target.None
            directions.navigating -> endGuidance()
            directions.active -> directions.stop()
            else -> clearSearch()
        }
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { controller.mapView }, modifier = Modifier.fillMaxSize())
        routeMapPick?.let { endpoint ->
            Box(Modifier.align(Alignment.TopCenter).padding(10.dp)) {
                MapStatusPill { Text(stringResource(endpoint.labelRes), fontWeight = FontWeight.SemiBold) }
            }
            Icon(Icons.Default.Add, null, Modifier.align(Alignment.Center).size(32.dp), tint = MaterialTheme.colorScheme.primary)
        }

        // 위: 찾기 · 빠른 찾기 · 레이어 · 나침반. 그리기 중에는 지도에 집중하도록 숨긴다.
        if (planning && routeMapPick == null) DirectionsPlannerBar(
            directions,
            canSwap = directions.origin != null || fix != null,
            onEdit = { routeSearch = it },
            onSwap = { directions.swapEndpoints(fix?.let { LatLong(it.lat, it.lon) to res.getString(R.string.mp_my_location) }) },
            onClose = { directions.stop() },
            modifier = Modifier.align(Alignment.TopStart).onSizeChanged { plannerHeaderPx = it.height; plannerWidthPx = it.width }.padding(10.dp)
                .onGloballyPositioned { topChromeEnd = it.boundsInRoot().bottom.toInt() },
        )
        if (!directions.active && !terrain.active && !drawMode && !routeMode) Column(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(top = 10.dp)
            .onGloballyPositioned { topChromeEnd = it.boundsInRoot().bottom.toInt() }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val pillText = when {
                searchBusy -> searchHead
                hits.isNotEmpty() -> res.getString(R.string.lg_found, searchHead.orEmpty(), hits.size)
                query.isNotBlank() -> query
                else -> null
            }
            val layerButtons: @Composable () -> Unit = {
                MapRoundButton(Icons.Default.Layers, stringResource(R.string.ui_layers), { showLayers = true })
                // 북쪽을 가리키는 화살표. 손으로 돌린 지도는 한 번 누르면 북쪽으로 되돌리고, 아니면 회전 방식을 차례로 바꾼다.
                MapRoundButton(
                    Icons.Default.Navigation, stringResource(R.string.md_compass),
                    onClick = {
                        // 두 손가락으로 기울인 지도는 먼저 위에서 보는 2D 로 되돌린다(입체 건물 설정이 꺼져 있을 때).
                        if (!display.buildings3d && controller.isTilted()) controller.resetTilt(animate = true)
                        else if (display.rotation == MapDisplay.FREE && kotlin.math.abs(mapRotation.value) > 1f) controller.resetNorth()
                        else {
                            val next = MapDisplay.nextRotation(display.rotation)
                            display = display.copy(rotation = next); display.save(app.prefs)
                            ctx.toast(res.getString(when (next) {
                                MapDisplay.FREE -> R.string.md_rot_free
                                MapDisplay.HEADING -> R.string.md_rot_heading
                                else -> R.string.md_rot_north
                            }))
                        }
                    },
                    active = display.rotation == MapDisplay.HEADING,
                    rotation = { mapRotation.value },
                )
            }
            Row(Modifier.padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                MapSearchPill(pillText, onOpen = { searchOpen = true }, onClear = { clearSearch() }, modifier = Modifier.weight(1f))
                MapRoundButton(Icons.Default.Directions, stringResource(R.string.rt_directions), onClick = { openDirections() }, size = 48.dp)
                if (compactHeight) layerButtons()
            }
            if (installed.isEmpty()) {
                // 지도가 없어도 장소 저장·기록은 되므로 가리지 않고 넛지로만 알린다.
                Surface(
                    onClick = onOpenSettings,
                    modifier = Modifier.padding(horizontal = 10.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Download, null, Modifier.size(18.dp))
                        Text("${stringResource(R.string.mp_no_maps_title)} · ${stringResource(R.string.mp_get_maps)}", Modifier.padding(start = 8.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    QUICK_SEARCH.forEach { g ->
                        FilterChip(
                            selected = searchItem == g,
                            onClick = {
                                if (searchItem == g) clearSearch()
                                else { query = legendLabels.getValue(g); runSearch(g, null) }
                            },
                            label = { Text("${g.emoji} ${legendLabels.getValue(g)}", fontSize = 12.sp, maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = MapChrome,
                                labelColor = MaterialTheme.colorScheme.onSurface,
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                            border = null,
                        )
                    }
                }
            }
            if (!compactHeight) Column(Modifier.align(Alignment.End).padding(end = 10.dp).onGloballyPositioned { layerEnd = it.boundsInRoot().bottom.toInt() },
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                layerButtons()
            }
        }

        // 아래: 넛지 · 상태 · 확대/내 위치 · 도크(또는 정보 카드, 그리기 도구)
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().imePadding().padding(10.dp)
            .onGloballyPositioned { bottomAreaEnd = it.boundsInRoot().bottom.toInt() }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (compassPicking && !terrain.active && !drawMode && !routeMode) Surface(
                Modifier.fillMaxWidth(), shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Explore, null, Modifier.size(20.dp))
                    Text(stringResource(R.string.cmp_pick_banner), Modifier.weight(1f).padding(start = 8.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    IconButton(onClick = { com.magicconch.survival.tools.CompassTargets.picking.value = false }) {
                        Icon(Icons.Default.Close, stringResource(R.string.common_cancel))
                    }
                }
            }
            if (!terrain.active && !directions.active) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                when {
                    drawMode -> OnceNudge("map_draw2", stringResource(R.string.ui_hint_draw))
                    routeMode -> OnceNudge("map_route", stringResource(R.string.ui_hint_route))
                    else -> OnceNudge("map_long_press2", stringResource(R.string.ui_hint_long_press), show = installed.isNotEmpty() && waypoints.isEmpty())
                }
            }
            // 낮은 화면에서 정보 카드가 열리면 카드의 동작 버튼이 잘리지 않도록 이 줄을 비켜 준다.
            val cardOpen = !routeMode && !drawMode && (selBeacon != null || target != Target.None || pending != null || selStroke != null || selTrack || directions.active)
            // 길찾기 카드(펼친 안내 목록 포함)가 위의 검색줄·칩까지 올라가 겹치지 않게 높이를 묶는다.
            val dirMaxHeight = if (topChromeEnd > 0 && bottomAreaEnd > topChromeEnd)
                (with(density) { (bottomAreaEnd - topChromeEnd).toDp() } - 18.dp).coerceAtLeast(96.dp) else androidx.compose.ui.unit.Dp.Unspecified
            val dirPanel: @Composable () -> Unit = {
                DirectionsPanel(
                    directions, fix,
                    maxHeight = dirMaxHeight,
                    following = follow,
                    onFollow = {
                        val f = fix
                        if (f == null) ctx.toast(res.getString(R.string.mp_no_fix_yet))
                        else { controller.moveTo(LatLong(f.lat, f.lon), ROUTE_FOLLOW_ZOOM); follow = true }
                    },
                    onFit = { directions.route?.let { fitRoute(it.points) } },
                    onShowStep = { at -> controller.moveTo(at, ROUTE_FOLLOW_ZOOM); follow = false },
                    onGetData = onOpenSettings,
                    onEnd = ::endGuidance,
                    detourCount = reportsAlongRoute.size,
                    reportExpired = directions.reportDigest?.let { digest -> liveReports.none { it.report?.digest == digest } } == true,
                    onReports = { showDetourReports = true },
                )
            }
            // 넓은 화면에서는 길찾기 카드를 좌표 알약 아래, 확대 버튼 옆에 둔다. 다른 카드가 열리면 그 카드가 먼저다.
            val dirBeside = !compactHeight && LocalConfiguration.current.screenWidthDp >= 700 && directions.navigating && !terrain.active && !drawMode && !routeMode &&
                pending == null && selStroke == null && !selTrack && selBeacon == null && target == Target.None
            if (!(compactHeight && (cardOpen || terrain.active))) Row(Modifier.fillMaxWidth().onGloballyPositioned { pillRowBottom = it.boundsInRoot().bottom.toInt() },
                verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f).onSizeChanged { bottomPillPx = it.height }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (recording) MapStatusPill {
                        Text(stringResource(R.string.mp_recording_status, track.size), fontSize = 12.sp, color = Sos, fontWeight = FontWeight.SemiBold)
                        RecordingVerticalLine()
                    }
                    val f = fix
                    when {
                        !granted -> MapStatusPill(onClick = gate.request) {
                            Text("${stringResource(R.string.mp_loc_perm)} · ${stringResource(R.string.mp_allow)}", fontSize = 12.sp, color = Amber, fontWeight = FontWeight.SemiBold)
                        }
                        !gpsWanted -> MapStatusPill(onClick = { app.location.setEnabled(true) }) {
                            Text("${stringResource(R.string.mp_gps_off_app)} · ${stringResource(R.string.mp_turn_on)}", fontSize = 12.sp, color = Amber, fontWeight = FontWeight.SemiBold)
                        }
                        // 기기의 위치 설정은 앱이 바꿀 수 없어 설정 화면을 연다.
                        !providerOn -> MapStatusPill(onClick = { openLocationSettings(ctx) }) {
                            Text("${stringResource(R.string.mp_gps_off_device)} · ${stringResource(R.string.mp_open_settings)}", fontSize = 12.sp, color = Amber, fontWeight = FontWeight.SemiBold)
                        }
                        f == null -> MapStatusPill { Text(stringResource(R.string.mp_gps_searching), fontSize = 12.sp, color = Amber) }
                        else -> {
                            val coord = Geo.formatCoord(f.lat, f.lon, app.prefs.coordDms)
                            MapStatusPill(onClick = { ctx.copyText("coord", coord) }) {
                                Text(coord, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, style = coordTextStyle())
                                Text("±${f.accuracy.toInt()}m · ${f.alt.toInt()}m", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    if (dirBeside) dirPanel()
                }
                // 아래 카드(펼친 안내 목록 등)가 높아 오른쪽 위 레이어 버튼까지 닿으면 겹치지 않게 확대 버튼부터 뺀다.
                // 확대·축소는 두 손가락으로도 된다. 남은 높이는 이 줄의 아래 끝으로 재므로 버튼을 빼도 바뀌지 않아 깜빡이지 않는다.
                val topShown = !directions.active && !terrain.active && !drawMode && !routeMode
                val gap = with(density) { 8.dp.roundToPx() }
                val room = if (!compactHeight && topShown && layerEnd > 0 && pillRowBottom > 0) pillRowBottom - layerEnd - gap else Int.MAX_VALUE
                val showZoom = zoomColPx == 0 || room >= zoomColPx
                val showLocate = room >= with(density) { 52.dp.roundToPx() }
                val zoomAndLocate: @Composable () -> Unit = {
                    if (showZoom) MapZoomControl(onIn = { controller.zoomBy(1) }, onOut = { controller.zoomBy(-1) })
                    if (!drawMode && showLocate) MapRoundButton(
                        if (gpsOff) Icons.Default.LocationDisabled else if (fix == null) Icons.Default.LocationSearching else Icons.Default.MyLocation,
                        stringResource(R.string.mp_my_location),
                        onClick = {
                            val f = fix
                            when {
                                !granted -> gate.request()
                                !gpsWanted -> app.location.setEnabled(true)
                                !providerOn -> openLocationSettings(ctx)
                                f == null -> ctx.toast(res.getString(R.string.mp_no_fix_yet))
                                else -> { controller.moveTo(LatLong(f.lat, f.lon)); follow = !follow }
                            }
                        },
                        size = 52.dp,
                        active = follow,
                    )
                }
                if (compactHeight) Row(Modifier.padding(start = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) { zoomAndLocate() }
                else Column(Modifier.padding(start = 8.dp).onSizeChanged { if (showZoom && showLocate && !drawMode) zoomColPx = it.height },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) { zoomAndLocate() }
            }

            val f = fix
            when {
                routeMapPick != null -> {
                    val endpoint = checkNotNull(routeMapPick)
                    Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp), shadowElevation = 4.dp) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { routeMapPick = null }) { Text(stringResource(R.string.common_cancel)) }
                            Button(onClick = {
                                val at = controller.fromPixel(controller.mapView.width / 2f, controller.mapView.height / 2f)
                                directions.setEndpoint(endpoint, at to Geo.formatCoord(at.latitude, at.longitude, app.prefs.coordDms))
                                routeMapPick = null
                                if (directions.goal == null) routeSearch = RouteEndpoint.TO
                            }) { Text(stringResource(R.string.rt_use_map_point)) }
                        }
                    }
                }
                terrain.active -> TerrainMapPanel(terrain, terrainResult, terrainFailed, onChange = { terrain = it },
                    onClose = ::closeTerrain, onCoordinates = {
                        val a = terrain.origin
                        val b = terrain.target
                        val form = when {
                            a == null -> doubleArrayOf(terrain.threshold)
                            b == null -> doubleArrayOf(terrain.threshold, a.lat, a.lon)
                            else -> doubleArrayOf(terrain.threshold, a.lat, a.lon, b.lat, b.lon)
                        }
                        onTerrainCoordinates(form)
                    }, onSettings = onOpenSettings)
                drawMode -> Surface(Modifier.fillMaxWidth(), shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp), color = MapChrome, contentColor = MaterialTheme.colorScheme.onSurface) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            DRAW_COLORS.forEach { c ->
                                Box(Modifier.size(if (c == drawColor) 34.dp else 26.dp).background(c, CircleShape)
                                    .border(if (c == drawColor) 3.dp else 1.dp, MapSwatchEdge, CircleShape).clickable { drawColor = c })
                            }
                            IconToggleButton(checked = drawWidth > 8f, onCheckedChange = { drawWidth = if (it) 14f else 6f }) {
                                Icon(Icons.Default.LineWeight, stringResource(R.string.mp_bold), tint = if (drawWidth > 8f) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { app.drawings.undo() }, enabled = strokes.isNotEmpty()) { Icon(Icons.AutoMirrored.Filled.Undo, stringResource(R.string.mp_undo)) }
                            IconButton(onClick = { confirmClearDrawings = true }, enabled = strokes.isNotEmpty()) { Icon(Icons.Default.DeleteOutline, stringResource(R.string.mp_clear_all)) }
                            Spacer(Modifier.weight(1f))
                            Button(onClick = { drawMode = false }) { Text(stringResource(R.string.mp_done)) }
                        }
                    }
                }
                routeMode -> Surface(Modifier.fillMaxWidth(), shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp), color = MapChrome, contentColor = MaterialTheme.colorScheme.onSurface) {
                    val dist = routePts.zipWithNext().sumOf { (a, b) -> Geo.distance(a.latitude, a.longitude, b.latitude, b.longitude) }
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(if (routePts.isEmpty()) stringResource(R.string.mp_route_none) else stringResource(R.string.mp_route_summary, routePts.size, Geo.formatDistance(dist)),
                            fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Amber, modifier = Modifier.padding(horizontal = 4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { routePts.removeLastOrNull() }, enabled = routePts.isNotEmpty()) { Icon(Icons.AutoMirrored.Filled.Undo, stringResource(R.string.mp_undo_point)) }
                            IconButton(onClick = { routeDiscard = { routePts.clear() } }, enabled = routePts.isNotEmpty()) { Icon(Icons.Default.DeleteOutline, stringResource(R.string.mp_clear)) }
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { leaveRouteMode() }) { Text(stringResource(R.string.common_cancel)) }
                            Button(onClick = { showRouteSave = true }, enabled = routePts.size >= 2) { Text(stringResource(R.string.mp_save)) }
                        }
                    }
                }
                pending != null -> {
                    val pp = pending!!
                    MapInfoCard(title = "📍 ${stringResource(R.string.mp_pending_title)}", onClose = { pending = null }) {
                        if (f != null) {
                            val d = Geo.distance(f.lat, f.lon, pp.latitude, pp.longitude)
                            val b = Geo.bearing(f.lat, f.lon, pp.latitude, pp.longitude)
                            Text(stringResource(R.string.mp_dist_dir_deg, Geo.formatDistance(d), Geo.cardinal(b), b.toInt()), fontSize = 15.sp, color = Amber)
                        }
                        val coord = Geo.formatCoord(pp.latitude, pp.longitude, app.prefs.coordDms)
                        Text(coord, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, style = coordTextStyle(),
                            modifier = Modifier.clickable { ctx.copyText("coord", coord) })
                        MapActionRow {
                            MapAction(Icons.Default.Map, stringResource(R.string.mp_view_on_map), { controller.moveTo(pp); follow = false })
                            // 장소 카드의 삭제 자리에 저장을 둔다. 이 버튼을 눌러야만 장소가 생긴다.
                            MapAction(Icons.Default.BookmarkAdd, stringResource(R.string.mp_save), { namingPending = pp })
                            MapAction(Icons.Default.Directions, stringResource(R.string.rt_directions), { openDirections(pp) })
                            MapAction(Icons.Default.Explore, stringResource(R.string.cmp_aim_here), { pending = null; aimCompass(pp.latitude, pp.longitude, "") })
                        }
                        com.magicconch.survival.journey.JourneyAction(pp, coord, journeyBack)
                        Row {
                            if (directions.navigating && directions.route != null && !directions.arrived && !directions.rerouting && fix != null) {
                                TextButton(onClick = {
                                    pending = null
                                    openDetour(DetourPoint(pp))
                                }) { Text(stringResource(R.string.detour_avoid_here)) }
                            }
                            TextButton(onClick = {
                                com.magicconch.survival.tools.SituationBoardPin.pending.value = pp
                                nav("tool/board")
                            }) { Text(stringResource(R.string.detour_report_here)) }
                        }
                    }
                }
                selStroke != null -> MapInfoCard(
                    title = selStroke.name.takeIf { it.isNotBlank() }?.let { "✏️ $it" } ?: stringResource(R.string.mp_drawing_title),
                    onClose = { selDrawing = null },
                    name = selStroke.name,
                    onRename = { app.drawings.rename(selStroke.id, it) },
                ) {
                    val len = selStroke.points.zipWithNext().sumOf { (a, b) -> Geo.distance(a.lat, a.lon, b.lat, b.lon) }
                    val dateLocale = LocalConfiguration.current.locales[0]
                    val drawn = if (selStroke.time > 0L) SimpleDateFormat("M/d HH:mm", dateLocale).format(Date(selStroke.time)) else "—"
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(18.dp).background(Color(selStroke.color), CircleShape).border(1.dp, MapSwatchEdge, CircleShape))
                        Text(stringResource(R.string.mp_drawing_meta, Geo.formatDistance(len), drawn), fontSize = 15.sp, color = Amber)
                    }
                    MapActionRow {
                        MapAction(Icons.Default.ZoomOutMap, stringResource(R.string.mp_fit), {
                            controller.fit(selStroke.points.map { LatLong(it.lat, it.lon) }); follow = false
                        })
                        MapAction(Icons.Default.DeleteOutline, stringResource(R.string.common_delete), { delDrawing = selStroke.id }, tint = Sos)
                    }
                }
                selTrack -> {
                    val file = trackFile
                    val title = file?.nameWithoutExtension ?: if (recording) stringResource(R.string.mp_gpx_track_name) else stringResource(R.string.mp_route_visible)
                    MapInfoCard(
                        title = "🧭 $title", onClose = { trackSel = false },
                        name = file?.nameWithoutExtension,
                        onRename = file?.let { f -> { n: String -> if (app.tracks.rename(f, n) == null) ctx.toast(res.getString(R.string.mp_route_rename_fail)); routeTick++ } },
                    ) {
                        val dist = remember(track) { track.zipWithNext().sumOf { (a, b) -> Geo.distance(a.lat, a.lon, b.lat, b.lon) } }
                        val dateLocale = LocalConfiguration.current.locales[0]
                        val time = file?.lastModified() ?: track.first().time
                        Text(stringResource(R.string.mp_route_meta, track.size, Geo.formatDistance(dist), SimpleDateFormat("M/d HH:mm", dateLocale).format(Date(time))),
                            fontSize = 15.sp, color = Amber)
                        RouteVerticalInfo(track)
                        MapActionRow {
                            MapAction(Icons.Default.ZoomOutMap, stringResource(R.string.mp_fit), {
                                controller.fit(track.map { LatLong(it.lat, it.lon) }); follow = false
                            })
                            MapAction(Icons.Default.Share, stringResource(R.string.mp_share), {
                                GpxIO.export(ctx, emptyList(), emptyList(), emptyList(), listOf(GpxIO.NamedRoute(title, track)))?.let { shareToQuickShare(ctx, it) }
                            })
                            when {
                                file != null -> MapAction(Icons.Default.DeleteOutline, stringResource(R.string.common_delete), { delRoute = file }, tint = Sos)
                                !recording -> MapAction(Icons.Default.VisibilityOff, stringResource(R.string.mp_clear_view), { app.tracks.clearView(); trackSel = false })
                            }
                        }
                    }
                }
                selBeacon != null -> MapInfoCard(
                    title = sightingTitle(selBeacon),
                    onClose = { beaconSel = null },
                    container = if (selBeacon.type == com.magicconch.survival.beacon.BeaconType.SOS) MapSosChrome else MapChrome,
                ) {
                    Text(sightingDetail(selBeacon, clock, f?.let { it.lat to it.lon }), fontSize = 13.sp)
                    if (selBeacon.lat != null && selBeacon.lon != null) MapActionRow {
                        MapAction(Icons.Default.Map, stringResource(R.string.mp_view_on_map), { controller.moveTo(LatLong(selBeacon.lat, selBeacon.lon)); follow = false })
                    }
                }
                tgtWp != null -> MapInfoCard(
                    title = "${WaypointTypes.emoji(tgtWp.type)} ${tgtWp.name}", onClose = { target = Target.None },
                    name = tgtWp.name, onRename = { app.waypoints.rename(tgtWp.id, it) },
                ) {
                    if (f != null) {
                        val d = Geo.distance(f.lat, f.lon, tgtWp.lat, tgtWp.lon)
                        val b = Geo.bearing(f.lat, f.lon, tgtWp.lat, tgtWp.lon)
                        Text(stringResource(R.string.mp_dist_dir_deg, Geo.formatDistance(d), Geo.cardinal(b), b.toInt()), fontSize = 15.sp, color = Amber)
                    }
                    Text(Geo.formatCoord(tgtWp.lat, tgtWp.lon, app.prefs.coordDms), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, style = coordTextStyle())
                    com.magicconch.survival.journey.JourneyAction(LatLong(tgtWp.lat, tgtWp.lon), tgtWp.name, journeyBack)
                    MapActionRow {
                        MapAction(Icons.Default.Map, stringResource(R.string.mp_view_on_map), { controller.moveTo(LatLong(tgtWp.lat, tgtWp.lon)); follow = false })
                        MapAction(Icons.Default.Directions, stringResource(R.string.rt_directions), { openDirections(LatLong(tgtWp.lat, tgtWp.lon), tgtWp.name) })
                        MapAction(Icons.Default.Explore, stringResource(R.string.cmp_aim_here), { aimCompass(tgtWp.lat, tgtWp.lon, tgtWp.name) })
                        MapAction(Icons.Default.Edit, stringResource(R.string.mp_rename_type), { renaming = tgtWp.id })
                        MapAction(Icons.Default.Share, stringResource(R.string.mp_share), {
                            GpxIO.export(ctx, listOf(tgtWp), emptyList(), emptyList())?.let { shareToQuickShare(ctx, it) }
                        })
                        MapAction(Icons.Default.DeleteOutline, stringResource(R.string.common_delete), { delWp = tgtWp.id }, tint = Sos)
                    }
                }
                tgtPoi != null -> MapInfoCard(title = "${tgtPoi.emoji} ${tgtPoi.name}", onClose = { target = Target.None }) {
                    ShelterKinds(tgtPoi)
                    if (f != null) {
                        val d = Geo.distance(f.lat, f.lon, tgtPoi.lat, tgtPoi.lon)
                        val b = Geo.bearing(f.lat, f.lon, tgtPoi.lat, tgtPoi.lon)
                        Text(stringResource(R.string.mp_dist_dir_deg, Geo.formatDistance(d), Geo.cardinal(b), b.toInt()), fontSize = 15.sp, color = Amber)
                    } else Text(stringResource(R.string.lg_from_center, Geo.formatDistance(tgtPoi.meters)), fontSize = 15.sp, color = Amber)
                    Text(Geo.formatCoord(tgtPoi.lat, tgtPoi.lon, app.prefs.coordDms), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, style = coordTextStyle())
                    PoiDetails(tgtPoi)
                    com.magicconch.survival.journey.JourneyAction(LatLong(tgtPoi.lat, tgtPoi.lon), tgtPoi.name, journeyBack)
                    MapActionRow {
                        MapAction(Icons.Default.Map, stringResource(R.string.mp_view_on_map), { controller.moveTo(LatLong(tgtPoi.lat, tgtPoi.lon)); follow = false })
                        MapAction(Icons.Default.Directions, stringResource(R.string.rt_directions), { openDirections(LatLong(tgtPoi.lat, tgtPoi.lon), tgtPoi.name) })
                        MapAction(Icons.Default.Explore, stringResource(R.string.cmp_aim_here), { aimCompass(tgtPoi.lat, tgtPoi.lon, tgtPoi.name) })
                        MapAction(Icons.Default.BookmarkAdd, stringResource(R.string.mp_save), {
                            val w = app.waypoints.add(tgtPoi.name, tgtPoi.lat, tgtPoi.lon, 0.0, tgtPoi.item.waypointType())
                            clearSearch(); target = Target.Wp(w.id)
                            ctx.tick()
                            ctx.toast(res.getString(R.string.mp_saved_here))
                        })
                    }
                }
                directions.navigating -> if (!dirBeside) dirPanel()
                planning -> DirectionsPreview(
                    directions, fix,
                    onBegin = {
                        fix?.let { here ->
                            directions.begin(here)
                            controller.moveTo(LatLong(here.lat, here.lon), ROUTE_FOLLOW_ZOOM)
                            follow = true
                        }
                    },
                    onFit = { directions.route?.let { fitRoute(it.points) } },
                    onShowStep = { at -> controller.moveTo(at, ROUTE_FOLLOW_ZOOM); follow = false },
                    onGetData = onOpenSettings,
                    maxHeight = dirMaxHeight,
                )
                else -> Box {
                    MapDock(listOf(
                        MapDockItem(Icons.Default.Bookmarks, stringResource(R.string.ux3_my_places), onClick = { openList(0) }),
                        if (recording) MapDockItem(Icons.Default.Stop, stringResource(R.string.ui_stop), Sos, onClick = { drawPick = false; toggleRecord() })
                        else MapDockItem(Icons.Default.FiberManualRecord, stringResource(R.string.ui_record), onClick = { drawPick = false; toggleRecord() }),
                        MapDockItem(Icons.Default.Draw, stringResource(R.string.mp_draw), if (drawPick) MaterialTheme.colorScheme.primary else Color.Unspecified, onClick = { drawPick = !drawPick }),
                        MapDockItem(Icons.Default.MoreHoriz, stringResource(R.string.ui_more), onClick = { drawPick = false; showMore = true }),
                    ))
                    // 그리기 버튼(도크의 세 번째 칸) 바로 위에 경로·펜 고르기를 띄운다. 팝업이라 좌표·확대 버튼을 밀어 올리지 않는다.
                    if (drawPick) Row(Modifier.matchParentSize()) {
                        Spacer(Modifier.weight(2f))
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            val gap = with(LocalDensity.current) { 6.dp.roundToPx() }
                            Popup(
                                popupPositionProvider = remember(gap) { AboveAnchor(gap) },
                                properties = PopupProperties(focusable = false, dismissOnClickOutside = false),
                            ) {
                                Surface(
                                    shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                                    color = MapChrome, contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 6.dp,
                                ) {
                                    Column(Modifier.width(IntrinsicSize.Max).padding(vertical = 2.dp)) {
                                        DrawPickRow(Icons.Default.Timeline, stringResource(R.string.ux3_route)) { startRoute() }
                                        DrawPickRow(Icons.Default.Gesture, stringResource(R.string.ux3_pen)) { startDraw() }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }

    if (showMore) {
        val routeCount = remember(showMore, routeTick) { app.tracks.saved().size }
        fun act(a: () -> Unit) { showMore = false; a() }
        MapMoreSheet(
            onDismiss = { showMore = false },
            groups = buildList {
                add(stringResource(R.string.ux3_my_places) to listOf(
                    MapSheetItem(Icons.Default.Place, stringResource(R.string.ui_places), waypoints.size.toString(), chevron = true) { act { openList(0) } },
                    MapSheetItem(Icons.Default.Route, stringResource(R.string.ui_routes), routeCount.toString(), chevron = true) { act { openList(1) } },
                    MapSheetItem(Icons.Default.Gesture, stringResource(R.string.ux3_drawings), strokes.size.toString(), chevron = true) { act { openList(2) } },
                    MapSheetItem(Icons.Default.BookmarkAdd, stringResource(R.string.ux3_save_current)) { act { saveCurrent() } },
                ))
                add(stringResource(R.string.ui_share_import) to buildList {
                    add(MapSheetItem(Icons.Default.Share, stringResource(R.string.mp_share_select)) { act { showShare = true } })
                    add(MapSheetItem(Icons.Default.FileOpen, stringResource(R.string.mp_gpx_import)) { act { gpxPicker.launch(arrayOf("*/*")) } })
                    if (track.isNotEmpty() && !recording) add(MapSheetItem(Icons.Default.VisibilityOff, stringResource(R.string.mp_clear_view)) { act { app.tracks.clearView() } })
                })
                add(stringResource(R.string.ui_map_data) to listOf(
                    MapSheetItem(Icons.Default.Layers, stringResource(R.string.terrain_title)) { act {
                        terrain = TerrainSelection(active = true)
                        clearPicks()
                        target = Target.None
                        beaconSel = null
                        follow = false
                    } },
                    MapSheetItem(Icons.Default.Download, stringResource(R.string.ui_offline_maps), installed.size.toString(), chevron = true) { act(onOpenSettings) },
                ))
            },
        )
    }

    if (showLayers) {
        ModalBottomSheet(onDismissRequest = { showLayers = false }, containerColor = MaterialTheme.colorScheme.surface) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SectionTitle(stringResource(R.string.md_title))
                MapDisplayControls(
                    display = display,
                    onChange = { display = it; it.save(app.prefs) },
                )
                LegendFilterList(
                    hidden = hidden,
                    onToggle = { key, shown ->
                        hidden = if (shown) hidden - key else hidden + key
                        app.prefs.mapHidden = hidden
                        if (shown && key == MapLayerKey.BEACON) runBeaconPerm { app.beacon.refreshScan() }
                    },
                    onAll = { shown -> hidden = legendAll(hidden, shown); app.prefs.mapHidden = hidden },
                    beaconStatus = if (MapLayerKey.BEACON in hidden) null
                    else if (!app.beacon.hasBlePermission()) stringResource(R.string.mp_ble_missing)
                    else stringResource(R.string.mp_beacon_count, beacons.size, beacons.count { it.hasPosition }),
                )
            }
        }
    }

    routeSearch?.let { endpoint ->
        val current = fix?.let { LatLong(it.lat, it.lon) }
        fun setPlace(place: Pair<LatLong, String>?) {
            directions.setEndpoint(endpoint, place)
            routeSearch = if (endpoint == RouteEndpoint.FROM && directions.goal == null) RouteEndpoint.TO else null
        }
        RoutePlacePicker(
            endpoint, installed, waypoints,
            center = remember(endpoint) { directions.origin?.first ?: current ?: controller.currentCenter() },
            labelOf = { legendLabels.getValue(it) },
            myLocationAvailable = endpoint == RouteEndpoint.FROM || current != null,
            onMyLocation = {
                if (endpoint == RouteEndpoint.FROM) setPlace(null)
                else current?.let { setPlace(it to res.getString(R.string.mp_my_location)) }
            },
            onPickOnMap = {
                val point = if (endpoint == RouteEndpoint.FROM) directions.origin?.first else directions.goal?.first
                point?.let { controller.moveTo(it) }
                follow = false
                routeMapPick = endpoint
                routeSearch = null
            },
            onPick = { at, label -> setPlace(at to label) },
            onDismiss = { routeSearch = null },
        )
    }

    if (searchOpen) {
        val sugg = remember(query) { matchLegend(query) { legendLabels.getValue(it) } }
        val shelterSuggestion = remember(query, res) { ShelterType.matching(query) { res.getString(it.labelRes) } }
        val quick = remember { QUICK_SEARCH + LegendItem.entries.filter { it.searchable && it !in QUICK_SEARCH } }
        Dialog(onDismissRequest = { searchOpen = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                    Row(Modifier.padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { searchOpen = false }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) }
                        OutlinedTextField(
                            value = query, onValueChange = { query = it.take(40); searchMsg = null }, singleLine = true,
                            placeholder = { Text(stringResource(R.string.lg_search_hint), fontSize = 14.sp) },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
                            trailingIcon = if (query.isEmpty()) null else ({
                                IconButton(onClick = { clearSearch() }) { Icon(Icons.Default.Close, stringResource(R.string.lg_clear)) }
                            }),
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        shelterSuggestion?.let { shelter ->
                            FilterChip(
                                selected = searchShelter == shelter,
                                onClick = { runSearch(LegendItem.EVAC, null, shelter = shelter) },
                                label = { Text("${shelter.emoji} ${stringResource(shelter.labelRes)}", fontSize = 12.sp) },
                            )
                        }
                        (if (query.isBlank()) quick else sugg).forEach { g ->
                            FilterChip(selected = searchItem == g, onClick = { query = legendLabels.getValue(g); runSearch(g, null) },
                                label = { Text("${g.emoji} ${legendLabels.getValue(g)}", fontSize = 12.sp) })
                        }
                    }
                    if (query.isNotBlank() && sugg.isEmpty() && shelterSuggestion == null && !searchBusy && hits.isEmpty()) {
                        Row(Modifier.fillMaxWidth().clickable { submitSearch() }.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(stringResource(R.string.ui_search_name, query.trim()), Modifier.padding(start = 14.dp), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (searchBusy) Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.lg_searching), Modifier.padding(start = 10.dp), fontSize = 13.sp, color = Amber)
                    }
                    searchMsg?.let { Text(it, Modifier.padding(16.dp), fontSize = 13.sp, color = Amber) }
                    if (hits.isNotEmpty()) {
                        Text(stringResource(R.string.lg_found, searchHead.orEmpty(), hits.size), Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp), fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.secondary)
                        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                            items(hits.size, key = { i -> "h$i" }) { i ->
                                val h = hits[i]
                                val f = fix
                                Row(Modifier.fillMaxWidth().clickable {
                                    target = Target.Poi(h); follow = false; searchOpen = false
                                    controller.moveTo(LatLong(h.lat, h.lon))
                                }.padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("${h.emoji} ${h.name}", fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        ShelterKinds(h)
                                    }
                                    val d = if (f != null) Geo.distance(f.lat, f.lon, h.lat, h.lon) else h.meters
                                    val dir = if (f != null) " · " + Geo.cardinal(Geo.bearing(f.lat, f.lon, h.lat, h.lon)) else ""
                                    Text(Geo.formatDistance(d) + dir, fontSize = 12.sp, color = Amber)
                                    IconButton(onClick = {
                                        searchOpen = false
                                        openDirections(LatLong(h.lat, h.lon), h.name)
                                    }) { Icon(Icons.Default.Directions, stringResource(R.string.rt_directions)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // 길게 눌러 고른 자리를 저장할 때 이름을 먼저 받는다. 기본 이름을 미리 채우고 전체 선택해 두어 바로 덮어쓰거나 그대로 저장할 수 있다.
    namingPending?.let { ll ->
        val suggested = stringResource(R.string.mp_wp_default_n, waypoints.size + 1)
        var name by remember(ll) { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(suggested, androidx.compose.ui.text.TextRange(0, suggested.length))) }
        val focus = remember { androidx.compose.ui.focus.FocusRequester() }
        val save = { savePending(ll, name.text.trim().ifBlank { suggested }); namingPending = null }
        AlertDialog(
            onDismissRequest = { namingPending = null },
            title = { Text(stringResource(R.string.mp_save)) },
            text = {
                OutlinedTextField(
                    value = name, onValueChange = { if (it.text.length <= 30) name = it }, singleLine = true,
                    label = { Text(stringResource(R.string.mp_name)) },
                    modifier = Modifier.focusRequester(focus),
                    keyboardOptions = KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { save() }),
                )
                LaunchedEffect(Unit) { focus.requestFocus() }
            },
            confirmButton = { TextButton(onClick = save) { Text(stringResource(R.string.mp_save)) } },
            dismissButton = { TextButton(onClick = { namingPending = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }

    // 저장한 지점의 이름·종류 수정
    renaming?.let { id ->
        val w = waypoints.firstOrNull { it.id == id }
        if (w == null) renaming = null else {
            var name by remember(id) { mutableStateOf(w.name) }
            var type by remember(id) { mutableStateOf(w.type) }
            AlertDialog(
                onDismissRequest = { renaming = null },
                title = { Text(stringResource(R.string.mp_wp_dialog_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(Geo.formatCoord(w.lat, w.lon, app.prefs.coordDms), fontSize = 13.sp, style = coordTextStyle())
                        OutlinedTextField(value = name, onValueChange = { name = it.take(30) }, singleLine = true, label = { Text(stringResource(R.string.mp_name)) })
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            WaypointTypes.all.forEach { t ->
                                FilterChip(selected = type == t, onClick = { type = t }, label = { Text("${WaypointTypes.emoji(t)} ${stringResource(WaypointTypes.labelRes(t))}", fontSize = 12.sp) })
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { app.waypoints.edit(id, name.ifBlank { defaultWpName }, type); renaming = null }) { Text(stringResource(R.string.mp_save)) } },
                dismissButton = { TextButton(onClick = { renaming = null }) { Text(stringResource(R.string.common_cancel)) } },
            )
        }
    }

    // 직접 찍은 동선 저장
    if (showRouteSave) {
        var name by remember { mutableStateOf(res.getString(R.string.mp_route_default_name, SimpleDateFormat("MMdd HHmm", Locale.US).format(Date()))) }
        AlertDialog(
            onDismissRequest = { showRouteSave = false },
            title = { Text(stringResource(R.string.mp_route_save_title)) },
            text = {
                val dist = routePts.zipWithNext().sumOf { (a, b) -> Geo.distance(a.latitude, a.longitude, b.latitude, b.longitude) }
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.mp_route_summary, routePts.size, Geo.formatDistance(dist)), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(value = name, onValueChange = { name = it.take(40) }, singleLine = true, label = { Text(stringResource(R.string.mp_name)) })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val now = System.currentTimeMillis()
                    val pts = routePts.map { TrackPoint(it.latitude, it.longitude, 0.0, now) }
                    val f = app.tracks.saveRoute(name, pts)
                    if (f == null) ctx.toast(res.getString(R.string.mp_need_two)) else {
                        app.tracks.setView(pts)
                        routePts.clear(); routeMode = false; showRouteSave = false; routeTick++
                        ctx.toast(res.getString(R.string.mp_route_saved))
                    }
                }) { Text(stringResource(R.string.mp_save)) }
            },
            dismissButton = { TextButton(onClick = { showRouteSave = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }

    // 저장된 장소·동선 중 일부만 골라 공유
    if (showShare) {
        val routeFiles = remember(showShare) { app.tracks.saved() }
        val selW = remember(showShare) { mutableStateListOf<String>() }
        val selR = remember(showShare) { mutableStateListOf<String>() }
        AlertDialog(
            onDismissRequest = { showShare = false },
            title = { Text(stringResource(R.string.mp_share_select)) },
            text = {
                Column {
                    LazyColumn(Modifier.weight(1f, fill = false)) {
                        item { Text(stringResource(R.string.mp_saved_places_n, waypoints.size), fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp)) }
                        if (waypoints.isEmpty()) item { Text(stringResource(R.string.mp_no_saved_places), fontSize = 12.sp) }
                        items(waypoints, key = { "w" + it.id }) { w ->
                            Row(Modifier.fillMaxWidth().clickable { if (w.id in selW) selW.remove(w.id) else selW.add(w.id) }, verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = w.id in selW, onCheckedChange = null)
                                Text("${WaypointTypes.emoji(w.type)} ${w.name}", Modifier.padding(start = 10.dp, top = 6.dp, bottom = 6.dp), fontSize = 14.sp)
                            }
                        }
                        item { Text(stringResource(R.string.mp_routes_n, routeFiles.size), fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp)) }
                        if (routeFiles.isEmpty()) item { Text(stringResource(R.string.ui_no_routes), fontSize = 12.sp) }
                        items(routeFiles, key = { "r" + it.name }) { f ->
                            Row(Modifier.fillMaxWidth().clickable { if (f.name in selR) selR.remove(f.name) else selR.add(f.name) }, verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = f.name in selR, onCheckedChange = null)
                                Text("🧭 ${f.nameWithoutExtension}", Modifier.padding(start = 10.dp, top = 6.dp, bottom = 6.dp), fontSize = 14.sp)
                            }
                        }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { selW.clear(); selW.addAll(waypoints.map { it.id }); selR.clear(); selR.addAll(routeFiles.map { it.name }) }) { Text(stringResource(R.string.mp_select_all)) }
                        TextButton(onClick = { selW.clear(); selR.clear() }) { Text(stringResource(R.string.mp_deselect)) }
                        TextButton(onClick = { showShare = false; shareMapData() }) { Text(stringResource(R.string.mp_all_with_drawings)) }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = selW.isNotEmpty() || selR.isNotEmpty(), onClick = {
                    val wps = waypoints.filter { it.id in selW }
                    val routes = routeFiles.filter { it.name in selR }.map { GpxIO.NamedRoute(it.nameWithoutExtension, app.tracks.readFile(it)) }
                    val f = GpxIO.export(ctx, wps, emptyList(), emptyList(), routes)
                    if (f == null) ctx.toast(res.getString(R.string.mp_nothing_to_share)) else { showShare = false; shareToQuickShare(ctx, f) }
                }) { Text(stringResource(R.string.mp_share_n, selW.size + selR.size)) }
            },
            dismissButton = { TextButton(onClick = { showShare = false }) { Text(stringResource(R.string.mp_close)) } },
        )
    }

    // 저장한 장소 · 이동경로 목록. 줄을 누르면 바로 안내/표시하고, 나머지 동작은 ⋮ 메뉴에 둔다.
    if (showList) {
        val routeFiles = remember(showList, routeTick, recording) { app.tracks.saved() }
        val dateLocale = LocalConfiguration.current.locales[0]
        val dateFmt = remember(dateLocale) { SimpleDateFormat("M/d HH:mm", dateLocale) }
        val sortedStrokes = remember(strokes) { strokes.filter { it.points.size >= 2 }.sortedByDescending { it.time } }
        val untitledDrawing = stringResource(R.string.ux3_drawing_untitled)
        val sortedWps = remember(waypoints, fix) {
            val f = fix
            if (f == null) waypoints.sortedByDescending { it.time }
            else waypoints.sortedBy { Geo.distance(f.lat, f.lon, it.lat, it.lon) }
        }
        // 아래에서 올라오는 드로어로 연다. 바깥(지도 쪽)을 누르거나 끌어내리면 닫힌다.
        ModalBottomSheet(
            onDismissRequest = { showList = false },
            sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.background,
        ) {
                Column(Modifier.fillMaxWidth().fillMaxHeight(0.8f).navigationBarsPadding()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { showList = false }) { Icon(Icons.Default.Close, stringResource(R.string.mp_close)) }
                        Text(stringResource(R.string.ux3_my_places), fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        IconButton(onClick = { showList = false; showShare = true }) { Icon(Icons.Default.Share, stringResource(R.string.mp_share_multi)) }
                        IconButton(onClick = { gpxPicker.launch(arrayOf("*/*")) }) { Icon(Icons.Default.FileOpen, stringResource(R.string.mp_gpx_import)) }
                    }
                    PrimaryTabRow(selectedTabIndex = listTab, containerColor = MaterialTheme.colorScheme.background) {
                        Tab(selected = listTab == 0, onClick = { listTab = 0 }, text = { Text("${stringResource(R.string.ui_places)} ${waypoints.size}") })
                        Tab(selected = listTab == 1, onClick = { listTab = 1 }, text = { Text("${stringResource(R.string.ui_routes)} ${routeFiles.size}") })
                        Tab(selected = listTab == 2, onClick = { listTab = 2 }, text = { Text("${stringResource(R.string.ux3_drawings)} ${strokes.size}") })
                    }
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = 4.dp)) {
                        if (listTab == 0) {
                            if (sortedWps.isEmpty()) item { MapListEmpty(stringResource(R.string.mp_no_saved_places)) }
                            items(sortedWps, key = { "w" + it.id }) { w ->
                                MapListRow(
                                    leading = WaypointTypes.emoji(w.type),
                                    title = w.name,
                                    meta = "${stringResource(WaypointTypes.labelRes(w.type))} · ${dateFmt.format(Date(w.time))}",
                                    trailing = fix?.let { f -> stringResource(R.string.mp_dist_dir, Geo.formatDistance(Geo.distance(f.lat, f.lon, w.lat, w.lon)), Geo.cardinal(Geo.bearing(f.lat, f.lon, w.lat, w.lon))) },
                                    onClick = { target = Target.Wp(w.id); controller.moveTo(LatLong(w.lat, w.lon)); follow = false; showList = false },
                                ) { close ->
                                    MapMenuItem(Icons.Default.Edit, stringResource(R.string.mp_rename_type)) { close(); renaming = w.id }
                                    MapMenuItem(Icons.Default.Share, stringResource(R.string.mp_share)) {
                                        close()
                                        GpxIO.export(ctx, listOf(w), emptyList(), emptyList())?.let { shareToQuickShare(ctx, it) }
                                    }
                                    MapMenuItem(Icons.Default.DeleteOutline, stringResource(R.string.common_delete), Sos) { close(); delWp = w.id }
                                }
                            }
                        } else if (listTab == 2) {
                            if (sortedStrokes.isEmpty()) item { MapListEmpty(stringResource(R.string.ux3_no_drawings)) }
                            items(sortedStrokes, key = { "d" + it.id }) { st ->
                                val len = remember(st.id, st.points) { st.points.zipWithNext().sumOf { (a, b) -> Geo.distance(a.lat, a.lon, b.lat, b.lon) } }
                                MapListRow(
                                    leading = "✏️",
                                    title = st.name.ifBlank { untitledDrawing },
                                    meta = stringResource(R.string.mp_drawing_meta, Geo.formatDistance(len), if (st.time > 0L) dateFmt.format(Date(st.time)) else "—"),
                                    onClick = {
                                        // 그림 레이어를 꺼 두었으면 고른 그림이 보이도록 다시 켠다.
                                        if (MapLayerKey.DRAWING in hidden) { hidden = hidden - MapLayerKey.DRAWING; app.prefs.mapHidden = hidden }
                                        target = Target.None; beaconSel = null; pending = null; trackSel = false
                                        selDrawing = st.id; follow = false; showList = false
                                        controller.fit(st.points.map { LatLong(it.lat, it.lon) })
                                    },
                                ) { close ->
                                    MapMenuItem(Icons.Default.Edit, stringResource(R.string.ms_rename)) { close(); renDrawing = st.id }
                                    MapMenuItem(Icons.Default.DeleteOutline, stringResource(R.string.common_delete), Sos) { close(); delDrawing = st.id }
                                }
                            }
                        } else {
                            if (routeFiles.isEmpty()) item { MapListEmpty(stringResource(R.string.ui_no_routes)) }
                            items(routeFiles, key = { "r" + it.name }) { f ->
                                val pts = remember(f.name, f.lastModified()) { app.tracks.readFileCached(f) }
                                val dist = remember(pts) { pts.zipWithNext().sumOf { (a, b) -> Geo.distance(a.lat, a.lon, b.lat, b.lon) } }
                                MapListRow(
                                    leading = "🧭",
                                    title = f.nameWithoutExtension,
                                    meta = stringResource(R.string.mp_route_meta, pts.size, Geo.formatDistance(dist), dateFmt.format(Date(f.lastModified()))),
                                    onClick = {
                                        // 기록 중에는 화면의 경로를 바꿀 수 없어 setView 가 무시된다.
                                        if (recording) ctx.toast(res.getString(R.string.ui_busy_recording))
                                        else if (pts.isNotEmpty()) {
                                            app.tracks.setView(pts)
                                            pts.firstOrNull()?.let { controller.moveTo(LatLong(it.lat, it.lon)) }
                                            follow = false; showList = false
                                        }
                                    },
                                ) { close ->
                                    if (pts.isNotEmpty()) MapMenuItem(Icons.Default.Share, stringResource(R.string.mp_share)) {
                                        close()
                                        GpxIO.export(ctx, emptyList(), emptyList(), emptyList(), listOf(GpxIO.NamedRoute(f.nameWithoutExtension, pts)))?.let { shareToQuickShare(ctx, it) }
                                    }
                                    MapMenuItem(Icons.Default.Edit, stringResource(R.string.ms_rename)) { close(); renRoute = f }
                                    MapMenuItem(Icons.Default.DeleteOutline, stringResource(R.string.common_delete), Sos) { close(); delRoute = f }
                                }
                            }
                            if (track.isNotEmpty() && !recording) item {
                                Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.Center) {
                                    TextButton(onClick = { app.tracks.clearView() }) {
                                        Icon(Icons.Default.Visibility, null, Modifier.size(18.dp))
                                        Text(stringResource(R.string.mp_clear_view), Modifier.padding(start = 6.dp))
                                    }
                                }
                            }
                        }
                    }
                }
        }
    }

    delWp?.let { id ->
        val w = waypoints.firstOrNull { it.id == id }
        AlertDialog(
            onDismissRequest = { delWp = null },
            title = { Text(stringResource(R.string.mp_del_place_title)) }, text = { Text(stringResource(R.string.mp_del_confirm, w?.name ?: "")) },
            confirmButton = { TextButton(onClick = { app.waypoints.remove(id); if ((target as? Target.Wp)?.id == id) target = Target.None; delWp = null }) { Text(stringResource(R.string.common_delete)) } },
            dismissButton = { TextButton(onClick = { delWp = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    delRoute?.let { f ->
        AlertDialog(
            onDismissRequest = { delRoute = null },
            title = { Text(stringResource(R.string.mp_del_route_title)) }, text = { Text(stringResource(R.string.mp_del_confirm, f.nameWithoutExtension)) },
            confirmButton = { TextButton(onClick = { app.tracks.delete(f); routeTick++; delRoute = null; trackSel = false }) { Text(stringResource(R.string.common_delete)) } },
            dismissButton = { TextButton(onClick = { delRoute = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    // 기록을 멈추면 이름을 붙여 저장한다. 취소하면 기록 시각 이름 그대로 남는다.
    nameTrack?.let { f ->
        var name by remember(f) { mutableStateOf(res.getString(R.string.mp_route_default_name, SimpleDateFormat("MMdd HHmm", Locale.US).format(Date(f.lastModified())))) }
        AlertDialog(
            onDismissRequest = { nameTrack = null; routeTick++ },
            title = { Text(stringResource(R.string.mp_route_save_title)) },
            text = { OutlinedTextField(value = name, onValueChange = { name = it.take(40) }, singleLine = true, label = { Text(stringResource(R.string.mp_name)) }) },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    if (app.tracks.rename(f, name) == null) ctx.toast(res.getString(R.string.mp_route_rename_fail)) else ctx.toast(res.getString(R.string.mp_route_saved))
                    routeTick++; nameTrack = null
                }) { Text(stringResource(R.string.mp_save)) }
            },
            dismissButton = { TextButton(onClick = { nameTrack = null; routeTick++ }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    renRoute?.let { f ->
        var name by remember(f) { mutableStateOf(f.nameWithoutExtension) }
        AlertDialog(
            onDismissRequest = { renRoute = null },
            title = { Text(stringResource(R.string.ms_rename)) },
            text = { OutlinedTextField(value = name, onValueChange = { name = it.take(40) }, singleLine = true, label = { Text(stringResource(R.string.mp_name)) }) },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    if (app.tracks.rename(f, name) == null) ctx.toast(res.getString(R.string.mp_route_rename_fail))
                    routeTick++; renRoute = null
                }) { Text(stringResource(R.string.mp_save)) }
            },
            dismissButton = { TextButton(onClick = { renRoute = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    renDrawing?.let { id ->
        val st = strokes.firstOrNull { it.id == id }
        if (st == null) renDrawing = null else {
            var name by remember(id) { mutableStateOf(st.name) }
            AlertDialog(
                onDismissRequest = { renDrawing = null },
                title = { Text(stringResource(R.string.ms_rename)) },
                text = { OutlinedTextField(value = name, onValueChange = { name = it.take(40) }, singleLine = true, label = { Text(stringResource(R.string.mp_name)) }) },
                confirmButton = { TextButton(onClick = { app.drawings.rename(id, name.trim()); renDrawing = null }) { Text(stringResource(R.string.mp_save)) } },
                dismissButton = { TextButton(onClick = { renDrawing = null }) { Text(stringResource(R.string.common_cancel)) } },
            )
        }
    }
    delDrawing?.let { id ->
        AlertDialog(
            onDismissRequest = { delDrawing = null },
            title = { Text(stringResource(R.string.mp_del_drawing_title)) }, text = { Text(stringResource(R.string.mp_del_drawing_confirm)) },
            confirmButton = { TextButton(onClick = { app.drawings.remove(id); if (selDrawing == id) selDrawing = null; delDrawing = null }) { Text(stringResource(R.string.common_delete)) } },
            dismissButton = { TextButton(onClick = { delDrawing = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    if (confirmClearDrawings) {
        AlertDialog(
            onDismissRequest = { confirmClearDrawings = false },
            title = { Text(stringResource(R.string.mp_clear_all)) },
            confirmButton = { TextButton(onClick = { app.drawings.clear(); confirmClearDrawings = false }) { Text(stringResource(R.string.common_delete)) } },
            dismissButton = { TextButton(onClick = { confirmClearDrawings = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

/** 도크 위에 열리는 그리기 고르기(경로·펜) 한 줄. */
@Composable
private fun DrawPickRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 12.dp, end = 16.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp))
        Text(label, Modifier.padding(start = 10.dp), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** 기준(그리기 칸) 가운데 바로 위에 팝업을 놓는다. 화면 밖으로 나가지 않게 가로 위치를 맞춘다. */
private class AboveAnchor(private val gapPx: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val x = (anchorBounds.left + (anchorBounds.width - popupContentSize.width) / 2)
            .coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
        val y = (anchorBounds.top - popupContentSize.height - gapPx).coerceAtLeast(0)
        return IntOffset(x, y)
    }
}

@Composable
private fun MapListEmpty(text: String) {
    Text(text, Modifier.fillMaxWidth().padding(32.dp), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
}

/** 장소·경로 목록 한 줄. [menu] 는 ⋮ 메뉴 항목을 그리며, 인자로 메뉴 닫기 함수를 받는다. */
@Composable
private fun MapListRow(
    leading: String,
    title: String,
    meta: String,
    trailing: String? = null,
    onClick: () -> Unit,
    menu: @Composable (close: () -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(leading, fontSize = 22.sp)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(meta, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing?.let { Text(it, fontSize = 13.sp, color = Amber, modifier = Modifier.padding(start = 8.dp)) }
        Box {
            IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.ui_more)) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) { menu { open = false } }
        }
    }
}

@Composable
private fun MapMenuItem(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color = Color.Unspecified, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label, color = if (tint == Color.Unspecified) MaterialTheme.colorScheme.onSurface else tint) },
        leadingIcon = { Icon(icon, null, tint = if (tint == Color.Unspecified) MaterialTheme.colorScheme.onSurfaceVariant else tint) },
        onClick = onClick,
    )
}

private val DRAW_COLORS = listOf(Color(0xFFE53935), Color(0xFFFFEB3B), Color(0xFF1E88E5), Color(0xFF43A047), Color(0xFF000000), Color(0xFFFFFFFF))

/**
 * GPX 파일을 Quick Share 로 보낸다. 기기에 Quick Share(Google/삼성) 공유 화면이 있으면 곧바로 열고,
 * 없으면 일반 공유 시트(여기에도 Quick Share 가 나온다)를 띄운다.
 */
private fun shareToQuickShare(ctx: android.content.Context, file: java.io.File) {
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND).setType("application/gpx+xml")
        .putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_SUBJECT, ctx.localized().getString(R.string.mp_share_subject))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = android.content.ClipData.newRawUri("", uri)
    val qs = runCatching {
        ctx.packageManager.queryIntentActivities(send, 0).firstOrNull {
            it.activityInfo.name.contains("ShareSheetActivity") || it.activityInfo.packageName == "com.samsung.android.app.sharelive"
        }
    }.getOrNull()
    if (qs != null) {
        val direct = Intent(send).setClassName(qs.activityInfo.packageName, qs.activityInfo.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { ctx.startActivity(direct) }.isSuccess) return
    }
    ctx.startActivity(Intent.createChooser(send, ctx.localized().getString(R.string.mp_share_chooser)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** 재난 대피소의 종류(이재민·지진·해일)를 한 줄로. 대피소가 아니면 그리지 않는다. */
@Composable
private fun ShelterKinds(hit: PoiHit) {
    val kinds = hit.shelters.filter { it != ShelterType.OTHER }
    if (kinds.isEmpty()) return
    val labels = kinds.map { "${it.emoji} ${stringResource(it.labelRes)}" }
    Text(labels.joinToString(" · "), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
}

/**
 * 위치 팩에서 온 곳의 주소와 설치 위치. 한 자리에 여러 개(한 건물의 AED 여러 대)면 번호를 붙여 모두 보여 주고, 길면 그 안에서 스크롤한다.
 */
@Composable
private fun PoiDetails(hit: PoiHit) {
    val details = hit.details
    if (details.isEmpty()) return
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val address = details.map { it.address }.distinct().singleOrNull().orEmpty()
    if (address.isNotEmpty()) Text(address, fontSize = 12.sp, color = dim)
    if (details.size == 1) {
        details[0].note.takeIf { it.isNotEmpty() }?.let { Text(it, fontSize = 13.sp) }
        return
    }
    Text(stringResource(R.string.pl_spot_count, details.size), fontSize = 13.sp, fontWeight = FontWeight.Bold)
    Column(Modifier.fillMaxWidth().heightIn(max = 132.dp).verticalScroll(rememberScrollState()).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        details.forEachIndexed { i, d ->
            // 이름이 제목과 같으면 되풀이하지 않고 설치 위치만, 주소가 서로 다르면 주소도 적는다.
            val parts = listOf(d.name.takeIf { it != hit.name }, d.note, d.address.takeIf { address.isEmpty() }).filter { !it.isNullOrEmpty() }
            Text("${i + 1}. " + parts.joinToString(" · ").ifEmpty { d.name }, fontSize = 13.sp)
        }
    }
}

/** 기기 위치(GPS) 설정이 켜져 있는지. 빠른 설정에서 켜고 끄는 것도 바로 따라간다. */
@Composable
internal fun rememberGpsProviderOn(): Boolean {
    val app = LocalApp.current
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(app.location.gpsEnabled()) }
    DisposableEffect(ctx) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: android.content.Intent) { on = app.location.gpsEnabled() }
        }
        androidx.core.content.ContextCompat.registerReceiver(
            ctx, receiver, android.content.IntentFilter(android.location.LocationManager.PROVIDERS_CHANGED_ACTION),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        on = app.location.gpsEnabled()
        onDispose { runCatching { ctx.unregisterReceiver(receiver) } }
    }
    return on
}

private fun openLocationSettings(ctx: android.content.Context) {
    runCatching {
        ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** 경로를 맞출 때 위에서 비워 둘 높이(검색줄과 분류 칩). */
private const val ROUTE_FOLLOW_ZOOM = 18
