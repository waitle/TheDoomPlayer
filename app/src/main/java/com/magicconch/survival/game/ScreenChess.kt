package com.magicconch.survival.game

import com.magicconch.survival.game.nest.tone
import com.magicconch.survival.ui.AppLook
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import com.magicconch.survival.ui.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicconch.survival.R
import com.magicconch.survival.game.nest.FitBox
import com.magicconch.survival.game.nest.GameTableScaffold
import com.magicconch.survival.game.nest.PlayerBar
import com.magicconch.survival.game.nest.ResultKind
import com.magicconch.survival.game.nest.ResultPanel
import com.magicconch.survival.game.nest.SetupChoice
import com.magicconch.survival.game.nest.SettingsDialog
import com.magicconch.survival.game.nest.SoloSetup
import com.magicconch.survival.game.nest.Surface
import com.magicconch.survival.game.nest.Table
import com.magicconch.survival.game.nest.TopAct
import com.magicconch.survival.game.nest.drawChessPiece
import com.magicconch.survival.power.PowerPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.random.Random

private const val KEY = "chess"
private const val GLYPHS = " ♟♞♝♜♛♚"
private val OPPONENTS = listOf(GameOpponent.EASY, GameOpponent.NORMAL, GameOpponent.HARD)
private val LEVELS = listOf(R.string.gm_easy, R.string.gm_normal, R.string.gm_hard)
private val START_COUNT = intArrayOf(0, 8, 2, 2, 2, 1, 1)

private fun glyph(kind: Int) = GLYPHS[kind].toString() + "︎"

@Composable
fun ChessScreen(onBack: () -> Unit) {
    val store = rememberGameStore()
    val saver = saverOn()
    var game by remember { mutableStateOf(store.load(KEY)?.let { ChessGame.decode(it) }?.takeIf { it.opponent in OPPONENTS } ?: ChessGame.new(GameOpponent.NORMAL, true)) }
    var pickOpponent by remember { mutableIntStateOf(OPPONENTS.indexOf(game.opponent)) }
    var pickWhite by remember { mutableIntStateOf(if (game.humanWhite) 0 else 1) }
    var selected by remember { mutableIntStateOf(-1) }
    var promotion by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var playing by rememberSaveable { mutableStateOf(false) }
    var confirmNew by remember { mutableStateOf(false) }

    fun newGame() {
        game = ChessGame.new(OPPONENTS[pickOpponent], pickWhite == 0)
        selected = -1
        store.save(KEY, game.encode())
        playing = true
    }

    var settings by remember { mutableStateOf(false) }
    val options: @Composable () -> Unit = {
        SetupChoice(R.string.gt_level_pick, LEVELS.map { stringResource(it) }, pickOpponent, Color(0xFFD9A860)) { pickOpponent = it }
        SetupChoice(R.string.gt_side_pick, listOf(stringResource(R.string.gm_white), stringResource(R.string.gm_black)), pickWhite, Color(0xFFD9A860)) { pickWhite = it }
    }
    if (!playing) {
        val resume = game.status == ChessStatus.PLAYING && game.fens.size > 1
        SoloSetup("chess", onBack, if (resume) ({ playing = true }) else null, ::newGame, options)
        return
    }
    BackHandler { playing = false }
    if (settings) SettingsDialog({ settings = false; pickOpponent = OPPONENTS.indexOf(game.opponent); pickWhite = if (game.humanWhite) 0 else 1 }, { settings = false; newGame() }, options)

    val progress = moveProgress(game.fens.size)

    fun play(m: ChessMove) {
        game = game.play(m)
        selected = -1
        store.save(KEY, game.encode())
    }

    // 컴퓨터 차례면 다른 스레드에서 수를 찾는다. 판이 바뀌거나 화면을 떠나면 탐색은 바로 멈춘다.
    LaunchedEffect(game, saver) {
        if (!game.computerToMove) return@LaunchedEffect
        val base = when (game.opponent) {
            GameOpponent.EASY -> 1
            GameOpponent.NORMAL -> 2
            else -> 3
        }
        val blunder = when (game.opponent) {
            GameOpponent.EASY -> 0.35f
            GameOpponent.NORMAL -> 0.08f
            else -> 0f
        }
        val pos = game.pos
        val fens = game.fens
        val move = withContext(Dispatchers.Default) {
            val seen = fens.mapNotNull { ChessPos.fromFen(it)?.positionKey() }.toSet()
            ChessAi.bestMove(pos, PowerPolicy.gameAiDepth(base, saver), Random.Default, blunder, PowerPolicy.gameAiNodes(saver), seen) { !isActive }
        }
        if (move != null) play(move)
    }

    fun tap(sq: Int) {
        if (game.status != ChessStatus.PLAYING || game.computerToMove) return
        val sign = if (game.pos.whiteToMove) 1 else -1
        val options = game.legal.filter { it.from == selected && it.to == sq }
        when {
            options.isNotEmpty() -> if (options.size > 1) promotion = selected to sq else play(options[0])
            game.pos.board[sq] * sign > 0 && sq != selected -> selected = sq
            else -> selected = -1
        }
    }

    val over = game.status != ChessStatus.PLAYING
    val inCheck = !over && game.pos.inCheck(game.pos.whiteToMove)
    val status = when {
        over -> null
        inCheck -> stringResource(R.string.gm_check)
        game.computerToMove -> stringResource(R.string.gm_thinking)
        else -> stringResource(R.string.gm_turn, stringResource(if (game.pos.whiteToMove) R.string.gm_white else R.string.gm_black))
    }

    if (confirmNew) ConfirmNewDialog({ confirmNew = false }, { confirmNew = false; newGame() })

    GameTableScaffold(
        R.string.gm_chess, status, !over && !game.computerToMove, { playing = false }, { if (game.fens.size > 1 && !over) { confirmNew = true } else { newGame() } },
        onSettings = { settings = true },
        actions = {
            TopAct(stringResource(R.string.gm_undo), remember(game) { game.undo() != null }) {
                game.undo()?.let { game = it; selected = -1; store.save(KEY, it.encode()) }
            }
        },
        result = {
            if (over) {
                val mated = game.status == ChessStatus.CHECKMATE
                val iLost = game.pos.whiteToMove == game.humanWhite
                val reason = when (game.status) {
                    ChessStatus.STALEMATE -> R.string.gm_stalemate
                    ChessStatus.FIFTY_MOVES -> R.string.gm_draw_fifty
                    ChessStatus.MATERIAL -> R.string.gm_draw_material
                    ChessStatus.REPETITION -> R.string.gm_draw_repeat
                    else -> R.string.gm_mate
                }
                val loser = if (game.pos.whiteToMove) R.string.gm_black else R.string.gm_white
                ResultPanel(
                    when { !mated -> ResultKind.DRAW; iLost -> ResultKind.LOSE; else -> ResultKind.WIN },
                    stringResource(when { !mated -> R.string.gt_draw_result; iLost -> R.string.gt_you_lose; else -> R.string.gt_you_win }),
                    if (mated) stringResource(R.string.gm_mate, stringResource(loser)) else stringResource(reason),
                    primary = stringResource(R.string.gt_rematch), onPrimary = ::newGame,
                    secondary = stringResource(R.string.gt_to_setup), onSecondary = { settings = true },
                )
            }
        },
    ) {
        Table(Surface.SLATE) {
            Column(Modifier.fillMaxSize()) {
                // 내 말이 아래에 온다. 줄에 잡은 말을 함께 보여 준다.
                val meWhite = game.humanWhite
                val whiteTurn = game.pos.whiteToMove
                SideBar(stringResource(R.string.nm_computer) + " · " + stringResource(LEVELS[OPPONENTS.indexOf(game.opponent).coerceAtLeast(0)]), !meWhite, !over && whiteTurn != meWhite, game)
                FitBox(1f, Modifier.weight(1f).fillMaxSize()) { ChessBoard(game, selected, progress, ::tap) }
                SideBar(stringResource(R.string.gt_you), meWhite, !over && whiteTurn == meWhite, game)
            }
        }
    }

    promotion?.let { (from, to) ->
        AlertDialog(
            onDismissRequest = { promotion = null },
            title = { Text(stringResource(R.string.gm_promote)) },
            text = {
                Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)) {
                    listOf(Piece.QUEEN to R.string.gm_queen, Piece.ROOK to R.string.gm_rook, Piece.BISHOP to R.string.gm_bishop, Piece.KNIGHT to R.string.gm_knight).forEach { (kind, name) ->
                        val label = stringResource(name)
                        TextButton(onClick = { promotion = null; play(ChessMove(from, to, kind)) }, modifier = Modifier.semantics { contentDescription = label }) { Text(glyph(kind), fontSize = 34.sp) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { promotion = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

@Composable
private fun SideBar(name: String, white: Boolean, active: Boolean, game: ChessGame) {
    // 이 사람이 잡은 말 = 상대 색 중 판에서 사라진 말.
    val taken = remember(game.pos) {
        buildString {
            fun left(kind: Int) = game.pos.board.count { it == if (white) -kind else kind }
            // 승급한 폰은 잡힌 것이 아니므로 시작 수를 넘은 기물만큼 폰에서 뺀다.
            val promoted = (2..5).sumOf { (left(it) - START_COUNT[it]).coerceAtLeast(0) }
            for (kind in 5 downTo 1) {
                repeat((START_COUNT[kind] - left(kind) - if (kind == 1) promoted else 0).coerceAtLeast(0)) { append(glyph(kind)) }
            }
        }
    }
    PlayerBar(name, active, {
        Box(Modifier.size(18.dp).clip(CircleShape).background(if (white) Color(0xFFFDFBF3) else Color(0xFF1C1C1C)).border(1.dp, Color(0x99FFFFFF), CircleShape))
    }, taken)
}

@Composable
private fun ChessBoard(game: ChessGame, selected: Int, progress: State<Float>, onTap: (Int) -> Unit) {
    val measurer = rememberTextMeasurer()
    val tap by rememberUpdatedState(onTap)
    // 컴퓨터와 둘 때 흑을 잡으면 내 말이 아래에 오도록 뒤집는다.
    val flip = game.opponent != GameOpponent.FRIEND && !game.humanWhite
    val lightSq = tone(Color(0xFFF0D9B5), Color.Black)
    val darkSq = tone(Color(0xFFB58863), Color.Black)
    val black = AppLook.black
    val pos = game.pos
    val checked = if (pos.inCheck(pos.whiteToMove)) pos.board.indexOf(if (pos.whiteToMove) Piece.KING else -Piece.KING) else -1
    val targets = if (selected >= 0) game.legal.filter { it.from == selected }.map { it.to } else emptyList()
    fun name(sq: Int) = "${'a' + sq % 8}${sq / 8 + 1}"
    val none = stringResource(R.string.gm_a11y_none)
    val desc = stringResource(R.string.gm_a11y_chess, game.last?.let { name(it.from) + "-" + name(it.to) } ?: none, if (selected >= 0) name(selected) else none)

    Canvas(
        Modifier.fillMaxSize()
            .semantics { contentDescription = desc }
            .pointerInput(flip) {
                detectTapGestures { p ->
                    val cell = size.width / 8f
                    val col = (p.x / cell).toInt().coerceIn(0, 7)
                    val row = (p.y / cell).toInt().coerceIn(0, 7)
                    tap(if (flip) row * 8 + (7 - col) else (7 - row) * 8 + col)
                }
            },
    ) {
        val cell = size.width / 8f
        fun at(sq: Int): Offset {
            val col = if (flip) 7 - sq % 8 else sq % 8
            val row = if (flip) sq / 8 else 7 - sq / 8
            return Offset(col * cell, row * cell)
        }

        val last = game.last
        val t = progress.value
        for (sq in 0 until 64) {
            val tl = at(sq)
            val dark = (sq / 8 + sq % 8) % 2 == 0
            drawRect(if (dark) darkSq else lightSq, tl, Size(cell, cell))
            // 완전 검정 화면: 칸은 모두 검정이고, 어두운 칸에만 안쪽 테두리를 그어 체크 무늬를 선으로 보인다.
            if (black && dark) drawRect(Color(0xFF4A5560), tl + Offset(cell * 0.06f, cell * 0.06f), Size(cell * 0.88f, cell * 0.88f), style = Stroke(cell * 0.03f))
            if (last != null && (sq == last.from || sq == last.to)) {
                if (black) drawRect(Color(0xFFCDD26A), tl + Offset(1f, 1f), Size(cell - 2f, cell - 2f), style = Stroke(cell * 0.05f))
                else drawRect(Color(0x77CDD26A), tl, Size(cell, cell))
            }
            if (sq == selected) {
                if (black) drawRect(Color(0xFF7FD26A), tl + Offset(1f, 1f), Size(cell - 2f, cell - 2f), style = Stroke(cell * 0.08f))
                else drawRect(Color(0xAA7FA650), tl, Size(cell, cell))
            }
            if (sq == checked) {
                drawRect(
                    Brush.radialGradient(listOf(Color(0xEEFF2A1F), Color(0x00FF2A1F)), tl + Offset(cell / 2, cell / 2), cell * 0.7f),
                    tl, Size(cell, cell),
                )
            }
            // 판 가장자리의 좌표
            val label = if (dark) lightSq else darkSq
            val col = if (flip) 7 - sq % 8 else sq % 8
            val row = if (flip) sq / 8 else 7 - sq / 8
            if (col == 0) centeredText(measurer, "${sq / 8 + 1}", tl + Offset(cell * 0.13f, cell * 0.16f), cell * 0.22f, label)
            if (row == 7) centeredText(measurer, "${'a' + sq % 8}", tl + Offset(cell * 0.87f, cell * 0.85f), cell * 0.22f, label)
        }

        fun piece(p: Int, tl: Offset) = drawChessPiece(measurer, p, tl + Offset(cell / 2f, cell / 2f), cell * 0.86f)

        for (sq in 0 until 64) {
            val p = pos.board[sq]
            if (p == 0 || (last != null && t < 1f && sq == last.to)) continue
            piece(p, at(sq))
        }
        // 방금 둔 말은 처음 칸에서 도착 칸으로 미끄러진다. 절전 중에는 t 가 처음부터 1 이라 이 줄을 지나지 않는다.
        if (last != null && t < 1f) piece(pos.board[last.to], lerp(at(last.from), at(last.to), t))

        for (to in targets) {
            val c = at(to) + Offset(cell / 2f, cell / 2f)
            if (pos.board[to] == 0) drawCircle(tone(Color(0x66203010), Color(0xCC7FD26A)), cell * 0.17f, c)
            else drawCircle(tone(Color(0x88203010), Color(0xCC7FD26A)), cell * 0.46f, c, style = Stroke(cell * 0.08f))
        }
    }
}
