package com.magicconch.survival.game

import com.magicconch.survival.game.nest.tone
import com.magicconch.survival.game.nest.fillOrOutline
import com.magicconch.survival.ui.AppLook
import androidx.compose.foundation.border
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicconch.survival.R
import com.magicconch.survival.game.nest.FitBox
import com.magicconch.survival.game.nest.GameBtn
import com.magicconch.survival.game.nest.GameTableScaffold
import com.magicconch.survival.game.nest.Gk
import com.magicconch.survival.game.nest.ResultKind
import com.magicconch.survival.game.nest.ResultPanel
import com.magicconch.survival.game.nest.SetupChoice
import com.magicconch.survival.game.nest.SettingsDialog
import com.magicconch.survival.game.nest.SoloSetup
import com.magicconch.survival.game.nest.TopAct
import com.magicconch.survival.ui.BusyIndicator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.random.Random

private const val KEY = "sudoku"
private const val HINTS_KEY = "sudoku_hints"
private const val CHECK_KEY = "sudoku_check"
private const val UNDO_LIMIT = 100
private val PAPER get() = tone(Color(0xFFF7F3E8), Color.Black)
private val INK get() = tone(Color(0xFF1E2430), Color(0xFFE6E6E6))
private val PEN get() = tone(Color(0xFF1565C0), Color(0xFF64B5F6))
private val BAD get() = tone(Color(0xFFD32F2F), Color(0xFFFF6B6B))

@Composable
fun SudokuScreen(onBack: () -> Unit) {
    val store = rememberGameStore()
    var game by remember { mutableStateOf(store.load(KEY)?.let { Sudoku.decode(it) }) }
    var level by remember { mutableIntStateOf(game?.level ?: store.level(KEY)) }
    var request by remember { mutableIntStateOf(0) }
    var selected by remember { mutableIntStateOf(-1) }
    var notes by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(emptyList<Sudoku>()) }
    var playing by rememberSaveable { mutableStateOf(false) }
    var hints by remember { mutableIntStateOf(if (game != null) store.level(HINTS_KEY) else 0) }
    var check by remember { mutableStateOf(store.level(CHECK_KEY) != 0) }

    // 퍼즐은 해답이 하나뿐인지 확인하며 만들기 때문에 화면을 막지 않도록 다른 스레드에서 만든다.
    LaunchedEffect(request) {
        if (request > 0 && game == null) {
            val made = withContext(Dispatchers.Default) { Sudoku.new(level, Random.Default) }
            game = made
            store.save(KEY, made.encode())
        }
    }

    fun restart() {
        store.saveLevel(KEY, level)
        hints = 0
        store.saveLevel(HINTS_KEY, 0)
        game = null
        history = emptyList()
        selected = -1
        notes = false
        request++
        playing = true
    }

    var settings by remember { mutableStateOf(false) }
    val options: @Composable () -> Unit = {
        SetupChoice(R.string.gt_level_pick, listOf(stringResource(R.string.gm_easy), stringResource(R.string.gm_normal), stringResource(R.string.gm_hard)), level, Gk.Gold) { level = it }
    }
    if (!playing) {
        val g = game
        SoloSetup("sudoku", onBack, if (g != null && !g.solved) ({ playing = true }) else null, ::restart) { options(); SetupHint(R.string.gm_sudoku_hint) }
        return
    }
    BackHandler { playing = false }
    if (settings) SettingsDialog({ settings = false; level = game?.level ?: store.level(KEY) }, { settings = false; restart() }, options)
    // 앱을 다시 만들어 저장된 판도 만들던 판도 없으면 다시 만든다.
    LaunchedEffect(Unit) { if (game == null && request == 0) request++ }

    fun edit(next: Sudoku) {
        val cur = game ?: return
        if (next === cur || cur.solved) return
        history = (history + cur).takeLast(UNDO_LIMIT)
        game = next
        store.save(KEY, next.encode())
    }

    val g = game
    var confirmNew by remember { mutableStateOf(false) }
    if (confirmNew) ConfirmNewDialog({ confirmNew = false }, { confirmNew = false; restart() })
    val hintsUsed = if (hints > 0) stringResource(R.string.gm_sudoku_hints_used, hints) else null
    GameTableScaffold(
        R.string.gm_sudoku, hintsUsed, false, { playing = false }, { if (g?.solved == false) { confirmNew = true } else { restart() } },
        onSettings = { settings = true },
        actions = {
            TopAct((if (check) "✓ " else "") + stringResource(R.string.gm_sudoku_mistakes)) {
                check = !check
                store.saveLevel(CHECK_KEY, if (check) 1 else 0)
            }
        },
        result = {
            if (g?.solved == true) ResultPanel(
                ResultKind.WIN, stringResource(R.string.gm_sudoku_solved), hintsUsed,
                primary = stringResource(R.string.gt_rematch), onPrimary = ::restart,
                secondary = stringResource(R.string.gt_to_setup), onSecondary = { settings = true },
            )
        },
    ) {
        Column(Modifier.fillMaxSize().background(PAPER).padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (g == null) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        BusyIndicator()
                        Text(stringResource(R.string.gm_generating), color = INK, fontSize = 16.sp, modifier = Modifier.padding(top = 10.dp))
                    }
                }
                return@Column
            }
            val left = g.cells.count { it == 0 }
            val desc = if (selected in 0..80) stringResource(R.string.gm_a11y_sudoku, selected / 9 + 1, selected % 9 + 1, g.cells[selected], left)
            else stringResource(R.string.gm_a11y_sudoku_none, left)
            val canUndo = history.isNotEmpty() && !g.solved
            val controls: @Composable () -> Unit = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GameBtn("✎ " + stringResource(R.string.gm_notes), Modifier.weight(1f), color = if (notes) Gk.Gold else tone(Color(0xFFE3DDCB), Color(0xFF2A2A2A)), textColor = if (notes) Color(0xFF1A1A1A) else INK) { notes = !notes }
                GameBtn("⌫ " + stringResource(R.string.gm_erase), Modifier.weight(1f), color = tone(Color(0xFFE3DDCB), Color(0xFF2A2A2A)), textColor = INK) { if (selected >= 0) edit(g.erase(selected)) }
                GameBtn("💡 " + stringResource(R.string.gm_hint), Modifier.weight(1f), color = tone(Color(0xFFE3DDCB), Color(0xFF2A2A2A)), textColor = INK) {
                    if (!g.solved) {
                        val (next, at) = g.hint(selected)
                        selected = at
                        if (next !== g) { hints++; store.saveLevel(HINTS_KEY, hints) }
                        edit(next)
                    }
                }
                GameBtn("↶ " + stringResource(R.string.gm_undo), Modifier.weight(1f), color = if (canUndo) tone(Color(0xFFE3DDCB), Color(0xFF2A2A2A)) else tone(Color(0xFFEFEADA), Color(0xFF161616)), textColor = if (canUndo) INK else tone(Color(0x661E2430), Color(0x66FFFFFF))) {
                    if (canUndo) history.lastOrNull()?.let { game = it; history = history.dropLast(1); store.save(KEY, it.encode()) }
                }
            }
            Pad(g, notes, selected >= 0 && !g.solved) { d -> if (selected >= 0) edit(if (notes) g.toggleNote(selected, d) else g.place(selected, d)) }
            }
            val board: @Composable () -> Unit = { SudokuBoard(g, selected, check, desc) { selected = it } }
            // 가로 화면에서는 판이 눌리지 않도록 조작부를 옆에 둔다.
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                if (maxWidth > maxHeight) {
                    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        FitBox(1f, Modifier.weight(1f).fillMaxHeight()) { board() }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { controls() }
                    }
                } else {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        FitBox(1f, Modifier.weight(1f).fillMaxWidth()) { board() }
                        controls()
                    }
                }
            }
        }
    }
}

/** 숫자 패드. 큰 숫자 아래에 남은 개수를 적고, 다 쓴 숫자는 지운다. */
@Composable
private fun Pad(g: Sudoku, notes: Boolean, active: Boolean, onDigit: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().alpha(if (active) 1f else 0.55f), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        for (d in 1..9) {
            val left = 9 - g.cells.count { it == d }
            Column(
                Modifier.weight(1f).heightIn(min = 66.dp).clip(RoundedCornerShape(8.dp))
                    .background(if (AppLook.black) Color.Black else if (left <= 0) Color(0xFFEFEADA) else if (notes) Color(0xFFFCEFC2) else Color.White)
                    .then(if (AppLook.black) Modifier.border(1.dp, if (left <= 0) Color(0xFF3A3A3A) else if (notes) Gk.Gold else Color(0xFF6E7781), RoundedCornerShape(8.dp)) else Modifier)
                    .clickable { onDigit(d) },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Text(d.toString(), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = if (left <= 0) tone(Color(0x441E2430), Color(0x44FFFFFF)) else PEN, lineHeight = 30.sp)
                Text(if (left > 0) left.toString() else "✓", fontSize = 12.sp, color = tone(Color(0x991E2430), Color(0x99FFFFFF)), lineHeight = 13.sp)
            }
        }
    }
}

@Composable
private fun SudokuBoard(g: Sudoku, selected: Int, check: Boolean, desc: String, onSelect: (Int) -> Unit) {
    val measurer = rememberTextMeasurer()
    val select by rememberUpdatedState(onSelect)
    Canvas(
        Modifier.fillMaxSize().background(tone(Color.White, Color.Black))
            .semantics { contentDescription = desc }
            .pointerInput(Unit) {
                detectTapGestures { p ->
                    val cell = size.width / 9f
                    val x = (p.x / cell).toInt()
                    val y = (p.y / cell).toInt()
                    if (x in 0..8 && y in 0..8) select(y * 9 + x)
                }
            },
    ) {
        val cell = size.width / 9f
        val box = Size(cell, cell)
        val sel = if (selected in 0..80) selected else -1
        val digit = if (sel >= 0) g.cells[sel] else 0
        for (i in 0 until 81) {
            val tl = Offset((i % 9) * cell, (i / 9) * cell)
            val peer = sel >= 0 && i in Sudoku.PEERS[sel]
            val same = digit != 0 && g.cells[i] == digit
            when {
                // 완전 검정 화면: 칸을 채우지 않고 고른 칸·같은 숫자만 선으로 표시한다(같은 줄 칸은 표시하지 않는다).
                AppLook.black -> when {
                    i == sel -> fillOrOutline(Color.Black, tl, box, edge = Color(0xFFFFD54F))
                    same -> fillOrOutline(Color.Black, tl, box, edge = Color(0xFF8C7A3A))
                }
                i == sel -> drawRect(Color(0xFFFFD54F), tl, box)
                same -> drawRect(Color(0xFFFFECB3), tl, box)
                peer -> drawRect(Color(0xFFE7EEF8), tl, box)
            }
            val wrong = check && g.wrong(i)
            if (g.conflict(i) || wrong) {
                if (AppLook.black) fillOrOutline(Color.Black, tl, box, edge = Color(0xFFFF6B6B)) else drawRect(Color(0x33D32F2F), tl, box)
            }
            val c = tl + Offset(cell / 2f, cell / 2f)
            val v = g.cells[i]
            if (v != 0) {
                val color = when {
                    (g.conflict(i) && !g.given[i]) || wrong -> BAD
                    g.given[i] -> INK
                    else -> PEN
                }
                centeredText(measurer, v.toString(), c, cell * 0.66f, color, bold = g.given[i])
            } else if (g.notes[i] != 0) {
                for (d in 1..9) if (g.notes[i] and (1 shl d) != 0) {
                    val nc = tl + Offset(cell * ((d - 1) % 3 + 0.5f) / 3f, cell * ((d - 1) / 3 + 0.5f) / 3f)
                    centeredText(measurer, d.toString(), nc, cell * 0.25f, tone(Color(0xFF5C6773), Color(0xFF9AA4AE)), bold = false)
                }
            }
        }
        for (n in 0..9) {
            val thick = n % 3 == 0
            val w = if (thick) 2.5.dp.toPx() else 0.7.dp.toPx()
            val color = if (thick) INK else tone(Color(0xFF9AA4AE), Color(0xFF3A3F45))
            val a = (n * cell).coerceIn(w / 2, size.width - w / 2)
            drawLine(color, Offset(a, 0f), Offset(a, size.height), w)
            drawLine(color, Offset(0f, a), Offset(size.width, a), w)
        }
    }
}
