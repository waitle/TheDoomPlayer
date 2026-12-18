package com.magicconch.survival.satellite

import android.Manifest
import android.content.pm.PackageManager
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.tools.LensKind
import com.magicconch.survival.tools.MorseCamera
import com.magicconch.survival.tools.SosSignal
import com.magicconch.survival.tools.loadLensHardware
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.restartAfterRestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/**
 * 보조 디바이스 화면. 앞 탭은 "내 보조 디바이스"(주인), 뒤 탭은 "이 기기를 보조 디바이스로".
 * [onOpenPair] 는 보조 디바이스 전용 페어링 화면을 연다(true: 주인으로 등록, false: 보조 디바이스로 연결). 친구 목록과는 따로 간다.
 */
@Composable
fun SatelliteScreen(onOpenPair: (asOwner: Boolean) -> Unit) {
    val app = LocalApp.current
    val self by app.satellite.self.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(if (self.ownerRoom != null) 1 else 0) }
    val conflict by app.satellite.linkConflict.collectAsStateWithLifecycle()
    val live by app.satellite.live.collectAsStateWithLifecycle()
    live?.let { LiveDialog(it) { app.satellite.stopLive() } }
    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(stringResource(R.string.sat_tab_owner)) })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text(stringResource(R.string.sat_tab_self)) })
        }
        // 보조 디바이스와의 명령·보고·사진은 모두 메신저로 오간다. 꺼져 있으면 바로 켤 수 있게 묻는다.
        com.magicconch.survival.ui.MeshOffPrompt(stringResource(R.string.ms_turn_on_first), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        // 연결 화면을 이미 나온 뒤에 같은 역할 충돌을 알게 되면 여기서 알린다.
        conflict?.let { c ->
            Card(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(linkConflictText(c), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = { app.satellite.clearLinkConflict() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.common_ok)) }
                }
            }
        }
        if (tab == 0) OwnerPane { onOpenPair(true) } else SelfPane { onOpenPair(false) }
    }
}

/** 두 휴대폰이 같은 역할로 연결해 되돌렸을 때의 안내. 상대 쪽에서 눌러야 할 탭과 버튼을 짚어 준다. */
@Composable
fun linkConflictText(c: LinkConflict): String = if (c.bothOwners) {
    stringResource(R.string.sat_conflict_owners, c.name, stringResource(R.string.sat_tab_self), stringResource(R.string.sat_connect))
} else {
    stringResource(R.string.sat_conflict_helpers, c.name, stringResource(R.string.sat_tab_owner), stringResource(R.string.sat_add))
}

/**
 * 실시간 보기 창. 열려 있는 동안만 영상을 받고, 닫으면(뒤로 가기 포함) 보조 디바이스에도 끝내라고 알린다.
 */
@Composable
private fun LiveDialog(live: LiveUi, onClose: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        // 보는 동안 화면이 꺼지지 않게 한다.
        val view = LocalView.current
        DisposableEffect(Unit) {
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = false }
        }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            live.shot?.let { shot ->
                androidx.compose.foundation.Image(
                    shot.bitmap.asImageBitmap(), stringResource(R.string.sat_live),
                    Modifier.fillMaxSize(),
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                )
            }
            Column(
                Modifier.align(Alignment.TopStart).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(live.name, color = Color.White, fontWeight = FontWeight.Bold)
                val shot = live.shot
                val status = when {
                    live.message != null -> stringResource(live.message)
                    shot == null -> stringResource(R.string.sat_live_connecting)
                    else -> stringResource(R.string.sat_live_stats, shot.fps, shot.kbps)
                }
                Text(status, color = if (live.message != null && shot == null) MaterialTheme.colorScheme.errorContainer else Color.White, style = MaterialTheme.typography.bodyMedium)
            }
            if (live.shot == null && live.message == null) {
                androidx.compose.material3.CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
            }
            Button(onClick = onClose, modifier = Modifier.align(Alignment.BottomCenter).padding(24.dp)) { Text(stringResource(R.string.sat_live_close)) }
        }
    }
}

/** 주인·위성을 겸할 수 없음을 알리는 카드. */
@Composable
private fun RoleConflictCard(text: String) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Text(text, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

// =====================================================================
// 주인
// =====================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OwnerPane(onOpenPair: () -> Unit) {
    val app = LocalApp.current
    val sats by app.satellite.satellites.collectAsStateWithLifecycle()
    val log by app.satellite.log.collectAsStateWithLifecycle()
    val located by app.satellite.located.collectAsStateWithLifecycle()
    val edge by app.mesh.edgeStats.collectAsStateWithLifecycle()
    val backup by app.satellite.backup.collectAsStateWithLifecycle()
    val selfRoom = app.satellite.self.collectAsStateWithLifecycle().value.ownerRoom

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.sat_owner_intro), style = MaterialTheme.typography.bodyMedium)
        // 한 기기는 주인이거나 위성이거나 둘 중 하나다. 위성인 동안에는 위성을 둘 수 없다.
        if (selfRoom != null) {
            RoleConflictCard(stringResource(R.string.sat_only_one_owner))
        } else {
            Button(onClick = onOpenPair, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Icon(Icons.Default.Add, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.sat_add))
            }
        }
        BackupBanner(backup)
        if (sats.isEmpty()) {
            if (selfRoom == null) Text(stringResource(R.string.sat_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text(stringResource(R.string.sat_list_title, sats.size), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            DeviceRolePlan(sats)
            sats.forEach { SatelliteCard(it) }
            EdgeCard(edge)
        }
        if (located.isNotEmpty()) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.sat_located_title), fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.sat_located_hint), style = MaterialTheme.typography.bodySmall)
                    located.values.sortedByDescending { it.at }.forEach { l ->
                        Text(
                            stringResource(
                                R.string.sat_located_row, com.magicconch.survival.beacon.BeaconCodec.shortId(l.beaconId),
                                "%.5f, %.5f".format(java.util.Locale.US, l.estimate.lat, l.estimate.lon),
                                l.estimate.radiusM.toInt(), l.estimate.anchors,
                            ),
                        )
                    }
                }
            }
        }
        if (log.isNotEmpty()) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.sat_log_title), fontWeight = FontWeight.Bold)
                    log.take(30).forEach { e ->
                        Text(
                            "${time(e.at)} · ${e.name} · ${stringResource(SatelliteManager.eventLabel(e.type))}" + if (e.text.isNotBlank()) " — ${e.text}" else "",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceRolePlan(devices: List<SatelliteInfo>) {
    val manager = LocalApp.current.satellite
    val automatic by manager.autoAssign.collectAsStateWithLifecycle()
    val network by LocalApp.current.mesh.network.collectAsStateWithLifecycle()
    var proposed by remember { mutableStateOf<Map<String, Int>?>(null) }
    var noChanges by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(15_000L)
            now = System.currentTimeMillis()
        }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.sat_role_plan), fontWeight = FontWeight.SemiBold)
            FilterChip(
                selected = automatic, onClick = { manager.setAutoAssign(!automatic) },
                label = { Text(stringResource(R.string.device_auto_assign)) },
                leadingIcon = if (automatic) ({ Icon(Icons.Default.Check, null, Modifier.size(16.dp)) }) else null,
            )
            Text(stringResource(R.string.device_auto_hint), style = MaterialTheme.typography.bodySmall)
            devices.forEach { device ->
                val state = device.status
                val description = when {
                    device.request == StatusRequest.WAITING -> R.string.network_wait
                    device.request == StatusRequest.TIMEOUT -> R.string.network_timeout
                    state == null || !DeviceRoles.isRecent(device, now) -> R.string.sat_role_plan_stale
                    state.roles != device.assigned -> R.string.sat_role_plan_pending
                    state.active != state.roles -> R.string.sat_role_plan_paused
                    else -> R.string.sat_role_plan_confirmed
                }
                val verified = network.peers.any { it.roomId == device.roomId }
                val link = if (verified) R.string.network_direct else R.string.network_no_direct
                Text(stringResource(description, device.name) + " · " + stringResource(link), style = MaterialTheme.typography.bodySmall)
                if (automatic && device.roles != device.assigned) {
                    val standby = ROLE_LABELS.filter { (bit, _) -> device.roles and bit != 0 && device.assigned and bit == 0 }
                        .map { stringResource(it.second) }
                    Text(stringResource(R.string.device_standby, standby.joinToString(", ")), style = MaterialTheme.typography.bodySmall)
                }
            }
            OutlinedButton(onClick = {
                val plan = DeviceRoles.suggest(devices, System.currentTimeMillis())
                noChanges = plan.isEmpty()
                proposed = plan.takeIf { it.isNotEmpty() }
            }) { Text(stringResource(R.string.sat_role_plan_suggest)) }
            if (noChanges) Text(stringResource(R.string.sat_role_plan_empty), style = MaterialTheme.typography.bodySmall)
        }
    }
    val plan = proposed ?: return
    AlertDialog(
        onDismissRequest = { proposed = null },
        title = { Text(stringResource(R.string.sat_role_plan)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                devices.forEach { device ->
                    val bits = plan[device.roomId] ?: return@forEach
                    val roles = ROLE_LABELS.filter { bits and it.first != 0 }.map { stringResource(it.second) }
                    val name = device.name
                    Text(stringResource(R.string.sat_role_plan_add, name, roles.joinToString(", ")))
                }
                Text(stringResource(R.string.sat_role_plan_note), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val live = manager.satellites.value
                val current = DeviceRoles.suggest(live, System.currentTimeMillis())
                if (current != plan) {
                    proposed = current.takeIf { it.isNotEmpty() }
                    noChanges = current.isEmpty()
                } else {
                    live.forEach { device -> plan[device.roomId]?.let { manager.setRoles(device.roomId, device.roles or it) } }
                    proposed = null
                }
            }) { Text(stringResource(R.string.sat_role_plan_apply)) }
        },
        dismissButton = { TextButton(onClick = { proposed = null }) { Text(stringResource(R.string.common_cancel)) } },
    )
}

@Composable
private fun EdgeCard(edge: com.magicconch.survival.mesh.EdgeStats) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.sat_edge_title), fontWeight = FontWeight.Bold)
            Text(
                stringResource(
                    when {
                        !edge.rx && !edge.tx -> R.string.sat_edge_off
                        !edge.supported -> R.string.sat_edge_rx_only
                        else -> R.string.sat_edge_on
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            if (edge.rx || edge.tx) {
                Text(stringResource(R.string.sat_edge_stats, edge.decoded, edge.symbols, edge.pending, edge.backlog), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun BackupBanner(state: SatBackupUi) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val resources = LocalResources.current
    when (state) {
        SatBackupUi.Idle -> Unit
        is SatBackupUi.Sending -> Text(stringResource(R.string.sat_backup_sending, state.done, state.total))
        is SatBackupUi.Receiving -> Text(stringResource(R.string.sat_backup_receiving, state.done, state.total))
        is SatBackupUi.Sent -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.sat_backup_sent), Modifier.weight(1f))
            TextButton(onClick = { app.satellite.dismissBackup() }) { Text(stringResource(R.string.sat_close)) }
        }
        is SatBackupUi.Failed -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(state.message), Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { app.satellite.dismissBackup() }) { Text(stringResource(R.string.sat_close)) }
        }
        is SatBackupUi.ReadyToRestore -> {
            var restoring by remember(state.at) { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = { if (!restoring) app.satellite.dismissBackup() },
                properties = androidx.compose.ui.window.DialogProperties(
                    dismissOnBackPress = !restoring, dismissOnClickOutside = !restoring,
                ),
                title = { Text(stringResource(R.string.sat_restore)) },
                text = { if (restoring) LinearProgressIndicator()
                    else Text(stringResource(R.string.sat_restore_confirm, time(state.at))) },
                confirmButton = {
                    TextButton(enabled = !restoring, onClick = {
                        restoring = true
                        app.appScope.launch {
                            val error = app.satellite.applyRestore()
                            restoring = false
                            if (error == null) restartAfterRestore(ctx)
                            else {
                                android.widget.Toast.makeText(ctx, resources.getString(error), android.widget.Toast.LENGTH_SHORT).show()
                                when (error) {
                                    R.string.bk_recovery_pending -> restartAfterRestore(ctx)
                                    R.string.bk_busy_track, R.string.bk_busy_checkin -> Unit
                                    else -> app.satellite.dismissBackup()
                                }
                            }
                        }
                    }) { Text(stringResource(R.string.sat_restore_go)) }
                },
                dismissButton = { TextButton(enabled = !restoring, onClick = { app.satellite.dismissBackup() }) { Text(stringResource(R.string.sat_close)) } },
            )
        }
    }
}

private val ROLE_LABELS = listOf(
    SatRole.RELAY to R.string.sat_role_relay,
    SatRole.BEACON_PROXY to R.string.sat_role_beacon_proxy,
    SatRole.BEACON_WATCH to R.string.sat_role_beacon_watch,
    SatRole.EDGE to R.string.sat_role_edge,
    SatRole.ANCHOR to R.string.sat_role_anchor,
    SatRole.STORM to R.string.sat_role_storm,
    SatRole.VIBRATION to R.string.sat_role_vibration,
    SatRole.SOUND to R.string.sat_role_sound,
    SatRole.CAMERA to R.string.sat_role_camera,
    SatRole.MORSE_WATCH to R.string.sat_role_morse,
    SatRole.AI_HOST to R.string.sat_role_ai,
    SatRole.BACKUP_HOST to R.string.sat_role_backup,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SatelliteCard(s: SatelliteInfo) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    var expanded by rememberSaveable(s.roomId) { mutableStateOf(true) }
    var question by rememberSaveable(s.roomId) { mutableStateOf("") }
    var askedId by rememberSaveable(s.roomId) { mutableStateOf<Int?>(null) }
    var confirmRemove by remember { mutableStateOf(false) }
    val answers by app.satellite.answers.collectAsStateWithLifecycle()
    val noFix = stringResource(R.string.sat_no_fix)
    // 보조 디바이스가 찍어 보낸 사진. 기기 연결 방은 대화 목록에 나오지 않으므로 여기서 보여 준다.
    val allMessages by app.mesh.messages.collectAsStateWithLifecycle()
    val photos = remember(allMessages[s.roomId]) {
        allMessages[s.roomId].orEmpty()
            .filter { it.kind == com.magicconch.survival.mesh.MessageKind.IMAGE && !it.mine && it.data != null }
            .takeLast(PHOTO_SHOWN).reversed()
    }
    var viewing by remember { mutableStateOf<com.magicconch.survival.mesh.ChatMessage?>(null) }
    viewing?.let { m -> com.magicconch.survival.ui.PhotoViewerDialog(m) { viewing = null } }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Hub, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(s.name, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { expanded = !expanded }) { Text(stringResource(if (expanded) R.string.sat_fold else R.string.sat_unfold)) }
                IconButton(onClick = { confirmRemove = true }) {
                    Icon(Icons.Default.DeleteOutline, stringResource(R.string.sat_remove), tint = MaterialTheme.colorScheme.error)
                }
            }
            val st = s.status
            Text(
                if (st == null) stringResource(R.string.sat_status_unknown)
                else stringResource(
                    R.string.sat_status_line,
                    if (st.battery >= 0) "${st.battery}%" else "?",
                    stringResource(if (st.charging) R.string.sat_charging else R.string.sat_on_battery),
                    st.links, st.relayed, st.edgeDecoded, time(s.statusAt),
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            if (st != null && st.active != st.roles) {
                Text(stringResource(R.string.sat_some_paused), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
            }
            // 위성 시계와의 차이. 크게 어긋나면 알린다(명령의 나이는 이 차이로 고쳐 잰다). 백업 시각은 내가 찍은 것이라 고치지 않는다.
            val skew = remember(s.statusAt) { app.satellite.clockOffset(s.roomId) }
            if (skew != null && kotlin.math.abs(skew) >= CLOCK_WARN_MS) {
                Text(
                    stringResource(if (skew > 0) R.string.sat_clock_ahead else R.string.sat_clock_behind, kotlin.math.abs(skew) / 60_000L),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary,
                )
            }
            if (st != null && st.backupBytes > 0) {
                Text(stringResource(R.string.sat_backup_held, st.backupBytes / 1024, time(st.backupAt)), style = MaterialTheme.typography.bodySmall)
            }
            if (!expanded) return@Column
            // 이 기기에 맡길(위임할) 기능. 켠 것만 보조 디바이스가 맡는다.
            Text(stringResource(R.string.sat_delegate), fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.sat_delegate_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ROLE_LABELS.forEach { (bit, label) ->
                    val on = s.roles and bit != 0
                    val running = st != null && st.active and bit != 0
                    FilterChip(
                        selected = on,
                        onClick = { app.satellite.setRoles(s.roomId, if (on) s.roles and bit.inv() else s.roles or bit) },
                        label = { Text(stringResource(label) + if (on && st != null && !running) " ⏸" else "") },
                        leadingIcon = if (on) ({ Icon(Icons.Default.Check, null, Modifier.size(16.dp)) }) else null,
                    )
                }
            }
            Text(stringResource(R.string.sat_roles_hint), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.sat_actions), fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(enabled = s.request != StatusRequest.WAITING, onClick = { app.satellite.requestStatus(s.roomId) }) { Text(stringResource(R.string.sat_cmd_ping)) }
                OutlinedButton(onClick = { app.satellite.command(s.roomId, SatCmd.SNAPSHOT) }) { Text(stringResource(R.string.sat_cmd_snapshot)) }
                OutlinedButton(onClick = { app.satellite.startLive(s.roomId) }) { Text(stringResource(R.string.sat_live)) }
                OutlinedButton(onClick = { app.satellite.command(s.roomId, SatCmd.TORCH_SOS) }) { Text(stringResource(R.string.sat_cmd_torch)) }
                OutlinedButton(onClick = { app.satellite.command(s.roomId, SatCmd.SCREEN_SOS) }) { Text(stringResource(R.string.sat_cmd_screen)) }
                OutlinedButton(onClick = { app.satellite.command(s.roomId, SatCmd.STOP_SIGNAL) }) { Text(stringResource(R.string.sat_cmd_stop)) }
                OutlinedButton(onClick = { app.satellite.command(s.roomId, SatCmd.RING) }) { Text(stringResource(R.string.sat_cmd_ring)) }
                OutlinedButton(onClick = {
                    if (!app.satellite.setAnchorHere(s.roomId)) android.widget.Toast.makeText(ctx, noFix, android.widget.Toast.LENGTH_SHORT).show()
                }) { Text(stringResource(R.string.sat_cmd_anchor)) }
                OutlinedButton(onClick = { app.satellite.backupTo(s.roomId) }) { Text(stringResource(R.string.sat_cmd_backup)) }
                OutlinedButton(onClick = { app.satellite.requestBackup(s.roomId) }) { Text(stringResource(R.string.sat_cmd_restore)) }
            }
            if (photos.isNotEmpty()) {
                Text(stringResource(R.string.sat_photos), fontWeight = FontWeight.SemiBold)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    photos.forEach { m ->
                        val bmp = remember(m.id) { com.magicconch.survival.ui.decodeReceivedImage(m.data) }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            if (bmp != null) {
                                androidx.compose.foundation.Image(
                                    bmp.asImageBitmap(), stringResource(R.string.ms_photo_received),
                                    Modifier.size(112.dp).clip(RoundedCornerShape(8.dp)).clickable { viewing = m },
                                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                )
                            } else {
                                Box(Modifier.size(112.dp), contentAlignment = Alignment.Center) {
                                    Text(stringResource(R.string.ms_photo_unreadable), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            Text(DateFormat.getTimeInstance(DateFormat.SHORT).format(java.util.Date(m.timestamp)), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            Text(stringResource(R.string.sat_backup_scope), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (s.assigned and SatRole.AI_HOST != 0) {
                Text(stringResource(R.string.sat_ai_title), fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = question, onValueChange = { question = it.take(800) },
                    modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.sat_ai_hint)) },
                )
                Button(enabled = question.isNotBlank(), onClick = {
                    askedId = app.satellite.ask(s.roomId, question.trim())
                }) { Text(stringResource(R.string.sat_ai_ask)) }
                askedId?.let { id ->
                    val a = answers[id]
                    Text(
                        when {
                            a == null || (a.first.isEmpty() && !a.second) -> stringResource(R.string.sat_ai_waiting)
                            else -> a.first + if (a.second) "" else " …"
                        },
                    )
                }
            }
        }
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text(stringResource(R.string.sat_remove)) },
            text = { Text(stringResource(R.string.sat_remove_confirm, s.name)) },
            confirmButton = { TextButton(onClick = { app.satellite.removeSatellite(s.roomId); confirmRemove = false }) { Text(stringResource(R.string.sat_remove)) } },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text(stringResource(R.string.sat_close)) } },
        )
    }
}

// =====================================================================
// 위성
// =====================================================================

@Composable
private fun SelfPane(onOpenPair: () -> Unit) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val self by app.satellite.self.collectAsStateWithLifecycle()
    val battery by app.battery.state.collectAsStateWithLifecycle()
    val edge by app.mesh.edgeStats.collectAsStateWithLifecycle()
    val sats by app.satellite.satellites.collectAsStateWithLifecycle()
    var confirmLeave by remember { mutableStateOf(false) }
    // 보조 디바이스가 되려면 앱 잠금이 있어야 한다. 잠금을 켠 뒤에야 연결 버튼이 나온다.
    var settingLock by remember { mutableStateOf(false) }
    val lockOn = remember(com.magicconch.survival.ui.AppLock.revision) { com.magicconch.survival.ui.AppLock.enabled(app.prefs) }
    val view = LocalView.current

    // 이 화면이 실제로 앞에 보이는 동안만(ON_START~ON_STOP) 카메라·마이크 역할을 돌린다.
    // 홈 버튼·화면 끄기로 뒤로 가면 안드로이드가 카메라·마이크를 막으므로 역할도 쉬는 것으로 알린다.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(self.ownerRoom, lifecycle) {
        val on = self.ownerRoom != null
        if (on) view.keepScreenOn = true
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> if (on) app.satellite.setScreenVisible(true)
                Lifecycle.Event.ON_STOP -> app.satellite.setScreenVisible(false)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (on) {
                view.keepScreenOn = false
                app.satellite.setScreenVisible(false)
            }
        }
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) app.satellite.setScreenVisible(true)
    }
    val needPerms = listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        .filter { ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (self.ownerRoom == null) {
                Text(stringResource(R.string.sat_self_intro), style = MaterialTheme.typography.bodyMedium)
                if (sats.isNotEmpty()) {
                    RoleConflictCard(stringResource(R.string.sat_only_one_self, sats.size))
                    return@Column
                }
                LockRequiredCard(lockOn) { settingLock = true }
                if (lockOn) {
                    Button(onClick = onOpenPair, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                        Icon(Icons.Default.Link, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.sat_connect))
                    }
                }
                return@Column
            }
            if (self.lockMissing) {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.sat_lock_missing), color = MaterialTheme.colorScheme.onErrorContainer)
                        Button(onClick = { settingLock = true }) { Text(stringResource(R.string.lock_set_title)) }
                    }
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.sat_self_owner, self.ownerName), fontWeight = FontWeight.Bold)
                    Text(
                        stringResource(
                            R.string.sat_self_power,
                            if (battery.percent >= 0) "${battery.percent}%" else "?",
                            stringResource(if (battery.charging) R.string.sat_charging else R.string.sat_on_battery),
                        ),
                    )
                    Text(stringResource(if (battery.charging) R.string.sat_policy_charging else R.string.sat_policy_battery), style = MaterialTheme.typography.bodySmall)
                    if (self.liveViewing) {
                        Text(stringResource(R.string.sat_live_on_helper, self.ownerName), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                    }
                    if (self.mirroring) {
                        Text(stringResource(if (self.mirrorSos) R.string.sat_mirroring_sos else R.string.sat_mirroring), color = if (self.mirrorSos) MaterialTheme.colorScheme.error else Color.Unspecified)
                    }
                    self.anchor?.let { Text(stringResource(R.string.sat_anchor_set, "%.5f, %.5f".format(java.util.Locale.US, it.first, it.second)), style = MaterialTheme.typography.bodySmall) }
                    if (self.backupBytes > 0) Text(stringResource(R.string.sat_backup_held, self.backupBytes / 1024, time(self.backupAt)), style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(R.string.sat_self_counts, self.events, self.answered, edge.decoded), style = MaterialTheme.typography.bodySmall)
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.sat_roles), fontWeight = FontWeight.SemiBold)
                    ROLE_LABELS.filter { self.roles and it.first != 0 }.forEach { (bit, label) ->
                        val running = self.active and bit != 0
                        Text((if (running) "● " else "○ ") + stringResource(label), style = MaterialTheme.typography.bodySmall)
                    }
                    if (self.roles == 0) Text(stringResource(R.string.sat_waiting_config), style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(R.string.sat_roles_owner_sets), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (needPerms.isNotEmpty() && self.roles and (SatRole.CAMERA or SatRole.SOUND or SatRole.MORSE_WATCH) != 0) {
                OutlinedButton(onClick = { permissions.launch(needPerms.toTypedArray()) }) { Text(stringResource(R.string.sat_grant_sensors)) }
            }
            if (self.active and SatRole.MORSE_WATCH != 0) MorseWatch()
            Text(stringResource(R.string.sat_keep_open), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { confirmLeave = true }) { Text(stringResource(R.string.sat_leave), color = MaterialTheme.colorScheme.error) }
        }
        // 주인이 화면 SOS 를 켜면 화면 전체를 깜빡인다.
        // 이때는 앱 잠금이 걷혀 있으므로, 깜빡임이 터치를 모두 삼켜 아래의 버튼(보조 디바이스 그만두기 등)이 눌리지 않게 한다. 멈춤만 된다.
        if (SosSignal.screen != null) {
            Box(
                Modifier.fillMaxSize()
                    .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }
                    .background(if (SosSignal.screenLit) Color.White else Color.Black),
                contentAlignment = Alignment.BottomCenter,
            ) {
                TextButton(onClick = { SosSignal.updateScreen(null) }, modifier = Modifier.padding(24.dp)) {
                    Text(stringResource(R.string.sat_cmd_stop), color = Color.Gray)
                }
            }
        }
    }

    if (settingLock) {
        com.magicconch.survival.ui.LockSetupDialog(
            onDone = { settingLock = false },
            onDismiss = { settingLock = false },
        )
    }
    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text(stringResource(R.string.sat_leave)) },
            text = { Text(stringResource(R.string.sat_leave_confirm)) },
            confirmButton = { TextButton(onClick = { app.satellite.leaveSatellite(); confirmLeave = false }) { Text(stringResource(R.string.sat_leave)) } },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text(stringResource(R.string.sat_close)) } },
        )
    }
}

/**
 * 보조 디바이스가 되려면 앱 잠금이 꼭 있어야 함을 눈에 띄게 알린다.
 * 잠금이 없으면 잠금 설정 버튼의 테두리를 깜빡여 강조하고, 있으면 켜졌다고만 보인다.
 */
@Composable
private fun LockRequiredCard(lockOn: Boolean, onSetLock: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val textColor = if (lockOn) scheme.onSurfaceVariant else scheme.onErrorContainer
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = if (lockOn) scheme.surfaceVariant else scheme.errorContainer),
        border = if (lockOn) null else BorderStroke(2.dp, scheme.error),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Lock, null, Modifier.size(22.dp), tint = if (lockOn) scheme.primary else scheme.error)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.sat_lock_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = textColor)
            }
            Text(stringResource(R.string.sat_lock_required), fontWeight = FontWeight.SemiBold, color = textColor)
            if (lockOn) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.CheckCircle, null, Modifier.size(18.dp), tint = com.magicconch.survival.ui.Moss)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.sat_lock_on), color = com.magicconch.survival.ui.Moss, fontWeight = FontWeight.SemiBold)
                }
            } else {
                // 지금 눌러야 할 단 하나의 버튼이라 테두리를 천천히 깜빡여 눈길을 끈다(움직임 줄이기면 멈춘 채로 둔다).
                val still = com.magicconch.survival.ui.LocalReduceMotion.current
                val pulse = if (still) 1f else rememberInfiniteTransition(label = "lockPulse").animateFloat(
                    0.25f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "lockPulseAlpha",
                ).value
                Button(
                    onClick = onSetLock,
                    modifier = Modifier.fillMaxWidth().height(52.dp)
                        .border(3.dp, scheme.error.copy(alpha = pulse), CircleShape),
                    colors = ButtonDefaults.buttonColors(containerColor = scheme.error, contentColor = scheme.onError),
                ) {
                    Icon(Icons.Default.Lock, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.lock_set_title), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/**
 * 모스 감시. 모스 수신기의 카메라·해독 부분을 그대로 쓰고(바꾸지 않음), 읽은 문구가
 * 한동안 그대로면 한 건으로 주인에게 보낸 뒤 비운다.
 */
@Composable
private fun MorseWatch() {
    val app = LocalApp.current
    val ctx = LocalContext.current
    if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
    val camera = remember { MorseCamera(ctx) }
    var lens by remember { mutableStateOf<com.magicconch.survival.tools.LensHardware?>(null) }
    var surface by remember { mutableStateOf<Surface?>(null) }
    val state by camera.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        lens = withContext(Dispatchers.Default) { loadLensHardware(ctx).let { l -> l.firstOrNull { it.option.kind == LensKind.MAIN } ?: l.firstOrNull() } }
    }
    DisposableEffect(camera) { onDispose { camera.release() } }
    LaunchedEffect(lens, surface) {
        val l = lens ?: return@LaunchedEffect
        val s = surface ?: return@LaunchedEffect
        camera.start(l, s)
        delay(1500)
        camera.startListening()
    }
    // 같은 문구가 10초 동안 늘지 않으면 끝난 것으로 보고 보낸다.
    LaunchedEffect(camera) {
        var last = ""
        var since = System.currentTimeMillis()
        while (true) {
            delay(1000)
            val text = camera.state.value.decoded.text
            if (text != last) {
                last = text
                since = System.currentTimeMillis()
            } else if (text.isNotBlank() && System.currentTimeMillis() - since > 10_000L) {
                app.satellite.onMorseText(text)
                camera.clearText()
                last = ""
            }
        }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.sat_role_morse), fontWeight = FontWeight.SemiBold)
            val l = lens
            if (l != null) {
                AndroidView(
                    factory = { c ->
                        SurfaceView(c).also { sv ->
                            sv.holder.addCallback(object : SurfaceHolder.Callback {
                                override fun surfaceCreated(holder: SurfaceHolder) = Unit
                                override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
                                    if (w == l.sizes.preview.width && h == l.sizes.preview.height) surface = holder.surface
                                }
                                override fun surfaceDestroyed(holder: SurfaceHolder) {
                                    surface = null
                                    camera.stop()
                                }
                            })
                        }
                    },
                    update = { it.holder.setFixedSize(l.sizes.preview.width, l.sizes.preview.height) },
                    modifier = Modifier.fillMaxWidth().height(180.dp),
                )
            } else Spacer(Modifier.size(1.dp))
            Text(state.decoded.text.ifBlank { stringResource(R.string.sat_morse_waiting) }, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun time(at: Long): String = if (at <= 0L) "-" else DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(at))

/** 위성 시계가 이만큼 넘게 어긋나면 알린다. */
private const val CLOCK_WARN_MS = 2 * 60_000L
/** 보조 디바이스 카드에 보여 줄 최근 사진 수. */
private const val PHOTO_SHOWN = 6
