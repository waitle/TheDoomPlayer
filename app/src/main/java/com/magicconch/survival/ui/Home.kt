package com.magicconch.survival.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Cottage
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.MedicalServices
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sos
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WrongLocation
import com.magicconch.survival.ui.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.LocalContentColor
import androidx.compose.foundation.background
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.magicconch.survival.ui.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.llm.ModelManager
import com.magicconch.survival.location.Geo
import com.magicconch.survival.location.VerticalText
import com.magicconch.survival.mesh.RoomKind
import com.magicconch.survival.tools.ToolMenu
import com.magicconch.survival.tools.label
import com.magicconch.survival.tools.SupplyLogic
import com.magicconch.survival.tools.toolTiles
import kotlinx.coroutines.delay

/** 앱 전체가 모아 온 배터리 상태(잔여 시간 포함). */
@Composable
internal fun rememberBattery(): com.magicconch.survival.beacon.BatteryState {
    val s by LocalApp.current.battery.state.collectAsStateWithLifecycle()
    return s
}

@Composable
internal fun formatMinutes(min: Int): String =
    if (min >= 60) stringResource(R.string.hm_dur_hm, min / 60, min % 60) else stringResource(R.string.hm_dur_m, min)

/**
 * 화면에 보이는 경과 시간이 멈춰 보이지 않게 주기적으로 갱신되는 현재 시각.
 * 화면이 보이는 동안만 돈다. 다른 기능이 CPU 를 깨워 둔 사이 안 보이는 화면이 계속 다시 그려지지 않게 하고, 다시 보이면 바로 맞춘다.
 */
@Composable
internal fun rememberNow(intervalMs: Long): Long {
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val now by produceState(System.currentTimeMillis(), intervalMs, lifecycle) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                value = System.currentTimeMillis()
                delay(intervalMs)
            }
        }
    }
    return now
}

@Composable
fun HomeScreen(onNav: (String) -> Unit, onAsk: (String) -> Unit) {
    // 무전 위젯은 무전 채널의 접속자를 듣는다. 홈에서 무전 화면으로 곧장 갈 때는 그 탐색을 무전 화면에 넘긴다.
    @Suppress("NAME_SHADOWING")
    val onNav: (String) -> Unit = { r -> if (r == "tool/walkie") com.magicconch.survival.walkie.openWalkieFromDash { onNav(r) } else onNav(r) }
    val app = LocalApp.current
    val ctx = LocalContext.current

    val fix by app.location.fix.collectAsStateWithLifecycle()
    // 모델 내려받기 진행률은 자주 바뀌지만 홈은 설치 여부만 본다. 진행률마다 홈 전체를 다시 그리지 않게 한다.
    val modelState = app.models.state.collectAsStateWithLifecycle()
    val modelMissing by remember {
        derivedStateOf { modelState.value.let { it is ModelManager.State.NotInstalled || it is ModelManager.State.Failed } }
    }
    val maps by app.maps.installed.collectAsStateWithLifecycle()
    val supplies by app.supplies.items.collectAsStateWithLifecycle()
    val rooms by app.mesh.rooms.collectAsStateWithLifecycle()
    // 모든 방의 메시지와 비콘 목록은 자주 바뀐다. 경고에 쓰는 결과가 같으면 홈을 다시 그리지 않게 State 로 넘긴다.
    val meshMessages = app.mesh.messages.collectAsStateWithLifecycle()
    val battery = rememberBattery()
    val now = rememberNow(30_000L)
    val beacons = app.beacon.sightings.collectAsStateWithLifecycle()
    BeaconListenWhileVisible()

    val f = fix
    val fixAge = f?.let { staleFixAgeMs(it.ageMs()) }
    val sunsetLeft = remember(now, f?.lat, f?.lon) { f?.let { Geo.minutesUntilSunset(it.lat, it.lon) } }
    // 오래된 내 위치로 계산한 거리와 방향은 사람을 엉뚱한 곳으로 보낼 수 있어 보여 주지 않는다.
    // 위치가 오래됐을 때는 나이가 그릴 때마다 달라진다. 그 나이를 열쇠로 쓰면 매번 새로 만들게 되므로 쓸 수 있는 위치만 열쇠로 둔다.
    val freshFix = f?.takeIf { fixAge == null }
    val sos by remember(rooms, now, freshFix, ctx) {
        derivedStateOf {
            unreadSos(rooms, meshMessages.value, now) { lat, lon ->
                freshFix?.let { Geo.formatDistance(Geo.distance(it.lat, it.lon, lat, lon)) + " " + Geo.cardinal(ctx, Geo.bearing(it.lat, it.lon, lat, lon)) }
            }
        }
    }
    // 밀어 치운 비상채널 경고는 새 메시지가 올 때까지 다시 띄우지 않는다.
    val sosKey = sos?.let { HomeDismissals.sosKey(it.roomId, it.lastAt) }
    val shownSos = sos?.takeUnless { sosKey != null && HomeDismissals.isDismissed(sosKey) }
    val alerts = homeAlerts(
        HomeSnapshot(
            sos = shownSos,
            batteryPercent = battery.percent,
            charging = battery.charging,
            minutesToSunset = sunsetLeft,
            unreadMessages = rooms.filter { it.room.kind == RoomKind.DM || it.room.kind == RoomKind.GROUP }.sumOf { it.unread },
            modelMissing = modelMissing,
            mapMissing = maps.isEmpty(),
            expiringSupplies = app.prefs.supplyExpiryDays.toLong().let { days -> supplies.count { SupplyLogic.isExpiring(it, days = days) } },
            lowSupplies = supplies.count { SupplyLogic.isLow(it) },
        ),
    )

    // 태블릿에서도 홈 전체가 한 위젯 격자다. 지도·상황·메신저·무전도 위젯이라 휴대폰처럼 넣고 빼고 옮기고 크기를 바꾼다.
    val wide = isWideScreen()
    val cols = rememberHomeColumns()
    val slots = HomeLayouts.get(app.prefs, cols, wide)
    val editing = HomeEdit.editing
    var adding by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled = editing) { HomeEdit.editing = false }

    val main: @Composable (Modifier) -> Unit = { modifier ->
        Column(
            modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.app_name), fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                IconButton(onClick = { onNav("tool/readiness") }) {
                    Icon(Icons.Default.FactCheck, stringResource(R.string.tool_readiness))
                }
                IconButton(onClick = { HomeEdit.editing = !editing }) {
                    Icon(Icons.Default.Dashboard, stringResource(R.string.hg_edit_cd), tint = if (editing) MaterialTheme.colorScheme.primary else LocalContentColor.current)
                }
                IconButton(onClick = { onNav("settings") }) { Icon(Icons.Default.Settings, stringResource(R.string.hm_settings_cd)) }
            }
            if (editing) HomeEditBar(onAdd = { adding = true }, onReset = { confirmReset = true }, onDone = { HomeEdit.editing = false })

            // 급하지 않은 안내가 작은 화면에서 위젯을 밀어내지 않도록 위젯 아래에 둔다.
            val (notices, urgent) = alerts.partition { it.level == AlertLevel.INFO }
            urgent.forEach { a ->
                // 비상채널 경고는 X 나 옆으로 밀어서 치울 수 있다.
                if (a.sos != null && sosKey != null) DismissableAlert(sosKey) { AlertCard(a, onDismiss = { HomeDismissals.dismiss(sosKey) }) { onNav(a.route) } }
                else AlertCard(a) { onNav(a.route) }
            }
            BeaconSosAlert(beacons, now, f, onNav)
            val setupNotice = notices.firstOrNull { it.route == "tool/readiness" }
            setupNotice?.let { a -> AlertCard(a) { onNav(a.route) } }

            if (slots.isEmpty() && !editing) {
                OutlinedButton(onClick = { HomeEdit.editing = true; adding = true }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.hg_empty)) }
            }
            HomeGrid(slots, cols, editing, onChange = { HomeLayouts.set(app.prefs, cols, wide, it) }) { slot, w, h ->
                HomeWidgetContent(slot, w, h, onNav, onAsk)
            }

            notices.filterNot { it == setupNotice }.forEach { a -> AlertCard(a) { onNav(a.route) } }
            Spacer(Modifier.height(4.dp))
        }
    }
    // 작은 화면에서 위젯이 가려지지 않게 하단 고정 영역의 높이를 아낀다. 태블릿은 폭이 넉넉해 비콘과 구조 신호를 한 줄에 나란히 둔다.
    Column(Modifier.fillMaxSize().imePadding()) {
        main(Modifier.weight(1f))
        if (wide) Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f).tourTarget(TourTarget.BEACON)) { BeaconQuickRow { onNav("tool/beacon") } }
            Box(Modifier.weight(1f).tourTarget(TourTarget.SOS)) { SosAction { onNav("tool/sos") } }
        } else Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.tourTarget(TourTarget.BEACON)) { BeaconQuickRow { onNav("tool/beacon") } }
            Box(Modifier.tourTarget(TourTarget.SOS)) { SosAction { onNav("tool/sos") } }
        }
    }

    if (adding) AddWidgetDialog(
        present = slots.map { it.widget }.toSet(),
        onPick = { w -> HomeLayouts.set(app.prefs, cols, wide, HomeLayout.add(slots, w, cols, wide)); adding = false },
        onDismiss = { adding = false },
    )
    if (confirmReset) AlertDialog(
        onDismissRequest = { confirmReset = false },
        title = { Text(stringResource(R.string.hg_reset)) },
        text = { Text(stringResource(R.string.hg_reset_confirm)) },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { HomeLayouts.reset(app.prefs, cols, wide); confirmReset = false }) { Text(stringResource(R.string.hg_reset)) } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmReset = false }) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** 홈 격자의 칸 수. 홈 본문이 놓이는 폭(좌우 여백 뺀)과 글자 배율로 정한다. 설정의 홈 구성도 같은 값을 쓴다. */
@Composable
fun rememberHomeColumns(): Int {
    val conf = androidx.compose.ui.platform.LocalConfiguration.current
    val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    val wide = Tablet.isWide(conf.screenWidthDp, conf.screenHeightDp)
    val columnWidthDp = if (wide) Tablet.homeWidthDp(conf.screenWidthDp) else conf.screenWidthDp
    return HomeLayout.columnsFor(columnWidthDp - 28, fontScale)
}

/**
 * 주변 SOS 비콘 경고. 비콘 목록은 스캔마다 바뀌므로 여기서만 읽어, 바뀔 때 홈 전체가 아니라 이 칸만 다시 그린다.
 * SOS 가 아닌 비콘의 변화로는 다시 그리지 않는다.
 */
@Composable
private fun BeaconSosAlert(beacons: androidx.compose.runtime.State<List<com.magicconch.survival.beacon.Sighting>>, now: Long, f: com.magicconch.survival.location.Fix?, onNav: (String) -> Unit) {
    val beaconSos by remember(beacons) { derivedStateOf { beacons.value.filter { it.type == com.magicconch.survival.beacon.BeaconType.SOS } } }
    val beaconKey = HomeDismissals.beaconKey(beaconSos.map { it.id.toString() })
    if (beaconSos.isNotEmpty() && !HomeDismissals.isDismissed(beaconKey)) {
        val first = beaconSos.first()
        val fixAge = f?.let { staleFixAgeMs(it.ageMs()) }
        DismissableAlert(beaconKey) {
            AlertCard(
                HomeAlert(
                    AlertLevel.DANGER,
                    R.string.hm_beacon_sos,
                    "map",
                ),
                titleText = if (beaconSos.size > 1) stringResource(R.string.hm_beacon_sos_many, beaconSos.size) else null,
                detailText = sightingTitle(first) + " · " + sightingDetail(first, now, f?.takeIf { fixAge == null }?.let { it.lat to it.lon }),
                onDismiss = { HomeDismissals.dismiss(beaconKey) },
            ) { onNav("map") }
        }
    }
}

/** 옆으로 밀어 치울 수 있는 경고. 끝까지 밀면 [key] 를 치운 것으로 남긴다. */
@Composable
private fun DismissableAlert(key: String, content: @Composable () -> Unit) {
    val state = androidx.compose.material3.rememberSwipeToDismissBoxState()
    androidx.compose.runtime.LaunchedEffect(state.currentValue) {
        if (state.currentValue != androidx.compose.material3.SwipeToDismissBoxValue.Settled) HomeDismissals.dismiss(key)
    }
    androidx.compose.material3.SwipeToDismissBox(state = state, backgroundContent = {}) { content() }
}

/**
 * 제어 대시보드. 배터리·GPS·메신저·해 질 때까지 네 칸이다. 칸을 짧게 누르면 그 기능을 켜고 끄고, 길게 누르면 해당 화면으로 간다.
 * [twoRows] 면 두 칸씩 두 줄로 놓는다(좁고 높은 위젯).
 */
@Composable
internal fun ControlDashboard(onNav: (String) -> Unit, twoRows: Boolean, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val gate = rememberLocGate()
    val granted by gate.granted
    val fix by app.location.fix.collectAsStateWithLifecycle()
    val mesh by app.mesh.status.collectAsStateWithLifecycle()
    val battery = rememberBattery()
    val saverOn by app.power.active.collectAsStateWithLifecycle()
    val saverManual by app.power.manual.collectAsStateWithLifecycle()
    val gpsWanted by app.location.enabled.collectAsStateWithLifecycle()
    val needBtPermission = stringResource(R.string.ms_toast_need_bt_permission)
    val meshPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        if (requiredMeshGranted(ctx)) app.mesh.setEnabled(true) else ctx.toast(needBtPermission)
    }
    val now = rememberNow(30_000L)
    val f = fix
    // 홈은 위치를 받지 않는다. 권한과 GPS 켜짐 여부만 읽어 보여 주고, 화면으로 돌아올 때마다 다시 확인한다.
    var permOk by remember { mutableStateOf(granted) }
    var gpsOn by remember { mutableStateOf(app.location.gpsEnabled()) }
    androidx.compose.runtime.LaunchedEffect(granted) { if (granted) permOk = true }
    LifecycleResumeEffect(Unit) {
        permOk = androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.ACCESS_FINE_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        gpsOn = app.location.gpsEnabled()
        onPauseOrDispose { }
    }
    val sunsetLeft = remember(now, f?.lat, f?.lon) { f?.let { Geo.minutesUntilSunset(it.lat, it.lon) } }

    val cells: List<@Composable (Modifier) -> Unit> = listOf(
        { m ->
            val low = battery.percent in 0..20 && !battery.charging
            StatusCell(
                if (battery.percent >= 0) "${battery.percent}%" else "-",
                if (saverOn) stringResource(R.string.set_saver)
                else battery.remainingText?.resolve(ctx) ?: stringResource(if (battery.charging) R.string.hm_status_charging else R.string.hm_status_battery),
                if (low) Sos else if (saverOn) Amber else null,
                m,
                onLongClick = { onNav("article/battery") },
            ) {
                app.power.setManual(!saverManual)
                ctx.tick()
            }
        },
        { m ->
            val gpsActive = permOk && gpsOn && gpsWanted
            val gps = when {
                !permOk -> stringResource(R.string.hm_gps_need_perm)
                gpsActive -> stringResource(R.string.hm_gps_on)
                else -> stringResource(R.string.hm_gps_off)
            }
            StatusCell(gps, "GPS", if (!gpsActive) Amber else null, m, onLongClick = { onNav("locate") }) {
                when {
                    !permOk -> gate.request()
                    gpsActive -> app.location.setEnabled(false)
                    else -> {
                        app.location.setEnabled(true)
                        // 기기의 위치 설정은 앱이 바꿀 수 없어 설정 화면을 열어 준다.
                        if (!gpsOn) runCatching {
                            ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }
                }
                ctx.tick()
            }
        },
        { m ->
            val meshValue = meshCellValue(mesh.enabled, mesh.links, mesh.problem, mesh.ready)
            val meshText = meshValue.count?.let { stringResource(meshValue.res, it) } ?: stringResource(meshValue.res)
            StatusCell(meshText, stringResource(R.string.hm_mesh_label), if (meshValue.res == R.string.hm_mesh_problem) Amber else null, m, onLongClick = { onNav("tool/mesh") }) {
                when {
                    mesh.enabled -> app.mesh.setEnabled(false)
                    requiredMeshGranted(ctx) -> app.mesh.setEnabled(true)
                    else -> meshPermission.launch(meshPermissions())
                }
                ctx.tick()
            }
        },
        { m ->
            val sunset = when {
                sunsetLeft == null -> "-"
                sunsetLeft < 0 -> stringResource(R.string.hm_sunset_passed_value)
                else -> formatMinutes(sunsetLeft)
            }
            val sunsetLabel = stringResource(if (sunsetLeft != null && sunsetLeft < 0) R.string.hm_sunset_passed else R.string.hm_sunset_left)
            StatusCell(sunset, sunsetLabel, if (sunsetLeft != null && sunsetLeft in 0..30) Amber else null, m, onLongClick = null) {
                onNav("article/shelter-site")
            }
        },
    )
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        cells.chunked(if (twoRows) 2 else 4).forEach { row ->
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { cell -> cell(Modifier.weight(1f).fillMaxHeight()) }
            }
        }
    }
}

/** "지금 무슨 일인가요?" 와 네 가지 상황 버튼. 가이드 검색 칸을 누르면 그 아래에 나온다. */
@Composable
fun SituationBlock(onNav: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.hm_home_prompt), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        SituationTiles(onNav)
    }
}

/** 네 가지 상황 버튼(다침·재난·길 잃음·고립). [fill] 이면 두 줄이 [modifier] 의 높이를 나눠 채운다. */
@Composable
internal fun SituationTiles(onNav: (String) -> Unit, modifier: Modifier = Modifier, fill: Boolean = false) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val modeChangeFailed = stringResource(R.string.dm_failed)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val rowMod = if (fill) Modifier.fillMaxWidth().weight(1f) else Modifier
        val tile = if (fill) Modifier.fillMaxHeight() else Modifier
        Row(rowMod, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SituationTile(stringResource(R.string.hm_sit_injury_title), Icons.Default.MedicalServices, Modifier.weight(1f).then(tile)) { onNav("situation/injury") }
            SituationTile(stringResource(R.string.hm_sit_disaster_title), Icons.Default.Warning, Modifier.weight(1f).then(tile)) {
                if (!app.disasterState.activate()) ctx.toast(modeChangeFailed)
                onNav("situation/disaster")
            }
        }
        Row(rowMod, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SituationTile(stringResource(R.string.hm_sit_lost_title), Icons.Default.WrongLocation, Modifier.weight(1f).then(tile)) { onNav("situation/lost") }
            SituationTile(stringResource(R.string.hm_sit_isolated_title), Icons.Default.Cottage, Modifier.weight(1f).then(tile)) { onNav("situation/isolated") }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun StatusCell(value: String, label: String, tint: Color?, modifier: Modifier, onLongClick: (() -> Unit)?, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier.clip(RoundedCornerShape(12.dp)).combinedClickable(onLongClick = onLongClick, onClick = onClick),
    ) {
        Column(
            Modifier.padding(vertical = 6.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Text(value, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = tint ?: MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 홈 경고 한 칸. [onDismiss] 가 있으면 오른쪽 위에 닫기(X) 버튼을 둔다. */
@Composable
private fun AlertCard(a: HomeAlert, titleText: String? = null, detailText: String? = null, onDismiss: (() -> Unit)? = null, onClick: () -> Unit) {
    val title = titleText ?: a.titleArg?.let { stringResource(a.titleRes, it) } ?: stringResource(a.titleRes)
    val detail = detailText ?: a.detailRes?.let { stringResource(it) } ?: a.sos?.let { sosDetail(it) }.orEmpty()
    val (container, accent) = when (a.level) {
        AlertLevel.DANGER -> Sos.copy(alpha = 0.25f) to Sos
        AlertLevel.WARNING -> Amber.copy(alpha = 0.16f) to Amber
        AlertLevel.INFO -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurface
    }
    // 밀어 치울 때 뒤가 비쳐 보이지 않게 반투명 색을 화면 바탕 위에 겹쳐 칠한다.
    Surface(onClick = onClick, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.background(container), verticalAlignment = Alignment.Top) {
            Column(
                Modifier.weight(1f).padding(start = 14.dp, end = if (onDismiss != null) 0.dp else 14.dp, top = 10.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = accent)
                Text(detail, fontSize = 13.sp, maxLines = 4)
            }
            if (onDismiss != null) IconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, stringResource(R.string.hg_dismiss), tint = accent)
            }
        }
    }
}

@Composable
private fun SituationTile(label: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.heightIn(min = 60.dp),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
            Icon(icon, null, Modifier.size(26.dp))
            Text(label, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * 도구 탭을 거치지 않고 바로 여는 도구 칸. 한 줄의 칸 수는 위젯 폭([widthDp])과 글자 배율로, 줄 수는 위젯 높이([rows])로 정해진다.
 * 설정의 도구 순서·숨김을 따르고, 칸을 길게 눌러 그 칸의 도구를 직접 고를 수 있다.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun QuickToolRow(widthDp: Int, rows: Int, onNav: (String) -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val app = LocalApp.current
    val prefs = app.prefs
    val all = remember(ctx) { toolTiles(ctx).associateBy { it.route } }
    val disaster by app.disasterMode.active.collectAsStateWithLifecycle()
    var custom by remember { mutableStateOf(prefs.homeSlots) }
    var pickFor by remember { mutableStateOf<Int?>(null) }
    val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    // 한 칸짜리 좁은 위젯에서도 도구 하나는 들어가게 한다. 칸 하나는 최소 100dp, 넓으면 한 줄에 최대 8칸.
    val perRow = ((widthDp / fontScale.coerceAtLeast(1f)) / 100f).toInt().coerceIn(1, 8)
    val configuredOrder = prefs.toolOrder
    val configuredGroups = prefs.toolGroupOrder
    val hidden = prefs.toolHidden
    val routes = remember(all, custom, disaster, perRow, rows, configuredOrder, configuredGroups, hidden) {
        val ordered = if (configuredOrder.isEmpty() && configuredGroups.isEmpty()) {
            val default = if (disaster) EMERGENCY_QUICK_TOOLS else EVERYDAY_QUICK_TOOLS
            ToolMenu.ordered(default, all.keys.toList())
        } else {
            com.magicconch.survival.tools.ToolGroup.arrange(
                ToolMenu.ordered(configuredOrder, all.keys.toList()), com.magicconch.survival.tools.ToolGroup.ordered(configuredGroups),
            )
        }
        ToolMenu.homeSlots(ordered, hidden, custom, all.keys, perRow * rows)
    }
    if (routes.isEmpty()) return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        routes.chunked(perRow).forEachIndexed { rowIndex, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f).fillMaxWidth()) {
                row.forEachIndexed { col, route ->
                    val t = all.getValue(route)
                    val slot = rowIndex * perRow + col
                    val shape = RoundedCornerShape(14.dp)
                    Surface(
                        // 어두운(완전 검정) 화면에서는 가장자리 선 없이 아이콘과 이름만 보인다.
                        shape = shape, color = saverFill(MaterialTheme.colorScheme.surfaceVariant),
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f).fillMaxHeight().clip(shape).combinedClickable(
                            onLongClick = { ctx.tick(40); pickFor = slot },
                            onClick = { onNav(t.route) },
                        ),
                    ) {
                        Column(
                            Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                        ) {
                            Icon(t.icon, null, Modifier.size(24.dp), tint = t.tint)
                            // 360dp 폭에서 긴 단어 하나(독일어·러시아어 등)가 글자 단위로 끊기지 않게 하이픈으로 나눈다.
                            Text(stringResource(t.title), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                style = LocalTextStyle.current.copy(hyphens = Hyphens.Auto))
                        }
                    }
                }
                // 마지막 줄이 모자라도 칸 너비가 같게 남는 자리를 비워 둔다.
                repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        // 도구가 줄 수보다 적으면 남는 줄을 비워 칸 높이를 고르게 둔다.
        repeat(rows - (routes.size + perRow - 1) / perRow) { Spacer(Modifier.weight(1f)) }
    }
    val slot = pickFor
    if (slot != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pickFor = null },
            title = { Text(stringResource(R.string.hm_slot_pick_title)) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    all.values.forEach { t ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                custom = ToolMenu.withSlot(custom, slot, t.route).also { prefs.homeSlots = it }
                                pickFor = null
                            }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(t.icon, null, Modifier.size(24.dp), tint = t.tint)
                            Text(stringResource(t.title), fontSize = 15.sp)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                Row {
                    androidx.compose.material3.TextButton(onClick = {
                        custom = ToolMenu.withSlot(custom, slot, "").also { prefs.homeSlots = it }
                        pickFor = null
                    }) { Text(stringResource(R.string.hm_slot_reset)) }
                    androidx.compose.material3.TextButton(onClick = { pickFor = null }) { Text(stringResource(android.R.string.cancel)) }
                }
            },
        )
    }
}

private val EVERYDAY_QUICK_TOOLS = listOf(
    "tool/supplies", "tool/family", "tool/compass", "tool/checkin", "tool/drill", "tool/checklist",
)

private val EMERGENCY_QUICK_TOOLS = listOf(
    "tool/family", "tool/team", "tool/compass", "tool/medical", "tool/walkie", "tool/radar",
)

/** 일지 작성 버튼과 달력 보기 버튼. 오늘 쓴 일지가 있으면 개수를, 없으면 아직 안 썼다고 알려 준다. */
@Composable
internal fun DiaryRow(onNav: (String) -> Unit, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val diary by app.diary.entries.collectAsStateWithLifecycle()
    val now = rememberNow(60_000L)
    val todayKey = remember(now) { java.time.LocalDate.now().toString() }
    val todayCount = diary.count { it.date == todayKey }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = modifier) {
        Surface(
            onClick = { onNav("tool/diary/write") }, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f).fillMaxHeight(),
        ) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.EditNote, null, Modifier.size(28.dp), tint = Amber)
                Column(Modifier.padding(start = 10.dp)) {
                    Text(stringResource(R.string.dy_home_write), fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (todayCount > 0) stringResource(R.string.dy_home_today_count, todayCount) else stringResource(R.string.dy_home_today_none),
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Surface(
            onClick = { onNav("tool/diary") }, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurface, modifier = Modifier.width(56.dp).fillMaxHeight(),
        ) {
            Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.CalendarMonth, stringResource(R.string.dy_home_calendar_cd)) }
        }
    }
}

/** AI 어시스턴트에 바로 묻는 칸. */
@Composable
internal fun AskField(onAsk: (String) -> Unit, modifier: Modifier = Modifier) {
    var text by rememberSaveable { mutableStateOf("") }
    fun submit() {
        val q = text.trim()
        if (q.isNotEmpty()) {
            text = ""
            onAsk(q)
        }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text(stringResource(R.string.hm_ask_hint), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { submit() }),
            trailingIcon = { IconButton(onClick = { submit() }) { Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.hm_ask_cd)) } },
        )
    }
}

/**
 * 구조 신호 버튼. 누르면 구조 신호 화면을 열고, 길게 누르면 손전등·화면·사이렌을 바로 모두 켠 뒤 연다.
 * 신호가 나가는 중이면 그렇게 적어, 다른 화면에 있다가 돌아와도 켜 둔 것을 잊지 않게 한다.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SosAction(onOpen: () -> Unit) {
    val ctx = LocalContext.current
    val active = com.magicconch.survival.tools.SosSignal.active
    val shape = RoundedCornerShape(16.dp)
    // 완전 검정 화면에서는 안쪽을 검정으로 비우고 빨간 테두리와 글자로 보인다.
    val outlined = AppLook.outlined
    Surface(
        shape = shape, color = if (outlined) Color.Black else Sos, contentColor = if (outlined) Sos else Color.White,
        border = if (outlined) androidx.compose.foundation.BorderStroke(2.dp, Sos) else null,
        modifier = Modifier.fillMaxWidth().heightIn(min = 76.dp).clip(shape).combinedClickable(
            onLongClick = {
                if (!com.magicconch.survival.tools.SosSignal.active) com.magicconch.survival.tools.SosSignal.startAll(ctx)
                ctx.tick(80)
                onOpen()
            },
            onClick = onOpen,
        ),
    ) {
        // 버튼이 최소 높이보다 커져도 아이콘과 글자가 위로 붙지 않고 가로·세로 모두 가운데에 오게 한다.
        Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
            Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Sos, null, Modifier.size(32.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(if (active) R.string.ux_home_sos_active else R.string.hm_sos_action),
                    fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun BottomAction(label: String, icon: ImageVector, container: Color, content: Color, modifier: Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(16.dp), color = container, contentColor = content, modifier = modifier.heightIn(min = 56.dp)) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 10.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null)
            Spacer(Modifier.width(6.dp))
            Text(label, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
        }
    }
}

/** 전화 연결과 구조대에 읽어줄 위치 문장. 위치를 못 잡아도 전화는 할 수 있어야 한다. */
@Composable
fun LocateContent(onOpenArticle: (String) -> Unit) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val gate = rememberLocGate()
    val granted by gate.granted
    TrackLocation("locate", 5_000L, enabled = granted)
    val fix by app.location.fix.collectAsStateWithLifecycle()
    val sats by app.location.satellites.collectAsStateWithLifecycle()
    // 경로를 기록하는 중이면 기압으로 잰 지면 기준 높이(지상·지하 몇 m)를 구조대에 함께 알린다.
    val vertical by app.tracks.vertical.collectAsStateWithLifecycle()
    val now = rememberNow(10_000L)
    val clipLabel = stringResource(R.string.hm_locate_clip_label)

    InfoCard {
        val f = fix
        if (!granted) {
            Text(stringResource(R.string.hm_locate_need_perm), fontSize = 14.sp)
            Button(onClick = gate.request) { Text(stringResource(R.string.hm_locate_allow)) }
        } else if (f == null) {
            Text(stringResource(if (app.location.gpsEnabled()) R.string.hm_locate_searching else R.string.hm_locate_gps_off), fontSize = 14.sp)
        } else {
            val age = staleFixAgeMs(f.ageMs())
            val height = vertical?.takeIf { it.grounded && kotlin.math.abs(it.rel) >= VerticalText.LEVEL_M }?.let { VerticalText.height(ctx.resources, it) }
            val sentence = Geo.rescueSentence(ctx, f.lat, f.lon, f.accuracy.takeIf { it >= 0 }, f.alt, age) +
                (height?.let { " " + stringResource(R.string.vt_rescue, it) } ?: "")
            if (age != null) {
                Text(stringResource(R.string.hm_locate_stale, stringResource(age.res, age.value)), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Amber)
            }
            Text(Geo.formatCoord(f.lat, f.lon, app.prefs.coordDms), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            com.magicconch.survival.location.GridRef.toKoreanGrid(f.lat, f.lon)?.let { LabelValue(stringResource(R.string.ln_kgrid), it) }
            com.magicconch.survival.location.GridRef.toMgrs(f.lat, f.lon)?.let { LabelValue("MGRS", it) }
            LabelValue(stringResource(R.string.hm_locate_accuracy), if (f.accuracy >= 0) "±${f.accuracy.toInt()} m" else stringResource(R.string.hm_locate_unknown))
            LabelValue(stringResource(R.string.hm_locate_altitude), "${f.alt.toInt()} m")
            height?.let { LabelValue(stringResource(R.string.vt_title), it) }
            LabelValue(stringResource(R.string.hm_locate_satellites), "${sats.first}/${sats.second}")
            Text(stringResource(R.string.hm_locate_sentence), fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(top = 6.dp))
            Text(sentence, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { ctx.copyText(clipLabel, sentence) }) { Text(stringResource(R.string.hm_locate_copy)) }
                OutlinedButton(onClick = { ctx.composeSms("$sentence https://maps.google.com/?q=${f.lat},${f.lon}") }) { Text(stringResource(R.string.hm_locate_sms)) }
                OutlinedButton(onClick = { ctx.shareText("$sentence https://maps.google.com/?q=${f.lat},${f.lon}") }) { Text(stringResource(R.string.hm_locate_share)) }
            }
        }
    }

    SectionTitle(stringResource(R.string.hm_locate_call))
    val em = com.magicconch.survival.tools.rememberEmergency()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val colors = ButtonDefaults.buttonColors(containerColor = Sos, contentColor = Color.White)
        em.lines.forEachIndexed { i, line ->
            // 한국 번호는 이미 번역된 문구를 그대로 쓰고, 다른 나라는 번호와 맡은 일을 조합한다.
            val label = KR_CALL_LABELS[line.number]?.takeIf { em.country == "KR" }?.let { stringResource(it) } ?: line.label(ctx)
            if (i == 0) Button(onClick = { ctx.dial(line.number) }, colors = colors, modifier = Modifier.weight(1f)) { Text(label) }
            else OutlinedButton(onClick = { ctx.dial(line.number) }, modifier = Modifier.weight(1f)) { Text(label) }
        }
    }
    if (!em.known) Text(stringResource(R.string.em_unknown_note), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedButton(onClick = { onOpenArticle("contact-119") }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.hm_locate_report_tips)) }
}

/** 받은 SOS 본문. 보낸 사람·경과·위치·미확인 표시는 [sosMeta] 순서대로 " · " 로 잇는다. */
@Composable
private fun sosDetail(sos: SosSignal): String {
    val ctx = LocalContext.current
    val res = LocalResources.current
    val meta = sosMeta(sos).joinToString(" · ") {
        when (it) {
            is SosMeta.Literal -> it.text
            is SosMeta.Res -> if (it.arg != null) res.getString(it.res, it.arg) else res.getString(it.res)
        }
    }
    return if (sos.text.isBlank()) meta else "${sos.text}\n$meta"
}

private val KR_CALL_LABELS = mapOf("119" to R.string.hm_locate_call_119, "112" to R.string.hm_locate_call_112, "122" to R.string.hm_locate_call_122)
