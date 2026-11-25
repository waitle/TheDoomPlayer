package com.magicconch.survival.kb

import kotlin.math.ln

/**
 * 내장 지식베이스와 자료 팩이 같은 공식으로 점수를 매긴다.
 * 한쪽만 바꾸면 두 결과를 한 목록에 섞을 수 없으므로 상수와 식을 여기 한 곳에 둔다.
 */
object Bm25 {
    const val K1 = 1.2
    const val B = 0.75

    /** 색인에 없는 단어는 df=0 이라 값이 가장 크다. 덕분에 문서에 없는 단어가 많은 질문은 관련성 판정을 통과하지 못한다. */
    fun idf(n: Int, df: Int): Double = ln(1 + (n - df + 0.5) / (df + 0.5))

    /** 질의어 하나가 청크 하나에 보태는 점수. */
    fun term(tf: Int, idf: Double, length: Int, avgLength: Double): Double =
        idf * (tf * (K1 + 1)) / (tf + K1 * (1 - B + B * length / avgLength))
}

/**
 * 청크 하나를 색인할 때 토큰화하는 글. 제목·태그를 [TITLE_WEIGHT]배 반복해 가중한다.
 * PC 의 팩 빌드와 기기 안의 재채점이 같은 글을 토큰화해야 df·길이 통계가 맞아떨어진다.
 */
object Indexing {
    const val TITLE_WEIGHT = 3

    fun text(title: String, tags: List<String>, heading: String, body: String): String = buildString {
        repeat(TITLE_WEIGHT) { append(title).append(' ').append(tags.joinToString(" ")).append(' ') }
        append(heading).append(' ').append(body)
    }

    fun termFreq(tokens: List<String>): Map<String, Int> {
        val tf = HashMap<String, Int>()
        tokens.forEach { tf[it] = (tf[it] ?: 0) + 1 }
        return tf
    }
}
