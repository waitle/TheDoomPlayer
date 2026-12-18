package com.magicconch.survival.ui

import com.magicconch.survival.tools.localize
import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Timeline
import com.magicconch.survival.ui.AlertDialog
import androidx.compose.material3.Badge
import com.magicconch.survival.ui.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.magicconch.survival.ui.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.walkie.RoomChannel
import com.magicconch.survival.walkie.RoomWalkiePanel
import com.magicconch.survival.mesh.ChatMessage
import com.magicconch.survival.mesh.LocationStamp
import com.magicconch.survival.mesh.MeshEngine
import com.magicconch.survival.mesh.MessageKind
import com.magicconch.survival.mesh.MessageSearch
import com.magicconch.survival.mesh.MsgStatus
import com.magicconch.survival.mesh.PairCodes
import com.magicconch.survival.mesh.PairUi
import com.magicconch.survival.mesh.QrCodes
import com.magicconch.survival.mesh.Room
import com.magicconch.survival.mesh.RoomKind
import com.magicconch.survival.mesh.RoomVisibility
import com.magicconch.survival.mesh.RoomIds
import com.magicconch.survival.mesh.RoomSummary
import com.magicconch.survival.mesh.fingerprintOf
import com.magicconch.survival.mesh.unhex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun meshPermissions(): Array<String> = buildList {
    if (Build.VERSION.SDK_INT >= 31) {
        add(Manifest.permission.BLUETOOTH_SCAN)
        add(Manifest.permission.BLUETOOTH_ADVERTISE)
        add(Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        add(Manifest.permission.ACCESS_FINE_LOCATION) // Android 11 이하는 BLE 스캔에 위치 권한이 필요하다.
    }
    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
}.toTypedArray()

internal fun requiredMeshGranted(ctx: Context): Boolean = meshPermissions()
    .filter { it != Manifest.permission.POST_NOTIFICATIONS }
    .all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }

/**
 * 메신저가 꺼져 있어 이 기능을 못 쓸 때 띄우는 안내. "켜 주세요"로 끝내지 않고 그 자리에서 "지금 켤까요?"로 묻고 바로 켠다.
 * 블루투스 권한이 없으면 권한을 먼저 묻고, 블루투스가 꺼져 있으면 시스템에 켜 달라고 요청한다. 켜지면 저절로 사라진다.
 * [message] 는 왜 켜야 하는지 알리는 화면별 문구.
 */
@Composable
fun MeshOffPrompt(message: String, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val status by app.mesh.status.collectAsStateWithLifecycle()
    if (status.enabled) return
    val needBt = stringResource(R.string.ms_toast_need_bt_permission)
    val enableBluetooth = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    fun turnOn() {
        app.mesh.setEnabled(true)
        val adapterOn = runCatching { ctx.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter?.isEnabled }.getOrNull()
        if (adapterOn == false) runCatching { enableBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (requiredMeshGranted(ctx)) turnOn() else ctx.toast(needBt)
    }
    InfoCard(modifier.fillMaxWidth(), container = Color(0xFF2A1A12)) {
        Text(message, color = Amber, fontSize = 13.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.ms_prompt_ask), fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Button(
                onClick = { if (requiredMeshGranted(ctx)) turnOn() else permissions.launch(meshPermissions()) },
                enabled = status.ready,
            ) { Text(stringResource(R.string.ms_prompt_on)) }
        }
    }
}

/**
 * 블루투스가 꺼져 있어 이 도구(무전기·비콘·귀환 확인 등)가 아무것도 보내거나 받지 못할 때 띄우는 안내.
 * [MeshOffPrompt] 처럼 그 자리에서 "지금 켤까요?"로 묻고 시스템에 켜 달라고 요청한다. 켜지면 저절로 사라진다.
 * 안드로이드 12 이상에서 켜 달라는 요청에는 근처 기기 연결 권한이 있어야 해서, 없으면 그 권한부터 묻는다.
 */
@Composable
fun BluetoothOffPrompt(message: String, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val btOn by app.beacon.btOn.collectAsStateWithLifecycle()
    // 블루투스가 아예 없는 기기에서는 켤 것이 없다.
    val hasAdapter = remember { runCatching { ctx.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter != null }.getOrDefault(false) }
    if (btOn || !hasAdapter) return
    val needBt = stringResource(R.string.ms_toast_need_bt_permission)
    val enableBluetooth = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    fun request() { runCatching { enableBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) } }
    val connect = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) request() else ctx.toast(needBt) }
    InfoCard(modifier.fillMaxWidth(), container = Color(0xFF2A1A12)) {
        Text(message, color = Amber, fontSize = 13.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.ms_prompt_ask), fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Button(onClick = {
                if (Build.VERSION.SDK_INT >= 31 &&
                    ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
                ) connect.launch(Manifest.permission.BLUETOOTH_CONNECT) else request()
            }) { Text(stringResource(R.string.ms_prompt_on)) }
        }
    }
}

private fun locationServiceOn(ctx: Context): Boolean =
    ctx.getSystemService(android.location.LocationManager::class.java)?.isLocationEnabled != false

/** 메시 화면이 보이는 동안 스캔 주기를 높인다. 앱이 백그라운드로 가면 방이 열려 있어도 알림이 오도록 재개 상태를 따른다. */
@Composable
internal fun MeshUiActive(roomId: String? = null) {
    val app = LocalApp.current
    LifecycleResumeEffect(roomId) {
        app.mesh.setUiActive(true)
        if (roomId != null) app.mesh.setActiveRoom(roomId)
        onPauseOrDispose {
            app.mesh.setUiActive(false)
            if (roomId != null) app.mesh.clearActiveRoom(roomId)
        }
    }
}

@Composable
internal fun MeshTopBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) }
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        actions()
    }
}

// ---------- 메인 ----------

@Composable
fun MeshHomeScreen(onOpenRoom: (String) -> Unit, onOpenPair: () -> Unit, onOpenFriends: () -> Unit, onBack: () -> Unit) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val res = LocalResources.current
    val status by app.mesh.status.collectAsStateWithLifecycle()
    val networkNav = LocalNav.current
    val rooms by app.mesh.rooms.collectAsStateWithLifecycle()
    var dialog by remember { mutableStateOf<String?>(null) }
    var input by remember { mutableStateOf("") }
    var nickEdit by remember { mutableStateOf(false) }
    MeshUiActive()

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (requiredMeshGranted(ctx)) app.mesh.setEnabled(true) else ctx.toast(res.getString(R.string.ms_toast_need_bt_permission))
    }
    val enableBluetooth = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    fun toggle(on: Boolean) {
        when {
            !on -> app.mesh.setEnabled(false)
            requiredMeshGranted(ctx) -> app.mesh.setEnabled(true)
            else -> permissionLauncher.launch(meshPermissions())
        }
    }

    Column(Modifier.fillMaxSize()) {
        MeshTopBar(stringResource(R.string.ms_title), onBack) {
            TextButton(onClick = { networkNav("tool/network") }) { Text(stringResource(R.string.network_title)) }
        }
        LazyColumn(
            Modifier.weight(1f).padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                InfoCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(if (status.enabled) R.string.ms_state_on else R.string.ms_state_off), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            if (status.enabled) Text(stringResource(R.string.ms_status_counts, status.links, status.relaying), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = status.enabled, onCheckedChange = ::toggle, enabled = status.ready)
                    }
                    status.problemRes?.let { problem ->
                        Text(
                            if (problem == R.string.ms_scan_failed) stringResource(problem, status.problemArg) else stringResource(problem),
                            color = Amber, fontSize = 13.sp,
                        )
                        if (problem == R.string.ms_bt_off && requiredMeshGranted(ctx)) {
                            TextButton(onClick = { enableBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }) { Text(stringResource(R.string.ms_enable_bt)) }
                        }
                    }
                    if (Build.VERSION.SDK_INT < 31 && status.enabled && !locationServiceOn(ctx)) {
                        Text(stringResource(R.string.ms_location_off), fontSize = 13.sp, color = Amber)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(status.nick, fontWeight = FontWeight.SemiBold)
                            Text(stringResource(R.string.ms_my_id, status.fingerprint), fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { input = status.nick; nickEdit = true }) { Text(stringResource(R.string.ms_rename)) }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onOpenPair, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.ms_add_friend)) }
                    OutlinedButton(onClick = { input = ""; dialog = "group" }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.ms_create_group)) }
                    OutlinedButton(onClick = { input = ""; dialog = "public" }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.ms_public_channel)) }
                }
            }
            item {
                val friendCount = rooms.count { it.room.kind == RoomKind.DM }
                Row(
                    Modifier.fillMaxWidth().tile(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
                        .clickable(onClick = onOpenFriends).padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Default.People, null, modifier = Modifier.padding(end = 10.dp))
                    Text(stringResource(R.string.ms_friends_manage), fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text(stringResource(R.string.ms_friends_count, friendCount), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
                }
            }
            item { SectionTitle(stringResource(R.string.ms_chats)) }
            // 게임 신호용처럼 앱이 속으로 쓰는 공개 채널은 대화방이 아니므로 목록에 보이지 않는다.
            items(rooms.filterNot { it.room.isInternal }, key = { it.room.id }) { summary -> RoomRow(summary) { onOpenRoom(summary.room.id) } }
        }
    }

    if (nickEdit) {
        TextInputDialog(stringResource(R.string.ms_my_name), null, input, { input = it }, {
            app.mesh.setNick(input)
            nickEdit = false
        }, { nickEdit = false })
    }
    when (dialog) {
        "group" -> TextInputDialog(stringResource(R.string.ms_create_group), null, input, { input = it }, {
            if (input.isNotBlank()) app.mesh.createGroup(input)
            dialog = null
        }, { dialog = null })
        "public" -> TextInputDialog(stringResource(R.string.ms_join_public), stringResource(R.string.ms_public_hint), input, { input = it }, {
            if (input.isNotBlank()) app.mesh.joinPublic(input)
            dialog = null
        }, { dialog = null })
    }
}

@Composable
private fun TextInputDialog(title: String, hint: String?, value: String, onChange: (String) -> Unit, onOk: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (hint != null) Text(hint, fontSize = 13.sp)
                OutlinedTextField(value, { if (it.length <= 20) onChange(it) }, singleLine = true)
            }
        },
        confirmButton = { TextButton(onClick = onOk) { Text(stringResource(R.string.common_ok)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel)) } },
    )
}

@Composable
internal fun RoomRow(summary: RoomSummary, onClick: () -> Unit) {
    val room = summary.room
    val roomName = roomTitle(room)
    val icon = when (room.kind) {
        RoomKind.SOS -> "🆘"
        RoomKind.DM -> if (room.favorite) "⭐" else "👤"
        RoomKind.GROUP -> "👥"
        RoomKind.PUBLIC -> "📢"
    }
    Row(
        Modifier.fillMaxWidth().tile(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(icon, fontSize = 22.sp, modifier = Modifier.padding(end = 10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(roomName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                RoomTypeBadge(room, Modifier.padding(start = 6.dp))
            }
            Text(
                summary.last?.let { previewOf(it) } ?: roomKindLabel(room),
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (summary.unread > 0) Badge { Text(summary.unread.toString()) }
    }
}

/** 방 이름. 앱이 만들어 두는 공개 채널은 번역된 이름을 쓴다. */
@Composable
internal fun roomTitle(room: Room): String = when {
    room.kind == RoomKind.SOS -> stringResource(R.string.ms_sos_room_name)
    room.id == RoomIds.DEFAULT_ID -> stringResource(R.string.ms_default_room_name)
    else -> room.displayName
}

/**
 * 공개·비공개 그룹·1:1 을 한눈에 가르는 표시. 색만으로 구분하지 않도록 아이콘과 글을 함께 둔다.
 * 공개 방은 누구나 읽을 수 있다는 뜻이라 경고색을 쓴다.
 */
@Composable
internal fun RoomTypeBadge(room: Room, modifier: Modifier = Modifier) {
    val (icon, label, color) = when (room.visibility) {
        RoomVisibility.PUBLIC -> Triple(Icons.Default.Public, stringResource(R.string.ms_badge_public), Amber)
        RoomVisibility.PRIVATE_GROUP -> Triple(Icons.Default.Lock, stringResource(R.string.ms_badge_group), Sky)
        RoomVisibility.DIRECT -> Triple(Icons.Default.Person, stringResource(R.string.ms_badge_dm), Moss)
    }
    Row(
        modifier.border(1.dp, color, RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = color, modifier = Modifier.size(14.dp))
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1, modifier = Modifier.padding(start = 3.dp))
    }
}

@Composable
private fun roomKindLabel(room: Room) = when (room.kind) {
    RoomKind.DM -> stringResource(R.string.ms_kind_dm)
    RoomKind.GROUP -> if (room.closed) stringResource(R.string.ms_kind_removed) else stringResource(R.string.ms_kind_group, room.members.size)
    RoomKind.PUBLIC -> stringResource(R.string.ms_public_channel)
    RoomKind.SOS -> stringResource(R.string.ms_kind_sos)
}

@Composable
private fun previewOf(m: ChatMessage): String = when {
    m.kind == MessageKind.FAMILY_PLAN -> stringResource(R.string.tool_family)
    m.kind == MessageKind.FAMILY_SAVED -> stringResource(R.string.family_saved)
    m.kind == MessageKind.IMAGE -> if (m.text.isBlank()) stringResource(R.string.ms_preview_photo) else "🖼 " + m.text
    m.kind == MessageKind.VOICE -> stringResource(R.string.vm_preview, m.text)
    m.lat != null && m.text.isBlank() -> stringResource(R.string.ms_preview_location)
    else -> com.magicconch.survival.game.nest.Invite.strip(m.text)
}

// ---------- 친구 추가 ----------

/** 페어링 화면을 연 목적. 보조 디바이스 연결은 친구 목록과 따로 간다. */
enum class PairPurpose { FRIEND, HELPER_OWNER, HELPER_SELF }

@Composable
fun MeshPairScreen(onBack: () -> Unit, onOpenRoom: (String) -> Unit, purpose: PairPurpose = PairPurpose.FRIEND) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    val pair by app.mesh.pair.collectAsStateWithLifecycle()
    val status by app.mesh.status.collectAsStateWithLifecycle()
    var code by remember { mutableStateOf("") }
    var photoUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    MeshUiActive()

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = photoUri
        if (ok && uri != null) {
            scope.launch {
                val text = withContext(Dispatchers.Default) { QrCodes.decodePhoto(ctx, uri) }
                if (text == null) ctx.toast(res.getString(R.string.ms_toast_qr_not_found)) else app.mesh.joinWithCode(text)
            }
        }
    }

    val cameraGate = rememberCameraGate()

    val helper = purpose != PairPurpose.FRIEND
    DisposableEffect(purpose) {
        app.mesh.setPairPurpose(helper)
        onDispose {
            app.mesh.cancelPairing()
            app.mesh.setPairPurpose(false)
        }
    }

    Column(Modifier.fillMaxSize()) {
        MeshTopBar(stringResource(if (helper) R.string.sat_pair_first else R.string.ms_add_friend), onBack)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            MeshOffPrompt(stringResource(R.string.ms_turn_on_first))
            if (helper && pair !is PairUi.Done) {
                // 두 휴대폰이 같은 버튼으로 들어오면 둘 다 주인(또는 둘 다 보조)이 되므로, 상대 쪽에서 눌러야 할 곳을 알려 준다.
                val hint = if (purpose == PairPurpose.HELPER_OWNER) {
                    stringResource(R.string.sat_pair_hint_owner, stringResource(R.string.sat_tab_self), stringResource(R.string.sat_connect))
                } else {
                    stringResource(R.string.sat_pair_hint_self, stringResource(R.string.sat_tab_owner), stringResource(R.string.sat_add))
                }
                InfoCard { Text(hint, fontSize = 13.sp) }
            }
            // 상대 코드를 입력하는 칸. 친구 추가는 "코드를 입력할 사람", 기기 연결은 "상대방 코드 입력".
            val joinCard: @Composable (String) -> Unit = { title ->
                    InfoCard {
                        Text(title, fontWeight = FontWeight.Bold)
                        OutlinedTextField(
                            code, { if (it.length <= 4 && it.all(Char::isDigit)) code = it },
                            label = { Text(stringResource(R.string.ms_pair_code_label)) }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = { app.mesh.joinWithCode(code); code = "" },
                            enabled = status.enabled && PairCodes.isPin(code), modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(R.string.ms_pair_connect)) }
                        val cameraFailed = stringResource(R.string.ms_toast_camera_failed)
                        TextButton(
                            onClick = {
                                cameraGate {
                                    val file = File(File(ctx.cacheDir, "chat").also { it.mkdirs() }, "pair_qr.jpg")
                                    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
                                    photoUri = uri
                                    runCatching { camera.launch(uri) }.onFailure { ctx.toast(cameraFailed) }
                                }
                            },
                            enabled = status.enabled,
                        ) { Text(stringResource(R.string.ms_pair_qr_photo)) }
                    }
            }
            // 기기 연결은 들어오자마자 내 코드를 띄운다. 시간이 다 되거나 실패 뒤 다시 하면 새 코드를 낸다.
            // 상대 코드를 입력하면 내 초대는 닫히고 그쪽에 붙는다.
            LaunchedEffect(helper, pair is PairUi.Idle, status.enabled) {
                if (helper && pair is PairUi.Idle && status.enabled) app.mesh.startInvite()
            }
            LaunchedEffect(helper, pair) {
                val f = pair
                if (helper && f is PairUi.Failed && f.messageRes == R.string.ms_pair_invite_expired) app.mesh.cancelPairing()
            }
            when (val p = pair) {
                PairUi.Idle -> {
                    if (!helper) {
                        InfoCard {
                            Text(stringResource(R.string.ms_pair_show), fontWeight = FontWeight.Bold)
                            Button(onClick = { app.mesh.startInvite() }, enabled = status.enabled, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ms_pair_create)) }
                        }
                    }
                    joinCard(stringResource(if (helper) R.string.sat_pair_theirs else R.string.ms_pair_enter))
                }
                is PairUi.Hosting -> if (helper) {
                    HostingCard(p, stringResource(R.string.sat_pair_mine), onCancel = null)
                    joinCard(stringResource(R.string.sat_pair_theirs))
                } else HostingCard(p, stringResource(R.string.ms_host_title)) { app.mesh.cancelPairing() }
                is PairUi.HostApproval -> InfoCard {
                    Text(stringResource(R.string.ms_approve_title), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(p.peer.nick, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.ms_id_line, p.peer.fingerprint), fontFamily = FontFamily.Monospace)
                    Text(stringResource(R.string.ms_approve_hint), fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { app.mesh.rejectPeer() }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.ms_no)) }
                        Button(onClick = { app.mesh.approvePeer() }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.ms_yes)) }
                    }
                }
                is PairUi.Joining -> InfoCard {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        BusyIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        Text(stringResource(p.detailRes), modifier = Modifier.weight(1f))
                    }
                    Text(stringResource(R.string.ms_my_id, status.fingerprint), fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                    Text(stringResource(R.string.ms_wait_approval), fontSize = 13.sp)
                    TextButton(onClick = { app.mesh.cancelPairing() }) { Text(stringResource(R.string.common_cancel)) }
                }
                is PairUi.Done -> if (helper) HelperLinkedCard(p, purpose, onBack) else InfoCard {
                    Text(stringResource(R.string.ms_connected), fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Moss)
                    Text(stringResource(R.string.ms_done_line, p.nick, p.fingerprint))
                    Button(onClick = { onOpenRoom(p.roomId) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ms_start_chat)) }
                }
                is PairUi.Failed -> InfoCard {
                    Text(stringResource(p.messageRes))
                    Button(onClick = { app.mesh.cancelPairing() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ms_retry)) }
                }
            }
        }
    }
}

/**
 * 보조 디바이스 연결이 끝나면 바로 등록한다. 등록 버튼을 누른 쪽(주인)은 상대를 보조 디바이스로 두고,
 * 연결 버튼을 누른 쪽은 상대의 보조 디바이스가 된다. 방이 목록에 올라온 뒤에 등록해야 하므로 잠시 기다린다.
 */
@Composable
private fun HelperLinkedCard(done: PairUi.Done, purpose: PairPurpose, onBack: () -> Unit) {
    val app = LocalApp.current
    var result by remember(done.roomId) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(done.roomId) {
        val ready = kotlinx.coroutines.withTimeoutOrNull(5_000L) {
            while (app.mesh.anyRoom(done.roomId) == null) kotlinx.coroutines.delay(100)
            true
        } == true
        result = ready && when (purpose) {
            PairPurpose.HELPER_OWNER -> app.satellite.addSatellite(done.roomId)
            PairPurpose.HELPER_SELF -> app.satellite.becomeSatelliteOf(done.roomId)
            PairPurpose.FRIEND -> true
        }
    }
    val conflict by app.satellite.linkConflict.collectAsStateWithLifecycle()
    val confirmed by app.satellite.confirmed.collectAsStateWithLifecycle()
    val clash = conflict?.takeIf { it.roomId == done.roomId }
    InfoCard {
        when {
            result == null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BusyIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.ms_connected))
            }
            clash != null -> Text(com.magicconch.survival.satellite.linkConflictText(clash), color = MaterialTheme.colorScheme.error)
            result == true -> {
                Text(stringResource(R.string.ms_connected), fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Moss)
                Text(stringResource(if (purpose == PairPurpose.HELPER_OWNER) R.string.sat_linked_owner else R.string.sat_linked_self, done.nick))
                Text(stringResource(R.string.ms_id_line, done.fingerprint), fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                // 상대가 반대 역할로 응답해야 제대로 맺어진 것이다. 그전까지는 기다린다고 알린다.
                if (done.roomId !in confirmed) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        BusyIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.sat_link_waiting), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            else -> Text(stringResource(R.string.sat_link_failed), color = MaterialTheme.colorScheme.error)
        }
        Button(
            onClick = { if (clash != null) app.satellite.clearLinkConflict(); onBack() },
            enabled = result != null, modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.common_ok)) }
    }
}

@Composable
private fun HostingCard(hosting: PairUi.Hosting, title: String, onCancel: (() -> Unit)?) {
    val qr = remember(hosting.qrPayload) { QrCodes.encode(hosting.qrPayload).asImageBitmap() }
    val now = rememberNow(1_000L)
    val seconds = ((hosting.expiresAt - now) / 1000).coerceAtLeast(0)
    InfoCard {
        Text(title, fontWeight = FontWeight.Bold)
        Text(
            hosting.pin, fontSize = 52.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
            color = Amber, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
        )
        Text(stringResource(R.string.ms_host_timer, seconds.toInt()), fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Text(stringResource(R.string.ms_host_warn), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Image(qr, stringResource(R.string.ms_host_qr_desc), Modifier.size(200.dp).background(Color.White).padding(8.dp))
        }
        if (onCancel != null) TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ms_host_cancel)) }
    }
}

// ---------- 채팅방 ----------

@Composable
fun MeshRoomScreen(roomId: String, onBack: () -> Unit, onOpenWalkie: () -> Unit = {}) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val res = LocalResources.current
    val rooms by app.mesh.rooms.collectAsStateWithLifecycle()
    val allMessages by app.mesh.messages.collectAsStateWithLifecycle()
    val status by app.mesh.status.collectAsStateWithLifecycle()
    val room = rooms.firstOrNull { it.room.id == roomId }?.room
    val messages = allMessages[roomId].orEmpty()
    var text by remember { mutableStateOf("") }
    var showInfo by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var attachOpen by remember { mutableStateOf(false) }
    var attachAction by remember { mutableStateOf<AttachAction?>(null) }
    var voiceOpen by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var matchPos by remember { mutableIntStateOf(Int.MAX_VALUE) }
    var actionMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var viewerMessage by remember { mutableStateOf<ChatMessage?>(null) }
    // 화면을 돌려도 무전 패널이 닫히며 방에서 나오지 않게 저장해 둔다.
    var walkieOpen by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val locGate = rememberLocGate()
    var staleLocation by remember(roomId) { mutableStateOf<com.magicconch.survival.location.Fix?>(null) }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    MeshUiActive(roomId)
    TrackLocation("mesh", 10_000L, enabled = locGate.granted.value)

    val matches = remember(messages, query, searchOpen) { if (searchOpen) MessageSearch.matches(messages, query) else emptyList() }
    val matchCount = matches.size
    val current = if (matchCount == 0) -1 else matchPos.coerceIn(0, matchCount - 1)

    BackHandler(enabled = searchOpen || attachOpen) {
        if (searchOpen) {
            searchOpen = false
            query = ""
        } else {
            attachOpen = false
        }
    }
    LaunchedEffect(query) { matchPos = Int.MAX_VALUE } // 검색어를 바꾸면 가장 최근 결과부터 보여 준다.
    val animateScroll = !LocalReduceMotion.current
    LaunchedEffect(messages.size) { if (!searchOpen && messages.isNotEmpty()) listState.scrollToItem(messages.lastIndex, animateScroll) }
    LaunchedEffect(current, matchCount, searchOpen) { if (searchOpen && current >= 0) listState.scrollToItem(matches[current], animateScroll) }

    if (room == null) {
        Column(Modifier.fillMaxSize()) {
            MeshTopBar(stringResource(R.string.ms_chats), onBack)
            Text(stringResource(R.string.ms_room_missing), Modifier.padding(16.dp))
        }
        return
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        if (searchOpen) {
            ChatSearchBar(
                query = query, onQuery = { query = it }, current = current, count = matchCount,
                onPrev = { matchPos = if (current <= 0) matchCount - 1 else current - 1 },
                onNext = { matchPos = if (current >= matchCount - 1) 0 else current + 1 },
                onClose = { searchOpen = false; query = "" },
            )
        } else {
            MeshTopBar(roomTitle(room), onBack) {
                IconButton(onClick = { attachOpen = false; searchOpen = true }) { Icon(Icons.Default.Search, stringResource(R.string.ms_search)) }
                if (!room.closed) {
                    // 무전 화면으로 넘어가지 않고 이 방 안에서 무전 패널을 열고 닫는다.
                    IconButton(onClick = { walkieOpen = !walkieOpen }) {
                        Icon(Icons.Default.Mic, stringResource(R.string.wk_room_open), tint = if (walkieOpen) Moss else LocalContentColor.current)
                    }
                }
                if (room.kind == RoomKind.GROUP || room.kind == RoomKind.DM) {
                    IconButton(onClick = { showInfo = true }) { Icon(Icons.Default.Group, stringResource(R.string.ms_info)) }
                }
                if (!room.isBuiltIn) {
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.DeleteOutline, stringResource(R.string.ms_delete_room)) }
                }
            }
        }
        RoomTypeBadge(room, Modifier.padding(start = 16.dp, bottom = 6.dp))
        if (room.kind == RoomKind.SOS) {
            InfoCard(modifier = Modifier.padding(horizontal = 12.dp), container = Color(0xFF3A1414)) {
                Text(com.magicconch.survival.tools.rememberEmergency().localize(stringResource(R.string.ms_sos_warning)), fontSize = 13.sp)
            }
        } else if (room.kind == RoomKind.PUBLIC) {
            Text(stringResource(R.string.ms_public_warning), Modifier.padding(horizontal = 16.dp), fontSize = 12.sp, color = Amber)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                Modifier.fillMaxSize().padding(horizontal = 12.dp),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                itemsIndexed(messages, key = { _, m -> m.id }) { index, message ->
                    MessageBubble(
                        room, message,
                        highlight = if (searchOpen) query else "",
                        isCurrentMatch = searchOpen && current >= 0 && matches[current] == index,
                        onSavePoint = { lat, lon ->
                            app.waypoints.add(message.senderNick, lat, lon, 0.0, if (message.kind == MessageKind.SOS) "구조·도움" else "기본")
                            ctx.toast(res.getString(R.string.ms_toast_waypoint_saved))
                        },
                        onOpenImage = { viewerMessage = message },
                        onLongPress = { actionMessage = message },
                    )
                }
            }
            // 이 방의 비밀 키에서 뽑은 비공개 무전방. 방 멤버만 같은 이름을 만들어 같은 방에 모인다.
            if (walkieOpen && !room.closed) {
                val roomLabel = roomTitle(room)
                val walkieCode = remember(room.key) { RoomChannel.codeOf(room) }
                key(walkieCode) {
                    RoomWalkiePanel(
                        code = walkieCode,
                        label = roomLabel,
                        plan = RoomChannel.planOf(room),
                        onClose = { walkieOpen = false },
                        onOpenScreen = onOpenWalkie,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                }
            }
        }
        if (room.closed) {
            Text(stringResource(R.string.ms_removed_notice), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        val noLocation = stringResource(R.string.ms_toast_no_fix)
        MeshOffPrompt(stringResource(R.string.ms_off_notice), Modifier.padding(horizontal = 12.dp))
        // 한도는 글자 수가 아니라 UTF-8 바이트 수(한글 3바이트)다. 한도의 80%부터 쓴 양/한도를 보여 준다.
        val usedBytes = text.toByteArray(Charsets.UTF_8).size
        val tooLong = usedBytes > MeshEngine.MAX_TEXT_BYTES
        if (usedBytes >= MeshEngine.MAX_TEXT_BYTES * 8 / 10) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                if (tooLong) {
                    Text(stringResource(R.string.ms_too_long), Modifier.weight(1f), fontSize = 12.sp, color = Sos)
                } else {
                    Box(Modifier.weight(1f))
                }
                Text(
                    stringResource(R.string.ms_count_fmt, usedBytes, MeshEngine.MAX_TEXT_BYTES),
                    fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                    color = if (tooLong) Sos else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = {
                if (attachOpen) {
                    attachOpen = false
                } else {
                    focusManager.clearFocus()
                    keyboard?.hide()
                    attachOpen = true
                }
            }) {
                Icon(
                    if (attachOpen) Icons.Default.Close else Icons.Default.Add,
                    stringResource(if (attachOpen) R.string.ms_attach_close else R.string.ms_attach_desc),
                )
            }
            OutlinedTextField(
                text, { text = it }, placeholder = { Text(stringResource(R.string.ms_message_hint)) },
                modifier = Modifier.weight(1f).onFocusChanged { if (it.isFocused) attachOpen = false },
                maxLines = 4,
            )
            IconButton(
                onClick = {
                    val outgoing = text
                    app.mesh.sendText(roomId, outgoing)
                    text = ""
                },
                enabled = text.isNotBlank() && !tooLong,
            ) { Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.ms_send)) }
        }
        if (attachOpen) {
            AttachPanel(
                full = room.kind != RoomKind.SOS,
                onAction = { attachAction = it; attachOpen = false },
                onLocation = {
                    // 위치는 보낼 때만 쓴다. 위치가 바뀔 때마다 방 화면 전체를 다시 그리지 않게 눌렀을 때 읽는다.
                    val f = app.location.fix.value
                    when {
                        !locGate.granted.value -> locGate.request()
                        f == null -> ctx.toast(noLocation)
                        f.ageMs() >= LocationStamp.FRESH_MS -> staleLocation = f
                        else -> app.mesh.sendLocation(roomId, f.lat, f.lon, f.locationStamp())
                    }
                    attachOpen = false
                },
                onVoice = { voiceOpen = true; attachOpen = false },
            )
        }
    }

    staleLocation?.let { fix ->
        val stamp = remember(fix) { fix.locationStamp() }
        AlertDialog(
            onDismissRequest = { staleLocation = null },
            title = { Text(stringResource(R.string.ms_stale_fix_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FixDetails(stamp)
                    Text(stringResource(R.string.ms_stale_fix_hint))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (locGate.granted.value) app.mesh.sendLocation(roomId, fix.lat, fix.lon, stamp)
                    staleLocation = null
                }) { Text(stringResource(R.string.ms_send_stale_fix)) }
            },
            dismissButton = {
                TextButton(onClick = { staleLocation = null }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }

    if (showInfo) RoomInfoDialog(room, rooms) { showInfo = false }
    attachAction?.let { action -> AttachFlow(roomId, action) { attachAction = null } }
    if (voiceOpen) VoiceMemoDialog(roomId) { voiceOpen = false }
    actionMessage?.let { message -> MessageActionHost(room, message) { actionMessage = null } }
    viewerMessage?.let { message -> PhotoViewerDialog(message) { viewerMessage = null } }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.ms_delete_title)) },
            text = { Text(stringResource(if (room.kind == RoomKind.DM) R.string.ms_delete_dm else R.string.ms_delete_other)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    app.mesh.deleteRoom(roomId)
                    onBack()
                }) { Text(stringResource(R.string.common_delete), color = Sos) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

/** 대화방 안 검색 줄. 결과가 있으면 "현재/전체"와 이전·다음 버튼이 나온다. */
@Composable
private fun ChatSearchBar(
    query: String, onQuery: (String) -> Unit, current: Int, count: Int,
    onPrev: () -> Unit, onNext: () -> Unit, onClose: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.ms_search_close)) }
        TextField(
            query, onQuery, Modifier.weight(1f).focusRequester(focus), singleLine = true,
            placeholder = { Text(stringResource(R.string.ms_search_hint)) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onPrev() }),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            ),
        )
        if (query.isNotBlank()) {
            Text(
                if (count == 0) stringResource(R.string.ms_search_none) else stringResource(R.string.ms_count_fmt, current + 1, count),
                fontSize = 12.sp, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onPrev, enabled = count > 0) { Icon(Icons.Default.KeyboardArrowUp, stringResource(R.string.ms_search_prev)) }
        IconButton(onClick = onNext, enabled = count > 0) { Icon(Icons.Default.KeyboardArrowDown, stringResource(R.string.ms_search_next)) }
    }
}

/** 카카오톡처럼 입력줄 아래에 펼쳐지는 첨부 패널. SOS 방에서는 현재 위치만 보낼 수 있다. */
@Composable
private fun AttachPanel(full: Boolean, onAction: (AttachAction) -> Unit, onLocation: () -> Unit, onVoice: () -> Unit) {
    Column(Modifier.fillMaxWidth().tile(MaterialTheme.colorScheme.surfaceVariant).padding(top = 16.dp, bottom = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            if (full) PanelItem(Icons.Default.PhotoLibrary, R.string.ms_panel_album, Color(0xFF43A047), Modifier.weight(1f)) { onAction(AttachAction.PHOTO) }
            PanelItem(Icons.Default.MyLocation, R.string.ms_panel_location, Color(0xFF1E88E5), Modifier.weight(1f), onLocation)
            if (full) {
                PanelItem(Icons.Default.Mic, R.string.vm_panel, Color(0xFFD81B60), Modifier.weight(1f), onVoice)
                PanelItem(Icons.Default.Place, R.string.ms_panel_places, Color(0xFFF4511E), Modifier.weight(1f)) { onAction(AttachAction.PLACES) }
                PanelItem(Icons.Default.Timeline, R.string.ms_panel_routes, Color(0xFF8E24AA), Modifier.weight(1f)) { onAction(AttachAction.ROUTES) }
            } else {
                Box(Modifier.weight(1f))
                Box(Modifier.weight(1f))
                Box(Modifier.weight(1f))
                Box(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun PanelItem(icon: ImageVector, @StringRes label: Int, tint: Color, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clickable(onClick = onClick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(54.dp).background(tint, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Color.White)
        }
        Text(stringResource(label), fontSize = 12.sp, maxLines = 2, textAlign = TextAlign.Center)
    }
}

@Composable
private fun RoomInfoDialog(room: Room, rooms: List<RoomSummary>, onDismiss: () -> Unit) {
    val app = LocalApp.current
    val status by app.mesh.status.collectAsStateWithLifecycle()
    val isOwner = room.kind == RoomKind.GROUP && room.ownerPub == status.userPub && !room.closed
    var editing by remember { mutableStateOf(false) }
    if (editing) {
        FriendEditDialog(room, onDismiss = { editing = false })
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(roomTitle(room)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (room.kind == RoomKind.DM) {
                    if (room.displayName != room.name) Text(stringResource(R.string.ms_friend_their_name, room.name), fontSize = 13.sp)
                    room.peerPub?.let { Text(stringResource(R.string.ms_peer_id, fingerprintOf(it.unhex())), fontFamily = FontFamily.Monospace) }
                    Text(stringResource(if (room.directChain) R.string.ms_direct_chain else R.string.ms_direct_legacy),
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (room.memo.isNotBlank()) Text(room.memo, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { editing = true }) { Text(stringResource(R.string.ms_friend_edit)) }
                }
                if (room.kind == RoomKind.GROUP) {
                    Text(stringResource(R.string.ms_members, room.members.size), fontWeight = FontWeight.Bold)
                    room.members.forEach { member ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (member.pubHex == room.ownerPub) stringResource(R.string.ms_member_owner, member.nick) else member.nick,
                                modifier = Modifier.weight(1f),
                            )
                            if (isOwner && member.pubHex != status.userPub) {
                                TextButton(onClick = { app.mesh.removeMember(room.id, member.pubHex) }) { Text(stringResource(R.string.ms_kick), color = Sos) }
                            }
                        }
                    }
                    if (isOwner) {
                        val candidates = rooms.map { it.room }.filter { it.kind == RoomKind.DM && it.peerPub != null }
                        Text(stringResource(R.string.ms_invite_friend), fontWeight = FontWeight.Bold)
                        if (candidates.isEmpty()) Text(stringResource(R.string.ms_pair_first), fontSize = 13.sp)
                        candidates.filter { c -> room.members.none { it.pubHex == c.peerPub } }.forEach { contact ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(contact.displayName, Modifier.weight(1f))
                                TextButton(onClick = { app.mesh.addMember(room.id, contact.id) }) { Text(stringResource(R.string.ms_invite)) }
                            }
                        }
                    } else if (!room.closed) {
                        Text(stringResource(R.string.ms_owner_only), fontSize = 13.sp)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ms_close)) } },
    )
}

@Composable
private fun MessageBubble(
    room: Room, message: ChatMessage,
    highlight: String, isCurrentMatch: Boolean,
    onSavePoint: (Double, Double) -> Unit, onOpenImage: () -> Unit, onLongPress: () -> Unit,
) {
    val time = remember(message.timestamp) { SimpleDateFormat("M/d HH:mm", Locale.KOREA).format(Date(message.timestamp)) }
    val shape = RoundedCornerShape(14.dp)
    // 카카오톡처럼 보낸 시각(내 글이면 전달 상태도)은 말풍선 밖 아래쪽 옆에 둔다. 내 글은 왼쪽, 받은 글은 오른쪽.
    val state = if (message.mine) statusLabel(message.status) else ""
    val fix = remember(message.text, message.kind) {
        if (message.kind == MessageKind.LOCATION || message.kind == MessageKind.SOS) LocationStamp.read(message.text) else null
    }
    val meta: @Composable () -> Unit = {
        Column(
            Modifier.padding(horizontal = 4.dp),
            horizontalAlignment = if (message.mine) Alignment.End else Alignment.Start,
        ) {
            if (state.isNotEmpty()) Text(state, fontSize = 10.sp, color = if (message.status == MsgStatus.DELIVERED) Sky else Amber, maxLines = 1)
            Text(time, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (message.mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom,
    ) {
        if (message.mine) meta()
        Column(
            Modifier.weight(1f, fill = false).widthIn(max = 300.dp)
                .background(
                    when {
                        message.kind == MessageKind.SOS -> Color(0xFF4A1A1A)
                        message.mine -> Color(0xFF2B3A26)
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    },
                    shape,
                )
                .then(if (isCurrentMatch) Modifier.border(1.5.dp, Amber, shape) else Modifier)
                .pointerInput(message.id) { detectTapGestures(onLongPress = { onLongPress() }) }
                .semantics { onLongClick { onLongPress(); true } }
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            if (!message.mine && room.kind != RoomKind.DM) {
                val fp = remember(message.senderPub) { fingerprintOf(message.senderPub.unhex()).take(9) }
                Text("${message.senderNick} · $fp", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Sky)
                if (!message.trusted) Text(stringResource(R.string.ms_unverified), fontSize = 11.sp, color = Amber)
            }
            val attachment = message.kind == MessageKind.PLACE || message.kind == MessageKind.ROUTE || message.kind == MessageKind.IMAGE ||
                message.kind == MessageKind.VOICE
            if (attachment) AttachmentContent(message, onOpenImage = onOpenImage, onLongPress = onLongPress)
            if (message.kind == MessageKind.FAMILY_PLAN) {
                com.magicconch.survival.tools.FamilyMessage(room, message)
            } else if (message.kind == MessageKind.FAMILY_SAVED) {
                Text(stringResource(R.string.family_saved) + " · " + message.text)
            } else if (fix == null && message.text.isNotBlank() && message.kind != MessageKind.PLACE && message.kind != MessageKind.ROUTE && message.kind != MessageKind.VOICE) {
                val shown = if (message.kind == MessageKind.TEXT) com.magicconch.survival.game.nest.Invite.strip(message.text) else message.text
                Text(highlighted(shown, highlight, isCurrentMatch))
            }
            if (!message.mine && message.kind == MessageKind.TEXT && (room.kind == RoomKind.DM || room.kind == RoomKind.GROUP)) {
                val app = LocalApp.current
                com.magicconch.survival.game.nest.Invite.find(message.text, room.id)?.let { inv ->
                    Button(
                        onClick = {
                            app.pendingInvite.value = inv
                            app.pendingRoute.value = inv.route()
                        },
                        modifier = Modifier.padding(top = 4.dp),
                    ) { Text(stringResource(R.string.nest_invite_join)) }
                }
            }
            if (!attachment && message.lat != null && message.lon != null) {
                Text("📍 %.5f, %.5f".format(java.util.Locale.US, message.lat, message.lon), fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                FixDetails(fix)
                if (!message.mine) {
                    TextButton(
                        onClick = { onSavePoint(message.lat, message.lon) },
                        colors = ButtonDefaults.textButtonColors(contentColor = Amber),
                    ) { Text(stringResource(R.string.ms_save_to_map)) }
                }
            }
        }
        if (!message.mine) meta()
    }
}

/** 검색어와 겹치는 구간을 노란 배경으로 칠한다. 현재 보고 있는 결과는 더 진하게 칠한다. */
private fun highlighted(text: String, query: String, isCurrent: Boolean): AnnotatedString {
    val ranges = MessageSearch.ranges(text, query)
    if (ranges.isEmpty()) return AnnotatedString(text)
    val style = if (isCurrent) SpanStyle(background = Color(0xFFFFC107), color = Color.Black) else SpanStyle(background = Color(0x66FFC107))
    return buildAnnotatedString {
        append(text)
        ranges.forEach { addStyle(style, it.first, it.last + 1) }
    }
}

@Composable
internal fun statusLabel(status: MsgStatus): String = when (status) {
    MsgStatus.WAITING -> stringResource(R.string.ms_status_waiting)
    MsgStatus.FORWARDED -> stringResource(R.string.ms_link_queued)
    MsgStatus.DELIVERED -> stringResource(R.string.ms_recipient_confirmed)
    MsgStatus.NO_LONGER_QUEUED -> stringResource(R.string.ms_local_queue_ended)
    MsgStatus.RECEIVED -> ""
}

private fun com.magicconch.survival.location.Fix.locationStamp() =
    LocationStamp.fromAge(System.currentTimeMillis(), ageMs(), accuracy)

@Composable
private fun FixDetails(fix: LocationStamp?) {
    val time = remember(fix) {
        fix?.let { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it.measuredAt)) }
    }
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Text(
        if (time == null) stringResource(R.string.ms_fix_time_unknown) else stringResource(R.string.ms_fix_time, time),
        fontSize = 12.sp, color = color,
    )
    fix?.accuracyMeters?.let { Text(stringResource(R.string.ms_fix_accuracy, it), fontSize = 12.sp, color = color) }
}
