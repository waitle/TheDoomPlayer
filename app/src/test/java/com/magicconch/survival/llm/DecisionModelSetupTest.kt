package com.magicconch.survival.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DecisionModelSetupTest {
    @Test fun theDecisionModelIsNotAChatModelChoice() {
        val d = ModelCatalog.decision
        assertFalse(ModelCatalog.all.contains(d))
        assertNull(ModelCatalog.byId(d.id))
        assertTrue(ModelCatalog.all.none { it.id == d.id || it.fileName == d.fileName || it.family == d.family })
        assertEquals(ModelSpec.Runtime.LLAMA, d.runtime)
        // 한 물음이 넘지 못하는 길이가 곧 이 모델의 컨텍스트다.
        assertEquals(DecisionSession.CONTEXT, d.maxTokens)
        assertTrue(d.url.endsWith("/${d.fileName}"))
    }

    @Test fun aCrashWhileTheDecisionModelWorkedBlamesItsDevice() {
        assertEquals(CrashRecovery.LLAMA_GPU, CrashRecovery.decisionSuspect(CrashRecovery.Death.NATIVE_CRASH, CrashRecovery.LLAMA_GPU))
        assertEquals(CrashRecovery.LLAMA_NPU, CrashRecovery.decisionSuspect(CrashRecovery.Death.LOW_MEMORY, CrashRecovery.LLAMA_NPU))
        assertEquals(CrashRecovery.LLAMA, CrashRecovery.decisionSuspect(CrashRecovery.Death.UNKNOWN, CrashRecovery.LLAMA))
    }

    @Test fun aCrashWhileLoadingBlamesTheDeviceItWasLoadingOn() {
        val loading = CrashRecovery.decisionLoading(CrashRecovery.LLAMA_NPU)
        assertTrue(loading != CrashRecovery.LLAMA_NPU)
        assertEquals(CrashRecovery.LLAMA_NPU, CrashRecovery.decisionSuspect(CrashRecovery.Death.NATIVE_CRASH, loading))
        assertEquals("", CrashRecovery.decisionSuspect(CrashRecovery.Death.NOT_A_CRASH, loading))
    }

    @Test fun aLoadTheUserHadToCloseIsRememberedButOnlyWhileLoading() {
        val loading = CrashRecovery.decisionLoading(CrashRecovery.LLAMA_GPU)
        // 올리다 멈춰 사용자가 닫았을 수 있다. 같은 장치에서 잇따르면 호출 쪽이 그 장치를 뺀다.
        assertEquals(CrashRecovery.LLAMA_GPU, CrashRecovery.decisionInterrupted(CrashRecovery.Death.NOT_A_CRASH, loading))
        // 판단하던 중에 닫은 것은 흔한 일이다(답을 기다리다 앱을 닫는다). 세지 않는다.
        assertEquals("", CrashRecovery.decisionInterrupted(CrashRecovery.Death.NOT_A_CRASH, CrashRecovery.LLAMA_GPU))
        // 충돌은 decisionSuspect 가 맡는다.
        assertEquals("", CrashRecovery.decisionInterrupted(CrashRecovery.Death.NATIVE_CRASH, loading))
        assertEquals("", CrashRecovery.decisionInterrupted(CrashRecovery.Death.NOT_A_CRASH, ""))
    }

    @Test fun runningOutOfMemoryWhileAnsweringBlamesTheResidentDecisionModelFirst() {
        assertTrue(CrashRecovery.deciderCrowded(CrashRecovery.Death.LOW_MEMORY, working = true, resident = true))
        assertFalse(CrashRecovery.deciderCrowded(CrashRecovery.Death.LOW_MEMORY, working = true, resident = false))
        assertFalse(CrashRecovery.deciderCrowded(CrashRecovery.Death.LOW_MEMORY, working = false, resident = true))
        assertFalse(CrashRecovery.deciderCrowded(CrashRecovery.Death.NATIVE_CRASH, working = true, resident = true))
        assertFalse(CrashRecovery.deciderCrowded(CrashRecovery.Death.NOT_A_CRASH, working = true, resident = true))
    }

    // ---------- 죽음을 가리는 차례: 결정 모델이 일하던 장치 → 올려 둔 결정 모델 → 대화 모델 ----------

    private fun after(
        death: CrashRecovery.Death,
        deciding: String = "",
        last: String = "",
        initializing: Boolean = false,
        answering: Int = 0,
        judging: Boolean = false,
        resident: Boolean = true,
    ) = CrashRecovery.afterDecision(death, deciding, last, initializing, answering, judging, resident)

    @Test fun aCrashWhileTheDecisionModelJudgedSparesTheChatModel() {
        // 둘 다 읽는 구성에서는 물음마다 읽던 쪽만 적는다. 결정 모델이 읽다 죽었으면 그 장치만 빼고 끝낸다.
        val r = after(CrashRecovery.Death.NATIVE_CRASH, deciding = CrashRecovery.LLAMA_GPU)
        assertEquals(listOf(CrashRecovery.LLAMA_GPU), r.broken)
        assertTrue(r.done)
        assertFalse(r.crowded)
        // 메모리 부족이어도 일하던 장치만 뺀다(모든 장치를 빼는 것은 쉬고 있던 결정 모델이 자리를 차지했을 때다).
        assertEquals(listOf(CrashRecovery.LLAMA_NPU), after(CrashRecovery.Death.LOW_MEMORY, deciding = CrashRecovery.LLAMA_NPU, judging = true).broken)
    }

    @Test fun runningOutOfMemoryWhileTheChatModelJudgedDropsTheDecisionModelNotTheJudge() {
        // 판단하는 동안에는 answering 이 아직 0 이다. 그때도 덧붙인 결정 모델부터 빼야 대화 모델의 판단기가 꺼지지 않는다.
        val r = after(CrashRecovery.Death.LOW_MEMORY, judging = true)
        assertEquals(listOf(CrashRecovery.LLAMA), r.broken)
        assertTrue(r.crowded)
        assertTrue(r.done)
        val answering = after(CrashRecovery.Death.LOW_MEMORY, answering = 8192)
        assertTrue(answering.crowded && answering.done)
    }

    @Test fun otherDeathsOfTheChatModelAreLeftToItsOwnRecovery() {
        // 충돌은 메모리 탓이 아니다. 결정 모델이 올라와 있지 않았으면 메모리 부족도 대화 모델의 몫이다.
        for (r in listOf(
            after(CrashRecovery.Death.NATIVE_CRASH, judging = true),
            after(CrashRecovery.Death.NATIVE_CRASH, answering = 8192),
            after(CrashRecovery.Death.LOW_MEMORY, answering = 8192, resident = false),
            after(CrashRecovery.Death.LOW_MEMORY, judging = true, resident = false),
        )) {
            assertTrue(r.broken.isEmpty())
            assertFalse(r.done)
            assertFalse(r.crowded)
        }
    }

    @Test fun whileTheChatModelWasLoadingItsOwnRecoveryStillRuns() {
        // 결정 모델의 장치는 빼되, 대화 모델을 올리다 죽은 것의 복구는 이어서 한다.
        val r = after(CrashRecovery.Death.NATIVE_CRASH, deciding = CrashRecovery.decisionLoading(CrashRecovery.LLAMA_GPU), initializing = true)
        assertEquals(listOf(CrashRecovery.LLAMA_GPU), r.broken)
        assertFalse(r.done)
        assertFalse(after(CrashRecovery.Death.LOW_MEMORY, initializing = true, answering = 8192).done)
    }

    @Test fun aLoadInterruptedTwiceInARowOnTheSameDeviceIsDropped() {
        val loading = CrashRecovery.decisionLoading(CrashRecovery.LLAMA_NPU)
        val first = after(CrashRecovery.Death.NOT_A_CRASH, deciding = loading)
        assertTrue(first.broken.isEmpty())
        assertEquals(CrashRecovery.LLAMA_NPU, first.interrupted)
        assertTrue(first.done)
        val second = after(CrashRecovery.Death.NOT_A_CRASH, deciding = loading, last = first.interrupted)
        assertEquals(listOf(CrashRecovery.LLAMA_NPU), second.broken)
        assertEquals("", second.interrupted)
        // 다른 장치에서 끊겼으면 새로 센다.
        val other = after(CrashRecovery.Death.NOT_A_CRASH, deciding = CrashRecovery.decisionLoading(CrashRecovery.LLAMA_GPU), last = CrashRecovery.LLAMA_NPU)
        assertTrue(other.broken.isEmpty())
        assertEquals(CrashRecovery.LLAMA_GPU, other.interrupted)
        // 결정 모델이 쉬고 있었으면 기억해 둔 것을 건드리지 않는다.
        assertEquals(CrashRecovery.LLAMA_NPU, after(CrashRecovery.Death.NATIVE_CRASH, answering = 8192, last = CrashRecovery.LLAMA_NPU).interrupted)
        // 판단하던 중에 닫은 것은 세지 않고, 앞서 센 것도 지운다(잇따른 것이 아니다).
        assertEquals("", after(CrashRecovery.Death.NOT_A_CRASH, deciding = CrashRecovery.LLAMA_NPU, last = CrashRecovery.LLAMA_NPU).interrupted)
    }

    @Test fun anOrdinaryExitBlamesNothing() {
        assertEquals("", CrashRecovery.decisionSuspect(CrashRecovery.Death.NOT_A_CRASH, CrashRecovery.LLAMA_GPU))
        assertEquals("", CrashRecovery.decisionSuspect(CrashRecovery.Death.NATIVE_CRASH, ""))
    }
}
