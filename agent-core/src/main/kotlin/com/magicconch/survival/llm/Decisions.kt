package com.magicconch.survival.llm

/**
 * [LlamaSession.decide]의 답. [probabilities]는 보기마다의 확률(합이 1)이다.
 *
 * [mass]는 어휘 전체에서 보기 기호들이 차지한 확률이다. 낮으면 모델이 기호가 아닌 다른 말을 하려던 것이므로 답을 버리는 쪽이 안전하다.
 * 확률은 보정된 값이 아니다. PC 실험(38문항, Gemma 4 E4B)에서 틀린 답의 평균 확신이 0.73 이었다. 문턱으로 쓸 때는 그만큼 높게 잡는다.
 */
class Decision(val probabilities: List<Double>, val mass: Double) {
    /** 가장 확률이 높은 보기의 번호. */
    val choice: Int = probabilities.indices.maxBy { probabilities[it] }

    /** 고른 보기의 확률. */
    val confidence: Double = probabilities[choice]

    /** 보기가 낮은 단계부터 차례로 놓인 물음([Decisions.scale])에서, 확률로 가중한 단계. 두 단계 사이의 값이 나올 수 있다. */
    val expected: Double = probabilities.withIndex().sumOf { (i, p) -> i * p }

    /** [Decisions.yesNo]의 "예" 확률. */
    val yes: Double get() = probabilities[0]
}

/**
 * 판단 물음을 만든다. 모델은 상황과 물음, 기호를 붙인 보기를 읽고, 답의 첫 토큰이 될 기호의 확률만 내놓는다.
 * 글을 만들지 않으므로 입력을 한 번 읽는 시간으로 끝난다.
 *
 * 프롬프트의 글과 모양은 PC 실험(.lab/decision-eval)에서 잰 것과 같다. 바꾸면 다시 재야 한다.
 */
object Decisions {
    /** 물음의 갈래. 결정 모델은 갈래마다 답을 읽는 자리가 다르다(예·아니오는 yes/no, 단계는 숫자, 고르기는 보기 기호). */
    enum class Kind { CHOICE, YES_NO, SCALE }

    /**
     * 판단 물음 하나. [messages] 와 [labels] 는 대화 모델에 물을 때 쓰는 프롬프트와 보기 기호이고,
     * [kind], [state], [question], [options] 는 같은 물음을 결정 모델([DecisionModels])의 규격으로 다시 적을 때 쓴다.
     * [YES_NO][Kind.YES_NO] 의 [options] 는 "예", "아니오" 차례다.
     */
    class Ask(
        val messages: List<LlamaSession.Message>,
        val labels: List<String>,
        val kind: Kind = Kind.CHOICE,
        val state: String = "",
        val question: String = "",
        val options: List<String> = emptyList(),
    )

    /** 기호 하나가 토큰 하나여야 하므로 보기는 여덟 개까지다. */
    const val MAX_OPTIONS = 8
    private const val LABELS = "ABCDEFGH"

    private const val SYSTEM = "당신은 생존 상황 판단기입니다. 주어진 상황을 읽고 질문에 대해 보기의 기호 한 글자만 답하세요."

    /** [options] 가운데 하나를 고르게 한다. */
    fun choice(state: String, question: String, options: List<String>): Ask = ask(Kind.CHOICE, state, question, options)

    private fun ask(kind: Kind, state: String, question: String, options: List<String>): Ask {
        require(options.size in 2..MAX_OPTIONS) { "options must be 2..$MAX_OPTIONS" }
        val lines = options.withIndex().joinToString("\n") { (i, o) -> "${LABELS[i]}. $o" }
        val user = "[상황]\n$state\n\n[질문]\n$question\n\n[보기]\n$lines\n\n기호 한 글자로만 답하세요."
        return Ask(
            listOf(LlamaSession.Message(LlamaSession.SYSTEM, SYSTEM), LlamaSession.Message(LlamaSession.USER, user)),
            options.indices.map { LABELS[it].toString() },
            kind, state, question, options,
        )
    }

    /** 예/아니오로 답하게 한다. [Decision.yes]가 "예"의 확률이다. */
    fun yesNo(state: String, question: String): Ask = ask(Kind.YES_NO, state, question, listOf("예", "아니오"))

    /** [levels]는 낮은 단계부터 차례로 적는다. [Decision.expected]가 가중한 단계다. */
    fun scale(state: String, question: String, levels: List<String>): Ask = ask(Kind.SCALE, state, question, levels)
}
