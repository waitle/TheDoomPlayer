package com.magicconch.survival.kb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GuideTranslationsTest {
    private fun load(dir: String): Map<String, Article> = File("src/main/assets/$dir").listFiles { f -> f.name.endsWith(".md") }!!
        .sortedBy { it.name }.flatMap { KnowledgeBase.parse(it.readText()) }.associateBy { it.id }

    private val ko = load("kb")
    private val en = load(GuideTranslations.DIR)

    @Test
    fun `번역은 원문에 있는 문서만 다룬다`() {
        assertEquals(emptySet<String>(), en.keys - ko.keys)
    }

    @Test
    fun `응급 문서는 모두 영어 번역이 있다`() {
        val emergency = ko.values.filter { it.emergency }.map { it.id }.toSet()
        assertTrue(emergency.isNotEmpty())
        assertEquals(emptySet<String>(), emergency - en.keys)
    }

    @Test
    fun `번역은 비어 있지 않고 원문의 절 수와 경고를 지킨다`() {
        en.values.forEach { t ->
            val src = ko.getValue(t.id)
            assertTrue(t.id, t.title.isNotBlank() && t.body.isNotBlank())
            assertEquals(t.id, src.body.lines().count { it.startsWith("## ") }, t.body.lines().count { it.startsWith("## ") })
            assertEquals(t.id, src.body.lines().count { it.startsWith("> ") }, t.body.lines().count { it.startsWith("> ") })
        }
    }

    @Test
    fun `한국어 화면은 원문을, 다른 언어는 번역이 있을 때만 번역을 보여 준다`() {
        val cpr = ko.getValue("cpr")
        assertSame(cpr, GuideTranslations.pick(cpr, "ko", en))
        val shown = GuideTranslations.pick(cpr, "ja", en)
        assertEquals(en.getValue("cpr").title, shown.title)
        assertEquals(en.getValue("cpr").body, shown.body)
        assertEquals(cpr.category, shown.category)
        assertTrue(shown.emergency)
        val untranslated = ko.values.first { it.id !in en.keys }
        assertSame(untranslated, GuideTranslations.pick(untranslated, "en", en))
    }
}
