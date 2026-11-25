package com.magicconch.survival.llm

import com.magicconch.survival.kb.Article
import com.magicconch.survival.kb.Chunk
import com.magicconch.survival.kb.Hit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextBudgetTest {
    private val gib = 1024L * 1024L * 1024L
    private val threshold = 216L * 1024L * 1024L

    // ---------- 모델 목록 ----------

    @Test fun nemotronAndSparkAreGoneAndGemmaIsTheHighTier() {
        assertEquals(listOf("lfm3-1.7b-gguf", "lfm3-1.7b", "gemma-4-e4b-gguf", "gemma-4-e4b"), ModelCatalog.all.map { it.id })
        assertEquals(ModelSpec.Tier.HIGH, ModelCatalog.gemma.tier)
        assertEquals(ModelCatalog.gemmaGguf, ModelCatalog.recommended(11.0))
        assertEquals(ModelCatalog.lowGguf, ModelCatalog.recommended(7.5))
        assertEquals(ModelCatalog.lowGguf, ModelCatalog.recommended(3.5))
    }

    // ---------- 백엔드: llama.cpp 우선, LiteRT 호환 ----------

    @Test fun newInstallsAreSteeredToLlamaFiles() {
        assertEquals(ModelSpec.Runtime.LLAMA, ModelCatalog.recommended(11.0).runtime)
        assertEquals(ModelSpec.Runtime.LLAMA, ModelCatalog.recommended(4.0).runtime)
    }

    /** 이전 버전에서 받은 파일과 저장된 선택이 그대로 살아 있어야 한다. */
    @Test fun oldLiteRtInstallsKeepTheirIdsFilesAndRuntime() {
        assertEquals("gemma-4-E4B-it.litertlm", ModelCatalog.byId("gemma-4-e4b")!!.fileName)
        assertEquals("LFM3-1.7B_mixed_int4_ekv4096.litertlm", ModelCatalog.byId("lfm3-1.7b")!!.fileName)
        assertTrue(ModelCatalog.gemma.legacyKeys)
        assertEquals(ModelSpec.Runtime.LITERT, ModelCatalog.gemma.runtime)
        assertEquals(ModelSpec.Runtime.LITERT, ModelCatalog.low.runtime)
    }

    @Test fun everyLlamaFileHasALiteRtFallbackOfTheSameModel() {
        assertEquals(ModelCatalog.low, ModelCatalog.compat(ModelCatalog.lowGguf))
        assertEquals(ModelCatalog.gemma, ModelCatalog.compat(ModelCatalog.gemmaGguf))
        assertEquals("LiteRT 파일은 더 넘어갈 곳이 없다", null, ModelCatalog.compat(ModelCatalog.gemma))
        assertEquals(ModelCatalog.all.size, ModelCatalog.all.map { it.fileName }.distinct().size)
        ModelCatalog.all.filter { it.runtime == ModelSpec.Runtime.LLAMA }.forEach { assertTrue(it.fileName, it.fileName.endsWith(".gguf")) }
    }

    @Test fun amongInstalledModelsTheHigherTierThenLlamaWins() {
        assertEquals(ModelCatalog.gemmaGguf, ModelCatalog.best(ModelCatalog.all))
        assertEquals(ModelCatalog.gemma, ModelCatalog.best(listOf(ModelCatalog.lowGguf, ModelCatalog.low, ModelCatalog.gemma)))
        assertEquals(ModelCatalog.lowGguf, ModelCatalog.best(listOf(ModelCatalog.low, ModelCatalog.lowGguf)))
        assertEquals(null, ModelCatalog.best(emptyList()))
    }

    @Test fun aCrashingAcceleratorIsDroppedAtOnceAndLlamaItselfIsKept() {
        val native = CrashRecovery.Death.NATIVE_CRASH
        for (accel in listOf(CrashRecovery.LLAMA_NPU, CrashRecovery.LLAMA_GPU)) {
            assertEquals("컨텍스트를 줄이지 않고 바로 다음 장치로", CrashRecovery.Action(disableAccel = accel), CrashRecovery.afterInit(native, 8192, accel))
            assertEquals("라이브러리를 올리다 죽은 경우", CrashRecovery.Action(disableAccel = accel), CrashRecovery.afterInit(native, 0, accel))
            assertEquals("Android 10 은 이유를 모른다", CrashRecovery.Action(disableAccel = accel), CrashRecovery.afterInit(CrashRecovery.Death.UNKNOWN, 4096, accel))
            assertEquals("메모리 부족이면 그 장치의 크기만 절반으로, CPU 의 상한은 그대로", CrashRecovery.Action(accelCeiling = 12288), CrashRecovery.afterInit(CrashRecovery.Death.LOW_MEMORY, 32000, accel))
            assertEquals("가장 작은 크기에서도 메모리가 모자라면 넘긴다", CrashRecovery.Action(disableAccel = accel), CrashRecovery.afterInit(CrashRecovery.Death.LOW_MEMORY, 4096, accel))
            assertEquals("크기를 적지 않는 모델이 메모리 부족으로 죽어도 되풀이하지 않는다", CrashRecovery.Action(disableAccel = accel), CrashRecovery.afterInit(CrashRecovery.Death.LOW_MEMORY, 0, accel))
            assertEquals(CrashRecovery.Action(), CrashRecovery.afterInit(CrashRecovery.Death.NOT_A_CRASH, 8192, accel))
            assertTrue(CrashRecovery.accelBrokenAfterAnswering(native, 32000, accel))
            assertTrue(CrashRecovery.accelBrokenAfterAnswering(CrashRecovery.Death.LOW_MEMORY, 4096, accel))
            assertTrue(CrashRecovery.accelBrokenAfterAnswering(CrashRecovery.Death.UNKNOWN, 32000, accel))
            assertFalse(CrashRecovery.accelBrokenAfterAnswering(CrashRecovery.Death.NOT_A_CRASH, 32000, accel))
            assertFalse("큰 컨텍스트에서 메모리 부족이면 장치를 끄지 않고 한 단계 내린다", CrashRecovery.accelBrokenAfterAnswering(CrashRecovery.Death.LOW_MEMORY, 32000, accel))
            assertEquals(12288, CrashRecovery.accelCeilingAfterAnswering(CrashRecovery.Death.LOW_MEMORY, 32000, accel))
            // 가장 큰 크기에서 시작해 답할 때마다 메모리 부족으로 죽어도 네 번째에는 장치를 끈다(32000 → 12288 → 6144 → 4096).
            var tokens = 32000
            var deaths = 0
            while (true) {
                deaths++
                if (CrashRecovery.accelBrokenAfterAnswering(CrashRecovery.Death.LOW_MEMORY, tokens, accel)) break
                tokens = CrashRecovery.accelCeilingAfterAnswering(CrashRecovery.Death.LOW_MEMORY, tokens, accel)
            }
            assertEquals(4, deaths)
            assertEquals(0, CrashRecovery.accelCeilingAfterAnswering(native, 32000, accel))
            assertEquals(0, CrashRecovery.accelCeilingAfterAnswering(CrashRecovery.Death.LOW_MEMORY, 4096, accel))
            assertEquals("답하다 죽어도 CPU 의 상한은 그대로", 0, CrashRecovery.afterAnswering(native, 8192, accel))
            assertEquals("멈춰서 사용자가 닫은 경우를 기억한다", accel, CrashRecovery.interruptedAccel(CrashRecovery.Death.NOT_A_CRASH, accel))
            assertEquals("", CrashRecovery.interruptedAccel(native, accel))
            assertFalse("가속 장치의 충돌로 llama.cpp 전체를 끄지 않는다", CrashRecovery.llamaBrokenAfterAnswering(native, 4096, accel))
        }
        assertFalse(CrashRecovery.accelBrokenAfterAnswering(native, 8192, CrashRecovery.LLAMA))
        assertEquals(0, CrashRecovery.accelCeilingAfterAnswering(CrashRecovery.Death.LOW_MEMORY, 8192, CrashRecovery.LLAMA))
        assertEquals("", CrashRecovery.interruptedAccel(CrashRecovery.Death.NOT_A_CRASH, CrashRecovery.LLAMA))
        assertEquals(6144, CrashRecovery.afterAnswering(native, 8192, CrashRecovery.LLAMA))
        assertEquals(listOf(CrashRecovery.LLAMA_NPU, CrashRecovery.LLAMA_GPU), LlamaRuntime.Accel.entries.map { it.backend })
    }

    @Test fun aCrashWithTheDraftModelAttachedTurnsTheDraftOffFirst() {
        for (backend in listOf(CrashRecovery.LLAMA, CrashRecovery.LLAMA_NPU, CrashRecovery.LLAMA_GPU)) {
            assertTrue(CrashRecovery.draftSuspect(CrashRecovery.Death.NATIVE_CRASH, backend, draft = true))
            assertFalse("초안을 끈 뒤의 충돌은 원래 규칙으로", CrashRecovery.draftSuspect(CrashRecovery.Death.NATIVE_CRASH, backend, draft = false))
            assertFalse("메모리 부족은 초안 탓이 아니다", CrashRecovery.draftSuspect(CrashRecovery.Death.LOW_MEMORY, backend, draft = true))
            assertFalse(CrashRecovery.draftSuspect(CrashRecovery.Death.NOT_A_CRASH, backend, draft = true))
        }
        assertFalse("LiteRT 의 MTP 는 따로 다룬다", CrashRecovery.draftSuspect(CrashRecovery.Death.NATIVE_CRASH, "gpu+mtp", draft = true))
    }

    @Test fun dyingWhileTheJudgeRunsTurnsTheJudgeOffButClosingTheAppDoesNot() {
        for (death in listOf(CrashRecovery.Death.NATIVE_CRASH, CrashRecovery.Death.LOW_MEMORY, CrashRecovery.Death.UNKNOWN)) {
            assertTrue(CrashRecovery.judgeSuspect(death, judging = true))
            assertFalse("판단 중이 아니었으면 원래 규칙으로", CrashRecovery.judgeSuspect(death, judging = false))
        }
        assertFalse("사용자가 닫은 것은 판단기 탓이 아니다", CrashRecovery.judgeSuspect(CrashRecovery.Death.NOT_A_CRASH, judging = true))
    }

    @Test fun llamaIsOnlyGivenUpAfterANativeCrashAtTheSmallestContext() {
        val native = CrashRecovery.Death.NATIVE_CRASH
        assertEquals(CrashRecovery.Action(ceiling = 4096), CrashRecovery.afterInit(native, 8192, CrashRecovery.LLAMA))
        assertEquals(CrashRecovery.Action(disableLlama = true), CrashRecovery.afterInit(native, 4096, CrashRecovery.LLAMA))
        assertEquals(CrashRecovery.Action(disableLlama = true), CrashRecovery.afterInit(native, 0, CrashRecovery.LLAMA))
        assertEquals(CrashRecovery.Action(), CrashRecovery.afterInit(CrashRecovery.Death.LOW_MEMORY, 4096, CrashRecovery.LLAMA))
        assertEquals(CrashRecovery.Action(), CrashRecovery.afterInit(CrashRecovery.Death.NOT_A_CRASH, 4096, CrashRecovery.LLAMA))
    }

    @Test fun llamaIsGivenUpWhenItCrashesWhileAnsweringAtTheSmallestContext() {
        val native = CrashRecovery.Death.NATIVE_CRASH
        assertTrue(CrashRecovery.llamaBrokenAfterAnswering(native, 4096, CrashRecovery.LLAMA))
        assertFalse("더 낮출 컨텍스트가 남았다", CrashRecovery.llamaBrokenAfterAnswering(native, 8192, CrashRecovery.LLAMA))
        assertFalse("답하던 중이 아니다", CrashRecovery.llamaBrokenAfterAnswering(native, 0, CrashRecovery.LLAMA))
        assertFalse(CrashRecovery.llamaBrokenAfterAnswering(CrashRecovery.Death.LOW_MEMORY, 4096, CrashRecovery.LLAMA))
        assertFalse("LiteRT 로 돌던 중이다", CrashRecovery.llamaBrokenAfterAnswering(native, 4096, "cpu"))
    }

    @Test fun anAcceleratorSizesItsContextFromWhatIsLeftAfterTheModelIsOnIt() {
        val reserve = 1536L * 1024 * 1024
        val tight = 320L * 1024 * 1024
        val perToken = 131_072L
        fun accel(avail: Long, max: Int = 32000, ceiling: Int = 0, per: Long = perToken) = ContextSizing.chooseAccel(avail, threshold, max, ceiling, per)
        assertEquals("메모리가 넉넉하면 장치의 상한까지", 32000, accel(threshold + reserve + 32000 * perToken))
        assertEquals("한 토큰이 모자라면 한 단계 아래", 24576, accel(threshold + reserve + 32000 * perToken - 1))
        assertEquals("장치의 상한을 넘지 않는다", 16384, accel(64 * gib, max = 16384))
        assertEquals("죽었던 크기 아래로", 12288, accel(64 * gib, ceiling = 12288))
        assertEquals("KV 캐시가 작은 모델은 같은 메모리로 더 크게", 32000, accel(threshold + reserve + 32000 * 40_000L, per = 40_000L))
        assertEquals(6144, accel(threshold + reserve + 6144 * perToken))
        assertEquals("넉넉히 남기지 못해도 가장 작은 크기로는 올린다", 4096, accel(threshold + reserve + 4096 * perToken - 1))
        assertEquals("그때는 더 큰 크기가 들어가도 가장 작은 크기만", 4096, accel(threshold + tight + 8192 * perToken))
        assertEquals(4096, accel(threshold + tight + 4096 * perToken))
        assertEquals("가장 작은 크기도 안 들어가면 이 장치를 건너뛴다", 0, accel(threshold + tight + 4096 * perToken - 1))
        assertEquals("모델이 가장 작은 크기보다 짧으면 건너뛴다", 0, accel(64 * gib, max = 2048))
        assertEquals("크기를 못 읽었으면 보수적인 어림값으로", 4096, accel(threshold + tight + 4096 * 120L * 1024, per = 0))
        assertEquals(listOf(32000, 16384), LlamaRuntime.Accel.entries.map { it.maxTokens })
        val margin = 256L * 1024 * 1024
        assertTrue("만든 뒤에도 여유가 남아야 그 크기를 쓴다", ContextSizing.accelFits(threshold + margin, threshold, 4096))
        assertFalse(ContextSizing.accelFits(threshold + margin - 1, threshold, 4096))
        assertFalse("가장 작은 크기가 아니면 넉넉히 남아야 한다", ContextSizing.accelFits(threshold + gib - 1, threshold, 6144))
        assertTrue(ContextSizing.accelFits(threshold + gib, threshold, 6144))
    }

    @Test fun aBiggerModelFileLeavesLessRoomForContext() {
        val avail = 11 * gib / 2
        val small = ContextSizing.choose(avail, threshold, 32000, 0, cpu = true, modelBytes = 1_100_000_000L)
        val big = ContextSizing.choose(avail, threshold, 32000, 0, cpu = true, modelBytes = 5_200_000_000L)
        assertEquals(8192, small)
        assertEquals(4096, big)
    }

    @Test fun performanceCoresLeaveOutTheLittleCluster() {
        assertEquals("S10+: 4 + 2 + 2", 4, LlamaRuntime.performanceCores(listOf(1950, 1950, 1950, 1950, 2310, 2310, 2730, 2730)))
        assertEquals("4 + 3 + 1", 4, LlamaRuntime.performanceCores(listOf(1800, 1800, 1800, 1800, 2400, 2400, 2400, 2800)))
        assertEquals("모두 같은 코어면 절반만", 4, LlamaRuntime.performanceCores(List(8) { 2000L }))
        assertEquals("큰 코어가 많아도 여섯까지", 6, LlamaRuntime.performanceCores(listOf(3500, 3500, 3500, 3500, 3500, 3500, 4300, 4300)))
        assertEquals("S25 Ultra: 작은 코어가 없다", 6, LlamaRuntime.performanceCores(listOf(3532800, 3532800, 3532800, 3532800, 3532800, 3532800, 4473600, 4473600)))
        assertEquals("읽지 못하면 둘", 2, LlamaRuntime.performanceCores(emptyList()))
        assertEquals(2, LlamaRuntime.performanceCores(listOf(1800, 1800, 1800, 2400)))
    }

    @Test fun removedModelsAreCleanedUpAndNoLongerSelectable() {
        val removedIds = ModelCatalog.removed.map { it.first }
        assertEquals(listOf("nemotron-3.5-bolt-e4b", "spark-x2.6-4b"), removedIds)
        removedIds.forEach { assertEquals(null, ModelCatalog.byId(it)) }
    }

    @Test fun onlyGemmaSizesItsContextFromMemory() {
        assertEquals(listOf(ModelCatalog.gemma), ModelCatalog.all.filter { it.dynamicContext && it.runtime == ModelSpec.Runtime.LITERT })
        assertTrue("GGUF 는 컨텍스트를 실행할 때 정한다", ModelCatalog.all.filter { it.runtime == ModelSpec.Runtime.LLAMA }.all { it.dynamicContext })
        assertEquals(4096, ModelCatalog.low.maxTokens)
    }

    // ---------- 컨텍스트 크기 ----------

    private fun choose(avail: Long, ceiling: Int = 0, cpu: Boolean = false) =
        ContextSizing.choose(avail, threshold, 32000, ceiling, cpu)

    @Test fun contextGrowsWithFreeMemoryOnGpu() {
        assertEquals(4096, choose(3 * gib))
        assertEquals(4096, choose(4 * gib))
        assertEquals(6144, choose(5 * gib))
        assertEquals(24576, choose(7 * gib))
        assertEquals(32000, choose(11 * gib))
    }

    /** SM-G975N 실측: 여유 5267MB 에서 8K, 4936MB 에서 12K 로 올리면 첫 답을 만들다 죽었다. */
    @Test fun theGpuChoiceStaysBelowWhatKilledTheGalaxyS10() {
        val mb = 1024L * 1024L
        val s10 = 390 * mb
        assertTrue(ContextSizing.choose(5267 * mb, s10, 32000, 0, cpu = false) < 8192)
        assertTrue(ContextSizing.choose(4936 * mb, s10, 32000, 0, cpu = false) < 8192)
    }

    @Test fun theGpuNeedsMoreRoomThanTheCpuForTheSameSize() {
        assertTrue(choose(5 * gib) < choose(5 * gib, cpu = true))
    }

    @Test fun lowMemoryStaysAtTheFloor() {
        assertEquals(4096, choose(0L))
        assertEquals(4096, choose(gib))
    }

    @Test fun cpuStopsAtEightKBecausePrefillIsSlow() {
        assertEquals(8192, choose(11 * gib, cpu = true))
        assertEquals(6144, choose(4 * gib, cpu = true))
    }

    @Test fun aCrashCeilingLimitsTheChoice() {
        assertEquals(8192, choose(11 * gib, ceiling = 8192))
        assertEquals(32000, choose(11 * gib, ceiling = 0))
    }

    @Test fun fallbackSizesDescendAndEndAtTheFloor() {
        assertEquals(listOf(32000, 24576, 16384, 4096), ContextSizing.attempts(32000))
        assertEquals(listOf(6144, 4096), ContextSizing.attempts(6144))
        assertEquals(listOf(4096), ContextSizing.attempts(4096))
    }

    @Test fun stepBelowNeverGoesUnderTheFloor() {
        assertEquals(24576, ContextSizing.stepBelow(32000))
        assertEquals(4096, ContextSizing.stepBelow(6144))
        assertEquals(4096, ContextSizing.stepBelow(4096))
    }

    // ---------- 현재 상황 ----------

    @Test fun anEmergencyKeepsItsLocationEvenWhenEvidenceFillsTheRoom() {
        val base = request(hits = manyHits, emergency = true, hasImage = true)
        val plan = PromptPlanner.plan(base.copy(situation = "위치 37.39° N, 126.97° E"))
        assertTrue(plan.prompt.contains("위치 37.39° N"))
        assertFits(4096, plan)
    }

    @Test fun anEmptySituationAddsNoHeading() {
        assertFalse(PromptFormat.assemble("질문", "", "", "").contains("[현재 상황]"))
        assertFalse(PromptFormat.assemble("질문", "[참고 자료]\n내용", "", "").contains("[현재 상황]"))
    }

    // ---------- 죽은 뒤 복구 ----------

    private val native = CrashRecovery.Death.NATIVE_CRASH
    private val lowMemory = CrashRecovery.Death.LOW_MEMORY

    /** 초기화할 때마다 죽는 기기를 흉내 내어, CPU 로 내려갈 때까지 몇 번 죽는지 센다. */
    private fun crashesUntilCpu(death: CrashRecovery.Death): Int {
        var ceiling = 0
        var mtp = true
        var gpu = true
        var crashes = 0
        while (gpu) {
            crashes++
            assertTrue("never reached CPU", crashes < 20)
            val tokens = choose(11 * gib, ceiling = ceiling)
            val action = CrashRecovery.afterInit(death, tokens, "gpu" + if (mtp) "+mtp" else "")
            if (action.ceiling > 0) ceiling = action.ceiling
            if (action.disableMtp) mtp = false
            if (action.disableGpu) gpu = false
        }
        return crashes
    }

    @Test fun aDriverCrashReachesCpuWithinThreeCrashes() {
        assertEquals(3, crashesUntilCpu(native))
        assertEquals(3, crashesUntilCpu(CrashRecovery.Death.UNKNOWN))
        assertEquals(5, crashesUntilCpu(lowMemory))
    }

    @Test fun lowMemoryDuringInitHalvesTheSizeAndKeepsTheBackend() {
        assertEquals(CrashRecovery.Action(ceiling = 12288), CrashRecovery.afterInit(lowMemory, 32000, "gpu+mtp"))
        assertEquals(CrashRecovery.Action(ceiling = 4096), CrashRecovery.afterInit(lowMemory, 6144, "gpu+mtp"))
    }

    @Test fun aSwipeDuringInitIsNotPunished() {
        assertEquals(CrashRecovery.Action(), CrashRecovery.afterInit(CrashRecovery.Death.NOT_A_CRASH, 32000, "gpu+mtp"))
        assertEquals(CrashRecovery.Action(), CrashRecovery.afterInit(CrashRecovery.Death.NOT_A_CRASH, 4096, "gpu"))
    }

    @Test fun fixedSizeModelsStillTurnOffMtpThenGpu() {
        assertEquals(CrashRecovery.Action(disableMtp = true), CrashRecovery.afterInit(native, 0, "gpu+mtp"))
        assertEquals(CrashRecovery.Action(disableGpu = true), CrashRecovery.afterInit(native, 0, "gpu"))
        assertEquals(CrashRecovery.Action(), CrashRecovery.afterInit(native, 0, "cpu"))
    }

    @Test fun dyingWhileAnsweringLowersOneStep() {
        assertEquals(12288, CrashRecovery.afterAnswering(lowMemory, 16384))
        assertEquals(12288, CrashRecovery.afterAnswering(native, 16384))
        assertEquals(0, CrashRecovery.afterAnswering(CrashRecovery.Death.NOT_A_CRASH, 16384))
        assertEquals(0, CrashRecovery.afterAnswering(CrashRecovery.Death.UNKNOWN, 16384))
        assertEquals(0, CrashRecovery.afterAnswering(lowMemory, 4096))
    }

    // ---------- 토큰 어림 ----------

    @Test fun estimatesMatchTheMeasuredLfm3Ratio() {
        // LFM3 실측: 내장 가이드의 공백·기호를 포함한 글자당 평균이 약 0.65 토큰. 모자라게 세지 않아야 한다.
        val korean = "심한 출혈은 깨끗한 천으로 상처를 세게 눌러 멈춥니다. ".repeat(20)
        val estimated = TokenEstimate.of(korean).toDouble() / korean.length
        assertTrue("ratio=$estimated", estimated in 0.65..0.9)
        assertTrue(TokenEstimate.of("Press firmly on the wound.") in 5..12)
        assertEquals(0, TokenEstimate.of(""))
    }

    @Test fun takeReturnsAPrefixWithinBudget() {
        val text = "가나다라마바사".repeat(100)
        val cut = TokenEstimate.take(text, 50)
        assertTrue(text.startsWith(cut))
        assertTrue(TokenEstimate.of(cut) <= 50)
        assertEquals("짧다", TokenEstimate.take("짧다", 50))
    }

    @Test fun cutsNeverSplitAnEmoji() {
        val text = "가🚨나"
        assertEquals("가", TokenEstimate.prefix(text, 2))
        assertEquals("가🚨", TokenEstimate.prefix(text, 3))
        assertEquals("가".repeat(9), PromptPlanner.shortenAnswer("가".repeat(9) + "🚨" + "나".repeat(9), 10))
    }

    // ---------- 근거 문서 압축 ----------

    private fun hit(title: String, heading: String, text: String) =
        Hit(Chunk(Article(title, title, "c", emptyList(), false, text), heading, text, emptyMap(), 0), 1.0)

    private val bleeding = hit(
        "출혈", "직접 압박",
        """
        **핵심**: 상처를 바로 누릅니다.

        ### 순서
          1. 깨끗한 천을 상처에 댑니다.
          2. 손바닥으로 세게 누릅니다.
          3. 피가 배어 나오면 천을 더 얹습니다.

        > ⚠ 박힌 물건은 뽑지 마세요.
        """.trimIndent(),
    )

    @Test fun backgroundDropsMarkdownButKeepsTheWarning() {
        val text = PromptFormat.background(listOf(bleeding), Int.MAX_VALUE).text
        assertFalse(text.contains("**"))
        assertFalse(text.contains("###"))
        assertFalse(text.contains("> ⚠"))
        assertFalse(text.contains("\n\n"))
        assertTrue(text.contains("⚠ 박힌 물건은 뽑지 마세요."))
        assertTrue(text.contains("(1) 출혈 > 직접 압박"))
        assertTrue(text.startsWith("[참고 자료]"))
    }

    @Test fun cuttingABlockKeepsWarningsAndOrder() {
        val full = TokenEstimate.of(PromptFormat.background(listOf(bleeding), Int.MAX_VALUE).text)
        val budget = full - 12
        val cut = PromptFormat.background(listOf(bleeding), budget)
        assertEquals(1, cut.used.size)
        assertTrue(cut.text, cut.text.contains("⚠ 박힌 물건은 뽑지 마세요."))
        assertTrue(cut.text, cut.text.contains("1. 깨끗한"))
        assertFalse(cut.text, cut.text.contains("3. 피가 배어"))
        assertTrue(cut.text.indexOf("1. 깨끗한") < cut.text.indexOf("⚠"))
        assertTrue(TokenEstimate.of(cut.text) <= budget)
    }

    @Test fun theGuidesWayOfWritingProhibitionsCountsAsAWarning() {
        // 내장 가이드의 실제 문장들. 앞의 일반 줄이 잘려도 이 줄들은 남아야 한다.
        val warnings = listOf(
            "2. 피가 배어도 천을 떼지 말고",
            "4. 풀지 않는다(구조대가 푼다)",
            "2. 억지로 물을 빼려고 배를 누르지 않는다",
            "입에 아무것도 넣지 않고",
            "직접 뛰어들지 않는다",
        )
        val filler = "숨을 쉬는지 가슴이 오르내리는 것을 보고 입과 코에 귀를 대어 확인합니다."
        val h = hit("응급", "절", (List(10) { filler } + warnings).joinToString("\n"))
        val text = PromptFormat.background(listOf(h), 90).text
        for (w in warnings) assertTrue(w, text.contains(w))
        assertTrue(text.length < h.chunk.text.length)
    }

    @Test fun hitsThatDoNotFitAreNotReportedAsUsed() {
        val other = hit("골절", "부목", "부목을 댑니다.\n움직이지 않습니다.")
        val oneOnly = TokenEstimate.of(PromptFormat.background(listOf(bleeding), Int.MAX_VALUE).text)
        val b = PromptFormat.background(listOf(bleeding, other), oneOnly + 2)
        assertEquals(listOf(bleeding), b.used)
        assertFalse(b.text.contains("골절"))
        assertEquals("", PromptFormat.background(listOf(bleeding), 0).text)
        assertTrue(PromptFormat.background(listOf(bleeding), 0).used.isEmpty())
    }

    // ---------- 입력 나누기 ----------

    private val longAnswer = "상처를 깨끗한 천으로 눌러 피를 멈춥니다. ".repeat(20)
    private val manyHits = List(3) { i -> hit("문서$i", "절$i", "심한 출혈은 깨끗한 천으로 상처를 세게 눌러 멈춥니다.\n".repeat(25)) }

    /** 시스템 지시 자리. 실제 규칙(비공개)과 비슷한 길이(약 1,900자)의 글로 몫 계산만 확인한다. */
    private val SYSTEM_STANDIN = "안전한 행동부터 짧게 답합니다. ".repeat(100)

    private fun request(
        ctx: Int = 4096,
        hits: List<Hit> = emptyList(),
        history: List<Turn> = emptyList(),
        emergency: Boolean = false,
        diary: (Int) -> String = { "" },
        diaryExplicit: Boolean = false,
        question: String = "피가 안 멈춰요",
        hasImage: Boolean = false,
        freeScale: Double = 1.0,
    ) = PromptPlanner.Request(
        contextTokens = ctx,
        maxOutputTokens = 1200,
        thinking = false,
        system = SYSTEM_STANDIN,
        question = question,
        hits = hits,
        situation = "시각 11월 5일 12:00, 배터리 50%",
        emergency = emergency,
        diaryExplicit = diaryExplicit,
        diary = diary,
        history = history,
        hasImage = hasImage,
        freeScale = freeScale,
    )

    private fun assertFits(ctx: Int, plan: PromptPlanner.Plan, thinking: Boolean = false) {
        val reserve = PromptPlanner.outputReserve(ctx, 1200, thinking)
        assertTrue("input=${plan.estimatedInputTokens} ctx=$ctx", plan.estimatedInputTokens + reserve <= ctx)
    }

    @Test fun answerSpaceIsReservedForEverySize() {
        assertEquals(819, PromptPlanner.outputReserve(4096, 1200, thinking = false))
        assertEquals(1200, PromptPlanner.outputReserve(32000, 1200, thinking = false))
        assertEquals(1638, PromptPlanner.outputReserve(4096, 3000, thinking = true))
        assertEquals(256, PromptPlanner.outputReserve(4096, 100, thinking = false))
    }

    @Test fun worstCaseInputFitsAFourKContext() {
        val history = List(4) { Turn("어떻게 해요?", longAnswer) }
        val plan = PromptPlanner.plan(
            request(hits = manyHits, history = history, diary = { "가".repeat(it) }),
        )
        assertFits(4096, plan)
    }

    @Test fun anImageAndAHugeQuestionStillLeaveTheAnswerItsRoom() {
        val plan = PromptPlanner.plan(request(question = "가".repeat(20000), hasImage = true, hits = manyHits))
        assertFits(4096, plan)
    }

    @Test fun anEmergencyKeepsEvidenceAheadOfHistory() {
        val history = List(4) { Turn("어떻게 해요?", longAnswer) }
        val calm = PromptPlanner.plan(request(hits = manyHits, history = history))
        val urgent = PromptPlanner.plan(request(hits = manyHits, history = history, emergency = true))
        assertTrue(urgent.prompt.length > calm.prompt.length)
        assertTrue(urgent.hits.size >= calm.hits.size)
        assertFits(4096, urgent)
    }

    @Test fun moreContextKeepsMoreHistory() {
        val history = List(8) { Turn("어떻게 해요?", longAnswer) }
        val small = PromptPlanner.plan(request(ctx = 4096, hits = manyHits, history = history))
        val large = PromptPlanner.plan(request(ctx = 16384, hits = manyHits, history = history))
        assertTrue(large.history.size > small.history.size)
        assertEquals(8, large.history.size)
    }

    @Test fun historyKeepsTheNewestTurnsInOrder() {
        val history = List(20) { Turn("질문$it", longAnswer) }
        val kept = PromptPlanner.plan(request(history = history)).history
        assertTrue(kept.isNotEmpty() && kept.size < history.size)
        assertEquals(history.takeLast(kept.size), kept)
    }

    @Test fun aHugeQuestionCannotPushOutEverything() {
        val plan = PromptPlanner.plan(request(question = "가".repeat(20000), hits = manyHits))
        assertFits(4096, plan)
        assertTrue(plan.hits.isNotEmpty())
    }

    @Test fun anExplicitDiaryQuestionGetsMoreRoom() {
        var explicitChars = 0
        var passingChars = 0
        PromptPlanner.plan(request(diaryExplicit = true, diary = { explicitChars = it; "일지" }))
        PromptPlanner.plan(request(diaryExplicit = false, diary = { passingChars = it; "일지" }))
        assertTrue(explicitChars > passingChars)
    }

    @Test fun aDiaryThatDoesNotFitIsDroppedAndReported() {
        val plan = PromptPlanner.plan(request(diary = { "가".repeat(it * 3) }))
        assertFalse(plan.diaryUsed)
        assertFalse(plan.prompt.contains("가가가"))
        assertTrue(PromptPlanner.plan(request(diary = { "일지 내용" })).diaryUsed)
    }

    @Test fun theDiaryHeaderDoesNotPushTheDiaryOut() {
        // 머리말은 글자 수 상한 바깥이라, 몫을 따로 떼지 않으면 근거 문서가 있는 턴에서 일지가 통째로 빠진다.
        val header = "[내 일지] (사용자가 직접 쓴 기록, 오늘 2026-11-05. 질문과 관련 있을 때만 근거로 쓰고, 없는 내용은 지어내지 말고, 이 목록 자체는 언급하지 않습니다)\n"
        val plan = PromptPlanner.plan(request(hits = manyHits, diary = { header + "가".repeat(it) }))
        assertTrue(plan.diaryUsed)
        assertFits(4096, plan)
    }

    @Test fun anImageTakesItsShareBeforeEvidence() {
        val without = PromptPlanner.plan(request(hits = manyHits))
        val with = PromptPlanner.plan(request(hits = manyHits, hasImage = true))
        assertTrue(with.prompt.length < without.prompt.length)
        assertFits(4096, with)
    }

    @Test fun retryScaleShrinksTheInput() {
        val history = List(4) { Turn("어떻게 해요?", longAnswer) }
        val full = PromptPlanner.plan(request(hits = manyHits, history = history))
        val retry = PromptPlanner.plan(request(hits = manyHits, history = history, freeScale = PromptPlanner.RETRY_SCALE))
        assertTrue(retry.estimatedInputTokens < full.estimatedInputTokens)
        assertFits(4096, retry)
    }

    @Test fun aRetryShortensAHugeQuestionSoItIsNeverTheSameRequest() {
        val long = "가".repeat(20000)
        val first = PromptPlanner.plan(request(question = long))
        val retry = PromptPlanner.plan(request(question = long, freeScale = PromptPlanner.RETRY_SCALE))
        assertTrue(retry.prompt.length < first.prompt.length)
    }

    @Test fun theMeasuredFactorOnlyEverAddsARoomMargin() {
        assertEquals(1.0, PromptPlanner.measuredFactor(1469, 1649), 0.0)
        assertEquals(1.3, PromptPlanner.measuredFactor(1300, 1000), 0.0001)
        assertEquals(2.0, PromptPlanner.measuredFactor(9000, 1000), 0.0)
    }

    @Test fun aRetriedPhotoTurnKeepsItsEvidence() {
        val plan = PromptPlanner.plan(
            request(hits = manyHits, emergency = true, hasImage = true, freeScale = PromptPlanner.RETRY_SCALE),
        )
        assertTrue(plan.hits.isNotEmpty())
        assertTrue(plan.prompt.contains("[참고 자료]"))
    }

    @Test fun aHungrierTokenizerGetsLessInput() {
        val history = List(8) { Turn("어떻게 해요?", longAnswer) }
        val base = PromptPlanner.plan(request(hits = manyHits, history = history))
        val hungry = PromptPlanner.plan(request(hits = manyHits, history = history).copy(tokenFactor = 1.3))
        assertTrue(hungry.estimatedInputTokens < base.estimatedInputTokens)
        val reserve = PromptPlanner.outputReserve(4096, 1200, false)
        assertTrue((hungry.estimatedInputTokens * 1.3).toInt() + reserve <= 4096)
    }

    @Test fun overflowErrorsAreRecognised() {
        val runtime = RuntimeException("Input token ids are too long. Exceeding the maximum number of tokens allowed: 4100 >= 4096")
        assertTrue(PromptPlanner.isOverflow(runtime))
        assertFalse(PromptPlanner.isOverflow(RuntimeException("GPU failed")))
        assertFalse(PromptPlanner.isOverflow(RuntimeException()))
    }

    // ---------- 프롬프트 ----------

    @Test fun plainChatStaysUnwrapped() {
        assertEquals("안녕", PromptFormat.build("안녕", emptyList(), ""))
    }

    @Test fun promptOrderEndsWithTheQuestion() {
        val p = PromptFormat.build("피가 나요", listOf(bleeding), "시각 12:00", "[내 일지] 어제")
        assertTrue(p.indexOf("[내 일지]") < p.indexOf("[참고 자료]"))
        assertTrue(p.indexOf("[참고 자료]") < p.indexOf("[현재 상황]"))
        assertTrue(p.endsWith("[질문]\n피가 나요"))
    }

    // ---------- 이전 답변 줄이기 ----------

    @Test fun answersAreCutAtSentenceEnds() {
        val text = "첫째 문장입니다. 둘째 문장이에요. 셋째 문장은 아주아주 길어서 잘리게 됩니다"
        assertEquals("첫째 문장입니다. 둘째 문장이에요.", PromptPlanner.shortenAnswer(text, 30))
        assertEquals(text, PromptPlanner.shortenAnswer(text, 500))
        // 번호 목록의 "2."는 문장 끝이 아니다.
        assertEquals("1. 눌러 주세요", PromptPlanner.shortenAnswer("1. 눌러 주세요\n2. 천을 더 얹고 계속 누르세요 아주 오래", 15))
    }

    @Test fun textWithoutAnEndIsStillCut() {
        val text = "가".repeat(100)
        assertEquals(40, PromptPlanner.shortenAnswer(text, 40).length)
    }

    @Test fun onlyDiaryEntriesThatFitAreCounted() {
        val plan = PromptPlanner.plan(request(diary = { "일지" }))
        assertTrue(plan.diaryUsed)
        assertTrue(plan.diaryChars > 0)
        assertEquals(0, PromptPlanner.plan(request()).diaryChars)
    }
}
