package com.magicconch.survival.game.nest

import com.magicconch.survival.ui.AppLook
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected as semanticsSelected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicconch.survival.game.centeredText
import com.magicconch.survival.game.saverOn
import com.magicconch.survival.ui.LocalReduceMotion
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 게임 화면의 공용 부품. 카드는 카드처럼, 기물은 기물처럼, 판은 판처럼 그린다.
 * 색은 앱 테마와 무관하게 게임마다 고정한다(나무판·초록 천은 어두운 테마에서도 같은 색이어야 한다).
 * 애니메이션은 절전·동작 줄이기에서 멈춘다.
 */
internal fun tone(light: Color, dark: Color) = if (AppLook.black) dark else light

/**
 * 판·칸·카드를 그린다. 평소에는 [color] 로 채우고, 완전 검정 화면에서는 바탕을 #000000 으로 두고 [color] 를 테두리 선으로만 긋는다.
 * 선은 안쪽으로 그려 이웃 칸과 겹치지 않는다.
 */
internal fun DrawScope.fillOrOutline(color: Color, topLeft: Offset, size: Size, corner: CornerRadius = CornerRadius.Zero, edge: Color = color) {
    if (!AppLook.black) { drawRoundRect(color, topLeft, size, corner); return }
    val w = max(1f, size.minDimension * 0.045f)
    drawRoundRect(Color.Black, topLeft, size, corner)
    if (size.width > w * 2 && size.height > w * 2) {
        drawRoundRect(blackEdge(edge), topLeft + Offset(w / 2, w / 2), Size(size.width - w, size.height - w), corner, style = Stroke(w))
    }
}

/** 검정 바탕에서 선이 보이도록 불투명하게, 너무 어두우면 조금 밝힌다. */
internal fun blackEdge(c: Color): Color = c.copy(alpha = 1f).let { if (it.luminanceFast() < 0.12f) Color(0xFF5E6A61) else it }

internal object Gk {
    val Felt get() = tone(Color(0xFF17643F), Color.Black)
    val FeltDark get() = tone(Color(0xFF0B3B25), Color.Black)
    val FeltLight get() = tone(Color(0xFF1F7D50), Color.Black)
    val Wood get() = tone(Color(0xFFD9A860), Color.Black)
    val WoodDark = Color(0xFFB5833F)
    val WoodEdge get() = tone(Color(0xFF6B4423), Color(0xFF9C7A4E))
    val Ink get() = tone(Color(0xFF20201E), Color(0xFFE8E6DF))
    val Paper get() = tone(Color(0xFFFCF9F0), Color.Black)
    val PaperEdge get() = tone(Color(0xFFCFC7B4), Color(0xFF9A9A9A))
    val CardRed get() = tone(Color(0xFFC8232C), Color(0xFFFF6B6B))
    val Gold = Color(0xFFF2C14E)
    val Night = Color(0xFF101828)
    val NightSoft = Color(0xFF1C2A44)
    val Sea = Color(0xFF0D3B66)
    val SeaLight = Color(0xFF1B6CA8)
    val Ivory get() = tone(Color(0xFFF7F0DC), Color.Black)
    val Good = Color(0xFF43C463)
    val Bad = Color(0xFFEF4444)
    val Warn = Color(0xFFFB8C00)
    val OnDark = Color(0xFFF4F1E8)
    val OnDarkDim = Color(0xB3F4F1E8)
    private val SEATS = listOf(
        Color(0xFFEF5350), Color(0xFF42A5F5), Color(0xFFFFCA28), Color(0xFF66BB6A),
        Color(0xFFAB47BC), Color(0xFFFF7043), Color(0xFF26C6DA), Color(0xFFEC407A),
    )
    fun seat(i: Int) = SEATS[Math.floorMod(i, SEATS.size)]
}

/** 스킨이 쓰는 판 바깥 정보. */
internal class TableCtx(
    val me: Int,
    val n: Int,
    val sel: Long,
    val progress: State<Float>,
    val names: List<String>,
    val live: Boolean,
    val onCell: (UCell) -> Unit,
    val play: (ByteArray) -> Unit,
    /** 지금 내가 둘 수 있는 수. */
    val legal: List<ByteArray>,
    /** 달라지면 새 판이다. 스킨이 기억하는 것(고른 칸 등)을 지우는 데 쓴다. */
    val moveCount: Int,
    /** 고른 칸 비트를 스킨이 직접 바꾼다. 0 이면 선택 초기화. */
    val setSel: (Long) -> Unit = {},
    /** 공개된 행동 기록. 오래된 것부터. */
    val log: List<LogEntry> = emptyList(),
) {
    fun can(move: ByteArray) = legal.any { it.contentEquals(move) }
    fun name(seat: Int) = names.getOrElse(seat) { "P${seat + 1}" }
}

internal fun Ui.sec(code: Int): Section? = sections.firstOrNull { it.title?.code == code }
internal fun Ui.actions(): List<UCell> = sections.filter { it.title == null && it.cols == 0 }.flatMap { it.cells }
internal fun UCell.picked(sel: Long) = (tog >= 0 && sel and (1L shl tog) != 0L) || (one >= 0 && sel and (1L shl one) != 0L)

// ───────────── 바탕 ─────────────

internal enum class Surface { FELT, WOOD, NIGHT, SEA, SLATE, CREAM, DAWN }

internal fun surfaceBrush(s: Surface): Brush = if (AppLook.black) SolidColor(Color.Black) else when (s) {
    Surface.FELT -> Brush.radialGradient(listOf(Gk.FeltLight, Gk.Felt, Gk.FeltDark), radius = 1400f)
    Surface.WOOD -> Brush.verticalGradient(listOf(Color(0xFF4A3121), Color(0xFF2E1E14)))
    Surface.NIGHT -> Brush.verticalGradient(listOf(Gk.Night, Gk.NightSoft))
    Surface.SEA -> Brush.verticalGradient(listOf(Color(0xFF07243F), Gk.Sea))
    Surface.SLATE -> Brush.verticalGradient(listOf(Color(0xFF1E2329), Color(0xFF2A3038)))
    Surface.CREAM -> Brush.verticalGradient(listOf(Color(0xFFF3E7CF), Color(0xFFE4D3B0)))
    Surface.DAWN -> Brush.verticalGradient(listOf(Color(0xFF2B5C8A), Color(0xFFE9B872)))
}

/** 게임 바탕. 내용은 이 안을 꽉 채운다. */
@Composable
internal fun Table(surface: Surface, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(modifier.fillMaxSize().background(surfaceBrush(surface)), content = content)
}

/** 남은 공간 안에 [aspect](가로/세로) 비율로 가장 크게 놓는다. */
@Composable
internal fun FitBox(aspect: Float, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val w = if (maxWidth / aspect <= maxHeight) maxWidth else maxHeight * aspect
        Box(Modifier.size(w, w / aspect), content = content)
    }
}

/**
 * 내용을 원래 크기로 재 본 뒤 남은 공간에 맞게 [maxScale] 배까지 키워 가운데 둔다.
 * 카드 게임 가운데 판처럼 dp 로 크기를 정한 내용이 키 큰 화면에서 작게 떠 있지 않게 한다.
 * 레이어 변환이라 터치도 커진 모양대로 받는다. 원래보다 작게 줄이지는 않는다.
 */
@Composable
internal fun FillScale(modifier: Modifier = Modifier, maxScale: Float = 1.9f, content: @Composable () -> Unit) {
    Layout(content, modifier) { ms, c ->
        val loose = c.copy(minWidth = 0, minHeight = 0)
        val ps = ms.map { it.measure(loose) }
        val w = ps.maxOfOrNull { it.width } ?: 0
        val h = ps.maxOfOrNull { it.height } ?: 0
        val k = if (w == 0 || h == 0 || !c.hasBoundedWidth || !c.hasBoundedHeight) 1f
        else minOf(maxScale, c.maxWidth.toFloat() / w, c.maxHeight.toFloat() / h).coerceAtLeast(1f)
        val lw = if (c.hasBoundedWidth) c.maxWidth else w
        val lh = if (c.hasBoundedHeight) c.maxHeight else h
        layout(lw, lh) {
            ps.forEach { p ->
                p.placeWithLayer((lw - p.width) / 2, (lh - p.height) / 2) { scaleX = k; scaleY = k }
            }
        }
    }
}

// ───────────── 무늬와 카드 ─────────────

/** 0♠ 1♥ 2♦ 3♣ 무늬를 (cx, cy) 중심, 크기 s 로 그린다. 글꼴 없이 그려서 어느 기기에서나 모양이 같다. */
internal fun DrawScope.drawSuit(suit: Int, cx: Float, cy: Float, s: Float, color: Color) {
    val r = s / 2f
    when (suit) {
        2 -> {
            val p = Path().apply { moveTo(cx, cy - r); quadraticTo(cx + r * 0.25f, cy - r * 0.25f, cx + r * 0.8f, cy); quadraticTo(cx + r * 0.25f, cy + r * 0.25f, cx, cy + r); quadraticTo(cx - r * 0.25f, cy + r * 0.25f, cx - r * 0.8f, cy); quadraticTo(cx - r * 0.25f, cy - r * 0.25f, cx, cy - r); close() }
            drawPath(p, color)
        }
        1 -> drawPath(heartPath(cx, cy, r), color)
        0 -> {
            drawPath(heartPath(cx, cy - r * 0.05f, r * 0.92f, flip = true), color)
            drawPath(stemPath(cx, cy, r), color)
        }
        else -> {
            val b = r * 0.42f
            drawCircle(color, b, Offset(cx, cy - r * 0.45f))
            drawCircle(color, b, Offset(cx - r * 0.5f, cy + r * 0.1f))
            drawCircle(color, b, Offset(cx + r * 0.5f, cy + r * 0.1f))
            drawPath(stemPath(cx, cy, r), color)
        }
    }
}

private fun heartPath(cx: Float, cy: Float, r: Float, flip: Boolean = false): Path {
    val k = if (flip) -1f else 1f
    return Path().apply {
        moveTo(cx, cy + k * r * 0.95f)
        cubicTo(cx - r * 1.35f, cy + k * r * 0.05f, cx - r * 0.75f, cy - k * r * 1.05f, cx, cy - k * r * 0.35f)
        cubicTo(cx + r * 0.75f, cy - k * r * 1.05f, cx + r * 1.35f, cy + k * r * 0.05f, cx, cy + k * r * 0.95f)
        close()
    }
}

private fun stemPath(cx: Float, cy: Float, r: Float) = Path().apply {
    moveTo(cx - r * 0.1f, cy + r * 0.2f)
    lineTo(cx - r * 0.38f, cy + r)
    lineTo(cx + r * 0.38f, cy + r)
    lineTo(cx + r * 0.1f, cy + r * 0.2f)
    close()
}

internal fun DrawScope.drawCardBase(w: Float, h: Float, face: Color = Gk.Paper, edge: Color = Gk.PaperEdge) {
    val rad = CornerRadius(w * 0.09f)
    if (!AppLook.black) drawRoundRect(Color(0x33000000), Offset(0f, h * 0.012f), Size(w, h), rad)
    drawRoundRect(if (AppLook.black) Color.Black else face, Offset.Zero, Size(w, h * 0.99f), rad)
    drawRoundRect(edge, Offset.Zero, Size(w, h * 0.99f), rad, style = Stroke(max(1f, w * 0.012f)))
}

internal fun rankText(c: Int) = when (val r = c % 13) { 0 -> "A"; 9 -> "10"; 10 -> "J"; 11 -> "Q"; 12 -> "K"; else -> "${r + 1}" }

/** 트럼프 앞면. id = 무늬*13 + (숫자-1), 52·53 은 조커. 왼쪽 위 숫자는 겹쳐도 항상 보인다. */
internal fun DrawScope.drawPlayingCard(m: TextMeasurer, id: Int, w: Float = size.width, h: Float = size.height) {
    drawCardBase(w, h)
    if (id >= 52) {
        val c = if (id == 52) tone(Color(0xFF3A3A3A), Color(0xFFE8E6DF)) else Gk.CardRed
        val star = Path()
        for (i in 0 until 10) {
            val a = -PI / 2 + i * PI / 5
            val r = if (i % 2 == 0) w * 0.3f else w * 0.13f
            val x = w / 2 + (r * cos(a)).toFloat(); val y = h / 2 + (r * sin(a)).toFloat()
            if (i == 0) star.moveTo(x, y) else star.lineTo(x, y)
        }
        star.close()
        drawPath(star, c)
        centeredText(m, "J", Offset(w * 0.17f, h * 0.13f), w * 0.22f, c)
        centeredText(m, "★", Offset(w * 0.17f, h * 0.29f), w * 0.15f, c)
        return
    }
    val suit = id / 13
    val red = suit == 1 || suit == 2
    val c = if (red) Gk.CardRed else Gk.Ink
    val rank = rankText(id)
    val rs = if (rank == "10") w * 0.24f else w * 0.29f
    centeredText(m, rank, Offset(w * 0.17f, h * 0.13f), rs, c)
    drawSuit(suit, w * 0.17f, h * 0.28f, w * 0.2f, c)
    rotate(180f, Offset(w / 2, h * 0.495f)) {
        centeredText(m, rank, Offset(w * 0.17f, h * 0.13f), rs, c)
        drawSuit(suit, w * 0.17f, h * 0.28f, w * 0.2f, c)
    }
    val face = id % 13 >= 10
    if (face) {
        val tint = if (red) Color(0x22C8232C) else Color(0x18202020)
        drawRoundRect(tint, Offset(w * 0.3f, h * 0.2f), Size(w * 0.4f, h * 0.6f), CornerRadius(w * 0.04f))
        drawRoundRect(c, Offset(w * 0.3f, h * 0.2f), Size(w * 0.4f, h * 0.6f), CornerRadius(w * 0.04f), style = Stroke(max(1f, w * 0.012f)))
        centeredText(m, rank, Offset(w / 2, h * 0.5f), w * 0.36f, c)
    } else {
        drawSuit(suit, w * 0.55f, h * 0.5f, w * (if (id % 13 == 0) 0.5f else 0.38f), c)
    }
}

/** 카드 뒷면. */
internal fun DrawScope.drawCardBack(w: Float = size.width, h: Float = size.height, tint: Color = Color(0xFF1E3A78)) {
    drawCardBase(w, h, face = tone(Color.White, Color.Black))
    val inset = w * 0.08f
    val r = CornerRadius(w * 0.05f)
    // 완전 검정 화면에서는 뒷면 무늬 바탕도 채우지 않고 선만 긋는다.
    if (AppLook.black) drawRoundRect(blackEdge(tint.lighter(0.35f)), Offset(inset, inset), Size(w - inset * 2, h * 0.99f - inset * 2), r, style = Stroke(max(1f, w * 0.02f)))
    else drawRoundRect(tint, Offset(inset, inset), Size(w - inset * 2, h * 0.99f - inset * 2), r)
    val p = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(Rect(inset, inset, w - inset, h * 0.99f - inset), r)) }
    clipPath(p) {
        val step = w * 0.18f
        var k = -h
        while (k < w + h) {
            drawLine(Color(0x55FFFFFF), Offset(k, 0f), Offset(k + h, h), max(1f, w * 0.012f))
            drawLine(Color(0x55FFFFFF), Offset(k + h, 0f), Offset(k, h), max(1f, w * 0.012f))
            k += step
        }
    }
}

internal const val CARD_RATIO = 1.42f

/** 눌러서 고를 수 있는 카드 틀. 고른 카드는 금색 테두리, 못 내는 카드는 어둡게. */
@Composable
internal fun CardBox(
    w: Dp,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    dim: Boolean = false,
    glow: Boolean = false,
    onClick: (() -> Unit)? = null,
    desc: String? = null,
    draw: DrawScope.(TextMeasurer) -> Unit,
) {
    val m = rememberTextMeasurer(32)
    val shape = RoundedCornerShape(w * 0.09f)
    var mod = modifier.size(w, w * CARD_RATIO)
    if (desc != null) mod = mod.semantics { contentDescription = desc; semanticsSelected = selected }
    if (onClick != null) mod = mod.clip(shape).clickable(onClick = onClick)
    Box(mod) {
        Canvas(Modifier.fillMaxSize()) {
            draw(m)
            if (dim) drawRoundRect(Color(0x66000000), size = Size(size.width, size.height * 0.99f), cornerRadius = CornerRadius(size.width * 0.09f))
            if (selected || glow) drawRoundRect(if (selected) Gk.Gold else Gk.Good, size = Size(size.width, size.height * 0.99f), cornerRadius = CornerRadius(size.width * 0.09f), style = Stroke(size.width * 0.045f))
        }
    }
}

@Composable
internal fun PlayingCard(id: Int, w: Dp, modifier: Modifier = Modifier, selected: Boolean = false, dim: Boolean = false, glow: Boolean = false, onClick: (() -> Unit)? = null, desc: String? = null) {
    CardBox(w, modifier, selected, dim, glow, onClick, desc) { drawPlayingCard(it, id) }
}

@Composable
internal fun CardBack(w: Dp, modifier: Modifier = Modifier, tint: Color = Color(0xFF1E3A78), onClick: (() -> Unit)? = null, desc: String? = null) {
    CardBox(w, modifier, onClick = onClick, desc = desc) { drawCardBack(tint = tint) }
}

/** 뒤집혀 쌓인 더미와 남은 장수. */
@Composable
internal fun DeckPile(count: Int, w: Dp, modifier: Modifier = Modifier, label: String? = null, onClick: (() -> Unit)? = null) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(w + 6.dp, w * CARD_RATIO + 6.dp)) {
            val layers = min(3, count)
            repeat(layers) { i -> CardBack(w, Modifier.padding(start = (i * 3).dp, top = ((layers - 1 - i) * 3).dp)) }
            if (count == 0) Box(Modifier.size(w, w * CARD_RATIO).border(1.5.dp, Gk.OnDarkDim, RoundedCornerShape(w * 0.09f)))
            if (onClick != null) Box(Modifier.size(w + 6.dp, w * CARD_RATIO + 6.dp).clip(RoundedCornerShape(w * 0.09f)).clickable(onClick = onClick))
        }
        Text(label ?: "$count", color = Gk.OnDark, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * 손패를 겹쳐 펼친다. 폭 안에 다 들어가게 겹치는 정도를 정하고, 그래도 좁으면 줄을 나눈다.
 * [lifted] 인 카드는 위로 올라온다. 뒤 카드가 앞에 그려지므로 터치도 앞 카드부터 받는다.
 */
@Composable
internal fun HandFan(
    n: Int,
    modifier: Modifier = Modifier,
    maxCardW: Dp = 84.dp,
    minVisible: Dp = 26.dp,
    lifted: (Int) -> Boolean = { false },
    card: @Composable (Int, Dp) -> Unit,
) {
    if (n <= 0) { Box(modifier.heightIn(min = 40.dp)); return }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val avail = maxWidth
        val cw = min(maxCardW.value, avail.value / 3.2f).dp
        val perRow = max(1, 1 + floor((avail - cw) / minVisible).toInt())
        val rows = ceil(n.toFloat() / perRow).toInt()
        val density = LocalDensity.current
        val lift = cw * 0.2f
        val rowStep = cw * CARD_RATIO * 0.62f
        val totalH = cw * CARD_RATIO + lift + rowStep * (rows - 1)
        Layout(
            content = { repeat(n) { i -> card(i, cw) } },
            modifier = Modifier.fillMaxWidth().heightIn(min = totalH),
        ) { ms, c ->
            val cp = ms.map { it.measure(androidx.compose.ui.unit.Constraints()) }
            val wPx = with(density) { cw.toPx() }
            val liftPx = with(density) { lift.toPx() }
            val rowPx = with(density) { rowStep.toPx() }
            val totalPx = with(density) { totalH.toPx() }.toInt()
            layout(c.maxWidth, totalPx) {
                val chunks = (0 until n).chunked(perRow)
                chunks.forEachIndexed { r, row ->
                    val step = if (row.size <= 1) 0f else min(wPx * 1.04f, (c.maxWidth - wPx) / (row.size - 1))
                    val span = wPx + step * (row.size - 1)
                    val x0 = (c.maxWidth - span) / 2f
                    row.forEachIndexed { k, i ->
                        val y = r * rowPx + if (lifted(i)) 0f else liftPx
                        cp[i].placeRelative((x0 + k * step).roundToInt(), y.roundToInt())
                    }
                }
            }
        }
    }
}

// ───────────── 조작 부품 ─────────────

/** 게임 안의 큰 버튼. 무엇을 하는 버튼인지 글로 쓴다. */
@Composable
internal fun GameBtn(
    label: String,
    modifier: Modifier = Modifier,
    color: Color = Gk.Gold,
    textColor: Color = if (color.luminanceFast() > 0.5f) Color(0xFF1A1A1A) else Color.White,
    enabled: Boolean = true,
    big: Boolean = false,
    disabledColor: Color = Color(0x33FFFFFF),
    disabledTextColor: Color = Gk.OnDarkDim,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    val black = AppLook.black
    val bg = if (black) Color.Black else if (enabled) color else disabledColor
    // 완전 검정 화면: 바탕은 검정, 버튼 색은 테두리와 글자로 옮긴다.
    val edge = if (black) blackEdge(if (enabled) color else Color(0xFF3A3A3A)) else null
    val ink = if (!black || !enabled) null else if (color.luminanceFast() > 0.3f) color.copy(alpha = 1f) else Color.White
    // 긴 번역이 두 줄을 넘으면 말줄임 대신 글자를 줄인다.
    var fontSize by remember(label, big) { mutableStateOf(if (big) 18f else 15f) }
    Box(
        modifier.heightIn(min = if (big) 56.dp else 46.dp).widthIn(min = 56.dp)
            .clip(shape).background(bg).then(if (edge != null) Modifier.border(1.5.dp, edge, shape) else Modifier)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, color = ink ?: if (enabled) textColor else disabledTextColor, fontSize = fontSize.sp, fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (it.hasVisualOverflow && fontSize > 11f) fontSize -= 1f },
        )
    }
}

internal fun Color.luminanceFast() = 0.299f * red + 0.587f * green + 0.114f * blue

/** 자리 표시. 차례인 사람은 금색 테두리가 숨 쉬듯 빛난다. */
@Composable
internal fun SeatChip(
    seat: Int,
    name: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    sub: String? = null,
    out: Boolean = false,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    extra: (@Composable () -> Unit)? = null,
) {
    
    val shape = RoundedCornerShape(12.dp)
    val c = Gk.seat(seat)
    var mod = modifier.clip(shape).background(if (active) Color(0x552A2A2A) else Color(0x33000000))
    mod = when {
        selected -> mod.border(2.5.dp, Gk.Gold, shape)
        active -> mod.border(2.dp, Gk.Gold, shape)
        onClick != null -> mod.border(1.5.dp, Gk.Good, shape)
        else -> mod.border(1.dp, Color(0x33FFFFFF), shape)
    }
    if (onClick != null) mod = mod.clickable(onClick = onClick)
    Row(mod.heightIn(min = 44.dp).padding(horizontal = 7.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(26.dp).clip(CircleShape).background(if (out) Color(0xFF555555) else c), contentAlignment = Alignment.Center) {
            Text(if (out) "✕" else name.take(1).uppercase(), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        Column(Modifier.widthIn(max = 110.dp)) {
            Text(name, color = if (out) Gk.OnDarkDim else Gk.OnDark, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub != null) Text(sub, color = Gk.OnDarkDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        extra?.invoke()
    }
}

/** 작은 안내 띠(판 위 글). */
@Composable
internal fun Tag(text: String, modifier: Modifier = Modifier, color: Color = Color(0x66000000), fg: Color = Gk.OnDark, size: Int = 13) {
    val shape = RoundedCornerShape(10.dp)
    val tagBg = if (AppLook.black) Modifier.background(Color.Black, shape).border(1.dp, blackEdge(color), shape) else Modifier.background(color)
    Box(modifier.clip(shape).then(tagBg).padding(horizontal = 9.dp, vertical = 4.dp)) {
        Text(text, color = fg, fontSize = size.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** 주사위. [value] 1..6, 굴리는 동안(progress<1) 돌며 커진다. */
@Composable
internal fun Dice(value: Int, s: Dp, progress: State<Float>? = null, modifier: Modifier = Modifier) {
    Canvas(modifier.size(s)) {
        val p = progress?.value ?: 1f
        withTransform({
            rotate((1f - p) * 200f, center)
            scale(0.7f + 0.3f * p, 0.7f + 0.3f * p, center)
        }) {
            val w = size.width
            drawRoundRect(Color(0x44000000), Offset(0f, w * 0.03f), Size(w, w), CornerRadius(w * 0.18f))
            drawRoundRect(tone(Color(0xFFFFFDF6), Color(0xFF2A2A2A)), Offset.Zero, Size(w, w * 0.98f), CornerRadius(w * 0.18f))
            val l = w * 0.26f; val c = w * 0.5f; val r = w * 0.74f
            val pts = when (value) {
                1 -> listOf(c to c)
                2 -> listOf(l to l, r to r)
                3 -> listOf(l to l, c to c, r to r)
                4 -> listOf(l to l, r to l, l to r, r to r)
                5 -> listOf(l to l, r to l, c to c, l to r, r to r)
                6 -> listOf(l to l, r to l, l to c, r to c, l to r, r to r)
                else -> emptyList()
            }
            val pip = if (value == 1) Gk.CardRed else Gk.Ink
            pts.forEach { (x, y) -> drawCircle(pip, w * 0.09f, Offset(x, y)) }
        }
    }
}

// ───────────── 판 ─────────────

/** 격자 판 터치. 칸 (x, y) 를 돌려준다. [onLong] 을 주면 길게 눌렀을 때 쓴다. */
@Composable
internal fun Modifier.gridTap(cols: Int, rows: Int, onLong: ((Int, Int) -> Unit)? = null, desc: String? = null, onTap: (Int, Int) -> Unit): Modifier {
    val tap by rememberUpdatedState(onTap)
    val long by rememberUpdatedState(onLong)
    return this.then(if (desc != null) Modifier.semantics { contentDescription = desc } else Modifier).then(
        Modifier.pointerInput(cols, rows) {
            fun cx(v: Float) = (v / size.width * cols).toInt().coerceIn(0, cols - 1)
            fun cy(v: Float) = (v / size.height * rows).toInt().coerceIn(0, rows - 1)
            detectTapGestures(
                onLongPress = { o -> long?.invoke(cx(o.x), cy(o.y)) },
                onTap = { o -> tap(cx(o.x), cy(o.y)) },
            )
        },
    )
}

/** 네 방향 밀기. dir: 0← 1→ 2↑ 3↓. */
@Composable
internal fun Modifier.swipe(onDir: (Int) -> Unit): Modifier {
    val cb by rememberUpdatedState(onDir)
    return this.then(
        Modifier.pointerInput(Unit) {
            var dx = 0f; var dy = 0f; var done = false
            val slop = 24.dp.toPx()
            detectDragGestures(
                onDragStart = { dx = 0f; dy = 0f; done = false },
                onDrag = { change, d ->
                    change.consume()
                    dx += d.x; dy += d.y
                    if (!done && max(abs(dx), abs(dy)) > slop) {
                        done = true
                        cb(if (abs(dx) > abs(dy)) (if (dx < 0) 0 else 1) else (if (dy < 0) 2 else 3))
                    }
                },
            )
        },
    )
}

/** 빛과 그림자가 있는 돌(바둑·오목). */
internal fun DrawScope.drawStone(c: Offset, r: Float, black: Boolean) {
    drawCircle(Color(0x55000000), r, c + Offset(r * 0.09f, r * 0.13f))
    val hi = c - Offset(r * 0.35f, r * 0.4f)
    val brush = if (black) Brush.radialGradient(listOf(Color(0xFF6A6A6A), Color(0xFF1B1B1B), Color(0xFF050505)), hi, r * 1.5f)
    else Brush.radialGradient(listOf(Color.White, Color(0xFFEFEDE6), Color(0xFFBDB9AE)), hi, r * 1.6f)
    drawCircle(brush, r, c)
    // 어두운 판에서도 흑돌이 보이도록 테두리를 두른다.
    if (AppLook.black && black) drawCircle(Color(0xFF9A9A9A), r, c, style = Stroke(max(1f, r * 0.1f)))
}

/** 말(체커·오델로 등). 두께가 보이는 원판. */
internal fun DrawScope.drawDisc(c: Offset, r: Float, color: Color, rim: Color = color.darker(0.65f)) {
    drawCircle(Color(0x55000000), r, c + Offset(0f, r * 0.14f))
    drawCircle(rim, r, c + Offset(0f, r * 0.06f))
    drawCircle(Brush.radialGradient(listOf(color.lighter(0.25f), color), c - Offset(r * 0.3f, r * 0.35f), r * 1.4f), r * 0.93f, c)
    drawCircle(rim.copy(alpha = 0.5f), r * 0.68f, c, style = Stroke(max(1f, r * 0.05f)))
}

internal fun Color.darker(k: Float) = Color(red * k, green * k, blue * k, alpha)
internal fun Color.lighter(k: Float) = Color(red + (1 - red) * k, green + (1 - green) * k, blue + (1 - blue) * k, alpha)

/** 나무판. */
internal fun DrawScope.drawWoodBoard() {
    val w = size.width; val h = size.height
    val e = w * 0.012f
    if (AppLook.black) {
        // 완전 검정 화면: 판은 검정, 가장자리만 선으로.
        drawRoundRect(Color.Black, size = size, cornerRadius = CornerRadius(w * 0.015f))
        drawRoundRect(Gk.WoodEdge, Offset(e / 2, e / 2), Size(w - e, h - e), CornerRadius(w * 0.015f), style = Stroke(e))
        return
    }
    drawRoundRect(Gk.WoodEdge, size = size, cornerRadius = CornerRadius(w * 0.015f))
    drawRoundRect(Brush.linearGradient(listOf(Color(0xFFE6BB78), Gk.Wood, Color(0xFFCB9850)), Offset.Zero, Offset(w, h)), Offset(e, e), Size(w - 2 * e, h - 2 * e), CornerRadius(w * 0.01f))
    var y = h * 0.03f
    var i = 0
    while (y < h) {
        drawLine(Color(0x147A4A1E), Offset(e, y), Offset(w - e, y + (i % 3) * 4f), max(1f, h * 0.002f))
        y += h * 0.045f; i++
    }
}

/** 가능한 곳 표시 점. */
internal fun DrawScope.drawHintDot(c: Offset, r: Float, color: Color = Color(0xAA2BD46B)) = drawCircle(color, r, c)

/** 고른 칸 표시. */
internal fun DrawScope.drawCellGlow(x: Float, y: Float, w: Float, h: Float, color: Color) =
    if (AppLook.black) fillOrOutline(Color.Black, Offset(x, y), Size(w, h), edge = blackEdge(color)) else drawRect(color, Offset(x, y), Size(w, h))

/** 승리 효과: 위에서 내려오는 색종이. 절전·동작 줄이기에서는 그리지 않는다. */
@Composable
internal fun Confetti(modifier: Modifier = Modifier) {
    if (LocalReduceMotion.current || saverOn()) return
    // 한 번만 떨어지고 끝난다. 결과 화면을 켜 둔 동안 계속 그리지 않는다.
    val fall = remember { Animatable(0f) }
    var done by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        fall.animateTo(1f, tween(2600, easing = LinearEasing))
        done = true
    }
    if (done) return
    val v = fall.value
    val seeds = remember { List(46) { floatArrayOf((it * 37 % 100) / 100f, (it * 53 % 100) / 100f, (it * 17 % 7).toFloat()) } }
    Canvas(modifier.fillMaxSize()) {
        seeds.forEach { s ->
            val fall = (v + s[1]) % 1f
            val x = size.width * s[0] + sin((fall * 6.28f + s[1] * 6f).toDouble()).toFloat() * 18f
            val y = size.height * fall
            rotate(fall * 720f + s[0] * 180f, Offset(x, y)) {
                drawRect(Gk.seat(s[2].toInt()).copy(alpha = 0.9f), Offset(x, y), Size(14f, 8f))
            }
        }
    }
}

/** 판 안에서 한 번 쓰는 고른 값. 판이 바뀌면(새 판) 지운다. */
@Composable
internal fun <T> rememberPick(key: Any?, init: T) = remember(key) { mutableStateOf(init) }

/** 직전 합성 때의 값. 뒤집기처럼 "무엇이 바뀌었나" 를 그릴 때 쓴다. */
@Composable
internal fun <T> rememberPrevious(v: T): T {
    val ref = remember { arrayOf<Any?>(v, v) }
    if (ref[1] !== v) { ref[0] = ref[1]; ref[1] = v }
    @Suppress("UNCHECKED_CAST")
    return ref[0] as T
}
