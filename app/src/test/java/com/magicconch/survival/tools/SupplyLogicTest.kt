package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SupplyLogicTest {
    private val day = 86_400_000L
    private val now = SupplyLogic.ymdToUtcMillis("2026-11-06")!! + 12 * 3_600_000L

    private fun s(id: String, name: String = id, qty: Double = 5.0, min: Double = 0.0, exp: String = "", cat: String = "식량",
                  loc: String = "", perDay: Double = 0.0, note: String = "") =
        Supply(id, name, cat, qty, DEFAULT_UNIT, min, exp, 0L, loc, perDay, note)

    @Test fun lowUsesThresholdOrZero() {
        assertTrue(SupplyLogic.isLow(s("a", qty = 0.0)))
        assertFalse(SupplyLogic.isLow(s("a", qty = 1.0)))
        assertTrue(SupplyLogic.isLow(s("a", qty = 3.0, min = 3.0)))
        assertFalse(SupplyLogic.isLow(s("a", qty = 4.0, min = 3.0)))
    }

    @Test fun expiringWindowFollowsTheChosenDays() {
        val item = s("a", exp = "2026-11-20")
        assertTrue(SupplyLogic.isExpiring(item, now))
        assertFalse(SupplyLogic.isExpiring(item, now, days = 7))
        assertTrue(SupplyLogic.isExpiring(item, now, days = 14))
        val list = listOf(item, s("b", exp = "2026-11-09"))
        assertEquals(listOf("b"), SupplyLogic.filter(list, null, SupplyStatus.EXPIRING, "", now, days = 7).map { it.id })
        assertEquals(listOf("b"), SupplyLogic.restock(list, now, days = 7).map { it.id })
        assertEquals(StockState.IN_STOCK, ChecklistLogic.state(item, now, days = 7))
        assertEquals(StockState.LOW, ChecklistLogic.state(item, now))
    }

    @Test fun daysOfSupplyNeedsDailyUse() {
        assertNull(SupplyLogic.daysOfSupply(s("a", qty = 9.0)))
        assertEquals(3.0, SupplyLogic.daysOfSupply(s("a", qty = 9.0, perDay = 3.0))!!, 1e-9)
    }

    @Test fun parseNumAcceptsCommaAndRejectsJunk() {
        assertEquals(1.5, SupplyLogic.parseNum("1,5")!!, 1e-9)
        assertEquals(2.0, SupplyLogic.parseNum(" 2 ")!!, 1e-9)
        assertNull(SupplyLogic.parseNum("1.2.3"))
        assertNull(SupplyLogic.parseNum(""))
        assertEquals("12.5", SupplyLogic.numInput("1a2.5L"))
    }

    @Test fun roundRemovesFloatNoise() {
        assertEquals(0.3, SupplyLogic.round(0.1 + 0.2), 0.0)
    }

    @Test fun searchMatchesNameLocationAndNote() {
        val list = listOf(s("a", "생수", loc = "비상가방"), s("b", "통조림", note = "참치"), s("c", "라면"))
        assertEquals(listOf("a"), SupplyLogic.filter(list, null, SupplyStatus.ALL, "가방", now).map { it.id })
        assertEquals(listOf("b"), SupplyLogic.filter(list, null, SupplyStatus.ALL, "참치", now).map { it.id })
        assertEquals(3, SupplyLogic.filter(list, null, SupplyStatus.ALL, "  ", now).size)
    }

    @Test fun statusAndCategoryFiltersCombine() {
        val list = listOf(
            s("low", qty = 0.0, cat = "식수"),
            s("exp", exp = "2026-11-20", cat = "식량"),
            s("ok", exp = "2027-11-20", cat = "식량"),
        )
        assertEquals(listOf("low"), SupplyLogic.filter(list, null, SupplyStatus.LOW, "", now).map { it.id })
        assertEquals(listOf("exp"), SupplyLogic.filter(list, null, SupplyStatus.EXPIRING, "", now).map { it.id })
        assertEquals(listOf("exp", "ok"), SupplyLogic.filter(list, "식량", SupplyStatus.ALL, "", now).map { it.id })
    }

    @Test fun expirySortPutsDatelessLast() {
        val list = listOf(s("none"), s("late", exp = "2027-01-01"), s("soon", exp = "2026-11-10"), s("gone", exp = "2026-10-01"))
        assertEquals(listOf("gone", "soon", "late", "none"), SupplyLogic.sort(list, SupplySort.EXPIRY, now).map { it.id })
    }

    @Test fun lowFirstThenExpiring() {
        val list = listOf(s("ok"), s("exp", exp = "2026-11-10"), s("low", qty = 0.0))
        assertEquals(listOf("low", "exp", "ok"), SupplyLogic.sort(list, SupplySort.LOW_FIRST, now).map { it.id })
    }

    @Test fun restockHasLowAndExpiringOnly() {
        val list = listOf(s("ok", exp = "2028-01-01"), s("low", qty = 1.0, min = 2.0), s("gone", exp = "2026-01-01"))
        assertEquals(listOf("low", "gone"), SupplyLogic.restock(list, now).map { it.id })
    }

    @Test fun findByNamePrefersExactThenContains() {
        val list = listOf(s("a", "생수 2L"), s("b", "생수"))
        assertEquals("b", SupplyLogic.findByName(list, "생수")!!.id)
        assertEquals("a", SupplyLogic.findByName(listOf(s("a", "생수 2L")), "생수")!!.id)
        assertNull(SupplyLogic.findByName(list, "라디오"))
        assertNull(SupplyLogic.findByName(list, " "))
    }

    @Test fun utcDateRoundTrip() {
        val ms = SupplyLogic.ymdToUtcMillis("2027-02-28")!!
        assertEquals("2027-02-28", SupplyLogic.utcMillisToYmd(ms))
        assertEquals("2027-03-01", SupplyLogic.utcMillisToYmd(ms + day))
        assertNull(SupplyLogic.ymdToUtcMillis("2027-02-30"))
    }

    @Test fun plusMonthsMovesCalendarMonth() {
        val base = java.util.Calendar.getInstance().apply { set(2026, 0, 15, 12, 0) }.timeInMillis
        assertEquals("2026-07-15", SupplyLogic.plusMonths(6, base))
        assertEquals("2028-01-15", SupplyLogic.plusMonths(24, base))
    }
}
