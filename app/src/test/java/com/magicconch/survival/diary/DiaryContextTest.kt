package com.magicconch.survival.diary

import com.magicconch.survival.llm.PromptFormat
import com.magicconch.survival.power.PowerPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DiaryContextTest {
    private val today = LocalDate.parse("2026-11-05")
    private val label = { m: Mood -> m.key }

    private fun e(id: String, date: String, title: String = id, body: String = "", mood: Mood = Mood.GOOD, supplies: List<DiarySupply> = emptyList(), at: Long = 0) =
        DiaryEntry(id, date, at, at, title, body, mood, supplies)

    private val stream = e("stream", "2026-11-04", "Found water at the stream", "Boiled the stream water and filled two bottles", Mood.GOOD)
    private val fever = e("fever", "2026-11-05", "열이 나서 쉬었다", "오후부터 열이 나고 머리가 아팠다. 개울에서 물을 길어 끓여 마셨다", Mood.SICK,
        listOf(DiarySupply("s", "해열제", "의약품", 2.0, "정")))
    private val old = e("old", "2026-10-01", "Long hike", "Walked the ridge trail all day", Mood.GREAT)
    private val all = listOf(stream, fever, old)

    private fun pick(q: String, list: List<DiaryEntry> = all, max: Int = 3) = DiaryContext.select(q, list, today, max)

    // ---------- 언제 붙이는가 ----------

    @Test fun smallTalkGetsNoDiary() {
        assertTrue(pick("오늘 너무 힘들어").isEmpty)
        assertTrue(pick("how do I start a fire").isEmpty)
        assertTrue(pick("").isEmpty)
    }

    @Test fun oneSharedWordIsCoincidenceNotAReference() {
        // 일지에 "water" 가 있지만 질문은 일지와 무관하다
        assertTrue(pick("how much water should I drink per day").isEmpty)
    }

    @Test fun twoSharedWordsPullTheEntryInWithoutAskingForTheDiary() {
        val sel = pick("did the stream water I boiled make me sick")
        assertFalse(sel.explicit)
        assertEquals(listOf("stream"), sel.entries.map { it.id })
    }

    @Test fun koreanParticlesDoNotHideSharedWords() {
        // 일지의 "개울에서"·"끓여" 가 질문의 "개울"·"끓" 과 겹친다
        val sel = pick("개울물 끓여 마셔도 돼? 어제 열이 났는데")
        assertTrue(sel.entries.any { it.id == "fever" })
    }

    @Test fun pointingAtTheDiaryIsExplicitInManyLanguages() {
        listOf("일지 보여줘", "내 일기에 뭐라고 썼지", "what did I write in my diary", "my journal entries", "日记", "日記", "mi diario", "mon carnet", "мой дневник", "щоденник", "günlüğüm", "مذكراتي", "دفتر خاطرات", "יומן")
            .forEach { assertTrue(it, DiaryContext.pointsAtDiary(it)) }
        assertFalse(DiaryContext.pointsAtDiary("나침반 쓰는 법"))
    }

    // ---------- 무엇을 붙이는가 ----------

    @Test fun explicitWithoutDateGivesTheMostRecentEntries() {
        val sel = pick("일지 요약해줘", max = 2)
        assertTrue(sel.explicit)
        assertEquals(listOf("fever", "stream"), sel.entries.map { it.id })
    }

    @Test fun explicitWithAMatchingWordPrefersThatEntry() {
        val sel = pick("diary: when did I walk the ridge", max = 1)
        assertEquals(listOf("old"), sel.entries.map { it.id })
    }

    @Test fun yesterdayPicksYesterdaysEntries() {
        val sel = pick("어제 일지에 뭐라고 썼어?")
        assertEquals(listOf("stream"), sel.entries.map { it.id })
    }

    @Test fun dayBeforeYesterdayIsNotYesterday() {
        assertEquals(setOf(today.minusDays(2)), DiaryContext.datesIn("what did I write the day before yesterday", today))
        assertEquals(setOf(today.minusDays(1)), DiaryContext.datesIn("yesterday", today))
        assertEquals(setOf(today.minusDays(2)), DiaryContext.datesIn("엊그제", today))
    }

    @Test fun explicitDatesAreUnderstood() {
        assertEquals(setOf(LocalDate.of(2026, 10, 1)), DiaryContext.datesIn("10월 1일 일지", today))
        assertEquals(setOf(LocalDate.of(2026, 10, 1)), DiaryContext.datesIn("2026-10-01 diary", today))
        assertEquals(setOf(LocalDate.of(2026, 11, 2)), DiaryContext.datesIn("3일 전 일기", today))
        assertEquals(setOf(LocalDate.of(2026, 11, 2)), DiaryContext.datesIn("3 days ago", today))
        // 아직 오지 않은 날짜는 작년으로 본다
        assertEquals(setOf(LocalDate.of(2025, 12, 25)), DiaryContext.datesIn("12월 25일", today))
        // 없는 날짜는 무시한다
        assertTrue(DiaryContext.datesIn("2월 31일", today).isEmpty())
    }

    @Test fun lastWeekWindowSkipsOlderEntries() {
        val sel = pick("지난주 일지 정리해줘")
        assertEquals(listOf("fever", "stream"), sel.entries.map { it.id })
    }

    @Test fun explicitWithNoEntriesStillReportsNoRecordSoTheModelDoesNotInvent() {
        val sel = pick("어제 일지에 뭐라고 썼어?", list = listOf(old))
        assertTrue(sel.entries.isEmpty())
        assertFalse(sel.isEmpty)
        val text = DiaryContext.render(sel, today, 1000, label)
        assertTrue(text.contains("기록이 없습니다"))
        assertTrue(DiaryContext.render(pick("일지 보여줘", list = emptyList()), today, 1000, label).contains("기록이 없습니다"))
    }

    @Test fun nonExplicitWithNothingFoundAddsNothing() {
        assertEquals("", DiaryContext.render(pick("hello there friend"), today, 1000, label))
    }

    @Test fun neverMoreThanMax() {
        val many = (1..9).map { e("e$it", "2026-11-0$it", "water $it", "stream water $it") }
        assertEquals(3, pick("일지 water stream", list = many, max = 3).entries.size)
        assertTrue(pick("일지", list = many, max = 0).isEmpty)
    }

    @Test fun resultIsNewestFirst() {
        val sel = pick("일지", max = 3)
        assertEquals(listOf("fever", "stream", "old"), sel.entries.map { it.id })
    }

    // ---------- 프롬프트에 옮기는 모양 ----------

    @Test fun renderedBlockCarriesDateMoodTitleBodyAndSupplies() {
        val text = DiaryContext.render(pick("일지 보여줘", max = 1), today, 1000, label)
        assertTrue(text.startsWith("[내 일지]"))
        assertTrue(text.contains("오늘 2026-11-05"))
        assertTrue(text.contains("2026-11-05 🤒 sick | 열이 나서 쉬었다"))
        assertTrue(text.contains("해열제 2정"))
        assertTrue(text.contains("지어내지 말고"))
    }

    @Test fun longBodiesAreCutAndMarked() {
        val long = e("long", "2026-11-05", "t", "가".repeat(2000))
        val text = DiaryContext.render(pick("일지", list = listOf(long)), today, 600, label)
        assertTrue(text.contains("…"))
        assertTrue(text.length < 900)
    }

    @Test fun theCountMatchesTheEntriesThatFit() {
        val big = DiaryLogic.sorted(listOf(
            e("a", "2026-11-05", "a", "x".repeat(300)),
            e("b", "2026-11-04", "b", "y".repeat(300)),
            e("c", "2026-11-03", "c", "z".repeat(300)),
        ))
        for (chars in listOf(10, 400, 5000)) {
            val shown = big.count { DiaryContext.entriesText(big, chars, label).contains(it.date.toString()) }
            assertEquals(shown, DiaryContext.keptCount(big, chars, label))
        }
        assertEquals(1, DiaryContext.keptCount(big, 10, label))
        assertEquals(3, DiaryContext.keptCount(big, 5000, label))
        assertEquals(0, DiaryContext.keptCount(emptyList(), 400, label))
    }

    @Test fun budgetDropsOlderEntriesButKeepsTheNewest() {
        val big = listOf(
            e("a", "2026-11-05", "a", "x".repeat(300)),
            e("b", "2026-11-04", "b", "y".repeat(300)),
            e("c", "2026-11-03", "c", "z".repeat(300)),
        )
        val text = DiaryContext.entriesText(DiaryLogic.sorted(big), 400, label)
        assertTrue(text.contains("2026-11-05"))
        assertFalse(text.contains("2026-11-03"))
        // 예산이 아주 작아도 최신 한 건은 남는다
        assertTrue(DiaryContext.entriesText(DiaryLogic.sorted(big), 10, label).contains("2026-11-05"))
    }

    @Test fun manySuppliesAreSummarised() {
        val sup = (1..8).map { DiarySupply("s$it", "item$it", "기타", it.toDouble(), "개") }
        val text = DiaryContext.entriesText(listOf(e("a", "2026-11-05", supplies = sup)), 1000, label)
        assertTrue(text.contains("item5 5개"))
        assertFalse(text.contains("item6"))
        assertTrue(text.contains("+3"))
    }

    @Test fun fractionalQuantitiesKeepOneDecimalWithDotInAnyLocale() {
        val old = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale("fr", "FR"))
            val text = DiaryContext.entriesText(listOf(e("a", "2026-11-05", supplies = listOf(DiarySupply("s", "water", "식수", 1.5, "L")))), 1000, label)
            assertTrue(text, text.contains("water 1.5L"))
        } finally {
            java.util.Locale.setDefault(old)
        }
    }

    // ---------- 프롬프트·절전 ----------

    @Test fun diaryComesFirstInThePromptAndQuestionLast() {
        val diary = DiaryContext.render(pick("일지 보여줘", max = 1), today, 1000, label)
        val prompt = PromptFormat.build("일지 보여줘", emptyList(), "", diary)
        assertTrue(prompt.startsWith("[내 일지]"))
        assertTrue(prompt.endsWith("[질문]\n일지 보여줘"))
    }

    @Test fun promptIsUnchangedWithoutDiary() {
        assertEquals("안녕", PromptFormat.build("안녕", emptyList(), ""))
    }

    @Test fun powerSaverShrinksTheDiaryBudget() {
        assertTrue(PowerPolicy.diaryEntries(true) < PowerPolicy.diaryEntries(false))
        assertTrue(PowerPolicy.diaryChars(true) < PowerPolicy.diaryChars(false))
    }
}
