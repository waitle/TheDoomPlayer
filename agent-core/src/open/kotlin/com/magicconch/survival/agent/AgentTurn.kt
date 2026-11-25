package com.magicconch.survival.agent

import com.magicconch.survival.kb.Continuity
import com.magicconch.survival.llm.PromptPlanner

/*
 * 공개 저장소용 기본 구현. 배포판은 비공개 소스(src/private)의 같은 이름 객체로 빌드한다.
 * 짧은 일반 규칙과 검색된 참고 자료만으로 답하게 한다. 공개 API(이름·시그니처)는 비공개 구현과 같아야 한다.
 */

/** 질문이 건드리는 앱 데이터의 종류. 기본 구현은 고르지 않는다. */
object Topics {
    fun detect(question: String): Set<Topic> = emptySet()

    fun asksAppData(topics: Set<Topic>): Boolean = false
}

object AgentTurn {
    private const val SYSTEM = """당신은 야외와 재난 상황에서 사람을 돕는 생존 도우미입니다.
1. 한국어로 짧고 차분하게, 방금 받은 질문에 바로 답합니다.
2. [참고 자료]가 있으면 그 내용을 근거로 답하고, 자료에 없는 수치나 약 용량은 지어내지 않습니다.
3. 생명이 위급해 보이면 먼저 119(바다는 122)에 신고하라고 안내합니다.
4. 모르면 모른다고 말합니다."""

    /** 이번 말이 앞 대화와 어떻게 이어지는지. 기본 구현은 읽지 않는다(검색기가 낱말만으로 정한다). */
    fun link(question: String, said: List<String> = emptyList(), answers: List<String> = emptyList()): Continuity = Continuity.NONE

    fun build(i: AgentInput): AgentOutput {
        val everyday = i.hits.isEmpty() && !i.emergency && !i.hasImage
        val system = buildString {
            append(SYSTEM)
            if (i.concise) append("\n5. 가장 중요한 행동부터 짧게 끝냅니다.")
            if (i.langCode != "ko") append("\n\nAnswer in ${i.langName} instead of Korean. Translate any Korean reference material.")
        }
        val plan = PromptPlanner.plan(
            PromptPlanner.Request(
                contextTokens = i.contextTokens,
                maxOutputTokens = i.maxOutputTokens,
                thinking = i.thinking,
                system = system,
                question = i.question,
                hits = i.hits,
                situation = "",
                emergency = i.emergency,
                diaryExplicit = i.diaryExplicit,
                diary = i.diary,
                history = i.history,
                hasImage = i.hasImage,
                freeScale = i.freeScale,
                tokenFactor = i.tokenFactor,
            ),
        )
        val temperature = if (everyday) 0.7 else 0.3
        return if (i.contextInSystem && plan.context.isNotEmpty()) {
            AgentOutput(system + "\n\n" + plan.context, plan.question, plan, everyday, temperature)
        } else {
            AgentOutput(system, plan.prompt, plan, everyday, temperature)
        }
    }
}
