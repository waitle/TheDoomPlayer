package com.magicconch.survival.walkie

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput

/**
 * 누르고 있는 동안 송신한다. 손가락이 버튼 밖으로 나가거나 위아래로 끌려도 뗄 때까지 송신을 유지한다.
 *
 * `detectTapGestures`는 손가락이 버튼 밖으로 나가거나 부모 스크롤이 제스처를 가져가면 눌림을 취소해 버린다.
 * 여기서는 움직임 이벤트를 소비해 부모 스크롤이 가로채지 못하게 하고, 처음 누른 손가락이 떨어질 때만 푼다.
 * 화면이 사라지거나 [enabled]가 꺼져 코루틴이 취소돼도 `finally`에서 송신을 푼다.
 */
fun Modifier.pushToTalk(enabled: Boolean = true): Modifier = pointerInput(enabled) {
    if (!enabled) return@pointerInput
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        down.consume()
        WalkieEngine.press()
        try {
            do {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id }
                change?.consume()
            } while (change != null && change.pressed)
        } finally {
            WalkieEngine.release()
        }
    }
}
