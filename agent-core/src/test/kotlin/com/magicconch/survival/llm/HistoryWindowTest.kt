package com.magicconch.survival.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryWindowTest {
    private fun turns(n: Int) = List(n) { Turn("질문 $it", "답 $it") }

    @Test fun theStartStaysPutWhileTheConversationFits() {
        val w = HistoryWindow()
        for (n in 1..8) assertEquals("턴 $n", turns(n), w.select(turns(n), maxTurns = 8, capTokens = 10_000))
    }

    @Test fun passingTheTurnLimitDropsToHalfAtOnceInsteadOfSlidingEveryTurn() {
        val w = HistoryWindow()
        w.select(turns(8), maxTurns = 8, capTokens = 10_000)
        // 아홉 번째 턴에서 절반(네 턴)으로 당기고, 다시 여덟 턴이 찰 때까지 시작점이 그대로다.
        val starts = (9..14).map { w.select(turns(it), 8, 10_000).first().user }
        assertEquals(listOf("질문 5", "질문 5", "질문 5", "질문 5", "질문 5", "질문 10"), starts)
    }

    @Test fun passingTheTokenCapDropsToHalfTheCap() {
        val one = TokenEstimate.of("질문 0") + TokenEstimate.of("답 0") + 16
        val w = HistoryWindow()
        val cap = one * 6
        assertEquals(6, w.select(turns(6), 100, cap).size)
        val after = w.select(turns(7), 100, cap)
        assertEquals("상한의 절반에 들어가는 만큼만 남긴다", 3, after.size)
        assertEquals("질문 4", after.first().user)
        assertEquals("다음 턴은 시작점이 그대로", "질문 4", w.select(turns(8), 100, cap).first().user)
    }

    @Test fun theNewestTurnSurvivesEvenWhenItAloneIsOverTheCap() {
        val w = HistoryWindow()
        val all = turns(3) + Turn("긴 질문", "가".repeat(5000))
        assertEquals(listOf(all.last()), w.select(all, 100, 50))
    }

    @Test fun aNewConversationStartsFromItsFirstTurn() {
        val w = HistoryWindow()
        w.select(turns(20), 8, 10_000)
        assertEquals(turns(2), w.select(turns(2), 8, 10_000))
        w.select(turns(20), 8, 10_000)
        w.reset()
        assertEquals(turns(3), w.select(turns(3), 8, 10_000))
    }

    @Test fun aWindowNarrowedByASmallerLimitWidensAgainWhenTheLimitGrows() {
        val w = HistoryWindow()
        assertEquals(20, w.select(turns(20), 32, 100_000).size)
        // 절전을 켜거나 작은 컨텍스트로 다시 올려 상한이 줄었다.
        assertEquals("질문 19", w.select(turns(21), 4, 100_000).first().user)
        assertEquals("상한이 그대로면 시작점도 그대로", "질문 19", w.select(turns(22), 4, 100_000).first().user)
        // 상한이 돌아오면 앞의 대화도 돌아온다.
        assertEquals("질문 0", w.select(turns(23), 32, 100_000).first().user)
        val small = w.select(turns(24), 32, 200)
        assertTrue(small.size < 24)
        assertEquals("토큰 상한이 커져도 넓힌다", 25, w.select(turns(25), 32, 100_000).size)
    }

    @Test fun aCapThatOnlyWobblesDoesNotMoveTheStart() {
        val one = TokenEstimate.of("질문 0") + TokenEstimate.of("답 0") + 16
        val w = HistoryWindow()
        val cap = one * 6
        w.select(turns(6), 100, cap)
        val start = w.select(turns(7), 100, cap).first().user
        // 배수가 조금 내려가 상한이 조금 올랐다.
        assertEquals(start, w.select(turns(8), 100, cap + 3).first().user)
        assertEquals(start, w.select(turns(9), 100, cap + cap / 5).first().user)
    }

    @Test fun theCapShrinksWhenTheModelUsesMoreTokensThanEstimated() {
        assertEquals(2867, HistoryWindow.capTokens(8192, 1.0))
        assertTrue(HistoryWindow.capTokens(8192, 1.5) < HistoryWindow.capTokens(8192, 1.0))
    }

    @Test fun historyMovesAheadOfTheInstructionsOnceItIsTheBiggerPart() {
        fun next(current: Boolean, history: Int, canDropTail: Boolean = true) = LlamaSession.historyFirst(current, canDropTail, systemTokens = 1000, historyTokens = history)
        assertFalse("첫 턴", next(false, 0))
        assertFalse("대화가 짧으면 지시의 앞부분을 다시 쓰는 쪽이 낫다", next(false, 999))
        assertTrue(next(false, 1000))
        assertTrue("한번 옮기면 이전 대화가 줄어도 그대로 둔다", next(true, 300))
        assertFalse("새 대화에서 처음으로", next(true, 0))
        assertFalse("기억의 뒷부분을 못 지우는 모델은 늘 지시가 앞", next(false, 5000, canDropTail = false))
        assertFalse(next(true, 5000, canDropTail = false))
    }

    @Test fun earlierTurnsComeBeforeThisTurnsInstructions() {
        val m = LlamaSession.messages("규칙과 자료", listOf(Turn("앞 질문", "앞 답")), "지금 질문", systemFirst = false)
        assertEquals(listOf("user", "assistant", "system", "user"), m.map { it.role })
        assertEquals(listOf("앞 질문", "앞 답", "규칙과 자료", "지금 질문"), m.map { it.content })
        // 기억의 뒷부분을 못 지우는 모델은 지시를 앞에 둔다.
        val lfm = LlamaSession.messages("규칙과 자료", listOf(Turn("앞 질문", "앞 답")), "지금 질문", systemFirst = true)
        assertEquals(listOf("system", "user", "assistant", "user"), lfm.map { it.role })
        // 이전 대화가 없는 첫 턴은 어느 배치든 같다.
        val first = LlamaSession.messages("규칙", emptyList(), "질문", systemFirst = false)
        val old =LlamaSession.messages("규칙", emptyList(), "질문", systemFirst = true)
        assertEquals(old.map { it.role to it.content }, first.map { it.role to it.content })
    }
}
