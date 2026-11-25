package com.magicconch.survival.diary

import com.magicconch.survival.tools.Supply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class DiaryTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private fun at(date: String, hour: Int = 12): Long = LocalDate.parse(date).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun supply(id: String, addedAt: Long, name: String = id) =
        Supply(id, name, "식수", 2.0, "L", 0.0, "", addedAt)

    private fun entry(id: String, date: String, createdAt: Long = at(date), mood: Mood = Mood.GOOD, supplies: List<DiarySupply> = emptyList(), title: String = id, body: String = "") =
        DiaryEntry(id, date, createdAt, createdAt, title, body, mood, supplies)

    // ---------- 새로 추가한 물품 ----------

    @Test fun supplyAddedOnTheDayIsOffered() {
        val s = listOf(supply("a", at("2026-11-05", 9)))
        val got = DiaryLogic.pendingSupplies(s, emptyList(), LocalDate.parse("2026-11-05"), zone = zone)
        assertEquals(listOf("a"), got.map { it.id })
    }

    @Test fun supplyAddedLaterThanTheDayIsNotOffered() {
        val s = listOf(supply("a", at("2026-11-06", 0)))
        assertTrue(DiaryLogic.pendingSupplies(s, emptyList(), LocalDate.parse("2026-11-05"), zone = zone).isEmpty())
    }

    @Test fun lastMomentOfTheDayStillCounts() {
        val end = LocalDate.parse("2026-11-05").plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
        val s = listOf(supply("a", end), supply("b", end + 1))
        assertEquals(listOf("a"), DiaryLogic.pendingSupplies(s, emptyList(), LocalDate.parse("2026-11-05"), zone = zone).map { it.id })
    }

    @Test fun supplyFromADayWithoutAnEntryCarriesOverToTheNextEntry() {
        val s = listOf(supply("a", at("2026-11-03")))
        assertEquals(listOf("a"), DiaryLogic.pendingSupplies(s, emptyList(), LocalDate.parse("2026-11-05"), zone = zone).map { it.id })
    }

    @Test fun supplyAlreadySavedWithAnotherEntryIsNotOfferedAgain() {
        val s = listOf(supply("a", at("2026-11-03")), supply("b", at("2026-11-04")))
        val earlier = entry("e1", "2026-11-04", supplies = listOf(DiarySupply("a", "a", "식수", 2.0, "L")))
        assertEquals(listOf("b"), DiaryLogic.pendingSupplies(s, listOf(earlier), LocalDate.parse("2026-11-05"), zone = zone).map { it.id })
    }

    @Test fun editingAnEntryKeepsItsOwnSuppliesAsCandidates() {
        val s = listOf(supply("a", at("2026-11-05")))
        val own = entry("e1", "2026-11-05", supplies = listOf(DiarySupply("a", "a", "식수", 2.0, "L")))
        assertEquals(listOf("a"), DiaryLogic.pendingSupplies(s, listOf(own), LocalDate.parse("2026-11-05"), ownId = "e1", zone = zone).map { it.id })
    }

    @Test fun suppliesOfUnknownAddTimeAreNeverOffered() {
        val s = listOf(supply("old", 0L))
        assertTrue(DiaryLogic.pendingSupplies(s, emptyList(), LocalDate.parse("2026-11-05"), zone = zone).isEmpty())
    }

    @Test fun offeredSuppliesAreInTheOrderTheyWereAdded() {
        val s = listOf(supply("late", at("2026-11-05", 18)), supply("early", at("2026-11-05", 7)))
        assertEquals(listOf("early", "late"), DiaryLogic.pendingSupplies(s, emptyList(), LocalDate.parse("2026-11-05"), zone = zone).map { it.id })
    }

    // ---------- 달력 ----------

    @Test fun monthGridStartsOnTheRightWeekday() {
        // 2026-11-01 은 일요일
        val sun = DiaryLogic.monthCells(YearMonth.of(2026, 11), DayOfWeek.SUNDAY)
        assertEquals(LocalDate.of(2026, 11, 1), sun.first())
        val mon = DiaryLogic.monthCells(YearMonth.of(2026, 11), DayOfWeek.MONDAY)
        assertEquals(6, mon.takeWhile { it == null }.size)
        assertEquals(LocalDate.of(2026, 11, 1), mon[6])
    }

    @Test fun monthGridIsWholeWeeksAndHasEveryDayOnce() {
        for (m in 1..12) {
            for (first in DayOfWeek.entries) {
                val ym = YearMonth.of(2026, m)
                val cells = DiaryLogic.monthCells(ym, first)
                assertEquals(0, cells.size % 7)
                assertEquals((1..ym.lengthOfMonth()).map { ym.atDay(it) }, cells.filterNotNull())
            }
        }
    }

    @Test fun weekdaysRotateFromTheFirstDay() {
        assertEquals(DayOfWeek.SATURDAY, DiaryLogic.weekdays(DayOfWeek.SATURDAY).first())
        assertEquals(DayOfWeek.FRIDAY, DiaryLogic.weekdays(DayOfWeek.SATURDAY).last())
    }

    @Test fun dayMoodIsTheLatestEntrysMood() {
        val day = listOf(entry("a", "2026-11-05", createdAt = 10, mood = Mood.GREAT), entry("b", "2026-11-05", createdAt = 20, mood = Mood.SICK))
        assertEquals(Mood.SICK, DiaryLogic.dayMood(day))
        assertNull(DiaryLogic.dayMood(emptyList()))
    }

    @Test fun monthSummaryCountsOnlyThatMonth() {
        val list = listOf(
            entry("a", "2026-11-05", mood = Mood.GOOD), entry("b", "2026-11-05", mood = Mood.GOOD),
            entry("c", "2026-11-09", mood = Mood.SICK), entry("d", "2026-10-31", mood = Mood.GREAT),
        )
        val nov = YearMonth.of(2026, 11)
        assertEquals(2, DiaryLogic.daysLogged(list, nov))
        assertEquals(listOf(Mood.GOOD to 2, Mood.SICK to 1), DiaryLogic.moodCounts(list, nov))
    }

    // ---------- 저장 형식 ----------

    @Test fun jsonRoundTripKeepsEverything() {
        val e = DiaryEntry(
            "id1", "2026-11-05", 111L, 222L, "제목", "본문\n두 번째 줄 \"따옴표\"", Mood.ANXIOUS,
            listOf(DiarySupply("s1", "물", "식수", 2.5, "L")), 37.5, 127.0,
        )
        val back = DiaryJson.decode(DiaryJson.encode(listOf(e)))
        assertEquals(listOf(e), back)
    }

    @Test fun entryWithoutLocationStaysWithoutLocation() {
        val back = DiaryJson.decode(DiaryJson.encode(listOf(entry("a", "2026-11-05")))).single()
        assertNull(back.lat)
        assertNull(back.lon)
    }

    @Test fun unknownMoodFallsBackToOkay() {
        val text = """[{"id":"x","date":"2026-11-05","at":5,"title":"t","body":"b","mood":"from-the-future"}]"""
        assertEquals(Mood.OKAY, DiaryJson.decode(text).single().mood)
    }

    @Test fun badDateIsRebuiltFromTheWriteTime() {
        val ms = at("2026-11-05")
        val text = """[{"id":"x","date":"garbage","at":$ms,"title":"t","body":"b","mood":"good"}]"""
        val got = DiaryJson.decode(text).single()
        assertEquals(DiaryLogic.dateOf(ms).toString(), got.date)
    }

    @Test(expected = Exception::class)
    fun brokenFileThrowsSoTheStoreCanSetItAside() {
        DiaryJson.decode("{not json")
    }

    // ---------- 정렬·검색 ----------

    @Test fun newestDayFirstThenLatestWrittenFirst() {
        val list = DiaryLogic.sorted(listOf(entry("old", "2026-11-01"), entry("a", "2026-11-05", createdAt = 1), entry("b", "2026-11-05", createdAt = 2)))
        assertEquals(listOf("b", "a", "old"), list.map { it.id })
    }

    @Test fun searchMatchesTitleBodyAndSupplyNamesIgnoringCase() {
        val list = listOf(
            entry("a", "2026-11-05", title = "Found WATER", body = ""),
            entry("b", "2026-11-05", title = "x", body = "boiled water at camp"),
            entry("c", "2026-11-05", title = "y", supplies = listOf(DiarySupply("s", "Water filter", "장비", 1.0, "개"))),
            entry("d", "2026-11-05", title = "nothing"),
        )
        assertEquals(listOf("a", "b", "c"), DiaryLogic.search(list, " water ").map { it.id })
        assertTrue(DiaryLogic.search(list, "   ").isEmpty())
    }
}
