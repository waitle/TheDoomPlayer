package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RainForecastTest {
    private val now = 1_700_000_000_000L
    private val min = 60_000L

    /** [hours] 시간 동안 30초마다, 시간당 [rate] hPa 로 변하는 기록. [stepAt] 분 전에 [step] hPa 계단을 넣는다. */
    private fun hist(hours: Double, rate: Float, stepAt: Int? = null, step: Float = 0f): List<Pair<Long, Float>> {
        val n = (hours * 120).toInt()
        return (n downTo 0).map { i ->
            val t = now - i * 30_000L
            val h = -i / 120f
            val jump = if (stepAt != null && i * 30_000L < stepAt * min) step else 0f
            t to 1005f + rate * h + jump
        }
    }

    private fun outlook(h: List<Pair<Long, Float>>, month: Int = 4, amb: Ambient? = null) =
        RainForecast.outlook(h, now, month, 14f, amb)

    @Test
    fun needsOneHourOfHistory() {
        assertNull(outlook(hist(0.5, 0f)))
        assertNotNull(outlook(hist(1.2, 0f)))
        assertNull(outlook(emptyList()))
    }

    @Test
    fun staleHistoryGivesNothing() {
        val old = hist(6.5, 0f).map { it.first - 60 * min to it.second }
        assertNull(outlook(old))
    }

    @Test
    fun historyLengthPicksTier() {
        assertEquals(1, outlook(hist(1.5, 0f))!!.historyHours)
        assertEquals(3, outlook(hist(3.5, 0f))!!.historyHours)
        assertEquals(6, outlook(hist(6.5, 0f))!!.historyHours)
    }

    @Test
    fun probabilitiesAreValidForEverySeason() {
        for (month in 1..12) for (rate in listOf(-3f, 0f, 3f)) {
            val o = outlook(hist(6.5, rate), month)!!
            assertEquals(4, o.windows.size)
            o.windows.forEach { assertTrue(it.p in 0f..1f && it.base in 0f..1f) }
        }
    }

    @Test
    fun fallingPressureRaisesTheChance() {
        for (month in listOf(1, 4, 7, 10)) {
            val fall = outlook(hist(6.5, -1.5f), month)!!
            val rise = outlook(hist(6.5, 1.5f), month)!!
            for (w in 0..3) assertTrue("month $month window $w", fall.windows[w].p > rise.windows[w].p)
        }
    }

    @Test
    fun humidAirRaisesTheChance() {
        val h = hist(6.5, -0.3f)
        val wet = outlook(h, 7, Ambient(24f, 96f, now - 10 * min, manual = true))!!
        val dry = outlook(h, 7, Ambient(30f, 35f, now - 10 * min, manual = true))!!
        assertTrue(wet.humid && dry.humid)
        for (w in 0..3) assertTrue(wet.windows[w].p > dry.windows[w].p)
    }

    @Test
    fun expiredManualReadingIsIgnored() {
        val h = hist(6.5, 0f)
        val o = outlook(h, 7, Ambient(24f, 96f, now - 3 * 60 * min, manual = true))!!
        assertFalse(o.humid)
        assertEquals(outlook(h, 7)!!.windows, o.windows)
    }

    @Test
    fun altitudeStepIsRemoved() {
        // 90분 전에 5 hPa(약 40 m 오름) 계단: 날씨 변화로 치면 안 된다.
        val flat = outlook(hist(6.5, 0f))!!
        val climbed = outlook(hist(6.5, 0f, stepAt = 90, step = -5f))!!
        assertTrue(climbed.moved)
        assertFalse(flat.moved)
        for (w in 0..3) assertEquals(flat.windows[w].p, climbed.windows[w].p, 0.02f)
    }

    @Test
    fun slowWeatherFallIsKept() {
        val s = RainForecast.compensate(hist(6.5, -3f))
        assertNull(s.lastMove)
        assertEquals(-19.5f,s.points.last().second - s.points.first().second, 1f)
    }

    @Test
    fun levelFollowsProbability() {
        fun o(p: Float, base: Float) = RainOutlook(now, listOf(RainWindow(0, 1, p, base, 0.1f)), 6, false, false)
        assertEquals(RainLevel.LOW, o(0.2f, 0.1f).level)
        assertEquals(RainLevel.POSSIBLE, o(0.35f, 0.1f).level)
        assertEquals(RainLevel.LOW, o(0.35f, 0.3f).level) // 평소와 다르지 않으면 알리지 않는다
        assertEquals(RainLevel.LIKELY, o(0.6f, 0.3f).level)
    }

    @Test
    fun dewDepressionMatchesKnownValues() {
        assertEquals(0f, RainForecast.dewDepression(20f, 100f), 0.05f)
        assertEquals(10.7f, RainForecast.dewDepression(20f, 50f), 0.3f)
    }
}
