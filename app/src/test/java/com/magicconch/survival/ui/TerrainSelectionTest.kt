package com.magicconch.survival.ui

import com.magicconch.survival.map.TerrainAnalysis.Point
import org.junit.Assert.*
import org.junit.Test

class TerrainSelectionTest {
    private val a = Point(37.55, 126.98)
    private val b = Point(37.56, 126.98)

    @Test fun twoTapsSelectEndpointsAndLaterTapsLeaveThemAlone() {
        val first = TerrainSelection(active = true).select(a)!!
        assertEquals(TerrainPick.TARGET, first.picking)
        assertEquals(a, first.origin)
        val both = first.select(b)!!
        assertEquals(TerrainPick.DONE, both.picking)
        assertEquals(b, both.target)
        assertSame(both, both.select(Point(37.57, 126.98)))
    }

    @Test fun invalidEndpointCannotReplaceCurrentRoute() {
        val selecting = TerrainSelection(active = true, origin = a, target = b, picking = TerrainPick.TARGET)
        assertNull(selecting.select(a))
        assertNull(selecting.select(Point(38.55, 126.98)))
        assertEquals(b, selecting.target)
    }

    @Test fun movingOriginDropsOnlyAnOutOfRangeDestination() {
        val selection = TerrainSelection(active = true, origin = a, target = b, picking = TerrainPick.ORIGIN)
        assertEquals(b, selection.select(Point(37.57, 126.98))!!.target)
        assertNull(selection.select(Point(38.55, 126.98))!!.target)
    }
}
