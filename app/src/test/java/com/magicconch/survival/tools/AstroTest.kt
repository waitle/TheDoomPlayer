package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.math.abs

class AstroTest {
    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()
    private val seoulLat = 37.5665
    private val seoulLon = 126.978

    private fun assertNear(expectedIso: String, actual: Long?, minutes: Int) {
        assertNotNull(actual)
        val diff = abs(actual!! - ms(expectedIso)) / 60_000.0
        assertTrue("off by $diff min (got ${Instant.ofEpochMilli(actual)})", diff <= minutes)
    }

    @Test fun moonPhasesAtKnownDates() {
        // 2024-01-11 11:57Z 삭, 01-18 03:52Z 상현, 01-25 17:54Z 망.
        val newMoon = Astro.moonPhase(ms("2024-01-11T11:57:00Z"))
        assertTrue(newMoon.illumination < 0.01)
        assertEquals(Astro.Phase.NEW, newMoon.phase)
        val first = Astro.moonPhase(ms("2024-01-18T03:52:00Z"))
        assertEquals(0.5, first.illumination, 0.03)
        assertTrue(first.waxing)
        assertEquals(Astro.Phase.FIRST_QUARTER, first.phase)
        val full = Astro.moonPhase(ms("2024-01-25T17:54:00Z"))
        assertTrue(full.illumination > 0.99)
        assertEquals(Astro.Phase.FULL, full.phase)
        assertEquals(14.8, full.ageDays, 0.6)
    }

    @Test fun seoulSolsticeSunTimes() {
        // 2024-06-21 서울: 일출 05:11, 일몰 19:57, 시민박명 시작 04:41 (KST = UTC+9).
        val dayStart = ms("2024-06-20T15:00:00Z")
        val sun = Astro.sunEvents(dayStart, seoulLat, seoulLon)
        assertNear("2024-06-20T20:11:00Z", sun.rise, 3)
        assertNear("2024-06-21T10:57:00Z", sun.set, 3)
        val civil = Astro.sunEvents(dayStart, seoulLat, seoulLon, Astro.CIVIL)
        assertNear("2024-06-20T19:41:00Z", civil.rise, 4)
    }

    @Test fun sunAtNoonIsSouthAndHigh() {
        val p = Astro.sunPosition(ms("2024-06-21T03:32:00Z"), seoulLat, seoulLon)
        assertEquals(180.0, p.azimuthDeg, 4.0)
        assertEquals(75.9, p.altitudeDeg, 0.6)
        val s = Astro.shadow(p)!!
        // 해가 남쪽이면 그림자는 북쪽을 가리킨다.
        assertTrue(s.shadowAzimuth < 4 || s.shadowAzimuth > 356)
    }

    @Test fun fullMoonRisesNearSunset() {
        val dayStart = ms("2024-01-24T15:00:00Z") // 01-25 KST
        val moon = Astro.moonEvents(dayStart, seoulLat, seoulLon)
        val sun = Astro.sunEvents(dayStart, seoulLat, seoulLon)
        assertTrue(abs(moon.rise!! - sun.set!!) < 90 * 60_000L)
        assertFalse(moon.alwaysUp)
    }

    @Test fun polarDayHasNoSunset() {
        // 북위 78도(스발바르) 하지에는 해가 지지 않는다.
        val e = Astro.sunEvents(ms("2024-06-21T00:00:00Z"), 78.2, 15.6)
        assertTrue(e.alwaysUp)
    }

    @Test fun compassIndexWraps() {
        assertEquals(0, Astro.compassIndex(359.0))
        assertEquals(2, Astro.compassIndex(91.0))
        assertEquals(4, Astro.compassIndex(180.0))
    }
}
