package com.magicconch.survival.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp

/** true 이면 움직임을 모두 끈다(절전 모드). 화면은 이 값을 보고 애니메이션 대신 즉시 바뀐다. */
val LocalReduceMotion = staticCompositionLocalOf { false }

/**
 * [reduce] 가 true 이면 하위 화면의 눌림 물결(ripple)을 끄고 [LocalReduceMotion] 을 켠다.
 * 화면 전환·스크롤·로딩 표시는 [LocalReduceMotion] 을 읽는 쪽에서 따로 끈다.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MotionScope(reduce: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalReduceMotion provides reduce,
        LocalRippleConfiguration provides if (reduce) null else LocalRippleConfiguration.current,
        content = content,
    )
}

/**
 * 끝없이 도는 로딩 표시. 절전 중에는 매 프레임 다시 그리는 회전 대신 멈춘 호를 보여 준다.
 * 상태는 옆의 글자가 알려 주므로 정보는 줄지 않는다.
 */
@Composable
fun BusyIndicator(modifier: Modifier = Modifier, strokeWidth: Dp = ProgressIndicatorDefaults.CircularStrokeWidth) {
    if (LocalReduceMotion.current) {
        CircularProgressIndicator(progress = { 0.75f }, modifier = modifier, strokeWidth = strokeWidth)
    } else {
        CircularProgressIndicator(modifier = modifier, strokeWidth = strokeWidth)
    }
}

/** 목록을 [index] 항목으로 옮긴다. [animate] 가 false 이면 부드럽게 흘러가지 않고 바로 붙는다. */
suspend fun LazyListState.scrollToItem(index: Int, animate: Boolean) {
    if (animate) animateScrollToItem(index) else scrollToItem(index)
}
