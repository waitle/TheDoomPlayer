package com.magicconch.survival.mesh

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AmrClipTest {
    /** 모드 [mode] 프레임 [n] 개짜리 AMR 파일. TOC 는 FT<<3 | Q(0x04). */
    private fun amr(mode: Int, n: Int, size: Int): ByteArray {
        val out = AmrClip.MAGIC.toMutableList()
        repeat(n) {
            out += ((mode shl 3) or 0x04).toByte()
            repeat(size - 1) { i -> out += i.toByte() }
        }
        return out.toByteArray()
    }

    @Test fun durationCountsFrames() {
        assertEquals(15_000L, AmrClip.durationMs(amr(0, 750, 13)))
        assertEquals(1_000L, AmrClip.durationMs(amr(7, 50, 32)))
    }

    @Test fun fitCutsAtFrameBoundary() {
        // 12.2 kbps 로 15초면 24 KB 를 넘는다. 한도 안의 온전한 프레임까지만 남는다.
        val big = amr(7, 750, 32)
        val cut = AmrClip.fit(big, 12_000)!!
        assertEquals(6 + 374 * 32, cut.size)
        assertArrayEquals(big.copyOf(cut.size), cut)
        assertEquals(374 * 20L, AmrClip.durationMs(cut))
    }

    @Test fun smallClipIsUnchanged() {
        val small = amr(0, 100, 13)
        assertArrayEquals(small, AmrClip.fit(small, 12_000))
    }

    @Test fun notAmrOrNoFrameGivesNull() {
        assertNull(AmrClip.fit(ByteArray(100), 12_000))
        assertNull(AmrClip.fit(amr(7, 3, 32), 20))
        assertEquals(0L, AmrClip.durationMs(byteArrayOf(1, 2, 3)))
    }

    @Test fun truncatedLastFrameIsIgnored() {
        val data = amr(0, 10, 13)
        assertEquals(9 * 20L, AmrClip.durationMs(data.copyOf(data.size - 3)))
    }

    @Test fun labelRoundsToSeconds() {
        assertEquals("0:01", AmrClip.label(200))
        assertEquals("0:15", AmrClip.label(14_980))
        assertEquals("1:05", AmrClip.label(65_000))
    }
}
