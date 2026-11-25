package com.magicconch.survival.ui

import com.magicconch.survival.ui.HomeWidget.AI
import com.magicconch.survival.ui.HomeWidget.CONTROL
import com.magicconch.survival.ui.HomeWidget.DIARY
import com.magicconch.survival.ui.HomeWidget.DISASTER
import com.magicconch.survival.ui.HomeWidget.MESSENGER
import com.magicconch.survival.ui.HomeWidget.MINIMAP
import com.magicconch.survival.ui.HomeWidget.QUICK_TOOLS
import com.magicconch.survival.ui.HomeWidget.SITUATIONS
import com.magicconch.survival.ui.HomeWidget.SUN
import com.magicconch.survival.ui.HomeWidget.WALKIE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLayoutTest {
    @Test fun columnsFollowWidthAndStayEven() {
        assertEquals(4, HomeLayout.columnsFor(360, 1f))
        assertEquals(4, HomeLayout.columnsFor(200, 1f)) // 아주 좁아도 4칸 아래로는 줄이지 않는다
        assertEquals(8, HomeLayout.columnsFor(700, 1f))
        assertEquals(8, HomeLayout.columnsFor(2000, 1f))
        assertEquals(6, HomeLayout.columnsFor(600, 1f))
        // 글자를 키우면 칸이 넓어져 칸 수가 준다.
        assertTrue(HomeLayout.columnsFor(700, 1.5f) < HomeLayout.columnsFor(700, 1f))
        for (w in 200..2000 step 37) assertEquals(0, HomeLayout.columnsFor(w, 1f) % 2)
    }

    @Test fun defaultsKeepTheOldHomeOrderAtFullWidth() {
        val d = HomeLayout.defaults(6)
        assertEquals(listOf(CONTROL, DISASTER, QUICK_TOOLS, DIARY, AI), d.map { it.widget })
        assertTrue(d.all { it.w == 6 })
    }

    @Test fun wideDefaultsAddMapChatWalkieInTwoColumns() {
        val d = HomeLayout.wideDefaults(8)
        assertTrue(d.map { it.widget }.containsAll(listOf(MINIMAP, SITUATIONS, MESSENGER, WALKIE)))
        assertTrue(d.all { it.w == 4 })
        val placed = HomeLayout.place(d, 8)
        // 왼쪽 단과 오른쪽 단으로 깔끔하게 나뉜다: 지도·메신저·일지·AI 는 오른쪽, 나머지는 왼쪽.
        val right = placed.filter { it.x == 4 }.map { it.slot.widget }.toSet()
        assertEquals(setOf(MINIMAP, MESSENGER, DIARY, AI), right)
        assertTrue(placed.all { it.x == 0 || it.x == 4 })
        // 칸이 모자라면 휴대폰처럼 한 줄씩 쌓되 지도·상황·메신저·무전은 그대로 들어 있다.
        val narrow = HomeLayout.wideDefaults(6)
        assertTrue(narrow.all { it.w == 6 })
        assertTrue(narrow.map { it.widget }.containsAll(listOf(MINIMAP, SITUATIONS, MESSENGER, WALKIE)))
    }

    @Test fun addOnWideTabletStartsAtHalfWidth() {
        assertEquals(4, HomeLayout.add(emptyList(), MINIMAP, 8, wide = true).single().w)
        assertEquals(8, HomeLayout.add(emptyList(), MINIMAP, 8).single().w)
        assertEquals(6, HomeLayout.add(emptyList(), MINIMAP, 6, wide = true).single().w)
    }

    @Test fun encodeDecodeRoundTrip() {
        val slots = listOf(WidgetSlot(MINIMAP, 4, 3), WidgetSlot(SUN, 2, 1), WidgetSlot(CONTROL, 4, 2))
        assertEquals(slots, HomeLayout.decode(HomeLayout.encode(slots), 4))
        assertNull(HomeLayout.decode(null, 4))
        assertEquals(emptyList<WidgetSlot>(), HomeLayout.decode("", 4))
    }

    @Test fun decodeSkipsBrokenPartsAndClampsSizes() {
        val d = HomeLayout.decode("nope:2x2;minimap:99x99;sun:ax1;control:4x1;control:2x2", 4)!!
        assertEquals(listOf(WidgetSlot(MINIMAP, 4, MINIMAP.maxH), WidgetSlot(CONTROL, 4, 1)), d)
    }

    @Test fun placementNeverOverlapsOrLeavesTheGrid() {
        val cols = 4
        val slots = listOf(
            WidgetSlot(SUN, 2, 1), WidgetSlot(MINIMAP, 4, 2), WidgetSlot(QUICK_TOOLS, 1, 1),
            WidgetSlot(DIARY, 2, 1), WidgetSlot(CONTROL, 2, 1), WidgetSlot(AI, 4, 1),
        )
        val placed = HomeLayout.place(slots, cols)
        val cells = HashSet<Pair<Int, Int>>()
        for (p in placed) {
            assertTrue(p.x >= 0 && p.right <= cols)
            for (x in p.x until p.right) for (y in p.y until p.bottom) assertTrue("겹침 $x,$y", cells.add(x to y))
        }
        // 반 폭 위젯 뒤의 빈자리는 뒤에 오는 작은 위젯이 채운다.
        val sun = placed.first { it.slot.widget == SUN }
        val quick = placed.first { it.slot.widget == QUICK_TOOLS }
        assertEquals(0 to 0, sun.x to sun.y)
        assertEquals(2 to 0, quick.x to quick.y)
    }

    @Test fun moveResizeRemoveAdd() {
        val d = HomeLayout.defaults(4)
        val moved = HomeLayout.move(d, 4, 0)
        assertEquals(AI, moved.first().widget)
        assertEquals(d, HomeLayout.move(d, 9, 0))

        val resized = HomeLayout.resize(d, CONTROL, 1, 9, 4)
        val c = resized.first { it.widget == CONTROL }
        assertEquals(CONTROL.minW, c.w)
        assertEquals(CONTROL.maxH, c.h)

        val removed = HomeLayout.remove(d, DIARY)
        assertFalse(removed.any { it.widget == DIARY })
        assertEquals(d.size, HomeLayout.add(removed, DIARY, 4).size)
        assertEquals(d.size, HomeLayout.add(d, DIARY, 4).size) // 이미 있으면 다시 넣지 않는다
    }

    @Test fun indexAtPicksTheWidgetOrTheNextOne() {
        val placed = HomeLayout.place(listOf(WidgetSlot(SUN, 2, 1), WidgetSlot(CONTROL, 4, 1)), 4)
        assertEquals(0, HomeLayout.indexAt(placed, 1, 0))
        assertEquals(1, HomeLayout.indexAt(placed, 3, 0)) // 빈칸 → 그 뒤의 첫 위젯 자리
        assertEquals(1, HomeLayout.indexAt(placed, 0, 1))
        assertEquals(2, HomeLayout.indexAt(placed, 0, 5))
    }

    @Test fun pressureDeltaNeedsAnOldEnoughReading() {
        val h = 3_600_000L
        val now = 10 * h
        val history = listOf(now - 3 * h to 1015f, now - h to 1013f, now to 1010f)
        assertEquals(-5f, pressureDelta(history, now, 3)!!, 0.001f)
        assertNull(pressureDelta(listOf(now - h to 1013f, now to 1010f), now, 3))
        assertNull(pressureDelta(emptyList(), now, 3))
    }

    @Test fun everyWidgetHasAUniqueKey() {
        val keys = HomeWidget.entries.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        HomeWidget.entries.forEach { assertEquals(it, HomeWidget.of(it.key)) }
    }
}
