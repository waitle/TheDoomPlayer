package com.magicconch.survival.journey

import com.magicconch.survival.map.LatLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream

class JourneyStoreTest {
    @get:Rule val folder = TemporaryFolder()

    private val origin = LatLong(37.5663, 126.9779)
    private val water = Stop("식수대", StopKind.WATER, LatLong(37.51, 126.99), 4000, 90, 260)
    private val camp = Stop("야영장", StopKind.CAMP, LatLong(37.48, 127.0), 10000, 140)
    private val exit = Stop("버스", StopKind.TRANSIT, LatLong(37.39, 127.01), 17400, 20, 120)
    private val low = Stop("평탄지", StopKind.FLAT, LatLong(37.482, 127.0), 9500, 10)
    private val trip = Journey(
        "서울시청", "수원시청", JourneyInput(1_800_000_000L, waterL = 4.0, people = 2, tent = true),
        listOf(origin, water.at, camp.at, exit.at),
        TerrainProfile(listOf(Sample(0, null), Sample(4000, 192.5), Sample(20000, 82.0)), listOf(low)),
        listOf(water, camp),
        Itinerary(
            listOf(
                Leg(0, 10000, 1_800_000_000, 1_801_000_000, null, 108, 2.4, camp,
                    listOf(low), listOf(water), null, false, true),
                Leg(10000, 20000, 1_886_400_000, 1_900_000_000, 1_902_000_000, 94, 1.7, null,
                    emptyList(), emptyList(), exit, true, false),
            ), 16000, 4000, 3.8, 7100, 20_000.0,
        ), 20000, 202,
    )

    private fun bytes(plan: Journey) = ByteArrayOutputStream().also { JourneyStore.write(it, listOf(plan)) }.toByteArray()

    @Test fun exportRemovesUnrelatedPersonalPinsButKeepsPublicFacilities() {
        val pins = listOf(camp.copy(kind = StopKind.SAVED), water.copy(kind = StopKind.UNVERIFIED_WATER))
        val local = trip.copy(stops = trip.stops + pins)
        assertEquals(trip, JourneyStore.forSharing(listOf(local), setOf(water.at)).single())
        assertEquals(4, local.stops.size)
    }

    @Test fun preservesRoutesStopsAndResourceAssumptionsWithoutOverwritingExistingPlans() {
        val plans = Priority.entries.map { trip.copy(input = trip.input.copy(priority = it)) }
        val saved = JourneyStore.save(folder.root, plans)
        assertEquals("서울시청 → 수원시청", JourneyStore.label(saved))
        assertEquals(plans, saved.inputStream().use { JourneyStore.read(it) })
        val other = JourneyStore.save(folder.root, listOf(trip.copy(origin = "산장")))
        assertTrue(other != saved)
        assertThrows(IllegalArgumentException::class.java) {
            JourneyStore.save(folder.root, listOf(trip.copy(path = listOf(origin, LatLong(Double.NaN, 127.0)))))
        }
        assertEquals(setOf(saved, other), folder.root.listFiles()!!.toSet())
    }

    @Test fun declinesDamagedFileAndInvalidFields() {
        val intact = bytes(trip)
        val corrupt = intact.clone()
        corrupt[corrupt.size - 8] = (corrupt[corrupt.size - 8].toInt() xor 1).toByte()
        for (damaged in listOf(corrupt, intact.copyOf(intact.size - 2), byteArrayOf(1, 2, 3))) {
            assertThrows(Exception::class.java) { JourneyStore.read(damaged.inputStream()) }
        }
        for (bad in listOf(
            trip.copy(input = trip.input.copy(speedKmh = Double.NaN)),
            trip.copy(plan = trip.plan.copy(days = listOf(trip.plan.days.first().copy(endM = 40_000)))),
        )) {
            assertThrows(IllegalArgumentException::class.java) { JourneyStore.read(bytes(bad).inputStream()) }
        }
    }
}
