package com.magicconch.survival.ui

import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.magicconch.survival.R
import kotlin.math.roundToInt

/**
 * 위젯을 칸에 맞춰 놓는 홈 격자. 칸 수([cols])는 기기 폭으로 정해지고, 위젯 자리는 [HomeLayout.place] 가 정한다.
 * [editing] 이면 위젯 안을 누를 수 없게 막고, 길게 눌러 끌면 옮기고, 오른쪽 아래 손잡이를 끌면 크기를 바꾸고, X 로 뺀다.
 * [content] 는 위젯과 그 위젯이 받은 폭·높이(dp)를 받는다.
 */
@Composable
fun HomeGrid(
    slots: List<WidgetSlot>,
    cols: Int,
    editing: Boolean,
    onChange: (List<WidgetSlot>) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (WidgetSlot, Dp, Dp) -> Unit,
) {
    val density = LocalDensity.current
    val ctx = LocalContext.current
    val rowH = HomeLayout.rowHeightDp(density.fontScale).dp
    val gap = HomeLayout.GAP_DP.dp
    val placed = remember(slots, cols) { HomeLayout.place(slots, cols) }
    val latestSlots by rememberUpdatedState(slots)
    val latestPlaced by rememberUpdatedState(placed)
    // 끄는 중인 위젯과 손가락이 움직인 거리(px).
    var dragging by remember { mutableStateOf<HomeWidget?>(null) }
    var dragDelta by remember { mutableStateOf(Offset.Zero) }
    var resizing by remember { mutableStateOf<HomeWidget?>(null) }
    var resizeDelta by remember { mutableStateOf(Offset.Zero) }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val cellW = (maxWidth - gap * (cols - 1)) / cols
        val rows = HomeLayout.rows(placed).coerceAtLeast(1)
        val cellWPx = with(density) { cellW.toPx() }
        val rowHPx = with(density) { rowH.toPx() }
        val gapPx = with(density) { gap.toPx() }
        fun cellOf(px: Float, unit: Float) = ((px + gapPx / 2) / (unit + gapPx)).toInt()
        // 크기를 바꾸는 동안 아래로 늘어날 자리까지 보이게 한 줄을 더 둔다.
        val shownRows = rows + if (resizing != null || dragging != null) 2 else 0
        Box(Modifier.fillMaxWidth().height(rowH * shownRows + gap * (shownRows - 1).coerceAtLeast(0))) {
            if (editing) {
                // 빈칸이 보여야 어디로 옮길 수 있는지 안다.
                for (y in 0 until shownRows) for (x in 0 until cols) {
                    Box(
                        Modifier.offset(cellW * x + gap * x, rowH * y + gap * y).size(cellW, rowH)
                            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)), RoundedCornerShape(10.dp)),
                    )
                }
            }
            placed.forEachIndexed { index, p ->
                key(p.slot.widget) {
                    val w = p.slot.widget
                    val isDragging = dragging == w
                    val isResizing = resizing == w
                    val target = with(density) { IntOffset((cellW * p.x + gap * p.x).roundToPx(), (rowH * p.y + gap * p.y).roundToPx()) }
                    val animated by animateIntOffsetAsState(target, label = "widget")
                    val base = if (isDragging) target else animated
                    // 끄는 동안 손가락을 따라가는 미리보기 크기.
                    val previewW = if (isResizing) ((with(density) { (cellW * p.slot.w + gap * (p.slot.w - 1)).toPx() } + resizeDelta.x + gapPx / 2) / (cellWPx + gapPx)).roundToInt() else p.slot.w
                    val previewH = if (isResizing) ((with(density) { (rowH * p.slot.h + gap * (p.slot.h - 1)).toPx() } + resizeDelta.y + gapPx / 2) / (rowHPx + gapPx)).roundToInt() else p.slot.h
                    val shownW = HomeLayout.clamp(p.slot.copy(w = previewW, h = previewH), cols).let { it.w to it.h }
                    val width = cellW * shownW.first + gap * (shownW.first - 1)
                    val height = rowH * shownW.second + gap * (shownW.second - 1)
                    val title = stringResource(w.title)
                    val moveUp = stringResource(R.string.hg_move_earlier)
                    val moveDown = stringResource(R.string.hg_move_later)
                    val bigger = stringResource(R.string.hg_bigger)
                    val smaller = stringResource(R.string.hg_smaller)
                    Box(
                        Modifier
                            .offset { base + if (isDragging) IntOffset(dragDelta.x.roundToInt(), dragDelta.y.roundToInt()) else IntOffset.Zero }
                            .size(width, height)
                            .zIndex(if (isDragging || isResizing) 2f else 0f)
                            .graphicsLayer { if (isDragging) { scaleX = 1.03f; scaleY = 1.03f; alpha = 0.92f } }
                            .then(
                                if (editing) Modifier.semantics {
                                    customActions = listOf(
                                        CustomAccessibilityAction(moveUp) { onChange(HomeLayout.move(latestSlots, index, index - 1)); true },
                                        CustomAccessibilityAction(moveDown) { onChange(HomeLayout.move(latestSlots, index, index + 1)); true },
                                        CustomAccessibilityAction(bigger) { onChange(HomeLayout.resize(latestSlots, w, p.slot.w + 1, p.slot.h + 1, cols)); true },
                                        CustomAccessibilityAction(smaller) { onChange(HomeLayout.resize(latestSlots, w, p.slot.w - 1, p.slot.h - 1, cols)); true },
                                    )
                                } else Modifier,
                            ),
                    ) {
                        content(p.slot, width, height)
                        if (editing) {
                            // 편집 중에는 위젯 안의 버튼이 눌리지 않게 덮고, 덮개를 길게 눌러 끌면 옮긴다.
                            Box(
                                Modifier.fillMaxSize()
                                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                                    .border(BorderStroke(2.dp, if (isDragging) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline), RoundedCornerShape(14.dp))
                                    .pointerInput(w, cols) {
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = { ctx.tick(40); dragging = w; dragDelta = Offset.Zero },
                                            onDragEnd = {
                                                val cur = latestPlaced.firstOrNull { it.slot.widget == w }
                                                if (cur != null) {
                                                    val px = with(density) { (cellW * cur.x + gap * cur.x).toPx() } + dragDelta.x
                                                    val py = with(density) { (rowH * cur.y + gap * cur.y).toPx() } + dragDelta.y
                                                    // 위젯 왼쪽 위 칸이 놓인 자리를 기준으로 순서를 정한다.
                                                    val cx = cellOf(px, cellWPx).coerceIn(0, cols - 1)
                                                    val cy = cellOf(py, rowHPx).coerceAtLeast(0)
                                                    val from = latestSlots.indexOfFirst { it.widget == w }
                                                    val others = latestPlaced.filterNot { it.slot.widget == w }
                                                    val to = HomeLayout.indexAt(others, cx, cy)
                                                    if (from >= 0) onChange(HomeLayout.move(latestSlots, from, to))
                                                }
                                                dragging = null; dragDelta = Offset.Zero
                                            },
                                            onDragCancel = { dragging = null; dragDelta = Offset.Zero },
                                            onDrag = { change, amount -> change.consume(); dragDelta += amount },
                                        )
                                    },
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
                            ) {
                                Text(
                                    "$title  ${shownW.first}×${shownW.second}", Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Surface(
                                onClick = { onChange(HomeLayout.remove(latestSlots, w)) },
                                shape = CircleShape, color = Sos, contentColor = androidx.compose.ui.graphics.Color.White,
                                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(32.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Close, stringResource(R.string.hg_remove, title), Modifier.size(20.dp)) }
                            }
                            Surface(
                                shape = CircleShape, color = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).size(36.dp).pointerInput(w, cols) {
                                    detectDragGestures(
                                        onDragStart = { resizing = w; resizeDelta = Offset.Zero },
                                        onDragEnd = {
                                            val cur = latestSlots.firstOrNull { it.widget == w }
                                            if (cur != null) {
                                                val nw = ((cellW * cur.w + gap * (cur.w - 1)).toPx() + resizeDelta.x + gapPx / 2) / (cellWPx + gapPx)
                                                val nh = ((rowH * cur.h + gap * (cur.h - 1)).toPx() + resizeDelta.y + gapPx / 2) / (rowHPx + gapPx)
                                                onChange(HomeLayout.resize(latestSlots, w, nw.roundToInt(), nh.roundToInt(), cols))
                                            }
                                            resizing = null; resizeDelta = Offset.Zero
                                        },
                                        onDragCancel = { resizing = null; resizeDelta = Offset.Zero },
                                        onDrag = { change, amount -> change.consume(); resizeDelta += amount },
                                    )
                                },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.OpenInFull, stringResource(R.string.hg_resize), Modifier.size(18.dp).graphicsLayer { rotationZ = 90f })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 편집 중일 때 홈 맨 위에 두는 띠. 무엇을 할 수 있는지 알려 주고, 위젯 추가와 완료 버튼을 둔다. */
@Composable
fun HomeEditBar(onAdd: () -> Unit, onReset: () -> Unit, onDone: () -> Unit) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.hg_edit_title), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(stringResource(R.string.hg_edit_hint), fontSize = 12.sp, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = onAdd) {
                    Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                    Text(stringResource(R.string.hg_add), Modifier.padding(start = 4.dp))
                }
                TextButton(onClick = onReset) { Text(stringResource(R.string.hg_reset)) }
                Box(Modifier.weight(1f))
                Button(onClick = onDone) { Text(stringResource(R.string.hg_done)) }
            }
        }
    }
}

/** 홈에 없는 위젯을 골라 넣는 창. */
@Composable
fun AddWidgetDialog(present: Set<HomeWidget>, onPick: (HomeWidget) -> Unit, onDismiss: () -> Unit) {
    val missing = HomeWidget.entries.filterNot { it in present }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.hg_add)) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                if (missing.isEmpty()) Text(stringResource(R.string.hg_add_none), fontSize = 14.sp)
                missing.forEach { w ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onPick(w) }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(widgetIcon(w), null, Modifier.size(26.dp), tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(w.title), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(stringResource(w.desc), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}
