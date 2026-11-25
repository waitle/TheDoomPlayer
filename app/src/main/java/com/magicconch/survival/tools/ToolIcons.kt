package com.magicconch.survival.tools

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** 머티리얼 아이콘에 없는 도구 아이콘. Icon 이 색을 입히므로 채우기 색은 의미가 없다. */
object ToolIcons {
    /** 안테나가 달린 무전기. 화면과 스피커 구멍은 뚫어 둔다. */
    val Walkie: ImageVector by lazy {
        ImageVector.Builder("Walkie", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
                rect(7f, 1.5f, 2f, 6f)
                moveTo(7.5f, 7f)
                horizontalLineTo(16.5f)
                quadTo(18.5f, 7f, 18.5f, 9f)
                verticalLineTo(20.5f)
                quadTo(18.5f, 22.5f, 16.5f, 22.5f)
                horizontalLineTo(7.5f)
                quadTo(5.5f, 22.5f, 5.5f, 20.5f)
                verticalLineTo(9f)
                quadTo(5.5f, 7f, 7.5f, 7f)
                close()
                rect(8f, 9.5f, 8f, 3f)
                rect(8.5f, 15f, 7f, 1f)
                rect(8.5f, 17f, 7f, 1f)
                rect(8.5f, 19f, 7f, 1f)
            }
        }.build()
    }

    /** 모스 부호 ·−·· 모양. */
    val Morse: ImageVector by lazy {
        ImageVector.Builder("Morse", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Black)) {
                dot(2.8f)
                moveTo(8.6f, 10.4f)
                horizontalLineTo(12.4f)
                arcToRelative(1.6f, 1.6f, 0f, false, true, 0f, 3.2f)
                horizontalLineTo(8.6f)
                arcToRelative(1.6f, 1.6f, 0f, false, true, 0f, -3.2f)
                close()
                dot(17f)
                dot(21.2f)
            }
        }.build()
    }

    private fun PathBuilder.rect(x: Float, y: Float, w: Float, h: Float) {
        moveTo(x, y)
        horizontalLineToRelative(w)
        verticalLineToRelative(h)
        horizontalLineToRelative(-w)
        close()
    }

    private fun PathBuilder.dot(cx: Float, cy: Float = 12f, r: Float = 1.8f) {
        moveTo(cx - r, cy)
        arcToRelative(r, r, 0f, true, true, 2 * r, 0f)
        arcToRelative(r, r, 0f, true, true, -2 * r, 0f)
        close()
    }
}
