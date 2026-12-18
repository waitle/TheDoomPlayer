package com.magicconch.survival.journey

import com.magicconch.survival.map.LatLong
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ItineraryTest {
    private val date = LocalDate.of(2026, 3, 20)
    private fun at(hour: Int) = date.atTime(hour, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val longitude = date.atTime(12, 0).atZone(ZoneId.systemDefault()).offset.totalSeconds / 240.0
    private val path = listOf(LatLong(0.0, longitude), LatLong(0.4, longitude))
    private val group = JourneyInput(at(8), restMinPerHour = 0, waterLPerDay = 4.0, waterL = 4.0, capacityL = 4.0)

    private fun stop(m: Int, kind: StopKind, detour: Int? = 0) =
        Stop(kind.name, kind, LatLong(m / 111_000.0, longitude), m, 0, detour)

    private fun plan(
        distance: Int, stops: List<Stop> = emptyList(), input: JourneyInput = group,
        climb: Int = 0, samples: List<Sample> = emptyList(),
    ) = ItineraryPlanner.plan(input, path, TerrainProfile(samples), stops, distance, climb)

    @Test fun stagesStayContinuousAndIncludeSideTrips() {
        val lodging = stop(19_000, StopKind.LODGING, 2_000)
        val camp = stop(18_000, StopKind.CAMP)
        val stations = listOf(lodging, camp, stop(19_500, StopKind.LODGING, 1_100), stop(11_000, StopKind.TRANSIT))
        val days = plan(38_000, stations).days
        assertEquals(2, days.size)
        assertEquals(lodging, days.first().camp)
        assertEquals(StopKind.TRANSIT, days.first().exit?.kind)
        assertEquals(at(13), days.first().arrival)
        assertTrue(days.first().alternates.isEmpty())
        assertEquals(days.first().endM, days.last().startM)
        assertEquals(38_000, days.last().endM)
        assertNull(days.last().camp)
        assertTrue(days.last().arrival - days.last().departure > 5 * 3_600_000L)
        val withTent = plan(38_000, stations, group.copy(tent = true)).days.first()
        assertTrue(camp == withTent.camp || camp in withTent.alternates)
        assertNull(plan(38_000, listOf(stop(18_000, StopKind.FLAT), camp)).days.first().camp)
    }

    @Test fun onlyMappedDrinkingSitesCanReduceWaterGap() {
        val taps = listOf(stop(2000, StopKind.WATER), stop(4000, StopKind.UNVERIFIED_WATER),
            stop(7000, StopKind.SHOP), stop(8500, StopKind.WATER, -1), stop(13000, StopKind.WATER))
        val options = group.copy(waterL = 0.1, capacityL = 1.5)
        val route = plan(16_000, taps, options)
        assertEquals(11_000, route.longestGapM)
        assertEquals(2000, route.gapStartM)
        assertEquals(1.375, route.requiredWaterL, 1e-6)
        assertEquals(2.0, route.days.single().waterL, 1e-6)
        assertTrue(route.days.single().waterShort)
        assertFalse(plan(16_000, taps, options.copy(waterL = 0.5)).days.single().waterShort)
        assertTrue(plan(16_000, taps, options.copy(waterL = 1.0, capacityL = 1.0)).days.single().waterShort)
        assertEquals(16_000, plan(16_000).longestGapM)
    }

    @Test fun considersTheReturnTripToTheTrailWhenChoosingAnOvernight() {
        val near = stop(18_900, StopKind.LODGING)
        val better = stop(19_800, StopKind.LODGING, 400)
        val plan = plan(39_000, listOf(near, better), group.copy(priority = Priority.EASY))
        assertEquals(2, plan.days.size)
        assertEquals(better, plan.days.first().camp)
        assertTrue(near in plan.days.first().alternates)
    }

    @Test fun climbAndPackReduceRangeAndDaylightLimitsWalking() {
        val flat = plan(20_000).days.single()
        val heavy = plan(20_000, input = group.copy(packKg = 20.0), climb = 600).days.single()
        assertTrue(heavy.arrival > flat.arrival)
        assertEquals(600, heavy.ascentM)
        val dusk = plan(20_000, input = group.copy(startMillis = at(16))).days.first()
        assertTrue(dusk.daylightShort)
        assertTrue(dusk.arrival + group.sunsetBufferMin * 60_000L <= dusk.sunset!!)
        val evening = plan(10_000, input = group.copy(startMillis = at(21)))
        assertTrue(evening.days.first().departure > at(23))
        assertEquals(0, evening.roundTripM)
    }

    @Test fun returnDistanceIsLimitedByWaterFoodBatteryAndDaylight() {
        fun range(input: JourneyInput) = plan(24_000, input = input).roundTripM
        assertEquals(10_000, range(group))
        assertEquals(4000, range(group.copy(waterL = 1.0)))
        assertEquals(4000, range(group.copy(foodDays = 0.25)))
        assertEquals(2000, range(group.copy(batteryHours = 1.0)))
        assertEquals(0, range(group.copy(waterL = 0.0)))
    }

    @Test fun incompleteProfileAndPolarNightDoNotInventSafeStops() {
        val options = group.copy(startMillis = LocalDate.of(2026, 12, 20).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli())
        val polar = ItineraryPlanner.plan(options, listOf(LatLong(81.0, 10.0), LatLong(81.0, 10.3)),
            TerrainProfile(emptyList()), emptyList(), 1000, 30)
        assertTrue(polar.days.isEmpty())
        assertTrue(polar.score.isFinite())
        val profile = listOf(Sample(0, null), Sample(12_000, null), Sample(24_000, null))
        val route = plan(24_000, climb = 450, samples = profile)
        assertEquals(450, route.days.sumOf { it.ascentM })
        assertTrue(route.days.last().waterShort)
        assertNull(route.days.first().camp)
    }
}
