package com.magicconch.survival.journey

import com.magicconch.survival.location.TrackPoint
import com.magicconch.survival.map.LatLong
import com.magicconch.survival.map.MvtPolygon
import com.magicconch.survival.map.MvtVertex
import com.magicconch.survival.map.Route
import com.magicconch.survival.map.TerrainAnalysis
import com.magicconch.survival.map.TravelMode
import org.junit.Assert.*
import org.junit.Test

class TerrainTest {
    @Test fun profileFollowsBendsAndScalesToEngineLength() {
        val line = listOf(LatLong(0.0, 0.0), LatLong(0.01, 0.0), LatLong(0.01, 0.01))
        val route = Route(TravelMode.WALK, line, 2400, 2800, 150, emptyList())
        val points = JourneyTerrain.sampleLine(route)
        assertEquals(0 to line.first(), points.first())
        assertEquals(2400 to line.last(), points.last())
        assertTrue(points.zipWithNext().all { (a, b) -> b.first - a.first in 1..60 })
        assertEquals(0.01, points[20].second.latitude, 1e-6)
        assertEquals(0.0, points[20].second.longitude, 1e-6)
        assertTrue(JourneyTerrain.sampleLine(route.copy(points = listOf(line.first(), line.first()))).isEmpty())
    }

    @Test fun flatHintsRequireFullCoverageAndExcludePolygonHoles() {
        val point = TerrainAnalysis.Point(37.0, 127.0)
        assertTrue(lowRelief(point) { _, _ -> 12f })
        assertFalse(lowRelief(point) { _, _ -> 0f })
        assertFalse(lowRelief(point) { lat, _ -> if (lat > 37) null else 45f })
        assertFalse(lowRelief(point) { lat, _ -> if (lat < 37) 55f else 45f })
        fun square(a: Double, b: Double) = listOf(MvtVertex(a, a), MvtVertex(a, b), MvtVertex(b, b), MvtVertex(b, a))
        val lawn = MvtPolygon(emptyMap(), listOf(square(0.0, 1.0), square(0.3, 0.7)))
        assertTrue(containsPoint(lawn, 0.1, 0.1))
        assertFalse(containsPoint(lawn, 0.5, 0.5))
        assertFalse(containsPoint(lawn, 1.1, 0.5))
    }

    @Test fun paceExcludesArtificialTimestampsRestsAndVehicleSpeeds() {
        fun track(interval: Long) = List(100) { TrackPoint(it * 0.0001, 0.0, 0.0, it * interval) }
        for (interval in listOf(0L, 1000L, 180_000L)) assertTrue(JourneyTerrain.paceWindows(track(interval)).isEmpty())
        val walking = JourneyTerrain.paceWindows(track(10_000L))
        assertEquals(4.003, JourneyTerrain.medianPace(walking)!!, 0.01)
        assertNull(JourneyTerrain.medianPace(walking.take(2)))
        val uphill = JourneyTerrain.paceWindows(track(10_000L).mapIndexed { i, p -> p.copy(pressure = 1013f - i * 0.05f) })
        assertTrue(JourneyTerrain.medianPace(uphill)!! > JourneyTerrain.medianPace(walking)!!)
    }
}
