package com.magicconch.survival.tools

import com.magicconch.survival.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SupplyMoreTest {
    private val day = 86_400_000L
    private val now = SupplyLogic.ymdToUtcMillis("2026-11-06")!! + 12 * 3_600_000L

    private fun s(id: String, name: String = id, qty: Double = 5.0, exp: String = "", cat: String = "식량", unit: String = DEFAULT_UNIT,
                  loc: String = "", perDay: Double = 0.0, min: Double = 0.0) =
        Supply(id, name, cat, qty, unit, min, exp, 0L, loc, perDay, "")

    // ---------- 계산 기준 ----------

    @Test fun effectivePeopleWeighsEachGroup() {
        val f = SupplyFormula(adults = 2, children = 1, infants = 1, elderly = 1, childW = 0.5, infantW = 0.25, elderW = 1.0)
        // 2 + 0.5 + 0.25 + 1
        assertEquals(3.75, f.effectivePeople, 1e-9)
        assertEquals(5, f.heads)
    }

    @Test fun daysUseEveryPartOfTheFormula() {
        val water = s("w", qty = 18.0, cat = "식수", perDay = 3.0)
        assertEquals(6.0, SupplyMath.daysOfSupply(water, SupplyFormula())!!, 1e-9)
        assertEquals(3.0, SupplyMath.daysOfSupply(water, SupplyFormula(adults = 2))!!, 1e-9)
        assertEquals(4.0, SupplyMath.daysOfSupply(water, SupplyFormula(factor = 1.5))!!, 1e-9)
        assertEquals(3.0, SupplyMath.daysOfSupply(water, SupplyFormula(catFactor = mapOf("식수" to 2.0)))!!, 1e-9)
        // 분류 배율은 그 분류에만 붙는다.
        assertEquals(6.0, SupplyMath.daysOfSupply(water, SupplyFormula(catFactor = mapOf("식량" to 2.0)))!!, 1e-9)
        assertEquals(4.8, SupplyMath.daysOfSupply(water, SupplyFormula(reservePct = 20))!!, 1e-9)
        assertNull(SupplyMath.daysOfSupply(s("x", qty = 9.0), SupplyFormula()))
    }

    @Test fun formulaSurvivesJsonAndFixesBadValues() {
        val f = SupplyFormula(2, 1, 0, 1, 0.6, 0.4, 0.9, 1.25, 10, 7, mapOf("식수" to 1.5))
        assertEquals(f, SupplyFormula.fromJson(f.toJson()))
        val bad = SupplyFormula(adults = 0, children = 0, factor = -1.0, reservePct = 200, targetDays = 0, childW = Double.NaN,
            catFactor = mapOf("식수" to 0.0)).sanitized()
        assertEquals(1, bad.adults)
        assertEquals(1.0, bad.factor, 0.0)
        assertEquals(90, bad.reservePct)
        assertEquals(1, bad.targetDays)
        assertEquals(0.7, bad.childW, 0.0)
        assertTrue(bad.catFactor.isEmpty())
    }

    @Test fun categoryDaysAddUpAndPutTheShortestFirst() {
        val f = SupplyFormula()
        val list = listOf(s("a", cat = "식수", qty = 6.0, perDay = 3.0), s("b", cat = "식수", qty = 3.0, perDay = 3.0),
            s("c", cat = "식량", qty = 3.0, perDay = 3.0), s("d", cat = "장비", qty = 1.0))
        val days = SupplyMath.categoryDays(list, f)
        assertEquals(listOf("식량" to 1.0, "식수" to 3.0), days)
    }

    @Test fun kitTargetScalesByKind() {
        val water = SupplyPreset(R.string.tl_sup_p_water, "식수", "L", 9.0, 3.0, KitScale.PERSON_DAYS)
        val blanket = SupplyPreset(R.string.tl_sup_p_blanket, "장비", recommend = 1.0, scale = KitScale.PERSON)
        val radio = SupplyPreset(R.string.tl_sup_p_radio, "장비", recommend = 1.0)
        val f = SupplyFormula(adults = 2, children = 2, childW = 0.5, targetDays = 7)
        // 9 L / 3일 × 7일 × 3명분
        assertEquals(63.0, SupplyMath.kitTarget(water, f), 0.0)
        assertEquals(4.0, SupplyMath.kitTarget(blanket, f), 0.0)
        assertEquals(1.0, SupplyMath.kitTarget(radio, f), 0.0)
        assertEquals(9.0, SupplyMath.kitTarget(water, SupplyFormula()), 0.0)
    }

    // ---------- 묶어 보기 ----------

    @Test fun sameNameAndUnitGroupInExpiryOrder() {
        val list = listOf(s("a", "생수", exp = "2027-05-01", unit = "L"), s("b", "생수 ", exp = "2026-12-01", unit = "L"),
            s("c", "생수", unit = "L"), s("d", "생수", unit = "병"), s("e", "라면"))
        val groups = SupplyView.group(list, now)
        assertEquals(3, groups.size)
        assertEquals(listOf("b", "a", "c"), groups[0].items.map { it.id })
        assertEquals(15.0, groups[0].total, 0.0)
        assertEquals("b", groups[0].fifo!!.id)
    }

    @Test fun fifoSkipsEmptyBatches() {
        val g = SupplyView.group(listOf(s("a", "물", qty = 0.0, exp = "2026-12-01"), s("b", "물", qty = 2.0, exp = "2027-01-01")), now)[0]
        assertEquals("b", g.fifo!!.id)
    }

    @Test fun byLocationPutsUnsetLast() {
        val list = listOf(s("a", loc = ""), s("b", loc = "차량"), s("c", loc = "집"), s("d", loc = "차량 "))
        val secs = SupplyView.byLocation(list)
        assertEquals(listOf("차량", "집", ""), secs.map { it.first })
        assertEquals(listOf("b", "d"), secs[0].second.map { it.id })
    }

    // ---------- 기록 ----------

    @Test fun quickTapsMergeIntoOneLine() {
        var log = emptyList<SupplyEvent>()
        fun e(at: Long, d: Double, after: Double, id: String = "a", k: SupplyEventKind = SupplyEventKind.USE) =
            SupplyEvent(at, id, "물", "L", k, d, after)
        log = SupplyMath.append(log, e(0, -1.0, 9.0))
        log = SupplyMath.append(log, e(10_000, -1.0, 8.0))
        assertEquals(1, log.size)
        assertEquals(-2.0, log[0].delta, 0.0)
        assertEquals(8.0, log[0].after, 0.0)
        log = SupplyMath.append(log, e(20_000, 1.0, 9.0, k = SupplyEventKind.REFILL))
        log = SupplyMath.append(log, e(200_000, -1.0, 8.0, k = SupplyEventKind.REFILL))
        assertEquals(3, log.size)
        val capped = (0 until 10).fold(emptyList<SupplyEvent>()) { acc, i -> SupplyMath.append(acc, e(i * 1000L, -1.0, 0.0, id = "x$i"), cap = 4) }
        assertEquals(listOf("x6", "x7", "x8", "x9"), capped.map { it.itemId })
    }

    @Test fun observedPerDayAveragesRecentUse() {
        val log = listOf(
            SupplyEvent(now - 20 * day, "a", "물", "L", SupplyEventKind.USE, -50.0, 0.0),
            SupplyEvent(now - 4 * day, "a", "물", "L", SupplyEventKind.USE, -6.0, 0.0),
            SupplyEvent(now - 1 * day, "a", "물", "L", SupplyEventKind.USE, -6.0, 0.0),
            SupplyEvent(now - 1 * day, "a", "물", "L", SupplyEventKind.REFILL, 10.0, 0.0),
            SupplyEvent(now - 1 * day, "b", "쌀", "개", SupplyEventKind.USE, -9.0, 0.0),
        )
        assertEquals(3.0, SupplyMath.observedPerDay(log, "a", now)!!, 1e-9)
        assertNull(SupplyMath.observedPerDay(log, "c", now))
    }

    // ---------- CSV ----------

    @Test fun csvRoundTripKeepsAwkwardText() {
        val list = listOf(s("a", "물, 2L \"생수\"", qty = 2.5, exp = "2027-01-02", unit = "L", loc = "집", perDay = 3.0, min = 1.0),
            s("b", "여러 줄\n메모", qty = 0.0))
        val back = SupplyCsv.decode(SupplyCsv.encode(list))
        assertEquals(0, back.skipped)
        assertEquals(list.map { it.copy(id = "") }, back.items)
    }

    @Test fun csvAcceptsKoreanHeadersReorderedAndSemicolons() {
        val text = "수량;이름;유통기한;단위\n3;통조림;2027/1/5;캔\n;라면;;\nabc;잘못;;\n;;;\n"
        val d = SupplyCsv.decode(text)
        assertEquals(listOf("통조림", "라면"), d.items.map { it.name })
        assertEquals("2027-01-05", d.items[0].expiry)
        assertEquals(3.0, d.items[0].qty, 0.0)
        assertEquals("캔", d.items[0].unit)
        assertEquals(0.0, d.items[1].qty, 0.0)
        assertEquals(1, d.skipped)
    }

    @Test fun csvWithoutHeaderUsesDefaultOrder() {
        val d = SupplyCsv.decode("생수,식수,9,L,,2027-02-30\n")
        assertEquals("생수", d.items[0].name)
        assertEquals("식수", d.items[0].category)
        // 없는 날짜는 비운다.
        assertEquals("", d.items[0].expiry)
    }

    @Test fun importPlanMatchesByNameUnitExpiryAndPlace() {
        val existing = listOf(s("a", "생수", qty = 5.0, unit = "L", exp = "2027-01-01", loc = "집"), s("b", "라면", qty = 2.0))
        val incoming = listOf(s("", "생수", qty = 3.0, unit = "L", exp = "2027-01-01", loc = "집"),
            s("", "생수", qty = 4.0, unit = "L", exp = "2028-01-01", loc = "집"), s("", "통조림", qty = 1.0))
        val over = SupplyCsv.plan(existing, incoming, SupplyCsv.Mode.OVERWRITE)
        assertEquals(listOf("a" to 3.0), over.update.map { it.id to it.qty })
        assertEquals(listOf("생수", "통조림"), over.add.map { it.name })
        val add = SupplyCsv.plan(existing, incoming, SupplyCsv.Mode.ADD_QTY)
        assertEquals(8.0, add.update[0].qty, 0.0)
    }

    @Test fun reimportingAnExportChangesNothing() {
        // 같은 물품이 두 곳에, 또 같은 곳에 두 묶음 있어도 줄마다 제자리로 돌아가 총량이 그대로다.
        val existing = listOf(s("a", "물", qty = 10.0, unit = "L", loc = "집"), s("b", "물", qty = 5.0, unit = "L", loc = "차"),
            s("c", "물", qty = 2.0, unit = "L", loc = "집"))
        val back = SupplyCsv.decode(SupplyCsv.encode(existing)).items
        val plan = SupplyCsv.plan(existing, back, SupplyCsv.Mode.OVERWRITE)
        assertTrue(plan.add.isEmpty())
        assertEquals(existing.map { it.id to it.qty }.toSet(), plan.update.map { it.id to it.qty }.toSet())
    }

    @Test fun quoteInsideACellIsJustAChar() {
        val rows = SupplyCsv.parse("name,qty\nTV 32\" 모니터,1\n라면,2\n")
        assertEquals(listOf(listOf("name", "qty"), listOf("TV 32\" 모니터", "1"), listOf("라면", "2")), rows)
    }

    @Test fun thousandsSeparatorIsNotADecimalPoint() {
        assertEquals(1000.0, SupplyCsv.parseQty("1,000")!!, 0.0)
        assertEquals(1234567.5, SupplyCsv.parseQty("1,234,567.5")!!, 0.0)
        assertEquals(1.5, SupplyCsv.parseQty("1,5")!!, 0.0)
        val d = SupplyCsv.decode("name,qty\n물,\"1,000\"\n")
        assertEquals(1000.0, d.items[0].qty, 0.0)
    }

    @Test fun koreanExcelCsvFallsBackToCp949() {
        val text = "이름,수량\n생수,3\n"
        val cp949 = text.toByteArray(java.nio.charset.Charset.forName("MS949"))
        assertEquals(text, SupplyCsv.decodeBytes(cp949))
        assertEquals(text, SupplyCsv.decodeBytes(text.toByteArray(Charsets.UTF_8)))
        assertEquals("생수", SupplyCsv.decode(SupplyCsv.decodeBytes(cp949)).items[0].name)
    }
}
