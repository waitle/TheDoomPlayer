package com.magicconch.survival.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.location.Backtrack
import com.magicconch.survival.location.Geo
import com.magicconch.survival.location.TrackService
import com.magicconch.survival.location.WaypointTypes
import com.magicconch.survival.map.MapController
import org.mapsforge.core.model.LatLong
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private sealed interface Target {
    data object None : Target
    data class Wp(val id: String) : Target
    data object Back : Target
}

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

    var pending by remember { mutableStateOf<LatLong?>(null) }
    var target by remember { mutableStateOf<Target>(Target.None) }
    var follow by remember { mutableStateOf(false) }
    var showList by remember { mutableStateOf(false) }
    var showTracks by remember { mutableStateOf(false) }
    var centered by remember { mutableStateOf(false) }

    val controller = remember {
        MapController(ctx).also { c ->
            c.onLongPress = { ll -> pending = ll }
            c.onTapWaypoint = { id -> target = Target.Wp(id) }
        }
    }
    DisposableEffect(Unit) { onDispose { controller.destroy() } }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { TrackService.start(ctx) }

    LaunchedEffect(installed) {
        controller.setMaps(installed)
        if (!centered) {
            val f = app.location.fix.value
            val c = when {
                f != null -> LatLong(f.lat, f.lon)
                else -> controller.mapCenter() ?: LatLong(37.5665, 126.9780)
            }
            controller.moveTo(c, if (f != null) 15 else 9)
            centered = true
        }
    }
    LaunchedEffect(fix, follow) {
        controller.updateMe(fix)
        val f = fix
        if (follow && f != null) controller.moveTo(LatLong(f.lat, f.lon))
    }
    LaunchedEffect(waypoints) { controller.updateWaypoints(waypoints) }
    LaunchedEffect(track) { controller.updateTrack(track) }

    val back = remember(fix, track, target) { fix?.let { f -> if (target == Target.Back) Backtrack.guide(f, track) else null } }
    val tgtWp = (target as? Target.Wp)?.let { t -> waypoints.firstOrNull { it.id == t.id } }
    LaunchedEffect(fix, tgtWp, back) {
        val to = when {
            tgtWp != null -> LatLong(tgtWp.lat, tgtWp.lon)
            back != null -> LatLong(back.targetLat, back.targetLon)
            else -> null
        }
        controller.updateTargetLine(fix, to)
    }

    fun toggleRecord() {
        if (recording) { TrackService.stop(ctx); return }
        if (!granted) { gate.request(); return }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) else TrackService.start(ctx)
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { controller.mapView }, modifier = Modifier.fillMaxSize())

        // 상단 상태
        Column(Modifier.align(Alignment.TopStart).padding(10.dp).background(Color(0xCC000000), RoundedCornerShape(12.dp)).padding(10.dp)) {
            val f = fix
            if (!granted) {
                Text("위치 권한 필요", fontSize = 13.sp)
                TextButton(onClick = gate.request) { Text("허용") }
            } else if (f == null) Text("GPS 찾는 중…", fontSize = 13.sp)
            else {
                Text(Geo.formatCoord(f.lat, f.lon, app.prefs.coordDms), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text("±${f.accuracy.toInt()}m · ${f.alt.toInt()}m", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (recording) Text("● 경로 기록 중 (${track.size}점)", fontSize = 12.sp, color = Sos)
        }

        if (installed.isEmpty()) {
            Column(Modifier.align(Alignment.Center).padding(24.dp).background(Color(0xE6000000), RoundedCornerShape(16.dp)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("오프라인 지도가 없습니다", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("설정 → 오프라인 지도에서 지역을 받으면 인터넷 없이 고해상도로 확대·이동할 수 있습니다. 웨이포인트와 경로 기록은 지도 없이도 동작합니다.", fontSize = 13.sp)
                Button(onClick = onOpenSettings) { Text("지도 받으러 가기") }
            }
        }

        // 우측 버튼
        Column(Modifier.align(Alignment.CenterEnd).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.End) {
            SmallFloatingActionButton(onClick = { controller.zoomBy(1) }) { Icon(Icons.Default.Add, "확대") }
            SmallFloatingActionButton(onClick = { controller.zoomBy(-1) }) { Icon(Icons.Default.Remove, "축소") }
            FloatingActionButton(
                onClick = {
                    val f = fix
                    if (f == null) { if (!granted) gate.request() else ctx.toast("아직 위치를 찾지 못했습니다") }
                    else { controller.moveTo(LatLong(f.lat, f.lon)); follow = !follow }
                },
                containerColor = if (follow) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
            ) { Icon(Icons.Default.MyLocation, "내 위치") }
        }

        // 하단
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // 목표 정보
            val f = fix
            if (tgtWp != null) {
                InfoCard(container = Color(0xE61B241E)) {
                    Text("${WaypointTypes.emoji(tgtWp.type)} ${tgtWp.name}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    if (f != null) {
                        val d = Geo.distance(f.lat, f.lon, tgtWp.lat, tgtWp.lon)
                        val b = Geo.bearing(f.lat, f.lon, tgtWp.lat, tgtWp.lon)
                        Text("${Geo.formatDistance(d)} · ${Geo.cardinal(b)}쪽 (${b.toInt()}°)", fontSize = 15.sp, color = Amber)
                    }
                    Text(Geo.formatCoord(tgtWp.lat, tgtWp.lon, app.prefs.coordDms), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { controller.moveTo(LatLong(tgtWp.lat, tgtWp.lon)); follow = false }) { Text("지도에서 보기") }
                        OutlinedButton(onClick = { app.waypoints.remove(tgtWp.id); target = Target.None }) { Text("삭제") }
                        TextButton(onClick = { target = Target.None }) { Text("닫기") }
                    }
                }
            } else if (target == Target.Back) {
                InfoCard(container = Color(0xE61B241E)) {
                    Text("되돌아가기", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    if (back == null) Text("기록된 경로가 부족합니다. 이동 전에 '경로 기록'을 켜 두세요.", fontSize = 13.sp)
                    else {
                        Text("다음 지점까지 ${Geo.formatDistance(back.distance)} · ${Geo.cardinal(back.bearing)}쪽 (${back.bearing.toInt()}°)", fontSize = 15.sp, color = Amber)
                        Text("출발점까지 남은 거리 약 ${Geo.formatDistance(back.remainingToStart)}", fontSize = 12.sp)
                    }
                    TextButton(onClick = { target = Target.None }) { Text("종료") }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                FilledTonalButton(onClick = {
                    val ff = fix
                    if (ff == null) ctx.toast("위치를 찾는 중입니다") else {
                        val w = app.waypoints.add("지점 ${waypoints.size + 1}", ff.lat, ff.lon, ff.alt, "기본")
                        target = Target.Wp(w.id)
                        ctx.toast("현재 위치를 저장했습니다")
                    }
                }, modifier = Modifier.weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)) { Text("📍저장", fontSize = 13.sp) }
                FilledTonalButton(onClick = { toggleRecord() }, modifier = Modifier.weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)) {
                    Text(if (recording) "■ 기록종료" else "● 경로기록", fontSize = 13.sp, color = if (recording) Sos else Color.Unspecified)
                }
                FilledTonalButton(onClick = { target = if (target == Target.Back) Target.None else Target.Back }, modifier = Modifier.weight(1f),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)) { Text("↩ 되돌아가기", fontSize = 13.sp) }
                FilledTonalButton(onClick = { showList = true }, modifier = Modifier.weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)) { Text("☰ 목록", fontSize = 13.sp) }
            }
        }
    }

    // 길게 눌러 웨이포인트 추가
    pending?.let { ll ->
        var name by remember(ll) { mutableStateOf("지점 ${waypoints.size + 1}") }
        var type by remember(ll) { mutableStateOf("기본") }
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("웨이포인트 추가") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(Geo.formatCoord(ll.latitude, ll.longitude, app.prefs.coordDms), fontSize = 13.sp)
                    OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("이름") })
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        WaypointTypes.all.forEach { t ->
                            FilterChip(selected = type == t, onClick = { type = t }, label = { Text("${WaypointTypes.emoji(t)} $t", fontSize = 12.sp) })
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val w = app.waypoints.add(name.ifBlank { "지점" }, ll.latitude, ll.longitude, 0.0, type)
                    target = Target.Wp(w.id); pending = null
                }) { Text("저장") }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("취소") } },
        )
    }

    // 웨이포인트 목록
    if (showList) {
        AlertDialog(
            onDismissRequest = { showList = false },
            title = { Text("웨이포인트 · 경로") },
            text = {
                Column {
                    if (waypoints.isEmpty()) Text("저장된 지점이 없습니다. 지도를 길게 누르면 추가됩니다.", fontSize = 13.sp)
                    LazyColumn(Modifier.weight(1f, fill = false)) {
                        items(waypoints, key = { it.id }) { w ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("${WaypointTypes.emoji(w.type)} ${w.name}", fontWeight = FontWeight.SemiBold)
                                    fix?.let { f ->
                                        val d = Geo.distance(f.lat, f.lon, w.lat, w.lon)
                                        Text("${Geo.formatDistance(d)} · ${Geo.cardinal(Geo.bearing(f.lat, f.lon, w.lat, w.lon))}쪽", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                TextButton(onClick = { target = Target.Wp(w.id); controller.moveTo(LatLong(w.lat, w.lon)); follow = false; showList = false }) { Text("안내") }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 10.dp)) {
                        OutlinedButton(onClick = { showList = false; showTracks = true }) { Text("저장된 경로") }
                        OutlinedButton(onClick = {
                            val file = app.tracks.exportGpx("track_" + SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date()))
                            if (file == null) ctx.toast("내보낼 경로가 없습니다") else {
                                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
                                val i = Intent(Intent.ACTION_SEND).setType("application/gpx+xml").putExtra(Intent.EXTRA_STREAM, uri)
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                ctx.startActivity(Intent.createChooser(i, "GPX 내보내기").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        }) { Text("GPX 내보내기") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showList = false }) { Text("닫기") } },
        )
    }

    if (showTracks) {
        val files = remember(showTracks) { app.tracks.saved() }
        AlertDialog(
            onDismissRequest = { showTracks = false },
            title = { Text("저장된 경로") },
            text = {
                LazyColumn {
                    if (files.isEmpty()) item { Text("저장된 경로가 없습니다") }
                    items(files, key = { it.name }) { f ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(f.nameWithoutExtension, Modifier.weight(1f), fontSize = 13.sp)
                            TextButton(onClick = { app.tracks.load(f); showTracks = false }) { Text("보기") }
                            TextButton(onClick = { app.tracks.delete(f); showTracks = false }) { Text("삭제") }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { app.tracks.clearView(); showTracks = false }) { Text("화면 지우기") } },
            dismissButton = { TextButton(onClick = { showTracks = false }) { Text("닫기") } },
        )
    }
}
