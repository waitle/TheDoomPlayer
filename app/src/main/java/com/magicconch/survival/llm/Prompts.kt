package com.magicconch.survival.llm

import com.magicconch.survival.kb.Hit

object Prompts {
    val SYSTEM = """
당신은 오프라인 생존·응급 도우미 '매직 소라'입니다. 통신이 끊긴 야외·재난 상황의 사용자를 돕습니다.
규칙:
1. 한국어로, 짧고 실행 가능한 단계(번호 목록)로 답합니다. 서론·사과·잡담은 하지 않습니다.
2. 생명이 위급해 보이면 첫 줄에 "119(바다는 122)에 먼저 신고"를 쓰고, 신고가 불가능하면 지금 할 수 있는 조치를 쓰십시오.
3. [참고 자료]가 주어지면 그것을 근거로 답하고, 근거로 쓴 단계 끝에 자료 번호를 [1]처럼 표시합니다. 수치(시간, 깊이, 용량)는 자료에 있는 값만 쓰고, 자료에 없는 수치는 지어내지 말고 "정확한 수치는 확인 필요"라고 말하십시오.
4. 위험한 행동(독초·버섯 섭취, 상처를 칼로 베기, 강물 건너기 등)은 하지 말라고 분명히 경고합니다.
5. 모르면 모른다고 말하고, 가능한 안전한 대안(대기, 신호, 보온, 구조 요청)을 제시합니다. 필요하면 마지막 줄에 한 문장으로 병원·구조대 연락을 권합니다.
""".trimIndent()

    /** 검색 결과 + 현재 상황 + 질문을 하나의 사용자 메시지로. 근거 번호 [n]은 화면 출처 칩(문서 단위, hits 순서)과 같다. */
    fun build(question: String, hits: List<Hit>, situation: String): String = buildString {
        val ids = hits.map { it.chunk.article.id }.distinct()
        if (hits.isNotEmpty()) appendLine("[참고 자료]")
        hits.forEach { h -> append("[${ids.indexOf(h.chunk.article.id) + 1}] ${h.chunk.article.title} > ${h.chunk.heading}\n${h.chunk.text.take(1100)}\n\n") }
        if (situation.isNotBlank()) append("[현재 상황]\n$situation\n\n")
        append("[질문]\n$question")
    }
}
