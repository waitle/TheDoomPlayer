package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SupplyLabelReaderTest {
    @Test fun favorsAProductNameAndIgnoresManufacturingDate() {
        val result = SupplyLabelReader.read("제조일 2026.04.08\n자연의 맛\n제품명: 제주 햇쌀밥\n소비기한: 2027년 2월 9일까지")
        assertEquals("제주 햇쌀밥", result.names.first())
        assertEquals(listOf(LocalDate.of(2027, 2, 9)), result.expiries)
    }

    @Test fun returnsLegibleExpiryOptionsWithoutChoosingBetweenThem() {
        val result = SupplyLabelReader.read("OAT BITES\nBEST BEFORE\n20270209\nEXP. 2027-03-20")
        assertEquals(listOf(LocalDate.of(2027, 2, 9), LocalDate.of(2027, 3, 20)), result.expiries)
    }

    @Test fun doesNotInferFromBatchCodeOrAnImpossibleOrAmbiguousDate() {
        val result = SupplyLabelReader.read("LOT 20270201\n제조연월일 2026.01.01\n소비기한: 2027-02-31\nEXP 04/10/2027")
        assertTrue(result.names.isEmpty())
        assertTrue(result.expiries.isEmpty())
    }
}
