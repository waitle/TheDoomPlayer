package com.magicconch.survival.agent

/**
 * 한 턴에 모델에게 줄 앱 데이터. [facts] 는 [현재 상황] 아래, [outlook] 은 [미리 챙길 것] 아래에 한 줄씩 들어간다.
 * [known] 은 사용자가 대화에서 직접 말한 사정(없는 것, 안 되는 것, 이미 해 본 것)이다. 질문 바로 앞에 놓이고, 자리가 모자라도 가장 먼저 자리를 잡는다.
 */
data class Board(val facts: List<String>, val outlook: List<String>, val ask: String?, val known: List<String> = emptyList()) {
    val isEmpty: Boolean get() = facts.isEmpty() && outlook.isEmpty() && ask == null && known.isEmpty()

    companion object {
        val EMPTY = Board(emptyList(), emptyList(), null)
    }
}
