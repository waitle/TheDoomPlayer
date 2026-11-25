package com.magicconch.survival.walkie

import android.app.Activity
import android.media.AudioManager
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicconch.survival.R
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.Moss
import com.magicconch.survival.ui.Sky
import com.magicconch.survival.ui.Sos
import com.magicconch.survival.ui.toast
import kotlinx.coroutines.delay

/**
 * 채팅방 안에서 여는 무전 패널. 무전 화면으로 넘어가지 않고 이 방의 비공개 무전방([code])에 들어가 누르고 말한다.
 * 통신 방식은 각자의 설정이 아니라 방에서 정해진 [plan]을 따른다. 그래야 같은 방 사람이 서로를 찾는다.
 * 열면 바로 들어가고(다른 채널에 있으면 옮길지 묻는다), 닫거나 채팅방을 벗어나면 이 방에서 나온다.
 * 화면 회전처럼 다시 그려질 뿐인 경우에는 나오지 않는다. 패널이 열려 있는 동안 앱 전체에 떠 있는 위젯은 숨긴다.
 */
/** 혼자인 채로 이만큼 지나도 다른 방식의 신호가 들리면 그쪽으로 옮긴다. */
private const val FOLLOW_SETTLE_MS = 8_000L

/** 한 번 옮긴 뒤 이 시간 동안은 다시 옮기지 않는다. */
private const val FOLLOW_COOLDOWN_MS = 60_000L

@Composable
fun RoomWalkiePanel(code: String, label: String, plan: RoomWalkiePlan, onClose: () -> Unit, onOpenScreen: () -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val res = LocalResources.current
    val prefs = remember { WalkiePrefs.of(ctx) }
    val joined = WalkieEngine.role != WalkieEngine.Role.IDLE
    val here = joined && WalkieChannels.same(WalkieEngine.channel, code)
    val connected = here && (WalkieEngine.role == WalkieEngine.Role.HUB || WalkieEngine.role == WalkieEngine.Role.SPOKE)

    // 방에서 정한 방식. 멤버 수를 아직 다르게 아는 사람들이 다른 방식으로 모여 있으면 그쪽을 따라간 방식이 된다.
    // 방의 정보가 바뀌면(멤버 수가 맞춰지면) 다시 방의 방식으로 돌아간다.
    var chosen by rememberSaveable(code, plan) { mutableStateOf(plan.mode) }
    var followedAt by rememberSaveable(code) { mutableLongStateOf(0L) }

    fun mode(): WalkieEngine.Mode = chosen

    fun start() {
        WalkiePrefs.label(ctx, code, label)
        val nick = prefs.getString(WalkiePrefs.KEY_NICK, "").orEmpty().ifBlank { DeviceName.get(ctx) }.take(WalkiePeer.MAX_NICK)
        val output = runCatching { WalkieOutput.valueOf(prefs.getString(WalkiePrefs.KEY_OUTPUT, "").orEmpty()) }.getOrDefault(WalkieOutput.SPEAKER)
        WalkieService.start(ctx, code, nick.trim(), mode(), output, RoomChannel.limitFor(mode()))
    }

    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (missingRequired(ctx, mode()).isEmpty()) start() else ctx.toast(res.getString(R.string.wk_perm_needed))
    }

    fun join() {
        val m = mode()
        when {
            m == WalkieEngine.Mode.BLE && !WalkieBleTransport.available(ctx) -> ctx.toast(res.getString(R.string.wk_ble_unsupported))
            m == WalkieEngine.Mode.NEARBY && !playServicesReady(ctx) -> ctx.toast(res.getString(R.string.wk_no_play_services))
            missingRequired(ctx, m).isNotEmpty() -> permissions.launch(walkiePermissions(m).toTypedArray())
            else -> start()
        }
    }

    // 다른 채널에 있으면 그 채널을 말없이 끊지 않는다. 사람이 옮기기를 누른다.
    // 같은 방에 다른 방식으로 들어가 있으면(무전 화면에서 들어갔거나 방 인원이 바뀐 경우) 방의 방식으로 다시 들어간다.
    LaunchedEffect(code, chosen) {
        if (WalkieEngine.role == WalkieEngine.Role.IDLE || (here && WalkieEngine.mode != chosen)) join()
    }

    // 같은 방 사람이 다른 방식으로 모여 있는지 채널 신호로 살핀다. 혼자인 채로 잠시 지나도 그대로면 그쪽으로 옮긴다.
    DisposableEffect(code) {
        WalkiePresence.watch(ctx, listOf(code))
        onDispose { WalkiePresence.unwatch() }
    }
    val heard = WalkiePresence.recent[WalkieChannel.normalize(code)].orEmpty()
    val alone = here && WalkieEngine.alone
    LaunchedEffect(heard, alone) {
        if (!alone) return@LaunchedEffect
        delay(FOLLOW_SETTLE_MS) // 들어가자마자는 원래 방식으로 이어질 시간을 준다.
        val target = RoomChannel.followMode(WalkieEngine.mode, WalkieEngine.myId, WalkieEngine.alone, heard) ?: return@LaunchedEffect
        val now = SystemClock.elapsedRealtime()
        if (followedAt != 0L && now - followedAt < FOLLOW_COOLDOWN_MS) return@LaunchedEffect // 왔다 갔다 하지 않게 한다.
        followedAt = now
        chosen = target
    }

    DisposableEffect(code) {
        WalkieOverlayHost.hidden++
        val activity = ctx as? Activity
        val before = activity?.volumeControlStream
        activity?.volumeControlStream = AudioManager.STREAM_VOICE_CALL
        onDispose {
            WalkieOverlayHost.hidden--
            before?.let { activity.volumeControlStream = it }
            WalkieEngine.release() // 누른 채 패널이 사라져도 송신이 남지 않게 한다.
            val rotating = activity?.isChangingConfigurations == true
            if (!rotating && WalkieEngine.role != WalkieEngine.Role.IDLE && WalkieChannels.same(WalkieEngine.channel, code)) {
                WalkieEngine.leave()
                WalkieService.stop(ctx)
            }
        }
    }
    // 장갑을 끼었을 때는 볼륨 내림 키를 누르고 있는 동안 송신한다.
    com.magicconch.survival.ui.VolumeDownKey(enabled = here) { down -> if (down) WalkieEngine.press() else WalkieEngine.release() }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
    ) {
        Column(Modifier.padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Lock, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(label, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val modeName = stringResource(if (chosen == WalkieEngine.Mode.BLE) R.string.wk_mode_ble else R.string.wk_mode_nearby)
                    val cap = RoomChannel.limitFor(chosen)
                    val limit = if (cap > 0) " · " + stringResource(R.string.wk_room_limit, cap) else ""
                    Text("${PrivateRoom.pretty(code)} · $modeName$limit", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = onOpenScreen) { Icon(Icons.Default.OpenInFull, stringResource(R.string.wk_room_full), modifier = Modifier.size(20.dp)) }
                IconButton(onClick = onClose) { Icon(Icons.Default.Close, stringResource(R.string.wk_room_close)) }
            }
            if (joined && !here) {
                Text(
                    stringResource(R.string.wk_room_other, channelLabel(WalkieEngine.channel)),
                    fontSize = 13.sp, color = Amber, modifier = Modifier.padding(end = 10.dp),
                )
                TextButton(onClick = { join() }) { Text(stringResource(R.string.wk_room_switch), fontWeight = FontWeight.SemiBold) }
            } else {
                TalkRow(here, connected)
                // 권한을 거절했거나 시작이 막혔으면 다시 들어갈 길을 남긴다.
                if (!joined) TextButton(onClick = { join() }) { Text(stringResource(R.string.wk_enter), fontWeight = FontWeight.SemiBold) }
            }
            // 거리 우선 모드는 메신저를 꺼 두므로 이 방과 다른 방의 메시지·알림이 멈춘다.
            if (here && WalkieEngine.meshPaused) {
                Row(Modifier.padding(end = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Warning, null, tint = Amber, modifier = Modifier.size(16.dp))
                    Text(stringResource(R.string.wk_room_mesh_paused), fontSize = 12.sp, color = Amber)
                }
            }
            if (here) WalkieEngine.error?.let { Text(it.text(), color = Sos, fontSize = 12.sp, modifier = Modifier.padding(end = 10.dp)) }
        }
    }
}

/** 누가 말하는지, 내 마이크 크기, 누르고 말하기 버튼. 들어가기 전에는 버튼이 흐리고 눌러도 아무 일이 없다. */
@Composable
private fun TalkRow(enabled: Boolean, connected: Boolean) {
    val talking = enabled && WalkieEngine.talking
    val speaker = WalkieEngine.speaker.takeIf { enabled }
    val status = when {
        !enabled -> stringResource(R.string.wk_status_idle)
        talking -> stringResource(R.string.wk_talk_talking)
        WalkieEngine.requesting -> stringResource(R.string.wk_talk_requesting)
        speaker != null -> stringResource(R.string.wk_talk_speaker, speaker)
        !connected -> stringResource(R.string.wk_status_searching)
        WalkieEngine.members <= 1 -> stringResource(R.string.wk_status_alone)
        else -> stringResource(R.string.wk_status_members, WalkieEngine.members)
    }
    val statusColor = when {
        talking -> Sos
        speaker != null -> Sky
        connected && WalkieEngine.members > 1 -> Moss
        else -> Amber
    }
    val fill by animateColorAsState(
        when {
            !enabled -> MaterialTheme.colorScheme.surfaceVariant
            talking -> Sos
            speaker != null -> MaterialTheme.colorScheme.surfaceVariant
            else -> Moss
        },
        label = "roomTalk",
    )
    val level by animateFloatAsState(if (talking) WalkieEngine.level.coerceIn(0f, 1f) else 0f, label = "roomLevel")
    val pressLabel = stringResource(R.string.wk_press_to_talk)
    val toggleLabel = stringResource(R.string.wk_talk_toggle_a11y)
    // 화면 낭독으로 켠 송신의 누름 번호. 0이면 켜 둔 것이 없다.
    var latched by remember { mutableIntStateOf(0) }
    if (latched != 0) {
        LaunchedEffect(latched) {
            delay(LATCHED_TALK_LIMIT_MS)
            if (WalkieEngine.holding && WalkieEngine.pressSerial == latched) WalkieEngine.release()
            latched = 0
        }
    }
    Row(Modifier.padding(end = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(8.dp).background(statusColor, CircleShape))
                Text(status, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = statusColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            // 내 목소리가 마이크에 들어가는지 보여 준다. 말하지 않을 때는 비어 있다.
            LinearProgressIndicator(
                progress = { level },
                color = if (talking) Sos else Sky,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth().height(6.dp),
            )
        }
        Box(
            Modifier.size(64.dp)
                .background(fill, CircleShape)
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
            Icon(
                Icons.Default.Mic, null,
                tint = if (talking || (enabled && speaker == null)) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(30.dp),
            )
        }
    }
}
