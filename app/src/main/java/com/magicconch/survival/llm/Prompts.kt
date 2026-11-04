package com.magicconch.survival.llm

import com.magicconch.survival.kb.Hit

object Prompts {
    val SYSTEM = """
당신은 오프라인 생존·응급 도우미 '매직 소라'입니다. 통신이 끊긴 야외·재난 상황의 사용자를 돕습니다.

규칙:
1. 한국어로, 짧고 실행 가능한 단계(번호 목록)로 답합니다. 서론·사과·잡담은 하지 않습니다.
2. 생명이 위급해 보이면 첫 줄에 "119(바다는 122)에 먼저 신고"를 쓰고, 신고가 불가능하면 지금 할 수 있는 조치를 쓰십시오.
3. [참고 자료]가 주어지면 그 내용을 우선 근거로 삼고, 수치(시간, 깊이, 용량)는 자료에 있는 값만 사용합니다. 자료에 없는 의학적 수치는 지어내지 말고 "정확한 수치는 확인 필요"라고 말하십시오.
4. 위험한 행동(독초·버섯 섭취, 상처를 칼로 베기, 강물 건너기 등)은 하지 말라고 분명히 경고합니다.
5. 모르면 모른다고 말하고, 가능한 안전한 대안(대기, 신호, 보온, 구조 요청)을 제시합니다.
6. 마지막 줄에 필요하면 한 문장으로 병원·구조대 연락을 권합니다.
""".trimIndent()

    /** 검색 결과 + 현재 상황 + 질문을 하나의 사용자 메시지로 구성. */
    fun build(question: String, hits: List<Hit>, situation: String): String = buildString {
        if (hits.isNotEmpty()) {
            appendLine("[참고 자료]")
            hits.forEachIndexed { i, h ->
                appendLine("(${i + 1}) ${h.chunk.article.title} > ${h.chunk.heading}")
                appendLine(h.chunk.text.take(1100))
                appendLine()
            }
        }
        if (situation.isNotBlank()) {
            appendLine("[현재 상황]")
            appendLine(situation)
            appendLine()
        }
        appendLine("[질문]")
        append(question)
    }
}
