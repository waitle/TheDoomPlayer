@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.magicconch.survival.game.nest

import com.magicconch.survival.ui.AppLook
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import com.magicconch.survival.ui.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicconch.survival.R
import com.magicconch.survival.game.centeredText
import com.magicconch.survival.game.moveProgress
import kotlinx.coroutines.delay
import kotlin.math.max
import kotlin.math.min

/** 점수만 있는 자리 줄. */
@Composable
private fun ScoreRow(c: TableCtx, n: Int, turn: Int = -1, out: (Int) -> Boolean = { false }, sub: @Composable (Int) -> String?) {
    FlowRow(
        Modifier.fillMaxWidth().padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (p in 0 until n) SeatChip(p, c.name(p), c.live && (turn == p), sub = sub(p), out = out(p), selected = p == c.me && turn < 0)
    }
}

/** 방향 버튼. [order] 는 셀 순서의 글자. */
@Composable
private fun DPad(cells: List<UCell>, c: TableCtx) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        fun at(t: String) = cells.firstOrNull { it.text == t }
        @Composable
        fun key(t: String) {
            val cell = at(t)
            GameBtn(t, Modifier.width(72.dp), color = Gk.SeaLight, enabled = cell?.tappable == true, big = true) { cell?.let(c.onCell) }
        }
        key("↑")
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { key("←"); key("↓"); key("→") }
    }
}

// ───────────── 스네이크 ─────────────

@Composable
internal fun SnakeSkin(s: SnState, ui: Ui, c: TableCtx) {
    val w = 12
    val arrows = ui.sections[1].cells
    val p = moveProgress(c.moveCount, 140)
    val m = rememberTextMeasurer(8)
    val boardDesc = stringResource(R.string.ngx_party_snake_board, s.snakes[c.me.coerceIn(0, s.n - 1)].size)
    Table(Surface.NIGHT) {
        Column(Modifier.fillMaxSize()) {
            ScoreRow(c, s.n, s.turn, { s.alive and (1 shl it) == 0 }) { stringResource(R.string.gt_length, s.snakes[it].size) }
            FitBox(1f, Modifier.weight(1f).fillMaxWidth().padding(6.dp)) {
                Canvas(Modifier.fillMaxSize().semantics { contentDescription = boardDesc }.swipe { d ->
                    // 밀기 0←1→2↑3↓ → 규칙 0↑1→2↓3←
                    val g = intArrayOf(3, 1, 0, 2)[d]
                    arrows[g].takeIf { it.tappable }?.let(c.onCell)
                }) {
                    val st = size.width / w
                    drawRoundRect(Color(0xFF0B1320), size = size, cornerRadius = CornerRadius(st * 0.3f))
                    for (y in 0 until w) for (x in 0 until w) if ((x + y) % 2 == 0)
                        drawRect(Color(0xFF111C2E), Offset(x * st, y * st), Size(st, st))
                    s.food.forEach { f ->
                        if (f < 0) return@forEach
                        val o = Offset(f % w * st + st / 2, f / w * st + st / 2)
                        centeredText(m, "🍎", o, st * 0.8f, Color.White)
                    }
                    for (q in 0 until s.n) {
                        val dead = s.alive and (1 shl q) == 0
                        val col = if (dead) Color(0xFF5A5A5A) else Gk.seat(q)
                        val body = s.snakes[q]
                        for (i in body.indices.reversed()) {
                            val o = Offset(body[i] % w * st + st / 2, body[i] / w * st + st / 2)
                            if (i + 1 < body.size) {
                                val b = Offset(body[i + 1] % w * st + st / 2, body[i + 1] / w * st + st / 2)
                                drawLine(col.darker(0.8f), o, b, st * 0.68f, StrokeCap.Round)
                            }
                            if (i == 0) {
                                val r = st * 0.44f * (if (q == s.turn || !c.live) 1f else 0.95f + 0.05f * p.value)
                                drawCircle(col, r, o)
                                val prev = if (body.size > 1) Offset(body[1] % w * st + st / 2, body[1] / w * st + st / 2) else o - Offset(0f, 1f)
                                val dir = o - prev
                                val len = max(1f, dir.getDistance())
                                val fx = dir.x / len; val fy = dir.y / len
                                val e1 = o + Offset(fx * r * 0.35f - fy * r * 0.42f, fy * r * 0.35f + fx * r * 0.42f)
                                val e2 = o + Offset(fx * r * 0.35f + fy * r * 0.42f, fy * r * 0.35f - fx * r * 0.42f)
                                drawCircle(Color.White, r * 0.26f, e1); drawCircle(Color.White, r * 0.26f, e2)
                                drawCircle(Color.Black, r * 0.13f, e1 + Offset(fx * r * 0.08f, fy * r * 0.08f))
                                drawCircle(Color.Black, r * 0.13f, e2 + Offset(fx * r * 0.08f, fy * r * 0.08f))
                            }
                        }
                    }
                    if (s.crashed) {
                        if (s.last >= 0) centeredText(m, "✖", Offset(s.last % w * st + st / 2, s.last / w * st + st / 2), st * 0.9f, Gk.Bad)
                        else drawRoundRect(Gk.Bad, size = size, cornerRadius = CornerRadius(st * 0.3f), style = Stroke(st * 0.2f))
                    }
                }
            }
            DPad(arrows, c)
        }
    }
}

// ───────────── 2048 대결 ─────────────

internal fun tile2048(e: Int): Pair<Color, Color> {
    val p = tile2048Light(e)
    if (!AppLook.black) return p
    // 완전 검정 화면에서는 칸을 채우지 않고 이 색으로 테두리만 긋는다(fillOrOutline). 글자는 테두리와 같은 색.
    return when (e) {
        0 -> Color(0xFF3A3A3A) to Color.Transparent
        1, 2 -> Color(0xFFB8AFA5) to Color(0xFFEEE4DA)
        else -> p.first to p.first.copy(alpha = 1f)
    }
}

private fun tile2048Light(e: Int): Pair<Color, Color> = when (e) {
    0 -> Color(0xFFCDC1B4) to Color.Transparent
    1 -> Color(0xFFEEE4DA) to Color(0xFF776E65)
    2 -> Color(0xFFEDE0C8) to Color(0xFF776E65)
    3 -> Color(0xFFF2B179) to Color.White
    4 -> Color(0xFFF59563) to Color.White
    5 -> Color(0xFFF67C5F) to Color.White
    6 -> Color(0xFFF65E3B) to Color.White
    7 -> Color(0xFFEDCF72) to Color(0xFF5A4A1A)
    8 -> Color(0xFFEDCC61) to Color(0xFF5A4A1A)
    9 -> Color(0xFFEDC850) to Color(0xFF5A4A1A)
    10 -> Color(0xFFEDC53F) to Color(0xFF5A4A1A)
    11 -> Color(0xFFEDC22E) to Color(0xFF5A4A1A)
    else -> Color(0xFF3C3A32) to Color.White
}

@Composable
internal fun Race2048Skin(s: QgState, ui: Ui, c: TableCtx) {
    val me = c.me.coerceIn(0, s.n - 1)
    val b = s.board[me]
    val arrows = ui.sections[1].cells
    val m = rememberTextMeasurer(24)
    val p = moveProgress(s.count[me], 120)
    val prev = rememberPrevious(b)
    val boardDesc = stringResource(R.string.ngx_party_2048_board, 1 shl b.max())
    val dirs = listOf(R.string.ngx_party_dir_left, R.string.ngx_party_dir_right, R.string.ngx_party_dir_up, R.string.ngx_party_dir_down).map { stringResource(it) }
    Table(Surface.CREAM) {
        Column(Modifier.fillMaxSize()) {
            Tag(stringResource(R.string.gt_goal, 512), Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp), color = tone(Color(0xFF8F7A66), Color(0xFF3A342C)), size = 15)
            FlowRow(Modifier.fillMaxWidth().padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                for (q in 0 until s.n) ScoreBadge(c.name(q), s.score[q], q == me, s.dead and (1 shl q) != 0, stringResource(R.string.ngx_party_2048_max, 1 shl s.board[q].max()))
            }
            FitBox(1f, Modifier.weight(1f).fillMaxWidth().padding(10.dp)) {
                Canvas(Modifier.fillMaxSize().semantics { contentDescription = boardDesc }.swipe { d -> arrows[d].takeIf { it.tappable }?.let(c.onCell) }) {
                    val gap = size.width * 0.022f
                    val cell = (size.width - gap * 5) / 4
                    fillOrOutline(Color(0xFFBBADA0), Offset.Zero, size, CornerRadius(gap * 2))
                    for (i in 0 until 16) {
                        val e = b[i]
                        val (bg, fg) = tile2048(e)
                        val pop = e != prev.getOrElse(i) { 0 } && e != 0
                        val k = if (pop) 0.85f + 0.15f * p.value else 1f
                        val sz = cell * k
                        val x = gap + i % 4 * (cell + gap) + (cell - sz) / 2
                        val y = gap + i / 4 * (cell + gap) + (cell - sz) / 2
                        fillOrOutline(bg, Offset(x, y), Size(sz, sz), CornerRadius(gap))
                        if (e > 0) {
                            val t = "${1 shl e}"
                            centeredText(m, t, Offset(x + sz / 2, y + sz / 2), sz * (when (t.length) { 1, 2 -> 0.5f; 3 -> 0.4f; else -> 0.32f }), fg)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                arrows.forEachIndexed { d, a -> GameBtn(a.text, Modifier.width(64.dp).semantics { contentDescription = dirs[d] }, color = tone(Color(0xFF8F7A66), Color(0xFF3A342C)), textColor = Color.White, enabled = a.tappable) { c.onCell(a) } }
            }
        }
    }
}

@Composable
private fun ScoreBadge(name: String, score: Int, mine: Boolean, dead: Boolean, sub: String? = null) {
    Column(
        Modifier.clip(RoundedCornerShape(8.dp)).background(if (mine) tone(Color(0xFF8F7A66), Color(0xFF3A342C)) else tone(Color(0xFFBBADA0), Color(0xFF1E1E1E))).padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text((if (dead) "✕ " else "") + name, color = Color(0xFFF3E7CF), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text("$score", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        if (sub != null) Text(sub, color = Color(0xFFF3E7CF), fontSize = 11.sp, maxLines = 1)
    }
}

// ───────────── 과일 합치기 ─────────────

private val FRUIT_BG = listOf(
    Color(0xFFD81B60), Color(0xFFE53935), Color(0xFF7E57C2), Color(0xFFFB8C00), Color(0xFFD32F2F), Color(0xFFC0CA33), Color(0xFF2E7D32),
)

@Composable
internal fun FruitSkin(s: FmState, ui: Ui, c: TableCtx) {
    val me = c.me.coerceIn(0, s.n - 1)
    val w = 6; val h = 7
    val b = s.board[me]
    val drops = ui.sections[1].cells
    val next = ui.sections[0].title?.s?.removePrefix("▶ ").orEmpty()
    val m = rememberTextMeasurer(24)
    val boardDesc = stringResource(R.string.ngx_party_fruit_board, next)
    Table(Surface.DAWN) {
        Column(Modifier.fillMaxSize()) {
            ScoreRow(c, s.n, -1, { s.dead and (1 shl it) != 0 }) { q ->
                val top = s.board[q].max()
                stringResource(R.string.gt_score, s.score[q]) + if (top > 0) " " + FruitMerge.FRUIT[top - 1] else ""
            }
            Row(Modifier.fillMaxWidth().padding(4.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Tag(stringResource(R.string.gt_next), size = 15)
                Spacer(Modifier.width(8.dp))
                Text(next, fontSize = 34.sp)
                Spacer(Modifier.width(12.dp))
                Tag(stringResource(R.string.gt_goal_fruit, FruitMerge.FRUIT.last()), size = 13)
            }
            Text(FruitMerge.FRUIT.joinToString("›"), fontSize = 15.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            Text(stringResource(R.string.ngx_party_fruit_rule), color = tone(Color(0xFF3E2723), Color(0xFFB0A090)), fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp))
            FitBox(w / (h + 0.7f), Modifier.weight(1f).fillMaxWidth().padding(6.dp)) {
                Canvas(Modifier.fillMaxSize().gridTap(w, 1, desc = boardDesc) { x, _ -> drops[x].takeIf { it.tappable }?.let(c.onCell) }) {
                    val st = size.width / w
                    val top = st * 0.7f
                    drawRoundRect(Color(0x55FFFFFF), Offset(0f, top), Size(size.width, size.height - top), CornerRadius(st * 0.2f))
                    drawRoundRect(Color(0xFF6B4423), Offset(0f, top), Size(size.width, size.height - top), CornerRadius(st * 0.2f), style = Stroke(st * 0.06f))
                    for (x in 0 until w) {
                        val o = Offset(x * st + st / 2, top * 0.5f)
                        if (drops[x].tappable) centeredText(m, "▼", o, st * 0.42f, tone(Color(0xFF3E2723), Color(0xFFB0A090)))
                        else centeredText(m, "✕", o, st * 0.38f, Gk.Bad)
                    }
                    for (i in b.indices) {
                        val v = b[i]
                        if (v == 0) continue
                        val cx = i % w * st + st / 2
                        val cy = top + (h - 1 - i / w) * st + st / 2
                        val r = st * (0.3f + 0.025f * v)
                        drawCircle(Color(0x33000000), r, Offset(cx, cy + r * 0.1f))
                        drawCircle(FRUIT_BG[v - 1].copy(alpha = 0.32f), r, Offset(cx, cy))
                        centeredText(m, FruitMerge.FRUIT[v - 1], Offset(cx, cy), r * 1.35f, Color.White)
                    }
                }
            }
        }
    }
}

// ───────────── 타일 양 ─────────────

@Composable
internal fun SheepSkin(s: StState, ui: Ui, c: TableCtx) {
    val me = c.me.coerceIn(0, s.n - 1)
    val stacks = ui.sections[0].cells
    val tray = s.tray[me]
    val danger = tray.size >= TileSheep.TRAY - 1
    val trayDesc = stringResource(R.string.gt_tray, tray.size)
    Table(Surface.DAWN) {
        Column(Modifier.fillMaxSize()) {
            ScoreRow(c, s.n, -1, { s.dead and (1 shl it) != 0 }) { stringResource(R.string.gt_cleared, s.cleared[it]) }
            if (c.live && s.dead and (1 shl me) != 0) Tag(stringResource(R.string.ngx_party_out_wait), Modifier.align(Alignment.CenterHorizontally), color = Color(0xAAB71C1C))
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                val cw = min((maxWidth.value - 24) / 4f, (maxHeight.value - 12) / 2f / 1.25f).dp
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp), maxItemsInEachRow = 4) {
                    stacks.forEachIndexed { i, cell ->
                        val left = TileSheep.HEIGHT - s.taken[me][i]
                        Box(Modifier.size(cw, cw * 1.25f), contentAlignment = Alignment.TopCenter) {
                            for (k in (left - 1).coerceAtMost(4) downTo 1) Box(
                                Modifier.padding(top = (k * 5).dp).size(cw * 0.9f).clip(RoundedCornerShape(10.dp)).background(tone(Color(0xFFD7C9A7), Color(0xFF141414))).border(1.dp, tone(Color(0x55000000), Color(0x55FFFFFF)), RoundedCornerShape(10.dp)),
                            )
                            if (cell.text.isNotEmpty()) Box(
                                Modifier.size(cw * 0.9f).clip(RoundedCornerShape(10.dp)).background(tone(Color(0xFFFFF8E4), Color(0xFF1E1E1E))).border(2.dp, if (cell.tappable) Color(0xFF6B8E23) else tone(Color(0x55000000), Color(0x55FFFFFF)), RoundedCornerShape(10.dp))
                                    .clickable(enabled = cell.tappable) { c.onCell(cell) },
                                contentAlignment = Alignment.Center,
                            ) { Text(cell.text, fontSize = (cw.value * 0.5f).sp) }
                        }
                    }
                }
            }
            Tag(stringResource(R.string.gt_tray, tray.size), Modifier.align(Alignment.CenterHorizontally), color = if (danger) Gk.Bad else Color(0x88000000), size = 14)
            Row(Modifier.fillMaxWidth().padding(8.dp).semantics { contentDescription = trayDesc }.clip(RoundedCornerShape(12.dp)).background(tone(Color(0xFF6B4423), Color(0xFF0E0E0E))).border(if (danger) 3.dp else 0.dp, if (danger) Gk.Bad else Color.Transparent, RoundedCornerShape(12.dp)).padding(5.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (i in 0 until TileSheep.TRAY) Box(
                    Modifier.weight(1f).height(46.dp).clip(RoundedCornerShape(8.dp)).background(if (i < tray.size) tone(Color(0xFFFFF8E4), Color(0xFF1E1E1E)) else Color(0x33000000)),
                    contentAlignment = Alignment.Center,
                ) { if (i < tray.size) Text(TileSheep.ICON[tray[i]], fontSize = 24.sp) }
            }
        }
    }
}

// ───────────── 숫자 폭탄 ─────────────

@Composable
internal fun BombSkin(s: NbState, ui: Ui, c: TableCtx) {
    val cells = ui.sections[0].cells
    val m = rememberTextMeasurer(24)
    val compact = LocalDensity.current.fontScale > 1.2f || LocalConfiguration.current.screenHeightDp < 600
    val boom = s.boomSeat >= 0
    val rangeDesc = stringResource(R.string.gt_range, s.lo + 1, s.hi - 1)
    Table(Surface.SLATE) {
        Column(Modifier.fillMaxSize()) {
            ScoreRow(c, s.n, NumberBomb.turn(s), { s.alive and (1 shl it) == 0 }) { null }
            Column(Modifier.fillMaxWidth().padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (!compact) Text("💣", fontSize = 40.sp, modifier = Modifier.padding(bottom = 2.dp))
                Text(stringResource(R.string.gt_range, s.lo + 1, s.hi - 1), color = Gk.Gold, fontSize = 30.sp, fontWeight = FontWeight.Black)
                if (boom) Tag(stringResource(R.string.ngx_party_bomb_boom, c.name(s.boomSeat), s.last), color = Gk.Bad, size = 14)
                else if (s.last > 0) Text(stringResource(R.string.gt_last_guess, s.last), color = Gk.OnDarkDim, fontSize = 14.sp)
                Text(stringResource(R.string.ngx_party_bomb_hint, s.round + 1), color = Gk.OnDarkDim, fontSize = 12.sp, textAlign = TextAlign.Center)
            }
            FitBox(1f, Modifier.weight(1f).fillMaxWidth().padding(8.dp)) {
                Canvas(Modifier.fillMaxSize().gridTap(10, 10, desc = rangeDesc) { x, y -> cells[y * 10 + x].takeIf { it.tappable }?.let(c.onCell) }) {
                    val st = size.width / 10
                    for (i in 0 until 100) {
                        val g = i + 1
                        val inside = g > s.lo && g < s.hi
                        val x = i % 10 * st; val y = i / 10 * st
                        val cell = cells[i]
                        drawRoundRect(
                            if (inside) (if (cell.tappable) Color(0xFF3B6EA5) else Color(0xFF34495E)) else Color(0xFF20262C),
                            Offset(x + st * 0.04f, y + st * 0.04f), Size(st * 0.92f, st * 0.92f), CornerRadius(st * 0.12f),
                        )
                        if (g == s.last && boom) drawRoundRect(Gk.Bad, Offset(x + st * 0.04f, y + st * 0.04f), Size(st * 0.92f, st * 0.92f), CornerRadius(st * 0.12f))
                        if (g == s.last) drawRoundRect(Gk.Bad, Offset(x + st * 0.04f, y + st * 0.04f), Size(st * 0.92f, st * 0.92f), CornerRadius(st * 0.12f), style = Stroke(st * 0.07f))
                        centeredText(m, "$g", Offset(x + st / 2, y + st / 2), st * 0.42f, if (inside) Color.White else Color(0x55FFFFFF))
                    }
                }
            }
        }
    }
}

// ───────────── 24 ─────────────

private fun opLabel(t: String, a: String, b: String) = t.replace("a", " $a ").replace("b", " $b ").trim()

@Composable
internal fun TwentyFourSkin(s: TfState, ui: Ui, c: TableCtx) {
    val nums = ui.sections[0].cells
    val ops = ui.sections[1].cells
    val chosen = nums.indices.filter { nums[it].picked(c.sel) }
    val longOps = chosen.size == 2 && chosen.any { nums[it].text.length > 3 }
    val over = s.result != Board.ONGOING
    val answer = remember(over) { if (over) TwentyFour.solution(s) else null }
    Table(Surface.NIGHT) {
        Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("🎯 24", color = Gk.Gold, fontSize = 34.sp, fontWeight = FontWeight.Black, modifier = Modifier.align(Alignment.CenterHorizontally))
            ScoreRow(c, s.n) { q -> "${s.hand[q].size / 2}/4" }
            Text(stringResource(R.string.ngx_party_24_hint), color = Gk.OnDarkDim, fontSize = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val w = min((maxWidth.value - 18) / 2f, (maxHeight.value - 12) / 2f / 1.2f).dp
                val density = LocalDensity.current
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(10.dp), maxItemsInEachRow = 2) {
                    nums.forEach { cell ->
                        val sel = cell.picked(c.sel)
                        Box(
                            Modifier.size(w, w * 1.2f).semantics { selected = sel }.clip(RoundedCornerShape(16.dp))
                                .background(if (sel) Gk.Gold else Gk.Paper)
                                .border(3.dp, if (sel) Color.White else Gk.PaperEdge, RoundedCornerShape(16.dp))
                                .clickable(enabled = cell.tappable) { c.onCell(cell) },
                            contentAlignment = Alignment.Center,
                        ) { Text(cell.text, color = if (sel) Color(0xFF1A1A1A) else Gk.Ink, fontSize = with(density) { (w * (if (cell.text.length > 3) 0.26f else 0.46f)).toSp() }, fontWeight = FontWeight.Black, maxLines = 1) }
                    }
                }
            }
            if (answer != null) Tag(stringResource(R.string.ngx_party_tf_solution, answer), Modifier.align(Alignment.CenterHorizontally), color = Gk.Gold, fg = Color(0xFF1A1A1A), size = 16)
            if (longOps) Tag(stringResource(R.string.ngx_party_24_ab, nums[chosen[0]].text, nums[chosen[1]].text), Modifier.align(Alignment.CenterHorizontally), size = 15)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(6.dp), maxItemsInEachRow = 3) {
                ops.forEach { o ->
                    if (o.text == "↺") GameBtn(stringResource(R.string.gt_restart), color = Gk.Warn, enabled = o.tappable) { c.onCell(o) }
                    else if (o.text == "↶") GameBtn(stringResource(R.string.ngx_party_tf_undo), color = Gk.Warn, enabled = o.tappable) { c.onCell(o) }
                    else if (chosen.size == 2) GameBtn(if (longOps) o.text else opLabel(o.text, nums[chosen[0]].text, nums[chosen[1]].text), Modifier.width(108.dp), color = Gk.SeaLight, enabled = o.tappable) { c.onCell(o) }
                    else GameBtn(o.text.replace("a", "□").replace("b", "■"), Modifier.width(108.dp), color = Gk.SeaLight, enabled = false) {}
                }
            }
        }
    }
}

// ───────────── 지뢰 찾기 대결 ─────────────

internal val MINE_NUM_DARK = listOf(
    Color(0xFF64B5F6), Color(0xFF81C784), Color(0xFFEF5350), Color(0xFF9FA8DA),
    Color(0xFFD7A0A0), Color(0xFF4DD0E1), Color(0xFFE0E0E0), Color(0xFFBDBDBD),
)
private val MINE_NUM get() = if (AppLook.black) MINE_NUM_DARK else MINE_NUM_LIGHT
private val MINE_NUM_LIGHT = listOf(
    Color(0xFF1565C0), Color(0xFF2E7D32), Color(0xFFC62828), Color(0xFF283593),
    Color(0xFF6D4C41), Color(0xFF00838F), Color(0xFF212121), Color(0xFF757575),
)

/** 튀어나온 칸(아직 안 연 칸). */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawRaisedCell(x: Float, y: Float, st: Float) {
    // 완전 검정 화면: 입체 대신 검정 칸 + 밝은 테두리. 열린 칸(테두리 없음)과 구분된다.
    if (AppLook.black) { fillOrOutline(Color.Black, Offset(x, y), Size(st, st), CornerRadius(st * 0.08f), edge = Color(0xFF8A96A3)); return }
    val e = st * 0.09f
    drawRect(tone(Color(0xFFC7CED6), Color(0xFF2A2E33)), Offset(x, y), Size(st, st))
    drawRect(tone(Color(0xFFF2F5F8), Color(0xFF4A5058)), Offset(x, y), Size(st, e))
    drawRect(tone(Color(0xFFF2F5F8), Color(0xFF4A5058)), Offset(x, y), Size(e, st))
    drawRect(tone(Color(0xFF7D8894), Color(0xFF15181B)), Offset(x, y + st - e), Size(st, e))
    drawRect(tone(Color(0xFF7D8894), Color(0xFF15181B)), Offset(x + st - e, y), Size(e, st))
}

/** 깃발. */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawFlag(o: Offset, st: Float) {
    drawLine(tone(Color(0xFF212121), Color(0xFFBDBDBD)), o + Offset(0f, -st * 0.28f), o + Offset(0f, st * 0.26f), st * 0.06f)
    val p = androidx.compose.ui.graphics.Path().apply {
        moveTo(o.x, o.y - st * 0.3f); lineTo(o.x - st * 0.28f, o.y - st * 0.13f); lineTo(o.x, o.y + st * 0.02f); close()
    }
    drawPath(p, Color(0xFFD32F2F))
    drawRect(tone(Color(0xFF212121), Color(0xFFBDBDBD)), Offset(o.x - st * 0.16f, o.y + st * 0.24f), Size(st * 0.32f, st * 0.06f))
}

/** 지뢰. */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawMine(o: Offset, st: Float) {
    val r = st * 0.24f
    for (a in 0 until 4) {
        val rad = Math.toRadians(a * 45.0)
        val d = Offset((Math.cos(rad) * r * 1.45f).toFloat(), (Math.sin(rad) * r * 1.45f).toFloat())
        drawLine(tone(Color(0xFF111111), Color(0xFFE0E0E0)), o - d, o + d, st * 0.05f)
    }
    drawCircle(tone(Color(0xFF111111), Color(0xFFE0E0E0)), r, o)
    drawCircle(Color.White, r * 0.26f, o - Offset(r * 0.35f, r * 0.35f))
}

@Composable
internal fun MineRaceSkin(s: MnState, ui: Ui, c: TableCtx) {
    val me = c.me.coerceIn(0, s.n - 1)
    val w = 9
    val cells = ui.sections[0].cells
    var flagMode by rememberSaveable { mutableStateOf(false) }
    val m = rememberTextMeasurer(24)
    val safe = w * w - s.mines.count { it }
    val flags = s.flag[me].indices.count { s.flag[me][it] && !s.shown[me][it] }
    val minesLeft = s.mines.count { it } - flags
    val boardDesc = stringResource(R.string.ngx_party_mine_board, s.shown[me].indices.count { s.shown[me][it] && !s.mines[it] }, safe, minesLeft)
    Table(Surface.SLATE) {
        Column(Modifier.fillMaxSize()) {
            ScoreRow(c, s.n, -1, { s.dead and (1 shl it) != 0 }) { q ->
                val open = s.shown[q].indices.count { s.shown[q][it] && !s.mines[it] }
                stringResource(R.string.gt_opened_of, open, safe)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Tag("💣 $minesLeft", size = 18, color = Color(0xFF111111), fg = Color(0xFFFF5252))
                Row(Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0x44000000))) {
                    GameBtn(stringResource(R.string.gt_open), color = if (!flagMode) Gk.Gold else Color.Transparent, textColor = if (!flagMode) Color.Black else Gk.OnDark) { flagMode = false }
                    GameBtn("⚑ " + stringResource(R.string.gt_flag), color = if (flagMode) Gk.Bad else Color.Transparent, textColor = Color.White) { flagMode = true }
                }
            }
            FitBox(1f, Modifier.weight(1f).fillMaxWidth().padding(2.dp)) {
                Canvas(
                    Modifier.fillMaxSize().gridTap(w, w, desc = boardDesc, onLong = { x, y ->
                        val i = y * w + x
                        if (cells[i].tappable) c.play(cellMove(i, 1))
                    }) { x, y ->
                        val i = y * w + x
                        if (!cells[i].tappable) return@gridTap
                        if (cells[i].text == "⚑" || flagMode) c.play(cellMove(i, 1)) else c.play(cellMove(i))
                    },
                ) {
                    val st = size.width / w
                    for (i in 0 until w * w) {
                        val x = i % w * st; val y = i / w * st
                        val o = Offset(x + st / 2, y + st / 2)
                        val cell = cells[i]
                        if (s.shown[me][i]) {
                            drawRect(if (s.mines[i]) Color(0xFFE53935) else tone(Color(0xFFE4E8EC), Color(0xFF0C0D0F)), Offset(x, y), Size(st, st))
                            drawRect(tone(Color(0x33000000), Color(0x33FFFFFF)), Offset(x, y), Size(st, st), style = Stroke(1f))
                            if (s.mines[i]) drawMine(o, st)
                            else cell.text.toIntOrNull()?.let { n -> centeredText(m, "$n", o, st * 0.62f, MINE_NUM[(n - 1).coerceIn(0, 7)]) }
                        } else {
                            drawRaisedCell(x, y, st)
                            if (s.flag[me][i]) drawFlag(o, st)
                            else if (cell.text == "●") drawMine(o, st)
                        }
                    }
                }
            }
            if (cells.any { it.tappable }) Text(stringResource(R.string.gt_long_press_flag), color = Gk.OnDarkDim, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp))
        }
    }
}

// ───────────── 스도쿠 대결 ─────────────

@Composable
internal fun SudokuRaceSkin(s: SdState, ui: Ui, c: TableCtx) {
    val me = c.me.coerceIn(0, s.n - 1)
    val cur = s.cur[me]
    var picked by rememberSaveable { mutableIntStateOf(-1) }
    var wrong by rememberSaveable { mutableIntStateOf(-1) }
    var wrongDigit by rememberSaveable { mutableIntStateOf(0) }
    var locked by rememberSaveable { mutableStateOf(false) }
    var digitFirst by rememberSaveable { mutableStateOf(false) }
    var chosenDigit by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(locked) { if (locked) { delay(2000); locked = false } }
    val m = rememberTextMeasurer(40)
    val activeDigit = if (digitFirst && chosenDigit > 0 && cur.count { it == chosenDigit } < 9) chosenDigit else 0
    val pickedDigit = if (activeDigit != 0) activeDigit else picked.takeIf { it >= 0 }?.let { cur[it] } ?: 0
    fun place(at: Int, d: Int) {
        if (s.solution[at] == d) { wrong = -1; c.play(cellMove(at, d)) }
        else { wrong = at; wrongDigit = d; locked = true }
    }
    val total = s.given.count { !it }
    val boardDesc = if (picked >= 0) stringResource(R.string.ngx_party_sudoku_cell, picked / 9 + 1, picked % 9 + 1, cur[picked])
        else stringResource(R.string.ngx_party_sudoku_board, s.cur[me].indices.count { s.cur[me][it] != 0 && !s.given[it] } * 100 / max(1, total))
    Table(Surface.CREAM) {
        Column(Modifier.fillMaxSize()) {
            FlowRow(Modifier.fillMaxWidth().padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                for (q in 0 until s.n) {
                    val done = s.cur[q].indices.count { s.cur[q][it] != 0 && !s.given[it] }
                    ScoreBadge(c.name(q), done * 100 / max(1, total), q == me, false)
                }
            }
            FitBox(1f, Modifier.weight(1f).fillMaxWidth().padding(8.dp)) {
                Canvas(Modifier.fillMaxSize().gridTap(9, 9, desc = boardDesc) { x, y ->
                    val at = y * 9 + x
                    picked = at
                    if (activeDigit != 0 && cur[at] == 0 && c.live && !locked) place(at, activeDigit) else wrong = -1
                }) {
                    val st = size.width / 9
                    drawRect(tone(Color(0xFFFFFDF6), Color(0xFF0A0A0A)), size = size)
                    if (picked >= 0) {
                        val px = picked % 9; val py = picked / 9
                        for (i in 0 until 81) if (i % 9 == px || i / 9 == py || (i % 9 / 3 == px / 3 && i / 9 / 3 == py / 3))
                            drawRect(Color(0x22215A9E), Offset(i % 9 * st, i / 9 * st), Size(st, st))
                    }
                    for (i in 0 until 81) {
                        val x = i % 9 * st; val y = i / 9 * st
                        val o = Offset(x + st / 2, y + st / 2)
                        if (cur[i] != 0 && cur[i] == pickedDigit) drawRect(Color(0x55F2C14E), Offset(x, y), Size(st, st))
                        if (i == picked) drawRect(Color(0x88F2C14E), Offset(x, y), Size(st, st))
                        if (i == wrong) {
                            drawRect(Color(0x55EF4444), Offset(x, y), Size(st, st))
                            centeredText(m, "$wrongDigit", o, st * 0.62f, Gk.Bad)
                        } else if (cur[i] != 0) centeredText(m, "${cur[i]}", o, st * 0.62f, if (s.given[i]) tone(Color(0xFF1B1B1B), Color(0xFFE6E6E6)) else tone(Color(0xFF1E5EB8), Color(0xFF64B5F6)))
                    }
                    for (k in 0..9) {
                        val thick = k % 3 == 0
                        val lw = if (thick) max(2f, st * 0.05f) else 1f
                        val col = if (thick) tone(Color(0xFF1B1B1B), Color(0xFFE6E6E6)) else tone(Color(0xFF9E9E9E), Color(0xFF3A3F45))
                        drawLine(col, Offset(k * st, 0f), Offset(k * st, size.height), lw)
                        drawLine(col, Offset(0f, k * st), Offset(size.width, k * st), lw)
                    }
                }
            }
            if (locked) Tag(stringResource(R.string.ngx_party_sudoku_wrong), Modifier.align(Alignment.CenterHorizontally), color = Gk.Bad)
            GameBtn(stringResource(if (digitFirst) R.string.ngx_party_sudoku_mode_digit else R.string.ngx_party_sudoku_mode_cell), Modifier.align(Alignment.CenterHorizontally).padding(bottom = 4.dp), color = tone(Color(0xFF8F7A66), Color(0xFF3A342C)), textColor = Color.White) {
                digitFirst = !digitFirst
                chosenDigit = 0
            }
            Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                for (d in 1..9) {
                    val done = cur.count { it == d } >= 9
                    val enabled = c.live && !done && (digitFirst || (!locked && picked >= 0 && cur[picked] == 0))
                    GameBtn("$d", Modifier.weight(1f), color = if (d == activeDigit) Gk.Gold else tone(Color(0xFF1E5EB8), Color(0xFF64B5F6)), enabled = enabled, big = true) {
                        if (digitFirst) chosenDigit = if (chosenDigit == d) 0 else d else place(picked, d)
                    }
                }
            }
        }
    }
}

// ───────────── 그림 맞히기 ─────────────

@Composable
internal fun DrawGuessSkin(s: DgState, ui: Ui, c: TableCtx) {
    val me = c.me.coerceIn(0, s.n - 1)
    val w = 10
    val live = s.result == Board.ONGOING
    val drawer = DrawGuess.drawer(s)
    val isDrawer = live && drawer == me
    val drawing = isDrawer && s.phase == 0
    val done = ui.act("✔")
    val guess = ui.sec(Msg.CHOOSE)?.cells.orEmpty()
    val curPixels by rememberUpdatedState(s.pixels)
    val onPlay by rememberUpdatedState(c.play)
    // 단계가 바뀐 직후의 터치는 이전 화면을 보고 누른 것이라 무시한다.
    var inputGuard by remember { mutableStateOf(true) }
    LaunchedEffect(s.round, s.phase) { inputGuard = true; delay(300); inputGuard = false }
    val canDraw by rememberUpdatedState(drawing && s.strokes < DrawGuess.MAX_STROKES && !inputGuard)
    val strokesLeft by rememberUpdatedState(DrawGuess.MAX_STROKES - s.strokes)
    val pending = remember { mutableStateListOf<Int>() }
    val boardDesc = stringResource(R.string.ngx_party_dg_board, s.pixels.count { it })
    Table(Surface.CREAM) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth > maxHeight
            val header: @Composable ColumnScope.() -> Unit = {
                ScoreRow(c, s.n, DrawGuess.turn(s)) { stringResource(R.string.gt_score, s.scores[it]) }
                if (s.lastSecret >= 0) Tag(
                    if (s.lastRight >= 0) stringResource(R.string.ngx_party_dg_last_right, DrawGuess.ICON[s.lastSecret], c.name(s.lastRight))
                    else stringResource(R.string.ngx_party_dg_last_none, DrawGuess.ICON[s.lastSecret]),
                    Modifier.align(Alignment.CenterHorizontally), color = tone(Color(0xFF8F7A66), Color(0xFF3A342C)),
                )
                Row(Modifier.fillMaxWidth().padding(4.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    if (isDrawer && s.phase == 1) Tag(stringResource(R.string.ngx_party_dg_guessing), color = tone(Color(0xFF8F7A66), Color(0xFF3A342C)), size = 16)
                    else if (isDrawer) {
                        Tag(stringResource(R.string.gt_secret), color = tone(Color(0xFF8F7A66), Color(0xFF3A342C)), size = 15)
                        Spacer(Modifier.width(8.dp))
                        Text(DrawGuess.ICON[DrawGuess.secret(s.seed, s.round)], fontSize = 38.sp)
                    } else Tag(stringResource(if (s.phase == 0) R.string.gt_being_drawn else R.string.gt_guess), color = tone(Color(0xFF8F7A66), Color(0xFF3A342C)), size = 16)
                }
            }
            val boardView: @Composable (Modifier) -> Unit = { boardMod ->
                FitBox(1f, boardMod) {
                    Canvas(
                        Modifier.fillMaxSize().gridTap(w, w, desc = boardDesc) { x, y -> if (canDraw) onPlay(cellMove(y * w + x)) }
                            .pointerInput(Unit) {
                                var last = -1
                                var erase = false
                                fun cellAt(o: Offset): Int {
                                    val x = (o.x / size.width * w).toInt(); val y = (o.y / size.height * w).toInt()
                                    return if (o.x >= 0f && o.y >= 0f && x in 0 until w && y in 0 until w) y * w + x else -1
                                }
                                fun paint(i: Int) {
                                    if (i >= 0 && canDraw && i !in pending && pending.size < strokesLeft && curPixels[i] == erase) pending += i
                                }
                                fun line(from: Int, to: Int) {
                                    var x = from % w; var y = from / w
                                    val tx = to % w; val ty = to / w
                                    val dx = Math.abs(tx - x); val dy = -Math.abs(ty - y)
                                    val sx = if (x < tx) 1 else -1; val sy = if (y < ty) 1 else -1
                                    var err = dx + dy
                                    while (true) {
                                        paint(y * w + x)
                                        if (x == tx && y == ty) break
                                        val e = 2 * err
                                        if (e >= dy) { err += dy; x += sx }
                                        if (e <= dx) { err += dx; y += sy }
                                    }
                                }
                                fun flush() {
                                    if (pending.isNotEmpty()) onPlay(cellMove(200, *pending.toIntArray()))
                                    pending.clear()
                                }
                                detectDragGestures(
                                    onDragStart = { o -> val i = cellAt(o); pending.clear(); erase = i >= 0 && curPixels[i]; last = i; paint(i) },
                                    onDragEnd = { flush() },
                                    onDragCancel = { flush() },
                                ) { ch, _ ->
                                    val i = cellAt(ch.position)
                                    if (i >= 0 && i != last) { if (last >= 0) line(last, i) else paint(i); last = i }
                                }
                            },
                    ) {
                        val st = size.width / w
                        drawRoundRect(tone(Color.White, Color(0xFF0E0E0E)), size = size, cornerRadius = CornerRadius(st * 0.2f))
                        for (i in s.pixels.indices) if (s.pixels[i] != (i in pending)) drawRoundRect(tone(Color(0xFF263238), Color(0xFFE6E6E6)), Offset(i % w * st, i / w * st), Size(st, st), CornerRadius(st * 0.15f))
                        for (k in 1 until w) {
                            drawLine(tone(Color(0x22000000), Color(0x22FFFFFF)), Offset(k * st, 0f), Offset(k * st, size.height), 1f)
                            drawLine(tone(Color(0x22000000), Color(0x22FFFFFF)), Offset(0f, k * st), Offset(size.width, k * st), 1f)
                        }
                        drawRoundRect(tone(Color(0xFF8F7A66), Color(0xFF3A342C)), size = size, cornerRadius = CornerRadius(st * 0.2f), style = Stroke(st * 0.08f))
                    }
                }
            }
            val controls: @Composable () -> Unit = {
                if (drawing) Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Tag(stringResource(R.string.ngx_party_dg_cells, s.strokes + pending.size, DrawGuess.MAX_STROKES), Modifier.weight(1f), color = tone(Color(0xFF8F7A66), Color(0xFF3A342C)))
                    GameBtn(stringResource(R.string.gt_draw_done), color = Gk.Good, enabled = done?.tappable == true && !inputGuard) { done?.let(c.onCell) }
                }
                if (guess.isNotEmpty()) FlowRow(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp), maxItemsInEachRow = 3) {
                    guess.forEach { g ->
                        Box(
                            Modifier.size(84.dp, 62.dp).clip(RoundedCornerShape(12.dp)).background(if (g.tappable) tone(Color(0xFFFFF8E4), Color(0xFF1E1E1E)) else tone(Color(0x66FFF8E4), Color(0x661E1E1E)))
                                .border(2.dp, tone(Color(0xFF8F7A66), Color(0xFF3A342C)), RoundedCornerShape(12.dp)).clickable(enabled = g.tappable && !inputGuard) { c.onCell(g) },
                            contentAlignment = Alignment.Center,
                        ) { Text(g.text, fontSize = 32.sp) }
                    }
                }
            }
            if (wide) Row(Modifier.fillMaxSize()) {
                boardView(Modifier.weight(1f).fillMaxHeight().padding(8.dp))
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
                    header()
                    controls()
                }
            } else Column(Modifier.fillMaxSize()) {
                header()
                boardView(Modifier.weight(1f).fillMaxWidth().padding(8.dp))
                controls()
            }
        }
    }
}

// ───────────── 진실 게임 ─────────────

@Composable
internal fun TruthDareSkin(s: TdState, ui: Ui, c: TableCtx) {
    val prompt = ui.sections.getOrNull(1)?.title?.takeIf { it.code == Msg.TRUTH || it.code == Msg.DARE }
    val who = TruthDare.turn(s)
    val truth = ui.act("🙊"); val dare = ui.act("🔥"); val done = ui.act("✔"); val skip = ui.act("⏭")
    val p = moveProgress(c.moveCount, 320)
    val isDare = s.kind == 1
    Table(if (isDare) Surface.WOOD else Surface.NIGHT) {
        Column(Modifier.fillMaxSize().padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Tag(stringResource(R.string.ngx_party_round_of, minOf(s.round + 1, s.n * 2), s.n * 2), size = 14)
            Spacer(Modifier.height(8.dp))
            Text(if (who >= 0) c.name(who) else "", color = Gk.Gold, fontSize = 28.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 14.dp), contentAlignment = Alignment.Center) {
                val col = if (prompt == null) Color(0xFF39475E) else if (isDare) Color(0xFFD84315) else Color(0xFF3949AB)
                Box(
                    Modifier.fillMaxWidth(if (prompt == null) 0.72f else 0.75f + 0.25f * p.value).clip(RoundedCornerShape(24.dp)).background(Brush.verticalGradient(listOf(col.lighter(0.12f), col))).border(4.dp, Color.White, RoundedCornerShape(24.dp)).padding(26.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        if (prompt == null) Text("?", color = Color.White, fontSize = 92.sp, fontWeight = FontWeight.Black)
                        else {
                            Text(stringResource(if (isDare) R.string.gt_dare else R.string.gt_truth), color = if (isDare) Color.White else Gk.Gold, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Text(lbl(prompt), color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, lineHeight = 34.sp)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (truth != null) GameBtn("🙊 " + stringResource(R.string.gt_truth), Modifier.weight(1f), color = Color(0xFF3949AB), big = true) { c.onCell(truth) }
                if (dare != null) GameBtn("🔥 " + stringResource(R.string.gt_dare), Modifier.weight(1f), color = Color(0xFFD84315), big = true) { c.onCell(dare) }
                if (done != null) GameBtn(stringResource(R.string.gt_done), Modifier.weight(1f), color = Gk.Good, big = true) { c.onCell(done) }
                if (skip != null) GameBtn(stringResource(R.string.ngx_party_td_skip), Modifier.weight(1f), color = Gk.Warn, big = true) { c.onCell(skip) }
            }
        }
    }
}

// ───────────── 비행기 말판 ─────────────

/** 14×14 둘레 52칸. 0 이 왼쪽 위이고 시계 방향으로 돈다. */
private fun ring14(i: Int): Pair<Int, Int> = when {
    i < 13 -> i to 0
    i < 26 -> 13 to i - 13
    i < 39 -> 13 - (i - 26) to 13
    else -> 0 to 13 - (i - 39)
}

@Composable
internal fun FlightSkin(s: FcState, ui: Ui, c: TableCtx) {
    val me = c.me.coerceIn(0, s.n - 1)
    val step = if (s.n == 2) 26 else 13
    val mine = ui.sections.firstOrNull { it.title?.code == Msg.TURN && it.title.a == me }?.cells.orEmpty()
    val pass = ui.act("⏭")
    val m = rememberTextMeasurer(24)
    val p = moveProgress(c.moveCount, 300)
    val pr = moveProgress(c.moveCount, 380)
    val diceDesc = stringResource(R.string.ngx_party_flight_board, s.roll)
    val movedSeat = c.log.lastOrNull()?.seat ?: -1
    Table(Surface.DAWN) {
        Column(Modifier.fillMaxSize()) {
            ScoreRow(c, s.n, s.turn) { q -> stringResource(R.string.gt_home_count, s.planes[q].count { it == 56 }) }
            FitBox(1f, Modifier.weight(1f).fillMaxWidth().padding(6.dp)) {
                Canvas(Modifier.fillMaxSize().semantics { contentDescription = diceDesc }) {
                    val st = size.width / 14
                    drawRoundRect(tone(Color(0xFFFFF8E4), Color(0xFF1E1E1E)), size = size, cornerRadius = CornerRadius(st * 0.4f))
                    for (i in 0 until 52) {
                        val (x, y) = ring14(i)
                        val tint = Gk.seat(i % 4)
                        drawRoundRect(tint.copy(alpha = if (AppLook.black) 0.3f else 0.55f), Offset(x * st + st * 0.05f, y * st + st * 0.05f), Size(st * 0.9f, st * 0.9f), CornerRadius(st * 0.15f))
                    }
                    for (q in 0 until s.n) {
                        val start = q * step % 52
                        val (sx, sy) = ring14(start)
                        drawRoundRect(Gk.seat(q), Offset(sx * st, sy * st), Size(st, st), CornerRadius(st * 0.15f), style = Stroke(st * 0.12f))
                        val dx = if (sx == 0) 1 else -1; val dy = if (sy == 0) 1 else -1
                        for (k in 1..5) drawRoundRect(Gk.seat(q).copy(alpha = 0.7f), Offset((sx + dx * k) * st + st * 0.1f, (sy + dy * k) * st + st * 0.1f), Size(st * 0.8f, st * 0.8f), CornerRadius(st * 0.15f))
                        // 격납고: 안쪽 모서리에 대기 중인 비행기 수
                        val waiting = s.planes[q].count { it == -1 }
                        val hx = sx + dx * 3 + (if (dx > 0) 2 else -2); val hy = sy + dy
                        if (waiting > 0) centeredText(m, "✈×$waiting", Offset(hx * st + st / 2, hy * st + st / 2), st * 0.7f, Gk.seat(q).darker(0.7f))
                    }
                    drawCircle(tone(Color(0xFFFFE9A8), Color(0xFF2A2410)), st * 1.3f, center)
                    drawCircle(Color(0xFFB38B2E), st * 1.3f, center, style = Stroke(st * 0.08f))
                    for (q in 0 until s.n) s.planes[q].forEachIndexed { j, v ->
                        if (v == -1) return@forEachIndexed
                        val start = q * step % 52
                        val (sx, sy) = ring14(start)
                        val dx = if (sx == 0) 1 else -1; val dy = if (sy == 0) 1 else -1
                        val o = when {
                            v >= 56 -> center + Offset((j - 1.5f) * st * 0.45f, (q - 1.5f) * st * 0.45f)
                            v > 50 -> Offset((sx + dx * (v - 50)) * st + st / 2, (sy + dy * (v - 50)) * st + st / 2)
                            else -> { val (x, y) = ring14((start + v) % 52); Offset(x * st + st / 2, y * st + st / 2) }
                        }
                        val off = Offset((j - 1.5f) * st * 0.18f, (j - 1.5f) * st * 0.18f)
                        val r = st * (if (v >= 56) 0.2f else 0.36f) * (if (q == s.turn && c.live) 0.9f + 0.1f * p.value else 1f)
                        drawDisc(o + off, r, Gk.seat(q))
                        if (q == movedSeat && j == s.last) drawCircle(Gk.Gold, r * 1.3f, o + off, style = Stroke(st * 0.1f))
                        if (q == me && mine.getOrNull(j)?.tappable == true) drawCircle(Color.White, r * 1.25f, o + off, style = Stroke(st * 0.08f))
                        centeredText(m, "${j + 1}", o + off, r * 1.15f, Color.White)
                    }
                }
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Dice(s.roll.coerceIn(1, 6), 52.dp, pr) }
            }
            if (pass != null) Tag(stringResource(if (s.roll == 6 && s.sixes < 2) R.string.ngx_party_flight_stuck_again else R.string.ngx_party_flight_stuck), Modifier.align(Alignment.CenterHorizontally), color = Gk.Gold, fg = Color(0xFF1A1A1A), size = 16)
            else Tag(stringResource(R.string.gt_flight_hint), Modifier.align(Alignment.CenterHorizontally))
            if (s.sixes == 2 && c.live) Tag(stringResource(R.string.ngx_party_flight_third), Modifier.align(Alignment.CenterHorizontally), color = Gk.Warn)
            Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                mine.forEachIndexed { j, cell ->
                    val v = s.planes[me][j]
                    val label = "${j + 1}✈\n" + when { v == -1 -> "🏠"; v >= 56 -> "🏁"; v > 50 -> "L${v - 50}"; else -> "$v" }
                    GameBtn(label, Modifier.weight(1f).heightIn(min = 56.dp), color = Gk.seat(me), textColor = Color.White, enabled = cell.tappable, disabledColor = Gk.seat(me).copy(alpha = 0.45f), disabledTextColor = Color.White) { c.onCell(cell) }
                }
                if (pass != null) GameBtn(stringResource(R.string.gt_pass), Modifier.weight(1f).heightIn(min = 56.dp), color = Gk.Gold) { c.onCell(pass) }
            }
        }
    }
}

// ───────────── 부동산 레이스 ─────────────

/** 7×7 둘레 24칸. */
private fun ring7(i: Int): Pair<Int, Int> = when {
    i < 6 -> 6 - i to 6
    i < 12 -> 0 to 6 - (i - 6)
    i < 18 -> i - 12 to 0
    else -> 6 to i - 18
}

private val PR_SPECIAL = mapOf(0 to "🏁", 6 to "💸", 12 to "☕", 18 to "🎁")

@Composable
internal fun PropertySkin(s: PrState, ui: Ui, c: TableCtx) {
    val n = s.pos.size
    val acts = ui.actions()
    val m = rememberTextMeasurer(24)
    val pd = moveProgress(s.rolls, 420)
    Table(Surface.WOOD) {
        Column(Modifier.fillMaxSize()) {
            FitBox(1f, Modifier.weight(1f).fillMaxWidth().padding(6.dp)) {
                Canvas(Modifier.fillMaxSize()) {
                    val st = size.width / 7
                    drawRoundRect(tone(Color(0xFFDDEBD4), Color(0xFF0E120C)), size = size, cornerRadius = CornerRadius(st * 0.12f))
                    for (i in 0 until 24) {
                        val (x, y) = ring7(i)
                        val o = Offset(x * st, y * st)
                        val own = s.owner[i]
                        drawRect(tone(Color(0xFFFFFDF6), Color(0xFF0A0A0A)), o, Size(st, st))
                        drawRect(tone(Color(0xFF3E2723), Color(0xFFB0A090)), o, Size(st, st), style = Stroke(max(1f, st * 0.02f)))
                        if (own >= 0) drawRect(Gk.seat(own), o, Size(st, st * 0.24f))
                        val sp = PR_SPECIAL[i]
                        if (sp != null) centeredText(m, sp, o + Offset(st / 2, st / 2), st * 0.5f, Color.Black)
                        else centeredText(m, "${PropertyRace.price(i)}", o + Offset(st / 2, st * 0.62f), st * 0.27f, tone(Color(0xFF3E2723), Color(0xFFB0A090)))
                        if (own >= 0) centeredText(m, "${HD_CIRCLED[own]}", o + Offset(st / 2, st * 0.12f), st * 0.2f, Color.White)
                        if (s.phase == 1 && i == s.pos[s.turn]) drawRect(Gk.Gold, o, Size(st, st), style = Stroke(st * 0.1f))
                    }
                    for (q in 0 until n) if (s.alive[q] == 1) {
                        val (x, y) = ring7(s.pos[q])
                        val o = Offset(x * st + st * (0.27f + (q % 2) * 0.46f), y * st + st * (0.3f + (q / 2) * 0.42f))
                        drawDisc(o, st * 0.17f, Gk.seat(q))
                        if (q == c.me) drawCircle(Color.White, st * 0.2f, o, style = Stroke(st * 0.04f))
                    }
                }
                BoxWithConstraints(Modifier.fillMaxSize()) { Column(Modifier.fillMaxSize().padding(maxWidth / 7 + 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically)) {
                    Text(stringResource(R.string.ngx_party_round_of, minOf(s.round + 1, PropertyRace.MAX_ROUND), PropertyRace.MAX_ROUND), color = tone(Color(0xFF263238), Color(0xFFE6E6E6)), fontSize = 12.sp, maxLines = 1)
                    if (s.dice > 0) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Dice(s.dice / 10, 42.dp, pd); Dice(s.dice % 10, 42.dp, pd) }
                    for (q in 0 until n) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Box(Modifier.size(13.dp).clip(CircleShape).background(if (s.alive[q] == 1) Gk.seat(q) else Color.Gray))
                        Text(c.name(q).take(6), color = tone(Color(0xFF263238), Color(0xFFE6E6E6)), fontSize = 13.sp, fontWeight = if (s.turn == q) FontWeight.Black else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        Text(if (s.alive[q] == 1) "₩${s.cash[q]}" else "✕", color = tone(Color(0xFF1B5E20), Color(0xFF81C784)), fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                } }
            }
            Row(Modifier.fillMaxWidth().padding(8.dp).height(62.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (acts.isEmpty()) Tag(stringResource(R.string.gt_wait), Modifier.weight(1f))
                acts.forEach { a ->
                    when {
                        a.text.startsWith("🎲") -> GameBtn("🎲 " + stringResource(R.string.gt_roll), Modifier.weight(1f), big = true, color = Gk.Good) { c.onCell(a) }
                        a.text.startsWith("💰") -> GameBtn(stringResource(R.string.gt_buy, a.text.removePrefix("💰 ").toIntOrNull() ?: 0), Modifier.weight(1f), big = true, color = Gk.Gold) { c.onCell(a) }
                        else -> GameBtn(stringResource(R.string.gt_skip), Modifier.weight(1f), big = true, color = Gk.Warn) { c.onCell(a) }
                    }
                }
            }
        }
    }
}

// ───────────── 영웅 대결 ─────────────

private val HD_CIRCLED = "①②③④"

@Composable
private fun HpRow(hp: Int, size: Int = 18) {
    Row { for (i in 0 until 4) Text(if (i < hp) "♥" else "♡", color = if (i < hp) Color(0xFFEF5350) else Color(0x66FFFFFF), fontSize = size.sp, fontWeight = FontWeight.Bold) }
}

@Composable
private fun HeroCard(icon: String, name: String, count: Int, color: Color, modifier: Modifier = Modifier, dim: Boolean = false, onClick: (() -> Unit)? = null) {
    Column(
        modifier.alpha(if (dim) 0.55f else 1f).clip(RoundedCornerShape(14.dp)).background(Brush.verticalGradient(listOf(color.lighter(0.15f), color)))
            .border(if (onClick != null) 3.dp else 1.dp, if (onClick != null) Gk.Gold else Color(0x55FFFFFF), RoundedCornerShape(14.dp))
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(icon, fontSize = 34.sp)
        Text(name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Text("×$count", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black)
    }
}

@Composable
internal fun HeroSkin(s: HdState, ui: Ui, c: TableCtx) {
    val n = s.hp.size
    val me = c.me.coerceIn(0, n - 1)
    val acts = ui.actions()
    val attacks = acts.filter { it.text.startsWith("⚔→") }
    val dodge = acts.firstOrNull { it.text == "🛡" }
    val take = acts.firstOrNull { it.text == "💔" }
    val heal = acts.firstOrNull { it.text == "💊" }
    val end = acts.firstOrNull { it.text == "⏭" }
    fun attackOn(q: Int) = attacks.firstOrNull { HD_CIRCLED.indexOf(it.text[2]) == q }
    val p = moveProgress(c.moveCount, 300)
    val h = s.hand[me]
    Table(Surface.NIGHT) {
        Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                c.othersOf(n).forEach { q ->
                    val a = attackOn(q)
                    val panelDesc = stringResource(R.string.ngx_party_hd_panel, c.name(q), s.hp[q], s.hand[q].sum())
                    Column(
                        Modifier.width(112.dp).semantics(mergeDescendants = true) { contentDescription = panelDesc }.clip(RoundedCornerShape(14.dp)).background(if (q == s.turn && c.live) Color(0x44F2C14E) else Color(0x22FFFFFF))
                            .border(if (a != null) 3.dp else 1.dp, if (a != null) Gk.Bad else Color(0x33FFFFFF), RoundedCornerShape(14.dp))
                            .let { if (a != null) it.clickable { c.onCell(a) } else it }.padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(Modifier.size(50.dp).clip(CircleShape).background(if (s.hp[q] > 0) Gk.seat(q) else Color.Gray), contentAlignment = Alignment.Center) { Text(if (s.hp[q] > 0) "🛡" else "✕", fontSize = 24.sp, color = Color.White) }
                        Text(c.name(q), color = Gk.OnDark, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        HpRow(s.hp[q])
                        Text(stringResource(R.string.gt_cards_n, s.hand[q].sum()), color = Gk.OnDarkDim, fontSize = 12.sp)
                        if (a != null) Text(stringResource(R.string.gt_attack), color = Gk.Bad, fontSize = 13.sp, fontWeight = FontWeight.Black)
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (s.phase == 1) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("⚔", fontSize = (56 + 20 * p.value).sp, color = Color.White)
                    Text(stringResource(R.string.gt_attacked, c.name(s.attacker), c.name(s.turn)), color = Gk.Bad, fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                } else Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (s.lastEvent != 0 && s.lastTarget >= 0) Tag(stringResource(if (s.lastEvent == 1) R.string.ngx_party_hd_dodged else R.string.ngx_party_hd_hit, c.name(s.lastTarget)), color = if (s.lastEvent == 1) Color(0xFF1565C0) else Gk.Bad, size = 16)
                    if (s.lastEvent == HeroDuel.EVENT_FATIGUE) Tag(stringResource(R.string.ngx_party_hd_fatigue_hit), color = Gk.Bad, size = 16)
                    Tag(stringResource(R.string.gt_round, s.round + 1), size = 15)
                    if (s.round >= HeroDuel.FATIGUE_ROUND - 5) Tag(stringResource(R.string.ngx_party_hd_fatigue_from, HeroDuel.FATIGUE_ROUND + 1), color = Gk.Warn, size = 14)
                    if (attacks.size > 1) Tag(stringResource(R.string.ngx_party_hd_pick_target), color = Gk.Bad, size = 14)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(CircleShape).background(Gk.seat(me)), contentAlignment = Alignment.Center) { Text(c.name(me).take(1), color = Color.White, fontWeight = FontWeight.Bold) }
                Text(c.name(me), color = Gk.OnDark, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                HpRow(s.hp[me], 24)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HeroCard("⚔", stringResource(R.string.gt_attack), h[0], Color(0xFFB71C1C), Modifier.weight(1f), dim = attacks.isEmpty(), onClick = if (attacks.size == 1) ({ c.onCell(attacks[0]) }) else null)
                HeroCard("🛡", stringResource(R.string.gt_dodge), h[1], Color(0xFF1565C0), Modifier.weight(1f), dim = dodge == null, onClick = dodge?.let { d -> { c.onCell(d) } })
                HeroCard("💊", stringResource(R.string.gt_heal), h[2], Color(0xFF2E7D32), Modifier.weight(1f), dim = heal == null, onClick = heal?.let { d -> { c.onCell(d) } })
            }
            if (take != null) GameBtn(stringResource(R.string.gt_take), Modifier.fillMaxWidth(), color = Gk.Warn, big = true) { c.onCell(take) }
            if (end != null) GameBtn(stringResource(R.string.gt_end_turn), Modifier.fillMaxWidth(), color = Gk.Warn, big = true) { c.onCell(end) }
        }
    }
}

// ───────────── 늑대인간 ─────────────

@Composable
internal fun WerewolfSkin(s: WwState, ui: Ui, c: TableCtx) {
    val me = c.me.coerceIn(0, s.n - 1)
    val grid = ui.sections[1].cells
    val abstain = ui.act("⏭")
    val night = s.phase in 0..2
    val role = s.roles[me]
    val roleName = stringResource(
        when (role) { 1 -> R.string.gt_role_wolf; 2 -> R.string.gt_role_seer; 3 -> R.string.gt_role_doctor; else -> R.string.gt_role_villager },
    )
    val roleDesc = stringResource(
        when (role) { 1 -> R.string.gt_role_wolf_d; 2 -> R.string.gt_role_seer_d; 3 -> R.string.gt_role_doctor_d; else -> R.string.gt_role_villager_d },
    )
    val roleIcon = when (role) { 1 -> "🐺"; 2 -> "🔮"; 3 -> "💊"; else -> "🙂" }
    val wolfName = stringResource(R.string.gt_role_wolf)
    val villagerName = stringResource(R.string.gt_role_villager)
    val seerName = stringResource(R.string.gt_role_seer)
    val doctorName = stringResource(R.string.gt_role_doctor)
    val phaseTxt = stringResource(
        when (s.phase) { 0 -> R.string.gt_ww_wolf; 1 -> R.string.gt_ww_seer; 2 -> R.string.gt_ww_doctor; else -> R.string.gt_ww_vote },
    )
    val voteCount = IntArray(s.n)
    if (s.phase == 3) s.votes.forEach { if (it in 0 until s.n) voteCount[it]++ }
    var showRules by rememberSaveable { mutableStateOf(false) }
    val rulesTitle = stringResource(R.string.ngx_party_ww_rules_title)
    if (showRules) AlertDialog(
        onDismissRequest = { showRules = false },
        title = { Text(rulesTitle) },
        text = { Text(stringResource(R.string.ngx_party_ww_rules_body), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = { showRules = false }) { Text(stringResource(android.R.string.ok)) } },
    )
    Table(if (night) Surface.NIGHT else Surface.DAWN) {
        Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text((if (night) "🌙 " else "☀ ") + stringResource(R.string.gt_day, s.day + 1), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Black)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (s.phase != 4 && (!night || s.turn == c.me)) Tag(phaseTxt, size = 14)
                    GameBtn("?", Modifier.semantics { contentDescription = rulesTitle }, color = Color(0x55000000), textColor = Color.White) { showRules = true }
                }
            }
            if (s.phase != 4 && s.alive and (1 shl me) == 0) Tag(stringResource(R.string.ngx_party_ww_out), color = Color(0xAAB71C1C))
            if (!night && s.lastDead >= 0) Tag(stringResource(R.string.gt_night_dead, c.name(s.lastDead)), color = Color(0xAAB71C1C))
            if (s.phase == 3 && s.lastDead < 0) Tag(stringResource(R.string.ngx_party_ww_quiet))
            if (s.lastLynch >= 0) Tag(stringResource(R.string.gt_lynched, c.name(s.lastLynch)), color = Color(0xAAEF6C00))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val perRow = if (s.n <= 6) 2 else 3
                    val w = (maxWidth - 6.dp * (perRow - 1)) / perRow
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), maxItemsInEachRow = perRow) {
                        grid.forEachIndexed { i, cell ->
                            val dead = s.alive and (1 shl i) == 0
                            val base = "P${i + 1}"
                            val mark = cell.text.removePrefix(base).substringBefore("→").replace("✕", "").replace("★", "")
                            val known = when { "🐺" in mark -> wolfName; "🙂" in mark -> villagerName; "🔮" in mark -> seerName; "💊" in mark -> doctorName; else -> null }
                            val voting = s.phase == 3 && s.turn == i
                            val cellDesc = listOfNotNull(c.name(i), known, stringResource(if (dead) R.string.ngx_party_ww_dead else R.string.ngx_party_ww_alive)).joinToString(", ")
                            Column(
                                Modifier.width(w).clip(RoundedCornerShape(14.dp)).background(if (dead) Color(0x33000000) else Color(0x33FFFFFF))
                                    .border(if (cell.tappable || voting) 2.5.dp else 1.dp, if (cell.tappable) Gk.Gold else if (voting) Color.White else Color(0x33FFFFFF), RoundedCornerShape(14.dp))
                                    .semantics(mergeDescendants = true) { contentDescription = cellDesc }
                                    .clickable(enabled = cell.tappable) { c.onCell(cell) }.padding(vertical = 14.dp, horizontal = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Box(Modifier.size(64.dp).clip(CircleShape).background(if (dead) Color(0xFF555555) else Gk.seat(i)), contentAlignment = Alignment.Center) {
                                    Text(if (mark.isNotEmpty()) mark else if (dead) "✕" else c.name(i).take(1), color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                }
                                Text(c.name(i) + if (i == me) " ★" else "", color = if (dead) Gk.OnDarkDim else Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (known != null) Text(known, color = Gk.OnDark, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (s.phase == 3 && s.votes[i] != -1) Text(if (s.votes[i] == -2) "—" else "✔", color = Gk.OnDark, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                if (voteCount[i] > 0) Text("🗳 ${voteCount[i]}", color = Gk.Gold, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
            if (abstain != null) GameBtn(stringResource(R.string.gt_abstain), Modifier.fillMaxWidth(), color = Gk.Warn) { c.onCell(abstain) }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0x66000000)).padding(10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(roleIcon, fontSize = 36.sp)
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.gt_my_role, roleName), color = Gk.Gold, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(roleDesc, color = Gk.OnDark, fontSize = 12.sp)
                    if (role == 1) Text(stringResource(R.string.ngx_party_ww_wolf_lead), color = Gk.OnDarkDim, fontSize = 11.sp)
                }
            }
        }
    }
}

// ───────────── 바꿔 끼우는 곳 ─────────────

/** 상태 종류에 맞는 화면을 고른다. 모르는 상태는 기본 칸 그리드로 그린다. */
@Composable
internal fun <S> GameSkin(s: S, ui: Ui, c: TableCtx) {
    when (s) {
        is Board -> when (s.cells.size) {
            9 -> TttSkin(s, ui, c)
            42 -> DropSkin(s, ui, c)
            else -> FlipSkin(s, ui, c)
        }
        is CkState -> CheckersSkin(s, ui, c)
        is GoState -> GoSkin(s, ui, c)
        is XqState -> XiangqiSkin(s, ui, c)
        is FiveState -> FiveSkin(s, ui, c)
        is ChessSt -> ChessSkin(s, ui, c)
        is BsState -> BattleshipSkin(s, ui, c)
        is OmState -> OldMaidSkin(s, ui, c)
        is UnState -> ColorCardsSkin(s, ui, c)
        is BkState -> BombCardsSkin(s, ui, c)
        is LdState -> LiarSkin(s, ui, c)
        is DvState -> DaVinciSkin(s, ui, c)
        is HtState -> HeartsSkin(s, ui, c)
        is BtState -> BigTwoSkin(s, ui, c)
        is DdState -> LandlordSkin(s, ui, c)
        is TxState -> HoldemSkin(s, ui, c)
        is RkState -> TileRowsSkin(s, ui, c)
        is MjState -> MahjongSkin(s, ui, c)
        is SnState -> SnakeSkin(s, ui, c)
        is QgState -> Race2048Skin(s, ui, c)
        is FmState -> FruitSkin(s, ui, c)
        is StState -> SheepSkin(s, ui, c)
        is NbState -> BombSkin(s, ui, c)
        is TfState -> TwentyFourSkin(s, ui, c)
        is MnState -> MineRaceSkin(s, ui, c)
        is SdState -> SudokuRaceSkin(s, ui, c)
        is DgState -> DrawGuessSkin(s, ui, c)
        is TdState -> TruthDareSkin(s, ui, c)
        is FcState -> FlightSkin(s, ui, c)
        is PrState -> PropertySkin(s, ui, c)
        is HdState -> HeroSkin(s, ui, c)
        is WwState -> WerewolfSkin(s, ui, c)
        else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp)) {
            ui.sections.forEach { SectionView(it, c.sel, c.progress) { x -> c.onCell(x) } }
        }
    }
}
