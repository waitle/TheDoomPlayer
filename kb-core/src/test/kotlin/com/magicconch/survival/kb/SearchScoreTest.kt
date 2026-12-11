package com.magicconch.survival.kb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** [KnowledgeBase.search] 의 점수. 질문에 나온 낱말마다 [Bm25.term] 을 한 번씩, 질문에 나온 순서대로 더한 값이다. */
class SearchScoreTest {
    private val kb = KnowledgeBase.fromTexts(listOf(
        "@category 시험\n" +
            "@@ water | 공통 물 정수 | 물,정수 | 0\n- 물을 끓여 마신다. 흐린 물은 천으로 거른다.\n## 보관\n- 깨끗한 통에 담아 그늘에 둔다.\n" +
            "@@ fire | 공통 불 피우기 | 불,모닥불 | 0\n- 마른 나무를 모아 불을 피운다. 물을 끓일 수 있다.\n" +
            "@@ knot | 공통 매듭 | 매듭,줄 | 0\n- 줄을 묶는 법을 적는다.\n## 고르기\n- 굵은 줄은 무거운 짐에 쓴다. 물에 젖으면 무거워진다.",
    ))

    private fun searchAll(query: String) = kb.search(query, k = 100, perArticle = 100)

    @Test fun scoreAddsEachQueryTermOnceInTheOrderAsked() {
        // 모든 글의 제목에 든 낱말로 찾으면 절이 모두 나온다. 거기서 절 길이의 평균과 낱말이 든 절의 수를 따로 센다.
        val chunks = searchAll("공통").map { it.chunk }
        assertEquals(5, chunks.size)
        val avgLen = chunks.map { it.length }.average()
        fun idf(term: String) = Bm25.idf(chunks.size, chunks.count { term in it.termFreq })

        for (query in listOf("물을 끓여 마셔도 돼", "줄 매듭 줄 매듭 줄", "물 물 물 불 피우기", "없는말 물")) {
            val terms = Tokenizer.tokenize(Synonyms.expand(query)).distinct()
            val expected = chunks.associateWith { c ->
                var s = 0.0
                for (t in terms) {
                    val tf = c.termFreq[t] ?: continue
                    s += Bm25.term(tf, idf(t), c.length, avgLen)
                }
                s
            }.filterValues { it > 0 }
            val hits = searchAll(query)
            assertTrue(query, hits.isNotEmpty())
            assertEquals(query, expected.size, hits.size)
            // 더하는 순서까지 같아야 마지막 자리까지 같은 값이 나온다.
            for (h in hits) assertEquals(query, expected.getValue(h.chunk), h.score, 0.0)
            assertEquals(query, hits.sortedByDescending { it.score }, hits)
        }
    }

    @Test fun repeatingAWordInTheQuestionDoesNotCountItTwice() {
        val once = searchAll("물 정수")
        assertTrue(once.isNotEmpty())
        assertEquals(once, searchAll("물 정수 물 정수 물"))
    }
}
