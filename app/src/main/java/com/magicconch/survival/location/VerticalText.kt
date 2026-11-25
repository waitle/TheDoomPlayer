package com.magicconch.survival.location

import android.content.res.Resources
import com.magicconch.survival.R
import kotlin.math.abs
import kotlin.math.roundToInt

/** 오르내림 추정값을 화면에 쓰는 글로 바꾼다. 지도·기압계·내 위치 알리기 화면이 같은 표현을 쓴다. */
object VerticalText {
    /** 이 안쪽은 추정 오차와 구분되지 않아 기준과 같은 높이로 말한다. */
    const val LEVEL_M = 1.5f

    /** "지상 약 12 m"·"지하 약 8 m"·"지면 높이". 지면을 아직 못 잡았으면 기록을 시작한 자리와 견준다. */
    fun height(res: Resources, rel: Float, grounded: Boolean): String {
        val m = abs(rel).roundToInt()
        return when {
            abs(rel) < LEVEL_M -> res.getString(if (grounded) R.string.vt_ground else R.string.vt_start_same)
            grounded -> res.getString(if (rel > 0) R.string.vt_above else R.string.vt_below, m)
            else -> res.getString(if (rel > 0) R.string.vt_start_up else R.string.vt_start_down, m)
        }
    }

    fun height(res: Resources, s: VerticalState): String = height(res, s.rel, s.grounded)

    fun move(res: Resources, s: VerticalState): String = when (s.move) {
        VerticalMove.UP -> res.getString(R.string.vt_move_up, abs(s.rate))
        VerticalMove.DOWN -> res.getString(R.string.vt_move_down, abs(s.rate))
        VerticalMove.LEVEL -> res.getString(R.string.vt_move_level)
    }

    fun arrow(move: VerticalMove): String = when (move) {
        VerticalMove.UP -> "▲ "
        VerticalMove.DOWN -> "▼ "
        VerticalMove.LEVEL -> ""
    }
}
