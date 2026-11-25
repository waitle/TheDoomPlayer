package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class SupplyAlertLogicTest {
    private val day = 86_400_000L
    private val now = SupplyLogic.ymdToUtcMillis("2026-11-06")!! + 12 * 3_600_000L
    private val seoul = TimeZone.getTimeZone("Asia/Seoul")

    private fun s(id: String, qty: Double = 5.0, min: Double = 0.0, exp: String = "") =
        Supply(id, id, "식량", qty, DEFAULT_UNIT, min, exp, 0L, "", 0.0, "")

    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int = 0, zone: TimeZone = seoul): Long =
        Calendar.getInstance(zone).apply { clear(); set(y, m - 1, d, h, min, 0) }.timeInMillis

    @Test fun healthyItemHasNoKeys() {
        assertEquals(emptySet<String>(), SupplyAlertLogic.keys(s("a", exp = "2027-11-06"), 30, now))
        assertEquals(emptySet<String>(), SupplyAlertLogic.keys(s("a"), 30, now))
    }

    @Test fun keysNameEachStateOnce() {
        assertEquals(setOf("a|low"), SupplyAlertLogic.keys(s("a", qty = 0.0), 30, now))
        assertEquals(setOf("a|low"), SupplyAlertLogic.keys(s("a", qty = 2.0, min = 2.0), 30, now))
        assertEquals(setOf("a|soon|2026-11-20"), SupplyAlertLogic.keys(s("a", exp = "2026-11-20"), 30, now))
        assertEquals(setOf("a|due|2026-10-01"), SupplyAlertLogic.keys(s("a", exp = "2026-10-01"), 30, now))
        assertEquals(setOf("a|low", "a|due|2026-10-01"), SupplyAlertLogic.keys(s("a", qty = 0.0, exp = "2026-10-01"), 30, now))
    }

    @Test fun expiryDayItselfCountsAsDue() {
        assertEquals(setOf("a|due|2026-11-06"), SupplyAlertLogic.keys(s("a", exp = "2026-11-06"), 30, now))
    }

    @Test fun leadDaysDecideWhatCountsAsSoon() {
        val item = s("a", exp = "2026-11-20")
        assertEquals(emptySet<String>(), SupplyAlertLogic.keys(item, 7, now))
        assertEquals(setOf("a|soon|2026-11-20"), SupplyAlertLogic.keys(item, 14, now))
        assertEquals(setOf("a|soon|2026-11-20"), SupplyAlertLogic.keys(item, 90, now))
    }

    @Test fun unparsableExpiryIsIgnored() {
        assertEquals(emptySet<String>(), SupplyAlertLogic.keys(s("a", exp = "soon"), 30, now))
    }

    @Test fun itemIsReportedOnlyUntilItIsSeen() {
        val list = listOf(s("low", qty = 0.0), s("exp", exp = "2026-11-20"), s("ok", exp = "2027-11-20"))
        assertEquals(listOf("exp", "low"), SupplyAlertLogic.fresh(list, emptySet(), 30, now).map { it.id })
        val seen = SupplyAlertLogic.active(list, 30, now)
        assertEquals(setOf("low|low", "exp|soon|2026-11-20"), seen)
        assertEquals(emptyList<String>(), SupplyAlertLogic.fresh(list, seen, 30, now).map { it.id })
        assertEquals(emptyList<String>(), SupplyAlertLogic.fresh(list, seen, 30, now + 3 * day).map { it.id })
    }

    @Test fun soonItemIsReportedAgainWhenItExpires() {
        val list = listOf(s("exp", exp = "2026-11-20"))
        val seen = SupplyAlertLogic.active(list, 30, now)
        assertEquals(listOf("exp"), SupplyAlertLogic.fresh(list, seen, 30, now + 20 * day).map { it.id })
    }

    @Test fun replacedItemWithNewDateIsReportedAgain() {
        val seen = SupplyAlertLogic.active(listOf(s("exp", exp = "2026-11-20")), 30, now)
        assertEquals(listOf("exp"), SupplyAlertLogic.fresh(listOf(s("exp", exp = "2026-11-25")), seen, 30, now).map { it.id })
    }

    @Test fun resolvedShortageIsReportedWhenItComesBack() {
        val seen = SupplyAlertLogic.active(listOf(s("a", qty = 0.0)), 30, now)
        val afterRestock = SupplyAlertLogic.active(listOf(s("a", qty = 5.0)), 30, now)
        assertEquals(emptySet<String>(), afterRestock)
        assertEquals(emptyList<String>(), SupplyAlertLogic.fresh(listOf(s("a", qty = 0.0)), seen, 30, now).map { it.id })
        assertEquals(listOf("a"), SupplyAlertLogic.fresh(listOf(s("a", qty = 0.0)), afterRestock, 30, now).map { it.id })
    }

    @Test fun newShortageOnAnAlreadyReportedItemIsFresh() {
        val seen = SupplyAlertLogic.active(listOf(s("a", exp = "2026-11-20")), 30, now)
        assertEquals(listOf("a"), SupplyAlertLogic.fresh(listOf(s("a", qty = 0.0, exp = "2026-11-20")), seen, 30, now).map { it.id })
    }

    @Test fun freshListsNearestExpiryFirst() {
        val list = listOf(s("late", exp = "2026-11-30"), s("gone", exp = "2026-10-01"), s("near", exp = "2026-11-10"))
        assertEquals(listOf("gone", "near", "late"), SupplyAlertLogic.fresh(list, emptySet(), 30, now).map { it.id })
    }

    @Test fun nextCheckIsNineInTheMorningLocalTime() {
        assertEquals(at(2026, 11, 6, 9), SupplyAlertLogic.nextCheckAt(at(2026, 11, 6, 8, 59), seoul))
        assertEquals(at(2026, 11, 7, 9), SupplyAlertLogic.nextCheckAt(at(2026, 11, 6, 9), seoul))
        assertEquals(at(2026, 11, 7, 9), SupplyAlertLogic.nextCheckAt(at(2026, 11, 6, 23, 30), seoul))
        assertEquals(at(2027, 1, 1, 9), SupplyAlertLogic.nextCheckAt(at(2026, 12, 31, 12), seoul))
    }

    @Test fun nextCheckFollowsTheGivenZone() {
        val ny = TimeZone.getTimeZone("America/New_York")
        val t = at(2026, 11, 6, 8, 0, ny)
        assertEquals(at(2026, 11, 6, 9, 0, ny), SupplyAlertLogic.nextCheckAt(t, ny))
        // 같은 순간이 서울에서는 그날 밤이라 다음 날 아침으로 넘어간다.
        assertEquals(at(2026, 11, 7, 9), SupplyAlertLogic.nextCheckAt(t, seoul))
    }

    @Test fun reviewIsDueAfterTheChosenMonths() {
        val since = at(2026, 5, 6, 9)
        assertFalse(SupplyAlertLogic.reviewDue(since, 6, at(2026, 11, 6, 8, 59), seoul))
        assertTrue(SupplyAlertLogic.reviewDue(since, 6, at(2026, 11, 6, 9), seoul))
        assertTrue(SupplyAlertLogic.reviewDue(since, 3, at(2026, 8, 6, 9), seoul))
        assertFalse(SupplyAlertLogic.reviewDue(since, 12, at(2026, 11, 6, 9), seoul))
    }

    @Test fun reviewIsNeverDueWhenOffOrNotStarted() {
        assertFalse(SupplyAlertLogic.reviewDue(at(2020, 1, 1, 9), 0, now, seoul))
        assertFalse(SupplyAlertLogic.reviewDue(0L, 6, now, seoul))
    }

    @Test fun nextCheckKeepsNineOClockAcrossDaylightSaving() {
        val ny = TimeZone.getTimeZone("America/New_York")
        // 2026-11-01 새벽에 서머타임이 끝나, 전날 9시부터 그날 9시까지는 25시간이다. 24시간을 더하면 8시가 된다.
        val before = at(2026, 10, 31, 9, 0, ny)
        assertEquals(before + 25 * 3_600_000L, SupplyAlertLogic.nextCheckAt(before, ny))
        assertEquals(at(2026, 11, 1, 9, 0, ny), SupplyAlertLogic.nextCheckAt(before, ny))
        // 2026-03-08 새벽에 서머타임이 시작돼, 전날 9시부터 그날 9시까지는 23시간이다.
        val spring = at(2026, 3, 7, 9, 0, ny)
        assertEquals(spring + 23 * 3_600_000L, SupplyAlertLogic.nextCheckAt(spring, ny))
    }

    @Test fun alarmWaitsForNineWhenTodaysCheckIsDone() {
        val checked = at(2026, 11, 6, 9, 0) + 5_000L
        assertEquals(at(2026, 11, 7, 9), SupplyAlertLogic.alarmAt(at(2026, 11, 6, 10), checked, seoul))
        // 오늘 9시 전이면 어제 점검으로 충분하다.
        assertEquals(at(2026, 11, 7, 9), SupplyAlertLogic.alarmAt(at(2026, 11, 7, 8), checked, seoul))
    }

    @Test fun alarmCatchesUpWhenTheLastSlotWasMissed() {
        val checked = at(2026, 11, 5, 9, 0) + 5_000L
        val now = at(2026, 11, 6, 10)
        assertEquals(now + 60_000L, SupplyAlertLogic.alarmAt(now, checked, seoul))
        // 며칠을 건너뛰어도 한 번만 따라잡는다.
        val later = at(2026, 11, 20, 23)
        assertEquals(later + 60_000L, SupplyAlertLogic.alarmAt(later, checked, seoul))
    }

    @Test fun alarmDoesNotCatchUpBeforeTheFirstCheckOrAfterAClockRollback() {
        val now = at(2026, 11, 6, 10)
        assertEquals(at(2026, 11, 7, 9), SupplyAlertLogic.alarmAt(now, 0L, seoul))
        assertEquals(at(2026, 11, 7, 9), SupplyAlertLogic.alarmAt(now, at(2027, 1, 1, 9), seoul))
    }

    @Test fun planListsNewItemsFirstAndKeepsUnresolvedOnes() {
        val old = listOf(s("a", exp = "2026-11-10"), s("b", exp = "2026-11-25"))
        val seen = SupplyAlertLogic.active(old, 30, now)
        val items = old + s("c", qty = 0.0) + s("ok", exp = "2027-11-20")
        val plan = SupplyAlertLogic.plan(items, seen, 30, 0, 0L, now, seoul)
        assertEquals(listOf("c"), plan.fresh.map { it.id })
        assertEquals(listOf("c", "a", "b"), plan.lines.map { it.id })
        assertEquals(seen + "c|low", plan.seen)
    }

    @Test fun planStaysQuietWhenNothingIsNew() {
        val items = listOf(s("a", exp = "2026-11-10"), s("c", qty = 0.0))
        val seen = SupplyAlertLogic.active(items, 30, now)
        val plan = SupplyAlertLogic.plan(items, seen, 30, 0, 0L, now, seoul)
        assertEquals(emptyList<Supply>(), plan.fresh)
        assertEquals(emptyList<Supply>(), plan.lines)
        assertEquals(seen, plan.seen)
    }

    @Test fun planForgetsStatesThatWereResolvedOrDeleted() {
        val seen = setOf("a|low", "gone|soon|2026-11-10")
        val plan = SupplyAlertLogic.plan(listOf(s("a", qty = 5.0)), seen, 30, 0, 0L, now, seoul)
        assertEquals(emptySet<String>(), plan.seen)
        assertEquals(emptySet<String>(), SupplyAlertLogic.plan(emptyList(), seen, 30, 6, 0L, now, seoul).seen)
    }

    @Test fun planStartsTheReviewClockOnceThereAreItems() {
        val t = at(2026, 11, 6, 9)
        val empty = SupplyAlertLogic.plan(emptyList(), emptySet(), 30, 6, 0L, t, seoul)
        assertEquals(0L, empty.reviewAt)
        assertFalse(empty.review)
        val first = SupplyAlertLogic.plan(listOf(s("a")), emptySet(), 30, 6, 0L, t, seoul)
        assertEquals(t, first.reviewAt)
        assertFalse(first.review)
    }

    @Test fun planRemindsOnceWhenTheIntervalHasPassedThenStartsOver() {
        val since = at(2026, 5, 6, 9)
        val items = listOf(s("a"))
        val early = SupplyAlertLogic.plan(items, emptySet(), 30, 6, since, at(2026, 11, 5, 9), seoul)
        assertFalse(early.review)
        assertEquals(since, early.reviewAt)
        val t = at(2026, 11, 6, 9)
        val due = SupplyAlertLogic.plan(items, emptySet(), 30, 6, since, t, seoul)
        assertTrue(due.review)
        assertEquals(t, due.reviewAt)
        assertFalse(SupplyAlertLogic.plan(items, emptySet(), 30, 6, due.reviewAt, t + day, seoul).review)
    }

    @Test fun planLeavesTheReviewClockAloneWhenOff() {
        val since = at(2020, 1, 1, 9)
        val plan = SupplyAlertLogic.plan(listOf(s("a")), emptySet(), 30, 0, since, now, seoul)
        assertFalse(plan.review)
        assertEquals(since, plan.reviewAt)
    }

    @Test fun planPullsBackAReviewClockLeftInTheFuture() {
        val t = at(2026, 11, 6, 9)
        val plan = SupplyAlertLogic.plan(listOf(s("a")), emptySet(), 30, 6, at(2028, 1, 1, 9), t, seoul)
        assertFalse(plan.review)
        assertEquals(t, plan.reviewAt)
    }

    @Test fun choicesIncludeTheDefaults() {
        assertTrue(SupplyLogic.EXPIRING_DAYS.toInt() in SupplyLogic.EXPIRING_CHOICES)
        assertTrue(0 in SupplyAlertLogic.REVIEW_CHOICES && 6 in SupplyAlertLogic.REVIEW_CHOICES)
    }
}
