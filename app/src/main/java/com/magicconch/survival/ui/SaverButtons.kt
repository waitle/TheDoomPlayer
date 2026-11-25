package com.magicconch.survival.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

/** 버튼처럼 눌리는 타일(Surface)용. 절전·완전 검정 화면이면 바탕을 검정으로 바꾸고 원래 바탕색을 가장자리로 쓴다. */
fun saverFill(container: Color): Color = if (AppLook.outlined) Color.Black else container

fun saverEdge(container: Color): BorderStroke? = if (AppLook.outlined) BorderStroke(1.5.dp, edgeColor(container)) else null

/** 검정 바탕에서 거의 보이지 않는 아주 어두운 색은 버튼 모양이 보일 만큼만 밝힌다. */
internal fun edgeColor(container: Color): Color =
    container.copy(alpha = 1f).let { if (it.luminance() < 0.02f) BlackOutlineNeutral else it }

/**
 * 절전 모드의 버튼 모양. 바탕은 모두 완전 검정(OLED 에서 꺼진 화소)이고, 평소 버튼 바탕색을 가장자리 선으로 옮긴다.
 * 그래서 색이 있던 버튼(주황·빨강 등)만 하이라이트 선이 되고, 어두운 버튼은 어두운 선으로 남는다.
 * 테두리만 있던 버튼은 원래 테두리를 쓴다. 눌 수 없는 버튼은 어두운 회색 선으로 구분한다.
 */
private fun saverEdge(enabled: Boolean, container: Color, original: BorderStroke?): BorderStroke? = when {
    !enabled -> BorderStroke(1.dp, Color(0xFF3A3A3A))
    container.alpha > 0f -> BorderStroke(1.5.dp, edgeColor(container))
    else -> original
}

@Composable
private fun saverColors(): ButtonColors = ButtonDefaults.buttonColors(
    containerColor = Color.Black,
    contentColor = MaterialTheme.colorScheme.onSurface,
    disabledContainerColor = Color.Black,
    disabledContentColor = Color(0xFF8A8A8A),
)

/** 앱 안의 모든 채워진 버튼. 평소에는 머티리얼 버튼 그대로이고, 절전·완전 검정 화면일 때만 검정 바탕 + 가장자리 선이 된다. */
@Composable
fun Button(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.shape,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val saver = AppLook.outlined
    androidx.compose.material3.Button(
        onClick = onClick, modifier = modifier, enabled = enabled, shape = shape,
        colors = if (saver) saverColors() else colors,
        border = if (saver) saverEdge(enabled, colors.containerColor, border) else border,
        contentPadding = contentPadding, content = content,
    )
}

@Composable
fun FilledTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.filledTonalShape,
    colors: ButtonColors = ButtonDefaults.filledTonalButtonColors(),
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val saver = AppLook.outlined
    androidx.compose.material3.FilledTonalButton(
        onClick = onClick, modifier = modifier, enabled = enabled, shape = shape,
        colors = if (saver) saverColors() else colors,
        border = if (saver) saverEdge(enabled, colors.containerColor, border) else border,
        contentPadding = contentPadding, content = content,
    )
}

@Composable
fun OutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.outlinedShape,
    colors: ButtonColors = ButtonDefaults.outlinedButtonColors(),
    border: BorderStroke? = ButtonDefaults.outlinedButtonBorder(enabled),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val saver = AppLook.outlined
    androidx.compose.material3.OutlinedButton(
        onClick = onClick, modifier = modifier, enabled = enabled, shape = shape,
        colors = if (saver) saverColors() else colors,
        border = if (saver) saverEdge(enabled, colors.containerColor, border) else border,
        contentPadding = contentPadding, content = content,
    )
}
