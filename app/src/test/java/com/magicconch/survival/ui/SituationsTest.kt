package com.magicconch.survival.ui

import com.magicconch.survival.kb.DisasterGuides
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class SituationsTest {
    private val kbIds: Set<String> = File("src/main/assets/kb").listFiles { f -> f.name.endsWith(".md") }!!
        .flatMap { it.readLines() }
        .filter { it.startsWith("@@ ") }
        .map { it.removePrefix("@@ ").substringBefore('|').trim() }
        .toSet()

    private val routes = Situations.all.flatMap { s -> s.sections.flatMap { it.entries } }.map { it.route }

    /** 잘못된 문서 id 는 위급할 때 "문서를 찾을 수 없음" 화면으로 이어진다. */
    @Test
    fun everyArticleEntryExistsInKnowledgeBase() {
        val missing = routes.filter { it.startsWith("article/") }.map { it.removePrefix("article/") }.filterNot { it in kbIds }
        assertEquals(emptyList<String>(), missing)
    }

    @Test
    fun everyDisasterGuideIsReachable() {
        val reachable = routes.filter { it.startsWith("guide/") }.map { it.removePrefix("guide/") }.toSet()
        assertEquals(DisasterGuides.all.map { it.id }.toSet(), reachable)
    }

    @Test
    fun homeButtonsAllHaveASituation() {
        assertEquals(setOf("injury", "disaster", "lost", "isolated"), Situations.all.map { it.id }.toSet())
    }
}
