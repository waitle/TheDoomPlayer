package com.magicconch.survival.tools

import com.magicconch.survival.location.Geo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BearingsTest {
    @Test
    fun backBearingWraps() {
        assertEquals(225.0, Bearings.back(45.0), 1e-9)
        assertEquals(10.0, Bearings.back(190.0), 1e-9)
    }

    @Test
    fun milsAreNato6400() {
        assertEquals(1600, Bearings.toMils(90.0))
        assertEquals(0, Bearings.toMils(359.99))
        assertEquals(180.0, Bearings.fromMils(3200.0), 1e-9)
        assertEquals("0320 mil", Bearings.format(18.0, mils = true))
        assertEquals("0°", Bearings.format(359.7, mils = false))
    }

    @Test
    fun magneticToTrueUsesEastPositive() = assertEquals(352.0, Bearings.magneticToTrue(0.0, -8.0), 1e-9)
}

class ResectionTest {
    private val me = 37.60 to 127.00
    private val peaks = listOf(37.63 to 127.01, 37.59 to 127.05, 37.57 to 126.97)

    private fun sight(p: Pair<Double, Double>, err: Double = 0.0) =
        Sighting(p.first, p.second, Geo.bearing(me.first, me.second, p.first, p.second) + err)

    @Test
    fun twoExactBearingsFindThePoint() {
        val r = Resection.solve(peaks.take(2).map { sight(it) })!!
        assertTrue(Geo.distance(me.first, me.second, r.lat, r.lon) < 15)
        assertFalse(r.pointBehind)
        assertTrue(r.bestCrossDeg > 60)
    }

    @Test
    fun threeNoisyBearingsStayClose() {
        val r = Resection.solve(peaks.mapIndexed { i, p -> sight(p, if (i == 0) 2.0 else -1.0) })!!
        val off = Geo.distance(me.first, me.second, r.lat, r.lon)
        assertTrue("off $off", off < 200)
        assertTrue(r.residualM > 1)
        assertTrue(r.errorPerDegreeM in 20.0..400.0)
    }

    @Test
    fun reversedBearingIsFlagged() {
        val s = listOf(sight(peaks[0]), sight(peaks[1]).let { it.copy(bearingTrue = Bearings.back(it.bearingTrue)) }, sight(peaks[2]))
        assertTrue(Resection.solve(s)!!.pointBehind)
    }

    @Test
    fun parallelOrTooFewFail() {
        assertNull(Resection.solve(listOf(sight(peaks[0]))))
        assertNull(Resection.solve(listOf(Sighting(37.6, 127.0, 90.0), Sighting(37.61, 127.0, 270.0))))
    }
}

class DeadReckoningTest {
    @Test
    fun squareWalkReturnsHome() {
        val d = DeadReckoning(37.5, 127.0)
        listOf(0.0, 90.0, 180.0, 270.0).forEach { d.add(it, 100.0, 133) }
        assertEquals(400.0, d.walkedM, 1e-9)
        assertEquals(532, d.steps)
        assertTrue(d.offsetM < 1e-6)
        assertNull(d.homeBearing)
    }

    @Test
    fun positionAndHomeBearing() {
        val d = DeadReckoning(37.5, 127.0)
        d.add(90.0, 1000.0)
        val p = d.position()!!
        assertEquals(1000.0, Geo.distance(37.5, 127.0, p.first, p.second), 2.0)
        assertEquals(270.0, d.homeBearing!!, 1e-6)
        assertNotNull(p)
        assertNull(DeadReckoning(null, null).position())
    }

    @Test
    fun strideCalibration() {
        assertEquals(0.8, DeadReckoning.strideFrom(100.0, 125)!!, 1e-9)
        assertNull(DeadReckoning.strideFrom(100.0, 5))
        assertNull(DeadReckoning.strideFrom(100.0, 40)) // 2.5 m 보폭은 걸음이 아니다
        assertEquals(133, DeadReckoning.stepsPer100m(0.75))
    }
}
