package com.magicconch.survival.llm

/**
 * 올려 둔 결정 모델(GGUF) 하나. 판단 물음([Decisions.Ask])을 읽고 보기마다의 확률을 내놓는다. 글은 만들지 않는다.
 *
 * 대화 모델([LlamaSession])과 따로 올린다. 서로 다른 장치에 두면(대화는 NPU, 결정은 GPU 처럼) 둘이 메모리와 계산을 다투지 않는다.
 * 물음마다 처음부터 읽으므로 남기는 상태가 없다. [cancel]만 다른 스레드에서 불러도 된다.
 */
class DecisionSession private constructor(@Volatile private var handle: Long, val type: String, val device: String) : Judge, AutoCloseable {
    /** 물음 하나가 넘지 못하는 토큰 수. 넘으면 [decide]가 null 을 준다. */
    val contextSize: Int = LlamaNative.contextSize(handle)

    private val temperatures = HashMap<String, Float>()

    /**
     * [ask]의 보기마다 확률을 구한다. 물음을 한 번 읽는 시간만 든다.
     * 물음의 갈래와 보기를 따로 적지 않은 물음([Decisions.Ask.options]가 빔)이거나, 길어서 들어가지 않거나, 실패하면 null.
     *
     * 턴의 일부로 부른다: 먼저 [beginTurn]을 불러야 한다. 앞 턴에서 [cancel]된 채로 부르면 멈춤 표시가 남아 있어 null 이 나온다.
     */
    override fun decide(ask: Decisions.Ask): Decision? {
        if (ask.options.size < 2) return null
        val labels = DecisionModels.labels(ask)
        val h = live()
        val logits = LlamaNative.readDecision(
            h,
            LlamaNative.utf8(DecisionModels.prompt(ask)),
            labels.flatten().map(LlamaNative::utf8).toTypedArray(),
            IntArray(labels.size) { labels[it].size },
        ) ?: return null
        if (logits.size != labels.size) return null
        val kind = DecisionModels.question(ask).type
        val bucket = "$kind/${labels.size}"
        val t = temperatures.getOrPut(bucket) { LlamaNative.decisionTemperature(h, LlamaNative.utf8(kind), labels.size) }
        return DecisionModels.read(logits, t)
    }

    /** 턴을 시작할 때 부른다. 쉬는 동안 들어온 [cancel]을 지운다. */
    fun beginTurn() = LlamaNative.beginTurn(live())

    /** 닫는 일과 겹치지 않게 묶는다. 멈춤 버튼은 화면 스레드에서, 닫기는 판단이 끝난 스레드에서 온다. */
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
        /**
         * 물음 하나에 잡아 두는 토큰 수. PC 에서 이 경로로 읽은 재난 판단 424 문항(자료 보기 여섯 개를 늘어놓은 물음 포함)이
         * 모두 이 안에 들어갔다. 가속 장치의 계산 버퍼가 이 수에 비례하므로 더 넉넉히 잡지 않는다. 넘는 물음은 낱말 규칙으로 정한다.
         */
        const val CONTEXT = 1024

        /**
         * 결정 모델을 올린다. [device]가 비어 있으면 CPU, 아니면 그 이름의 가속 장치다. [sizes]를 앞에서부터 해 본다.
         * 파일이 [DecisionModels.TYPE]의 결정 모델이 아니거나 컨텍스트를 만들지 못하면 null.
         * 앞의 경우에는 [wrongType]을 파일에 적힌 갈래(대화 모델이면 빈 글)와 함께 부른다. 다른 장치에 올려도 같으니 다시 해 볼 까닭이 없다.
         * [accept]는 컨텍스트를 만든 직후에 불린다. false 를 주면(만들고 보니 메모리가 너무 적게 남았다) 그 크기를 버리고 다음 크기로 간다.
         */
        fun open(
            path: String, threads: Int, device: String = "", sizes: List<Int> = listOf(CONTEXT),
            accept: (tokens: Int) -> Boolean = { true },
            wrongType: (type: String) -> Unit = {},
        ): DecisionSession? {
            val h = LlamaNative.loadModel(LlamaNative.utf8(path), LlamaNative.utf8(device))
            if (h == 0L) return null
            var done = false
            try {
                val type = LlamaNative.decisionType(h).toString(Charsets.UTF_8)
                if (type != DecisionModels.TYPE) {
                    wrongType(type)
                    return null
                }
                for (tokens in sizes) {
                    if (LlamaNative.createDecisionContext(h, tokens, threads) && accept(tokens)) {
                        done = true
                        return DecisionSession(h, type, device)
                    }
                }
                return null
            } finally {
                if (!done) LlamaNative.free(h)
            }
        }
    }
}
