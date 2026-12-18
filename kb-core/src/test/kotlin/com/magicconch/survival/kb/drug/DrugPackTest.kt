package com.magicconch.survival.kb.drug

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class DrugPackTest {
    private lateinit var file: File
    private lateinit var store: DrugStore

    private val leaflet = DrugLeaflet(efficacy = "감염증", usage = "1일 2회", precautions = "경고\n\n주의", sideEffects = "구역", source = DrugLeaflet.PERMIT)
    private val merged = DrugRecord("1", "바이독시정(독시사이클린수화물)", "Bydoxy Tab.", "메디카코리아", "Doxycycline Hydrate", "전문의약품", "정상", "나정", "원형", listOf("초록"), printFront = "MKDC", leaflet = leaflet)
    private val split = DrugRecord("2", "분리각인정", maker = "가나제약", rx = "일반의약품", shape = "타원형", colors = listOf("하양", "투명"), printFront = "QW", printBack = "ZX", leaflet = DrugLeaflet())
    private val sameIngredient = DrugRecord("3", "영풍독시사이클린정", maker = "영풍제약", ingredient = "Doxycycline Hydrate", rx = "전문의약품", shape = "원형", colors = listOf("노랑"), printFront = "YPH")
    private val markOnly = DrugRecord("4", "그림각인정", rx = "전문,희귀", shape = "원형", printFront = "마크", printBack = "분할선")
    private val zero = DrugRecord("5", "영오정", rx = "일반(안전상비)", printFront = "O1L")
    private val spaced = DrugRecord("6", "띄어쓰기정", printFront = "KP PEB    75")

    @Before
    fun setUp() {
        file = File.createTempFile("drug", ".drugpack").also { it.delete() }
        val conn = BundledSQLiteDriver().open(file.path)
        DrugPackBuilder(conn, "약", "식약처", "2026-11-09").use { b ->
            listOf(merged, split, sameIngredient, markOnly, zero, spaced).forEach { assertTrue(b.add(it)) }
            assertFalse("exact duplicate row is skipped", b.add(merged))
            assertEquals(6L, b.finish())
        }
        conn.close()
        store = DrugStore(BundledSQLiteDriver().open(file.path))
    }

    @After
    fun tearDown() {
        store.close()
        file.delete()
    }

    private fun names(q: String, f: DrugFilter = DrugFilter()) = store.search(q, f).map { it.drug.itemSeq }

    @Test
    fun opensTheExactSavedSearchResultByItemSequence() {
        assertEquals(store.search("MKDC").single().drug, store.byItemSeq("1"))
        assertNull(store.byItemSeq("99"))
    }

    @Test
    fun normalizesWhatPeopleType() {
        for (q in listOf("MKDC", "mkdc", "MK DC", "mk-dc")) assertEquals(q, listOf("1"), names(q))
        assertEquals(DrugMatch.IMPRINT_EXACT, store.search("mk dc").first().match)
    }

    @Test
    fun findsEitherSideAndBothOrders() {
        for (q in listOf("QW", "ZX", "QWZX", "ZXQW", "QW ZX")) assertEquals(q, listOf("2"), names(q))
    }

    @Test
    fun prefixWhileTyping() {
        val hit = store.search("MKD").single()
        assertEquals("1", hit.drug.itemSeq)
        assertEquals(DrugMatch.IMPRINT_PREFIX, hit.match)
    }

    @Test
    fun partOfMergedImprintIsFound() {
        val hit = store.search("DC").single()
        assertEquals("1", hit.drug.itemSeq)
        assertEquals(DrugMatch.IMPRINT_PARTIAL, hit.match)
    }

    @Test
    fun confusableLettersMatchButRankBelowExact() {
        val hit = store.search("011").single()
        assertEquals("5", hit.drug.itemSeq)
        assertEquals(DrugMatch.IMPRINT_SIMILAR, hit.match)
    }

    @Test
    fun wordsInsideAnImprintMatch() {
        assertEquals(listOf("6"), names("PEB"))
        assertEquals(listOf("6"), names("75"))
    }

    @Test
    fun graphicMarkersAreNotImprintText() {
        assertTrue(names("마크").isEmpty())
        assertTrue(names("분할선").isEmpty())
    }

    @Test
    fun searchesNameIngredientAndMaker() {
        assertEquals(listOf("1"), names("바이독시"))
        assertEquals(listOf("1"), names("bydoxy"))
        assertEquals(setOf("1", "3"), names("doxycycline").toSet())
        assertEquals(listOf("3"), names("영풍제약"))
        assertEquals(DrugMatch.TEXT, store.search("바이독시").single().match)
    }

    @Test
    fun filtersNarrowResults() {
        assertEquals(setOf("1", "3", "4"), names("", DrugFilter(RxFilter.RX)).toSet())
        assertEquals(setOf("2", "5"), names("", DrugFilter(RxFilter.OTC)).toSet())
        assertEquals(setOf("1", "3", "4"), names("", DrugFilter(shape = "원형")).toSet())
        assertEquals(listOf("2"), names("", DrugFilter(color = "투명")))
        assertTrue(names("MKDC", DrugFilter(RxFilter.OTC)).isEmpty())
    }

    @Test
    fun blankSearchIsEmpty() = assertTrue(names("  - ").isEmpty())

    @Test
    fun sameIngredientExcludesItselfAndBlank() {
        val drug = store.search("MKDC").single().drug
        assertEquals(listOf("3"), store.sameIngredient(drug).map { it.itemSeq })
        assertTrue(store.sameIngredient(store.search("QW").single().drug).isEmpty())
    }

    @Test
    fun readsPackInfo() = assertEquals(DrugPackInfo("약", "식약처", "2026-11-09", 6), store.info)

    @Test
    fun colorsSurviveRoundTrip() = assertEquals(listOf("하양", "투명"), store.search("QW").single().drug.colors)

    @Test
    fun leafletRoundTrips() {
        assertTrue(store.hasLeaflets)
        assertEquals(leaflet, store.leaflet("1"))
        assertNull("empty leaflet is not stored", store.leaflet("2"))
        assertNull(store.leaflet("없는코드"))
    }

    @Test
    fun readsVersionOnePackWithoutLeaflets() {
        store.close()
        BundledSQLiteDriver().open(file.path).let { c ->
            c.prepare("DROP TABLE leaflets").use { it.step() }
            c.prepare("UPDATE meta SET value = '1' WHERE key = 'format'").use { it.step() }
            c.close()
        }
        store = DrugStore(BundledSQLiteDriver().open(file.path))
        assertFalse(store.hasLeaflets)
        assertNull(store.leaflet("1"))
        assertEquals(listOf("1"), names("MKDC"))
    }

    @Test
    fun rejectsNewerFormat() {
        BundledSQLiteDriver().open(file.path).let { c ->
            c.prepare("UPDATE meta SET value = '${DrugFormat.VERSION + 1}' WHERE key = 'format'").use { it.step() }
            c.close()
        }
        val conn = BundledSQLiteDriver().open(file.path)
        try {
            assertTrue(runCatching { DrugStore(conn) }.exceptionOrNull() is DrugFormatException)
        } finally {
            conn.close()
        }
    }
}
