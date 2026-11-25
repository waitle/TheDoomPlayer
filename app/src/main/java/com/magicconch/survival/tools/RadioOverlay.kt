package com.magicconch.survival.tools

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
 * 라디오가 켜져 있는 동안 앱 어느 화면에서나 떠 있는 조작 위젯. 무전 위젯([com.magicconch.survival.walkie.WalkieOverlay])과 같은 방식으로
 * 끌어 옮기고, 정보 영역을 누르면 라디오 화면을 열며, 접으면 작은 버튼이 된다. 앱 밖에서는 알림이 같은 역할을 한다.
 * 위치를 기억해야 하므로 라디오 화면에서도 호출하고 [hidden] 으로 그리지만 않는다.
 *
 * @param lift 기본 위치를 모서리에서 올리는 높이. 무전 위젯이나 홈의 구조 신호 버튼을 가리지 않게 한다.
 */
@Composable
fun RadioOverlay(hidden: Boolean, lift: Dp, onOpen: () -> Unit) {
    var shift by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var collapsed by remember { mutableStateOf(false) }
    val layoutDirection = LocalLayoutDirection.current
    val liftPx = with(LocalDensity.current) { lift.toPx() }

    // 좌표 계산을 왼쪽→오른쪽 하나로 고정해 RTL 언어에서도 같은 방식으로 움직이게 한다.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(10.dp)) {
            if (hidden || !RadioPlayer.active) return@BoxWithConstraints
            val maxX by rememberUpdatedState(constraints.maxWidth)
            val maxY by rememberUpdatedState(constraints.maxHeight)
            val cardSize by rememberUpdatedState(size)
            val raised by rememberUpdatedState(liftPx)

            fun clamp(o: Offset) = Offset(
                o.x.coerceIn(-(maxX - cardSize.width).coerceAtLeast(0).toFloat(), 0f),
                o.y.coerceIn(-(maxY - cardSize.height).coerceAtLeast(0).toFloat(), 0f),
            )

            val placed = clamp(shift - Offset(0f, liftPx))
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset { IntOffset(placed.x.roundToInt(), placed.y.roundToInt()) }
                    .width(if (collapsed) 52.dp else 224.dp)
                    .onSizeChanged { size = it }
                    .pointerInput(Unit) {
                        detectDragGestures { change, amount ->
                            change.consume()
                            shift = clamp(clamp(shift - Offset(0f, raised)) + amount) + Offset(0f, raised)
                        }
                    },
                shape = if (collapsed) CircleShape else RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                    if (collapsed) CollapsedContent { collapsed = false }
                    else ExpandedContent(onOpen, onCollapse = { collapsed = true })
                }
            }
        }
    }
}

@Composable
private fun CollapsedContent(onExpand: () -> Unit) {
    val playing = RadioPlayer.state == RadioPlayer.St.PLAYING
    Box(Modifier.size(52.dp).clickable(onClick = onExpand), contentAlignment = Alignment.Center) {
        Icon(
            if (playing) Icons.Default.GraphicEq else Icons.Default.Radio,
            stringResource(R.string.rd_expand),
            tint = stateColor(),
        )
    }
}

@Composable
private fun ExpandedContent(onOpen: () -> Unit, onCollapse: () -> Unit) {
    val ctx = LocalContext.current
    val failed = RadioPlayer.state == RadioPlayer.St.ERROR
    Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Column(Modifier.weight(1f).clickable(onClick = onOpen)) {
                Text(
                    RadioPlayer.current?.label(ctx).orEmpty(),
                    fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(
                        when (RadioPlayer.state) {
                            RadioPlayer.St.PLAYING -> R.string.tl_radio_notif_title
                            RadioPlayer.St.ERROR -> R.string.tl_radio_error
                            else -> R.string.rd_connecting
                        },
                    ),
                    fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = stateColor(),
                )
            }
            // 오류 상태에는 정지 버튼이 다시 시도로 바뀌므로, 위젯을 닫을 길을 따로 둔다.
            if (failed) IconButton(onClick = { RadioPlayer.stop(ctx) }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Close, stringResource(R.string.rd_close))
            } else IconButton(onClick = onCollapse, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.ExpandMore, stringResource(R.string.rd_collapse))
            }
        }
        Box(Modifier.padding(end = 8.dp), contentAlignment = Alignment.Center) { RadioControls(44.dp) }
    }
}

@Composable
private fun stateColor() = when (RadioPlayer.state) {
    RadioPlayer.St.PLAYING -> Moss
    RadioPlayer.St.ERROR -> Sos
    else -> Amber
}
