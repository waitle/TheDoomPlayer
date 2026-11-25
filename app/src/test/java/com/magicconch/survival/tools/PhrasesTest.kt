package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PhrasesTest {
    private val book = PhraseBook.parse(File("src/main/assets/${PhraseBook.ASSET}").readText())

    /** 고른 언어에 문장이 빠지면 영어로 대신 나와, 상대가 못 읽는다. */
    @Test
    fun everyPhraseHasEveryLanguage() {
        val codes = book.langs.map { it.code }.toSet()
        book.phrases.forEach { p ->
            assertEquals(p.id, codes, p.text.keys)
            p.text.forEach { (l, s) -> assertTrue("${p.id}/$l blank", s.isNotBlank()) }
        }
    }

    /** 앱이 지원하는 12개 언어는 모두 문장 언어에도 있어야 내 언어 쪽 문장이 보인다. */
    @Test
    fun coversAppLanguages() {
        val codes = book.langs.map { it.code }.toSet()
        listOf("en", "ko", "zh", "ja", "es", "fr", "ru", "uk", "ar", "fa", "he", "tr").forEach { assertTrue(it, it in codes) }
    }

    @Test
    fun idsAreUniqueAndCategoriesKnown() {
        assertEquals(book.phrases.size, book.phrases.map { it.id }.toSet().size)
        assertTrue(book.categories.all { it in setOf("urgent", "medical", "needs", "talk") })
    }
}
