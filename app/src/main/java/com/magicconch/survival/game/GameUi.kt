package com.magicconch.survival.game

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.magicconch.survival.ui.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.game.nest.Gk
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.LocalReduceMotion

/** 진행 중인 판을 기기 안에만 저장한다. 읽을 수 없는 값은 호출하는 쪽의 decode 가 null 로 걸러 새 판으로 시작한다. */
class GameStore(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("magic_conch_games", Context.MODE_PRIVATE)

    fun load(key: String): String? = sp.getString(key, null)

    fun save(key: String, value: String) = sp.edit { putString(key, value) }

    fun level(key: String, default: Int = 0): Int = sp.getInt("${key}_level", default)

    fun saveLevel(key: String, level: Int) = sp.edit { putInt("${key}_level", level) }
}

@Composable
fun rememberGameStore(): GameStore {
    val ctx = LocalContext.current
    return remember { GameStore(ctx) }
}

/** 판은 언어와 상관없이 왼쪽에서 오른쪽으로 읽는다. 아랍어·페르시아어·히브리어에서도 뒤집히지 않게 한다. */
@Composable
fun Ltr(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = content)

/** 지금 절전이 적용 중인지. 컴퓨터 상대의 계산량을 정할 때 쓴다. */
@Composable
fun saverOn(): Boolean {
    val on by LocalApp.current.power.active.collectAsStateWithLifecycle()
    return on
}

/**
 * 한 번 움직일 때마다 0→1 로 올라가는 값. 이 값이 게임 화면의 유일한 애니메이션이다.
 * 절전 중이거나 화면을 처음 열 때는 처음부터 1 이라 움직임 없이 바로 그려진다.
 * 값은 그리기 단계에서만 읽도록 넘기므로, 움직이는 동안 다시 구성(recomposition)하지 않고 다시 그리기만 한다.
 */
@Composable
fun moveProgress(key: Any?, durationMs: Int = 140): State<Float> {
    val reduce = LocalReduceMotion.current
    val first = remember { BooleanArray(1) { true } }
    val progress = remember(key) { Animatable(if (first[0] || reduce) 1f else 0f) }
    LaunchedEffect(key) {
        first[0] = false
        if (progress.value < 1f) progress.animateTo(1f, tween(durationMs, easing = LinearOutSlowInEasing))
    }
    return progress.asState()
}

@Composable
fun GameFrame(
    @StringRes title: Int,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) }
            Text(stringResource(title), fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            actions()
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) { Ltr { Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) { content() } } }
    }
}

/** 진행 중인 판을 버리고 새 판을 열기 전에 한 번 묻는다. */
@Composable
fun ConfirmNewDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(stringResource(R.string.gm_confirm_new)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.gt_new_game)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** 시작 화면에 놓는 한 줄 안내. */
@Composable
fun SetupHint(@StringRes text: Int) = SetupHint(stringResource(text))

@Composable
fun SetupHint(text: String) {
    Text(
        text, color = Gk.OnDarkDim, fontSize = 13.sp,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 10.dp),
    )
}

/** 한 줄에 놓는 선택 칩. 고른 값의 번호를 돌려준다. */
@Composable
fun ChipRow(selected: Int, labels: List<Int>, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { i, res ->
            FilterChip(
                selected = i == selected, onClick = { onSelect(i) },
                label = { Text(stringResource(res), maxLines = 1, fontSize = 13.sp) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
fun StatusText(text: String, emphasis: Boolean = false) {
    Text(
        text, fontSize = 14.sp, fontWeight = if (emphasis) FontWeight.Bold else FontWeight.Normal,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        color = if (emphasis) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** 글자를 칸의 정중앙에 그린다. [outline] 이 있으면 그 색으로 테두리를 먼저 그려 어두운·밝은 칸 위에서 모두 읽히게 한다. */
fun DrawScope.centeredText(
    measurer: TextMeasurer, text: String, center: Offset, sizePx: Float, color: Color,
    bold: Boolean = true, outline: Color? = null,
) {
    val weight = if (bold) FontWeight.Bold else FontWeight.Normal
    val base = TextStyle(fontSize = sizePx.toSp(), fontWeight = weight)
    if (outline != null) {
        val r = measurer.measure(text, base.copy(color = outline, drawStyle = androidx.compose.ui.graphics.drawscope.Stroke(sizePx * 0.09f)))
        drawText(r, topLeft = Offset(center.x - r.size.width / 2f, center.y - r.size.height / 2f))
    }
    val r = measurer.measure(text, base.copy(color = color))
    drawText(r, topLeft = Offset(center.x - r.size.width / 2f, center.y - r.size.height / 2f))
}
