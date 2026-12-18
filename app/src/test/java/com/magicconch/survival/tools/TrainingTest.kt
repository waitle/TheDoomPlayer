package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TrainingTest {
    private val kbIds: Set<String> = File("src/main/assets/kb").listFiles { f -> f.name.endsWith(".md") }!!
        .flatMap { it.readLines() }
        .filter { it.startsWith("@@ ") }
        .map { it.removePrefix("@@ ").substringBefore('|').trim() }
        .toSet()

    private val banks: Map<String, List<TrainingModule>> = File("src/main/assets/training").listFiles { f -> f.name.endsWith(".json") }!!
        .associate { it.nameWithoutExtension to TrainingBank.parse(it.readText()) }

    @Test
    fun englishAndKoreanExist() {
        assertTrue("en" in banks)
        assertTrue("ko" in banks)
    }

    @Test
    fun scenariosUseAvailableQuestionsAndKeepScoresIndependentOfStepOrder() {
        assertEquals(DrillScenario.entries.size, DrillScenario.entries.map { it.resultKey }.distinct().size)
        assertEquals(DrillResult.KEY, DrillScenario.OUTAGE.resultKey)
        for (scenario in DrillScenario.entries) {
            assertEquals(scenario.steps.size, scenario.steps.distinct().size)
            assertEquals(scenario.questionId != null, DrillStep.DECISION in scenario.steps)
            if (scenario.questionId != null) banks.forEach { (lang, modules) ->
                assertEquals(lang, 1, modules.flatMap { it.questions }.count { it.id == scenario.questionId })
            }
            for ((i, step) in scenario.steps.withIndex()) {
                val result = DrillResult(scenario.correctStepMask(i), 10L)
                assertTrue(result.did(step))
                assertEquals(1, result.count)
            }
        }
    }

    @Test
    fun nonFoodOrDepletedOrExpiredStockCannotCompleteDrinkAndFoodCheck() {
        val food = Supply("a", "Rice", "식량", 4.0, "개", 0.0, "")
        val missing = listOf(food.copy(category = "장비"), food.copy(qty = 0.0), food.copy(expiry = "2001-01-01"))
        val now = 1_800_000_000_000L
        assertNull(drillStock(missing, now))
        assertEquals(food, drillStock(missing + food, now))
    }

    /** 언어마다 같은 문제·같은 정답 번호여야 번역이 뜻을 바꾸지 않았음을 확인할 수 있다. */
    @Test
    fun everyLanguageHasSameStructureAsEnglish() {
        val en = banks.getValue("en")
        banks.forEach { (lang, mods) ->
            assertEquals(lang, en.map { it.id }, mods.map { it.id })
            en.zip(mods).forEach { (a, b) ->
                assertEquals("$lang/${a.id}", a.questions.map { it.id }, b.questions.map { it.id })
                a.questions.zip(b.questions).forEach { (qa, qb) ->
                    assertEquals("$lang/${qa.id} answer", qa.answer, qb.answer)
                    assertEquals("$lang/${qa.id} options", qa.options.size, qb.options.size)
                    assertEquals("$lang/${qa.id} article", qa.article, qb.article)
                }
            }
        }
    }

    @Test
    fun questionsAreWellFormed() {
        banks.forEach { (lang, mods) ->
            val ids = mods.flatMap { m -> m.questions.map { it.id } }
            assertEquals("$lang duplicate ids", ids.size, ids.toSet().size)
            mods.flatMap { it.questions }.forEach { q ->
                assertTrue("$lang/${q.id}", q.options.size in 2..5)
                assertTrue("$lang/${q.id}", q.answer in q.options.indices)
                assertTrue("$lang/${q.id}", q.question.isNotBlank() && q.explain.isNotBlank())
                assertEquals("$lang/${q.id} duplicate options", q.options.size, q.options.toSet().size)
            }
        }
    }

    /** 해설의 "가이드 열기"가 없는 문서로 가면 안 된다. */
    @Test
    fun everyArticleExists() {
        val missing = banks.values.flatten().flatMap { it.questions }.mapNotNull { it.article }.filterNot { it in kbIds }.toSet()
        assertTrue("missing: $missing", missing.isEmpty())
    }

    @Test
    fun sessionShufflesButKeepsCorrectAnswer() {
        val qs = banks.getValue("en").flatMap { it.questions }
        val s = TrainingSession(qs, 10, 42L)
        assertEquals(10, s.items.size)
        var right = 0
        while (!s.finished) {
            val item = s.current!!
            assertEquals(item.q.options[item.q.answer], item.option(item.correctSlot))
            assertTrue(s.choose(item.correctSlot)!!)
            assertNull("second choice is ignored", s.choose(0))
            right++
            s.next()
        }
        assertEquals(right, s.score)
        assertTrue(s.wrong().isEmpty())
    }

    @Test
    fun wrongAnswersAreListed() {
        val qs = banks.getValue("en").flatMap { it.questions }
        val s = TrainingSession(qs, 3, 7L)
        val first = s.current!!
        val wrongSlot = (first.correctSlot + 1) % first.order.size
        assertFalse(s.choose(wrongSlot)!!)
        s.next()
        while (!s.finished) { s.choose(s.current!!.correctSlot); s.next() }
        assertEquals(2, s.score)
        assertEquals(listOf(first.q), s.wrong())
    }

    @Test
    fun nextWithoutAnswerDoesNotSkip() {
        val s = TrainingSession(banks.getValue("en").flatMap { it.questions }, 5, 1L)
        s.next()
        assertEquals(0, s.index)
    }
}
