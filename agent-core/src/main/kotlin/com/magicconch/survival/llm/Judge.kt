package com.magicconch.survival.llm

/**
 * 보기 가운데 하나를 고르는 판단기. 글을 만들지 않고 입력을 한 번 읽는 것으로 끝난다([LlamaSession.decide]).
 * 대화 모델의 판단 시퀀스일 수도, 다른 장치에 따로 올린 작은 모델일 수도 있다. 못 고르면 null 이고,
 * 부르는 쪽은 그때 규칙으로 정한 기본값을 쓴다. 판단기가 없어도 대화는 돌아가야 한다.
 */
fun interface Judge {
    fun decide(ask: Decisions.Ask): Decision?

    companion object {
        /** 판단기를 쓸 수 없는 구성(LiteRT, 판단을 켜지 않은 세션, 절전). */
        val NONE = Judge { null }
    }
}

/**
 * 한 턴 동안 쓰는 판단기. 판단 하나는 입력 150~250토큰을 읽는 일이라 장치에 따라 0.1초(NPU)에서 2초(CPU)가 든다.
 * 그래서 턴마다 횟수([maxCalls])를 묶고, 같은 물음은 다시 계산하지 않는다(컨텍스트가 넘쳐 턴을 다시 조립할 때).
 * [close] 뒤에는 계산해 둔 답만 돌려준다. 세션을 붙잡고 있는 동안에만 새로 물을 수 있기 때문이다.
 */
class TurnJudge(private val delegate: Judge, val maxCalls: Int) : Judge {
    /** 무엇을 물어 무엇을 골랐는지. 실험실 기록과 속도 로그에 쓴다. 대화 내용은 담지 않는다. */
    class Trace(val name: String, val choice: Int, val confidence: Double, val mass: Double, val millis: Long)

    private val cache = HashMap<String, Decision?>()
    private val traces = ArrayList<Trace>()
    private var closed = false
    private var limit = maxCalls

    var calls = 0
        private set

    /** 이 턴에 새로 물을 횟수를 [max]로 줄인다. 늘리지는 못한다. 턴을 다시 조립해 또 불러도 같은 값이다. */
    fun restrict(max: Int) {
        limit = minOf(limit, max.coerceAtLeast(0))
    }

    val trace: List<Trace> get() = traces

    /** 새로 물을 수 있는 횟수. */
    val left: Int get() = if (closed) 0 else (limit - calls).coerceAtLeast(0)

    override fun decide(ask: Decisions.Ask): Decision? = decide("", ask)

    /**
     * 뒤에 물을 것을 위해 [reserve]번을 남기고 묻는다. 남은 횟수가 그보다 많지 않으면 묻지 않는다(null).
     * 이미 계산해 둔 물음은 남은 횟수와 상관없이 답한다. 닫힌 뒤에 턴을 다시 조립해도 같은 답이 나와야 하기 때문이다.
     */
    fun decide(name: String, ask: Decisions.Ask, reserve: Int): Decision? =
        if (cache.containsKey(key(ask)) || left > reserve) decide(name, ask) else null

    private fun key(ask: Decisions.Ask) = ask.messages.joinToString("\u0001") { it.content } + "\u0002" + ask.labels.joinToString("")

    fun decide(name: String, ask: Decisions.Ask): Decision? {
        val key = key(ask)
        if (cache.containsKey(key)) return cache[key]
        if (left == 0) return null
        calls++
        val t0 = System.nanoTime()
        val d = delegate.decide(ask)
        cache[key] = d
        if (d != null) traces += Trace(name, d.choice, d.confidence, d.mass, (System.nanoTime() - t0) / 1_000_000)
        return d
    }

    fun close() {
        closed = true
    }

    companion object {
        val NONE = TurnJudge(Judge.NONE, 0)

        /**
         * 장치마다 한 턴에 쓸 판단 횟수. 판단은 읽기만 하는 일이라 입력 처리 속도가 곧 비용이다
         * (S25 Ultra 의 Gemma 4 E4B: NPU 초당 약 1500토큰, GPU 250, CPU 110).
         * 절전 중에는 쓰지 않고, 판단 문항을 통과하지 못한 모델([qualified])에도 쓰지 않는다. [backend] 는 엔진이 올린 장치 이름("npu", "gpu", 그 밖은 CPU)이다.
         *
         * 한 턴에 물을 수 있는 것은 넷이다: 곤란한 사정인지, 어느 자료인지, 그 자료가 맞는지(낱말이 가장 많이 겹친 문서가 따로 있으면 그것도),
         * 되묻기를 거둘지. 다 묻는 턴은 드물고(되묻기는 낱말 규칙이 걸린 턴에만 묻는다) 위급한 턴에는 하나도 묻지 않는다.
         * 모자라면 먼저 묻는 것부터 쓰고 나머지는 낱말 규칙으로 정한다. CPU 의 두 번은 물음과 낱말 규칙이 곤란한 사정으로 읽은 말에서는
         * "어느 자료인지"와 "그 자료가 맞는지"다: 고르기만 하면 자료에 없는 일에도 하나를 골라 붙이고, 엉뚱한 자료는 없는 것보다 나쁘다
         * ([com.magicconch.survival.agent.Evidence]). 낱말 규칙으로는 잡담인 평서문에서는 "곤란한 사정인지"와 "어느 자료인지"에 쓰여 확인은 묻지 못한다.
         * 이 횟수로 답이 얼마나 늦어지는지는 기기에서 재지 못했다. 위의 속도로 어림하면 판단 한 번이 NPU 0.1~0.2초, GPU 0.6~1초, CPU 1.4~2.3초다.
         */
        fun callsFor(backend: String, powerSaver: Boolean, qualified: Boolean = true): Int = when {
            powerSaver || !qualified -> 0
            backend.equals("npu", ignoreCase = true) -> 4
            backend.equals("gpu", ignoreCase = true) -> 3
            else -> 2
        }

        /**
         * 판단을 맡겨도 되는 모델인지. [model] 은 모델 계열 이름이나 파일 이름이다.
         *
         * 판단기는 대화 모델과 같은 모델이다. 모델이 물음을 맞히지 못하면 판단은 시간만 쓰고 턴을 틀린 쪽으로 보낸다.
         * 앱이 실제로 묻는 물음 그대로, 답을 적어 둔 문항으로 PC 에서 잰 것(2026-11-17, docs/AI_AGENT.md):
         *  - 곤란한 사정인지(예·아니오 70문항): Gemma 4 E4B 67, LFM3 1.7B 42.
         *  - 어느 자료인지(보기 고르기 50문항): Gemma 33, LFM3 24.
         *  - 그 자료가 맞는지(예·아니오 74문항): Gemma 65, LFM3 46.
         * 예·아니오는 아무렇게나 골라도 절반을 맞힌다. LFM3 는 그 근처이고, 이 모델에 판단을 맡겨 조립한 턴은
         * 맡기지 않은 턴과 붙은 문서가 거의 같았다(같은 69턴에 엉뚱한 문서 63개와 65개). 그래서 묻지 않고 낱말 규칙으로만 조립한다.
         * 새 모델을 넣으면 같은 문항으로 재고(llmlab --decide), 못 미치면 여기에 적는다. 재지 않은 모델은 막지 않는다.
         */
        fun qualified(model: String): Boolean = UNQUALIFIED.none { model.startsWith(it, ignoreCase = true) }

        private val UNQUALIFIED = listOf("lfm3-1.7b")

        /**
         * 판단 결과를 믿을지. 확률은 보정된 값이 아니어서(틀린 답의 평균 확신 0.73) 문턱을 높게 둔다.
         * [Decision.mass] 가 낮으면 모델이 보기 기호가 아닌 다른 말을 하려던 것이다.
         */
        fun sure(d: Decision?, confidence: Double = 0.8, mass: Double = 0.5): Boolean =
            d != null && d.confidence >= confidence && d.mass >= mass
    }
}
