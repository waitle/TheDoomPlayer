package com.magicconch.survival.safety

import com.magicconch.survival.location.Fix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CheckInGeoTest {
    private val since = 500_000L
    private fun fix(accuracy: Float, elapsed: Long, lat: Double = 37.5665, lon: Double = 126.9780) =
        Fix(lat, lon, 0.0, accuracy, 0f, -1f, 0L, "gps", elapsedMs = elapsed)

    @Test
    fun `지켜보는 중에는 출발 위치, 시각이 지나면 만료 위치를 잡는다`() {
        val p = CheckInPoint(37.0, 127.0, 10f, 1L)
        assertEquals(CheckInGeo.Target.START, CheckInGeo.target(CheckInPhase.ARMED, null, null))
        assertNull(CheckInGeo.target(CheckInPhase.ARMED, p, null))
        assertEquals(CheckInGeo.Target.END, CheckInGeo.target(CheckInPhase.ALERTING, p, null))
        // 출발 위치를 못 잡았어도 만료 위치는 잡는다.
        assertEquals(CheckInGeo.Target.END, CheckInGeo.target(CheckInPhase.ESCALATED, null, null))
        assertNull(CheckInGeo.target(CheckInPhase.ESCALATED, p, p))
        assertNull(CheckInGeo.target(CheckInPhase.OFF, null, null))
    }

    @Test
    fun `요청 뒤에 잡힌 정확한 위치만 바로 쓴다`() {
        assertTrue(CheckInGeo.isGoodFix(fix(12f, since + 3_000), since))
        assertFalse(CheckInGeo.isGoodFix(fix(120f, since + 3_000), since)) // 부정확
        assertFalse(CheckInGeo.isGoodFix(fix(-1f, since + 3_000), since)) // 정확도 모름
        assertFalse(CheckInGeo.isGoodFix(fix(5f, since - 60_000), since)) // 오래된 위치
        assertFalse(CheckInGeo.isGoodFix(null, since))
    }

    @Test
    fun `시한이 지나면 마지막 위치를 오래된 것으로 표시해 기록한다`() {
        val stale = CheckInGeo.toPoint(fix(30f, since - 10 * 60_000), since, 42L)!!
        assertTrue(stale.stale)
        assertEquals(42L, stale.time)
        val fresh = CheckInGeo.toPoint(fix(200f, since + 1_000), since, 42L)!!
        assertFalse(fresh.stale)
        assertNull(CheckInGeo.toPoint(null, since, 42L))
    }

    @Test
    fun `출발점과의 거리를 잰다`() {
        val start = CheckInPoint(37.5665, 126.9780, 10f, 0L)
        // 위도 0.01도 ≈ 1.11 km
        val end = CheckInPoint(37.5765, 126.9780, 10f, 0L)
        val d = CheckInGeo.distanceM(start, end)!!
        assertEquals(1112.0, d, 5.0)
        assertEquals(0.0, CheckInGeo.distanceM(start, start)!!, 1e-6)
        assertNull(CheckInGeo.distanceM(null, end))
        assertNull(CheckInGeo.distanceM(start, null))
    }

    @Test
    fun `위치 기록은 저장했다 그대로 되살린다`() {
        val p = CheckInPoint(-33.8688123, 151.2092987, 7.5f, 1_700_000_000_000L, stale = true)
        val back = CheckInPoint.decode(p.encode())
        assertNotNull(back)
        assertEquals(p.lat, back!!.lat, 1e-6)
        assertEquals(p.lon, back.lon, 1e-6)
        assertEquals(p.accuracy, back.accuracy, 0.05f)
        assertEquals(p.time, back.time)
        assertTrue(back.stale)
        assertNull(CheckInPoint.decode(""))
        assertNull(CheckInPoint.decode(null))
        assertNull(CheckInPoint.decode("1,2,3"))
        assertNull(CheckInPoint.decode("x,2,3,4,0"))
        assertNull(CheckInPoint.decode("95,2,3,4,0")) // 범위를 벗어난 위도
    }
}
