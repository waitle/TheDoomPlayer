package com.magicconch.survival.llm

/**
 * 올려 둔 GGUF 모델 하나와 그 KV 캐시. 앱과 PC 실험실이 같이 쓴다.
 *
 * 턴마다 대화 전체를 [prepare]에 넘긴다. 앞 턴과 겹치는 앞부분(시스템 프롬프트, 이전 대화)은 KV 캐시에 남아 있어 다시 계산하지 않는다.
 * [cancel]만 다른 스레드에서 불러도 된다. 나머지는 한 번에 한 스레드만 부른다.
 */
class LlamaSession private constructor(@Volatile private var handle: Long, val kvType: Int, val canDecide: Boolean) : AutoCloseable {
    class Message(val role: String, val content: String)

    /** 초안 모델 파일과 그 쓰임새. [tokens]는 한 번에 찍는 수의 상한, [minProbability]는 이보다 자신 없으면 찍기를 멈추는 확률이다. */
    class Draft(val path: String, val tokens: Int, val minProbability: Float)

    class PrepareException(val code: Int) : RuntimeException(
        when (code) {
            // PromptPlanner.isOverflow 가 이 글로 넘침을 알아보고 입력을 줄여 다시 보낸다.
            LlamaNative.ERR_OVERFLOW -> "input too long for the context"
            LlamaNative.ERR_TEMPLATE -> "chat template failed"
            LlamaNative.ERR_ABORTED -> "cancelled"
            else -> "decode failed"
        },
    )

    val contextSize: Int = LlamaNative.contextSize(handle)

    /** 기억의 뒷부분만 지울 수 있는지. LFM 계열은 못 지운다. */
    val canDropTail: Boolean = LlamaNative.canDropTail(handle)

    /** 초안 모델이 붙었는지. 붙으면 [next] 여러 번이 본 모델의 계산 한 번으로 끝난다. */
    val hasDraft: Boolean = LlamaNative.hasDraft(handle)

    private var historyFirst = false

    /**
     * 이 모델과 이 대화에 맞는 배치로 놓는다. 무엇을 앞에 두느냐가 KV 캐시에서 다시 쓰는 양을 정한다.
     *  - 지시 → 이전 대화 → 질문: 지시의 앞부분(늘 같은 규칙, 자료가 같으면 전부)을 다시 쓴다. 이전 대화는 매번 다시 읽는다.
     *  - 이전 대화 → 지시 → 질문: 이전 대화를 다시 쓴다. 지시와 자료는 매번 다시 읽는다.
     * 그래서 대화가 짧을 때는 지시를 앞에 두고, 이전 대화가 지시보다 길어지면 뒤로 보낸다([historyFirst]).
     * 기억의 뒷부분을 못 지우는 모델(LFM3)은 앞 턴에 그대로 이어 붙을 때만 다시 쓸 수 있어 늘 지시를 앞에 둔다.
     */
    fun messages(system: String, history: List<Turn>, prompt: String): List<Message> {
        val historyTokens = history.sumOf { TokenEstimate.of(it.user) + TokenEstimate.of(it.model) }
        historyFirst = historyFirst(historyFirst, canDropTail, TokenEstimate.of(system), historyTokens)
        return messages(system, history, prompt, systemFirst = !historyFirst)
    }

    /**
     * [stable]은 턴이 바뀌어도 같은 지시(인물과 원칙), [turn]은 이번 턴의 규칙과 자료다([com.magicconch.survival.agent.AgentOutput]).
     * [stable] → 이전 대화 → [turn] → 질문 순으로 놓으면 앞의 둘이 KV 캐시에 남아, 새로 읽는 것이 직전 턴과 이번 턴의 몫으로 묶인다.
     * 지시 전체를 한 덩어리로 두면 둘 가운데 하나만 다시 쓸 수 있다([messages]의 두 배치).
     * 기억의 뒷부분을 못 지우는 모델(LFM3)과 나눌 것이 없는 지시는 예전처럼 한 덩어리로 놓는다.
     */
    fun messages(stable: String, turn: String, history: List<Turn>, prompt: String): List<Message> {
        if (stable.isBlank() || !canDropTail) return messages(listOf(stable, turn).filter { it.isNotBlank() }.joinToString("\n\n"), history, prompt)
        historyFirst = false
        return split(stable, turn, history, prompt)
    }

    /** 턴의 첫 호출. 쉬는 동안 들어온 [cancel]을 지운다. 이 뒤의 [cancel]은 [prepare]가 시작되기 전에 와도 그 턴을 멈춘다. */
    fun beginTurn() = LlamaNative.beginTurn(live())

    /** 입력 토큰 수를 돌려준다. 넘치거나 멈췄거나 실패하면 [PrepareException]. */
    fun prepare(messages: List<Message>, thinking: Boolean, temperature: Float, topK: Int, topP: Float, maxOut: Int): Int {
        val n = LlamaNative.prepare(
            live(),
            Array(messages.size) { LlamaNative.utf8(messages[it].role) },
            Array(messages.size) { LlamaNative.utf8(messages[it].content) },
            thinking, temperature, topK, topP, maxOut,
        )
        if (n < 0) throw PrepareException(n)
        return n
    }

    /**
     * [ask]의 보기마다 확률을 구한다. 글을 만들지 않아 입력을 한 번 읽는 시간만 든다. 대화의 KV 캐시는 그대로 남는다.
     * 답을 만드는 중([prepare]와 마지막 [next] 사이)에는 부를 수 없다. 판단을 켜지 않고 연 세션이거나 실패하면 null.
     *
     * 턴의 일부로 부른다: 먼저 [beginTurn]을 불러야 한다. 앞 턴에서 [cancel]된 채로 부르면 멈춤 표시가 남아 있어 null 이 나온다.
     */
    fun decide(ask: Decisions.Ask): Decision? {
        if (!canDecide) return null
        require(ask.labels.size >= 2 && ask.labels.none { it.isEmpty() } && ask.labels.distinct().size == ask.labels.size) { "labels must be distinct and non-empty" }
        val p = LlamaNative.decide(
            live(),
            Array(ask.messages.size) { LlamaNative.utf8(ask.messages[it].role) },
            Array(ask.messages.size) { LlamaNative.utf8(ask.messages[it].content) },
            Array(ask.labels.size) { LlamaNative.utf8(ask.labels[it]) },
        ) ?: return null
        if (p.size != ask.labels.size + 1) return null
        return Decision(p.take(ask.labels.size).map { it.toDouble() }, p.last().toDouble())
    }

    /** 토큰 하나를 만들고 지금까지의 답 전체를 돌려준다. 끝났으면 null. */
    fun next(): String? = LlamaNative.next(live())?.toString(Charsets.UTF_8)

    /** 지금까지의 답. 끝난 뒤에는 해석기가 마무리한 최종 글이다. */
    fun content(): String = LlamaNative.content(live()).toString(Charsets.UTF_8)

    val tokenCount: Int get() = LlamaNative.tokenCount(live())

    /** 이번 턴에 내보낸 토큰 수. */
    val generatedTokens: Int get() = LlamaNative.generatedTokens(live())

    /** 이번 턴에 초안으로 찍은 토큰 수와 그중 받아들인 수. 초안이 없으면 0. */
    val draftedTokens: Int get() = LlamaNative.draftedTokens(live())
    val acceptedTokens: Int get() = LlamaNative.acceptedTokens(live())
    val reusedTokens: Int get() = LlamaNative.reusedTokens(live())

    /** 닫는 일과 겹치지 않게 묶는다. 멈춤 버튼은 화면 스레드에서, 닫기는 생성이 끝난 스레드에서 온다. */
    private val closing = Any()

    fun cancel() = synchronized(closing) {
        if (handle != 0L) LlamaNative.cancel(handle)
    }

    override fun close() = synchronized(closing) {
        val h = handle
        handle = 0L
        if (h != 0L) LlamaNative.free(h)
    }

    private fun live(): Long = handle.also { check(it != 0L) { "session closed" } }

    companion object {
        const val SYSTEM = "system"
        const val USER = "user"
        const val MODEL = "assistant"

        /** 올린 모델에서 읽은 값. 컨텍스트 크기를 고를 때 쓴다. */
        class ModelInfo(
            /** 모델이 학습된 컨텍스트 길이. 모르면 0. */
            val trainContext: Int,
            /** 토큰 하나가 KV 캐시에서 차지하는 바이트 수. 가속 장치에서만 잰다(작은 컨텍스트를 한 번 만들어 본다). CPU 는 0. */
            val kvBytesPerToken: Long,
        )

        /**
         * 모델을 올리고 [sizes]가 준 크기를 앞에서부터 차례로 해 본다. 모델은 한 번만 올리므로 크기를 줄여 다시 해 보는 일이 빠르다.
         * 양자화한 KV 캐시로 컨텍스트를 만들지 못하면(플래시 어텐션을 못 쓰는 구성) f16 으로 다시 해 본다.
         * 그래도 안 되면 null. [device]가 비어 있으면 CPU, 아니면 그 이름의 가속 장치를 쓴다.
         * [sizes]는 모델을 올린 뒤에 불리므로, 가속 장치는 그때 남은 메모리로 크기를 고를 수 있다.
         * [accept]는 컨텍스트를 만든 직후에 불린다. false 를 주면(만들고 보니 메모리가 너무 적게 남았다) 그 크기를 버리고 다음 크기로 간다.
         * [draft]를 주면 초안 모델도 올린다. 올리지 못해도 본 모델은 그대로 쓴다([hasDraft]로 안다).
         * [decisions]를 켜면 [decide]를 쓸 수 있다.
         */
        fun open(
            path: String, threads: Int, device: String = "", kvType: Int = LlamaNative.KV_Q8, draft: Draft? = null,
            beforeAttempt: (tokens: Int) -> Unit = {}, accept: (tokens: Int) -> Boolean = { true }, decisions: Boolean = false,
            sizes: (ModelInfo) -> List<Int>,
        ): LlamaSession? {
            val h = LlamaNative.loadModel(LlamaNative.utf8(path), LlamaNative.utf8(device))
            if (h == 0L) return null
            var done = false
            try {
                if (draft != null) LlamaNative.loadDraft(h, LlamaNative.utf8(draft.path), draft.tokens, draft.minProbability)
                val info = ModelInfo(LlamaNative.trainContext(h), if (device.isEmpty()) 0 else LlamaNative.kvBytesPerToken(h, kvType))
                for (tokens in sizes(info)) {
                    beforeAttempt(tokens)
                    for (kv in listOf(kvType, LlamaNative.KV_F16).distinct()) {
                        if (LlamaNative.createContext(h, tokens, threads, kv, decisions)) {
                            // 받아들이지 않은 크기는 KV 자료형을 바꿔 다시 해 보지 않는다. f16 은 더 크다.
                            if (!accept(tokens)) break
                            done = true
                            return LlamaSession(h, kv, decisions)
                        }
                    }
                }
                return null
            } finally {
                if (!done) LlamaNative.free(h)
            }
        }

        /**
         * 이전 대화를 지시 앞에 둘지. [current]는 앞 턴의 답이다.
         * 한번 앞에 두면 대화가 이어지는 동안 그대로 둔다. 배치를 바꾸는 턴은 캐시를 전부 버리므로 오락가락하지 않게 한다.
         * 새 대화(이전 대화 없음)에서 처음으로 돌아간다.
         */
        fun historyFirst(current: Boolean, canDropTail: Boolean, systemTokens: Int, historyTokens: Int): Boolean = when {
            !canDropTail || historyTokens == 0 -> false
            current -> true
            else -> historyTokens >= systemTokens
        }

        fun open(
            path: String, contextTokens: Int, threads: Int, device: String = "", kvType: Int = LlamaNative.KV_Q8, draft: Draft? = null,
            decisions: Boolean = false,
        ): LlamaSession? = open(path, threads, device, kvType, draft, decisions = decisions) { listOf(contextTokens) }

        /** 늘 같은 지시를 맨 앞에, 이번 턴의 지시를 질문 바로 앞에 둔다. */
        fun split(stable: String, turn: String, history: List<Turn>, prompt: String): List<Message> = buildList {
            add(Message(SYSTEM, stable))
            for (t in history) {
                add(Message(USER, t.user))
                add(Message(MODEL, t.model))
            }
            if (turn.isNotBlank()) add(Message(SYSTEM, turn))
            add(Message(USER, prompt))
        }

        /**
         * 이전 대화를 앞에, 이번 턴의 지시([system])와 질문을 뒤에 둔다.
         *
         * [system]에는 턴마다 달라지는 규칙과 자료가 붙어 있다. 이것을 맨 앞에 두면 앞 턴과 겹치는 부분이 없어
         * 이전 대화까지 매 턴 처음부터 다시 계산한다(S25 Ultra 에서 670 토큰 중 17 토큰만 재사용).
         * 뒤에 두면 이전 대화는 KV 캐시에 남아, 대화가 길어져도 새로 계산하는 양이 이번 턴의 몫으로 묶인다.
         * 이전 대화가 없는 첫 턴은 어느 쪽이든 같다. 모델에 맞는 쪽은 세션의 [LlamaSession.messages]가 고른다.
         */
        fun messages(system: String, history: List<Turn>, prompt: String, systemFirst: Boolean): List<Message> = buildList {
            if (systemFirst && system.isNotBlank()) add(Message(SYSTEM, system))
            for (t in history) {
                add(Message(USER, t.user))
                add(Message(MODEL, t.model))
            }
            if (!systemFirst && system.isNotBlank()) add(Message(SYSTEM, system))
            add(Message(USER, prompt))
        }
    }
}
