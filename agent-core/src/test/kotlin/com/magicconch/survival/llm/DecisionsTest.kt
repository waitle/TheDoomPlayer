package com.magicconch.survival.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DecisionsTest {
    @Test
    fun choiceLabelsEachOptionWithOneLetter() {
        val ask = Decisions.choice("물 500ml", "무엇을 할까?", listOf("기다린다", "이동한다", "신호를 보낸다"))
        assertEquals(listOf("A", "B", "C"), ask.labels)
        assertEquals(listOf(LlamaSession.SYSTEM, LlamaSession.USER), ask.messages.map { it.role })
        val user = ask.messages.last().content
        assertTrue(user.contains("[상황]\n물 500ml"))
        assertTrue(user.contains("A. 기다린다\nB. 이동한다\nC. 신호를 보낸다"))
    }

    @Test
    fun yesNoPutsYesFirst() {
        val ask = Decisions.yesNo("일몰 30분 전", "하산해도 되는가?")
        assertEquals(listOf("A", "B"), ask.labels)
        assertTrue(ask.messages.last().content.contains("A. 예\nB. 아니오"))
        assertEquals(0.8, Decision(listOf(0.8, 0.2), 1.0).yes, 1e-9)
    }

    @Test
    fun rejectsTooFewOrTooManyOptions() {
        assertThrows(IllegalArgumentException::class.java) { Decisions.choice("s", "q", listOf("하나")) }
        assertThrows(IllegalArgumentException::class.java) { Decisions.choice("s", "q", List(Decisions.MAX_OPTIONS + 1) { "보기 $it" }) }
    }

    @Test
    fun decisionPicksTheMostLikelyAndWeighsLevels() {
        val d = Decision(listOf(0.1, 0.2, 0.6, 0.1), 0.99)
        assertEquals(2, d.choice)
        assertEquals(0.6, d.confidence, 1e-9)
        assertEquals(0.2 + 1.2 + 0.3, d.expected, 1e-9)
    }
}
