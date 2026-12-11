package com.magicconch.survival.llm

/**
 * AI 모델이 쓸 메모리를 하나의 풀로 보고, 사용자가 모델을 블록처럼 넣고 빼는 배치의 규칙.
 * 안드로이드에 기대지 않는 순수 함수라 단위 테스트로 규칙을 고정한다.
 *
 * 블록의 크기는 어림값이다.
 *  - 모델 파일: llama.cpp 는 파일을 통째로 메모리에 비추므로 파일 크기를 그대로 쓴다([ContextSizing.choose] 와 같다).
 *  - 대화 기억(KV 캐시): 토큰 수 × 토큰당 크기. 가속 장치에서 잰 값이 있으면 그것을, 없으면 [ContextSizing.BYTES_PER_TOKEN] 을 쓴다.
 */
object MemoryPool {
    enum class Kind { CHAT, CONTEXT, DRAFT, DECISION }

    /**
     * 풀에 넣을 수 있는 블록 하나. [key] 는 대화 모델이면 모델 id, 아니면 [Kind] 의 이름이다.
     * [removable] 이 거짓이면 풀에서 뺄 수 없다(대화 모델과 대화 기억). 대화 모델은 다른 대화 모델로 바꿔 넣는 것만 된다.
     */
    data class Block(val key: String, val kind: Kind, val bytes: Long, val placed: Boolean, val removable: Boolean = true)

    /** 풀에 넣은 블록의 합. */
    fun used(blocks: List<Block>): Long = blocks.filter { it.placed }.sumOf { it.bytes }

    fun free(pool: Long, blocks: List<Block>): Long = pool - used(blocks)

    /**
     * [block] 을 풀에 넣으면 들어가는지. 대화 모델은 이미 들어 있는 대화 모델과 바꿔 넣으므로 그 크기를 빼고 잰다.
     */
    fun fits(pool: Long, blocks: List<Block>, block: Block): Boolean {
        val freed = if (block.kind == Kind.CHAT) blocks.filter { it.placed && it.kind == Kind.CHAT }.sumOf { it.bytes } else 0L
        return used(blocks) - freed + block.bytes <= pool
    }

    fun contextBytes(tokens: Int, bytesPerToken: Long): Long = tokens.toLong() * perToken(bytesPerToken)

    private fun perToken(bytesPerToken: Long) = if (bytesPerToken > 0) bytesPerToken else ContextSizing.BYTES_PER_TOKEN

    /** 대화 기억으로 고를 수 있는 크기. 모델이 받을 수 있는 [modelMax] 를 넘지 않는다. */
    fun contextSteps(modelMax: Int): List<Int> = ContextSizing.steps.filter { it <= modelMax }.ifEmpty { listOf(minOf(ContextSizing.MIN_TOKENS, modelMax)) }

    /**
     * 대화 기억을 빼고 [others] 바이트가 풀을 차지할 때 남는 자리에 들어가는 가장 큰 크기. 가장 작은 크기도 안 들어가면 null.
     */
    fun largestContext(pool: Long, others: Long, bytesPerToken: Long, modelMax: Int): Int? =
        contextSteps(modelMax).lastOrNull { others + contextBytes(it, bytesPerToken) <= pool }

    /**
     * 대화 기억 블록을 [wanted] 로 바꾸려 할 때 실제로 쓸 크기. 풀을 넘으면 들어가는 가장 큰 크기로 줄이고,
     * 그것도 없으면 가장 작은 크기를 준다(그때 풀은 넘친 채로 보인다).
     */
    fun clampContext(pool: Long, others: Long, bytesPerToken: Long, modelMax: Int, wanted: Int): Int {
        val steps = contextSteps(modelMax)
        val fit = steps.filter { it <= wanted && others + contextBytes(it, bytesPerToken) <= pool }
        return fit.lastOrNull() ?: steps.first()
    }

    /** 드래그한 거리를 단계로 바꾼다. [fraction] 은 풀 막대 너비에 대한 비율(오른쪽이 양수)이다. */
    fun contextAfterDrag(pool: Long, start: Int, fraction: Float, bytesPerToken: Long, modelMax: Int): Int {
        val target = contextBytes(start, bytesPerToken) + (fraction * pool).toLong()
        val steps = contextSteps(modelMax)
        return steps.minByOrNull { kotlin.math.abs(contextBytes(it, bytesPerToken) - target) } ?: start
    }

    /**
     * 자동으로 잡는 풀의 크기. 지금 남은 메모리(시스템이 앱을 정리하기 시작하는 [thresholdBytes] 는 뺀다)에
     * 이미 올려 둔 AI 모델이 쥐고 있는 [heldBytes] 를 더한다. 내렸다 다시 올리면 그만큼 돌아오기 때문이다.
     */
    fun autoPool(availBytes: Long, thresholdBytes: Long, heldBytes: Long): Long = maxOf(0L, availBytes - thresholdBytes) + maxOf(0L, heldBytes)

    /**
     * 엔진이 쓸 대화 기억의 상한. 사용자가 정한 크기([userLimit], 0 이면 정하지 않음)와 죽은 뒤 걸린 임시 상한([crashCeiling], 0 이면 없음) 중 작은 쪽.
     */
    fun ceiling(userLimit: Int, crashCeiling: Int): Int = when {
        userLimit <= 0 -> crashCeiling
        crashCeiling <= 0 -> userLimit
        else -> minOf(userLimit, crashCeiling)
    }
}
