package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GuideToxinsTest {
    private val json = File("src/main/assets/" + GuideToxins.ASSET).readText()
    private val ko = GuideToxins.parse(json, "ko")
    private val en = GuideToxins.parse(json, "en")

    @Test
    fun `학명이 속보다 먼저다`() {
        // Russula 속은 위장 독이지만 절구무당버섯아재비는 횡문근융해.
        assertTrue(ko.of("mushroom", "Russula subnigricans", "deadly", "")!!.symptoms.contains("횡문근융해"))
        assertTrue(ko.of("mushroom", "Russula emetica", "toxic", "")!!.symptoms.contains("구토"))
    }

    @Test
    fun `속과 무리로 찾는다`() {
        assertTrue(ko.of("plant_toxic", "Aconitum jaluense", "deadly", "")!!.toxin.startsWith("아코니틴"))
        assertTrue(en.of("snake", "Gloydius brevicaudus", "deadly", "")!!.toxin.startsWith("Pit viper"))
        assertNotNull(ko.of("hazard", "Vespa mandarinia", "review", "Vespidae"))
    }

    @Test
    fun `식용·무해·미상은 없고, 모르는 독종은 일반 안내`() {
        assertNull(ko.of("snake", "Elaphe dione", "harmless", ""))
        assertNull(ko.of("mushroom", "Amanita hemibapha", "edible", ""))
        assertNull(ko.of("mushroom", "Amanita sp", "unknown", ""))
        assertNull(ko.of("mushroom", "Trametes versicolor", "caution", ""))
        val generic = ko.of("mushroom", "Amanita volvata", "deadly", "")!!
        assertEquals("", generic.toxin)
        assertTrue(generic.aid.contains("119"))
    }

    @Test
    fun `모든 항목에 증상과 조치가 있다`() {
        listOf(ko, en).forEach { t ->
            listOf("Amanita virosa", "Taxus cuspidata", "Laticauda semifasciata", "Ginkgo biloba").forEach { sci ->
                val i = t.of("x", sci, "toxic", "")!!
                assertTrue(sci, i.symptoms.isNotBlank() && i.aid.isNotBlank())
            }
        }
    }
}
