package com.magicconch.survival.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackFilterTest {
    /** 위도 1도 ≈ 111 km. 북쪽으로 [m] 미터 옮긴 위도. */
    private fun north(m: Double) = 37.5 + m / 111_195.0

    private fun fix(m: Double, sec: Long, acc: Float = 8f, provider: String = "gps") =
        Fix(north(m), 126.9, 0.0, acc, 1.2f, 0f, 0L, provider, elapsedMs = sec * 1000)

    @Test fun dropsSingleSpikeAndKeepsWalking() {
        val f = TrackFilter()
        assertNotNull(f.accept(fix(0.0, 1), 1000))
        assertNotNull(f.accept(fix(6.0, 6), 6000))
        // 5초 만에 800 m 튐
        assertNull(f.accept(fix(800.0, 11), 11_000))
        val back = f.accept(fix(12.0, 16), 16_000)
        assertNotNull(back)
        assertTrue(Geo.distance(37.5, 126.9, back!!.first, back.second) < 30)
    }

    @Test fun acceptsRealRelocationAfterTwoConsistentFixes() {
        val f = TrackFilter()
        f.accept(fix(0.0, 1), 1000)
        assertNull(f.accept(fix(2000.0, 6), 6000))
        val moved = f.accept(fix(2005.0, 11), 11_000)
        assertNotNull(moved)
        assertEquals(north(2005.0), moved!!.first, 1e-9)
    }

    @Test fun ignoresNetworkFixWhileGpsIsAlive() {
        val f = TrackFilter()
        f.accept(fix(0.0, 1), 1000)
        assertNull(f.accept(fix(10.0, 5, acc = 40f, provider = "network"), 5000))
        // GPS 가 오래 끊기면 네트워크 위치라도 쓴다.
        assertNotNull(f.accept(fix(10.0, 60, acc = 40f, provider = "network"), 60_000))
    }

    @Test fun dropsInaccurateAndStaleFixes() {
        val f = TrackFilter()
        assertNull(f.accept(fix(0.0, 1, acc = 120f), 1000))
        assertNull(f.accept(fix(0.0, 1), 100_000))
    }

    @Test fun smoothsJitterInPlace() {
        val f = TrackFilter()
        f.accept(fix(0.0, 1, acc = 15f), 1000)
        val p = f.accept(fix(14.0, 6, acc = 15f), 6000)!!
        val moved = Geo.distance(37.5, 126.9, p.first, p.second)
        assertTrue("moved $moved", moved < 14.0)
    }
}
