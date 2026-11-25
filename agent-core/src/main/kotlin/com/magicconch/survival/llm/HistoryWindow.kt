package com.magicconch.survival.llm

/**
 * 다시 보낼 이전 대화가 어느 턴부터 시작하는지 붙잡아 둔다.
 *
 * llama.cpp 는 앞 턴과 입력의 앞부분이 같으면 그만큼을 KV 캐시에서 다시 쓴다. "최근 N턴"처럼 턴마다 시작점을 한 칸씩 밀면
 * 입력의 맨 앞이 매번 달라져 캐시를 전부 버린다. 그래서 시작점은 그대로 두고, 턴 수나 토큰이 상한을 넘을 때만 절반쯤으로 한꺼번에 당긴다.
 * 처음부터 다시 계산하는 일이 턴마다가 아니라 여러 턴에 한 번이 된다.
 *
 * 앞부분을 다시 쓰지 못하는 경로(LiteRT, 기억의 뒷부분을 못 지우는 모델)에서는 얻는 것 없이 이전 대화만 줄어드니 쓰지 않는다.
 */
class HistoryWindow {
    private var start = 0
    private var lastMaxTurns = 0
    private var lastCap = 0

    /**
     * [all] 은 대화의 끝난 턴 전부(오래된 것부터)이고 뒤에만 덧붙는다. 그중 다시 보낼 뒷부분을 돌려준다.
     * [capTokens] 는 [TokenEstimate] 어림 기준이다.
     */
    fun select(all: List<Turn>, maxTurns: Int, capTokens: Int): List<Turn> {
        // 대화를 지우고 새로 시작했다.
        if (start > all.size) start = 0
        // 상한이 커졌으면(절전을 껐다, 더 큰 컨텍스트로 다시 올렸다) 좁혀 둔 창을 다시 넓힌다. 작은 상한에 맞춘 시작점이 굳지 않게 한다.
        // 토큰 상한은 턴마다 다시 재는 배수(tokenFactor)에 따라 조금씩 흔들린다. 그 정도로는 넓히지 않는다. 넓히면 시작점이 바뀌어 캐시를 버린다.
        if (maxTurns > lastMaxTurns || capTokens > lastCap + lastCap / 4) start = (all.size - maxTurns).coerceAtLeast(0)
        lastMaxTurns = maxTurns
        lastCap = capTokens
        var from = start
        if (all.size - from > maxTurns) from = all.size - (maxTurns + 1) / 2
        if (cost(all, from) > capTokens) {
            // 가장 최근 턴 하나는 상한을 넘어도 남긴다. 실제로 들어갈지는 PromptPlanner 가 남은 자리로 정한다.
            while (from < all.size - 1 && cost(all, from) > capTokens / 2) from++
        }
        start = from
        return all.subList(from, all.size)
    }

    fun reset() {
        start = 0
        lastMaxTurns = 0
        lastCap = 0
    }

    private fun cost(all: List<Turn>, from: Int): Int {
        var total = 0
        for (i in from until all.size) total += TokenEstimate.of(all[i].user) + TokenEstimate.of(all[i].model) + PER_TURN_TOKENS
        return total
    }

    companion object {
        /** 대화 템플릿이 질문과 답에 덧붙이는 토큰. [PromptPlanner] 가 턴마다 세는 값과 같다. */
        private const val PER_TURN_TOKENS = 16

        /**
         * 이전 대화가 컨텍스트에서 쓸 수 있는 몫(%). 근거 문서와 답변 자리를 뺀 나머지에 대개 들어가는 크기로 잡았다.
         * 자료가 유난히 큰 턴(응급)에는 [PromptPlanner] 가 그 턴에만 이전 대화를 덜 넣는다. 그때도 시작점은 옮기지 않아 다음 턴에 대화가 돌아온다.
         */
        private const val SHARE = 35

        /** 컨텍스트 [contextTokens] 에서 이전 대화에 줄 상한. [tokenFactor] 는 이 모델의 실제 토큰 수가 어림보다 몇 배인지다. */
        fun capTokens(contextTokens: Int, tokenFactor: Double): Int = (contextTokens * SHARE / 100 / tokenFactor).toInt()
    }
}
