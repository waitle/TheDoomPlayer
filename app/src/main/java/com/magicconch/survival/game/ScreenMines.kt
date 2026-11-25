package com.magicconch.survival.game

import com.magicconch.survival.ui.AppLook
import com.magicconch.survival.game.nest.MINE_NUM_DARK
import com.magicconch.survival.game.nest.tone
import com.magicconch.survival.game.nest.fillOrOutline
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.game.nest.GameBtn
import com.magicconch.survival.game.nest.GameTableScaffold
import com.magicconch.survival.game.nest.Gk
import com.magicconch.survival.game.nest.ResultKind
import com.magicconch.survival.game.nest.ResultPanel
import com.magicconch.survival.game.nest.SetupChoice
import com.magicconch.survival.game.nest.SettingsDialog
import com.magicconch.survival.game.nest.SoloSetup
import com.magicconch.survival.game.nest.Surface
import com.magicconch.survival.game.nest.Table
import com.magicconch.survival.game.nest.drawFlag
import com.magicconch.survival.game.nest.drawMine
import com.magicconch.survival.game.nest.drawRaisedCell
import kotlinx.coroutines.delay
import kotlin.random.Random

private const val KEY = "mines"
private const val TIME_KEY = "mines_time"
private fun bestKey(level: Int) = "mines_best_$level"
private val MIN_CELL = 32.dp
private val NUMBER_COLORS get() = if (AppLook.black) MINE_NUM_DARK else NUMBER_LIGHT
private val NUMBER_LIGHT = listOf(
    Color(0xFF1565C0), Color(0xFF2E7D32), Color(0xFFD32F2F), Color(0xFF283593),
    Color(0xFF6D1B1B), Color(0xFF00838F), Color(0xFF212121), Color(0xFF616161),
)

@Composable
fun MinesScreen(onBack: () -> Unit) {
    val store = rememberGameStore()
    var game by remember { mutableStateOf(store.load(KEY)?.let { Minesweeper.decode(it) } ?: Minesweeper.new(store.level(KEY))) }
    var level by remember { mutableIntStateOf(store.level(KEY)) }
    var flagMode by remember { mutableStateOf(false) }
    var playing by rememberSaveable { mutableStateOf(false) }

    var elapsed by remember { mutableIntStateOf(store.level(TIME_KEY)) }

    fun update(next: Minesweeper) {
        if (game.status == MinesStatus.PLAYING && next.status == MinesStatus.WON && next.level >= 0) {
            val time = elapsed.coerceAtLeast(1)
            val best = store.level(bestKey(next.level))
            if (best == 0 || time < best) store.saveLevel(bestKey(next.level), time)
        }
        game = next
        store.save(KEY, next.encode())
    }

    fun restart() {
        store.saveLevel(KEY, level)
        flagMode = false
        elapsed = 0
        store.saveLevel(TIME_KEY, 0)
        update(Minesweeper.new(level))
        playing = true
    }

    var settings by remember { mutableStateOf(false) }
    val options: @Composable () -> Unit = {
        SetupChoice(R.string.gt_level_pick, listOf(stringResource(R.string.gm_easy), stringResource(R.string.gm_normal), stringResource(R.string.gm_hard)), level, Gk.Gold) { level = it }
        val best = store.level(bestKey(level))
        SetupHint(if (best > 0) stringResource(R.string.gm_mines_best, best) else stringResource(R.string.gm_mines_no_best))
    }
    if (!playing) {
        val resume = game.status == MinesStatus.PLAYING && (game.mines != null || game.flags.any { it })
        SoloSetup("mines", onBack, if (resume) ({ playing = true }) else null, ::restart, options)
        return
    }
    BackHandler { playing = false }
    if (settings) SettingsDialog({ settings = false; level = store.level(KEY) }, { settings = false; restart() }, options)

    // 첫 칸을 연 뒤부터 끝날 때까지, 화면을 보고 있는 동안만 잰다. 멈출 때 저장해 이어하기에서 계속 잰다.
    val running = game.status == MinesStatus.PLAYING && game.mines != null
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                while (true) {
                    delay(1000)
                    elapsed++
                }
            } finally {
                store.saveLevel(TIME_KEY, elapsed)
            }
        }
    }

    val over = game.status != MinesStatus.PLAYING
    GameTableScaffold(
        R.string.gm_mines, null, false, { playing = false }, ::restart,
        onSettings = { settings = true },
        result = {
            if (over) {
                val won = game.status == MinesStatus.WON
                ResultPanel(
                    if (won) ResultKind.WIN else ResultKind.LOSE,
                    stringResource(if (won) R.string.gm_won else R.string.gm_mines_lost),
                    if (won) stringResource(R.string.gm_mines_time, elapsed.coerceAtLeast(1)) + " · " + stringResource(R.string.gm_mines_best, store.level(bestKey(game.level.coerceAtLeast(0)))) else null,
                    primary = stringResource(R.string.gt_rematch), onPrimary = ::restart,
                    secondary = stringResource(R.string.gt_to_setup), onSecondary = { settings = true },
                )
            }
        },
    ) {
        Table(Surface.SLATE) {
            Column(Modifier.fillMaxSize()) {
                // 전광판처럼 남은 지뢰 수를 크게 보여 준다.
                val leftDesc = stringResource(R.string.gm_mines_left, game.flagsLeft)
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        game.flagsLeft.coerceAtLeast(-99).toString().padStart(3, '0'),
                        color = Color(0xFFFF3B30), fontSize = 30.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0xFF140404)).padding(horizontal = 10.dp, vertical = 2.dp).semantics { contentDescription = leftDesc },
                    )
                    Text(
                        when (game.status) { MinesStatus.WON -> "😎"; MinesStatus.LOST -> "😵"; else -> "🙂" },
                        fontSize = 30.sp, modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    Text(stringResource(R.string.gt_long_press_flag), color = Gk.OnDarkDim, fontSize = 12.sp, modifier = Modifier.weight(2f), textAlign = androidx.compose.ui.text.style.TextAlign.End, maxLines = 2)
                    MinesClock { elapsed }
                }
                // 칸이 너무 작아지면 최소 크기를 지키고 판을 밀어서 본다.
                BoxWithConstraints(Modifier.weight(1f).fillMaxSize().padding(4.dp), contentAlignment = Alignment.Center) {
                    val cell = max(min(maxWidth / game.w, maxHeight / game.h), MIN_CELL)
                    Box(Modifier.horizontalScroll(rememberScrollState()).verticalScroll(rememberScrollState())) {
                        Box(Modifier.size(cell * game.w, cell * game.h)) {
                            MinesBoard(game, flagMode, onOpen = { update(game.open(it, Random.Default)) }, onFlag = { update(game.toggleFlag(it)) })
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GameBtn("⛏  " + stringResource(R.string.gt_open), Modifier.weight(1f), color = if (!flagMode) Gk.Gold else Color(0x33FFFFFF), textColor = if (!flagMode) Color.Black else Color.White, big = true) { flagMode = false }
                    GameBtn("🚩  " + stringResource(R.string.gt_flag), Modifier.weight(1f), color = if (flagMode) Gk.Gold else Color(0x33FFFFFF), textColor = if (flagMode) Color.Black else Color.White, big = true) { flagMode = true }
                }
            }
        }
    }
}

/** 초를 읽는 일을 여기로 모아 매초 이 글자만 다시 그린다. */
@Composable
private fun MinesClock(seconds: () -> Int) {
    val s = seconds()
    val desc = stringResource(R.string.gm_mines_time, s)
    Text(
        s.coerceAtMost(999).toString().padStart(3, '0'),
        color = Color(0xFFFF3B30), fontSize = 30.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 8.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF140404)).padding(horizontal = 10.dp, vertical = 2.dp).semantics { contentDescription = desc },
    )
}

@Composable
private fun MinesBoard(game: Minesweeper, flagMode: Boolean, onOpen: (Int) -> Unit, onFlag: (Int) -> Unit) {
    val measurer = rememberTextMeasurer()
    val open by rememberUpdatedState(onOpen)
    val flag by rememberUpdatedState(onFlag)
    val finished = game.status != MinesStatus.PLAYING
    val now by rememberUpdatedState(game)
    val haptic = LocalHapticFeedback.current
    val desc = stringResource(R.string.gm_a11y_mines, game.opened.count { it }, game.w * game.h - game.total, game.flags.count { it })

    fun cellAt(p: Offset, width: Float): Int {
        val cell = width / game.w
        val x = (p.x / cell).toInt()
        val y = (p.y / cell).toInt()
        return if (x in 0 until game.w && y in 0 until game.h) y * game.w + x else -1
    }

    Canvas(
        Modifier.fillMaxSize()
            .semantics { contentDescription = desc }
            .pointerInput(game.w, game.h, flagMode, finished) {
                if (finished) return@pointerInput
                detectTapGestures(
                    onTap = { p -> cellAt(p, size.width.toFloat()).let { if (it >= 0) if (flagMode && !now.opened[it]) flag(it) else open(it) } },
                    onLongPress = { p ->
                        cellAt(p, size.width.toFloat()).let {
                            if (it >= 0) {
                                if (!now.opened[it]) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                flag(it)
                            }
                        }
                    },
                )
            },
    ) {
        val cell = size.width / game.w
        val mines = game.mines
        val openC = tone(Color(0xFFDDE2E7), Color.Black)
        val edge = tone(Color(0xFF9AA4AE), Color(0xFF3E454C))
        for (i in 0 until game.w * game.h) {
            val x = (i % game.w) * cell
            val y = (i / game.w) * cell
            val at = Offset(x, y)
            val box = Size(cell, cell)
            val isMine = mines != null && mines[i]
            val center = Offset(x + cell / 2f, y + cell / 2f)
            fun flatCell(c: Color) {
                // 완전 검정 화면에서 터진 지뢰 칸은 빨간 테두리로만 표시한다.
                if (AppLook.black && c != openC) fillOrOutline(c, at, box) else drawRect(c, at, box)
                drawRect(edge, at, Size(cell, 1f))
                drawRect(edge, at, Size(1f, cell))
            }
            when {
                game.opened[i] && isMine -> { flatCell(if (i == game.hit) Color(0xFFE53935) else openC); drawMine(center, cell) }
                game.opened[i] -> {
                    flatCell(openC)
                    val n = game.number(i)
                    if (n > 0) centeredText(measurer, n.toString(), center, cell * 0.66f, NUMBER_COLORS[n - 1])
                }
                finished && isMine && !game.flags[i] -> { flatCell(openC); drawMine(center, cell) }
                else -> {
                    drawRaisedCell(x, y, cell)
                    if (game.flags[i] || (finished && isMine)) drawFlag(center, cell)
                    if (finished && game.flags[i] && !isMine) {
                        val inset = cell * 0.2f
                        val wrong = Color(0xFFE53935)
                        drawLine(wrong, Offset(x + inset, y + inset), Offset(x + cell - inset, y + cell - inset), cell * 0.1f)
                        drawLine(wrong, Offset(x + cell - inset, y + inset), Offset(x + inset, y + cell - inset), cell * 0.1f)
                    }
                }
            }
        }
    }
}
