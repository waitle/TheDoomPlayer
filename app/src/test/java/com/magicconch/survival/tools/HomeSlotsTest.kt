package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeSlotsTest {
    @Test fun slotsPerRowFollowsWidthAndFontScale() {
        assertEquals(2, ToolMenu.slotsPerRow(200, 1f))
        assertEquals(4, ToolMenu.slotsPerRow(411, 1f))
        assertEquals(4, ToolMenu.slotsPerRow(1000, 1f))
        // 글자 배율이 크면 같은 폭에서 칸이 줄어든다.
        assertEquals(3, ToolMenu.slotsPerRow(360, 1f))
        assertEquals(2, ToolMenu.slotsPerRow(360, 1.3f))
        assertEquals(2, ToolMenu.slotsPerRow(360, 2f))
    }

    @Test fun customSlotsComeFirstAndDefaultsFillTheRest() {
        val ordered = listOf("tool/radio", "tool/cpr", "tool/timer", "tool/compass")
        val avail = ordered.toSet()
        val r = ToolMenu.homeSlots(ordered, emptySet(), listOf("", "tool/compass"), avail, 3)
        assertEquals(3, r.size)
        assertEquals("tool/compass", r[1])
        // 직접 고른 도구는 기본 칸에 또 나오지 않는다.
        assertEquals(1, r.count { it == "tool/compass" })
    }

    @Test fun unknownCustomRouteFallsBackToDefault() {
        val ordered = listOf("tool/radio", "tool/cpr")
        val r = ToolMenu.homeSlots(ordered, emptySet(), listOf("tool/gone"), ordered.toSet(), 2)
        assertEquals(listOf("tool/radio", "tool/cpr"), r)
    }

    @Test fun withSlotSetsAndResets() {
        val a = ToolMenu.withSlot(emptyList(), 2, "tool/cpr")
        assertEquals(ToolMenu.MAX_SLOTS, a.size)
        assertEquals("tool/cpr", a[2])
        assertEquals("", ToolMenu.withSlot(a, 2, "")[2])
    }

    @Test fun toolGroupFallsBackToMore() {
        assertEquals(ToolGroup.COMMS, ToolGroup.of("tool/radio"))
        assertEquals(ToolGroup.MORE, ToolGroup.of("tool/never-seen"))
    }
}
