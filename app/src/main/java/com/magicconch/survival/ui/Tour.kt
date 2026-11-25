package com.magicconch.survival.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicconch.survival.R
import kotlin.math.roundToInt

/** 첫 실행 안내가 짚어 주는 화면 요소. 그 요소에 [tourTarget] 을 붙여 둔다. */
enum class TourTarget { STATUS, QUICK_TOOLS, BEACON, SOS, TAB_AI, TAB_GUIDE, TAB_MAP, TAB_TOOLS }

/** 안내 한 장. [args] 는 본문에 끼워 넣는 메뉴·도구 이름으로, 화면에 실제로 적힌 이름과 어긋나지 않게 리소스로 넘긴다. */
internal class TourStep(val title: Int, val body: Int, val target: TourTarget? = null, val args: List<Int> = emptyList())

/**
 * 첫 실행 안내. 홈 화면의 실제 요소를 하나씩 밝게 남기고 그 옆에 설명 카드를 띄운다.
 * 사용 전 안내를 확인한 직후 한 번 시작하고, 설정에서 다시 볼 수 있다.
 * 화면이 돌아가도 보던 장을 잇도록 진행 상태를 액티비티 밖에 둔다.
 */
object Tour {
    internal val steps = listOf(
        TourStep(R.string.tour_welcome_title, R.string.tour_welcome_body),
        TourStep(R.string.tour_status_title, R.string.tour_status_body, TourTarget.STATUS),
        TourStep(R.string.tour_quick_title, R.string.tour_quick_body, TourTarget.QUICK_TOOLS),
        TourStep(R.string.tool_beacon, R.string.tour_beacon_body, TourTarget.BEACON, listOf(R.string.hm_beacon_quick_receive)),
        TourStep(R.string.hm_sos_action, R.string.tour_sos_body, TourTarget.SOS),
        TourStep(R.string.tab_ai, R.string.tour_ai_body, TourTarget.TAB_AI, listOf(R.string.ui_settings, R.string.ui_ai)),
        TourStep(R.string.tab_guide, R.string.tour_guide_body, TourTarget.TAB_GUIDE),
        TourStep(R.string.tab_map, R.string.tour_map_body, TourTarget.TAB_MAP, listOf(R.string.ui_settings, R.string.ui_map)),
        TourStep(
            R.string.tab_tools, R.string.tour_tools_body, TourTarget.TAB_TOOLS,
            listOf(R.string.tool_compass, R.string.tool_walkie, R.string.tool_mesh, R.string.tool_radio),
        ),
    )

    /** 지금 보여 주는 장. 안내 중이 아니면 null. */
    var step by mutableStateOf<Int?>(null)
        private set

    /** 설정에서 다시 보기를 눌렀을 때, 안내가 짚을 홈 화면으로 데려가 달라는 요청. 화면 이동을 맡은 쪽이 처리하고 끈다. */
    var homeRequested by mutableStateOf(false)

    /** 화면에 보이는 요소의 자리(루트 기준 픽셀). 가려졌거나 화면에 없는 요소는 들어 있지 않다. */
    internal val bounds = mutableStateMapOf<TourTarget, Rect>()

    val active: Boolean get() = step != null

    internal val current: TourTarget? get() = step?.let { steps.getOrNull(it)?.target }

    fun start() { step = 0 }

    fun replay() { homeRequested = true; start() }

    /** 다음 장으로. 마지막 장이었으면 false 를 돌려주고 그대로 둔다. */
    fun next(): Boolean {
        val i = step ?: return false
        if (i >= steps.lastIndex) return false
        step = i + 1
        return true
    }

    /** 앞 장으로. 첫 장이었으면 false 를 돌려주고 그대로 둔다. */
    fun back(): Boolean {
        val i = step ?: return false
        if (i <= 0) return false
        step = i - 1
        return true
    }

    fun stop() { step = null; bounds.clear() }
}

/** 설명 카드를 둘 자리. 화면 크기와 무관한 계산이라 따로 떼어 시험한다. */
internal object TourLayout {
    /** 요소가 이만큼(넓이 비율) 넘게 보여야 짚는다. 스크롤에 반쯤 잘린 요소를 짚으면 엉뚱한 곳이 밝아진다. */
    const val MIN_VISIBLE = 0.6f

    fun visible(clippedArea: Float, fullArea: Float): Boolean = fullArea > 0f && clippedArea >= fullArea * MIN_VISIBLE

    /**
     * 카드의 위쪽 좌표. 짚는 요소가 없으면 [top]~[bottom] 의 가운데에 둔다.
     * 있으면 요소 아래에 자리가 날 때 아래에, 아니면 위에 두고, 둘 다 모자라면 더 넓은 쪽 끝에 붙인다.
     */
    fun cardTop(holeTop: Int?, holeBottom: Int?, cardHeight: Int, top: Int, bottom: Int, gap: Int): Int {
        val maxTop = (bottom - cardHeight).coerceAtLeast(top)
        if (holeTop == null || holeBottom == null) return ((top + bottom - cardHeight) / 2).coerceIn(top, maxTop)
        val below = holeBottom + gap
        val above = holeTop - gap - cardHeight
        return when {
            below + cardHeight <= bottom -> below
            above >= top -> above
            bottom - holeBottom >= holeTop - top -> maxTop
            else -> top
        }
    }

    /** 카드의 왼쪽 좌표. 짚는 요소의 가운데([centerX])에 맞추되 [left]~[right] 밖으로 나가지 않는다. */
    fun cardLeft(centerX: Int?, cardWidth: Int, left: Int, right: Int): Int {
        val maxLeft = (right - cardWidth).coerceAtLeast(left)
        return ((centerX ?: ((left + right) / 2)) - cardWidth / 2).coerceIn(left, maxLeft)
    }
}

/**
 * 첫 실행 안내가 짚을 요소에 붙인다. 안내 중일 때만 자리를 재고, 제 차례가 오면 스크롤 밖에 있어도 보이는 곳으로 데려온다.
 * 안내 중이 아니면 아무 일도 하지 않는다.
 */
fun Modifier.tourTarget(target: TourTarget): Modifier = if (!Tour.active) this else composed {
    val requester = remember { BringIntoViewRequester() }
    val mine = Tour.current == target
    LaunchedEffect(mine) { if (mine) requester.bringIntoView() }
    DisposableEffect(target) { onDispose { Tour.bounds.remove(target) } }
    bringIntoViewRequester(requester).onGloballyPositioned { c ->
        // boundsInRoot 는 스크롤 영역 밖으로 나간 부분을 잘라 낸 자리다. 온전한 크기와 견주어 얼마나 보이는지 가린다.
        val r = c.boundsInRoot()
        if (c.isAttached && TourLayout.visible(r.width * r.height, c.size.width.toFloat() * c.size.height)) {
            if (Tour.bounds[target] != r) Tour.bounds[target] = r
        } else {
            Tour.bounds.remove(target)
        }
    }
}

/**
 * 안내 화면. 창 전체를 어둡게 덮고 지금 짚는 요소만 뚫어 보여 주며, 그 옆에 설명 카드를 둔다.
 * 아래 화면은 눌리지 않는다. 뒤로 가기는 앞 장으로 가고, 첫 장에서는 안내를 끝낸다.
 * 짚을 요소가 화면에 없으면(숨긴 도구 등) 구멍 없이 가운데에 카드만 띄운다.
 */
@Composable
fun TourOverlay(onFinish: () -> Unit) {
    val index = Tour.step ?: return
    val step = Tour.steps[index]
    val last = index == Tour.steps.lastIndex
    val density = LocalDensity.current
    val reduceMotion = LocalReduceMotion.current
    val hole = step.target?.let { Tour.bounds[it] }?.let { with(density) { it.inflate(6.dp.toPx()) } }

    // 구멍은 앞 요소에서 다음 요소로 미끄러져 간다. 처음 나타날 때와 움직임을 끈 때는 바로 그 자리에 뜬다.
    val slide = remember { Animatable(Rect.Zero, Rect.VectorConverter) }
    var sliding by remember { mutableStateOf(false) }
    LaunchedEffect(hole) {
        if (hole == null) {
            sliding = false
        } else {
            if (sliding && !reduceMotion) slide.animateTo(hole, tween(200)) else slide.snapTo(hole)
            sliding = true
        }
    }
    val drawn = if (hole == null) null else if (sliding) slide.value else hole

    BackHandler { if (!Tour.back()) onFinish() }

    val scrim = Color.Black.copy(alpha = if (AppLook.light) 0.6f else 0.72f)
    // 밝은 화면의 강조색은 어두운 갈색이라 어두운 덮개 위에서 보이지 않는다.
    val ring = if (AppLook.light) Color.White else MaterialTheme.colorScheme.primary
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } }) {
        Canvas(Modifier.fillMaxSize()) {
            val corner = CornerRadius(18.dp.toPx())
            // 화면 끝에 붙은 요소(마지막 탭)는 넓힌 구멍이 화면 밖으로 나가 테두리가 잘린다. 화면 안쪽으로 가둔다.
            val edge = 2.dp.toPx()
            val shown = drawn?.intersect(Rect(edge, edge, size.width - edge, size.height - edge))
            val path = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(Offset.Zero, size))
                shown?.let { addRoundRect(RoundRect(it, corner)) }
            }
            drawPath(path, scrim)
            // 완전 검정 화면에서는 덮개와 바탕이 같은 검정이라 테두리 선이 구멍을 알려 준다.
            shown?.let { drawRoundRect(ring, it.topLeft, it.size, corner, style = Stroke(2.dp.toPx())) }
        }

        val insets = WindowInsets.safeDrawing
        val direction = LocalLayoutDirection.current
        Layout(content = { TourCard(step, index, last, onFinish) }, modifier = Modifier.fillMaxSize()) { measurables, constraints ->
            val margin = 12.dp.roundToPx()
            val left = insets.getLeft(this, direction) + margin
            val right = constraints.maxWidth - insets.getRight(this, direction) - margin
            val top = insets.getTop(this) + margin
            val bottom = constraints.maxHeight - insets.getBottom(this) - margin
            val card = measurables.first().measure(
                Constraints(
                    maxWidth = (right - left).coerceIn(0, 420.dp.roundToPx()),
                    maxHeight = (bottom - top).coerceAtLeast(0),
                ),
            )
            layout(constraints.maxWidth, constraints.maxHeight) {
                // 요소의 자리는 창 기준 좌표라, 글 쓰는 방향에 따라 뒤집히지 않게 그대로 놓는다.
                card.place(
                    TourLayout.cardLeft(hole?.center?.x?.roundToInt(), card.width, left, right),
                    TourLayout.cardTop(hole?.top?.roundToInt(), hole?.bottom?.roundToInt(), card.height, top, bottom, margin),
                )
            }
        }
    }
}

@Composable
private fun TourCard(step: TourStep, index: Int, last: Boolean, onFinish: () -> Unit) {
    val container = MaterialTheme.colorScheme.surfaceVariant
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = saverFill(container),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)),
    ) {
        Column(
            // 장이 바뀌면 화면 낭독기가 새 설명을 읽는다.
            Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val args = step.args.map { stringResource(it) }.toTypedArray()
            Text(stringResource(step.title), fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(step.body, *args), fontSize = 14.sp, lineHeight = 21.sp)
            if (last) Text(stringResource(R.string.tour_replay_hint, stringResource(R.string.ui_settings)), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.tour_progress, index + 1, Tour.steps.size),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                if (!last) TextButton(onClick = onFinish) { Text(stringResource(R.string.tour_skip)) }
                Button(onClick = { if (!Tour.next()) onFinish() }) { Text(stringResource(if (last) R.string.tour_done else R.string.tour_next)) }
            }
        }
    }
}
