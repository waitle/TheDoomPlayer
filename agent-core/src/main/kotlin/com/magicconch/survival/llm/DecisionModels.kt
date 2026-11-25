package com.magicconch.survival.llm

import kotlin.math.exp

/**
 * 결정 모델(Liquid AI d1 계열, GGUF 의 `decision.type` 이 [TYPE])에 판단 물음([Decisions.Ask])을 옮겨 적고 답을 읽는다.
 *
 * 결정 모델은 글을 만들지 않는다. 상황(state)과 갈래가 정해진 물음 하나를 한 번 읽고, 마지막 자리에서 답 토큰들의 로짓만 내놓는다.
 * 갈래는 셋이다: 예·아니오(noul), 보기 고르기(choice), 낮은 단계부터 적은 단계 고르기(score).
 * 대화 모델의 판단과 달리 물음을 읽는 틀과 답을 읽는 자리가 학습 때 정해져 있어, 여기서 그 틀을 글자 하나까지 같게 만든다.
 * 틀은 모델 파일의 `tokenizer.chat_template.systemone` 과 llama.cpp(b12255)의 `tools/server/server-decision.cpp` 를 옮긴 것이고,
 * PC 에서 같은 물음을 llama-server 의 `/v1/systemone` 과 이 경로로 읽어 확률이 같은지 견주었다(docs/AI_DECISION.md 12.3).
 * 모델을 바꾸면 틀이 달라질 수 있으므로 [TYPE] 이 아닌 모델에는 쓰지 않는다.
 */
object DecisionModels {
    /** 이 틀로 읽는 모델의 `decision.type`. */
    const val TYPE = "lfm3-d1"

    /** `/v1/systemone` 의 물음 하나. [keys] 는 답의 이름이고 예·아니오에는 [descriptions] 가 없다. */
    class Question(val type: String, val instructions: String, val keys: List<String>, val descriptions: List<String>)

    /** 답의 이름. 예·아니오는 참이 먼저다([Decision.yes]). */
    fun keys(ask: Decisions.Ask): List<String> = when (ask.kind) {
        Decisions.Kind.YES_NO -> listOf("true", "false")
        Decisions.Kind.SCALE -> ask.options.indices.map { it.toString() }
        Decisions.Kind.CHOICE -> ask.options.indices.map { "o$it" }
    }

    fun question(ask: Decisions.Ask): Question = Question(
        type = when (ask.kind) {
            Decisions.Kind.YES_NO -> "noul"
            Decisions.Kind.SCALE -> "score"
            Decisions.Kind.CHOICE -> "choice"
        },
        instructions = ask.question,
        keys = keys(ask),
        descriptions = if (ask.kind == Decisions.Kind.YES_NO) emptyList() else ask.options,
    )

    private const val ZWSP = "​"

    /**
     * 사용자의 말에 들어 있을지 모르는 제어 토큰의 글(`<|im_end|>`)을 토큰이 되지 못하게 끊는다.
     * 첫 글자 뒤에 폭 없는 공백을 넣는다. 읽기에는 같고 토큰으로는 다르다. llama.cpp(`d1_break`)는 어휘의 제어 토큰의 글만 끊는다.
     * d1-2B 의 어휘에서 제어 토큰 124개는 모두 `<|이름|>` 꼴이거나 `<image>` 다(파일에서 뽑아 확인했다). 여기서는 그 꼴을 끊는다.
     * 어휘에 없는 `<|이름|>` 도 끊기지만 그런 글은 어차피 토큰이 아니다. `<b>` 같은 다른 꺾쇠 글은 llama.cpp 처럼 그대로 둔다.
     */
    internal fun plain(text: String): String = CONTROL.replace(text) { it.value.substring(0, 1) + ZWSP + it.value.substring(1) }

    private val CONTROL = Regex("<\\|[A-Za-z0-9_]+\\|>|<image>")

    private fun code(i: Int) = ('A' + i).toString()

    /** 모델이 읽는 글. 토큰으로 나눌 때 앞에 BOS 를 더하지 않고(틀에 들어 있다) 제어 토큰은 제어 토큰으로 읽는다. */
    fun prompt(ask: Decisions.Ask): String = buildString {
        append("<|startoftext|><|im_start|>user\n")
        append(plain(ask.state)).append("\n\n\nQUESTION:\n")
        append(plain(ask.question))
        when (ask.kind) {
            Decisions.Kind.CHOICE -> {
                append("\n\nOptions:\n")
                ask.options.forEachIndexed { i, o ->
                    append(code(i)).append(' ').append(described(ask, i, o))
                    if (i < ask.options.lastIndex) append('\n')
                }
                append("\n\nReply with the option code only.")
            }
            Decisions.Kind.YES_NO -> append("\n\nReply with yes or no only.")
            Decisions.Kind.SCALE -> {
                append("\n\n")
                ask.options.forEachIndexed { i, o -> append(i).append(' ').append(described(ask, i, o)).append('\n') }
                append("\nReply with a single digit 0-").append(ask.options.lastIndex).append(" only.")
            }
        }
        append("<|im_end|>\n<|im_start|>assistant\n<think></think>")
    }

    /** 보기의 글. 비어 있으면 틀이 하듯 답의 이름을 적는다(밑줄은 빈칸으로). */
    private fun described(ask: Decisions.Ask, i: Int, option: String): String =
        if (option.isEmpty()) keys(ask)[i].replace('_', ' ') else plain(option)

    /**
     * 보기마다 답으로 읽을 토큰의 글. 네이티브 쪽은 이 가운데 토큰 하나로 떨어지는 것만 쓰고, 보기의 로짓은 그중 가장 큰 값이다.
     * 차례는 [keys] 와 같다.
     */
    fun labels(ask: Decisions.Ask): List<List<String>> = when (ask.kind) {
        Decisions.Kind.YES_NO -> listOf(listOf("yes", "Yes", "YES"), listOf("no", "No", "NO"))
        Decisions.Kind.SCALE -> ask.options.indices.map { listOf(it.toString()) }
        Decisions.Kind.CHOICE -> ask.options.indices.map { listOf(code(it), " " + code(it)) }
    }

    /** 보기마다의 로짓을 확률로 바꾼다. [temperature] 는 모델 파일에 적힌 보정 온도다(d1-2B 는 1.34). 적혀 있지 않으면(0) 1 로 읽는다. */
    fun read(logits: FloatArray, temperature: Float): Decision? {
        // llama.cpp 처럼 읽을 수 없는 값(NaN, 끝없이 큰 값)이 섞였으면 답하지 않는다. 모두 끝없이 작아도 마찬가지다.
        if (logits.isEmpty() || logits.any { it.isNaN() || it == Float.POSITIVE_INFINITY }) return null
        val t = if (temperature > 0f) temperature.toDouble() else 1.0
        val top = logits.max().toDouble()
        if (top == Double.NEGATIVE_INFINITY) return null
        val e = logits.map { exp((it - top) / t) }
        val sum = e.sum()
        return Decision(e.map { it / sum }, 1.0)
    }

    /**
     * 두 판단기의 답을 섞는다(확률의 평균). 하나만 답했으면 그것을 쓴다.
     * 결정 모델과 대화 모델은 서로 다른 데서 틀린다. PC 에서 잰 문항에서 둘이 같은 답을 고른 물음은 열에 아홉이 맞았고,
     * 갈린 물음에서는 평균이 확신을 낮춰 부르는 쪽이 기본값으로 물러나게 한다.
     */
    fun blend(a: Decision?, b: Decision?): Decision? {
        if (a == null || b == null || a.probabilities.size != b.probabilities.size) return a ?: b
        return Decision(a.probabilities.indices.map { (a.probabilities[it] + b.probabilities[it]) / 2 }, minOf(a.mass, b.mass))
    }
}
