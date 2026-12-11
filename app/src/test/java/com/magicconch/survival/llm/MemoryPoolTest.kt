package com.magicconch.survival.llm

import com.magicconch.survival.llm.MemoryPool.Block
import com.magicconch.survival.llm.MemoryPool.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryPoolTest {
    private val gb = 1_000_000_000L
    private val per = ContextSizing.BYTES_PER_TOKEN

    private val lfm = Block("lfm3-1.7b-gguf", Kind.CHAT, 1_100_000_000L, placed = true, removable = false)
    private val gemma = Block("gemma-4-e4b-gguf", Kind.CHAT, 5_155_000_000L, placed = false, removable = false)
    private val decision = Block(Kind.DECISION.name, Kind.DECISION, 1_050_000_000L, placed = false)

    @Test fun usedCountsOnlyPlacedBlocks() {
        assertEquals(1_100_000_000L, MemoryPool.used(listOf(lfm, gemma, decision)))
        assertEquals(2 * gb - 1_100_000_000L, MemoryPool.free(2 * gb, listOf(lfm, gemma, decision)))
    }

    /** 대화 모델은 바꿔 넣으므로 이미 들어 있는 대화 모델 몫을 빼고 잰다. */
    @Test fun chatModelSwapsInsteadOfStacking() {
        val blocks = listOf(lfm, gemma)
        assertTrue(MemoryPool.fits(5_200_000_000L, blocks, gemma))
        assertFalse(MemoryPool.fits(5_000_000_000L, blocks, gemma))
        // 결정 모델은 그냥 더해진다.
        assertTrue(MemoryPool.fits(2_200_000_000L, blocks, decision))
        assertFalse(MemoryPool.fits(2_100_000_000L, blocks, decision))
    }

    @Test fun largestContextFillsTheRemainingRoom() {
        // 1.1GB 모델 + 8K(약 1.0GB) 는 2.2GB 에 들어가고 12K(약 1.5GB) 는 넘친다.
        assertEquals(8192, MemoryPool.largestContext(2_200_000_000L, 1_100_000_000L, per, 32000))
        assertEquals(32000, MemoryPool.largestContext(10 * gb, 1_100_000_000L, per, 32000))
        // 모델이 받는 길이를 넘지 않는다.
        assertEquals(4096, MemoryPool.largestContext(10 * gb, 1_100_000_000L, per, 4096))
        // 가장 작은 크기도 안 들어가면 null.
        assertNull(MemoryPool.largestContext(1_200_000_000L, 1_100_000_000L, per, 32000))
    }

    /** 가속 장치에서 잰 토큰당 크기가 있으면 그것으로 잰다. */
    @Test fun measuredKvSizeIsUsed() {
        assertEquals(4096L * 120 * 1024, MemoryPool.contextBytes(4096, 0))
        assertEquals(4096L * 16_000, MemoryPool.contextBytes(4096, 16_000))
        assertEquals(32000, MemoryPool.largestContext(2 * gb, 1_100_000_000L, 16_000, 32000))
    }

    @Test fun clampShrinksToWhatFitsAndNeverBelowTheSmallestStep() {
        assertEquals(8192, MemoryPool.clampContext(2_200_000_000L, 1_100_000_000L, per, 32000, wanted = 32000))
        assertEquals(6144, MemoryPool.clampContext(10 * gb, 1_100_000_000L, per, 32000, wanted = 6144))
        assertEquals(4096, MemoryPool.clampContext(1_000_000_000L, 1_100_000_000L, per, 32000, wanted = 16384))
    }

    /** 막대 너비의 절반을 오른쪽으로 끌면 풀의 절반만큼 커진 크기에 가장 가까운 단계로 붙는다. */
    @Test fun dragSnapsToTheNearestStep() {
        val pool = 4L * 1024 * 1024 * 1024 // 4GiB: 1K 토큰이 약 120MiB
        assertEquals(4096, MemoryPool.contextAfterDrag(pool, 4096, 0f, per, 32000))
        // 4096 + 약 0.25×4GiB(=약 8.7K 토큰) → 12288 에 가장 가깝다.
        assertEquals(12288, MemoryPool.contextAfterDrag(pool, 4096, 0.25f, per, 32000))
        assertEquals(4096, MemoryPool.contextAfterDrag(pool, 8192, -1f, per, 32000))
        assertEquals(32000, MemoryPool.contextAfterDrag(pool, 8192, 1f, per, 32000))
    }

    @Test fun autoPoolAddsBackWhatTheLoadedModelsHold() {
        assertEquals(3 * gb - 200_000_000L, MemoryPool.autoPool(2 * gb, 200_000_000L, gb))
        assertEquals(0L, MemoryPool.autoPool(100_000_000L, 200_000_000L, 0))
    }

    @Test fun engineCeilingIsTheSmallerOfUserAndCrashLimits() {
        assertEquals(0, MemoryPool.ceiling(0, 0))
        assertEquals(8192, MemoryPool.ceiling(8192, 0))
        assertEquals(6144, MemoryPool.ceiling(0, 6144))
        assertEquals(6144, MemoryPool.ceiling(8192, 6144))
        assertEquals(4096, MemoryPool.ceiling(4096, 6144))
    }
}
