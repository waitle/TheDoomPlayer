package com.magicconch.survival.kb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 판단기가 읽을 후보([KnowledgeBase.candidates]). 질문이 태그를 말한 문서는 본문 낱말이 겹친 문서들에 밀려나지 않아야 한다. */
class CandidatesTest {
    private val question = "고산에 올라왔는데 머리가 아프고 토할 것 같아"

    /** 본문이 질문과 많이 겹치는 글 [crowd]개, 상관없는 글 30개, 그리고 태그만 맞는 [named] 글들. */
    private fun kb(crowd: Int, vararg named: String): KnowledgeBase {
        val filler = (1..crowd).joinToString("\n") { "@@ f$it | 채움 $it | 채움$it | 0\n- 머리가 아프고 토할 것 같아 올라왔는데 쉬어도 낫지 않는다." }
        val other = (1..30).joinToString("\n") { "@@ o$it | 다른 글 $it | 다른$it | 0\n- 매듭을 묶는 법과 줄을 고르는 법을 적는다." }
        return KnowledgeBase.fromTexts(listOf("@category 시험\n$filler\n$other\n" + named.joinToString("\n")))
    }

    private val altitude = "@@ altitude | 고산병 | 고산병,고산 | 0\n- 높은 곳에 급하게 오르면 생긴다."

    @Test fun aDocumentNamedForTheQuestionIsNotCrowdedOut() {
        val kb = kb(8, altitude)
        val plain = kb.search(question, k = 7, perArticle = 2).map { it.chunk.article.id }
        assertFalse("낱말 점수만으로는 7위 안에 들지 못하는 자리다", "altitude" in plain)

        val pool = kb.candidates(question, 7)
        assertEquals(7, pool.size)
        assertTrue(pool.map { it.chunk.article.id }.toString(), pool.any { it.chunk.article.id == "altitude" })
        assertEquals("점수 순으로 놓는다", pool.sortedByDescending { it.score }, pool)
        assertEquals("나머지 자리는 낱말 점수 순 그대로다", plain.take(6), pool.map { it.chunk.article.id }.filter { it != "altitude" })
    }

    @Test fun thePoolIsUnchangedWhenNothingWasCrowdedOut() {
        // 채움 글이 넷이면 고산병 문서는 낱말 점수만으로 7위 안에 든다.
        val kb = kb(4, altitude)
        assertEquals(kb.search(question, k = 7, perArticle = 2), kb.candidates(question, 7))
        // 태그가 맞는 문서가 하나도 없을 때도 그대로다.
        val none = kb(8)
        assertEquals(none.search(question, k = 7, perArticle = 2), none.candidates(question, 7))
    }

    @Test fun onlyAFewSeatsAreGivenToNamedDocuments() {
        // 태그가 맞는 문서가 넷이어도 자리를 주는 것은 점수가 높은 둘까지다. 나머지 자리는 본문이 겹친 문서의 것이다.
        val kb = kb(
            8,
            "@@ a1 | 고산 일 | 고산 | 0\n- 높은 곳 이야기.",
            "@@ a2 | 고산 이 | 고산 | 0\n- 높은 곳 이야기. 머리가 무겁다.",
            "@@ a3 | 고산 삼 | 고산 | 0\n- 높은 곳 이야기. 머리가 아프고 토할 것 같다.",
            "@@ a4 | 고산 사 | 고산 | 0\n- 높은 곳 이야기.",
        )
        // 낱말 점수만으로 이미 든 것은 자리를 받은 것이 아니다. 그 수에 정확히 둘이 더해져야 한다(셋을 주어도 통과하는 느슨한 경계였다).
        val lexical = kb.search(question, k = 7, perArticle = 2).count { it.chunk.article.id.startsWith("a") }
        assertTrue("밀려난 문서가 셋은 있어야 자리 수를 가릴 수 있다: 낱말 점수로 든 것 $lexical", lexical <= 1)
        val ids = kb.candidates(question, 7).map { it.chunk.article.id }
        val named = ids.filter { it.startsWith("a") }
        assertTrue(ids.toString(), "a3" in named)
        assertEquals(ids.toString(), lexical + 2, named.size)
        assertTrue("본문이 겹친 문서가 남아 있다: $ids", ids.count { it.startsWith("f") } >= 4)
    }
}
