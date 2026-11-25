package com.magicconch.survival.game.nest

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.magicconch.survival.ui.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicconch.survival.R
import com.magicconch.survival.game.Piece
import com.magicconch.survival.game.centeredText
import com.magicconch.survival.game.moveProgress
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** 두 사람 판의 위쪽 줄: 왼쪽이 상대, 오른쪽이 나. 차례인 쪽이 빛난다. */
@Composable
internal fun DuelBar(c: TableCtx, turn: Int, sub0: String?, sub1: String?, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        val other = 1 - c.me.coerceIn(0, 1)
        val mine = c.me.coerceIn(0, 1)
        SeatChip(other, c.name(other), c.live && turn == other, sub = if (other == 0) sub0 else sub1)
        SeatChip(mine, c.name(mine), c.live && turn == mine, sub = if (mine == 0) sub0 else sub1)
    }
}

/** 판 전체를 스크린리더가 읽는 요약. */
@Composable
private fun boardDesc(name0: String, n0: Int, name1: String, n1: Int, c: TableCtx) =
    stringResource(R.string.ngx_board_desc, name0, n0, name1, n1, c.legal.size)

/** 위 줄과 판, 아래 내용. 판은 남은 공간을 다 쓴다. */
@Composable
private fun BoardLayout(
    surface: Surface,
    aspect: Float,
    top: @Composable () -> Unit,
    bottom: @Composable () -> Unit = {},
    board: @Composable () -> Unit,
) {
    Table(surface) {
        Column(Modifier.fillMaxSize()) {
            top()
            FitBox(aspect, Modifier.weight(1f).fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp)) { board() }
            bottom()
        }
    }
}

// ───────────── 틱택토 ─────────────

private val TTT_LINES = arrayOf(
    intArrayOf(0, 1, 2), intArrayOf(3, 4, 5), intArrayOf(6, 7, 8), intArrayOf(0, 3, 6),
    intArrayOf(1, 4, 7), intArrayOf(2, 5, 8), intArrayOf(0, 4, 8), intArrayOf(2, 4, 6),
)

@Composable
internal fun TttSkin(s: Board, ui: Ui, c: TableCtx) {
    val cells = ui.sections[0].cells
    val xName = stringResource(R.string.gt_mark_x)
    val oName = stringResource(R.string.gt_mark_o)
    val p = moveProgress(c.moveCount, 260)
    BoardLayout(Surface.SLATE, 1f, { DuelBar(c, s.turn, xName, oName) }) {
        Canvas(Modifier.fillMaxSize().gridTap(3, 3, desc = boardDesc(xName, s.cells.count { it == 1 }, oName, s.cells.count { it == 2 }, c)) { x, y -> cells[y * 3 + x].takeIf { it.tappable }?.let(c.onCell) }) {
            val w = size.width
            val st = w / 3
            val line = Color(0xCCE8E6DF)
            for (i in 1..2) {
                drawLine(line, Offset(st * i, w * 0.04f), Offset(st * i, w * 0.96f), w * 0.016f, StrokeCap.Round)
                drawLine(line, Offset(w * 0.04f, st * i), Offset(w * 0.96f, st * i), w * 0.016f, StrokeCap.Round)
            }
            s.cells.forEachIndexed { i, v ->
                val cx = st * (i % 3) + st / 2; val cy = st * (i / 3) + st / 2
                if (v == 0) {
                    if (cells[i].tappable) drawHintDot(Offset(cx, cy), st * 0.07f, Color(0x55E8E6DF))
                    return@forEachIndexed
                }
                val t = if (i == s.last) p.value else 1f
                val r = st * 0.3f
                if (v == 1) {
                    val col = Gk.seat(0)
                    val a = min(1f, t * 2f); val b = max(0f, t * 2f - 1f)
                    drawLine(col, Offset(cx - r, cy - r), Offset(cx - r + 2 * r * a, cy - r + 2 * r * a), st * 0.1f, StrokeCap.Round)
                    if (b > 0) drawLine(col, Offset(cx + r, cy - r), Offset(cx + r - 2 * r * b, cy - r + 2 * r * b), st * 0.1f, StrokeCap.Round)
                } else {
                    drawArc(Gk.seat(1), -90f, 360f * t, false, Offset(cx - r, cy - r), Size(2 * r, 2 * r), style = Stroke(st * 0.1f, cap = StrokeCap.Round))
                }
            }
            if (s.result >= 0) TTT_LINES.filter { l -> s.cells[l[0]] != 0 && l.all { s.cells[it] == s.cells[l[0]] } }.forEach { l ->
                fun o(i: Int) = Offset(st * (i % 3) + st / 2, st * (i / 3) + st / 2)
                drawLine(Gk.Gold, o(l[0]), o(l[2]), st * 0.07f, StrokeCap.Round)
            }
        }
    }
}

// ───────────── 사목 ─────────────

private fun dropWin(cells: IntArray): Set<Int> {
    val out = HashSet<Int>()
    val w = DropFour.COLS; val h = DropFour.ROWS
    for (y in 0 until h) for (x in 0 until w) {
        val v = cells[y * w + x]
        if (v == 0) continue
        for ((dx, dy) in listOf(1 to 0, 0 to 1, 1 to 1, 1 to -1)) {
            val run = (0..3).map { x + dx * it to y + dy * it }
            if (run.all { (a, b) -> a in 0 until w && b in 0 until h && cells[b * w + a] == v }) run.forEach { (a, b) -> out += b * w + a }
        }
    }
    return out
}

@Composable
internal fun DropSkin(s: Board, ui: Ui, c: TableCtx) {
    val cells = ui.sections[0].cells
    val w = DropFour.COLS; val h = DropFour.ROWS
    val p = moveProgress(c.moveCount, 340)
    val win = if (s.result >= 0) dropWin(s.cells) else emptySet()
    BoardLayout(Surface.SLATE, w / (h + 0.6f), { DuelBar(c, s.turn, null, null) }) {
        Canvas(Modifier.fillMaxSize().gridTap(w, 1, desc = boardDesc(c.name(0), s.cells.count { it == 1 }, c.name(1), s.cells.count { it == 2 }, c)) { x, _ ->
            (0 until h).map { cells[it * w + x] }.firstOrNull { it.tappable }?.let(c.onCell)
        }) {
            val cw = size.width / w
            val top = cw * 0.6f
            val r = cw * 0.4f
            fun cx(x: Int) = x * cw + cw / 2
            fun cy(row: Int) = top + (h - 1 - row) * cw + cw / 2
            drawRect(Color(0xFF0C2C63), Offset(0f, top), Size(size.width, size.height - top))
            if (c.live && cells.any { it.tappable }) for (x in 0 until w) {
                val tri = Path().apply { moveTo(cx(x) - cw * 0.16f, top * 0.3f); lineTo(cx(x) + cw * 0.16f, top * 0.3f); lineTo(cx(x), top * 0.8f); close() }
                drawPath(tri, if ((0 until h).any { cells[it * w + x].tappable }) Gk.Gold else Color(0x55FFFFFF))
            }
            s.cells.forEachIndexed { i, v ->
                if (v == 0) return@forEachIndexed
                val x = i % w; val row = i / w
                val t = if (i == s.last) p.value else 1f
                val yy = (top - cw / 2) + (cy(row) - (top - cw / 2)) * (t * t)
                drawDisc(Offset(cx(x), yy), r, Gk.seat(v - 1))
            }
            val frame = Path().apply {
                fillType = PathFillType.EvenOdd
                addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, top, size.width, size.height, CornerRadius(cw * 0.2f)))
                for (y in 0 until h) for (x in 0 until w) addOval(androidx.compose.ui.geometry.Rect(Offset(cx(x), cy(y)), r))
            }
            drawPath(frame, Brush.verticalGradient(listOf(tone(Color(0xFF2F6BE0), Color(0xFF1B3A7A)), tone(Color(0xFF1B47A8), Color(0xFF10265A))), top, size.height))
            for (i in win) drawCircle(Color.White, r * 0.98f, Offset(cx(i % w), cy(i / w)), style = Stroke(cw * 0.07f))
            if (s.last >= 0 && p.value >= 0.98f) drawCircle(Color.White, r * 0.35f, Offset(cx(s.last % w), cy(s.last / w)), style = Stroke(cw * 0.05f))
        }
    }
}

// ───────────── 오델로 ─────────────

@Composable
internal fun FlipSkin(s: Board, ui: Ui, c: TableCtx) {
    val cells = ui.sections[0].cells
    val n = FlipDisc.N
    val prev = rememberPrevious(s.cells)
    val p = moveProgress(c.moveCount, 300)
    val a = s.cells.count { it == 1 }; val b = s.cells.count { it == 2 }
    BoardLayout(Surface.WOOD, 1f, {
        DuelBar(c, s.turn, stringResource(R.string.ngx_board_flip_black, a), stringResource(R.string.ngx_board_flip_white, b))
    }) {
        Canvas(Modifier.fillMaxSize().gridTap(n, n, desc = boardDesc(stringResource(R.string.gt_black), a, stringResource(R.string.gt_white), b, c)) { x, y -> cells[y * n + x].takeIf { it.tappable }?.let(c.onCell) }) {
            val st = size.width / n
            drawRoundRect(Color(0xFF3B2414), size = size, cornerRadius = CornerRadius(st * 0.12f))
            drawRect(Brush.radialGradient(listOf(Gk.FeltLight, Gk.Felt), radius = size.width), Offset(st * 0.04f, st * 0.04f), Size(size.width - st * 0.08f, size.height - st * 0.08f))
            for (i in 1 until n) {
                drawLine(Color(0x88083820), Offset(st * i, 0f), Offset(st * i, size.height), max(1f, st * 0.025f))
                drawLine(Color(0x88083820), Offset(0f, st * i), Offset(size.width, st * i), max(1f, st * 0.025f))
            }
            for ((x, y) in listOf(2 to 2, 6 to 2, 2 to 6, 6 to 6)) drawCircle(Color(0xAA083820), st * 0.07f, Offset(x * st, y * st))
            val r = st * 0.41f
            s.cells.forEachIndexed { i, v ->
                val o = Offset(i % n * st + st / 2, i / n * st + st / 2)
                if (v == 0) {
                    if (cells[i].tappable) drawHintDot(o, st * 0.11f, Color(0x99F2C14E))
                    return@forEachIndexed
                }
                val was = prev.getOrElse(i) { 0 }
                val t = p.value
                val flipping = was != 0 && was != v && t < 1f
                val shown = if (flipping && t < 0.5f) was else v
                val sx = if (flipping) abs(2 * t - 1) else if (was == 0 && i == s.last) t else 1f
                scaleDisc(o, sx) { drawDisc(o, r, if (shown == 1) Color(0xFF232323) else Color(0xFFF4F3EE), if (shown == 1) tone(Color(0xFF000000), Color(0xFF777777)) else Color(0xFF9E9A8E)) }
                if (i == s.last) {
                    drawCircle(Gk.Bad, st * 0.09f, o)
                    drawCircle(Color.White, st * 0.09f, o, style = Stroke(st * 0.02f))
                }
            }
        }
    }
}

private inline fun DrawScope.scaleDisc(o: Offset, sx: Float, block: DrawScope.() -> Unit) {
    val d = drawContext.transform
    d.scale(sx.coerceAtLeast(0.02f), 1f, o)
    block()
    d.scale(1f / sx.coerceAtLeast(0.02f), 1f, o)
}

// ───────────── 체커 ─────────────

@Composable
internal fun CheckersSkin(s: CkState, ui: Ui, c: TableCtx) {
    val cells = ui.sections[0].cells
    val flip = c.me == 1
    val m = rememberTextMeasurer(16)
    val a = s.cells.count { it == 1 || it == 3 }; val b = s.cells.count { it == 2 || it == 4 }
    val p = moveProgress(c.moveCount, 180)
    BoardLayout(Surface.WOOD, 1f, {
        DuelBar(c, s.turn, stringResource(R.string.gt_pieces_left, a), stringResource(R.string.gt_pieces_left, b))
    }, {
        Tag(stringResource(R.string.ngx_board_ck_draw_rule, s.quiet, Checkers.DRAW_QUIET), Modifier.padding(8.dp))
    }) {
        Canvas(Modifier.fillMaxSize().gridTap(8, 8, desc = boardDesc(c.name(0), a, c.name(1), b, c)) { x, y ->
            val k = y * 8 + x
            cells[if (flip) 63 - k else k].takeIf { it.tappable }?.let(c.onCell)
        }) {
            val st = size.width / 8
            for (k in 0 until 64) {
                val i = if (flip) 63 - k else k
                val x = k % 8 * st; val y = k / 8 * st
                val dark = (i / 8 + i % 8) % 2 == 1
                drawRect(if (dark) tone(Color(0xFF7A4A28), Color(0xFF1C1C1C)) else tone(Color(0xFFEBD3A8), Color(0xFF333333)), Offset(x, y), Size(st + 1, st + 1))
                val cell = cells[i]
                if (cell.picked(c.sel) || cell.bg == Bg.HI) drawRect(Color(0x99F2C14E), Offset(x, y), Size(st, st))
                else if (cell.one >= 0) drawRect(Color(0x3343C463), Offset(x, y), Size(st, st))
                if (i == s.last || i == s.lastFrom) drawRect(Color(0x55F2C14E), Offset(x, y), Size(st, st))
                val o = Offset(x + st / 2, y + st / 2)
                val v = s.cells[i]
                if (v != 0) {
                    val red = (v - 1) % 2 == 0
                    val t = if (i == s.last) 0.75f + 0.25f * p.value else 1f
                    drawDisc(o, st * 0.39f * t, if (red) Color(0xFFD32F2F) else tone(Color(0xFF2C2C2C), Color(0xFF8E8E8E)), if (red) Color(0xFF7F1414) else tone(Color(0xFFB0B0B0), Color(0xFF5A5A5A)))
                    if (!red) drawCircle(tone(Color(0xFFB0B0B0), Color(0xFF5A5A5A)), st * 0.2f * t, o, style = Stroke(st * 0.03f))
                    if (v >= 3) centeredText(m, "♛︎", o, st * 0.42f, Gk.Gold)
                }
                if (cell.move != null) drawHintDot(o, st * 0.14f, if (v == 0) Color(0xCC43C463) else Color(0xCCF2C14E))
            }
        }
    }
}

// ───────────── 바둑·오목 ─────────────

private fun DrawScope.woodGrid(n: Int, stars: List<Pair<Int, Int>>): Pair<Float, Float> {
    drawWoodBoard()
    val st = size.width / n
    val m = st / 2
    val line = tone(Color(0xCC2A1A0C), Color(0xCC9C8B6E))
    for (i in 0 until n) {
        drawLine(line, Offset(m + i * st, m), Offset(m + i * st, size.height - m), max(1f, st * 0.035f))
        drawLine(line, Offset(m, m + i * st), Offset(size.width - m, m + i * st), max(1f, st * 0.035f))
    }
    stars.forEach { (x, y) -> drawCircle(line, max(2f, st * 0.09f), Offset(m + x * st, m + y * st)) }
    return st to m
}

@Composable
internal fun GoSkin(s: GoState, ui: Ui, c: TableCtx) {
    val cells = ui.sections[0].cells
    val n = Go9.N
    val p = moveProgress(c.moveCount, 160)
    val diff = Go9.area2(Go9.liveCells(s))
    val dead = s.dead
    val scoring = dead != null && s.result == Board.ONGOING
    val lead = if (diff > 0) stringResource(R.string.gt_lead_black, diff / 2f) else stringResource(R.string.gt_lead_white, -diff / 2f)
    val pass = ui.sections.getOrNull(1)?.cells?.firstOrNull()
    var illegal by remember(c.moveCount) { mutableStateOf(false) }
    var askPass by remember(c.moveCount) { mutableStateOf(false) }
    val note = when {
        illegal -> stringResource(R.string.ngx_board_go_illegal)
        s.result != Board.ONGOING && s.passes < 2 -> stringResource(R.string.ngx_board_go_limit, lead)
        s.result != Board.ONGOING && s.scoreMoves >= Go9.MAX_SCORING && s.confirmed != 3 -> stringResource(R.string.ngx_board_go_score_limit, lead)
        s.result == Board.ONGOING && dead == null && s.passes > 0 -> stringResource(if (s.turn == c.me) R.string.ngx_board_go_opp_passed else R.string.ngx_board_go_you_passed, lead)
        else -> lead
    }
    val endsGame = dead == null && s.passes > 0
    if (askPass && pass != null) AlertDialog(
        onDismissRequest = { askPass = false },
        title = { Text(stringResource(R.string.ngx_board_go_end_title)) },
        text = { Text(stringResource(R.string.ngx_board_go_end_body)) },
        confirmButton = { TextButton(onClick = { askPass = false; c.onCell(pass) }) { Text(stringResource(R.string.ngx_board_go_pass_end)) } },
        dismissButton = { TextButton(onClick = { askPass = false }) { Text(stringResource(android.R.string.cancel)) } },
    )
    BoardLayout(Surface.WOOD, 1f, {
        DuelBar(c, s.turn, stringResource(R.string.gt_black), stringResource(R.string.ngx_board_go_white_komi, Go9.KOMI2 / 2f))
    }, {
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Tag(note, Modifier.weight(1f))
            GameBtn(stringResource(if (scoring) R.string.ngx_board_go_score_confirm else if (endsGame) R.string.ngx_board_go_pass_end else R.string.gt_pass), enabled = pass != null, color = Gk.Warn) {
                if (endsGame) askPass = true else pass?.let(c.onCell)
            }
        }
    }) {
        Canvas(Modifier.fillMaxSize().gridTap(n, n, desc = boardDesc(stringResource(R.string.gt_black), s.cells.count { it == 1 }, stringResource(R.string.gt_white), s.cells.count { it == 2 }, c)) { x, y ->
            val k = y * n + x
            val cell = cells[k]
            if (cell.tappable) {
                illegal = false
                c.onCell(cell)
            } else if (dead == null && c.live && s.turn == c.me && s.cells[k] == 0) illegal = true
        }) {
            val (st, m) = woodGrid(n, listOf(2 to 2, 6 to 2, 4 to 4, 2 to 6, 6 to 6))
            s.cells.forEachIndexed { i, v ->
                if (v == 0) return@forEachIndexed
                val o = Offset(m + i % n * st, m + i / n * st)
                val t = if (i == s.last) 0.6f + 0.4f * p.value else 1f
                drawStone(o, st * 0.47f * t, v == 1)
                if (i == s.last) drawCircle(if (v == 1) Color.White else Color.Black, st * 0.2f, o, style = Stroke(st * 0.05f))
                if (dead != null && dead[i]) {
                    val r = st * 0.26f
                    drawLine(Gk.Bad, o - Offset(r, r), o + Offset(r, r), st * 0.09f, StrokeCap.Round)
                    drawLine(Gk.Bad, o + Offset(r, -r), o + Offset(-r, r), st * 0.09f, StrokeCap.Round)
                }
            }
        }
    }
}

@Composable
internal fun FiveSkin(s: FiveState, ui: Ui, c: TableCtx) {
    val cells = ui.sections[0].cells
    val n = 15
    val p = moveProgress(c.moveCount, 160)
    val turn = s.moves.size % 2
    var pending by remember(c.moveCount) { mutableStateOf(-1) }
    BoardLayout(Surface.WOOD, 1f, {
        DuelBar(c, turn, stringResource(R.string.gt_black), stringResource(R.string.gt_white))
    }, {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Tag(stringResource(R.string.ngx_board_five_free_rule))
            if (c.live) Tag(stringResource(if (pending >= 0) R.string.ngx_board_five_tap_confirm else R.string.ngx_board_five_tap_preview))
        }
    }) {
        Canvas(Modifier.fillMaxSize().gridTap(n, n, desc = boardDesc(stringResource(R.string.gt_black), (s.moves.size + 1) / 2, stringResource(R.string.gt_white), s.moves.size / 2, c)) { x, y ->
            val i = y * n + x
            val cell = cells[i]
            if (!cell.tappable) pending = -1
            else if (pending == i) c.onCell(cell)
            else pending = i
        }) {
            val (st, m) = woodGrid(n, listOf(3 to 3, 11 to 3, 7 to 7, 3 to 11, 11 to 11))
            s.moves.forEachIndexed { k, i ->
                val o = Offset(m + i % n * st, m + i / n * st)
                val lastOne = k == s.moves.lastIndex
                drawStone(o, st * 0.47f * (if (lastOne) 0.6f + 0.4f * p.value else 1f), k % 2 == 0)
                if (cells[i].bg == Bg.HI) drawCircle(Gk.Gold, st * 0.47f, o, style = Stroke(st * 0.09f))
                if (lastOne) {
                    drawCircle(Gk.Bad, st * 0.11f, o)
                    drawCircle(Gk.Bad, st * 0.24f, o, style = Stroke(st * 0.05f))
                }
            }
            if (pending >= 0) {
                val o = Offset(m + pending % n * st, m + pending / n * st)
                drawLine(Gk.Gold, Offset(o.x, 0f), Offset(o.x, size.height), max(1f, st * 0.05f))
                drawLine(Gk.Gold, Offset(0f, o.y), Offset(size.width, o.y), max(1f, st * 0.05f))
                drawCircle(if (turn == 0) Color(0xAA1A1A1A) else Color(0xAAF5F5F5), st * 0.45f, o)
            }
        }
    }
}

// ───────────── 장기(샹치) ─────────────

@Composable
internal fun XiangqiSkin(s: XqState, ui: Ui, c: TableCtx) {
    val cells = ui.sections[0].cells
    val cols = 9; val rows = 10
    val flip = c.me == 1
    val m = rememberTextMeasurer(40)
    val p = moveProgress(c.moveCount, 170)
    val river = stringResource(R.string.gt_river)
    val checked = Xiangqi.checked(s)
    BoardLayout(Surface.WOOD, cols / rows.toFloat(), {
        DuelBar(c, s.turn, stringResource(R.string.gt_red), stringResource(R.string.gt_dark))
    }) {
        Canvas(Modifier.fillMaxSize().gridTap(cols, rows, desc = boardDesc(stringResource(R.string.gt_red), s.cells.count { it > 0 }, stringResource(R.string.gt_dark), s.cells.count { it < 0 }, c)) { x, y ->
            val k = y * cols + x
            cells[if (flip) 89 - k else k].takeIf { it.tappable }?.let(c.onCell)
        }) {
            drawWoodBoard()
            val st = size.width / cols
            val mg = st / 2
            fun o(i: Int): Offset { val k = if (flip) 89 - i else i; return Offset(mg + k % cols * st, mg + k / cols * st) }
            val line = tone(Color(0xCC3A1E0C), Color(0xCC9C8B6E))
            val lw = max(1f, st * 0.03f)
            for (y in 0 until rows) drawLine(line, Offset(mg, mg + y * st), Offset(size.width - mg, mg + y * st), lw)
            for (x in 0 until cols) {
                if (x == 0 || x == cols - 1) drawLine(line, Offset(mg + x * st, mg), Offset(mg + x * st, mg + 9 * st), lw)
                else {
                    drawLine(line, Offset(mg + x * st, mg), Offset(mg + x * st, mg + 4 * st), lw)
                    drawLine(line, Offset(mg + x * st, mg + 5 * st), Offset(mg + x * st, mg + 9 * st), lw)
                }
            }
            for ((a, b) in listOf(3 to 2, 5 to 2, 3 to 9, 5 to 9)) {
                val cross = if (b == 2) 0 else 7
                drawLine(line, Offset(mg + a * st, mg + b * st), Offset(mg + (8 - a) * st, mg + cross * st), lw)
            }
            centeredText(m, river, Offset(size.width / 2, mg + 4.5f * st), st * 0.42f, tone(Color(0x996B3A1A), Color(0x99B0A090)))
            for (i in 0 until 90) {
                val cell = cells[i]
                val pos = o(i)
                val v = s.cells[i]
                if (checked && v == (if (s.turn == 0) 1 else -1))
                    drawCircle(Brush.radialGradient(listOf(Color(0xFFFF2020), Color(0x00FF2020)), pos, st * 0.62f), st * 0.62f, pos)
                if (v != 0) {
                    val t = if (i == s.last) 0.75f + 0.25f * p.value else 1f
                    val r = st * 0.45f * t
                    drawCircle(Color(0x55000000), r, pos + Offset(0f, r * 0.12f))
                    drawCircle(Brush.radialGradient(listOf(tone(Color(0xFFF8E7C4), Color(0xFF2E2E2E)), tone(Color(0xFFD9B77E), Color(0xFF1C1C1C))), pos - Offset(r * 0.3f, r * 0.3f), r * 1.5f), r, pos)
                    val col = if (v > 0) tone(Color(0xFFB71C1C), Color(0xFFFF6B6B)) else tone(Color(0xFF1B1B1B), Color(0xFFE6E6E6))
                    drawCircle(col, r * 0.83f, pos, style = Stroke(max(1f, r * 0.06f)))
                    centeredText(m, cell.text, pos, r * 1.08f, col)
                    if (cell.picked(c.sel)) drawCircle(Gk.Gold, r * 1.04f, pos, style = Stroke(r * 0.16f))
                    else if (i == s.last) drawCircle(Gk.Bad, r * 1.02f, pos, style = Stroke(r * 0.08f))
                    if (cell.move != null) drawCircle(Gk.Bad, r * 1.04f, pos, style = Stroke(r * 0.14f))
                } else if (cell.move != null) drawHintDot(pos, st * 0.14f, tone(Color(0xDD2E7D32), Color(0xDD66BB6A)))
                else if (i == s.lastFrom) drawCircle(Color(0x66B71C1C), st * 0.1f, pos)
            }
        }
    }
}

// ───────────── 체스 ─────────────

private const val CHESS_GLYPHS = " ♟♞♝♜♛♚"
private const val VS = "︎"

/** 체스 말. 글리프를 안쪽까지 채워 흰 말과 검은 말이 또렷하게 갈린다. */
internal fun DrawScope.drawChessPiece(m: TextMeasurer, v: Int, o: Offset, s: Float) {
    if (v == 0) return
    val g = CHESS_GLYPHS[abs(v)].toString() + VS
    if (v > 0) centeredText(m, g, o, s, Color(0xFFFDFBF3), outline = Color(0xFF1C1C1C))
    else centeredText(m, g, o, s, tone(Color(0xFF1F1F1F), Color(0xFF8A9099)), outline = tone(Color(0xFFE9E4D3), Color(0xFF0E0E0E)))
}

private fun capturedOf(board: IntArray, white: Boolean): String {
    val start = intArrayOf(0, 8, 2, 2, 2, 1, 1)
    val have = IntArray(7)
    board.forEach { if (it != 0 && (it > 0) == white) have[abs(it)]++ }
    return buildString {
        for (t in Piece.QUEEN downTo Piece.PAWN) repeat(max(0, start[t] - have[t])) { append(CHESS_GLYPHS[t]); append(VS) }
    }
}

@Composable
internal fun ChessSkin(s: ChessSt, ui: Ui, c: TableCtx) {
    val cells = ui.sections[0].cells
    val flip = c.me == 1
    val m = rememberTextMeasurer(48)
    val p = moveProgress(c.moveCount, 170)
    val checked = s.result == Board.ONGOING && s.pos.inCheck(s.pos.whiteToMove)
    val turn = if (s.pos.whiteToMove) 0 else 1
    val capW = capturedOf(s.pos.board, true); val capB = capturedOf(s.pos.board, false)
    var promo by remember(c.moveCount) { mutableStateOf<ByteArray?>(null) }
    promo?.let { mv ->
        AlertDialog(
            onDismissRequest = { promo = null },
            title = { Text(stringResource(R.string.ngx_board_chess_promote)) },
            confirmButton = {
                Row {
                    for (t in listOf(Piece.QUEEN, Piece.ROOK, Piece.BISHOP, Piece.KNIGHT)) TextButton(onClick = {
                        promo = null
                        c.play(cellMove(mv[0].toInt(), mv[1].toInt(), t))
                    }) { Text(CHESS_GLYPHS[t].toString() + VS, fontSize = 28.sp) }
                }
            },
        )
    }
    BoardLayout(Surface.SLATE, 1f, {
        DuelBar(c, turn, capB.ifEmpty { stringResource(R.string.gt_white) }, capW.ifEmpty { stringResource(R.string.gt_black) })
    }) {
        Canvas(Modifier.fillMaxSize().gridTap(8, 8, desc = boardDesc(stringResource(R.string.gt_white), s.pos.board.count { it > 0 }, stringResource(R.string.gt_black), s.pos.board.count { it < 0 }, c)) { x, y ->
            val k = y * 8 + x
            val cell = cells[if (flip) 63 - k else k]
            val mv = cell.move
            if (mv != null && mv[2].toInt() != 0) promo = mv
            else if (cell.tappable) c.onCell(cell)
        }) {
            val st = size.width / 8
            for (d in 0 until 64) {
                val k = if (flip) 63 - d else d
                val sq = (7 - k / 8) * 8 + k % 8
                val x = d % 8 * st; val y = d / 8 * st
                val dark = (sq / 8 + sq % 8) % 2 == 0
                drawRect(if (dark) tone(Color(0xFFB58863), Color(0xFF1C1F22)) else tone(Color(0xFFF0D9B5), Color(0xFF3A3F45)), Offset(x, y), Size(st + 1, st + 1))
                val cell = cells[k]
                if (sq == s.last || sq == s.lastFrom) drawRect(Color(0x77CDD26A), Offset(x, y), Size(st, st))
                if (cell.picked(c.sel)) drawRect(Color(0xAA7FA650), Offset(x, y), Size(st, st))
                val v = s.pos.board[sq]
                val o = Offset(x + st / 2, y + st / 2)
                if (checked && abs(v) == Piece.KING && (v > 0) == s.pos.whiteToMove)
                    drawCircle(Brush.radialGradient(listOf(Color(0xFFFF2020), Color(0x00FF2020)), o, st * 0.62f), st * 0.62f, o)
                val t = if (sq == s.last) 0.8f + 0.2f * p.value else 1f
                drawChessPiece(m, v, o, st * 0.84f * t)
                if (cell.move != null) {
                    if (v == 0) drawHintDot(o, st * 0.15f, tone(Color(0x99306020), Color(0xCC7FD26A)))
                    else drawCircle(tone(Color(0x99306020), Color(0xCC7FD26A)), st * 0.45f, o, style = Stroke(st * 0.08f))
                }
                if (d % 8 == 0) centeredText(m, "${sq / 8 + 1}", Offset(x + st * 0.11f, y + st * 0.15f), st * 0.17f, if (dark) tone(Color(0xFFF0D9B5), Color(0xFF3A3F45)) else tone(Color(0xFFB58863), Color(0xFF1C1F22)))
                if (d / 8 == 7) centeredText(m, "abcdefgh"[sq % 8].toString(), Offset(x + st * 0.89f, y + st * 0.86f), st * 0.17f, if (dark) tone(Color(0xFFF0D9B5), Color(0xFF3A3F45)) else tone(Color(0xFFB58863), Color(0xFF1C1F22)))
            }
        }
    }
}

// ───────────── 해전 ─────────────

private const val BS_N = 10
private val BS_LEN = intArrayOf(5, 4, 3, 3, 2)

private fun DrawScope.seaGrid(radar: Boolean) {
    if (size.width <= 0f) return
    val st = size.width / BS_N
    drawRoundRect(
        if (radar) Brush.radialGradient(listOf(Color(0xFF12503A), Color(0xFF06281E)), radius = size.width * 0.8f)
        else Brush.verticalGradient(listOf(tone(Color(0xFF1A6FB0), Color(0xFF0D2A45)), tone(Color(0xFF0D4A80), Color(0xFF081C30)))),
        size = size, cornerRadius = CornerRadius(st * 0.2f),
    )
    val g = if (radar) Color(0x4453E89B) else Color(0x33FFFFFF)
    for (i in 1 until BS_N) {
        drawLine(g, Offset(st * i, 0f), Offset(st * i, size.height), 1f)
        drawLine(g, Offset(0f, st * i), Offset(size.width, st * i), 1f)
    }
    if (radar) for (k in 1..3) drawCircle(Color(0x3353E89B), size.width * k / 6.5f, center, style = Stroke(1.5f))
}

/** 판 가장자리 칸 안쪽에 A~J, 1~10 좌표를 쓴다. */
private fun DrawScope.coordLabels(m: TextMeasurer) {
    if (size.width <= 0f) return
    val st = size.width / BS_N
    for (k in 0 until BS_N) {
        centeredText(m, "ABCDEFGHIJ"[k].toString(), Offset(k * st + st / 2, st * 0.16f), st * 0.24f, Color(0xDDFFFFFF), outline = Color(0xAA000000))
        centeredText(m, "${k + 1}", Offset(st * 0.16f, k * st + st / 2), st * 0.24f, Color(0xDDFFFFFF), outline = Color(0xAA000000))
    }
}

private fun DrawScope.shotMark(i: Int, st: Float, shot: Int, t: Float) {
    val o = Offset(i % BS_N * st + st / 2, i / BS_N * st + st / 2)
    if (shot == 2) {
        // 애니메이션 첫 프레임은 t 가 0 이다. 반지름 0 인 RadialGradient 는 예외를 던진다.
        val r = st * 0.42f * t
        if (r <= 0f) return
        drawCircle(Brush.radialGradient(listOf(Color(0xFFFFE27A), Color(0xFFFF7A1A), Color(0xFFD32020)), o, r), r, o)
        drawLine(Color(0xFF3A0A0A), o - Offset(r * 0.55f, r * 0.55f), o + Offset(r * 0.55f, r * 0.55f), st * 0.08f, StrokeCap.Round)
        drawLine(Color(0xFF3A0A0A), o + Offset(r * 0.55f, -r * 0.55f), o + Offset(-r * 0.55f, r * 0.55f), st * 0.08f, StrokeCap.Round)
    } else if (shot == 1) {
        drawCircle(Color(0xCCFFFFFF), st * 0.18f * t, o)
        drawCircle(Color(0x66FFFFFF), st * 0.3f * t, o, style = Stroke(st * 0.04f))
    }
}

private fun DrawScope.fleetShips(ships: IntArray) {
    val st = size.width / BS_N
    for (i in 0 until BS_N * BS_N) if (ships[i] != 0) {
        val x = i % BS_N * st; val y = i / BS_N * st
        val v = ships[i]
        val left = i % BS_N > 0 && ships[i - 1] == v
        val right = i % BS_N < BS_N - 1 && ships[i + 1] == v
        val up = i / BS_N > 0 && ships[i - BS_N] == v
        val down = i / BS_N < BS_N - 1 && ships[i + BS_N] == v
        val pad = st * 0.13f
        val l = if (left) 0f else pad; val r = if (right) 0f else pad
        val t = if (up) 0f else pad; val b = if (down) 0f else pad
        drawRoundRect(
            Brush.verticalGradient(listOf(Color(0xFFB8C2CC), Color(0xFF6E7B88)), y, y + st),
            Offset(x + l, y + t), Size(st - l - r, st - t - b),
            CornerRadius(if (left || right || up || down) st * 0.08f else st * 0.3f),
        )
    }
}

@Composable
internal fun BattleshipSkin(s: BsState, ui: Ui, c: TableCtx) {
    val me = c.me.coerceIn(0, 1)
    val placing = s.placed[0] < 5 || s.placed[1] < 5
    val fleetSec = ui.sec(Msg.FLEET)!!.cells
    val p = moveProgress(c.moveCount, 300)
    val shipsCells = 17
    val labels = rememberTextMeasurer(48)
    Table(Surface.SEA) {
        Column(Modifier.fillMaxSize()) {
            val turn = if (placing) (if (s.placed[0] < 5) 0 else 1) else s.turn
            if (placing) {
                val left = s.placed[me]
                val horizontal = c.sel and 1L == 0L
                val toggle = ui.actions().firstOrNull()
                val myTurn = turn == me
                var pending by remember(c.moveCount) { mutableStateOf(-1) }
                var misfit by remember(c.moveCount) { mutableStateOf(false) }
                val hint = when {
                    left >= 5 || !myTurn -> stringResource(R.string.gt_wait_enemy_fleet)
                    misfit -> stringResource(R.string.ngx_board_bs_misfit)
                    pending >= 0 -> stringResource(R.string.ngx_board_bs_tap_confirm)
                    else -> stringResource(R.string.gt_place_ship, BS_LEN[left])
                }
                Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Tag(hint, Modifier.weight(1f), size = 15)
                    GameBtn(stringResource(if (horizontal) R.string.gt_horizontal else R.string.gt_vertical), enabled = toggle != null, color = Gk.SeaLight) { toggle?.let(c.onCell) }
                }
                FitBox(1f, Modifier.weight(1f).fillMaxWidth().padding(8.dp)) {
                    Canvas(Modifier.fillMaxSize().gridTap(BS_N, BS_N, desc = hint) { x, y ->
                        val i = y * BS_N + x
                        val cell = fleetSec[i]
                        if (myTurn && left < 5) {
                            if (!cell.tappable) {
                                misfit = true
                                pending = -1
                            } else if (pending == i) c.onCell(cell)
                            else {
                                misfit = false
                                pending = i
                            }
                        }
                    }) {
                        seaGrid(false)
                        fleetShips(s.ships[me])
                        coordLabels(labels)
                        if (pending >= 0 && left < 5) {
                            val st = size.width / BS_N
                            val col = if (fleetSec[pending].tappable) Color(0x8843C463) else Color(0x88EF4444)
                            for (k in 0 until BS_LEN[left]) {
                                val i = if (horizontal) pending + k else pending + k * BS_N
                                if (i >= 100 || (horizontal && i / BS_N != pending / BS_N)) break
                                drawRoundRect(col, Offset(i % BS_N * st, i / BS_N * st), Size(st, st), CornerRadius(st * 0.15f))
                            }
                        }
                    }
                }
            } else {
                val radar = ui.sec(Msg.ENEMY)!!.cells
                val enemy = 1 - me
                val hits = s.shots[enemy].count { it == 2 }
                val hurt = s.shots[me].count { it == 2 }
                DuelBar(c, turn, stringResource(R.string.gt_hits_of, if (me == 0) hits else hurt, shipsCells), stringResource(R.string.gt_hits_of, if (me == 1) hits else hurt, shipsCells))
                val sunk = (1..BS_LEN.size).filter { id -> (0 until 100).none { s.ships[enemy][it] == id && s.shots[enemy][it] != 2 } }
                val sunkShips = IntArray(100) { if (s.ships[enemy][it] in sunk) s.ships[enemy][it] else 0 }
                Row(Modifier.padding(start = 10.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Tag(stringResource(R.string.gt_enemy_sea))
                    BS_LEN.forEachIndexed { k, len ->
                        val gone = (k + 1) in sunk
                        Tag(if (gone) "✕$len" else "$len", color = if (gone) Color(0x99D32020) else Color(0x66000000))
                    }
                }
                FitBox(1f, Modifier.weight(1.75f).fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp)) {
                    Canvas(Modifier.fillMaxSize().gridTap(BS_N, BS_N, desc = stringResource(R.string.ngx_board_bs_radar_desc, hits, shipsCells, c.legal.size)) { x, y -> radar[y * BS_N + x].takeIf { it.tappable }?.let(c.onCell) }) {
                        seaGrid(true)
                        fleetShips(sunkShips)
                        val st = size.width / BS_N
                        for (i in 0 until 100) shotMark(i, st, s.shots[enemy][i], if (i == s.last) p.value else 1f)
                        coordLabels(labels)
                    }
                }
                Tag(stringResource(R.string.gt_my_fleet), Modifier.padding(start = 10.dp))
                FitBox(1f, Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp)) {
                    Canvas(Modifier.fillMaxSize()) {
                        seaGrid(false)
                        fleetShips(s.ships[me])
                        val st = size.width / BS_N
                        for (i in 0 until 100) shotMark(i, st, s.shots[me][i], if (i == s.last) p.value else 1f)
                    }
                }
            }
        }
    }
}

