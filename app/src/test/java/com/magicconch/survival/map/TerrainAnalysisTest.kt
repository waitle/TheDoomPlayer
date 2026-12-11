package com.magicconch.survival.map

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer

class TerrainAnalysisTest {
    private val origin = TerrainAnalysis.Point(37.0,127.0)
    private val east = TerrainAnalysis.Point(37.0,127.01)

    @Test fun flatPathAndRidge() {
        val flat = requireNotNull(TerrainAnalysis.profile(origin,east) { _,_ -> 50f })
        assertTrue(flat.visible)
        assertEquals(0.0,flat.ascent,0.0)
        assertTrue(flat.distance in 880.0..900.0)
        assertTrue(flat.minutes in 10.0..11.0)
        val ridge = requireNotNull(TerrainAnalysis.profile(origin,east) { _,lon ->
            if (lon in 127.004..127.006) 250f else 50f
        })
        assertFalse(ridge.visible)
        assertEquals(200.0,ridge.ascent,0.0)
        assertNull(TerrainAnalysis.profile(origin,east) { _,lon -> if (lon in 127.004..127.006) null else 50f })
        assertNull(TerrainAnalysis.profile(origin,origin) { _,_ -> 50f })
    }

    @Test fun voidRingSeparatesReachableAndVisibleSamples() {
        val area = requireNotNull(TerrainAnalysis.area(origin,200.0) { lat,lon ->
            if (lat == origin.lat && lon == origin.lon) 100f
            else if (kotlin.math.abs(lat-origin.lat) < 0.001 && kotlin.math.abs(lon-origin.lon) < 0.001) null
            else 300f
        })
        val center = TerrainAnalysis.WIDTH * TerrainAnalysis.WIDTH / 2
        assertEquals(0.0,area.minutes[center],0.0)
        assertFalse(area.minutes[center+8].isFinite())
        assertEquals(-1,area.sight[center+8].toInt())
        assertNull(area.high)
        assertNull(TerrainAnalysis.area(origin,100.0) { _,_ -> null })
    }

    @Test fun flatAreaMeetsThresholdAtOriginAndExcludesOutsideRadius() {
        val area = requireNotNull(TerrainAnalysis.area(origin,50.0) { _,_ -> 50f })
        assertEquals(origin,area.high)
        assertEquals(0.0,requireNotNull(area.highMinutes),0.0)
        assertFalse(area.minutes.first().isFinite())
        val center = TerrainAnalysis.WIDTH * TerrainAnalysis.WIDTH / 2
        assertTrue(area.minutes[center+10] in 5.9..6.1)
        assertEquals(1,area.sight[center+10].toInt())
    }

    @Test fun viewshedReachesFiveKilometresWhileWalkingStaysWithinTwo() {
        val area = requireNotNull(TerrainAnalysis.area(origin, 100.0) { _, lon ->
            if (lon > 127.03) 100f else 50f
        })
        val center = TerrainAnalysis.WIDTH * TerrainAnalysis.WIDTH / 2
        assertTrue(area.minutes[center + 40].isFinite())
        assertFalse(area.minutes[center + 41].isFinite())
        assertNull(area.high)
        assertEquals(1, area.sight[center + 100 * TerrainAnalysis.WIDTH].toInt())
        assertEquals(-1, area.sight[center + 100 * TerrainAnalysis.WIDTH + 1].toInt())
    }

    @Test fun aNarrowFootprintBlocksSightBetweenTerrainSamples() {
        val buildings = TerrainBuildings(origin).apply { add(listOf(rectangle(17.0, -3.0, 20.0, 3.0)), 50.0, 65.0) }
        val target = TerrainAnalysis.gridPoint(origin, 10.0, 0.0)
        val clear = requireNotNull(TerrainAnalysis.profile(origin, target) { _, _ -> 50f })
        val blocked = requireNotNull(TerrainAnalysis.profile(origin, target, buildings) { _, _ -> 50f })
        assertTrue(clear.visible)
        assertEquals(clear.copy(visible = false), blocked)

        val area = requireNotNull(TerrainAnalysis.area(origin, 50.0, buildings) { _, _ -> 50f })
        val center = TerrainAnalysis.WIDTH * TerrainAnalysis.WIDTH / 2
        assertEquals(0, area.sight[center + 10].toInt())
        assertEquals(1, area.sight[center - 10].toInt())
        assertEquals(1, area.sight[center + TerrainAnalysis.WIDTH].toInt())
        assertTrue(area.minutes[center + 10] in 5.9..6.1)
    }

    @Test fun courtyardAndElevatedBuildingLeaveRoomForASightLine() {
        val courtyard = TerrainBuildings(origin).apply {
            add(listOf(rectangle(-60.0, -40.0, 100.0, 40.0), rectangle(-10.0, -5.0, 60.0, 5.0)), 50.0, 65.0)
        }
        assertFalse(courtyard.blocks(50.0, 0.0, 50.0, 50.0))
        assertTrue(courtyard.blocks(150.0, 0.0, 50.0, 50.0))

        val elevated = TerrainBuildings(origin).apply {
            add(listOf(rectangle(220.0, -3.0, 225.0, 3.0)), 55.0, 65.0)
        }
        assertFalse(elevated.blocks(500.0, 0.0, 50.0, 50.0))
        assertTrue(elevated.blocks(500.0, 0.0, 55.0, 55.0))
        assertFalse(elevated.blocks(500.0, 0.0, 65.0, 65.0))
    }

    private fun rectangle(west: Double, south: Double, east: Double, north: Double) =
        listOf(west to south, west to north, east to north, east to south).map { (x, y) ->
            TerrainAnalysis.gridPoint(origin, x / TerrainAnalysis.STEP, y / TerrainAnalysis.STEP)
        }

    @Test fun measuredElevationDistinguishesSeaLevelAndVoid() {
        val data = ByteBuffer.allocate(8).apply {
            putShort(0,0)
            putShort(2,-32768)
            putShort(4,4)
            putShort(6,6)
        }
        val cell = HgtCell(data,37,127)
        assertEquals(0f,requireNotNull(cell.measured(38.0,127.0)),0f)
        assertNull(cell.measured(37.5,127.5))
        assertEquals(2.5f,cell.elevation(37.5,127.5),0f)
    }
}
