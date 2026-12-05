package com.magicconch.survival.ui

import android.Manifest; import android.content.Intent; import android.os.Build; import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts; import androidx.compose.foundation.background; import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*; import androidx.compose.foundation.shape.RoundedCornerShape; import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*; import androidx.compose.material3.*; import androidx.compose.runtime.*; import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color; import androidx.compose.ui.platform.LocalContext; import androidx.compose.ui.text.font.FontWeight; import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView; import androidx.core.content.*; import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.location.*; import com.magicconch.survival.map.MapController; import org.mapsforge.core.model.LatLong

private const val BACK = "\u0000back" // target: 웨이포인트 id 또는 되돌아가기

@Composable
private fun ListRow(title: String, sub: String?, actions: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            if (sub != null) Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        actions()
    }
@Composable
private fun RowScope.BarButton(text: String, color: Color = Color.Unspecified, onClick: () -> Unit) =
    FilledTonalButton(onClick, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp)) { Text(text, fontSize = 13.sp, color = color) }
@Composable
private fun Panel(modifier: Modifier, alpha: Long, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.background(Color(alpha shl 24), RoundedCornerShape(12.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
@Composable
private fun Btn(text: String, outlined: Boolean = false, onClick: () -> Unit) =
    if (outlined) OutlinedButton(onClick) { Text(text) } else TextButton(onClick) { Text(text) }

@Composable
fun MapScreen(onOpenSettings: () -> Unit) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val gate = rememberLocGate()
    val granted by gate.granted
    TrackLocation("map", 2_000L, enabled = granted)
    val fix by app.location.fix.collectAsStateWithLifecycle()
    val installed by app.maps.installed.collectAsStateWithLifecycle()
    val waypoints by app.waypoints.items.collectAsStateWithLifecycle()
    val track by app.tracks.points.collectAsStateWithLifecycle()
    val recording by app.tracks.recording.collectAsStateWithLifecycle()
    val dms = app.prefs.coordDms
    val hint = MaterialTheme.colorScheme.onSurfaceVariant
    var pending by remember { mutableStateOf<LatLong?>(null) }
    var target by remember { mutableStateOf<String?>(null) }
    var follow by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf("") }
    var centered by remember { mutableStateOf(false) }
    val controller = remember { MapController(ctx).apply { onLongPress = { pending = it }; onTapWaypoint = { target = it } } }
    DisposableEffect(Unit) { onDispose { controller.destroy() } }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { TrackService.start(ctx) }
    LaunchedEffect(installed) {
        controller.setMaps(installed)
        if (!centered) app.location.fix.value.let { f ->
            controller.moveTo(f?.let { LatLong(it.lat, it.lon) } ?: controller.mapCenter() ?: LatLong(37.5665, 126.9780), if (f != null) 15 else 9)
            centered = true
        }
    }
    LaunchedEffect(fix, follow) { controller.updateMe(fix); fix?.let { if (follow) controller.moveTo(LatLong(it.lat, it.lon)) } }
    LaunchedEffect(waypoints) { controller.updateWaypoints(waypoints) }
    LaunchedEffect(track) { controller.updateTrack(track) }
    val back = remember(fix, track, target) { fix?.takeIf { target == BACK }?.let { Backtrack.guide(it, track) } }
    val tgtWp = waypoints.firstOrNull { it.id == target }
    LaunchedEffect(fix, tgtWp, back) {
        controller.updateTargetLine(fix, tgtWp?.let { LatLong(it.lat, it.lon) } ?: back?.let { LatLong(it.targetLat, it.targetLon) })
    }
    fun goTo(lat: Double, lon: Double) { controller.moveTo(LatLong(lat, lon)); follow = false }
    fun dirText(d: Double, b: Double) = "${Geo.formatDistance(d)} · ${Geo.cardinal(b)}쪽 (${b.toInt()}°)"
    fun dirTo(lat: Double, lon: Double) = fix?.let { dirText(Geo.distance(it.lat, it.lon, lat, lon), Geo.bearing(it.lat, it.lon, lat, lon)) }
    fun addWp(name: String, lat: Double, lon: Double, alt: Double, type: String = "기본") { target = app.waypoints.add(name, lat, lon, alt, type).id }
    val close = { dialog = "" }

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { controller.mapView }, modifier = Modifier.fillMaxSize())
        Panel(Modifier.align(Alignment.TopStart).padding(10.dp), 0xCC) {
            val f = fix
            when {
                !granted -> { Text("위치 권한 필요", fontSize = 13.sp); Btn("허용", onClick = gate.request) }
                f == null -> Text("GPS 찾는 중…", fontSize = 13.sp)
                else -> {
                    Text(Geo.formatCoord(f.lat, f.lon, dms), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text("±${f.accuracy.toInt()}m · ${f.alt.toInt()}m", fontSize = 11.sp, color = hint)
                }
            }
            if (recording) Text("● 경로 기록 중 (${track.size}점)", fontSize = 12.sp, color = Sos)
        }
        if (installed.isEmpty()) Panel(Modifier.align(Alignment.Center).padding(24.dp), 0xE6) {
            Text("오프라인 지도가 없습니다", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text("설정 → 오프라인 지도에서 지역을 받으면 인터넷 없이 고해상도로 확대·이동할 수 있습니다. 웨이포인트와 경로 기록은 지도 없이도 동작합니다.", fontSize = 13.sp)
            Button(onClick = onOpenSettings) { Text("지도 받으러 가기") }
        }
        Column(Modifier.align(Alignment.CenterEnd).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.End) {
            SmallFloatingActionButton(onClick = { controller.zoomBy(1) }) { Icon(Icons.Default.Add, "확대") }
            SmallFloatingActionButton(onClick = { controller.zoomBy(-1) }) { Icon(Icons.Default.Remove, "축소") }
            FloatingActionButton(onClick = {
                fix?.let { controller.moveTo(LatLong(it.lat, it.lon)); follow = !follow } ?: if (!granted) gate.request() else ctx.toast("아직 위치를 찾지 못했습니다")
            }, containerColor = if (follow) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant) { Icon(Icons.Default.MyLocation, "내 위치") }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (tgtWp != null || target == BACK) InfoCard(container = Color(0xE61B241E)) {
                Text(tgtWp?.let { "${WaypointTypes.emoji(it.type)} ${it.name}" } ?: "되돌아가기", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                (tgtWp?.let { dirTo(it.lat, it.lon) } ?: back?.let { "다음 지점까지 ${dirText(it.distance, it.bearing)}" })?.let { Text(it, fontSize = 15.sp, color = Amber) }
                Text(tgtWp?.let { Geo.formatCoord(it.lat, it.lon, dms) } ?: back?.let { "출발점까지 남은 거리 약 ${Geo.formatDistance(it.remainingToStart)}" }
                    ?: "기록된 경로가 부족합니다. 이동 전에 '경로 기록'을 켜 두세요.", fontSize = 12.sp, color = hint)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    tgtWp?.let { w -> Btn("지도에서 보기", true) { goTo(w.lat, w.lon) }; Btn("삭제", true) { app.waypoints.remove(w.id); target = null } }
                    Btn(if (tgtWp != null) "닫기" else "종료") { target = null }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                BarButton("📍저장") {
                    fix?.let { addWp("지점 ${waypoints.size + 1}", it.lat, it.lon, it.alt); ctx.toast("현재 위치를 저장했습니다") } ?: ctx.toast("위치를 찾는 중입니다")
                }
                BarButton(if (recording) "■ 기록종료" else "● 경로기록", if (recording) Sos else Color.Unspecified) {
                    when {
                        recording -> TrackService.stop(ctx)
                        !granted -> gate.request()
                        Build.VERSION.SDK_INT >= 33 -> notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) // 이미 허용이면 즉시 콜백 → 시작
                        else -> TrackService.start(ctx)
                    }
                }
                BarButton("↩ 되돌아가기") { target = if (target == BACK) null else BACK }
                BarButton("☰ 목록") { dialog = "list" }
            }
        }
    }

    pending?.let { ll ->
        var name by remember(ll) { mutableStateOf("지점 ${waypoints.size + 1}") }
        var type by remember(ll) { mutableStateOf("기본") }
        AlertDialog(onDismissRequest = { pending = null }, title = { Text("웨이포인트 추가") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(Geo.formatCoord(ll.latitude, ll.longitude, dms), fontSize = 13.sp)
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("이름") })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WaypointTypes.all.forEach { t -> FilterChip(type == t, { type = t }, { Text("${WaypointTypes.emoji(t)} $t", fontSize = 12.sp) }) }
                }
            }
        }, confirmButton = { Btn("저장") { addWp(name.ifBlank { "지점" }, ll.latitude, ll.longitude, 0.0, type); pending = null } },
            dismissButton = { Btn("취소") { pending = null } })
    }

    if (dialog == "list") AlertDialog(onDismissRequest = close, title = { Text("웨이포인트 · 경로") }, text = {
        Column {
            if (waypoints.isEmpty()) Text("저장된 지점이 없습니다. 지도를 길게 누르면 추가됩니다.", fontSize = 13.sp)
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(waypoints, key = { it.id }) { w ->
                    ListRow("${WaypointTypes.emoji(w.type)} ${w.name}", dirTo(w.lat, w.lon)) { Btn("안내") { target = w.id; goTo(w.lat, w.lon); close() } }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 10.dp)) {
                Btn("저장된 경로", true) { dialog = "tracks" }
                Btn("GPX 내보내기", true) {
                    app.tracks.exportGpx("track_" + java.text.SimpleDateFormat("yyyyMMdd_HHmm", java.util.Locale.US).format(java.util.Date()))?.let { file ->
                        val i = Intent(Intent.ACTION_SEND).setType("application/gpx+xml").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            .putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file))
                        ctx.startActivity(Intent.createChooser(i, "GPX 내보내기").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } ?: ctx.toast("내보낼 경로가 없습니다")
                }
            }
        }
    }, confirmButton = { Btn("닫기", onClick = close) })

    if (dialog == "tracks") {
        val files = remember { app.tracks.saved() }
        AlertDialog(onDismissRequest = close, title = { Text("저장된 경로") }, text = {
            LazyColumn {
                if (files.isEmpty()) item { Text("저장된 경로가 없습니다") }
                items(files, key = { it.name }) { f ->
                    ListRow(f.nameWithoutExtension, null) { Btn("보기") { app.tracks.load(f); close() }; Btn("삭제") { app.tracks.delete(f); close() } }
                }
            }
        }, confirmButton = { Btn("화면 지우기") { app.tracks.clearView(); close() } }, dismissButton = { Btn("닫기", onClick = close) })
    }
}
