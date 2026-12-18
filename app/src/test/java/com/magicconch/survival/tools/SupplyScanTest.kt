package com.magicconch.survival.tools

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class SupplyScanTest {
    private val today = LocalDate.of(2026, 12, 15)
    private val sample = "제품명 생수 500ml\n수량 6병\n소비기한 2027-04-05\n제품명 즉석밥 210g\n수량 4개\n소비기한 2027-02-01"

    @Test fun savesOnlyDistinctReadableProductsWithExplicitCountsAndTheirOwnDates() {
        val batch = SupplyScan.parse(sample, 95, emptyList(), today)
        assertTrue(batch.automatic)
        val water = requireNotNull(batch.rows[0].supply())
        val rice = requireNotNull(batch.rows[1].supply())
        assertEquals("식수", water.category)
        assertEquals("2027-04-05", water.expiry)
        assertEquals(3.0, water.qty, 0.0001)
        assertEquals(3.0, water.perDay, 0.0001)
        assertEquals("2027-02-01", rice.expiry)
        assertEquals("식량", rice.category)
        assertEquals(0.84, rice.qty, 0.0001)
        assertEquals(0.63, rice.perDay, 0.0001)
        assertFalse(SupplyScan.parse(sample, 95, listOf(water), today).automatic)
        assertFalse(SupplyScan.parse(sample, 84, emptyList(), today).automatic)
        val repeated = SupplyScan.parse("$sample\n$sample", 95, emptyList(), today)
        assertFalse(repeated.automatic)
        assertEquals(2, repeated.rows.size)
    }

    @Test fun allowsEditingUncertainQuantitiesAndDoesNotCountManufactureDatesOrPackWeights() {
        val batch = SupplyScan.parse("제품명 즉석밥 210g\n제조일 2026-12-14\nName: Oat Bites\nQTY: 4\nEXP. 2027-03-02", 97, emptyList(), today)
        assertFalse(batch.automatic)
        assertNull(batch.rows.first().count)
        assertEquals("", batch.rows.first().expiry)
        assertEquals(4, batch.rows.last().count)
        assertEquals("2027-03-02", batch.rows.last().expiry)
        val receipt = SupplyScan.parse("생수 500ml × 6\nInstant rice 3pcs", 99, emptyList(), today)
        assertEquals(listOf(6, 3), receipt.rows.map { it.count })
        assertFalse(receipt.automatic)
        val unpacked = "OAT BITES\nQTY: 4\nEXP 2027-12-14"
        assertEquals(listOf("OAT BITES"), SupplyLabelReader.read(unpacked).names)
        assertEquals(4, SupplyScan.parse(unpacked, 99, emptyList(), today).rows.single().count)
    }
}
