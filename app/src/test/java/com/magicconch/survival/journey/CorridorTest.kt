package com.magicconch.survival.journey

import com.magicconch.survival.map.LatLong
import com.magicconch.survival.map.OfflineRouter
import com.magicconch.survival.map.Route
import com.magicconch.survival.map.RouteOutcome
import com.magicconch.survival.map.TravelMode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class CorridorTest {
    private fun route(a: LatLong, b: LatLong, meters: Int) =
        Route(TravelMode.WALK, listOf(a, b), meters, 200, 0, emptyList())

    @Test fun projectsLongEdgesAndNormalizesToRouteMeters() {
        val index = CorridorIndex(route(LatLong(37.0, 127.0), LatLong(37.1, 127.0), 11_000))
        val stop = index.near(LatLong(37.05, 127.002))!!
        assertEquals(5_500, stop.first)
        assertTrue(stop.second in 176..179)
        assertEquals(37.05, index.at(stop.first).latitude, 0.00001)
        assertNull(index.near(LatLong(37.05, 127.006)))
    }

    @Test fun dateLineCrossingReadsJustTheAdjacentTiles() {
        val index = CorridorIndex(route(LatLong(0.0, 179.99), LatLong(0.0, -179.99), 2_000))
        assertTrue(index.tiles.size <= 6)
        assertEquals(1_000, index.near(LatLong(0.0, 180.0))!!.first)
        assertEquals(180.0, kotlin.math.abs(index.at(1_000).longitude), 0.00001)
        assertNull(index.near(LatLong(0.0, 0.0)))
    }

    @Test fun rejectsPrivateAndNonPotableFacilitiesAndKeepsSheltersDistinct() {
        fun classify(type: String, vararg fields: Pair<String, String>) =
            Corridor.classify("poi", mapOf("subclass" to type, *fields))
        assertEquals(StopKind.WATER, classify("drinking_water"))
        assertEquals(StopKind.UNVERIFIED_WATER, classify("spring"))
        assertNull(classify("drinking_water", "drinking_water" to "no"))
        assertNull(classify("camp_site", "access" to "private"))
        assertEquals(StopKind.SHELTER, classify("shelter"))
        assertEquals(StopKind.CAMP, classify("camp_site"))
        assertEquals(StopKind.SETTLEMENT, Corridor.classify("place", mapOf("class" to "village")))
    }

    @Test fun measuresBothWaysAndRejectsSnappedOrDisconnectedPaths() = runBlocking {
        val a = LatLong(37.0, 127.0)
        val b = LatLong(37.001, 127.001)
        assertEquals(630, Corridor.roundTrip(a, b) { start, end -> route(start, end, if (start == a) 300 else 330) })
        assertEquals(-1, Corridor.roundTrip(a, b) { start, end -> if (start == a) route(start, end, 300) else null })
        assertEquals(-1, Corridor.roundTrip(a, b) { _, _ -> route(a, a.copy(latitude = 37.0002), 25) })
    }

    @Test fun scansEachLocalSeoulTileOnceWhenMapIsPresent() = runBlocking {
        val map = listOf(File("../.ws/mapdata/out/asia/south-korea.pmtiles"), File(".ws/mapdata/out/asia/south-korea.pmtiles"))
            .firstOrNull { it.isFile }
        val dir = System.getenv("BROUTER_SEGMENTS")?.let(::File)
        assumeTrue(map != null && dir != null && File(dir, "E125_N35.rd5").isFile)
        val profiles = listOf(File("src/main/assets/brouter"), File("app/src/main/assets/brouter")).first { it.isDirectory }
        val result = OfflineRouter(dir!!, profiles).route(LatLong(37.5663, 126.9779), LatLong(37.2636, 127.0286), TravelMode.WALK)
        val walking = (result as RouteOutcome.Found).route
        val index = CorridorIndex(walking)
        assertTrue(index.tiles.size < walking.points.size)
        val hits = mutableListOf<Stop>()
        Corridor.scanMap(index, map!!, "ko", hits) { it.name }
        val stops = Corridor.compact(hits + hits)
        assertTrue(stops.any { it.kind == StopKind.WATER })
        assertTrue(stops.any { it.kind == StopKind.LODGING })
        assertTrue(stops.all { it.offset in 0..500 && it.meters in 0..walking.meters })
        assertEquals(stops.size, stops.distinctBy { it.id }.size)
    }
}
