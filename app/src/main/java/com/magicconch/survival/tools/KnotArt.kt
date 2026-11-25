package com.magicconch.survival.tools

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.magicconch.survival.ui.AppLook
import com.magicconch.survival.ui.Sos
import com.magicconch.survival.ui.monoShade
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/*
 * 매듭 그림. 모양은 KnotShapes.kt(tools/knots/build.py 가 만든다)에 있고, 그리는 방법은 tools/knots/render.py 와 같다.
 * 줄은 조절점을 지나는 Catmull-Rom 곡선이다. 짧은 조각으로 잘라 층 순서대로 겹쳐 그리고,
 * 엇갈리는 곳은 위로 가는 줄의 그 부분을 한 번 더 그려 위·아래를 보인다.
 */

/**
 * 줄 하나. [xy] 는 조절점 (x, y) 를 이어 붙인 것, [layers] 는 조절점마다의 층(기둥 z 보다 낮으면 기둥 뒤).
 * [joinStart]·[joinEnd] 가 참이면 그 끝은 줄 끝이 아니라 다른 조각과 이어지는 곳이라 동여맨 표시를 하지 않는다.
 * (한 줄을 두 조각으로 나누면 단계 그림에서 두 줄을 번갈아 보일 수 있다.)
 */
internal class KnotRope(
    val color: Int,
    val xy: FloatArray,
    val layers: IntArray,
    val joinStart: Boolean = false,
    val joinEnd: Boolean = false,
)

/** 기둥·막대. 두 끝, 굵기, 층. */
internal class KnotPole(val ax: Float, val ay: Float, val bx: Float, val by: Float, val w: Float, val z: Int)

/**
 * 매듭 그림 하나. 폭 100, 높이 [height] 칸.
 * [overs] 는 엇갈리는 곳마다 위로 가는 줄의 (줄 번호, 줄을 따라 잰 길이) 쌍이다.
 * [steps] 는 단계마다 보이는 조절점 수(여러 줄이면 이어 센 수)이고 마지막 값이 전체다.
 */
internal class KnotShape(
    val ropes: List<KnotRope>,
    val poles: List<KnotPole> = emptyList(),
    val overs: FloatArray,
    val steps: IntArray,
    val height: Float = 75f,
) {
    val points: Int get() = ropes.sumOf { it.layers.size }
}

private const val W = 5f
private const val STEP = 0.6f
private const val PIECE = 6f
private const val OVER = 4.5f

/** 곡선 위의 점들. [ctrl] 은 조절점 번호(실수), [s] 는 줄을 따라 잰 길이. */
internal class RopeSamples(val x: FloatArray, val y: FloatArray, val layer: IntArray, val ctrl: FloatArray, val s: FloatArray) {
    val size: Int get() = x.size
}

internal fun sampleRope(r: KnotRope): RopeSamples {
    val n = r.layers.size
    val xs = ArrayList<Float>()
    val ys = ArrayList<Float>()
    val ls = ArrayList<Int>()
    val cs = ArrayList<Float>()
    fun px(i: Int) = r.xy[2 * i]
    fun py(i: Int) = r.xy[2 * i + 1]
    for (i in 0 until n - 1) {
        val i0 = if (i > 0) i - 1 else i
        val i3 = if (i + 2 < n) i + 2 else i + 1
        val d = hypot(px(i + 1) - px(i), py(i + 1) - py(i))
        val k = max(2, ceil(d / STEP).toInt())
        for (j in 0 until k) {
            val t = j.toFloat() / k
            val t2 = t * t
            val t3 = t2 * t
            fun cr(a: Float, b: Float, c: Float, e: Float) =
                0.5f * ((2 * b) + (-a + c) * t + (2 * a - 5 * b + 4 * c - e) * t2 + (-a + 3 * b - 3 * c + e) * t3)
            xs += cr(px(i0), px(i), px(i + 1), px(i3))
            ys += cr(py(i0), py(i), py(i + 1), py(i3))
            ls += if (t < 0.5f) r.layers[i] else r.layers[i + 1]
            cs += i + t
        }
    }
    xs += px(n - 1); ys += py(n - 1); ls += r.layers[n - 1]; cs += (n - 1).toFloat()
    val s = FloatArray(xs.size)
    for (i in 1 until xs.size) s[i] = s[i - 1] + hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
    return RopeSamples(xs.toFloatArray(), ys.toFloatArray(), ls.toIntArray(), cs.toFloatArray(), s)
}

/** (층, 첫 점, 끝 점) 조각들. 층이 바뀌거나 길이가 [PIECE] 를 넘으면 끊고, 이웃 조각은 경계 점을 함께 쓴다. */
internal fun ropePieces(r: RopeSamples, count: Int): List<IntArray> {
    val out = ArrayList<IntArray>()
    if (count < 2) return out
    var start = 0
    var acc = 0f
    for (i in 1 until count) {
        acc += hypot(r.x[i] - r.x[i - 1], r.y[i] - r.y[i - 1])
        if (r.layer[i] != r.layer[start] || acc >= PIECE || i == count - 1) {
            out += intArrayOf(r.layer[start], start, i)
            start = i
            acc = 0f
        }
    }
    return out
}

private val ROPE_COLORS = listOf(Color(0xFFE0862B), Color(0xFF2F7FD8), Color(0xFF3BA55C))
private val DARK = Color(0xFF2B1D10)
private val WOOD = Color(0xFFA0703F)

private class KnotColors(val bg: Color, val ropes: List<Color>, val outline: Color, val wood: Color, val ghost: Color, val shine: Float)

private fun knotColors(): KnotColors {
    val hue = AppLook.monoHue
    return when {
        hue != null -> KnotColors(Color.Black, listOf(monoShade(hue, 1f), monoShade(hue, 0.6f), monoShade(hue, 0.8f)), Color.Black, monoShade(hue, 0.3f), monoShade(hue, 0.5f), 0f)
        AppLook.outlined -> KnotColors(Color.Black, ROPE_COLORS, DARK, WOOD, Color(0xFF8A8A8A), 0.35f)
        AppLook.light -> KnotColors(Color(0xFFF4EFE6), ROPE_COLORS, DARK, WOOD, Color(0xFF999999), 0.35f)
        else -> KnotColors(Color(0xFF2B2722), ROPE_COLORS, DARK, WOOD, Color(0xFF8A8A8A), 0.35f)
    }
}

/**
 * 매듭 그림. [reveal] 이 있으면 그 수만큼의 조절점까지만 그리고, 나머지는 점선으로, 줄 끝에는 화살표를 단다.
 * 그림은 주어진 칸 안에 비율을 지켜 가운데 놓는다.
 */
@Composable
internal fun KnotPicture(shape: KnotShape, reveal: Int?, modifier: Modifier, description: String? = null) {
    val samples = remember(shape) { shape.ropes.map { sampleRope(it) } }
    val colors = knotColors()
    val arrow = Sos
    val mod = if (description != null) modifier.semantics { contentDescription = description } else modifier
    Canvas(mod) {
        drawRect(colors.bg)
        val sc = min(size.width / 100f, size.height / shape.height)
        translate((size.width - 100f * sc) / 2f, (size.height - shape.height * sc) / 2f) {
            drawKnot(shape, samples, reveal?.takeIf { it < shape.points }, sc, colors, arrow)
        }
    }
}

private fun DrawScope.drawKnot(shape: KnotShape, ropes: List<RopeSamples>, reveal: Int?, sc: Float, c: KnotColors, arrow: Color) {
    // 줄마다 보이는 점 수.
    var off = 0
    val vis = IntArray(ropes.size)
    ropes.forEachIndexed { ri, r ->
        val lim = if (reveal == null) Float.MAX_VALUE else (reveal - 1 - off).toFloat()
        var n = 0
        while (n < r.size && r.ctrl[n] <= lim + 1e-4f) n++
        vis[ri] = n
        off += shape.ropes[ri].layers.size
    }

    fun path(r: RopeSamples, from: Int, to: Int, prev: Int = -1): Path = Path().apply {
        if (prev >= 0) {
            moveTo(r.x[prev] * sc, r.y[prev] * sc)
            for (i in from..to) lineTo(r.x[i] * sc, r.y[i] * sc)
        } else {
            moveTo(r.x[from] * sc, r.y[from] * sc)
            for (i in from + 1..to) lineTo(r.x[i] * sc, r.y[i] * sc)
        }
    }

    fun piece(ri: Int, from: Int, to: Int, prev: Int) {
        if (to <= from) return
        val r = ropes[ri]
        val col = c.ropes[shape.ropes[ri].color.coerceIn(0, c.ropes.lastIndex)]
        drawPath(path(r, from, to), c.outline, style = Stroke(W * sc, cap = StrokeCap.Butt, join = StrokeJoin.Round))
        val fill = path(r, from, to, prev)
        drawPath(fill, col, style = Stroke((W - 1.8f) * sc, cap = StrokeCap.Round, join = StrokeJoin.Round))
        if (c.shine > 0f) translate(-0.6f * sc, -0.6f * sc) {
            drawPath(fill, Color.White.copy(alpha = c.shine), style = Stroke(0.9f * sc, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }

    if (reveal != null) {
        val dash = PathEffect.dashPathEffect(floatArrayOf(2f * sc, 2f * sc))
        ropes.forEach { r -> drawPath(path(r, 0, r.size - 1), c.ghost, style = Stroke(sc, pathEffect = dash)) }
    }

    val pieces = ropes.mapIndexed { ri, r -> ropePieces(r, vis[ri]) }
    val layers = (ropes.flatMap { it.layer.asList() } + shape.poles.map { it.z }).toSortedSet()
    for (L in layers) {
        for (p in shape.poles) if (p.z == L) {
            val a = Offset(p.ax * sc, p.ay * sc)
            val b = Offset(p.bx * sc, p.by * sc)
            drawLine(c.outline, a, b, (p.w + 1.6f) * sc)
            drawLine(c.wood, a, b, p.w * sc)
        }
        pieces.forEachIndexed { ri, ps ->
            for (pc in ps) if (pc[0] == L) piece(ri, pc[1], pc[2], if (pc[1] > 0) pc[1] - 1 else -1)
        }
        var k = 0
        while (k + 1 < shape.overs.size) {
            val ri = shape.overs[k].toInt()
            val s0 = shape.overs[k + 1]
            k += 2
            val r = ropes.getOrNull(ri) ?: continue
            var a = -1
            var b = -1
            for (i in 0 until vis[ri]) if (abs(r.s[i] - s0) <= OVER) { if (a < 0) a = i; b = i }
            if (a < 0 || r.layer[a] != L) continue
            piece(ri, a, b, -1)
        }
    }

    // 줄 끝(동여맨 끝)과, 단계 그림이면 지금 끝에 화살표.
    ropes.forEachIndexed { ri, r ->
        val n = vis[ri]
        if (n < 2) return@forEachIndexed
        val endStroke = Stroke((W - 1.8f) * sc, cap = StrokeCap.Butt)
        val whip = c.outline.copy(alpha = 0.55f)
        val rope = shape.ropes[ri]
        if (!rope.joinStart) drawPath(path(r, 0, min(3, n - 1)), whip, style = endStroke)
        if (n == r.size) {
            if (!rope.joinEnd) drawPath(path(r, max(0, n - 4), n - 1), whip, style = endStroke)
        } else if (reveal != null && n >= 3) {
            val ax = r.x[n - 3]; val ay = r.y[n - 3]
            val bx = r.x[n - 1]; val by = r.y[n - 1]
            val d = hypot(bx - ax, by - ay).takeIf { it > 0f } ?: 1f
            val dx = (bx - ax) / d
            val dy = (by - ay) / d
            val tri = Path().apply {
                moveTo((bx + dx * 5f) * sc, (by + dy * 5f) * sc)
                lineTo((bx + dx * 1.2f - dy * 3.2f) * sc, (by + dy * 1.2f + dx * 3.2f) * sc)
                lineTo((bx + dx * 1.2f + dy * 3.2f) * sc, (by + dy * 1.2f - dx * 3.2f) * sc)
                close()
            }
            drawPath(tri, arrow)
        }
    }
}
