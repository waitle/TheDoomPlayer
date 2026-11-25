package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SupplyUnitsTest {
    private fun s(name: String, qty: Double, unit: String, pack: Double = 0.0, cat: String = "식수", perDay: Double = 0.0) =
        Supply(name, name, cat, qty, unit, 0.0, "", 0L, "", perDay, "", pack)

    @Test fun convertsWithinKind() {
        assertEquals(500.0, SupplyUnits.convert(0.5, "L", "ml")!!, 1e-9)
        assertEquals(2.0, SupplyUnits.convert(2000.0, "ml", "l")!!, 1e-9)
        assertEquals(1.5, SupplyUnits.convert(1500.0, "g", "kg")!!, 1e-9)
        assertEquals(3.0, SupplyUnits.convert(3.0, "병", "병")!!, 1e-9)
        assertNull(SupplyUnits.convert(1.0, "L", "kg"))
        assertNull(SupplyUnits.convert(1.0, "병", "L"))
    }

    @Test fun prettyPicksReadableUnit() {
        assertEquals(500.0 to "ml", SupplyUnits.pretty(0.5, "L"))
        assertEquals(2.5 to "L", SupplyUnits.pretty(2500.0, "ml"))
        assertEquals(6.0 to "L", SupplyUnits.pretty(6.0, "리터"))
        assertEquals(0.0 to "L", SupplyUnits.pretty(0.0, "L"))
        assertEquals(3.0 to "병", SupplyUnits.pretty(3.0, "병"))
    }

    @Test fun readsSizeFromName() {
        assertEquals(500.0 to "ml", SupplyUnits.sizeIn("생수 500ml"))
        assertEquals(2.0 to "L", SupplyUnits.sizeIn("생수 2L"))
        assertEquals(1.5 to "L", SupplyUnits.sizeIn("물 1,5 l"))
        assertEquals(1000.0 to "ml", SupplyUnits.sizeIn("Water 1,000ml"))
        assertEquals(10.0 to "kg", SupplyUnits.sizeIn("쌀 10kg 포대"))
        assertNull(SupplyUnits.sizeIn("생수"))
        assertNull(SupplyUnits.sizeIn("5 lbs"))
        assertEquals(0.5, SupplyUnits.packFromName("생수 500ml", "L")!!, 1e-9)
    }

    @Test fun stepFollowsBottleSize() {
        // 500 ml 병과 2 L 병이 같은 '1' 이 되지 않는다.
        assertEquals(0.5, SupplyUnits.step(s("a", 6.0, "L", pack = 0.5)), 1e-9)
        assertEquals(2.0, SupplyUnits.step(s("b", 6.0, "L", pack = 2.0)), 1e-9)
        assertEquals(100.0, SupplyUnits.step(s("c", 900.0, "ml")), 1e-9)
        assertEquals(1.0, SupplyUnits.step(s("d", 3.0, "L")), 1e-9)
        assertEquals(1.0, SupplyUnits.step(s("e", 3.0, DEFAULT_UNIT)), 1e-9)
        assertEquals(12.0, SupplyUnits.packs(s("a", 6.0, "L", pack = 0.5))!!, 1e-9)
        assertNull(SupplyUnits.packs(s("d", 3.0, "L")))
    }

    @Test fun mixedBottleSizesAddUpForDays() {
        val small = s("생수 500ml", 6.0, "L", pack = 0.5, perDay = 3.0)
        val big = s("생수 2L", 12.0, "L", pack = 2.0, perDay = 3.0)
        val days = SupplyMath.categoryDays(listOf(small, big), SupplyFormula())
        assertEquals(6.0, days.single().second, 1e-9)
    }

    @Test fun kitCountsAllWaterInLitres() {
        val water = SUPPLY_PRESETS.first { it.category == "식수" }
        val items = listOf(s("생수 500ml", 4.0, "L", pack = 0.5), s("큰 물통", 3000.0, "ml"), s("라면", 5.0, DEFAULT_UNIT, cat = "식량"))
        val have = SupplyMath.kitHave(water, "생수", items)!!
        assertEquals(7.0, have, 1e-9)
        assertFalse(SupplyMath.kitEnough(water, have, SupplyFormula()))
        assertTrue(SupplyMath.kitEnough(water, 9.0, SupplyFormula()))
        assertNull(SupplyMath.kitHave(water, "생수", emptyList()))
    }

    @Test fun csvKeepsBottleSize() {
        val text = SupplyCsv.encode(listOf(s("생수 2L", 12.0, "L", pack = 2.0)))
        val back = SupplyCsv.decode(text).items.single()
        assertEquals(2.0, back.pack, 1e-9)
        assertEquals(12.0, back.qty, 1e-9)
        // 용량 열이 없는 예전 파일도 읽는다.
        assertEquals(0.0, SupplyCsv.decode("name,qty,unit\n물,3,L\n").items.single().pack, 0.0)
    }

    @Test fun fmtQtyShowsTwoDecimals() {
        assertEquals("0.25", fmtQty(0.25).replace(',', '.'))
        assertEquals("1.5", fmtQty(1.5).replace(',', '.'))
        assertEquals("3", fmtQty(3.0))
    }
}
