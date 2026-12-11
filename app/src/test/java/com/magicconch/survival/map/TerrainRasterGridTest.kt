package com.magicconch.survival.map

import com.magicconch.survival.location.Geo
import kotlin.math.sqrt
import org.junit.Assert.*
import org.junit.Test

class TerrainRasterGridTest {
    @Test fun northIsAtTheTopAndUnknownSamplesAreTransparent() {
        val n = TerrainAnalysis.WIDTH
        val sight = ByteArray(n * n) { -1 }
        val time = DoubleArray(n * n) { Double.POSITIVE_INFINITY }
        sight[(n - 1) * n] = 1
        time[n - 1] = 17.0
        val area = TerrainAnalysis.Area(sight, time, null, null)
        val visual = TerrainRasterGrid.pixels(area, false)
        val walking = TerrainRasterGrid.pixels(area, true)
        assertEquals(0xFF22885D.toInt(), visual.first())
        assertEquals(0, visual.last())
        assertEquals(0, walking.first())
        assertEquals(0xFFE3AB49.toInt(), walking.last())
    }

    @Test fun cornersFollowOuterPixelEdgesAndStayTogetherAcrossDateLine() {
        val center = TerrainAnalysis.Point(37.0, 179.999)
        val corners = TerrainRasterGrid.corners(center)
        val (nw, ne, se, sw) = corners
        assertTrue(nw.lat > center.lat && ne.lat > center.lat)
        assertTrue(sw.lat < center.lat && se.lat < center.lat)
        assertTrue(nw.lon < center.lon && sw.lon < center.lon)
        assertTrue(ne.lon > 180 && se.lon > 180)
        val expected = (TerrainAnalysis.RADIUS + .5) * TerrainAnalysis.STEP * sqrt(2.0)
        corners.forEach {
            assertEquals(expected, Geo.distance(center.lat, center.lon, it.lat, it.lon), .01)
        }
    }
}
