package com.magicconch.survival.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class GroundTrackerTest {
    /** 표준 대기에서 높이 [h](m)의 기압(hPa). [BaroAlt.of] 의 역함수를 따로 적어 서로 맞는지도 본다. */
    private fun pressureAt(h: Double): Float = (1013.25 * (1.0 - h / 44330.0).pow(5.255)).toFloat()

    private fun north(m: Double) = 37.5 + m / 111_195.0

    /** 1초에 한 번 기압을 재고 5초에 한 번 GPS 를 받는 기록을 흉내 낸다. */
    private inner class Sim(val t: GroundTracker = GroundTracker()) {
        var sec = 0L
        var h = 50.0
        var along = 0.0
        val moves = ArrayList<VerticalMove>()

        /** [seconds] 동안 수직 [climb] m/s, 수평 [walk] m/s 로 움직인다. [acc] 가 null 이면 GPS 가 안 잡힌다. */
        fun go(seconds: Int, climb: Double = 0.0, walk: Double = 0.0, acc: Float? = null, pressureShift: Double = 0.0) {
            repeat(seconds) {
                sec++
                h += climb
                along += walk
                if (acc != null && sec % 5 == 0L) {
                    t.onFix(sec * 1000, Fix(north(along), 126.9, 0.0, acc, walk.toFloat(), 0f, 0L, "gps", elapsedMs = sec * 1000), 5_000L)
                }
                t.onPressure(sec * 1000, pressureAt(h + pressureShift * sec))?.let { moves += it.move }
            }
        }

        val state get() = t.state!!
    }

    @Test fun pressureAndHeightConvertBothWays() {
        assertEquals(120.0, BaroAlt.of(pressureAt(120.0)), 0.05)
        assertEquals(-30.0, BaroAlt.of(pressureAt(-30.0)), 0.05)
        assertFalse(BaroAlt.valid(0f))
    }

    @Test fun goingDownStairsInOnePlaceReadsAsBelowGround() {
        val s = Sim()
        s.go(30, walk = 1.2, acc = 6f)
        assertTrue(s.state.grounded)
        s.go(20)
        s.moves.clear()
        s.go(30, climb = -0.3)
        assertEquals(VerticalMove.DOWN, s.state.move)
        assertTrue(s.state.rate < -0.2f)
        s.go(20)
        assertEquals(VerticalMove.LEVEL, s.state.move)
        assertEquals(-9f, s.state.rel, 0.6f)
        assertFalse(VerticalMove.UP in s.moves)
    }

    @Test fun stoppingIsNoticedWithinSeconds() {
        val s = Sim()
        s.go(30, walk = 1.2, acc = 6f)
        s.go(20)
        s.go(20, climb = 1.0)
        assertEquals(VerticalMove.UP, s.state.move)
        s.go(6)
        assertEquals(VerticalMove.LEVEL, s.state.move)
        assertEquals(20f, s.state.rel, 0.6f)
    }

    @Test fun weatherDriftIsNotCountedAsHeight() {
        val s = Sim()
        s.go(30, walk = 1.2, acc = 6f)
        // 한 시간에 2 hPa(약 17 m 어치) 떨어지는 날씨.
        s.go(3600, pressureShift = 17.0 / 3600)
        assertEquals(0f, s.state.rel, 0.01f)
        assertEquals(VerticalMove.LEVEL, s.state.move)
    }

    @Test fun walkingUpHillOutdoorsStaysAtGround() {
        val s = Sim()
        s.go(300, climb = 0.2, walk = 1.2, acc = 6f)
        assertTrue(s.state.grounded)
        assertEquals(0f, s.state.rel, 0.01f)
        assertEquals(VerticalMove.UP, s.state.move)
    }

    @Test fun slopeWalkedBeforeTheStairsIsNotCountedAgain() {
        val s = Sim()
        // 밖에서 5 m 오르막을 걸어 올라온 뒤, GPS 가 끊긴 계단으로 6 m 를 더 오른다.
        s.go(25, climb = 0.2, walk = 1.2, acc = 6f)
        s.go(20, climb = 0.3)
        s.go(10)
        // 오르막은 땅의 높낮이라 빠지고, 계단도 마지막 GPS 뒤 몇 초는 지형으로 친다.
        assertTrue("rel=${s.state.rel}", s.state.rel in 1f..6.5f)
    }

    @Test fun groundIsUnknownUntilWalkingOutdoors() {
        val s = Sim()
        s.go(10)
        s.go(20, climb = 0.3)
        s.go(10)
        assertFalse(s.state.grounded)
        assertEquals(6f, s.state.rel, 0.6f)
        s.go(25, walk = 1.2, acc = 6f)
        assertTrue(s.state.grounded)
        assertEquals(0f, s.state.rel, 0.01f)
    }

    @Test fun rooftopIsNotTakenForGroundAfterShortWalk() {
        val s = Sim()
        s.go(30, walk = 1.2, acc = 6f)
        s.go(20)
        s.go(30, climb = 1.0)
        s.go(20)
        s.go(40, walk = 1.2, acc = 6f)
        assertEquals(30f, s.state.rel, 1f)
        s.go(120, walk = 1.2, acc = 6f)
        assertEquals(0f, s.state.rel, 0.01f)
    }

    @Test fun poorGpsDoesNotResetHeight() {
        val s = Sim()
        s.go(30, walk = 1.2, acc = 6f)
        s.go(20)
        s.go(20, climb = -0.4)
        s.go(10)
        // 지하 통로를 걷는 동안 부정확한 위치가 들어와도 지면으로 되돌리지 않는다.
        s.go(60, walk = 1.2, acc = 45f)
        assertEquals(-8f, s.state.rel, 0.6f)
    }

    @Test fun userCanMarkGroundAndSeedSurvivesRestart() {
        val s = Sim()
        s.go(10)
        s.go(20, climb = 0.5)
        s.go(10)
        s.t.setGroundHere()
        assertTrue(s.state.grounded)
        assertEquals(0f, s.state.rel, 0.01f)
        s.go(10, climb = -0.5)
        s.go(10)
        assertEquals(-5f, s.state.rel, 0.6f)

        val again = GroundTracker().also { it.seed(-5f) }
        assertNull(again.state)
        val v = again.onPressure(1000, pressureAt(10.0))!!
        assertTrue(v.grounded)
        assertEquals(-5f, v.rel, 0.01f)
    }

    @Test fun measurementGapStillCountsFastChange() {
        val t = GroundTracker()
        t.onPressure(1_000, pressureAt(50.0))
        t.onPressure(2_000, pressureAt(50.0))
        // 화면이 꺼져 1분 동안 못 쟀는데 그사이 12 m 올라와 있었다.
        val v = t.onPressure(62_000, pressureAt(62.0))!!
        assertEquals(12f, v.rel, 0.3f)
    }
}

class VerticalStatsTest {
    private fun pressureAt(h: Double): Float = (1013.25 * (1.0 - h / 44330.0).pow(5.255)).toFloat()
    private fun pt(h: Double, above: Float? = null) = TrackPoint(37.5, 126.9, 0.0, 0L, pressureAt(h), above)

    @Test fun sumsClimbAndDescentAndIgnoresWobble() {
        val p = VerticalStats.of(listOf(pt(100.0), pt(100.8), pt(99.5), pt(110.0), pt(110.6), pt(95.0, -5f), pt(101.0, 1f)))!!
        assertEquals(16.0, p.ascent, 1.0)
        assertEquals(15.0, p.descent, 1.0)
        assertEquals(-5f, p.lowest!!, 0f)
        assertEquals(1f, p.highest!!, 0f)
        assertEquals(7, p.heights.size)
        assertEquals(0f, p.heights.first(), 0f)
    }

    @Test fun routeWithoutPressureHasNoProfile() {
        assertNull(VerticalStats.of(listOf(TrackPoint(37.5, 126.9, 0.0, 0L), TrackPoint(37.6, 126.9, 0.0, 1L))))
        assertNull(VerticalStats.of(listOf(pt(100.0))))
    }
}
