package com.magicconch.survival.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 태블릿 배치를 정하는 기준. 화면(분할 화면이면 창)의 크기만 보고 순수하게 계산한다. */
object Tablet {
    /** 이 폭부터 옆 레일과 여러 단 배치를 쓴다. */
    const val MIN_WIDTH_DP = 600
    /** 가로로 눕힌 휴대폰은 폭은 넓어도 높이가 낮아 여러 단을 쌓을 수 없다. */
    const val MIN_HEIGHT_DP = 480
    /** 이 폭부터 목록과 내용을 나란히 둔다(대화방 목록 + 대화, 가이드 목록 + 문서). */
    const val TWO_PANE_DP = 840
    /** 옆 레일의 폭. */
    const val RAIL_DP = 80
    /** 한 단짜리 화면(도구·설정·대화)이 넓은 화면에서 늘어지지 않게 하는 폭 상한. */
    val READABLE: Dp = 760.dp
    /** 목록과 내용을 나란히 둘 때 목록 쪽 폭. */
    val LIST_PANE: Dp = 360.dp

    fun isWide(widthDp: Int, heightDp: Int): Boolean = widthDp >= MIN_WIDTH_DP && heightDp >= MIN_HEIGHT_DP

    fun isTwoPane(widthDp: Int, heightDp: Int): Boolean = isWide(widthDp, heightDp) && widthDp >= TWO_PANE_DP

    /** 태블릿 홈이 놓이는 폭(dp). 옆 레일을 뺀 나머지 전체가 한 위젯 격자다. */
    fun homeWidthDp(widthDp: Int): Int = widthDp - RAIL_DP

    /**
     * 옆 레일에서 불이 들어올 탭. 탭 화면이 아니어도 그 화면이 속한 탭을 알려 지금 어디에 있는지 보이게 한다.
     * 설정처럼 어느 탭에도 속하지 않으면 null.
     */
    fun railTab(route: String?): String? = when {
        route == null -> null
        route == "home" || route == "locate" || route.startsWith("situation/") -> "home"
        route == "chat" -> "chat"
        route == "library" || route.startsWith("article/") || route.startsWith("guide/") -> "library"
        route == "map" -> "map"
        route == "tools" || route.startsWith("tool/") || route.startsWith("mesh/") -> "tools"
        else -> null
    }

    /** 화면 전체를 써야 해서 레일을 치우는 화면. 게임판, 원본 배치를 그대로 두는 모스 수신. */
    fun hidesRail(route: String?): Boolean = route != null && (route.startsWith("tool/games/") || route == "tool/morse")
}

/** 지금 창이 태블릿 배치를 쓸 만큼 넓고 높은지. */
@Composable
@ReadOnlyComposable
fun isWideScreen(): Boolean = LocalConfiguration.current.let { Tablet.isWide(it.screenWidthDp, it.screenHeightDp) }

/** 목록과 내용을 나란히 둘 만큼 넓은지. */
@Composable
@ReadOnlyComposable
fun isTwoPaneScreen(): Boolean = LocalConfiguration.current.let { Tablet.isTwoPane(it.screenWidthDp, it.screenHeightDp) }

/**
 * 왼쪽에 목록, 오른쪽에 고른 항목의 내용을 나란히 둔다. 고른 것이 없으면([detail] 이 null) 오른쪽에 [empty] 를 흐리게 적는다.
 * 목록에서 하나를 눌러도 화면이 바뀌지 않아, 다른 항목으로 옮겨 가려고 뒤로 갈 필요가 없다.
 * [listWidth] 는 목록 쪽 폭. 대화방 목록처럼 한 줄에 담을 것이 많은 목록은 더 넓게 준다.
 */
@Composable
fun ListDetail(list: @Composable () -> Unit, detail: (@Composable () -> Unit)?, empty: String, listWidth: Dp = Tablet.LIST_PANE) {
    Row(Modifier.fillMaxSize()) {
        Box(Modifier.width(listWidth).fillMaxHeight()) { list() }
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
            if (detail != null) detail() else Text(empty, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** 넓은 화면에서 한 단짜리 내용을 읽기 좋은 폭으로 가운데에 둔다. 휴대폰에서는 아무것도 바꾸지 않는다. */
@Composable
fun ReadableWidth(content: @Composable () -> Unit) {
    // 창 크기가 기준을 넘나들어도(분할 화면) 안쪽 화면의 상태가 날아가지 않게 두 경우의 짜임을 같게 둔다.
    val wide = isWideScreen()
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Box(if (wide) Modifier.widthIn(max = Tablet.READABLE).fillMaxHeight() else Modifier.fillMaxSize()) { content() }
    }
}
