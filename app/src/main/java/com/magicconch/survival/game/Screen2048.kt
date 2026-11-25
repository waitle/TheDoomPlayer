package com.magicconch.survival.game

import com.magicconch.survival.game.nest.tone
import com.magicconch.survival.game.nest.fillOrOutline
import com.magicconch.survival.ui.AppLook
import androidx.compose.foundation.border
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp as lerpOffset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicconch.survival.R
import com.magicconch.survival.game.nest.FitBox
import com.magicconch.survival.game.nest.GameTableScaffold
import com.magicconch.survival.game.nest.ResultKind
import com.magicconch.survival.game.nest.ResultPanel
import com.magicconch.survival.game.nest.SoloSetup
import com.magicconch.survival.game.nest.TopAct
import com.magicconch.survival.game.nest.swipe
import com.magicconch.survival.game.nest.tile2048
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

private const val KEY = "2048"
/** 한 턴의 움직임 중 타일이 미끄러지는 앞부분. 나머지는 합쳐진 타일을 강조한다. */
private const val SLIDE_PART = 0.7f
private val BOARD get() = tone(Color(0xFFBBADA0), Color.Black)
private val PAGE get() = tone(Color(0xFFFAF8EF), Color.Black)

@Composable
fun Game2048Screen(onBack: () -> Unit) {
    val store = rememberGameStore()
    var game by remember { mutableStateOf(store.load(KEY)?.let { Game2048.decode(it) } ?: Game2048.new(Random.Default)) }
    var turn by remember { mutableStateOf<Turn2048?>(null) }
    var playing by rememberSaveable { mutableStateOf(false) }
    var confirmNew by remember { mutableStateOf(false) }
    var previous by remember { mutableStateOf<Game2048?>(null) }

    fun newGame() {
        turn = null
        previous = null
        game = Game2048.new(Random.Default, game.best)
        store.save(KEY, game.encode())
        playing = true
    }

    if (!playing) {
        SoloSetup("2048", onBack, if (!game.over && store.load(KEY) != null) ({ playing = true }) else null, ::newGame)
        return
    }
    BackHandler { playing = false }

    val progress = moveProgress(turn, 200)
    val haptic = LocalHapticFeedback.current
    fun swipeTo(dir: Dir2048) {
        val t = game.move(dir, Random.Default) ?: return
        previous = game
        turn = t
        game = t.game
        store.save(KEY, game.encode())
        if (t.merged.isNotEmpty()) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    if (confirmNew) ConfirmNewDialog({ confirmNew = false }, { confirmNew = false; newGame() })

    val boardDesc = stringResource(R.string.gm_a11y_2048, game.cells.toList().chunked(4).joinToString(", ") { it.joinToString(" ") })
    val moveActions = listOf(
        stringResource(R.string.gm_move_left) to Dir2048.LEFT, stringResource(R.string.gm_move_right) to Dir2048.RIGHT,
        stringResource(R.string.gm_move_up) to Dir2048.UP, stringResource(R.string.gm_move_down) to Dir2048.DOWN,
    ).map { (label, dir) -> CustomAccessibilityAction(label) { swipeTo(dir); true } }

    GameTableScaffold(
        R.string.gm_2048, null, false, { playing = false }, { if (game.score > 0 && !game.over) { confirmNew = true } else { newGame() } },
        actions = {
            TopAct(stringResource(R.string.gm_undo), previous != null) {
                previous?.let { game = game.undoTo(it); previous = null; turn = null; store.save(KEY, game.encode()) }
            }
        },
        result = {
            if (game.over) ResultPanel(
                ResultKind.NEUTRAL, stringResource(R.string.gm_2048_over), stringResource(R.string.gm_score) + " " + game.score,
                primary = stringResource(R.string.gt_rematch), onPrimary = ::newGame,
                secondary = stringResource(R.string.nest_leave), onSecondary = onBack,
            )
        },
    ) {
        // 판 밖에서 밀어도 움직인다.
        Column(
            Modifier.fillMaxSize().background(PAGE).swipe { d ->
                swipeTo(when (d) { 0 -> Dir2048.LEFT; 1 -> Dir2048.RIGHT; 2 -> Dir2048.UP; else -> Dir2048.DOWN })
            }.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("2048", color = tone(Color(0xFF776E65), Color(0xFFB8AFA5)), fontSize = 40.sp, fontWeight = FontWeight.Black, maxLines = 1, softWrap = false, modifier = Modifier.weight(1.2f))
                Score(R.string.gm_score, game.score, Modifier.weight(1f))
                Score(R.string.gm_best, game.best, Modifier.weight(1f))
            }
            Text(
                stringResource(if (game.reached) R.string.gm_2048_win else R.string.gm_2048_hint),
                color = tone(Color(0xFF776E65), Color(0xFFB8AFA5)), fontSize = 14.sp, fontWeight = if (game.reached) FontWeight.Bold else FontWeight.Normal,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
            )
            FitBox(1f, Modifier.weight(1f).fillMaxWidth()) { Board2048(game, turn, progress, boardDesc, moveActions) }
        }
    }
}

@Composable
private fun Score(label: Int, value: Int, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(8.dp)).background(BOARD).then(if (AppLook.black) Modifier.border(1.dp, Color(0xFF8C8279), RoundedCornerShape(8.dp)) else Modifier).padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(label), fontSize = 12.sp, color = Color(0xFFEEE4DA), fontWeight = FontWeight.Bold, maxLines = 1)
        Text(value.toString(), fontSize = 22.sp, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun Board2048(game: Game2048, turn: Turn2048?, progress: State<Float>, desc: String, moves: List<CustomAccessibilityAction>) {
    val measurer = rememberTextMeasurer()
    Canvas(Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)).background(BOARD).semantics { contentDescription = desc; customActions = moves }) {
        val gap = size.width * 0.025f
        val cell = (size.width - gap * 5) / 4
        fun pos(i: Int) = Offset(gap + (i % 4) * (cell + gap), gap + (i / 4) * (cell + gap))

        fun tile(v: Int, at: Offset, scale: Float) {
            val s = cell * scale
            val corner = at + Offset(cell * (1 - scale) / 2f, cell * (1 - scale) / 2f)
            val (bg, fg) = tile2048(Integer.numberOfTrailingZeros(v))
            fillOrOutline(bg, corner, Size(s, s), CornerRadius(cell * 0.07f))
            val digits = v.toString().length
            val font = cell * when {
                digits <= 2 -> 0.5f
                digits == 3 -> 0.4f
                digits == 4 -> 0.31f
                else -> 0.25f
            } * scale
            centeredText(measurer, v.toString(), corner + Offset(s / 2f, s / 2f), font, fg)
        }

        for (i in 0 until 16) fillOrOutline(tile2048(0).first, pos(i), Size(cell, cell), CornerRadius(cell * 0.07f))
        val t = progress.value
        if (turn != null && t < SLIDE_PART) {
            val slide = t / SLIDE_PART
            turn.slides.forEach { s -> tile(s.value, lerpOffset(pos(s.from), pos(s.to), slide), 1f) }
            tile(turn.game.cells[turn.spawn], pos(turn.spawn), 0.4f + 0.6f * t)
        } else if (turn != null && t < 1f) {
            val pop = sin(PI.toFloat() * (t - SLIDE_PART) / (1f - SLIDE_PART))
            turn.game.cells.forEachIndexed { i, v ->
                if (v != 0) tile(v, pos(i), when { i == turn.spawn -> 0.4f + 0.6f * t; i in turn.merged -> 1f + 0.16f * pop; else -> 1f })
            }
        } else {
            game.cells.forEachIndexed { i, v -> if (v != 0) tile(v, pos(i), 1f) }
        }
    }
}
