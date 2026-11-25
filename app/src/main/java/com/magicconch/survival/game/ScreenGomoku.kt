package com.magicconch.survival.game

import com.magicconch.survival.game.nest.tone
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.magicconch.survival.R
import com.magicconch.survival.game.nest.FitBox
import com.magicconch.survival.game.nest.GameTableScaffold
import com.magicconch.survival.game.nest.Gk
import com.magicconch.survival.game.nest.PlayerBar
import com.magicconch.survival.game.nest.ResultKind
import com.magicconch.survival.game.nest.ResultPanel
import com.magicconch.survival.game.nest.SetupChoice
import com.magicconch.survival.game.nest.SettingsDialog
import com.magicconch.survival.game.nest.SoloSetup
import com.magicconch.survival.game.nest.Surface
import com.magicconch.survival.game.nest.Table
import com.magicconch.survival.game.nest.TopAct
import com.magicconch.survival.game.nest.drawStone
import com.magicconch.survival.game.nest.drawWoodBoard
import com.magicconch.survival.power.PowerPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.random.Random

private const val KEY = "gomoku"
private const val WINS_KEY = "gomoku_wins"
private const val LOSSES_KEY = "gomoku_losses"
private const val DRAWS_KEY = "gomoku_draws"
private const val COUNTED_KEY = "gomoku_counted"
private val OPPONENTS = listOf(GameOpponent.EASY, GameOpponent.NORMAL, GameOpponent.HARD)
private val LEVELS = listOf(R.string.gm_easy, R.string.gm_normal, R.string.gm_hard)
private val STARS = intArrayOf(3, 7, 11)
private val PREVIEW_BELOW = 32.dp

@Composable
fun GomokuScreen(onBack: () -> Unit) {
    val store = rememberGameStore()
    val saver = saverOn()
    var game by remember { mutableStateOf(store.load(KEY)?.let { Gomoku.decode(it) }?.takeIf { it.opponent in OPPONENTS } ?: Gomoku.new(GameOpponent.NORMAL, true)) }
    var pickOpponent by remember { mutableIntStateOf(OPPONENTS.indexOf(game.opponent)) }
    var pickBlack by remember { mutableIntStateOf(if (game.humanBlack) 0 else 1) }
    var playing by rememberSaveable { mutableStateOf(false) }
    var confirmNew by remember { mutableStateOf(false) }

    fun commit(next: Gomoku) {
        // 되돌렸다가 다시 끝내도 한 판은 처음 결과로 한 번만 센다.
        if (!game.over && next.over && store.level(COUNTED_KEY) == 0) {
            store.saveLevel(COUNTED_KEY, 1)
            val key = when { next.winLine.isEmpty() -> DRAWS_KEY; next.humanBlack == !next.blackToMove -> WINS_KEY; else -> LOSSES_KEY }
            store.saveLevel(key, store.level(key) + 1)
        }
        game = next
        store.save(KEY, next.encode())
    }

    fun newGame() {
        store.saveLevel(COUNTED_KEY, 0)
        commit(Gomoku.new(OPPONENTS[pickOpponent], pickBlack == 0))
        playing = true
    }

    val over = game.winLine.isNotEmpty() || game.draw
    var settings by remember { mutableStateOf(false) }
    val options: @Composable () -> Unit = {
        SetupChoice(R.string.gt_level_pick, LEVELS.map { stringResource(it) }, pickOpponent, Gk.Gold) { pickOpponent = it }
        SetupChoice(R.string.gt_side_pick, listOf(stringResource(R.string.gm_black_first), stringResource(R.string.gm_white_second)), pickBlack, Gk.Gold) { pickBlack = it }
    }
    val wins = store.level(WINS_KEY)
    val losses = store.level(LOSSES_KEY)
    val draws = store.level(DRAWS_KEY)
    val record = stringResource(R.string.gm_gomoku_record, wins, losses, draws)
    if (!playing) {
        SoloSetup("gomoku", onBack, if (!over && game.moves.isNotEmpty()) ({ playing = true }) else null, ::newGame) {
            options()
            SetupHint(R.string.gm_gomoku_rule)
            if (wins + losses + draws > 0) SetupHint(record)
        }
        return
    }
    BackHandler { playing = false }
    if (settings) SettingsDialog({ settings = false; pickOpponent = OPPONENTS.indexOf(game.opponent); pickBlack = if (game.humanBlack) 0 else 1 }, { settings = false; newGame() }, options)

    // 어려움의 '상대 응수까지 읽기'는 계산이 두 배 가까이 든다. 절전 중에는 보통 단계로 둔다.
    LaunchedEffect(game, saver) {
        if (!game.computerToMove) return@LaunchedEffect
        val level = if (game.opponent == GameOpponent.HARD && PowerPolicy.gameAiDepth(2, saver) < 2) GameOpponent.NORMAL else game.opponent
        val snapshot = Gomoku(game.moves, level, game.humanBlack)
        val move = withContext(Dispatchers.Default) { GomokuAi.bestMove(snapshot, Random.Default) }
        if (move != null) commit(game.play(move))
    }

    val status = when {
        over -> null
        game.computerToMove -> stringResource(R.string.gm_thinking)
        else -> stringResource(R.string.gm_turn, stringResource(if (game.blackToMove) R.string.gm_black else R.string.gm_white))
    }
    val progress = moveProgress(game.moves.size, 180)
    if (confirmNew) ConfirmNewDialog({ confirmNew = false }, { confirmNew = false; newGame() })
    var pending by remember(game) { mutableIntStateOf(-1) }
    var hinted by remember(game) { mutableIntStateOf(-1) }
    val boardDesc = stringResource(
        R.string.gm_a11y_gomoku, game.moves.size,
        game.moves.lastOrNull()?.let { "${'A' + it % Gomoku.SIZE}${Gomoku.SIZE - it / Gomoku.SIZE}" } ?: stringResource(R.string.gm_a11y_none),
    )
    GameTableScaffold(
        R.string.gm_gomoku, status, !over && !game.computerToMove, { playing = false }, { if (game.moves.isNotEmpty() && !over) { confirmNew = true } else { newGame() } },
        onSettings = { settings = true },
        actions = {
            TopAct(stringResource(R.string.gm_hint), !over && !game.computerToMove) {
                hinted = GomokuAi.bestMove(Gomoku(game.moves, GameOpponent.NORMAL, game.humanBlack), Random.Default) ?: -1
            }
            TopAct(stringResource(R.string.gm_undo), remember(game) { game.undo() != null }) { game.undo()?.let { commit(it) } }
        },
        result = {
            if (over) {
                val iWon = game.winLine.isNotEmpty() && game.humanBlack == !game.blackToMove
                ResultPanel(
                    when { game.winLine.isEmpty() -> ResultKind.DRAW; iWon -> ResultKind.WIN; else -> ResultKind.LOSE },
                    stringResource(when { game.winLine.isEmpty() -> R.string.gt_draw_result; iWon -> R.string.gt_you_win; else -> R.string.gt_you_lose }),
                    if (game.winLine.isEmpty()) record else stringResource(R.string.gm_wins, stringResource(if (game.blackToMove) R.string.gm_white else R.string.gm_black)) + " · " + record,
                    primary = stringResource(R.string.gt_rematch), onPrimary = ::newGame,
                    secondary = stringResource(R.string.gt_to_setup), onSecondary = { settings = true },
                )
            }
        },
    ) {
        // 칸이 작은 화면에서는 첫 탭은 미리보기, 같은 칸을 다시 누르면 둔다.
        val place by rememberUpdatedState<(Int, Boolean) -> Unit> { i, preview ->
            if (!game.computerToMove && !over && game.board[i] == 0) {
                if (preview && pending != i) { pending = i } else { commit(game.play(i)) }
            }
        }
        Table(Surface.WOOD) {
            Column(Modifier.fillMaxSize()) {
                val aiActive = !over && game.computerToMove
                StoneBar(stringResource(R.string.nm_computer) + " · " + stringResource(LEVELS[OPPONENTS.indexOf(game.opponent).coerceAtLeast(0)]), !game.humanBlack, aiActive)
                FitBox(1f, Modifier.weight(1f).fillMaxSize()) {
                    val n = Gomoku.SIZE
                    Canvas(
                        Modifier.fillMaxSize().semantics { contentDescription = boardDesc; liveRegion = LiveRegionMode.Polite }.pointerInput(Unit) {
                            detectTapGestures { p ->
                                val cell = size.width / n.toFloat()
                                val x = (p.x / cell).toInt().coerceIn(0, n - 1)
                                val y = (p.y / cell).toInt().coerceIn(0, n - 1)
                                place(y * n + x, (size.width / n).toDp() < PREVIEW_BELOW)
                            }
                        },
                    ) {
                        drawWoodBoard()
                        // 돌은 칸 한가운데가 아니라 선이 만나는 곳에 놓는다. 바깥쪽 한 칸은 가장자리 여백이다.
                        val cell = size.width / n
                        fun at(i: Int) = Offset((i % n + 0.5f) * cell, (i / n + 0.5f) * cell)
                        val line = tone(Color(0xFF3B2A14), Color(0xFF9C8B6E))
                        for (k in 0 until n) {
                            val a = (k + 0.5f) * cell
                            drawLine(line, Offset(a, 0.5f * cell), Offset(a, (n - 0.5f) * cell), 1.2.dp.toPx() * 0.8f)
                            drawLine(line, Offset(0.5f * cell, a), Offset((n - 0.5f) * cell, a), 1.2.dp.toPx() * 0.8f)
                        }
                        for (sx in STARS) for (sy in STARS) drawCircle(line, cell * 0.1f, at(sy * n + sx))
                        val r = cell * 0.45f
                        val t = progress.value
                        game.moves.forEachIndexed { turn, i ->
                            // 방금 놓은 돌은 위에서 내려앉듯 커졌다 제자리를 찾는다.
                            val grow = if (turn == game.moves.lastIndex) 1.35f - 0.35f * t else 1f
                            drawStone(at(i), r * grow, turn % 2 == 0)
                        }
                        game.moves.lastOrNull()?.let { drawCircle(Gk.Bad, cell * 0.11f, at(it)) }
                        if (hinted >= 0) drawCircle(Color(0xFF4FC3F7), r, at(hinted), style = Stroke(cell * 0.09f))
                        if (pending >= 0) {
                            drawCircle((if (game.blackToMove) Color(0xFF111111) else Color(0xFFF2F0E8)).copy(alpha = 0.6f), r, at(pending))
                            drawCircle(Gk.Gold, r, at(pending), style = Stroke(cell * 0.07f))
                        }
                        game.winLine.forEach { drawCircle(Gk.Gold, r + cell * 0.04f, at(it), style = Stroke(cell * 0.09f)) }
                    }
                }
                StoneBar(stringResource(R.string.gt_you), game.humanBlack, !over && !game.computerToMove)
            }
        }
    }
}

@Composable
private fun StoneBar(name: String, black: Boolean, active: Boolean) {
    PlayerBar(name, active, {
        Box(Modifier.size(20.dp).clip(CircleShape).background(if (black) Color(0xFF111111) else Color(0xFFF2F0E8)).border(1.dp, Color(0x99FFFFFF), CircleShape))
    })
}
