@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.magicconch.survival.game.nest

import com.magicconch.survival.ui.AppLook
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicconch.survival.R
import com.magicconch.survival.game.centeredText
import com.magicconch.survival.game.moveProgress

// ───────────── 카드 판 공용 틀 ─────────────

/** 내 다음 사람부터 차례대로. */
internal fun TableCtx.othersOf(n: Int): List<Int> = (1 until n).map { (me + it) % n }

internal fun Ui.act(prefix: String): UCell? = actions().firstOrNull { it.text.startsWith(prefix) }

/** 상대 자리 줄. 장수는 작은 카드 뒷면으로 보여준다. */
@Composable
internal fun OthersRow(
    c: TableCtx,
    n: Int,
    turn: Int,
    count: (Int) -> Int,
    out: (Int) -> Boolean = { false },
    sub: @Composable (Int) -> String? = { null },
    selected: (Int) -> Boolean = { false },
    onClick: (Int) -> (() -> Unit)? = { null },
) {
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        c.othersOf(n).forEach { p ->
            SeatChip(p, c.name(p), c.live && turn == p, sub = sub(p), out = out(p), selected = selected(p), onClick = onClick(p), extra = {
                if (!out(p)) CountBack(count(p))
            })
        }
    }
}

/** 작은 뒷면 + 장수. */
@Composable
internal fun CountBack(count: Int) {
    Box(Modifier.size(22.dp, 31.dp), contentAlignment = Alignment.Center) {
        CardBack(22.dp)
        Text("$count", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

/** 상대 줄 / 가운데 판 / 버튼 / 내 손패. 손패가 엄지 쪽에 있다. */
@Composable
internal fun CardLayout(
    surface: Surface = Surface.FELT,
    top: @Composable () -> Unit,
    actions: @Composable () -> Unit = {},
    hand: @Composable ColumnScope.() -> Unit,
    center: @Composable () -> Unit,
) {
    Table(surface) {
        Column(Modifier.fillMaxSize()) {
            top()
            FillScale(Modifier.weight(1f).fillMaxWidth().padding(4.dp)) { center() }
            actions()
            Column(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, bottom = 8.dp), content = hand)
        }
    }
}

@Composable
private fun ActionRow(content: @Composable () -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) { content() }
}

@Composable
private fun CellBtn(cell: UCell?, label: String, color: Color = Gk.Gold, c: TableCtx) {
    if (cell == null) return
    GameBtn(label, color = color, enabled = cell.tappable) { c.onCell(cell) }
}

/** 쉼표로 나눈 문자열 자원의 [i] 번째. */
@Composable
internal fun listRes(id: Int, i: Int) = stringResource(id).split(",")[i]

/** 스크린리더가 읽을 트럼프 이름. */
@Composable
private fun cardDesc(id: Int): String = when (id) {
    52 -> stringResource(R.string.ngx_cards_joker)
    53 -> stringResource(R.string.ngx_cards_big_joker)
    else -> stringResource(R.string.ngx_cards_card, listRes(R.string.ngx_cards_suits, id / 13), RANKS[id % 13].toString().replace("T", "10"))
}

/** 마지막으로 낸 사람 다음부터 지금 차례 앞까지는 패스한 사람이다. */
private fun passedSeat(p: Int, last: IntArray, lastBy: Int, turn: Int, n: Int): Boolean {
    if (last.isEmpty() || lastBy < 0) return false
    val d = Math.floorMod(p - lastBy, n)
    return d > 0 && d < Math.floorMod(turn - lastBy, n)
}

/** 트럼프 손패. 셀이 카드와 같은 순서로 있다. */
@Composable
private fun PlayingHand(c: TableCtx, cards: IntArray, cells: List<UCell>, dimUnplayable: Boolean = false, minVisible: Dp = 26.dp) {
    HandFan(cards.size, minVisible = minVisible, lifted = { cells.getOrNull(it)?.picked(c.sel) == true }) { i, w ->
        val cell = cells.getOrNull(i)
        PlayingCard(
            cards[i], w,
            selected = cell?.picked(c.sel) == true,
            dim = dimUnplayable && cell?.tappable != true,
            glow = dimUnplayable && cell?.move != null,
            onClick = cell?.takeIf { it.tappable }?.let { x -> { c.onCell(x) } },
            desc = cardDesc(cards[i]),
        )
    }
}

// ───────────── 도둑잡기 ─────────────

@Composable
internal fun OldMaidSkin(s: OmState, ui: Ui, c: TableCtx) {
    val me = c.me.coerceIn(0, s.n - 1)
    // 화면에서만 숫자순으로 보여 준다. 조커는 맨 끝.
    val own = s.hands[me].sortedBy { if (it == 52) 99 else it % 13 }.toIntArray()
    val target = ui.sec(Msg.TARGET)
    val victim = if (s.result == Board.ONGOING) nextWith({ s.hands[it].isNotEmpty() }, s.turn, s.n) else -1
    CardLayout(top = {
        OthersRow(c, s.n, s.turn, { s.hands[it].size }, { s.hands[it].isEmpty() }, selected = { it == victim })
    }, hand = {
        Tag(stringResource(R.string.gt_my_hand, own.size), Modifier.padding(bottom = 2.dp))
        PlayingHand(c, own, emptyList())
    }) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // 뽑힌 카드는 주고받은 두 사람만 안다.
            if (s.by >= 0) Tag(
                if (me == s.by || me == s.from) stringResource(R.string.ngx_cards_om_last, c.name(s.by), c.name(s.from), cardDesc(s.last))
                else stringResource(R.string.ngx_cards_om_drew, c.name(s.by), c.name(s.from)),
            )
            // 버린 짝은 모두에게 공개된다. 어느 손에도 없는 카드가 곧 버려진 카드다.
            val held = s.hands.flatMap { it.asIterable() }.toSet()
            val gone = (0 until 52).filter { it !in held }.groupBy { it % 13 }.toSortedMap()
            if (gone.isNotEmpty()) Tag(stringResource(R.string.ngx_log_om_discards, gone.entries.joinToString(" ") { (r, l) -> "${RANKS[r].toString().replace("T", "10")}×${l.size}" }), size = 12)
            if (s.result != Board.ONGOING) for (q in 0 until s.n) if (s.hands[q].isNotEmpty()) {
                Tag(c.name(q) + ": " + s.hands[q].joinToString(" ") { cardText(it) }, color = Gk.Gold, fg = Color.Black, size = 16)
            }
            if (target != null) {
                Tag(stringResource(R.string.gt_pick_from, c.name(target.title!!.a)), size = 16, color = Gk.Gold, fg = Color.Black)
                HandFan(target.cells.size, maxCardW = 84.dp, minVisible = 34.dp) { i, w ->
                    CardBack(w, onClick = { c.onCell(target.cells[i]) }, desc = stringResource(R.string.ngx_cards_om_back, i + 1))
                }
            } else Text(
                stringResource(
                    when {
                        s.result == Board.ONGOING && own.isEmpty() -> R.string.ngx_cards_om_escaped
                        victim == me -> R.string.ngx_cards_om_targeted
                        else -> R.string.gt_old_maid_hint
                    },
                ),
                color = Gk.OnDarkDim, fontSize = 15.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(24.dp),
            )
        }
    }
}

// ───────────── 색깔 카드(우노류) ─────────────

private fun unoColor(id: Int) = if (id >= 100) -1 else id / 25
private fun unoFace(id: Int): String = when {
    id >= 104 -> "+4"
    id >= 100 -> "★"
    else -> when (val k = id % 25) {
        0 -> "0"
        in 1..18 -> "${(k + 1) / 2}"
        in 19..20 -> "⊘"
        in 21..22 -> "⇄"
        else -> "+2"
    }
}

/** 색약 구분용 기호. Gk.seat 0..3 (빨강·파랑·노랑·초록) 순서. */
private val UNO_MARK = arrayOf("●", "■", "▲", "◆")

@Composable
internal fun unoDesc(id: Int): String {
    val face = when (val f = unoFace(id)) {
        "⊘" -> stringResource(R.string.ngx_cards_uno_skip)
        "⇄" -> stringResource(R.string.ngx_cards_uno_reverse)
        "★" -> stringResource(R.string.ngx_cards_uno_wild)
        "+4" -> stringResource(R.string.ngx_cards_uno_wild4)
        else -> f
    }
    return if (id >= 100) face else listRes(R.string.ngx_cards_colors, unoColor(id)) + " " + face
}

private fun DrawScope.drawUno(m: TextMeasurer, id: Int, ring: Int = -1) {
    val w = size.width; val h = size.height
    drawCardBase(w, h, face = tone(Color.White, Color(0xFF262626)))
    val col = unoColor(id)
    val inset = w * 0.07f
    val rr = CornerRadius(w * 0.07f)
    if (col >= 0) drawRoundRect(if (AppLook.black) Gk.seat(col).darker(0.5f) else Gk.seat(col), Offset(inset, inset), Size(w - 2 * inset, h * 0.99f - 2 * inset), rr)
    else {
        drawRoundRect(Color(0xFF1B1B1B), Offset(inset, inset), Size(w - 2 * inset, h * 0.99f - 2 * inset), rr)
        val qw = (w - 2 * inset) * 0.3f; val qh = (h - 2 * inset) * 0.16f
        for (q in 0..3) {
            val x = w / 2 + (if (q % 3 == 0) -qw else 0f)
            val y = h / 2 + (if (q < 2) -qh else 0f)
            drawRect(Gk.seat(q), Offset(x, y), Size(qw, qh))
        }
    }
    val face = unoFace(id)
    rotate(-24f, Offset(w / 2, h / 2)) {
        drawOval(tone(Color(0xEEFFFFFF), Color(0xEE111111)), Offset(w * 0.17f, h * 0.27f), Size(w * 0.66f, h * 0.46f))
    }
    val ink = if (AppLook.black) (if (col >= 0) Gk.seat(col) else Color.White) else if (col >= 0) Gk.seat(col).darker(0.8f) else Color.Black
    centeredText(m, face, Offset(w / 2, h / 2), w * (if (face.length > 1) 0.4f else 0.52f), ink)
    centeredText(m, face, Offset(w * 0.2f, h * 0.13f), w * 0.2f, Color.White)
    if (col >= 0) centeredText(m, UNO_MARK[col], Offset(w * 0.8f, h * 0.87f), w * 0.2f, Color.White)
    if (ring >= 0) drawRoundRect(Gk.seat(ring), Offset(w * 0.02f, h * 0.02f), Size(w * 0.96f, h * 0.95f), CornerRadius(w * 0.09f), style = Stroke(w * 0.05f))
}

@Composable
internal fun ColorCardsSkin(s: UnState, ui: Ui, c: TableCtx) {
    val me = c.me.coerceIn(0, s.n - 1)
    val h = s.hands[me]
    val cells = ui.sec(Msg.HAND)!!.cells
    var wildAt by remember(c.moveCount) { mutableIntStateOf(-1) }
    val p = moveProgress(c.moveCount, 220)
    val draw = ui.act("🂠")
    val skip = ui.act("⏭")
    CardLayout(top = {
        OthersRow(c, s.n, s.turn, { s.hands[it].size }, sub = { if (s.hands[it].size == 1) stringResource(R.string.ngx_cards_last_one) else null })
    }, actions = {
        if (wildAt >= 0) ActionRow {
            Tag(stringResource(R.string.gt_pick_color), size = 15)
            for (k in 0..3) {
                val colorName = listRes(R.string.ngx_cards_colors, k)
                Box(Modifier.size(46.dp).clip(CircleShape).background(Gk.seat(k)).border(2.dp, Color.White, CircleShape).semantics { contentDescription = colorName }.clickable {
                    val i = wildAt; wildAt = -1; c.play(cellMove(i, k))
                }, contentAlignment = Alignment.Center) { Text(UNO_MARK[k], color = Color.White, fontSize = 18.sp) }
            }
            GameBtn(stringResource(R.string.ngx_cards_cancel), color = Gk.Warn) { wildAt = -1 }
        } else ActionRow {
            if (s.stuck) Tag(stringResource(R.string.ngx_cards_uno_stuck, ColorCards.handPoints(h)), color = Gk.Warn, fg = Color.Black)
            else if (s.by >= 0 && s.by != me) Tag(
                when (s.act) {
                    ColorCards.ACT_PLAY -> stringResource(R.string.ngx_cards_uno_played, c.name(s.by), unoDesc(s.last))
                    ColorCards.ACT_DRAW -> stringResource(R.string.ngx_cards_uno_drew, c.name(s.by))
                    else -> stringResource(R.string.ngx_cards_uno_passed, c.name(s.by))
                },
            )
            if (s.pending && c.live && s.turn == me) Tag(stringResource(R.string.ngx_cards_uno_pending), size = 15)
            CellBtn(draw, stringResource(R.string.gt_draw_card), c = c)
            CellBtn(skip, stringResource(R.string.gt_skip), Gk.Warn, c)
        }
    }, hand = {
        HandFan(h.size, lifted = { it == wildAt }) { i, w ->
            val id = h[i]
            val wild = id >= 100
            val ok = if (wild) c.can(cellMove(i, 0)) else cells[i].tappable
            CardBox(
                w, selected = i == wildAt, dim = c.live && s.turn == me && !ok,
                onClick = if (ok) ({ if (wild) wildAt = if (wildAt == i) -1 else i else c.onCell(cells[i]) }) else null,
                desc = unoDesc(id),
            ) { drawUno(it, id) }
        }
    }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            DeckPile(s.pile.size, 82.dp, onClick = draw?.takeIf { it.tappable }?.let { x -> { c.onCell(x) } })
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val sc = 0.8f + 0.2f * p.value
                CardBox(100.dp * sc, desc = unoDesc(s.disc.last())) { drawUno(it, s.disc.last(), s.color) }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val colorName = listRes(R.string.ngx_cards_colors, s.color)
                    Box(Modifier.size(22.dp).clip(CircleShape).background(Gk.seat(s.color)).border(1.dp, Color.White, CircleShape).semantics { contentDescription = colorName }, contentAlignment = Alignment.Center) {
                        Text(UNO_MARK[s.color], color = Color.White, fontSize = 11.sp)
                    }
                    Text(if (s.dir > 0) "↻" else "↺", color = Gk.OnDark, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

// ───────────── 폭탄 카드 ─────────────

private val BK_FACE = arrayOf("💣", "🛡", "⏭", "⚔", "🔀", "👁")
private val BK_COLOR = arrayOf(Color(0xFF2B2B2B), Color(0xFF2E7D32), Color(0xFF1565C0), Color(0xFFC62828), Color(0xFF6A1B9A), Color(0xFFEF6C00))

@Composable
internal fun bkName(t: Int) = stringResource(
    when (t) {
        0 -> R.string.gt_bk_bomb; 1 -> R.string.gt_bk_defuse; 2 -> R.string.gt_bk_skip
        3 -> R.string.gt_bk_attack; 4 -> R.string.gt_bk_shuffle; else -> R.string.gt_bk_peek
    },
)

@Composable
private fun BombCard(t: Int, w: Dp, dim: Boolean = false, onClick: (() -> Unit)? = null) {
    val name = bkName(t)
    CardBox(w, dim = dim, onClick = onClick, desc = name) { m ->
        val cw = size.width; val ch = size.height
        drawCardBase(cw, ch, face = BK_COLOR[t], edge = Color.White)
        centeredText(m, BK_FACE[t], Offset(cw / 2, ch * 0.42f), cw * 0.5f, Color.White)
        centeredText(m, name, Offset(cw / 2, ch * 0.82f), cw * 0.17f, Color.White)
    }
}

@Composable
internal fun BombCardsSkin(s: BkState, ui: Ui, c: TableCtx) {
    val me = c.me.coerceIn(0, s.n - 1)
    val cells = ui.sec(Msg.HAND)!!.cells
    val draw = ui.act("🂠")
    fun dead(p: Int) = s.alive and (1 shl p) == 0
    var help by remember { mutableStateOf(false) }
    if (help) AlertDialog(
        onDismissRequest = { help = false },
        title = { Text(stringResource(R.string.ngx_cards_bk_help_title)) },
        text = { Text(stringResource(R.string.ngx_cards_bk_help_body)) },
        confirmButton = { TextButton(onClick = { help = false }) { Text(stringResource(android.R.string.ok)) } },
    )
    CardLayout(Surface.SLATE, top = {
        OthersRow(c, s.n, s.turn, { s.hands[it].size }, ::dead, sub = { if (s.turn == it && s.left > 1) "×${s.left}" else null })
    }, actions = {
        ActionRow {
            // 내 차례가 아니어도 자리를 지켜서 덱과 손패가 움직이지 않게 한다.
            GameBtn(stringResource(R.string.gt_draw_card) + if (s.left > 1) " ×${s.left}" else "", color = Gk.Bad, enabled = draw?.tappable == true) { draw?.let { c.onCell(it) } }
            GameBtn(stringResource(R.string.ngx_cards_bk_help_title), color = Gk.SeaLight) { help = true }
        }
    }, hand = {
        if (dead(me)) Tag(stringResource(R.string.ngx_cards_out_watching), Modifier.align(Alignment.CenterHorizontally), color = Gk.Bad)
        HandFan(s.hands[me].size) { i, w ->
            BombCard(s.hands[me][i], w, dim = c.live && s.turn == me && !cells[i].tappable, onClick = cells[i].takeIf { it.tappable }?.let { x -> { c.onCell(x) } })
        }
    }) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (s.by >= 0 && s.last >= 0) when (s.last) {
                0 -> Tag(stringResource(R.string.ngx_cards_bk_out, c.name(s.by)), color = Gk.Bad)
                1 -> Tag(stringResource(R.string.ngx_cards_bk_defused, c.name(s.by)))
                else -> Tag(stringResource(R.string.ngx_cards_bk_played, c.name(s.by), bkName(s.last)))
            }
            DeckPile(s.pile.size, 92.dp, label = stringResource(R.string.gt_bk_left, s.pile.size), onClick = draw?.takeIf { it.tappable }?.let { x -> { c.onCell(x) } })
            if (s.peek == me && s.pile.isNotEmpty()) {
                Tag(stringResource(R.string.gt_bk_next), color = Gk.Warn, fg = Color.Black)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { s.pile.take(3).forEach { BombCard(it, 58.dp) } }
            }
        }
    }
}

// ───────────── 거짓말 카드 ─────────────

private val LD_FACE = arrayOf("A", "K", "Q", "★")

@Composable
private fun LiarCard(t: Int, w: Dp, selected: Boolean = false, dim: Boolean = false, onClick: (() -> Unit)? = null) {
    val name = if (t == 3) stringResource(R.string.ngx_cards_joker) else LD_FACE[t]
    CardBox(w, selected = selected, dim = dim, onClick = onClick, desc = name) { m ->
        val cw = size.width; val ch = size.height
        val col = if (t == 3) Gk.Warn else if (t == 0) Gk.CardRed else Gk.Ink
        drawCardBase(cw, ch)
        centeredText(m, LD_FACE[t], Offset(cw / 2, ch * 0.5f), cw * 0.62f, col)
        centeredText(m, LD_FACE[t], Offset(cw * 0.18f, ch * 0.13f), cw * 0.22f, col)
    }
}

/** 탄창. 당긴 칸은 빈 원, 남은 칸은 탄이 있을 수 있는 칸. */
@Composable
internal fun Revolver(pulls: Int, s: Dp) {
    val pointing = 6
    Canvas(Modifier.size(s)) {
        val r = size.width / 2
        drawCircle(Color(0xFF454B52), r, center)
        for (i in 0 until pointing) {
            val a = Math.toRadians(-90.0 + i * 60.0)
            val o = center + Offset((r * 0.62f * Math.cos(a)).toFloat(), (r * 0.62f * Math.sin(a)).toFloat())
            drawCircle(if (i < pulls) Color(0xFF1B1D20) else Color(0xFFD9A441), r * 0.22f, o)
        }
        drawCircle(Color(0xFF23262A), r * 0.16f, center)
    }
}

@Composable
internal fun LiarSkin(s: LdState, ui: Ui, c: TableCtx) {
    val me = c.me.coerceIn(0, s.n - 1)
    val h = s.hands[me]
    val cells = ui.sec(Msg.HAND)!!.cells
    val p = moveProgress(c.moveCount, 240)
    fun dead(q: Int) = s.alive and (1 shl q) == 0
    CardLayout(Surface.WOOD, top = {
        OthersRow(c, s.n, s.turn, { s.hands[it].size }, ::dead, sub = { stringResource(R.string.gt_pulls, s.pulls[it]) })
    }, actions = {
        ActionRow {
            if (java.lang.Long.bitCount(c.sel) > 3) Tag(stringResource(R.string.ngx_cards_pick_1_3), color = Gk.Warn, fg = Color.Black)
            CellBtn(ui.act("▶"), stringResource(R.string.gt_play_face_down), c = c)
            CellBtn(ui.act("🤥"), stringResource(R.string.gt_liar), Gk.Bad, c)
        }
    }, hand = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Revolver(s.pulls[me], 38.dp)
            Tag(stringResource(R.string.gt_pulls, s.pulls[me]))
        }
        HandFan(h.size, lifted = { cells[it].picked(c.sel) }) { i, w ->
            LiarCard(h[i], w, cells[i].picked(c.sel), onClick = cells[i].takeIf { it.tappable }?.let { x -> { c.onCell(x) } })
        }
    }) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Tag(stringResource(R.string.gt_table_card), color = Gk.Gold, fg = Color.Black)
                    Spacer(Modifier.height(4.dp))
                    LiarCard(s.table, 78.dp)
                }
                if (s.play.isNotEmpty()) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Tag(stringResource(R.string.ngx_cards_ld_claims, c.name(s.playBy), s.play.size))
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy((-26).dp)) { repeat(s.play.size) { CardBack(66.dp * (0.85f + 0.15f * p.value)) } }
                }
            }
            if (s.reveal.isNotEmpty()) {
                val truth = s.reveal.all { it == s.revealTable || it == 3 }
                val died = dead(s.loser)
                Tag(
                    stringResource(if (truth) R.string.ngx_cards_ld_truth else R.string.ngx_cards_ld_lie) + " " +
                        stringResource(if (died) R.string.ngx_cards_ld_died else R.string.ngx_cards_ld_survived, c.name(s.loser)),
                    color = if (died) Gk.Bad else Color(0x88000000), size = 14,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { s.reveal.forEach { LiarCard(it, 40.dp) } }
            } else if (s.round == 0) Tag(stringResource(R.string.ngx_cards_ld_rule), size = 12)
        }
    }
}

// ───────────── 다빈치 코드 ─────────────

@Composable
private fun CodeTile(id: Int, shown: Boolean, w: Dp, dimNum: Boolean = false, selected: Boolean = false, onClick: (() -> Unit)? = null, fresh: Boolean = false) {
    val white = id % 2 == 1
    val color = listRes(R.string.ngx_cards_dv_colors, id % 2)
    val desc = if (shown) stringResource(R.string.ngx_cards_dv_shown, color, id / 2) else stringResource(R.string.ngx_cards_dv_hidden, color)
    val m = rememberTextMeasurer(24)
    val shape = RoundedCornerShape(w * 0.16f)
    var mod = Modifier.size(w, w * 1.45f).clip(shape).semantics { contentDescription = desc; if (onClick != null) role = Role.Button }
    if (onClick != null) mod = mod.clickable(onClick = onClick)
    Canvas(mod) {
        val bg = if (white) Color(0xFFF7F4EA) else Color(0xFF232323)
        val fg = if (white) Color(0xFF232323) else Color(0xFFF7F4EA)
        drawRoundRect(bg, size = size, cornerRadius = CornerRadius(size.width * 0.16f))
        drawRoundRect(Color(0x55888888), size = size, cornerRadius = CornerRadius(size.width * 0.16f), style = Stroke(size.width * 0.03f))
        if (shown) centeredText(m, "${id / 2}", center, size.width * 0.62f, if (dimNum) fg.copy(alpha = 0.55f) else fg)
        else drawCircle(fg.copy(alpha = 0.2f), size.width * 0.17f, center)
        if (selected) drawRoundRect(Gk.Gold, size = size, cornerRadius = CornerRadius(size.width * 0.16f), style = Stroke(size.width * 0.09f))
        else if (fresh) drawRoundRect(Gk.Bad, size = size, cornerRadius = CornerRadius(size.width * 0.16f), style = Stroke(size.width * 0.06f))
        else if (onClick != null) drawRoundRect(Gk.Good, size = size, cornerRadius = CornerRadius(size.width * 0.16f), style = Stroke(size.width * 0.04f))
    }
}

@Composable
internal fun DaVinciSkin(s: DvState, ui: Ui, c: TableCtx) {
    val me = c.me.coerceIn(0, s.n - 1)
    val canNow = c.live && s.turn == me
    val target = if (c.sel != 0L) java.lang.Long.numberOfTrailingZeros(c.sel) else -1
    val digits = ui.actions().filter { it.text.toIntOrNull() != null }
    val stop = ui.act("✋")
    fun cellsOf(p: Int): List<UCell> = ui.sections.getOrNull(p)?.cells.orEmpty()
    Table(Surface.SLATE) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(8.dp)) {
            val controlsMax = maxHeight * 0.55f
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Tag(stringResource(R.string.ngx_cards_dv_pile, s.pile.size))
                        s.miss?.let { m -> Tag(stringResource(R.string.ngx_cards_dv_miss, c.name(m[0]), c.name(m[1]), m[2] + 1, m[3]), color = Gk.Bad) }
                    }
                    c.othersOf(s.n).forEach { p ->
                        val dead = s.alive and (1 shl p) == 0
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0x22FFFFFF)).padding(6.dp)) {
                            SeatChip(p, c.name(p), c.live && s.turn == p, out = dead)
                            Spacer(Modifier.height(4.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                s.tiles[p].forEachIndexed { i, id ->
                                    val cell = cellsOf(p).getOrNull(i)
                                    CodeTile(
                                        id, s.rev[p][i] || s.result != Board.ONGOING, 44.dp,
                                        selected = target == p * 16 + i,
                                        fresh = s.last == p * 16 + i,
                                        onClick = cell?.takeIf { it.tappable }?.let { x -> { c.onCell(x) } },
                                    )
                                }
                            }
                        }
                    }
                }
                Column(Modifier.fillMaxWidth().heightIn(max = controlsMax).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (canNow && s.held >= 0) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Tag(stringResource(R.string.gt_drawn_tile))
                        CodeTile(s.held, true, 30.dp)
                    }
                    if (digits.isNotEmpty()) {
                        Tag(stringResource(R.string.gt_guess_number), color = Gk.Gold, fg = Color.Black)
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            digits.forEach { d -> GameBtn(d.text, Modifier.width(52.dp), color = Gk.SeaLight) { c.onCell(d) } }
                        }
                    } else if (canNow) Tag(stringResource(if (s.revealing) R.string.ngx_cards_dv_reveal else if (stop == null) R.string.gt_pick_tile else R.string.ngx_cards_dv_more), color = Gk.Gold, fg = Color.Black)
                    if (stop != null) GameBtn(stringResource(if (s.held >= 0) R.string.gt_stop else R.string.ngx_cards_dv_stop_empty), Modifier.fillMaxWidth(), Gk.Good) { c.onCell(stop) }
                    Tag(stringResource(R.string.gt_my_tiles))
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        s.tiles[me].forEachIndexed { i, id ->
                            CodeTile(id, true, 44.dp, dimNum = !s.rev[me][i], fresh = s.last == me * 16 + i, onClick = cellsOf(me).getOrNull(i)?.takeIf { it.move != null }?.let { x -> { c.onCell(x) } })
                        }
                    }
                }
            }
        }
    }
}

// ───────────── 하트 ─────────────

@Composable
internal fun HeartsSkin(s: HtState, ui: Ui, c: TableCtx) {
    val me = c.me.coerceIn(0, 3)
    val cells = ui.sec(Msg.HAND)!!.cells
    // 규칙은 네 번째 카드에서 판을 비우므로, 끝난 트릭을 다음 카드까지 보여준다.
    val trick = if (s.trick.isNotEmpty()) s.trick else s.lastTrick
    val lead = if (s.trick.isNotEmpty()) s.lead else s.lastLead
    fun seatOf(i: Int) = (lead + i) % 4
    val p = moveProgress(c.moveCount, 200)
    val cw = 62.dp
    CardLayout(top = {
        Row(Modifier.fillMaxWidth().padding(6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            for (k in 0..3) {
                val q = (me + k) % 4
                SeatChip(q, c.name(q), c.live && s.turn == q, sub = stringResource(R.string.ngx_cards_ht_score, s.total[q], s.pts[q]))
            }
        }
    }, hand = {
        val myLead = c.live && s.turn == me && s.trick.isEmpty()
        val mustTwoClubs = myLead && s.tricks == 0
        Tag(
            stringResource(
                when {
                    mustTwoClubs -> R.string.ngx_cards_ht_two_clubs
                    myLead && !s.broken -> R.string.ngx_cards_ht_no_hearts
                    else -> R.string.ngx_cards_ht_goal
                },
            ),
            Modifier.padding(bottom = 2.dp), size = 12,
        )
        PlayingHand(c, s.hands[me], cells, dimUnplayable = c.live && s.turn == me)
    }) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            trick.forEachIndexed { i, card ->
                val rel = Math.floorMod(seatOf(i) - me, 4)
                val a = when (rel) { 0 -> Alignment.BottomCenter; 1 -> Alignment.CenterEnd; 2 -> Alignment.TopCenter; else -> Alignment.CenterStart }
                Box(Modifier.fillMaxSize().padding(horizontal = maxWidth * 0.14f, vertical = maxHeight * 0.03f), contentAlignment = a) {
                    val fresh = i == trick.lastIndex
                    PlayingCard(card, cw * (if (fresh) 0.85f + 0.15f * p.value else 1f), glow = trick.size == 4 && fresh, desc = cardDesc(card))
                }
            }
            if (s.broken) Tag(stringResource(R.string.ngx_cards_ht_broken), Modifier.align(Alignment.TopStart), color = Gk.CardRed, size = 12)
            if (trick.size == 4) Tag(stringResource(R.string.ngx_cards_ht_took, c.name(Hearts.trickWinner(trick, lead))), Modifier.align(Alignment.Center))
        }
    }
}

// ───────────── 빅투 · 투지주 ─────────────

@Composable
private fun TableCombo(cards: IntArray, by: String?, emptyHint: String) {
    if (cards.isEmpty()) {
        Text(emptyHint, color = Gk.OnDarkDim, fontSize = 15.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(16.dp))
        return
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (by != null) Tag(by)
        HandFan(cards.size, maxCardW = 70.dp, minVisible = 28.dp) { i, w -> PlayingCard(cards[i], w, desc = cardDesc(cards[i])) }
    }
}

@Composable
internal fun BigTwoSkin(s: BtState, ui: Ui, c: TableCtx) {
    val me = c.me.coerceIn(0, s.n - 1)
    val cells = ui.sec(Msg.HAND)!!.cells
    val picked = s.hands[me].filterIndexed { i, _ -> cells.getOrNull(i)?.picked(c.sel) == true }.toIntArray()
    val e = if (picked.isEmpty()) null else BigTwo.evalCombo(picked)
    val reason = when {
        !c.live || s.turn != me || picked.isEmpty() -> null
        e == null -> R.string.ngx_cards_not_combo
        !s.firstDone && s.start !in picked -> R.string.ngx_cards_need_start
        s.last.isNotEmpty() && !BigTwo.beats(e, BigTwo.evalCombo(s.last)!!) -> R.string.ngx_cards_too_weak
        else -> null
    }
    val passLabel = stringResource(R.string.gt_pass)
    CardLayout(top = {
        OthersRow(c, s.n, s.turn, { s.hands[it].size }, sub = { if (passedSeat(it, s.last, s.lastBy, s.turn, s.n)) passLabel else null })
    }, actions = {
        ActionRow {
            if (reason != null) Tag(stringResource(reason), color = Gk.Warn, fg = Color.Black)
            CellBtn(ui.act("▶"), stringResource(R.string.gt_play), c = c)
            CellBtn(ui.act("⏭"), stringResource(R.string.gt_pass), Gk.Warn, c)
        }
    }, hand = {
        PlayingHand(c, s.hands[me], cells, minVisible = 32.dp)
    }) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (s.result != Board.ONGOING) (0 until s.n).sortedBy { s.hands[it].size }.forEach { q ->
                val left = s.hands[q].size
                Tag(stringResource(R.string.ngx_cards_bt_rank, 1 + s.hands.count { it.size < left }, c.name(q), left), color = if (q == s.result) Gk.Gold else Color(0x66000000), fg = if (q == s.result) Color.Black else Gk.OnDark)
            }
            TableCombo(s.last, if (s.lastBy >= 0) c.name(s.lastBy) else null, stringResource(if (s.firstDone) R.string.gt_free_lead else R.string.gt_lead_low) + "\n" + stringResource(R.string.gt_bt_rules))
        }
    }
}

@Composable
internal fun LandlordSkin(s: DdState, ui: Ui, c: TableCtx) {
    val me = c.me.coerceIn(0, 2)
    val bidding = s.landlord < 0 && s.result == Board.ONGOING
    val hand = ui.sec(Msg.HAND)?.cells.orEmpty()
    val bids = ui.sec(Msg.CHOOSE)?.cells.orEmpty()
    val myHand = s.hands[me]
    val picked = myHand.filterIndexed { i, _ -> hand.getOrNull(i)?.picked(c.sel) == true }.toIntArray()
    val e = if (picked.isEmpty()) null else DouDizhu.evalCombo(picked)
    val myPlay = !bidding && c.live && s.turn == me
    val reason = when {
        !myPlay || picked.isEmpty() -> null
        e == null -> R.string.ngx_cards_not_combo
        s.last.isNotEmpty() && !DouDizhu.beats(e, DouDizhu.evalCombo(s.last)!!) -> R.string.ngx_cards_too_weak
        else -> null
    }
    val passLabel = stringResource(R.string.gt_pass)
    CardLayout(Surface.FELT, top = {
        OthersRow(c, 3, s.turn, { s.hands[it].size }, sub = {
            val base = when {
                it == s.landlord -> stringResource(R.string.gt_landlord)
                s.landlord >= 0 -> stringResource(R.string.gt_farmer)
                s.bids[it] > 0 -> stringResource(R.string.gt_bid_n, s.bids[it])
                s.bids[it] == 0 -> stringResource(R.string.gt_no_bid)
                else -> null
            }
            if (passedSeat(it, s.last, s.lastBy, s.turn, 3)) listOfNotNull(base, passLabel).joinToString(" · ") else base
        })
    }, actions = {
        ActionRow {
            if (bidding) bids.forEach { b ->
                val v = b.text.toIntOrNull() ?: 0
                GameBtn(if (v == 0) stringResource(R.string.gt_no_bid) else stringResource(R.string.gt_bid_n, v), color = if (v == 0) Gk.Warn else Gk.Gold) { c.onCell(b) }
            } else {
                if (reason != null) Tag(stringResource(reason), color = Gk.Warn, fg = Color.Black)
                else if (myPlay && e != null) Tag(listRes(R.string.ngx_cards_dd_types, e.type - 1))
                if (myPlay) DouDizhu.hint(s)?.let { best ->
                    GameBtn(stringResource(R.string.ngx_cards_hint), color = Gk.SeaLight) {
                        c.setSel(myHand.indices.filter { myHand[it] in best }.fold(0L) { a, i -> a or (1L shl i) })
                    }
                }
                CellBtn(ui.act("▶"), stringResource(R.string.gt_play), c = c)
                CellBtn(ui.act("⏭"), stringResource(R.string.gt_pass), Gk.Warn, c)
            }
        }
    }, hand = {
        if (bidding && s.bids[me] >= 0) Tag(if (s.bids[me] > 0) stringResource(R.string.gt_bid_n, s.bids[me]) else stringResource(R.string.gt_no_bid), Modifier.padding(bottom = 2.dp))
        if (s.landlord >= 0) Tag(stringResource(if (s.landlord == me) R.string.gt_i_landlord else R.string.gt_i_farmer), Modifier.padding(bottom = 2.dp), color = if (s.landlord == me) Gk.Gold else Color(0x66000000), fg = if (s.landlord == me) Color.Black else Gk.OnDark)
        PlayingHand(c, s.hands[me], hand)
    }) {
        if (bidding) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Tag(stringResource(R.string.gt_bottom_cards))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { repeat(s.bottom.size) { CardBack(60.dp) } }
        } else Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Tag(stringResource(R.string.gt_bottom_cards), size = 11)
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) { s.bottom.forEach { PlayingCard(it, 32.dp, desc = cardDesc(it)) } }
            if (s.bids.max() > 0) Tag(stringResource(R.string.ngx_cards_dd_stake, s.bids.max()), size = 11)
            val lastCombo = if (s.last.isEmpty()) null else DouDizhu.evalCombo(s.last)
            val comboName = if (lastCombo != null) listRes(R.string.ngx_cards_dd_types, lastCombo.type - 1) else ""
            TableCombo(s.last, if (s.lastBy >= 0) c.name(s.lastBy) + " · " + comboName else null, stringResource(R.string.gt_free_lead))
        }
    }
}

// ───────────── 홀덤 ─────────────

@Composable
internal fun HoldemSkin(s: TxState, ui: Ui, c: TableCtx) {
    val me = c.me.coerceIn(0, s.n - 1)
    val toCall = minOf(s.bets.max() - s.bets[me], s.stack[me])
    val shown = when (s.stage) { 0 -> 0; 1 -> 3; 2 -> 4; else -> 5 }
    val acts = ui.actions()
    val p = moveProgress(shown, 300)
    fun busted(q: Int) = s.stack[q] == 0 && s.total[q] == 0
    fun folded(q: Int) = s.folded and (1 shl q) != 0
    fun allIn(q: Int) = s.allIn and (1 shl q) != 0
    Table(Surface.SLATE) {
        Column(Modifier.fillMaxSize()) {
            FlowRow(Modifier.fillMaxWidth().padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                c.othersOf(s.n).forEach { q ->
                    val acted = c.log.lastOrNull { it.seat == q && it.group == s.hand }?.act?.render { c.name(it) }?.let { "$it · " }.orEmpty()
                    SeatChip(
                        q, c.name(q) + if (q == s.dealer) " Ⓓ" else "", c.live && s.turn == q,
                        sub = if (busted(q)) null else if (folded(q)) stringResource(R.string.gt_fold) else if (allIn(q)) stringResource(R.string.gt_allin) + if (s.bets[q] > 0) " · ${s.bets[q]}" else "" else acted + "🪙${s.stack[q]}" + if (s.bets[q] > 0) " · ${s.bets[q]}" else "",
                        out = busted(q) || folded(q),
                    )
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(10.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxWidth().fillMaxHeight(0.92f).clip(RoundedCornerShape(100.dp)).background(Brush.radialGradient(listOf(Gk.FeltLight, Gk.Felt, Gk.FeltDark), radius = 900f)).border(7.dp, Color(0xFF5B3A1E), RoundedCornerShape(100.dp)))
                FillScale(Modifier.fillMaxWidth().fillMaxHeight(0.92f).padding(horizontal = 18.dp, vertical = 14.dp), maxScale = 1.5f) { Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.gt_pot, s.total.sum()), color = Gk.Gold, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    val pots = Holdem.sidePots(s)
                    if (pots.size >= 2) Text(stringResource(R.string.ngx_cards_tx_pots, pots[0], pots.drop(1).joinToString(" + ")), color = Gk.OnDark, fontSize = 13.sp)
                    if (s.hand == 0 && s.result == Board.ONGOING) Tag(stringResource(R.string.ngx_cards_tx_dealer), size = 11)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (i in 0 until 5) {
                            if (i < shown) PlayingCard(s.board[i], 56.dp * (if (i == shown - 1) 0.85f + 0.15f * p.value else 1f), desc = cardDesc(s.board[i]))
                            else CardBack(56.dp, tint = Color(0x66102A1C))
                        }
                    }
                    if (s.lastWin >= 0) Tag(stringResource(R.string.gt_last_hand, c.name(s.lastWin)), color = Color(0x88000000))
                    val lastHole = s.lastHole
                    val lastBoard = s.lastBoard
                    if (lastHole != null && lastBoard != null) ShowdownRow(s, c, lastHole, lastBoard)
                } }
            }
            if (acts.isNotEmpty()) ActionRow {
                acts.forEach { a ->
                    when {
                        a.text == "✗" -> GameBtn(stringResource(R.string.gt_fold), color = Gk.Bad) { c.onCell(a) }
                        a.text == "✓" -> GameBtn(stringResource(R.string.gt_check), color = Gk.Good) { c.onCell(a) }
                        a.text.startsWith("✓") -> GameBtn(stringResource(R.string.gt_call, toCall), color = Gk.Good) { c.onCell(a) }
                        a.text == "ALL" -> GameBtn(stringResource(R.string.gt_allin), color = Gk.Warn) { c.onCell(a) }
                        a.text == Holdem.POT_HALF -> GameBtn(stringResource(R.string.ngx_cards_tx_half, Holdem.potRaise(s, me, 1))) { c.onCell(a) }
                        a.text == Holdem.POT_FULL -> GameBtn(stringResource(R.string.ngx_cards_tx_pot, Holdem.potRaise(s, me, 2))) { c.onCell(a) }
                        else -> GameBtn(stringResource(R.string.gt_raise, a.text.removePrefix("+").toIntOrNull() ?: 0)) { c.onCell(a) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.padding(end = 10.dp), horizontalAlignment = Alignment.End) {
                    Text(c.name(me) + if (me == s.dealer) " Ⓓ" else "", color = Gk.OnDark, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text("🪙 ${s.stack[me]}", color = Gk.Gold, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    if (s.bets[me] > 0) Text(stringResource(R.string.gt_my_bet, s.bets[me]), color = Gk.OnDarkDim, fontSize = 12.sp)
                    if (folded(me) || allIn(me)) Text(stringResource(if (folded(me)) R.string.gt_fold else R.string.gt_allin), color = Gk.Warn, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Row(horizontalArrangement = Arrangement.spacedBy((-14).dp)) { s.hole[me].forEach { PlayingCard(it, 80.dp, dim = folded(me), desc = cardDesc(it)) } }
            }
        }
    }
}

/** 지난 판 공개: 접지 않은 사람의 패. */
@Composable
private fun ShowdownRow(s: TxState, c: TableCtx, hole: Array<IntArray>, board: IntArray) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) { board.forEach { PlayingCard(it, 28.dp, desc = cardDesc(it)) } }
        hole.indices.filter { s.lastFolded and (1 shl it) == 0 && hole[it].isNotEmpty() }.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { q ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(c.name(q).take(6), color = Gk.OnDark, fontSize = 12.sp, maxLines = 1)
                        Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) { hole[q].forEach { PlayingCard(it, 28.dp, desc = cardDesc(it)) } }
                        Text(listRes(R.string.ngx_cards_hands, Holdem.handCat(hole[q].toList() + board.toList())), color = Gk.Gold, fontSize = 11.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

// ───────────── 숫자 타일(루미큐브류) ─────────────

private val RK_COLORS get() = if (AppLook.black) arrayOf(Color(0xFFFF6B6B), Color(0xFF64B5F6), Color(0xFFFFB74D), Color(0xFFE6E6E6)) else arrayOf(Color(0xFFD32F2F), Color(0xFF1565C0), Color(0xFFE08A00), Color(0xFF212121))

@Composable
private fun RummyTile(t: Int, w: Dp, selected: Boolean = false, onClick: (() -> Unit)? = null) {
    val num = rkNum(t)
    val col = RK_COLORS[Math.floorMod(rkColor(t), 4)]
    val m = rememberTextMeasurer(20)
    val shape = RoundedCornerShape(w * 0.14f)
    val desc = stringResource(R.string.ngx_cards_rk_tile, listRes(R.string.ngx_cards_rk_colors, Math.floorMod(rkColor(t), 4)), num)
    val on = selected
    var mod = Modifier.size(w, w * 1.32f).clip(shape).semantics {
        contentDescription = desc
        if (onClick != null) { role = Role.Button; this.selected = on }
    }
    if (onClick != null) mod = mod.clickable(onClick = onClick)
    Canvas(mod) {
        val cw = size.width; val ch = size.height
        drawRoundRect(tone(Color(0xFFBDA982), Color(0xFF3A3428)), size = size, cornerRadius = CornerRadius(cw * 0.14f))
        drawRoundRect(tone(Color(0xFFFBF3DD), Color(0xFF1A1A1A)), size = Size(cw, ch * 0.93f), cornerRadius = CornerRadius(cw * 0.14f))
        centeredText(m, "$num", Offset(cw / 2, ch * 0.42f), cw * (if (num >= 10) 0.56f else 0.68f), col)
        drawCircle(col, cw * 0.07f, Offset(cw / 2, ch * 0.8f))
        if (selected) drawRoundRect(Gk.Gold, size = size, cornerRadius = CornerRadius(cw * 0.14f), style = Stroke(cw * 0.09f))
    }
}

@Composable
internal fun TileRowsSkin(s: RkState, ui: Ui, c: TableCtx) {
    val me = c.me.coerceIn(0, s.hands.size - 1)
    val hand = s.hands[me]
    val cells = ui.sec(Msg.HAND)!!.cells
    val acts = ui.actions()
    val picked = hand.filterIndexed { i, _ -> cells.getOrNull(i)?.picked(c.sel) == true }.toIntArray()
    val myTurn = c.live && s.turn == me && s.result == Board.ONGOING
    val reason = when {
        !myTurn || picked.size < 3 || acts.any { it.text == "▶" } -> null
        !rkIsMeld(picked) -> R.string.ngx_cards_not_combo
        else -> R.string.ngx_cards_rk_need_30
    }
    CardLayout(Surface.WOOD, top = {
        OthersRow(c, s.hands.size, s.turn, { s.hands[it].size }, sub = { if (s.opened[it] != 0) stringResource(R.string.gt_opened) else null })
    }, actions = {
        ActionRow {
            if (myTurn && s.opened[me] == 0) Tag(stringResource(R.string.ngx_cards_rk_sum, rkSum(picked)))
            if (reason != null) Tag(stringResource(reason), color = Gk.Warn, fg = Color.Black)
            acts.forEach { a ->
                when {
                    a.text == "▶" -> GameBtn(stringResource(R.string.gt_meld), color = Gk.Good) { c.onCell(a) }
                    a.text.startsWith("+#") -> GameBtn(stringResource(R.string.gt_add, a.text.removePrefix("+#").toIntOrNull() ?: 0)) { c.onCell(a) }
                    a.text == "⏭" -> GameBtn(stringResource(R.string.gt_end_turn), color = Gk.Warn) { c.onCell(a) }
                    else -> GameBtn(stringResource(R.string.gt_draw_tile, s.deck.size - s.pos), color = Gk.Warn) { c.onCell(a) }
                }
            }
            if (c.sel != 0L) GameBtn(stringResource(R.string.ngx_cards_clear_sel), color = Color(0x55FFFFFF), textColor = Gk.OnDark) { c.setSel(0L) }
        }
    }, hand = {
        // 받침 정렬은 이 화면에서만 바꾼다. 상태의 패 순서(색→숫자)와 고른 칸 번호는 그대로 둔다.
        var byNumber by remember { mutableIntStateOf(0) }
        val order = if (byNumber == 1) hand.indices.sortedWith(compareBy({ rkNum(hand[it]) }, { rkColor(hand[it]) })) else hand.indices.toList()
        Column(Modifier.fillMaxWidth()) {
            if (hand.size > 64) Tag(stringResource(R.string.ngx_cards_rk_limit), color = Gk.Warn, fg = Color.Black)
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
                listOf(R.string.gt_sort_number to 1, R.string.gt_sort_color to 0).forEach { (label, mode) ->
                    val on = byNumber == mode
                    Text(
                        stringResource(label), color = if (on) Color(0xFF1A1A1A) else Gk.OnDarkDim, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (on) Gk.Gold else Color(0x33FFFFFF))
                            .clickable { byNumber = mode }.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }
            FlowRow(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Brush.verticalGradient(listOf(Color(0xFF8A5A30), Color(0xFF5E3A1C)))).padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                order.forEach { i -> RummyTile(hand[i], 38.dp, cells[i].picked(c.sel), cells[i].takeIf { it.tappable }?.let { x -> { c.onCell(x) } }) }
            }
        }
    }) {
        if (s.table.isEmpty()) Text(stringResource(R.string.gt_rk_hint), color = Gk.OnDarkDim, fontSize = 15.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(24.dp))
        else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                s.table.forEachIndexed { i, meld ->
                    Column(Modifier.clip(RoundedCornerShape(8.dp)).background(Color(0x33000000)).padding(4.dp)) {
                        Text("#${i + 1}", color = Gk.OnDarkDim, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) { meld.forEach { RummyTile(it, 28.dp) } }
                    }
                }
            }
        }
    }
}

// ───────────── 마작 ─────────────

private val MJ_NUM = "一二三四五六七八九"
private val MJ_HONOR = "東南西北中發白"

private fun pipGrid(n: Int): List<Pair<Float, Float>> = when (n) {
    1 -> listOf(.5f to .5f)
    2 -> listOf(.5f to .25f, .5f to .75f)
    3 -> listOf(.25f to .2f, .5f to .5f, .75f to .8f)
    4 -> listOf(.28f to .25f, .72f to .25f, .28f to .75f, .72f to .75f)
    5 -> listOf(.26f to .2f, .74f to .2f, .5f to .5f, .26f to .8f, .74f to .8f)
    6 -> listOf(.28f to .2f, .72f to .2f, .28f to .5f, .72f to .5f, .28f to .8f, .72f to .8f)
    7 -> listOf(.22f to .15f, .5f to .22f, .78f to .29f, .28f to .55f, .72f to .55f, .28f to .85f, .72f to .85f)
    8 -> listOf(.28f to .14f, .72f to .14f, .28f to .38f, .72f to .38f, .28f to .62f, .72f to .62f, .28f to .86f, .72f to .86f)
    else -> listOf(.2f to .18f, .5f to .18f, .8f to .18f, .2f to .5f, .5f to .5f, .8f to .5f, .2f to .82f, .5f to .82f, .8f to .82f)
}

/** 마작패. 만은 한자, 통은 동그라미, 삭은 대나무, 자패는 큰 글자. */
internal fun DrawScope.drawMahjongTile(m: TextMeasurer, t: Int) {
    val w = size.width; val h = size.height
    val r = CornerRadius(w * 0.13f)
    drawRoundRect(tone(Color(0xFF2F7D55), Color(0xFF1B4A32)), size = size, cornerRadius = r)
    drawRoundRect(Gk.Ivory, size = Size(w, h * 0.92f), cornerRadius = r)
    drawRoundRect(Color(0x33000000), size = Size(w, h * 0.92f), cornerRadius = r, style = Stroke(max1(w * 0.02f)))
    val fh = h * 0.92f
    when {
        t < 9 -> {
            centeredText(m, MJ_NUM[t].toString(), Offset(w / 2, fh * 0.31f), w * 0.56f, tone(Color(0xFF1B2A6B), Color(0xFF90A4FF)))
            centeredText(m, "萬", Offset(w / 2, fh * 0.72f), w * 0.56f, tone(Color(0xFFC62828), Color(0xFFFF6B6B)))
        }
        t < 18 -> {
            val n = t - 8
            val s = if (n <= 2) 0.21f else if (n <= 6) 0.15f else 0.115f
            pipGrid(n).forEachIndexed { i, (x, y) ->
                val o = Offset(w * (0.1f + 0.8f * x), fh * (0.08f + 0.84f * y))
                val col = if (n == 1 || i % 3 == 1) tone(Color(0xFFC62828), Color(0xFFFF6B6B)) else tone(Color(0xFF1565C0), Color(0xFF64B5F6))
                drawCircle(col, w * s, o, style = Stroke(w * s * 0.42f))
                drawCircle(col, w * s * 0.3f, o)
            }
        }
        t < 27 -> {
            val n = t - 17
            val bw = w * (if (n <= 3) 0.16f else 0.11f)
            val bh = fh * (if (n <= 2) 0.34f else if (n <= 6) 0.24f else 0.18f)
            pipGrid(n).forEachIndexed { i, (x, y) ->
                val cx = w * (0.1f + 0.8f * x); val cy = fh * (0.08f + 0.84f * y)
                val col = if (n >= 5 && i == n / 2) tone(Color(0xFFC62828), Color(0xFFFF6B6B)) else tone(Color(0xFF1B7A3D), Color(0xFF66CC88))
                drawRoundRect(col, Offset(cx - bw / 2, cy - bh / 2), Size(bw, bh), CornerRadius(bw * 0.3f))
                drawLine(Color(0x66FFFFFF), Offset(cx, cy - bh * 0.4f), Offset(cx, cy + bh * 0.4f), bw * 0.14f, StrokeCap.Round)
            }
        }
        t == 33 -> drawRoundRect(tone(Color(0xFF1565C0), Color(0xFF64B5F6)), Offset(w * 0.2f, fh * 0.17f), Size(w * 0.6f, fh * 0.66f), CornerRadius(w * 0.05f), style = Stroke(w * 0.06f))
        else -> centeredText(
            m, MJ_HONOR[t - 27].toString(), Offset(w / 2, fh / 2), w * 0.78f,
            when (t) { 31 -> tone(Color(0xFFC62828), Color(0xFFFF6B6B)); 32 -> tone(Color(0xFF1B7A3D), Color(0xFF66CC88)); else -> tone(Color(0xFF1B2A6B), Color(0xFF90A4FF)) },
        )
    }
}

private fun max1(v: Float) = if (v < 1f) 1f else v

@Composable
private fun MjTile(t: Int, w: Dp, modifier: Modifier = Modifier, dim: Boolean = false, glow: Boolean = false, onClick: (() -> Unit)? = null) {
    val m = rememberTextMeasurer(40)
    val shape = RoundedCornerShape(w * 0.13f)
    val desc = tileDesc(t)
    var mod = modifier.size(w, w * 1.36f).clip(shape).semantics { contentDescription = desc; if (onClick != null) role = Role.Button }
    if (onClick != null) mod = mod.clickable(onClick = onClick)
    Canvas(mod) {
        drawMahjongTile(m, t)
        if (dim) drawRect(Color(0x55000000))
        if (glow) drawRoundRect(Gk.Bad, size = size, cornerRadius = CornerRadius(size.width * 0.13f), style = Stroke(size.width * 0.08f))
    }
}

@Composable
private fun tileDesc(t: Int): String =
    if (t >= 27) listRes(R.string.ngx_cards_mj_honors, t - 27)
    else stringResource(R.string.ngx_cards_mj_num, t % 9 + 1, listRes(R.string.ngx_cards_mj_suits, t / 9))

/** 마작 묶음(치·펑·깡)을 패로 푼다. */
private fun meldTiles(m: Int): List<Int> {
    val kind = m / 64; val t = m % 64
    return when (kind) { 0 -> listOf(t, t + 1, t + 2); 1 -> listOf(t, t, t); else -> listOf(t, t, t, t) }
}

@Composable
private fun MeldRow(melds: IntArray, w: Dp) {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        melds.forEach { m -> Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) { meldTiles(m).forEach { MjTile(it, w) } } }
    }
}

@Composable
internal fun MahjongSkin(s: MjState, ui: Ui, c: TableCtx) {
    val me = c.me.coerceIn(0, 3)
    val choose = ui.sec(Msg.CHOOSE)?.cells.orEmpty()
    val hand = ui.sec(Msg.HAND)!!.cells
    val acts = ui.actions().filter { it.tappable }
    val suitNames = listOf("萬", "筒", "條")
    // 첫 탭은 고르기, 같은 패를 다시 누르면 버린다.
    var armed by remember(c.moveCount) { mutableIntStateOf(-1) }
    Table(Surface.FELT) {
        Column(Modifier.fillMaxSize()) {
            FlowRow(Modifier.fillMaxWidth().padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                c.othersOf(4).forEach { q ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        SeatChip(q, c.name(q), c.live && s.turn == q, sub = (if (s.sichuan && s.phase != 0 && s.lack[q] >= 0) "✕${suitNames[s.lack[q]]} " else "") + stringResource(R.string.gt_tiles_n, s.hands[q].size))
                        if (s.melds[q].isNotEmpty()) MeldRow(s.melds[q], 13.dp)
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(6.dp)) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (s.result >= 0) {
                        val ron = s.phase == 2 && s.lastTile >= 0
                        Tag(stringResource(if (ron) R.string.ngx_cards_mj_ron else R.string.ngx_cards_mj_tsumo, c.name(s.result), s.score), color = Gk.Gold, fg = Color.Black, size = 15)
                        if (s.melds[s.result].isNotEmpty()) MeldRow(s.melds[s.result], 20.dp)
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            s.hands[s.result].forEach { MjTile(it, 26.dp) }
                            if (ron) MjTile(s.lastTile, 26.dp, glow = true)
                        }
                    }
                    Tag(stringResource(R.string.gt_wall_left, (s.tail - s.pos).coerceAtLeast(0)))
                    if (s.phase != 2 && s.lastBy >= 0 && s.discards.isNotEmpty() && s.result == Board.ONGOING) Tag(stringResource(R.string.ngx_cards_mj_last, c.name(s.lastBy)))
                    for (k in 0..3) {
                        val q = (me + k) % 4
                        val mine = s.discards.indices.filter { s.discBy.getOrNull(it) == q }
                        if (mine.isNotEmpty()) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Tag(c.name(q).take(6), size = 11)
                            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                mine.forEach { i -> MjTile(s.discards[i], 24.dp, glow = i == s.discards.lastIndex && s.lastBy >= 0) }
                            }
                        }
                    }
                    if (s.phase == 2 && s.lastTile >= 0 && s.result == Board.ONGOING) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (s.lastBy >= 0) Tag(c.name(s.lastBy))
                        MjTile(s.lastTile, 44.dp, glow = true)
                    }
                }
            }
            if (choose.isNotEmpty()) {
                Tag(stringResource(R.string.gt_lack), Modifier.align(Alignment.CenterHorizontally), color = Gk.Gold, fg = Color.Black, size = 15)
                ActionRow { choose.forEachIndexed { i, b -> GameBtn("✕ ${suitNames[i]} (${s.hands[me].count { it < 27 && it / 9 == i }})", big = true) { c.onCell(b) } } }
            }
            if (acts.isNotEmpty()) ActionRow {
                acts.forEach { a ->
                    when {
                        a.text == "胡" -> GameBtn("胡 " + stringResource(R.string.gt_win_hu), color = Gk.Good, big = true) { c.onCell(a) }
                        a.text == "碰" -> GameBtn("碰 " + stringResource(R.string.gt_pong)) { c.onCell(a) }
                        a.text == "槓" -> GameBtn("槓 " + stringResource(R.string.gt_kong)) { c.onCell(a) }
                        a.text == "⏭" -> GameBtn(stringResource(R.string.gt_pass), color = Gk.Warn) { c.onCell(a) }
                        else -> {
                            val start = s.lastTile - 2 + ((a.text.removePrefix("吃").toIntOrNull() ?: 1) - 1)
                            GameBtn(stringResource(R.string.gt_chow) + " " + (start..start + 2).joinToString(" ") { tileText(it) }) { c.onCell(a) }
                        }
                    }
                }
            }
            if (s.melds[me].isNotEmpty()) Box(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) { MeldRow(s.melds[me], 20.dp) }
            Column(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 8.dp)) {
                if (s.sichuan && s.lack[me] >= 0) Tag(stringResource(R.string.gt_my_lack, suitNames[s.lack[me]]))
                if (armed >= 0) Tag(stringResource(R.string.ngx_cards_mj_tap_again), color = Gk.Gold, fg = Color.Black)
                val myTiles = s.hands[me]
                val waits = remember(s, armed, me) {
                    val kept = when {
                        s.result != Board.ONGOING || s.phase == 0 -> null
                        s.turn == me && s.phase == 1 -> if (armed in myTiles.indices) myTiles.filterIndexed { i, _ -> i != armed }.toIntArray() else null
                        else -> myTiles
                    }
                    if (kept == null) emptyList() else (if (s.sichuan) MahjongSi else MahjongGuang).waits(s, me, kept)
                }
                if (waits.isNotEmpty()) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Tag(stringResource(R.string.ngx_cards_mj_waits), size = 12)
                    waits.forEach { MjTile(it, 22.dp) }
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val perRow = 7
                    val w = minOf(52.dp, (maxWidth - 2.dp * (perRow - 1)) / perRow)
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        myTiles.forEachIndexed { i, t ->
                            val cell = hand.getOrNull(i)
                            MjTile(
                                t, w, if (armed == i) Modifier.offset(y = (-8).dp) else Modifier,
                                dim = c.live && s.turn == me && s.phase == 1 && cell?.tappable != true, glow = armed == i,
                                onClick = cell?.takeIf { it.tappable }?.let { x -> { if (armed == i) c.onCell(x) else armed = i } },
                            )
                        }
                    }
                }
            }
        }
    }
}
