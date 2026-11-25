package com.magicconch.survival.location

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test

class GeoDarkTest {
    private fun at(zone: String, y: Int, mo: Int, d: Int, h: Int, mi: Int): Calendar =
        Calendar.getInstance(TimeZone.getTimeZone(zone)).apply { clear(); set(y, mo - 1, d, h, mi) }

    @Test fun seoulIsDarkBeforeDawnAndAtNightButNotAtNoon() {
        assertEquals(true, Geo.isDark(37.4, 127.0, at("Asia/Seoul", 2026, 11, 6, 2, 0)))
        assertEquals(false, Geo.isDark(37.4, 127.0, at("Asia/Seoul", 2026, 11, 6, 12, 0)))
        assertEquals(true, Geo.isDark(37.4, 127.0, at("Asia/Seoul", 2026, 11, 6, 20, 0)))
    }

    @Test fun aSunsetAfterMidnightDoesNotMakeNoonDark() {
        // 레이캬비크 6월은 해가 자정 넘어 지고 새벽 3시 전에 뜬다.
        val zone = "Atlantic/Reykjavik"
        assertEquals(false, Geo.isDark(64.15, -21.94, at(zone, 2026, 6, 21, 12, 0)))
        assertEquals(true, Geo.isDark(64.15, -21.94, at(zone, 2026, 6, 21, 1, 30)))
    }

    @Test fun polarNightIsDarkAndPolarDayIsNot() {
        assertEquals(true, Geo.isDark(78.2, 15.6, at("Arctic/Longyearbyen", 2026, 12, 21, 12, 0)))
        assertEquals(false, Geo.isDark(78.2, 15.6, at("Arctic/Longyearbyen", 2026, 6, 21, 0, 30)))
    }
}
