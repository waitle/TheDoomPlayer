package com.magicconch.survival.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TabletTest {
    @Test
    fun `phones stay on the phone layout in both orientations`() {
        assertFalse(Tablet.isWide(360, 800))
        assertFalse(Tablet.isWide(412, 915))
        // 가로로 눕힌 휴대폰: 폭은 넓지만 높이가 낮다.
        assertFalse(Tablet.isWide(800, 360))
        assertFalse(Tablet.isWide(915, 412))
    }

    @Test
    fun `tablets use the wide layout in both orientations`() {
        assertTrue(Tablet.isWide(600, 960))
        assertTrue(Tablet.isWide(800, 1280))
        assertTrue(Tablet.isWide(1280, 800))
    }

    @Test
    fun `list and detail sit side by side only when there is room for both`() {
        assertFalse(Tablet.isTwoPane(600, 960))
        assertFalse(Tablet.isTwoPane(800, 1280))
        assertTrue(Tablet.isTwoPane(840, 1000))
        assertTrue(Tablet.isTwoPane(1280, 800))
        assertFalse(Tablet.isTwoPane(915, 412))
    }

    @Test
    fun `tablet home grid spans everything beside the rail`() {
        assertEquals(1200, Tablet.homeWidthDp(1280))
        // 세로·가로 태블릿 모두 지도와 메신저를 반 폭씩 나란히 둘 만큼 칸이 나온다(좌우 여백 28dp 를 뺀 폭).
        assertEquals(8, HomeLayout.columnsFor(Tablet.homeWidthDp(800) - 28, 1f))
        assertEquals(8, HomeLayout.columnsFor(Tablet.homeWidthDp(1280) - 28, 1f))
    }

    @Test
    fun `rail lights the tab a screen belongs to`() {
        assertEquals("home", Tablet.railTab("home"))
        assertEquals("home", Tablet.railTab("situation/{id}"))
        assertEquals("home", Tablet.railTab("locate"))
        assertEquals("chat", Tablet.railTab("chat"))
        assertEquals("library", Tablet.railTab("article/{id}"))
        assertEquals("library", Tablet.railTab("guide/{id}"))
        assertEquals("map", Tablet.railTab("map"))
        assertEquals("tools", Tablet.railTab("tools"))
        assertEquals("tools", Tablet.railTab("tool/walkie"))
        assertEquals("tools", Tablet.railTab("mesh/room/{id}"))
        assertNull(Tablet.railTab("settings"))
        assertNull(Tablet.railTab("settings/{page}"))
        assertNull(Tablet.railTab("transfer"))
        assertNull(Tablet.railTab(null))
    }

    @Test
    fun `rail steps aside for full screen boards and the morse receiver`() {
        assertTrue(Tablet.hidesRail("tool/games/{id}?mode={mode}"))
        assertTrue(Tablet.hidesRail("tool/morse"))
        assertFalse(Tablet.hidesRail("tool/games"))
        assertFalse(Tablet.hidesRail("home"))
        assertFalse(Tablet.hidesRail(null))
    }
}
