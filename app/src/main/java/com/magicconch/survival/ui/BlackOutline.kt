package com.magicconch.survival.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CardElevation
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

/*
 * 완전 검정 화면(그리고 절전)의 공용 부품. 채운 면을 모두 #000000 으로 두고 원래 바탕색을 테두리 선으로 옮긴다.
 * 화면마다 따로 고치지 않도록 카드·대화상자·목록 줄이 이 파일의 것을 쓴다. 버튼은 SaverButtons.kt 의 [Button] 등이 맡는다.
 */

/** 검정 바탕에서 아주 어두운 면(회색 카드 등)의 테두리. 모양이 보일 만큼만 밝다. */
val BlackOutlineNeutral = Color(0xFF55655A)

/** 원래 바탕색을 테두리로 옮긴 선. 거의 검정이면 [BlackOutlineNeutral] 을 쓴다. */
fun outlineStroke(container: Color, width: Dp = 1.dp): BorderStroke = BorderStroke(width, edgeColor(container))

/**
 * 목록 줄·타일의 바탕. 평소에는 [color] 로 채우고, 완전 검정 화면에서는 검정 바탕에 테두리만 긋는다.
 * `background(surfaceVariant, shape)` 자리에 그대로 쓴다.
 */
fun Modifier.tile(color: Color, shape: Shape = RectangleShape): Modifier =
    if (AppLook.outlined) background(Color.Black, shape).border(1.dp, edgeColor(color), shape)
    else background(color, shape)

private val NoElevation @Composable get() = CardDefaults.cardElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp, 0.dp)

private fun blackCardColors(c: CardColors) = c.copy(containerColor = Color.Black, disabledContainerColor = Color.Black)

/** 앱 안의 모든 카드. 평소에는 머티리얼 카드 그대로, 완전 검정 화면에서는 검정 바탕 + 테두리. */
@Composable
fun Card(
    modifier: Modifier = Modifier,
    shape: Shape = CardDefaults.shape,
    colors: CardColors = CardDefaults.cardColors(),
    elevation: CardElevation = CardDefaults.cardElevation(),
    border: BorderStroke? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val outlined = AppLook.outlined
    androidx.compose.material3.Card(
        modifier = modifier, shape = shape,
        colors = if (outlined) blackCardColors(colors) else colors,
        elevation = if (outlined) NoElevation else elevation,
        border = if (outlined) border ?: outlineStroke(colors.containerColor) else border,
        content = content,
    )
}

@Composable
fun Card(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = CardDefaults.shape,
    colors: CardColors = CardDefaults.cardColors(),
    elevation: CardElevation = CardDefaults.cardElevation(),
    border: BorderStroke? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val outlined = AppLook.outlined
    androidx.compose.material3.Card(
        onClick = onClick, modifier = modifier, enabled = enabled, shape = shape,
        colors = if (outlined) blackCardColors(colors) else colors,
        elevation = if (outlined) NoElevation else elevation,
        border = if (outlined) border ?: outlineStroke(colors.containerColor) else border,
        content = content,
    )
}

/** 앱 안의 모든 알림 대화상자. 완전 검정 화면에서는 검정 바탕 + 테두리, 높이(그림자·색조)는 없앤다. */
@Composable
fun AlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null,
    icon: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    shape: Shape = AlertDialogDefaults.shape,
    containerColor: Color = AlertDialogDefaults.containerColor,
    iconContentColor: Color = AlertDialogDefaults.iconContentColor,
    titleContentColor: Color = AlertDialogDefaults.titleContentColor,
    textContentColor: Color = AlertDialogDefaults.textContentColor,
    tonalElevation: Dp = AlertDialogDefaults.TonalElevation,
    properties: DialogProperties = DialogProperties(),
) {
    val outlined = AppLook.outlined
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = confirmButton,
        modifier = if (outlined) modifier.border(outlineStroke(containerColor, 1.5.dp), shape) else modifier,
        dismissButton = dismissButton, icon = icon, title = title, text = text, shape = shape,
        containerColor = if (outlined) Color.Black else containerColor,
        iconContentColor = iconContentColor, titleContentColor = titleContentColor, textContentColor = textContentColor,
        tonalElevation = if (outlined) 0.dp else tonalElevation,
        properties = properties,
    )
}
