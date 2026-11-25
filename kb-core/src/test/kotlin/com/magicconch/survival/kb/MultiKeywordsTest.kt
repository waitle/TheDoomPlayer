package com.magicconch.survival.kb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiKeywordsTest {
    private fun id(q: String) = Triage.detect(q, "en")?.articleId

    @Test fun triageInEveryLanguage() {
        val cases = mapOf(
            "he is not breathing" to "cpr",
            "他没有呼吸" to "cpr",
            "息をしていない" to "cpr",
            "no respira y está inconsciente" to "cpr",
            "il ne respire plus" to "cpr",
            "он не дышит" to "cpr",
            "він не дихає" to "cpr",
            "لا يتنفس" to "cpr",
            "بیهوش شده" to "cpr",
            "הוא לא נושם" to "cpr",
            "nefes almıyor" to "cpr",
            "my son is choking" to "choking",
            "ребёнок подавился" to "choking",
            "bleeding heavily from the leg" to "bleeding",
            "сильное кровотечение" to "bleeding",
            "anaphylaxis after a bee sting" to "anaphylaxis",
            "he is drowning in the river" to "drowning",
            "ребёнок тонет" to "drowning",
            "I think she has a stroke, slurred speech" to "stroke-heart",
            "ağız eğri" to "stroke-heart",
        )
        for ((q, expected) in cases) assertEquals(q, expected, id(q))
    }

    @Test fun wordsThatOnlyContainAKeywordShowNoCard() {
        for (q in listOf("the building collapsed", "the bridge has collapsed", "سعر البترول", "التأقلم مع البرد", "אני בטבע")) assertNull(q, id(q))
        assertEquals("cpr", id("he collapsed"))
        assertEquals("bleeding", id("بتر الساق"))
        assertEquals("anaphylaxis", id("هذا تأق"))
        assertEquals("drowning", id("הילד טובע"))
        assertEquals("drowning", id("הילד טבע"))
        assertEquals("drowning", id("הם טבעו"))
    }

    @Test fun headlineFollowsLanguage() {
        val en = Triage.detect("not breathing", "en")!!
        val tr = Triage.detect("not breathing", "tr")!!
        val ko = Triage.detect("숨을 안 쉬어요", "ko")!!
        assertTrue(en.headline.startsWith("If not breathing"))
        assertTrue(tr.headline.startsWith("Nefes"))
        assertTrue(ko.headline.contains("119"))
        assertEquals("cpr", ko.articleId)
        // 한국어로 물어도 UI 언어가 영어면 카드 문구는 영어
        assertTrue(Triage.detect("숨을 안 쉬어요", "en")!!.headline.startsWith("If not breathing"))
    }

    @Test fun noFalsePositives() {
        for (q in listOf("hello, how are you?", "what is the weather", "heat stroke prevention", "keystroke logging", "doğum günün kutlu olsun", "hola amigo")) {
            assertNull(q, id(q))
        }
        // 불 피우기 질문은 화재가 아니다
        assertFalse(Synonyms.isRealFire("how do I make a fire"))
    }

    @Test fun synonymsAppendKoreanTerms() {
        assertTrue(Synonyms.expand("someone is choking").contains("하임리히"))
        assertTrue(Synonyms.expand("我迷路了").contains("조난"))
        assertTrue(Synonyms.matches("tengo un terremoto"))
        assertTrue(Synonyms.isRealFire("the house is on fire"))
        assertEquals("hello", Synonyms.expand("hello"))
    }

    @Test fun everyHeadlineLanguagePresent() {
        for (id in listOf("cpr", "choking", "bleeding", "anaphylaxis", "drowning", "stroke-heart")) {
            for (lang in listOf("en", "zh", "ja", "es", "fr", "ru", "uk", "ar", "fa", "he", "tr")) {
                assertNotNull("$id/$lang", MultiKeywords.headline(id, lang))
            }
        }
    }
}
