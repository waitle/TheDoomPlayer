package com.magicconch.survival.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 한 턴에 쓰는 판단 횟수 묶기와, 늘 같은 지시를 대화 맨 앞에 두는 메시지 배치. */
class TurnJudgeTest {
    private fun ask(state: String) = Decisions.choice(state, "무엇을 할까?", listOf("기다린다", "이동한다"))

    @Test fun spendsNoMoreThanItsBudgetAndNeverRepeatsAQuestion() {
        var asked = 0
        val j = TurnJudge(Judge { asked++; Decision(listOf(0.7, 0.3), 0.9) }, maxCalls = 2)
        val first = j.decide("자료", ask("물 500ml"))
        // 컨텍스트가 넘쳐 턴을 다시 조립하면 같은 물음이 또 온다. 다시 계산하지 않는다.
        assertSame(first, j.decide("자료", ask("물 500ml")))
        assertEquals(1, asked)
        assertEquals(1, j.left)
        j.decide("되묻기", ask("일몰 30분 전"))
        assertEquals(0, j.left)
        assertNull("몫을 다 쓰면 부르는 쪽이 규칙으로 정한다", j.decide("자료", ask("배터리 5%")))
        assertEquals(2, asked)
        assertEquals(listOf("자료", "되묻기"), j.trace.map { it.name })
    }

    @Test fun afterCloseOnlyRememberedAnswersComeBack() {
        val j = TurnJudge(Judge { Decision(listOf(0.7, 0.3), 0.9) }, maxCalls = 3)
        val first = j.decide("자료", ask("물 500ml"))
        j.close()
        assertEquals(0, j.left)
        assertSame(first, j.decide("자료", ask("물 500ml")))
        assertNull(j.decide("자료", ask("일몰 30분 전")))
    }

    @Test fun aCallCanBeHeldBackForALaterQuestion() {
        var asked = 0
        val j = TurnJudge(Judge { asked++; Decision(listOf(0.7, 0.3), 0.9) }, maxCalls = 2)
        val first = j.decide("자료", ask("물 500ml"), reserve = 1)
        assertEquals("두 번 남았으면 한 번을 남기고도 물을 수 있다", 1, asked)
        assertNull("남은 한 번은 남겨 두기로 한 몫이다", j.decide("확인", ask("일몰 30분 전"), reserve = 1))
        assertEquals(1, asked)
        assertSame("이미 계산한 물음은 남은 횟수와 상관없이 답한다", first, j.decide("자료", ask("물 500ml"), reserve = 1))
        j.decide("사정", ask("배터리 5%"))
        assertEquals("남겨 둔 몫은 뒤의 물음이 쓴다", 2, asked)
        j.close()
        assertSame(first, j.decide("자료", ask("물 500ml"), reserve = 1))
    }

    @Test fun aJudgeThatCannotAnswerLeavesTheRuleInCharge() {
        assertNull(TurnJudge.NONE.decide(ask("물 500ml")))
        assertEquals(0, TurnJudge.NONE.left)
        val silent = TurnJudge(Judge.NONE, maxCalls = 2)
        assertNull(silent.decide("자료", ask("물 500ml")))
        assertTrue(silent.trace.isEmpty())
    }

    @Test fun fasterDevicesGetMoreJudgments() {
        assertEquals(4, TurnJudge.callsFor("npu", powerSaver = false))
        assertEquals(3, TurnJudge.callsFor("GPU", powerSaver = false))
        // 가장 느린 장치에서도 자료를 고르고 그 자료가 맞는지까지는 묻는다.
        assertEquals(2, TurnJudge.callsFor("cpu", powerSaver = false))
        assertEquals(2, TurnJudge.callsFor("", powerSaver = false))
        assertEquals("절전 중에는 쓰지 않는다", 0, TurnJudge.callsFor("npu", powerSaver = true))
    }

    @Test fun aModelThatFailedTheJudgingTestIsNotAsked() {
        assertTrue(TurnJudge.qualified("gemma-4-e4b"))
        assertFalse(TurnJudge.qualified("lfm3-1.7b"))
        assertFalse("파일 이름으로 물어도 같다", TurnJudge.qualified("LFM3-1.7B-Q4_K_M.gguf"))
        assertTrue("재어 보지 않은 모델은 막지 않는다", TurnJudge.qualified("some-new-model"))
        assertEquals(0, TurnJudge.callsFor("npu", powerSaver = false, qualified = false))
        assertEquals(4, TurnJudge.callsFor("npu", powerSaver = false, qualified = true))
    }

    @Test fun onlyAConfidentOnTopicDecisionIsTrusted() {
        assertTrue(TurnJudge.sure(Decision(listOf(0.85, 0.15), 0.9)))
        assertFalse(TurnJudge.sure(Decision(listOf(0.7, 0.3), 0.9)))
        assertFalse("기호가 아닌 말을 하려던 답은 버린다", TurnJudge.sure(Decision(listOf(0.95, 0.05), 0.2)))
        assertFalse(TurnJudge.sure(null))
    }

    @Test fun theStableRulesLeadAndTheTurnRulesSitRightBeforeTheQuestion() {
        val history = listOf(Turn("길을 잃었어", "그 자리에 머무르세요."))
        val split = LlamaSession.split("인물과 원칙", "[이번 답]\n- 규칙", history, "해가 지고 있어")
        assertEquals(
            listOf("system:인물과 원칙", "user:길을 잃었어", "assistant:그 자리에 머무르세요.", "system:[이번 답]\n- 규칙", "user:해가 지고 있어"),
            split.map { "${it.role}:${it.content}" },
        )
        // 그 턴에 정한 것이 없으면(일상 대화) 지시는 맨 앞 하나뿐이다.
        assertEquals(listOf("system", "user"), LlamaSession.split("일상 규칙", " ", emptyList(), "안녕").map { it.role })
    }
}
