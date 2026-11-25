package com.magicconch.survival.walkie

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicconch.survival.R
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.Moss
import com.magicconch.survival.ui.Sos
import kotlin.math.roundToInt

/**
 * 무전 채널에 들어가 있는 동안 앱 어느 화면에서나 떠 있는 작은 조작 위젯. 끌어서 옮길 수 있고,
 * 마이크 버튼을 누르고 있는 동안 송신하며, 정보 영역을 누르면 무전 화면을 연다.
 * 채널에 없거나 [WalkieOverlayHost]가 숨기라고 하면 아무것도 그리지 않는다. 터치는 위젯 위에서만 가로챈다.
 */
@Composable
fun WalkieOverlay(onOpen: () -> Unit) {
    val joined = WalkieEngine.role != WalkieEngine.Role.IDLE
    // 오른쪽 아래 모서리를 기준으로 한 이동량(0 이하). 채널을 나갔다 들어와도 위치를 유지한다.
    var shift by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val layoutDirection = LocalLayoutDirection.current

    // 좌표 계산을 왼쪽→오른쪽 하나로 고정해 RTL 언어에서도 같은 방식으로 움직이게 한다.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(10.dp)) {
            if (!joined || WalkieOverlayHost.hidden > 0) return@BoxWithConstraints
            val maxX by rememberUpdatedState(constraints.maxWidth)
            val maxY by rememberUpdatedState(constraints.maxHeight)
            val cardSize by rememberUpdatedState(size)

            fun clamp(o: Offset) = Offset(
                o.x.coerceIn(-(maxX - cardSize.width).coerceAtLeast(0).toFloat(), 0f),
                o.y.coerceIn(-(maxY - cardSize.height).coerceAtLeast(0).toFloat(), 0f),
            )

            val clamped = clamp(shift)
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset { IntOffset(clamped.x.roundToInt(), clamped.y.roundToInt()) }
                    .width(196.dp)
                    .onSizeChanged { size = it }
                    // 마이크 버튼이 움직임을 소비하므로 버튼 위에서의 끌기는 위젯을 옮기지 않는다.
                    .pointerInput(Unit) {
                        detectDragGestures { change, amount ->
                            change.consume()
                            shift = clamp(shift + amount)
                        }
                    },
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                    OverlayContent(onOpen)
                }
            }
        }
    }
}

@Composable
private fun OverlayContent(onOpen: () -> Unit) {
    val talking = WalkieEngine.talking
    val speaker = WalkieEngine.speaker
    val connected = WalkieEngine.role == WalkieEngine.Role.HUB || WalkieEngine.role == WalkieEngine.Role.SPOKE
    val status = when {
        talking -> stringResource(R.string.wk_talk_talking)
        WalkieEngine.requesting -> stringResource(R.string.wk_talk_requesting)
        speaker != null -> stringResource(R.string.wk_talk_speaker, speaker)
        !connected -> stringResource(R.string.wk_status_searching)
        else -> stringResource(R.string.wk_talk_idle)
    }
    Row(
        Modifier.padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f).clickable(onClick = onOpen), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // 공개 채널·채팅방 채널은 읽을 이름이 따로 있다. 이름이 없는 코드만 "채널: 코드"로 적는다.
            val name = channelLabel(WalkieEngine.channel)
            Text(
                if (name == WalkieEngine.channel) stringResource(R.string.wk_channel_name, name) else name,
                fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                status, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = when {
                    talking -> Sos
                    connected && WalkieEngine.members > 1 -> Moss
                    else -> Amber
                },
            )
        }
        Box(
            Modifier.size(52.dp)
                .background(if (talking) Sos else if (speaker != null) MaterialTheme.colorScheme.surfaceVariant else Moss, CircleShape)
                .pushToTalk(),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.Mic, stringResource(R.string.wk_press_to_talk), tint = Color.White, modifier = Modifier.size(26.dp))
        }
    }
}

/** 떠 있는 위젯을 잠시 숨기는 화면 수. 채팅방 무전 패널이 열려 있으면 같은 조작이 두 번 보이지 않게 위젯을 숨긴다. */
object WalkieOverlayHost {
    var hidden by mutableIntStateOf(0)
}
