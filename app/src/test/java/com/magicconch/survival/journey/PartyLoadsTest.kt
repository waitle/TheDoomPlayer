package com.magicconch.survival.journey

import com.magicconch.survival.tools.Supply
import com.magicconch.survival.tools.SupplyFormula
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class PartyLoadsTest {
    private val members = listOf(Walker("A", 4.5, 8.0, 1.0), Walker("B", 2.5, 4.0, 2.0))
    private val water = Supply("bottle", "생수", "식수", 4000.0, "ml", 0.0, "", perDay = 3000.0, pack = 500.0)
    private val rice = Supply("meal", "즉석밥", "식량", 12.0, "개", 0.0, "", perDay = 3.0)
    private val day = LocalDate.of(2026, 12, 16)

    @Test fun quantitiesAndCapacityAreConservedAcrossWalkers() {
        val result = requireNotNull(packJourney(
            JourneyInput(0, capacityL = 6.0), members,
            listOf(PackItem(water, requireNotNull(PackItem.defaultMass(water))), PackItem(rice, 0.2),
                PackItem(rice.copy(id = "expired", expiry = "2026-12-15"), 0.2)),
            SupplyFormula(reservePct = 25), day, 48.0,
        ))
        assertEquals(2.5, result.input.speedKmh, 0.001)
        assertEquals(1, result.filteredCount)
        assertEquals(3.0, requireNotNull(result.input.waterL), 0.001)
        assertEquals(6.0, result.input.waterLPerDay, 0.001)
        assertEquals(1.5, requireNotNull(result.input.foodDays), 0.001)
        assertEquals(9.4, result.loads.sumOf { it.kg }, 0.001)
        assertEquals(result.loads.maxOf { it.kg }, result.input.packKg, 0.001)
        result.loads.forEachIndexed { i, pack -> assertTrue(pack.kg <= members[i].limit + 1e-8) }
        val bottles = result.loads.flatMap { it.items }.filter { it.id == "bottle" }
        assertEquals(4000.0, bottles.sumOf { it.qty }, 0.001)
        assertTrue(bottles.all { it.qty % 500.0 == 0.0 })
    }

    @Test fun oneSealedPackCannotBeSpreadAcrossMultipleInsufficientBags() {
        val group = List(3) { Walker("x", 4.0, 1.0, 0.0) }
        assertNull(PartyLoads.distribute(group, listOf(PackItem(water.copy(qty = 2000.0, pack = 2000.0), 0.001))))
        val split = PartyLoads.distribute(group, listOf(PackItem(water.copy(qty = 2000.0, pack = 0.0), 0.001)))
        assertEquals(2.0, requireNotNull(split).sumOf { it.kg }, 0.001)
        assertNull(PartyLoads.distribute(group, listOf(PackItem(rice, Double.NaN))))
    }

    @Test fun localDraftKeepsAllEditsAndDefaultsOnDamage() {
        val profile = PartyProfile(members, mapOf("meal" to "3"), mapOf("meal" to "0.2"), "room", "32", "18")
        assertEquals(profile, PartyProfile.initial(JourneyInput(0), profile.encode()))
        assertEquals(1, PartyProfile.initial(JourneyInput(0), "{").walkers.size)
    }
}
