package com.magicconch.survival.game.nest

import com.magicconch.survival.ui.AppLook
import androidx.compose.ui.graphics.SolidColor
import androidx.activity.compose.LocalActivity
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.magicconch.survival.R
import com.magicconch.survival.game.GameCatalog
import com.magicconch.survival.game.Ltr
import com.magicconch.survival.game.saverOn
import com.magicconch.survival.ui.LocalReduceMotion

// ───────────── 게임 시작 전 ─────────────

/** 선택지 줄: 큰 버튼 여러 개 중 하나. */
@Composable
internal fun SetupChoice(@StringRes label: Int, options: List<String>, selected: Int, tint: Color, onPick: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(stringResource(label), color = Gk.OnDarkDim, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEachIndexed { i, o ->
                val sel = i == selected
                Box(
                    Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (sel) tint else Color(0x26FFFFFF)).clickable { onPick(i) }.padding(horizontal = 4.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(o, color = if (sel && tint.luminanceFast() > 0.5f) Color.Black else Color.White, fontSize = 15.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium, textAlign = TextAlign.Center, maxLines = 2)
                }
            }
        }
    }
}

/** 시작 전 화면. 게임 소개와 설정, 아래에 큰 시작 버튼. */
@Composable
internal fun GameSetup(
    info: GameInfo,
    onBack: () -> Unit,
    onStart: () -> Unit,
    options: @Composable () -> Unit,
) = SetupScreen(info.title, info.sub, info.desc, info.badge, info.tint, onBack, null, onStart, options)

/** 혼자 하는 게임의 시작 전 화면. 저장된 판이 있으면 '이어하기'가 먼저 나온다. */
@Composable
internal fun SoloSetup(
    entryId: String,
    onBack: () -> Unit,
    onContinue: (() -> Unit)?,
    onStart: () -> Unit,
    options: @Composable () -> Unit = {},
) {
    val e = GameCatalog.entry(entryId)
    SetupScreen(checkNotNull(e).title, e.soloSub, e.desc, e.badge, e.tint, onBack, onContinue, onStart, options)
}

@Composable
private fun SetupScreen(
    @StringRes title: Int,
    @StringRes sub: Int,
    @StringRes desc: Int,
    badge: String,
    tint: Color,
    onBack: () -> Unit,
    onContinue: (() -> Unit)?,
    onStart: () -> Unit,
    options: @Composable () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().background(
            if (AppLook.black) SolidColor(Color.Black) else Brush.verticalGradient(listOf(tint.darker(0.62f), tint.darker(0.3f), Color(0xFF12151A))),
        ),
    ) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back), tint = Color.White) }
        // 고를 것이 적으면 소개를 가운데에 둔다.
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(10.dp))
            Box(Modifier.size(120.dp).clip(CircleShape).background(Color(0x33FFFFFF)), contentAlignment = Alignment.Center) {
                Text(badge, fontSize = if (badge.length > 2) 36.sp else 62.sp, color = Color.White, maxLines = 1)
            }
            Spacer(Modifier.height(16.dp))
            Text(stringResource(title), color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text(stringResource(sub), color = Gk.OnDarkDim, fontSize = 15.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(14.dp))
            Text(
                stringResource(desc), color = Color.White, fontSize = 14.sp, lineHeight = 21.sp,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0x26FFFFFF)).padding(14.dp),
            )
            Spacer(Modifier.height(18.dp))
            options()
        }
        }
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onContinue != null) GameBtn(stringResource(R.string.gt_continue), Modifier.fillMaxWidth(), color = Gk.Gold, big = true, onClick = onContinue)
            GameBtn(
                stringResource(if (onContinue != null) R.string.gt_new_game else R.string.gt_start), Modifier.fillMaxWidth(),
                color = if (onContinue != null) Color(0x44FFFFFF) else Gk.Gold, textColor = if (onContinue != null) Color.White else Color(0xFF1A1A1A), big = true, onClick = onStart,
            )
        }
    }
}

// ───────────── 게임 중 ─────────────

/**
 * 게임 중 화면: 따로 된 제목 줄 없이 상태 띠 하나에 뒤로가기·상태·버튼을 모두 둔다. 나머지는 전부 판.
 * [status] 가 없으면 띠 가운데에 게임 이름을 쓴다. [onSettings] 가 있으면 톱니 버튼으로 설정 창을 연다.
 */
@Composable
internal fun GameTableScaffold(
    @StringRes title: Int,
    status: String?,
    myMove: Boolean,
    onBack: () -> Unit,
    onNew: (() -> Unit)?,
    actions: @Composable RowScope.() -> Unit = {},
    below: @Composable () -> Unit = {},
    result: @Composable () -> Unit = {},
    onSettings: (() -> Unit)? = null,
    table: @Composable () -> Unit,
) {
    LockRefreshRate()
    val confetti = remember { mutableStateOf(false) }
    val lit = status != null && myMove
    val bandBg = if (AppLook.black) Color.Black else if (lit) Gk.Gold else Color(0xFF232830)
    val ink = if (AppLook.black && lit) Gk.Gold else if (lit) Color.Black else Gk.OnDark
    Box(Modifier.fillMaxSize().background(tone(Color(0xFF12151A), Color.Black))) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().background(bandBg).heightIn(min = 52.dp).padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back), tint = ink) }
                Text(
                    status ?: stringResource(title), color = if (status == null) ink.copy(alpha = 0.8f) else ink,
                    fontSize = if (status == null) 16.sp else 18.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f).padding(vertical = 6.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                CompositionLocalProvider(LocalBarInk provides ink) { actions() }
                if (onNew != null) IconButton(onClick = onNew) { Icon(Icons.Filled.Refresh, stringResource(R.string.gt_new_game), tint = ink) }
                if (onSettings != null) IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, stringResource(R.string.gt_to_setup), tint = ink) }
            }
            below()
            Box(Modifier.weight(1f).fillMaxWidth()) { Ltr { table() } }
            CompositionLocalProvider(LocalConfetti provides confetti) { result() }
        }
        if (confetti.value) Confetti()
    }
}

/** 상태 띠 위 글자색. 내 차례면 띠가 금색이라 검게 쓴다. */
private val LocalBarInk = compositionLocalOf { Gk.OnDark }

/**
 * '설정 바꾸기'. 시작 화면으로 나가지 않고 그 자리에서 설정을 고쳐 바로 새 판을 연다.
 * [options] 는 시작 화면과 같은 고르기 줄이다.
 */
@Composable
internal fun SettingsDialog(onDismiss: () -> Unit, onStart: () -> Unit, options: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.padding(16.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp))
                .background(tone(Color(0xFF1C2128), Color(0xFF0E0E0E))).padding(18.dp),
        ) {
            Text(stringResource(R.string.gt_to_setup), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { options() }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GameBtn(stringResource(R.string.common_cancel), Modifier.weight(1f), color = Color(0x44FFFFFF), textColor = Color.White, onClick = onDismiss)
                GameBtn(stringResource(R.string.gt_start), Modifier.weight(1f), color = Gk.Gold, onClick = onStart)
            }
        }
    }
}

/** 윗줄 오른쪽의 글자 버튼. */
@Composable
internal fun TopAct(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val ink = LocalBarInk.current
    TextButton(onClick = onClick, enabled = enabled) {
        Text(label, color = if (enabled) ink else ink.copy(alpha = 0.35f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** 대전 화면 위아래의 한 사람 줄. [active] 면 금색으로 밝힌다. */
@Composable
internal fun PlayerBar(name: String, active: Boolean, leading: @Composable () -> Unit, trailing: String = "") {
    Row(
        Modifier.fillMaxWidth().background(if (active) Gk.Gold.copy(alpha = 0.22f) else Color(0x33000000)).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading()
        Spacer(Modifier.width(8.dp))
        Text(name, color = if (active) Gk.Gold else Gk.OnDark, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Spacer(Modifier.width(10.dp))
        Text(trailing, color = Gk.OnDarkDim, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

// ───────────── 끝난 뒤 ─────────────

/**
 * 대국 화면에 있는 동안 화면 주사율을 60Hz 로 묻는다. 게임은 빠른 화면이 필요 없고 120Hz 폰에서는 이만큼 전기를 덜 쓴다.
 * 시스템이 들어 주지 않을 수 있는 요청일 뿐이다. 앱 전체가 같은 값을 쓰므로 화면을 떠나도 그대로 둔다.
 */
@Composable
private fun LockRefreshRate() {
    val activity = LocalActivity.current ?: return
    DisposableEffect(activity) {
        val window = activity.window
        window.attributes = window.attributes.apply { preferredRefreshRate = 60f }
        onDispose { }
    }
}

private val LocalConfetti = compositionLocalOf<MutableState<Boolean>?> { null }

internal enum class ResultKind { WIN, LOSE, DRAW, NEUTRAL }

/** 결과 패널. 판을 가리지 않도록 판 아래에 놓는다. */
@Composable
internal fun ResultPanel(
    kind: ResultKind,
    title: String,
    sub: String?,
    primary: String?,
    primaryEnabled: Boolean = true,
    onPrimary: () -> Unit,
    secondary: String,
    onSecondary: () -> Unit,
) {
    val still = LocalReduceMotion.current || saverOn()
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val k by animateFloatAsState(if (shown || still) 1f else 0.7f, tween(if (still) 0 else 320), label = "result")
    val confetti = LocalConfetti.current
    DisposableEffect(kind) {
        confetti?.value = kind == ResultKind.WIN
        onDispose { confetti?.value = false }
    }
    val (bg, icon) = when (kind) {
        ResultKind.WIN -> Color(0xFF7A5A00) to "🏆"
        ResultKind.LOSE -> Color(0xFF4A1F1F) to "💀"
        ResultKind.DRAW -> Color(0xFF2F3A4A) to "🤝"
        ResultKind.NEUTRAL -> Color(0xFF2F3A4A) to "🏁"
    }
    Column(
        Modifier.fillMaxWidth().scale(k).clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            .background(Brush.verticalGradient(listOf(bg.lighter(0.12f), bg.darker(0.75f)))).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(icon, fontSize = 36.sp)
            Column {
                Text(title, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (sub != null) Text(sub, color = Gk.OnDark, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GameBtn(secondary, Modifier.weight(1f), color = Color(0x44FFFFFF), textColor = Color.White, onClick = onSecondary)
            if (primary != null) GameBtn(primary, Modifier.weight(1f), color = Gk.Gold, enabled = primaryEnabled, onClick = onPrimary)
        }
    }
}
