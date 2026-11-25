package com.magicconch.survival.game

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.magicconch.survival.R
import com.magicconch.survival.game.nest.CARD_RATIO
import com.magicconch.survival.game.nest.GameBtn
import com.magicconch.survival.game.nest.GameTableScaffold
import com.magicconch.survival.game.nest.Gk
import com.magicconch.survival.game.nest.ResultKind
import com.magicconch.survival.game.nest.ResultPanel
import com.magicconch.survival.game.nest.SoloSetup
import com.magicconch.survival.game.nest.Surface
import com.magicconch.survival.game.nest.Table
import com.magicconch.survival.game.nest.TopAct
import com.magicconch.survival.game.nest.drawCardBack
import com.magicconch.survival.game.nest.drawPlayingCard
import com.magicconch.survival.game.nest.drawSuit
import kotlin.random.Random

private const val KEY = "solitaire"
private const val MOVES_KEY = "solitaire_moves"
private const val UNDO_LIMIT = 200
private const val DOWN_STEP = 0.13f
private const val UP_STEP = 0.36f
private const val FULL_HEIGHT_CARDS = 3.2f
private val RANKS = listOf("A", "2", "3", "4", "5", "6", "7", "8", "9", "10", "J", "Q", "K")
private const val SUITS = "♠♥♦♣"

private fun cardName(c: Int) = SUITS[Card.suit(c)] + RANKS[Card.rank(c)]

private sealed interface Hit {
    data object Stock : Hit
    data object Waste : Hit
    data class Pile(val suit: Int) : Hit
    data class Column(val col: Int, val index: Int) : Hit
}

@Composable
fun SolitaireScreen(onBack: () -> Unit) {
    val store = rememberGameStore()
    var game by remember { mutableStateOf(store.load(KEY)?.let { Solitaire.decode(it) } ?: Solitaire.deal(Random.Default)) }
    var selected by remember { mutableStateOf<SolSource?>(null) }
    var history by remember { mutableStateOf(emptyList<Solitaire>()) }
    var playing by rememberSaveable { mutableStateOf(false) }
    var fresh by remember { mutableStateOf(false) }
    var confirmNew by remember { mutableStateOf(false) }
    var moves by remember { mutableStateOf(store.level(MOVES_KEY)) }
    var hint by remember { mutableStateOf<SolHint?>(null) }
    var noHint by remember { mutableStateOf(false) }

    fun newGame() {
        moves = 0
        store.saveLevel(MOVES_KEY, 0)
        hint = null
        noHint = false
        history = emptyList()
        selected = null
        game = Solitaire.deal(Random.Default)
        fresh = true
        store.save(KEY, game.encode())
        playing = true
    }

    if (!playing) {
        SoloSetup("solitaire", onBack, if (!game.won && store.load(KEY) != null) ({ playing = true }) else null, ::newGame) { SetupHint(R.string.gm_sol_hint) }
        return
    }
    BackHandler { playing = false }

    fun commit(next: Solitaire) {
        history = (history + game).takeLast(UNDO_LIMIT)
        fresh = false
        game = next
        selected = null
        hint = null
        noHint = false
        moves++
        store.saveLevel(MOVES_KEY, moves)
        store.save(KEY, next.encode())
    }

    fun tap(hit: Hit) {
        val sel = selected
        when (hit) {
            Hit.Stock -> game.draw()?.let { commit(it) }
            Hit.Waste -> when {
                sel == SolSource.Waste -> game.autoTarget(sel)?.let { t -> game.move(sel, t)?.let { commit(it) } } ?: run { selected = null }
                game.cardsAt(SolSource.Waste) != null -> selected = SolSource.Waste
                else -> selected = null
            }
            is Hit.Pile -> when {
                sel == SolSource.Foundation(hit.suit) -> game.autoTarget(sel)?.let { t -> game.move(sel, t)?.let { commit(it) } } ?: run { selected = null }
                sel != null && game.canMove(sel, SolTarget.Foundation) -> game.move(sel, SolTarget.Foundation)?.let { commit(it) }
                game.cardsAt(SolSource.Foundation(hit.suit)) != null -> selected = SolSource.Foundation(hit.suit)
                else -> selected = null
            }
            is Hit.Column -> {
                val src = SolSource.Column(hit.col, hit.index)
                when {
                    sel != null && sel != src && game.canMove(sel, SolTarget.Column(hit.col)) ->
                        game.move(sel, SolTarget.Column(hit.col))?.let { commit(it) }
                    hit.index >= 0 && game.cardsAt(src) != null ->
                        if (sel == src) game.autoTarget(src)?.let { t -> game.move(src, t)?.let { commit(it) } } ?: run { selected = null }
                        else selected = src
                    else -> selected = null
                }
            }
        }
    }

    if (confirmNew) ConfirmNewDialog({ confirmNew = false }, { confirmNew = false; newGame() })

    GameTableScaffold(
        R.string.gm_solitaire, if (noHint) stringResource(R.string.gm_sol_no_hint) else stringResource(R.string.gm_sol_moves, moves), false, { playing = false }, { if (!game.won && !fresh) { confirmNew = true } else { newGame() } },
        actions = {
            TopAct(stringResource(R.string.gm_hint), !game.won) {
                selected = null
                hint = game.hint()
                noHint = hint == null
            }
            TopAct(stringResource(R.string.gm_undo), history.isNotEmpty()) {
                history.lastOrNull()?.let {
                    game = it
                    history = history.dropLast(1)
                    selected = null
                    hint = null
                    noHint = false
                    moves = (moves - 1).coerceAtLeast(0)
                    store.saveLevel(MOVES_KEY, moves)
                    store.save(KEY, it.encode())
                }
            }
        },
        result = {
            if (game.won) ResultPanel(
                ResultKind.WIN, stringResource(R.string.gm_won), null,
                primary = stringResource(R.string.gt_rematch), onPrimary = ::newGame,
                secondary = stringResource(R.string.nest_leave), onSecondary = onBack,
            )
        },
    ) {
        Table(Surface.FELT) {
            SolitaireBoard(game, selected, hint, ::tap) { src, dst -> game.move(src, dst)?.let { commit(it) } ?: run { selected = null } }
            if (game.canFinish && !game.won) {
                GameBtn(
                    stringResource(R.string.gm_sol_finish), Modifier.align(Alignment.BottomCenter).padding(14.dp), big = true,
                ) { game.finish()?.let { commit(it) } }
            }
        }
    }
}

/** 열마다 카드 간격을 줄여 화면 안에 모두 들어오게 한다. 그리기와 누르기가 같은 값을 쓴다. */
private fun stepFactor(cards: Int, down: Int, h: Float, room: Float): Float {
    if (cards <= 1) return 1f
    val d = minOf(down, cards - 1)
    val need = (d * DOWN_STEP + (cards - 1 - d) * UP_STEP) * h
    val have = room - h
    return if (need <= have) 1f else (have / need).coerceAtLeast(0.2f)
}

/** 끌고 있는 카드. [origin] 은 집은 카드의 원래 왼쪽 위, [delta] 는 손가락이 움직인 거리. */
private data class SolDrag(val src: SolSource, val origin: Offset, val delta: Offset)

/** 그리기·누르기·끌기가 함께 쓰는 자리 계산. */
private class SolGeo(val g: Float, val w: Float, val height: Float) {
    val h = w * CARD_RATIO
    val tableauY = g + h + g * 3
    fun x(col: Int) = g + col * (w + g)
    fun k(game: Solitaire, col: Int) = stepFactor(game.columns[col].size, game.down[col], h, height - tableauY - g)
    fun cardY(game: Solitaire, col: Int, index: Int): Float {
        val k = k(game, col)
        var y = tableauY
        for (i in 0 until index) y += h * k * if (i < game.down[col]) DOWN_STEP else UP_STEP
        return y
    }
    private fun colAt(p: Offset) = ((p.x - g / 2f) / (w + g)).toInt().coerceIn(0, 6)

    fun hit(game: Solitaire, p: Offset): Hit? {
        val col = colAt(p)
        if (p.y < g + h + g) {
            if (p.y < g || p.y > g + h) return null
            return when (col) { 0 -> Hit.Stock; 1 -> Hit.Waste; in 3..6 -> Hit.Pile(col - 3); else -> null }
        }
        val cards = game.columns[col]
        val k = k(game, col)
        var index = -1
        var y = tableauY
        for (i in cards.indices) {
            val next = y + h * k * (if (i < game.down[col]) DOWN_STEP else UP_STEP)
            val bottom = if (i == cards.lastIndex) y + h else next
            if (p.y in y..bottom) index = i
            y = next
        }
        return Hit.Column(col, index)
    }

    /** 끌어 온 카드를 놓을 곳. 위쪽 줄 오른쪽 네 칸은 파운데이션, 아래쪽은 그 열. */
    fun target(p: Offset): SolTarget? {
        val col = colAt(p)
        return if (p.y < g + h + g) (if (col >= 3) SolTarget.Foundation else null) else SolTarget.Column(col)
    }

    fun source(game: Solitaire, hit: Hit?): Pair<SolSource, Offset>? = when (hit) {
        Hit.Waste -> SolSource.Waste.takeIf { game.cardsAt(it) != null }?.let { it to Offset(x(1), g) }
        is Hit.Pile -> SolSource.Foundation(hit.suit).takeIf { game.cardsAt(it) != null }?.let { it to Offset(x(3 + hit.suit), g) }
        is Hit.Column -> SolSource.Column(hit.col, hit.index).takeIf { hit.index >= 0 && game.cardsAt(it) != null }
            ?.let { it to Offset(x(hit.col), cardY(game, hit.col, hit.index)) }
        else -> null
    }
}

@Composable
private fun SolitaireBoard(game: Solitaire, selected: SolSource?, hint: SolHint?, onTap: (Hit) -> Unit, onDrop: (SolSource, SolTarget) -> Unit) {
    val measurer = rememberTextMeasurer()
    val tap by rememberUpdatedState(onTap)
    val drop by rememberUpdatedState(onDrop)
    val density = LocalDensity.current
    var drag by remember { mutableStateOf<SolDrag?>(null) }
    val none = stringResource(R.string.gm_a11y_none)
    val desc = stringResource(
        R.string.gm_a11y_solitaire, game.stock.size, game.waste.lastOrNull()?.let(::cardName) ?: none, game.foundations.sumOf { it.size },
        selected?.let { game.cardsAt(it)?.firstOrNull() }?.let(::cardName) ?: none,
    )
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val widest = if (maxWidth < 640.dp) maxWidth else 640.dp
        val gapDp = widest * 0.012f
        // 가장 긴 열(뒤집힌 6장 + 13장)도 간격 하한 안에서 화면에 들어오도록 높이에도 맞춘다.
        val wDp = minOf((widest - gapDp * 8) / 7, (maxHeight - gapDp * 5) / (CARD_RATIO * FULL_HEIGHT_CARDS)).coerceAtLeast(1.dp)
        val boxW = wDp * 7 + gapDp * 8
        val hPx = with(density) { maxHeight.toPx() }
        Canvas(
            Modifier.widthIn(max = boxW).fillMaxSize()
                .semantics { contentDescription = desc }
                .pointerInput(game, wDp, hPx) {
                    val geo = SolGeo(gapDp.toPx(), wDp.toPx(), hPx)
                    val slop = viewConfiguration.touchSlop
                    // 손을 떼기 전에 조금이라도 움직이면 끌기, 아니면 누르기.
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val hit = geo.hit(game, down.position)
                        val src = geo.source(game, hit)
                        var dragging = false
                        try {
                            while (true) {
                                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                val moved = c.position - down.position
                                if (!c.pressed) {
                                    c.consume()
                                    if (dragging) geo.target(c.position)?.let { t -> drop(src!!.first, t) }
                                    else if (hit != null) tap(hit)
                                    break
                                }
                                if (!dragging && src != null && moved.getDistance() > slop) dragging = true
                                if (dragging) {
                                    drag = SolDrag(src!!.first, src.second, moved)
                                    c.consume()
                                }
                            }
                        } finally {
                            drag = null
                        }
                    }
                },
        ) {
            val g = gapDp.toPx()
            val w = wDp.toPx()
            val h = w * CARD_RATIO
            fun x(col: Int) = g + col * (w + g)
            val rad = CornerRadius(w * 0.09f)
            val slotC = Color(0x55FFFFFF)

            fun slot(at: Offset) {
                drawRoundRect(Color(0x22000000), at, Size(w, h), rad)
                drawRoundRect(slotC, at, Size(w, h), rad, style = Stroke(2.dp.toPx()))
            }
            fun outline(at: Offset, height: Float, color: Color, width: Float) =
                drawRoundRect(color, at, Size(w, height), rad, style = Stroke(width))

            fun face(card: Int, at: Offset) = translate(at.x, at.y) { drawPlayingCard(measurer, card, w, h) }
            fun back(at: Offset) = translate(at.x, at.y) { drawCardBack(w, h) }

            // 고른(또는 끌고 있는) 카드를 놓을 수 있는 곳을 밝혀 준다.
            val dragging = drag
            val sel = dragging?.src ?: selected
            val hintC = Color(0xCC4BE37A)

            // 위쪽 줄: 뽑을 더미, 뒤집은 더미, 무늬별 더미 4개
            val topY = g
            if (game.stock.isNotEmpty()) {
                back(Offset(x(0), topY))
                centeredText(measurer, game.stock.size.toString(), Offset(x(0) + w / 2f, topY + h / 2f), w * 0.3f, Color.White, outline = Color(0xFF10234D))
            } else {
                slot(Offset(x(0), topY))
                if (game.waste.isNotEmpty()) centeredText(measurer, "↻", Offset(x(0) + w / 2f, topY + h / 2f), w * 0.55f, Gk.OnDark)
            }
            val wasteAt = Offset(x(1), topY)
            val wasteShown = if (dragging?.src == SolSource.Waste) game.waste.dropLast(1) else game.waste
            wasteShown.lastOrNull()?.let { face(it, wasteAt) } ?: slot(wasteAt)
            if (sel == SolSource.Waste && dragging == null) outline(wasteAt, h * 0.99f, Gk.Gold, 3.dp.toPx())
            val toFoundation = sel != null && game.canMove(sel, SolTarget.Foundation)
            for (s in 0 until 4) {
                val at = Offset(x(3 + s), topY)
                val pile = if (dragging?.src == SolSource.Foundation(s)) game.foundations[s].dropLast(1) else game.foundations[s]
                val top = pile.lastOrNull()
                if (top != null) face(top, at)
                else {
                    slot(at)
                    drawSuit(s, at.x + w / 2f, at.y + h / 2f, w * 0.5f, Color(0x88FFFFFF))
                }
                if (sel == SolSource.Foundation(s)) { if (dragging == null) outline(at, h * 0.99f, Gk.Gold, 3.dp.toPx()) }
                else if (toFoundation) outline(at, h * 0.99f, hintC, 2.dp.toPx())
            }

            // 아래쪽 줄: 일곱 열
            val tableauY = topY + h + g * 3
            val room = size.height - tableauY - g
            for (c in 0 until 7) {
                val cards = game.columns[c]
                val canDrop = sel != null && (sel as? SolSource.Column)?.col != c && game.canMove(sel, SolTarget.Column(c))
                if (cards.isEmpty()) {
                    slot(Offset(x(c), tableauY))
                    if (canDrop) outline(Offset(x(c), tableauY), h, hintC, 3.dp.toPx())
                    continue
                }
                val k = stepFactor(cards.size, game.down[c], h, room)
                var y = tableauY
                val chosenFrom = (sel as? SolSource.Column)?.takeIf { it.col == c }?.index ?: Int.MAX_VALUE
                val shown = if (dragging != null && chosenFrom != Int.MAX_VALUE) chosenFrom else cards.size
                if (shown == 0) slot(Offset(x(c), tableauY))
                for (i in 0 until shown) {
                    val at = Offset(x(c), y)
                    if (i < game.down[c]) back(at) else face(cards[i], at)
                    if (i >= chosenFrom) drawChosen(at, w, h, i == cards.lastIndex, k)
                    if (i == shown - 1 && canDrop) outline(at, h * 0.99f, hintC, 3.dp.toPx())
                    y += h * k * if (i < game.down[c]) DOWN_STEP else UP_STEP
                }
            }

            // 힌트: 옮길 카드와 놓을 곳을 함께 표시한다.
            hint?.let { shown ->
                val c = Color(0xFF4FC3F7)
                val stroke = 4.dp.toPx()
                fun cardTop(col: Int, index: Int): Offset {
                    val k = stepFactor(game.columns[col].size, game.down[col], h, room)
                    var y = tableauY
                    for (i in 0 until index) y += h * k * if (i < game.down[col]) DOWN_STEP else UP_STEP
                    return Offset(x(col), y)
                }
                when (val s = shown.src) {
                    null -> outline(Offset(x(0), topY), h * 0.99f, c, stroke)
                    SolSource.Waste -> outline(wasteAt, h * 0.99f, c, stroke)
                    is SolSource.Foundation -> outline(Offset(x(3 + s.suit), topY), h * 0.99f, c, stroke)
                    is SolSource.Column -> {
                        val at = cardTop(s.col, s.index)
                        outline(at, cardTop(s.col, game.columns[s.col].lastIndex).y + h - at.y, c, stroke)
                    }
                }
                when (val d = shown.dst) {
                    null -> Unit
                    SolTarget.Foundation -> shown.src?.let { game.cardsAt(it)?.firstOrNull() }?.let { outline(Offset(x(3 + Card.suit(it)), topY), h * 0.99f, c, stroke) }
                    is SolTarget.Column -> {
                        val n = game.columns[d.col].size
                        outline(if (n == 0) Offset(x(d.col), tableauY) else cardTop(d.col, n - 1), h * 0.99f, c, stroke)
                    }
                }
            }

            // 끌고 있는 카드는 손가락을 따라 맨 위에 그린다.
            if (dragging != null) {
                val lifted = game.cardsAt(dragging.src).orEmpty()
                val src = dragging.src
                val k = if (src is SolSource.Column) stepFactor(game.columns[src.col].size, game.down[src.col], h, room) else 1f
                lifted.forEachIndexed { i, card ->
                    val at = dragging.origin + dragging.delta + Offset(0f, i * h * k * UP_STEP)
                    face(card, at)
                    outline(at, h * 0.99f, Gk.Gold, 2.dp.toPx())
                }
            }
        }
    }
}

private fun DrawScope.drawChosen(at: Offset, w: Float, h: Float, last: Boolean, k: Float) {
    val visible = if (last) h * 0.99f else h * k * UP_STEP
    drawRoundRect(Gk.Gold.copy(alpha = 0.28f), at, Size(w, visible), CornerRadius(w * 0.09f))
    drawRoundRect(Gk.Gold, at, Size(w, visible), CornerRadius(w * 0.09f), style = Stroke(2.5.dp.toPx()))
}
