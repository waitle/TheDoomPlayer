package com.magicconch.survival.walkie

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import com.magicconch.survival.ui.AlertDialog
import com.magicconch.survival.ui.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.magicconch.survival.R
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.AppLook
import com.magicconch.survival.ui.Moss
import com.magicconch.survival.ui.Sky
import com.magicconch.survival.ui.Sos
import com.magicconch.survival.ui.toast
import kotlinx.coroutines.delay

private const val PREFS = WalkiePrefs.PREFS
private const val KEY_NICK = WalkiePrefs.KEY_NICK
private const val KEY_CHANNEL = WalkiePrefs.KEY_CHANNEL
private const val KEY_CHANNELS = WalkiePrefs.KEY_CHANNELS
private const val KEY_MODE = WalkiePrefs.KEY_MODE
private const val KEY_OUTPUT = WalkiePrefs.KEY_OUTPUT

/** 권한 창이 실제로 떴다면 사람이 이보다 빨리 답할 수 없다. */
private const val PERMISSION_INSTANT_MS = 400L

/** 화면 낭독으로 켠 송신은 끄는 것을 잊어도 채널을 계속 막지 않도록 이만큼 지나면 저절로 끝난다. */
internal const val LATCHED_TALK_LIMIT_MS = 60_000L

internal fun walkiePermissions(mode: WalkieEngine.Mode): List<String> = buildList {
    add(Manifest.permission.RECORD_AUDIO)
    // BLE 스캔은 Android 12부터 위치 권한 없이 된다(BLUETOOTH_SCAN neverForLocation). Nearby는 12L까지 위치 권한을 요구한다.
    if (Build.VERSION.SDK_INT <= (if (mode == WalkieEngine.Mode.NEARBY) 32 else 30)) add(Manifest.permission.ACCESS_FINE_LOCATION)
    if (Build.VERSION.SDK_INT >= 31) {
        add(Manifest.permission.BLUETOOTH_ADVERTISE)
        add(Manifest.permission.BLUETOOTH_CONNECT)
        add(Manifest.permission.BLUETOOTH_SCAN)
    }
    if (Build.VERSION.SDK_INT >= 33) {
        if (mode == WalkieEngine.Mode.NEARBY) add(Manifest.permission.NEARBY_WIFI_DEVICES)
        add(Manifest.permission.POST_NOTIFICATIONS)
    }
}

/** 알림 권한은 없어도 동작하므로 필수 권한에서 뺀다. */
internal fun missingRequired(ctx: Context, mode: WalkieEngine.Mode): List<String> = walkiePermissions(mode)
    .filter { it != Manifest.permission.POST_NOTIFICATIONS }
    .filter { ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED }

internal fun playServicesReady(ctx: Context): Boolean =
    GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(ctx) == ConnectionResult.SUCCESS

/** 입장 전후를 나누지 않는 한 화면. 채널에 있는 동안 채널이나 모드를 고르면 그쪽으로 바로 옮겨 간다. */
@Composable
fun WalkieScreen() {
    val ctx = LocalContext.current
    val res = LocalResources.current
    val prefs = remember { ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    // 이름을 정한 적이 없으면 스마트폰에 설정된 기기 이름으로 시작한다.
    var nick by remember { mutableStateOf(prefs.getString(KEY_NICK, "").orEmpty().ifBlank { DeviceName.get(ctx) }.take(WalkiePeer.MAX_NICK)) }
    var code by remember { mutableStateOf(if (WalkieEngine.role != WalkieEngine.Role.IDLE) WalkieEngine.channel else prefs.getString(KEY_CHANNEL, "").orEmpty()) }
    // 이전 버전에서 직접 입력한 코드도 목록에 남긴다.
    var channels by remember { mutableStateOf(WalkieChannels.add(WalkieChannels.decode(prefs.getString(KEY_CHANNELS, null)), code)) }
    var mode by remember {
        mutableStateOf(
            if (WalkieEngine.role != WalkieEngine.Role.IDLE) WalkieEngine.mode
            else runCatching { WalkieEngine.Mode.valueOf(prefs.getString(KEY_MODE, "").orEmpty()) }.getOrDefault(WalkieEngine.Mode.BLE),
        )
    }
    var output by remember {
        mutableStateOf(runCatching { WalkieOutput.valueOf(prefs.getString(KEY_OUTPUT, "").orEmpty()) }.getOrDefault(WalkieOutput.SPEAKER))
    }
    var adding by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    var addingPrivate by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<String?>(null) }
    val hasEarpiece = remember { WalkieAudioRoute.hasEarpiece(ctx) }
    val joined = WalkieEngine.role != WalkieEngine.Role.IDLE

    fun saveChannels(list: List<String>) {
        channels = list
        prefs.edit().putString(KEY_CHANNELS, WalkieChannels.encode(list)).apply()
    }

    fun enter() {
        prefs.edit().putString(KEY_NICK, nick.trim()).putString(KEY_CHANNEL, code.trim()).putString(KEY_MODE, mode.name).apply()
        WalkieService.start(ctx, code.trim(), nick.trim(), mode, output)
    }

    fun chooseOutput(selected: WalkieOutput) {
        output = selected
        prefs.edit().putString(KEY_OUTPUT, selected.name).apply()
        WalkieEngine.selectOutput(selected)
    }

    var canScan by remember { mutableStateOf(WalkiePresence.canScan(ctx)) }

    /** 권한이 새로 생겼을 수 있으니 탐색을 다시 건다. 이미 듣고 있으면 아무 일도 없다. */
    fun rewatch() {
        canScan = WalkiePresence.canScan(ctx)
        WalkiePresence.watch(ctx, channels)
    }

    var scanAskedAt by remember { mutableStateOf(0L) }
    val scanPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        rewatch()
        // "다시 묻지 않음"으로 거절해 둔 권한은 창이 뜨지 않고 곧바로 거절로 돌아온다. 그때는 직접 켤 수 있는 앱 설정을 연다.
        if (!granted && SystemClock.elapsedRealtime() - scanAskedAt < PERMISSION_INSTANT_MS) {
            runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))) }
        }
    }

    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        rewatch()
        if (missingRequired(ctx, mode).isEmpty()) enter() else {
            ctx.toast(res.getString(R.string.wk_perm_needed))
            // 들어가 있는 채널은 그대로이므로 화면도 실제 상태로 되돌린다.
            if (WalkieEngine.role != WalkieEngine.Role.IDLE) {
                code = WalkieEngine.channel
                mode = WalkieEngine.mode
            }
        }
    }

    /** [targetMode]를 쓸 수 있으면 [targetCode] 채널로 들어간다. 이미 채널에 있으면 그 채널에서 옮겨 간다. */
    fun connect(targetCode: String, targetMode: WalkieEngine.Mode) {
        when {
            targetMode == WalkieEngine.Mode.BLE && !WalkieBleTransport.available(ctx) -> ctx.toast(res.getString(R.string.wk_ble_unsupported))
            targetMode == WalkieEngine.Mode.NEARBY && !playServicesReady(ctx) -> ctx.toast(res.getString(R.string.wk_no_play_services))
            else -> {
                code = targetCode
                mode = targetMode
                if (missingRequired(ctx, targetMode).isEmpty()) enter() else permissions.launch(walkiePermissions(targetMode).toTypedArray())
            }
        }
    }

    // 콜백이 그려질 때의 값을 들고 있지 않도록 입장 여부는 누른 시점에 읽는다.
    fun chooseChannel(selected: String) {
        if (WalkieEngine.role == WalkieEngine.Role.IDLE) code = selected
        else if (!WalkieChannels.same(selected, WalkieEngine.channel)) connect(selected, mode)
    }

    fun chooseMode(selected: WalkieEngine.Mode) {
        if (WalkieEngine.role == WalkieEngine.Role.IDLE) mode = selected
        else if (selected != WalkieEngine.mode) connect(code, selected)
    }

    // 볼륨 버튼이 무전 음량을 조절하게 한다.
    // 화면이 보이는 동안 저장된 채널마다 누가 있는지 자동으로 찾는다.
    val watched by rememberUpdatedState(channels)
    LifecycleStartEffect(Unit) {
        canScan = WalkiePresence.canScan(ctx) // 앱 설정에서 권한을 켜고 돌아왔을 수 있다.
        WalkiePresence.watch(ctx, watched)
        onStopOrDispose {
            WalkiePresence.unwatch()
            // 홈으로 나가거나 화면이 꺼지면 손을 뗀 것으로 본다. 화면 낭독으로 켜 둔 송신이나 누르고 있던 볼륨 키가 채널을 붙잡지 않게 한다.
            WalkieEngine.release()
        }
    }
    LaunchedEffect(channels) { WalkiePresence.watch(ctx, channels) }

    DisposableEffect(Unit) {
        val activity = ctx as? Activity
        val before = activity?.volumeControlStream
        activity?.volumeControlStream = AudioManager.STREAM_VOICE_CALL
        onDispose {
            before?.let { activity.volumeControlStream = it }
            WalkieEngine.release() // 누른 채 화면을 벗어나도 송신이 남지 않게 한다.
        }
    }

    // 화면은 스크롤하지 않는다. 채널 목록만 가운데에서 스크롤되고, 누르고 말하기는 늘 화면 아래 같은 자리에 있다.
    Column(
        Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        com.magicconch.survival.ui.ToolTitle(stringResource(R.string.wk_title))
        com.magicconch.survival.ui.ToolBarActions {
            IconButton(onClick = { settingsOpen = true }) { Icon(Icons.Default.Settings, stringResource(R.string.wk_settings)) }
        }
        if (WalkieEngine.meshPaused) Text(stringResource(R.string.wk_mesh_paused), fontSize = 12.sp, color = Amber)
        // 블루투스가 꺼져 있으면 채널에 들어가도 아무도 찾지 못한다. 들어가기 전에 켜게 한다.
        com.magicconch.survival.ui.BluetoothOffPrompt(stringResource(R.string.wk_beacon_err_bt_off))
        // 장갑을 끼었거나 손이 젖었을 때는 볼륨 내림 키를 누르고 있는 동안 송신한다.
        com.magicconch.survival.ui.VolumeDownKey(enabled = joined) { down -> if (down) WalkieEngine.press() else WalkieEngine.release() }
        ChannelList(
            channels = channels,
            selected = code,
            joinedChannel = WalkieEngine.channel.takeIf { joined },
            canScan = canScan,
            needsLocation = WalkiePresence.locationOff,
            onOpenLocation = { runCatching { ctx.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) } },
            onAllowScan = {
                scanAskedAt = SystemClock.elapsedRealtime()
                scanPermission.launch(WalkiePresence.scanPermission())
            },
            onSelect = { chooseChannel(it) },
            onDelete = { deleting = it },
            onAdd = { adding = true },
            onAddPrivate = { addingPrivate = true },
            modifier = Modifier.weight(1f),
        )
        Console(
            joined = joined,
            selected = code,
            onEnter = { connect(code, mode) },
            onLeave = {
                WalkieEngine.leave() // 서비스 시작을 기다리지 않고 화면과 무선을 바로 멈춘다.
                WalkieService.stop(ctx)
            },
        )
    }

    if (settingsOpen) {
        AlertDialog(
            onDismissRequest = { settingsOpen = false },
            title = { Text(stringResource(R.string.wk_settings)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = nick, onValueChange = { nick = it.take(WalkiePeer.MAX_NICK) }, singleLine = true, enabled = !joined,
                        label = { Text(stringResource(R.string.wk_nick_label)) }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth(),
                    )
                    SettingLabel(stringResource(R.string.wk_mode_label))
                    Segmented(
                        options = listOf(WalkieEngine.Mode.BLE to stringResource(R.string.wk_mode_ble), WalkieEngine.Mode.NEARBY to stringResource(R.string.wk_mode_nearby)),
                        selected = mode,
                        onSelect = { chooseMode(it) },
                    )
                    if (hasEarpiece) {
                        SettingLabel(stringResource(R.string.wk_output_label))
                        Segmented(
                            options = listOf(WalkieOutput.SPEAKER to stringResource(R.string.wk_output_speaker), WalkieOutput.EARPIECE to stringResource(R.string.wk_output_earpiece)),
                            selected = output,
                            onSelect = { chooseOutput(it) },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    settingsOpen = false
                    if (!joined) prefs.edit().putString(KEY_NICK, nick.trim()).putString(KEY_MODE, mode.name).apply()
                }) { Text(stringResource(R.string.common_ok)) }
            },
        )
    }

    if (adding) {
        AddChannelDialog(
            onDismiss = { adding = false },
            onAdd = { added ->
                adding = false
                val list = WalkieChannels.add(channels, added)
                saveChannels(list)
                // 대소문자만 다른 코드를 넣었으면 이미 있는 항목을 고른다.
                list.firstOrNull { WalkieChannels.same(it, added) }?.let { chooseChannel(it) }
            },
        )
    }
    if (addingPrivate) {
        PrivateRoomDialog(
            onDismiss = { addingPrivate = false },
            onAdd = { added, label ->
                addingPrivate = false
                // 목록에는 알아보기 힘든 코드 대신 넣은 암호를 이름으로 보여 준다.
                if (label != null) prefs.edit().putString(
                    WalkiePrefs.KEY_BOOK, ChannelBook.decode(prefs.getString(WalkiePrefs.KEY_BOOK, null)).with(added, label).encode(),
                ).apply()
                val list = WalkieChannels.add(channels, added)
                saveChannels(list)
                list.firstOrNull { WalkieChannels.same(it, added) }?.let { chooseChannel(it) }
            },
        )
    }
    deleting?.let { target ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.wk_channel_delete_q, target)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    saveChannels(WalkieChannels.remove(channels, target))
                    prefs.edit().putString(WalkiePrefs.KEY_BOOK, ChannelBook.decode(prefs.getString(WalkiePrefs.KEY_BOOK, null)).without(target).encode()).apply()
                    if (WalkieChannels.same(code, target)) code = ""
                    // 마지막에 들어간 채널로 남아 있으면 다음에 화면을 열 때 목록에 되살아난다.
                    if (WalkieChannels.same(prefs.getString(KEY_CHANNEL, "").orEmpty(), target)) prefs.edit().remove(KEY_CHANNEL).apply()
                }) { Text(stringResource(R.string.common_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

/** 둥근 모서리의 묶음 카드. */
@Composable
private fun Panel(border: BorderStroke? = null, content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceVariant, border = border) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
}

@Composable
private fun SettingLabel(text: String) {
    Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** 둘 중 하나를 고르는 칸. 언어마다 낱말 길이가 달라 두 줄까지 허용한다. */
@Composable
private fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().padding(4.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            options.forEach { (value, label) ->
                val on = value == selected
                Surface(
                    selected = on, onClick = { onSelect(value) },
                    shape = RoundedCornerShape(10.dp),
                    color = if (on) MaterialTheme.colorScheme.primary else Color.Transparent,
                    contentColor = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f).heightIn(min = 44.dp).semantics { role = Role.RadioButton },
                ) {
                    Box(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
                        Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
internal fun channelLabel(code: String): String {
    if (WalkieChannels.isPublic(code)) return stringResource(R.string.wk_public_channel, code.trim())
    // 채팅방에서 연 채널은 알아볼 수 없는 코드 대신 방 이름을 보여 준다.
    val ctx = LocalContext.current
    val named = remember(code) { ChannelBook.load(ctx).labelOf(code) }
    return named ?: if (PrivateRoom.isPrivate(code)) stringResource(R.string.wk_private_channel, PrivateRoom.pretty(code)) else code
}

/** 채널 머리글자를 담는 동그란 표식. 공개 채널은 번호, 비공개 방은 자물쇠, 나머지는 #. */
@Composable
internal fun ChannelBadge(code: String, active: Boolean) {
    val color = if (active) Moss else MaterialTheme.colorScheme.surface
    Box(Modifier.size(40.dp).background(color, CircleShape), contentAlignment = Alignment.Center) {
        if (PrivateRoom.isPrivate(code)) {
            Icon(
                Icons.Default.Lock, stringResource(R.string.wk_private_title),
                tint = if (active) onAccent() else MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp),
            )
            return@Box
        }
        Text(
            if (WalkieChannels.isPublic(code)) code.trim() else "#",
            fontSize = 17.sp, fontWeight = FontWeight.Bold,
            color = if (active) onAccent() else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** 초록 바탕 위에 올리는 글자색. 어두운 화면의 초록은 밝아서 흰 글자가 묻힌다. */
private fun onAccent(): Color = if (AppLook.light) Color.White else Color(0xFF0B1F0D)

// ---------- 송신 영역 ----------

/** 지금 있는(또는 들어갈) 채널, 접속자, 누르고 말하기 버튼을 한 카드에 모은다. */
@Composable
private fun Console(joined: Boolean, selected: String, onEnter: () -> Unit, onLeave: () -> Unit) {
    val connected = WalkieEngine.role == WalkieEngine.Role.HUB || WalkieEngine.role == WalkieEngine.Role.SPOKE
    val talking = WalkieEngine.talking
    val speaker = WalkieEngine.speaker
    val shown = if (joined) WalkieEngine.channel else selected
    val accent = when {
        talking -> Sos
        speaker != null -> Sky
        else -> null
    }
    Panel(border = accent?.let { BorderStroke(1.5.dp, it) }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (shown.isNotBlank()) ChannelBadge(shown, active = joined)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    if (shown.isBlank()) stringResource(R.string.wk_pick_channel) else channelLabel(shown),
                    fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                val good = connected && WalkieEngine.members > 1
                StatusLine(
                    text = when {
                        !joined -> stringResource(R.string.wk_status_idle)
                        !connected -> stringResource(R.string.wk_status_searching)
                        !good -> stringResource(R.string.wk_status_alone)
                        else -> stringResource(R.string.wk_status_members, WalkieEngine.members)
                    },
                    color = if (!joined) MaterialTheme.colorScheme.onSurfaceVariant else if (good) Moss else Amber,
                )
            }
            if (joined) TextButton(onClick = onLeave) { Text(stringResource(R.string.wk_leave), color = Sos, fontWeight = FontWeight.SemiBold) }
        }
        if (joined) Members(connected)
        TalkButton(joined)
        if (joined) {
            WalkieEngine.linkInfo?.let {
                Text(it.text(), fontSize = 12.sp, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth())
            }
        } else {
            Button(
                onClick = onEnter, enabled = selected.isNotBlank(),
                shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) { Text(stringResource(R.string.wk_enter), fontSize = 16.sp, fontWeight = FontWeight.Bold) }
        }
        WalkieEngine.error?.let { Text(it.text(), color = Sos, fontSize = 13.sp) }
    }
}

@Composable
private fun StatusLine(text: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Text(text, fontSize = 13.sp, color = color, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * 지금 채널의 접속자. 이름은 근처에서 직접 들린 신호에서 오고 인원수는 중심 기기가 알려 준다.
 * 연결은 됐지만 신호가 닿지 않는 사람은 이름 대신 +N으로 보인다.
 */
@Composable
private fun Members(connected: Boolean) {
    val names = WalkiePresence.on(WalkieEngine.channel)
    val unnamed = if (connected) (WalkieEngine.members - 1 - names.size).coerceAtLeast(0) else 0
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        NameChip(stringResource(R.string.wk_me), mine = true)
        names.forEach { NameChip(it, mine = false) }
        if (unnamed > 0) NameChip("+$unnamed", mine = false)
    }
}

@Composable
private fun NameChip(name: String, mine: Boolean) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (mine) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surface,
        contentColor = if (mine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
    ) {
        Text(name, Modifier.padding(horizontal = 12.dp, vertical = 5.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 채널에 들어가기 전에는 흐리게 보이고 눌러도 아무 일이 없다. */
@Composable
private fun TalkButton(enabled: Boolean) {
    val talking = WalkieEngine.talking
    val speaker = WalkieEngine.speaker
    val fill by animateColorAsState(
        when {
            talking -> Sos
            speaker != null -> MaterialTheme.colorScheme.surface
            else -> Moss
        },
        label = "talk",
    )
    val content = when {
        talking -> Color.White
        speaker != null -> MaterialTheme.colorScheme.onSurface
        else -> onAccent()
    }
    val status = when {
        !enabled -> stringResource(R.string.wk_status_idle)
        talking -> stringResource(R.string.wk_talk_talking)
        WalkieEngine.requesting -> stringResource(R.string.wk_talk_requesting)
        speaker != null -> stringResource(R.string.wk_talk_speaker, speaker)
        else -> stringResource(R.string.wk_talk_idle)
    }
    val pressLabel = stringResource(R.string.wk_press_to_talk)
    val toggleLabel = stringResource(R.string.wk_talk_toggle_a11y)
    // 화면 낭독으로 켠 송신의 누름 번호. 0이면 켜 둔 것이 없다.
    var latched by remember { mutableStateOf(0) }
    if (latched != 0) {
        val view = LocalView.current
        LaunchedEffect(latched) {
            delay(LATCHED_TALK_LIMIT_MS)
            // 그 사이에 다른 길로 끝나고 새로 누른 송신이라면 건드리지 않는다.
            if (WalkieEngine.holding && WalkieEngine.pressSerial == latched) WalkieEngine.release()
            latched = 0
        }
        // 말하는 동안에는 화면을 만지지 않으니, 화면이 저절로 꺼지며 송신이 중간에 끊기지 않게 켜 둔다.
        DisposableEffect(view) {
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = false }
        }
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(184.dp).alpha(if (enabled) 1f else 0.35f), contentAlignment = Alignment.Center) {
            // 말이 오가는 동안에만 퍼지는 고리를 그린다. 쉬는 동안에는 화면을 다시 그리지 않는다.
            if (enabled && (talking || speaker != null)) Ripple(if (talking) Sos else Sky)
            Box(
                Modifier.size(148.dp)
                    .background(fill, CircleShape)
                    .then(if (speaker != null && !talking) Modifier.border(3.dp, Sky, CircleShape) else Modifier)
                    .pushToTalk(enabled)
                    // 화면 낭독을 쓰면 누르고 있는 동작을 할 수 없다. 두 번 탭할 때마다 송신을 켜고 끄게 한다.
                    .clearAndSetSemantics {
                        role = Role.Button
                        contentDescription = pressLabel
                        stateDescription = status
                        if (enabled) {
                            onClick(toggleLabel) {
                                if (WalkieEngine.holding) {
                                    WalkieEngine.release()
                                    latched = 0
                                } else {
                                    WalkieEngine.press()
                                    latched = WalkieEngine.pressSerial
                                }
                                true
                            }
                        } else disabled()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Default.Mic, null, tint = content, modifier = Modifier.size(44.dp))
                    Text(
                        stringResource(R.string.wk_press_to_talk), color = content, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
        }
        if (enabled) {
            Text(
                status,
                fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                color = if (talking) Sos else if (speaker != null) Sky else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun Ripple(color: Color) {
    // 값은 그리는 단계에서만 읽어, 프레임마다 다시 구성하지 않고 다시 그리기만 한다.
    val wave = rememberInfiniteTransition(label = "ripple").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1_400, easing = LinearEasing), RepeatMode.Restart),
        label = "wave",
    )
    Box(
        Modifier.fillMaxSize().drawBehind {
            val inner = 74.dp.toPx()
            val reach = size.minDimension / 2 - inner
            drawCircle(color.copy(alpha = (1f - wave.value) * 0.45f), radius = inner + reach * wave.value)
        },
    )
}

// ---------- 채널 목록 ----------

@Composable
private fun ChannelList(
    channels: List<String>,
    selected: String,
    joinedChannel: String?,
    canScan: Boolean,
    needsLocation: Boolean,
    onOpenLocation: () -> Unit,
    onAllowScan: () -> Unit,
    onSelect: (String) -> Unit,
    onDelete: (String) -> Unit,
    onAdd: () -> Unit,
    onAddPrivate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.wk_channels_title), fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            // 긴 언어의 상태 문구가 제목을 밀어내지 않도록 남는 자리만 쓴다.
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                when {
                    WalkiePresence.watching -> StatusLine(stringResource(R.string.wk_presence_scanning), Moss)
                    !canScan -> TextButton(onClick = onAllowScan) { Text(stringResource(R.string.wk_presence_allow), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    needsLocation -> TextButton(onClick = onOpenLocation) { Text(stringResource(R.string.wk_presence_location), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
            FilledTonalIconButton(onClick = onAddPrivate) { Icon(Icons.Default.Lock, stringResource(R.string.wk_private_title)) }
            FilledTonalIconButton(onClick = onAdd) { Icon(Icons.Default.Add, stringResource(R.string.wk_channel_add)) }
        }
        // 채널이 많아지면 이 목록만 스크롤된다.
        LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(channels, key = { WalkieChannel.normalize(it) }) { c ->
                val here = joinedChannel != null && WalkieChannels.same(c, joinedChannel)
                ChannelRow(
                    code = c,
                    chosen = WalkieChannels.same(selected, c),
                    joined = here,
                    // 지금 들어가 있는 채널은 지우지 못한다. 나간 뒤에 지운다.
                    onDelete = if (here) null else ({ onDelete(c) }),
                    onClick = { onSelect(c) },
                )
            }
        }
    }
}

@Composable
internal fun ChannelRow(code: String, chosen: Boolean, joined: Boolean, onDelete: (() -> Unit)?, onClick: () -> Unit) {
    val names = WalkiePresence.on(code)
    val connected = WalkieEngine.role == WalkieEngine.Role.HUB || WalkieEngine.role == WalkieEngine.Role.SPOKE
    // 들어가 있는 채널은 중심 기기가 알려 준 인원(나 포함)이 더 정확하다.
    val count = if (joined && connected) maxOf(WalkieEngine.members, names.size + 1) else names.size + if (joined) 1 else 0
    val listed = if (joined) listOf(stringResource(R.string.wk_me)) + names else names
    Surface(
        selected = chosen, onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = if (chosen) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant,
        border = if (chosen) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp).heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ChannelBadge(code, active = joined)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(channelLabel(code), Modifier.weight(1f, fill = false), fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (joined) Text(stringResource(R.string.wk_joined_badge), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Moss, maxLines = 1)
                }
                Text(
                    when {
                        listed.isNotEmpty() -> listed.joinToString(stringResource(R.string.wk_list_sep))
                        // 듣고 있지 않을 때 "아무도 없음"이라고 하면 거짓말이 된다.
                        WalkiePresence.watching -> stringResource(R.string.wk_presence_none)
                        else -> "—"
                    },
                    fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (names.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
            }
            if (count > 0) HeadCount(count)
            if (onDelete != null) {
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Close, stringResource(R.string.common_delete), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                }
            } else {
                Box(Modifier.size(8.dp))
            }
        }
    }
}

@Composable
internal fun HeadCount(count: Int) {
    // 숫자만 읽어 주면 무엇의 수인지 알 수 없다.
    val spoken = stringResource(R.string.wk_presence_count, count)
    Surface(shape = RoundedCornerShape(50), color = Moss.copy(alpha = 0.18f), contentColor = Moss, modifier = Modifier.clearAndSetSemantics { contentDescription = spoken }) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(Icons.Default.Group, null, modifier = Modifier.size(16.dp))
            Text(count.toString(), fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun AddChannelDialog(onDismiss: () -> Unit, onAdd: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.wk_channel_add)) },
        text = {
            OutlinedTextField(
                value = text, onValueChange = { text = it.take(WalkieChannels.MAX_CODE) }, singleLine = true,
                label = { Text(stringResource(R.string.wk_channel_label)) }, modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onAdd(text) }) { Text(stringResource(R.string.common_ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/**
 * 비공개 방. 함께 쓸 암호(아무 낱말)를 넣으면 정해진 규칙([PrivateRoom.fromPhrase])으로 방 코드를 만들어 들어간다.
 * 같은 암호를 넣은 사람끼리만 같은 방이 되므로 긴 코드를 불러 줄 필요가 없다. `K3M9P-2XQ7D` 꼴의 받은 코드도 그대로 받는다.
 * 비공개 방은 코드를 저장한 사람에게만 주변 탐색에 잡히므로 암호를 모르는 사람의 목록에는 나오지 않는다.
 */
@Composable
private fun PrivateRoomDialog(onDismiss: () -> Unit, onAdd: (code: String, label: String?) -> Unit) {
    val ctx = LocalContext.current
    val res = LocalResources.current
    var text by remember { mutableStateOf("") }
    val code = PrivateRoom.resolve(text)
    val isCode = PrivateRoom.asCode(text) != null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.wk_private_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.wk_private_phrase_body), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = text, onValueChange = { text = it.take(40) }, singleLine = true,
                    label = { Text(stringResource(R.string.wk_private_phrase_label)) },
                    isError = text.isNotBlank() && code == null,
                    supportingText = {
                        Text(
                            when {
                                text.isBlank() -> stringResource(R.string.wk_private_phrase_hint)
                                code == null -> stringResource(R.string.wk_private_phrase_short)
                                else -> stringResource(R.string.wk_private_phrase_code, PrivateRoom.pretty(code))
                            },
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (code != null && !isCode) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                    TextButton(onClick = {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText(res.getString(R.string.wk_private_title), text.trim()))
                        ctx.toast(res.getString(R.string.wk_private_copied))
                    }) { Text(stringResource(R.string.wk_private_copy)) }
                    TextButton(onClick = {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, res.getString(R.string.wk_private_share_phrase, text.trim()))
                        runCatching { ctx.startActivity(Intent.createChooser(send, null)) }
                    }) { Text(stringResource(R.string.wk_private_share)) }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = code != null, onClick = { code?.let { onAdd(it, if (isCode) null else text.trim()) } }) {
                Text(stringResource(R.string.wk_private_join))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}
