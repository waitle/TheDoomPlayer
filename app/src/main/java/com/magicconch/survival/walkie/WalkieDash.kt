package com.magicconch.survival.walkie

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import com.magicconch.survival.R
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.Moss

/** 저장해 둔 채널 목록. 들어가 있는 채널이나 마지막으로 고른 채널이 목록에 없으면 함께 보인다. */
private fun savedChannels(ctx: Context): List<String> {
    val prefs = ctx.getSharedPreferences(WalkiePrefs.PREFS, Context.MODE_PRIVATE)
    val current = if (WalkieEngine.role != WalkieEngine.Role.IDLE) WalkieEngine.channel else prefs.getString(WalkiePrefs.KEY_CHANNEL, "").orEmpty()
    return WalkieChannels.add(WalkieChannels.decode(prefs.getString(WalkiePrefs.KEY_CHANNELS, null)), current)
}

/** 대시보드 무전 칸의 머리에 붙는 한 줄 상태와 그 색. */
@Composable
fun walkieDashStatus(): Pair<String, Color> {
    val joined = WalkieEngine.role != WalkieEngine.Role.IDLE
    val connected = WalkieEngine.role == WalkieEngine.Role.HUB || WalkieEngine.role == WalkieEngine.Role.SPOKE
    val good = connected && WalkieEngine.members > 1
    val text = when {
        !joined -> stringResource(R.string.wk_status_idle)
        !connected -> stringResource(R.string.wk_status_searching)
        !good -> stringResource(R.string.wk_status_alone)
        else -> stringResource(R.string.wk_status_members, WalkieEngine.members)
    }
    return text to if (!joined) MaterialTheme.colorScheme.onSurfaceVariant else if (good) Moss else Amber
}

/**
 * 대시보드에서 무전 화면을 여는 중인지. 화면을 옮길 때는 새 화면이 먼저 시작하고 떠나는 홈이 뒤에 멈춘다.
 * 그때 홈이 듣기를 놓으면 무전 화면이 막 이어받은 탐색이 잠시 뒤 끊기므로, 이 경우에는 놓지 않고 무전 화면에 맡긴다.
 * 메인 스레드에서만 쓴다.
 */
private var handingOff = false

/** 홈에서 무전 화면을 곧장 연다. 홈 화면이 가는 길을 모두 이것으로 감싼다. */
fun openWalkieFromDash(onOpen: () -> Unit) {
    handingOff = true
    onOpen()
}

/**
 * 태블릿 대시보드의 무전 채널 목록. 채널을 누르면 그 채널을 고른 채로 무전 화면을 연다.
 * 보이는 동안 저장된 채널마다 누가 있는지 듣는다(무전 화면과 같은 탐색을 같이 쓴다). 권한 창과 송신 버튼은 무전 화면이 맡는다.
 */
@Composable
fun WalkieDashChannels(onOpen: () -> Unit) {
    val ctx = LocalContext.current
    var channels by remember { mutableStateOf(savedChannels(ctx)) }
    // 무전 화면에서 채널을 더하거나 지우고 돌아왔을 수 있다.
    LifecycleResumeEffect(Unit) {
        channels = savedChannels(ctx)
        onPauseOrDispose { }
    }
    // 알림이나 다른 화면에서 채널에 들어가고 나가면 목록에 보일 지금 채널도 바뀐다.
    LaunchedEffect(WalkieEngine.role, WalkieEngine.channel) { channels = savedChannels(ctx) }
    // 무전 화면을 나와도 인원과 이름이 멈추거나 사라지지 않게, 보이는 동안 직접 듣는다.
    LifecycleStartEffect(Unit) {
        handingOff = false
        WalkiePresence.watch(ctx, channels)
        onStopOrDispose { if (handingOff) handingOff = false else WalkiePresence.unwatch() }
    }
    LaunchedEffect(channels) { WalkiePresence.watch(ctx, channels) }
    val joined = WalkieEngine.role != WalkieEngine.Role.IDLE
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        channels.forEach { c ->
            ChannelRow(
                code = c,
                chosen = false,
                joined = joined && WalkieChannels.same(c, WalkieEngine.channel),
                onDelete = null,
                onClick = {
                    // 들어가 있지 않을 때만 고른 채널을 남긴다. 들어가 있으면 무전 화면이 지금 채널을 그대로 보여 준다.
                    if (WalkieEngine.role == WalkieEngine.Role.IDLE) {
                        ctx.getSharedPreferences(WalkiePrefs.PREFS, Context.MODE_PRIVATE).edit().putString(WalkiePrefs.KEY_CHANNEL, c).apply()
                    }
                    onOpen()
                },
            )
        }
    }
}
