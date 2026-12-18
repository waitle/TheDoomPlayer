package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class ResourceForecastTest {
    @Test fun identicalDefaultDurationForDashboardAndScenarioWithExpiredOrShortDatedLots() {
        val today = LocalDate.of(2026, 12, 16)
        val old = Supply("1", "즉석밥", "식량", 9.0, "개", 0.0, "2026-12-15", perDay = 3.0)
        val good = old.copy(id = "2", qty = 3.0, expiry = "2027-02-18")
        for ((expiry, expected) in listOf("2026-12-15" to 1.0, "2026-12-16" to 2.0)) {
            val list = listOf(good, old.copy(expiry = expiry))
            val result = ResourceForecast.stock(list, SupplyFormula(), 1.0, 1.0, today)
            assertEquals(expected, result.getValue("식량").days!!, 0.0)
            assertEquals(expected, SupplyMath.categoryDays(list, SupplyFormula(), today).single().second, 0.0)
        }
    }

    @Test fun scannedItemPreservesPackageCountAndLookupName() {
        val item = SupplyDraft("즉석밥 210g", "2027-12-01", 4).supply()!!
        assertEquals("즉석밥", SupplyUnits.baseName(item))
        assertEquals(4.0, SupplyUnits.packs(item)!!, 0.0)
        assertEquals(0.84, item.qty, 1e-9)
        assertEquals("kg", item.unit)
    }

    @Test fun scenarioStockRespectsQuantityReserveAndExcludesExpiredSupplies() {
        val today = LocalDate.of(2026, 12, 15)
        val water = Supply("1", "생수", "식수", 24.0, "L", 0.0, today.plusDays(2).toString(), perDay = 3.0)
        val missing = water.copy(id = "2", perDay = 0.0)
        val expired = water.copy(id = "3", expiry = today.minusDays(1).toString())
        val invalid = water.copy(id = "4", expiry = "unknown")
        val result = ResourceForecast.stock(listOf(water, missing, expired, invalid), SupplyFormula(reservePct = 25), 2.0, 1.5, today)
        assertEquals(ResourceForecast.Stock(2.0, 1, 2), result.getValue("식수"))
        assertEquals(ResourceForecast.Stock(null, 0, 0), result.getValue("식량"))
    }

    @Test fun earliestExpiryConsumedFirstAndTimeBudgetIsBounded() {
        val today = LocalDate.of(2026, 12, 15)
        val early = Supply("1", "water", "식수", 15.0, "L", 0.0, today.toString(), perDay = 3.0)
        val late = early.copy(id = "2", expiry = today.plusDays(3).toString())
        val unbounded = early.copy(id = "3", expiry = "")
        for (items in listOf(listOf(early, late, unbounded), listOf(unbounded, late, early))) {
            val estimate = ResourceForecast.stock(items, SupplyFormula(), 1.0, 1.0, today)
            assertEquals(ResourceForecast.Stock(9.0, 0, 0, 2), estimate.getValue("식수"))
        }
        val power = ResourceForecast.power(50, 2.0, 6.0, 6.0, null, 0.0, 0.7, 3.0, 12.0, 2.0, 5.0)
        assertEquals(50 * 24.0 / 108.0, power!!.remainingHours, 1e-9)
        assertNull(ResourceForecast.power(50, 2.0, 6.0, 20.0, null, 0.0, 0.7, mapHours = 5.0))
    }

    @Test fun changesInUsageAndStoredEnergyChangeDuration() {
        val phoneOnly = ResourceForecast.power(50, 2.0, 6.0, 6.0, null, 0.0, 0.7)!!
        assertEquals(50.0 / 3.0, phoneOnly.remainingHours, 1e-9)
        assertNull(phoneOnly.extraFullCharges)
        val withBank = ResourceForecast.power(50, 2.0, 6.0, 6.0, 15.0, 30.0, 0.75)!!
        assertEquals(200.0 / 3.0, withBank.remainingHours, 1e-9)
        assertEquals(1.5, withBank.extraFullCharges!!, 1e-9)
        assertNull(ResourceForecast.power(-1, 2.0, 6.0, 6.0, 15.0, 30.0, 0.75))
    }
}
