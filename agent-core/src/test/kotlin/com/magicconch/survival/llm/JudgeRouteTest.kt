package com.magicconch.survival.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JudgeRouteTest {
    @Test
    fun autoPrefersTheChatModelAndFallsBackToTheDecisionModel() {
        assertEquals(JudgeRoute.CHAT, JudgeRoute.of(JudgeRoute.AUTO, chat = true, model = true))
        assertEquals(JudgeRoute.CHAT, JudgeRoute.of(JudgeRoute.AUTO, chat = true, model = false))
        assertEquals(JudgeRoute.MODEL, JudgeRoute.of(JudgeRoute.AUTO, chat = false, model = true))
        assertEquals(JudgeRoute.NONE, JudgeRoute.of(JudgeRoute.AUTO, chat = false, model = false))
    }

    @Test
    fun theSettingOnlyMattersWhenBothCanJudge() {
        assertEquals(JudgeRoute.MODEL, JudgeRoute.of(JudgeRoute.DECISION, chat = true, model = true))
        assertEquals(JudgeRoute.BOTH, JudgeRoute.of(JudgeRoute.BLEND, chat = true, model = true))
        // 고른 쪽이 없으면 남은 쪽이 읽는다.
        assertEquals(JudgeRoute.CHAT, JudgeRoute.of(JudgeRoute.DECISION, chat = true, model = false))
        assertEquals(JudgeRoute.CHAT, JudgeRoute.of(JudgeRoute.BLEND, chat = true, model = false))
        assertEquals(JudgeRoute.MODEL, JudgeRoute.of(JudgeRoute.BLEND, chat = false, model = true))
        assertEquals(JudgeRoute.NONE, JudgeRoute.of(JudgeRoute.DECISION, chat = false, model = false))
        // 모르는 값은 자동으로 읽는다.
        assertEquals(JudgeRoute.CHAT, JudgeRoute.of(99, chat = true, model = true))
    }

    @Test
    fun routesSayWhoReads() {
        assertTrue(JudgeRoute.CHAT.usesChat)
        assertFalse(JudgeRoute.CHAT.usesModel)
        assertTrue(JudgeRoute.MODEL.usesModel)
        assertFalse(JudgeRoute.MODEL.usesChat)
        assertTrue(JudgeRoute.BOTH.usesChat && JudgeRoute.BOTH.usesModel)
        assertFalse(JudgeRoute.NONE.usesChat || JudgeRoute.NONE.usesModel)
    }

    @Test
    fun theDecisionModelIsNotLoadedWhenAutoWouldNotUseIt() {
        assertFalse(JudgeRoute.wantsModel(JudgeRoute.AUTO, chat = true))
        assertTrue(JudgeRoute.wantsModel(JudgeRoute.AUTO, chat = false))
        assertTrue(JudgeRoute.wantsModel(JudgeRoute.DECISION, chat = true))
        assertTrue(JudgeRoute.wantsModel(JudgeRoute.BLEND, chat = true))
    }

    @Test
    fun theDecisionModelAvoidsTheChatModelsDevice() {
        // 대화가 NPU 면 GPU, GPU 면 NPU, 그다음이 CPU("").
        assertEquals(listOf("GPU", ""), JudgeRoute.devices(listOf("NPU", "GPU"), "NPU"))
        assertEquals(listOf("NPU", ""), JudgeRoute.devices(listOf("NPU", "GPU"), "GPU"))
        // 대화가 CPU 면 빠른 가속 장치부터.
        assertEquals(listOf("NPU", "GPU", ""), JudgeRoute.devices(listOf("NPU", "GPU"), "CPU"))
        // 가속 장치가 대화 모델의 것 하나뿐이면 CPU.
        assertEquals(listOf(""), JudgeRoute.devices(listOf("GPU"), "gpu"))
        assertEquals(listOf(""), JudgeRoute.devices(emptyList(), "CPU"))
    }
}
