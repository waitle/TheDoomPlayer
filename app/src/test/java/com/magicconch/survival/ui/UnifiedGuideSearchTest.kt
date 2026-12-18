package com.magicconch.survival.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UnifiedGuideSearchTest {
    @Test fun outageFindsRelevantStockAndToolsOnlyForMatchingSituations() {
        val outage = SearchScenario.match("정전", emptyList())!!
        assertEquals(true, outage.relatedItem("캠핑 랜턴", emptyList()))
        assertEquals(true, outage.relatedItem("비상 손전등", listOf("손전등")))
        assertEquals(false, outage.relatedItem("즉석밥", emptyList()))
        assertEquals(false, SearchScenario.HIKE.relatedItem("라디오", emptyList()))
        assertNull(SearchScenario.match("정전기", emptyList()))
    }

    @Test
    fun namesRankExactBeforePartialAndHandleAlternates() {
        assertEquals(0, guideNamePriority("AED", "심장충격기", "aed"))
        assertEquals(1, guideNamePriority("대피소", "대피소 찾기"))
        assertEquals(2, guideNamePriority("대피소", "서울 대피소"))
        assertNull(guideNamePriority("대피소", "심폐소생술"))
        assertNull(guideNamePriority(" ", "문서 제목"))
    }

    @Test
    fun exactTitlesStayAheadAndDuplicatesKeepTheBestMatch() {
        fun row(key: String, title: String, rank: Int) =
            GuideSearchMatch(key, title, "가이드", GuideSearchAction.Article(GuideTarget(key)), rank)

        val body = row("cpr", "심폐소생술", 3)
        val anotherBody = row("plan", "가족 대피 준비", 3)
        val exact = row("earthquake", "지진", 0)
        val duplicate = row("earthquake", "지진", 3)
        val prefix = row("earthquake-kit", "지진 대비 목록", 1)
        assertEquals(listOf(exact, prefix, body, anotherBody),
            rankGuideMatches(listOf(body, anotherBody, duplicate, prefix, exact)))
    }

    @Test
    fun medicinesNeedANameOrWordStartMatch() {
        assertNull(guideDrugPriority("지진", "라이스정(집먼지진드기정제추출물)"))
        assertEquals(2, guideDrugPriority("독시사이클린", "바이독시정(독시사이클린수화물)"))
        assertEquals(1, guideDrugPriority("타이레놀", "타이레놀정"))
    }
}
