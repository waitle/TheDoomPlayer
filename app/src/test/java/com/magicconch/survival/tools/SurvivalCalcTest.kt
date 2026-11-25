package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SurvivalCalcTest {
    @Test fun bleachMatchesCdcTable() {
        // CDC: 6% 1 L 2방울, 1갤런 8방울. 8.25% 1갤런 6방울. 흐린 물은 두 배.
        assertEquals(2, SurvivalCalc.bleachDrops(1.0, 6.0, cloudy = false))
        assertEquals(8, SurvivalCalc.bleachDrops(3.785, 6.0, cloudy = false))
        assertEquals(6, SurvivalCalc.bleachDrops(3.785, 8.25, cloudy = false))
        assertEquals(16, SurvivalCalc.bleachDrops(3.785, 6.0, cloudy = true))
        // 4% 락스는 6% 보다 1.5배 더 넣는다.
        assertEquals(12, SurvivalCalc.bleachDrops(3.785, 4.0, cloudy = false))
        assertNull(SurvivalCalc.bleachDrops(0.0, 6.0, false))
        assertNull(SurvivalCalc.bleachDrops(1.0, 0.5, false))
    }

    @Test fun boilLongerHigh() {
        assertEquals(1, SurvivalCalc.boilMinutes(null))
        assertEquals(1, SurvivalCalc.boilMinutes(1999.0))
        assertEquals(3, SurvivalCalc.boilMinutes(2400.0))
    }

    @Test fun stockScales() {
        val s = SurvivalCalc.stock(4, 3, hotOrActive = false)!!
        assertEquals(36.0, s.waterL, 1e-9)
        assertEquals(24_000, s.kcal)
        assertEquals(54.0, SurvivalCalc.stock(4, 3, hotOrActive = true)!!.waterL, 1e-9)
        assertNull(SurvivalCalc.stock(0, 3, false))
    }

    @Test fun falloutSevenTenRule() {
        val at7 = SurvivalCalc.falloutRate(100.0, 1.0, 7.0)!!
        assertEquals(9.68, at7, 0.05)
        val at49 = SurvivalCalc.falloutRate(100.0, 1.0, 49.0)!!
        assertEquals(0.937, at49, 0.01)
        // 다른 시각에 잰 값으로도 같은 곡선을 따른다.
        assertEquals(at49, SurvivalCalc.falloutRate(at7, 7.0, 49.0)!!, 1e-9)
        assertEquals(161.2, SurvivalCalc.falloutDose(100.0, 1.0, 1.0, 7.0)!!, 0.5)
        val until = SurvivalCalc.falloutHoursUntil(100.0, 1.0, 10.0)!!
        assertEquals(10.0, SurvivalCalc.falloutRate(100.0, 1.0, until)!!, 1e-6)
        assertEquals(3.0, SurvivalCalc.falloutHoursUntil(1.0, 3.0, 5.0)!!, 0.0)
    }

    @Test fun windChillMatchesTable() {
        assertEquals(-19.5, SurvivalCalc.windChill(-10.0, 30.0)!!, 0.1)
        assertNull(SurvivalCalc.windChill(15.0, 30.0))
        assertNull(SurvivalCalc.windChill(-5.0, 3.0))
        assertEquals(SurvivalCalc.ColdRisk.FROSTBITE_10, SurvivalCalc.coldRisk(-42.0))
        assertEquals(SurvivalCalc.ColdRisk.LOW, SurvivalCalc.coldRisk(-10.0))
    }

    @Test fun heatIndexMatchesNwsChart() {
        // NWS 표: 90°F·70% → 106°F(41.1°C)
        val hi = SurvivalCalc.heatIndex(32.2, 70.0)!!
        assertTrue("got $hi", hi in 40.3..42.0)
        assertEquals(SurvivalCalc.HeatRisk.DANGER, SurvivalCalc.heatRisk(hi))
        // 서늘하면 기온과 거의 같다.
        assertEquals(20.0, SurvivalCalc.heatIndex(20.0, 50.0)!!, 1.0)
    }

    @Test fun parseAcceptsComma() {
        assertEquals(4.5, SurvivalCalc.parse(" 4,5 ")!!, 0.0)
        assertNull(SurvivalCalc.parse("abc"))
    }
}
