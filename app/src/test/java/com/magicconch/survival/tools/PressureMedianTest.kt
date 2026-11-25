package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PressureMedianTest {
    /** [from] 부터 0.2초마다 [values] 를 차례로 넣는다. 마지막으로 넣은 시각을 돌려준다. */
    private fun PressureMedian.feed(from: Long, values: List<Float>): Long {
        values.forEachIndexed { i, v -> add(from + i * 200L, v) }
        return from + (values.size - 1) * 200L
    }

    @Test fun givesNothingUntilFiveSecondsAreMeasured() {
        val m = PressureMedian()
        assertNull(m.median(0))
        val at = m.feed(1_000, List(25) { 1000f })
        // 4.8초까지 쟀다.
        assertNull(m.median(at))
        m.add(6_000, 1000f)
        assertEquals(1000f, m.median(6_000)!!, 0f)
    }

    @Test fun spikesDoNotMoveTheMedian() {
        val m = PressureMedian()
        val at = m.feed(0, List(26) { i -> if (i % 6 == 0) 1003f else 1000f + i * 0.001f })
        // 평균이면 0.6 hPa(약 5 m) 가까이 끌려갔을 값이다.
        assertEquals(1000.013f, m.median(at)!!, 0.005f)
    }

    @Test fun onlyTheLastFiveSecondsCount() {
        val m = PressureMedian()
        m.feed(0, List(26) { 1000f })
        val at = m.feed(5_200, List(26) { 990f })
        assertEquals(990f, m.median(at)!!, 0f)
    }

    @Test fun evenCountAveragesTheMiddleTwo() {
        val m = PressureMedian()
        m.add(0, 1000f)
        m.add(1_000, 1004f)
        m.add(3_000, 1001f)
        m.add(5_000, 1002f)
        assertEquals(1001.5f, m.median(5_000)!!, 0.001f)
    }

    @Test fun staleOrInterruptedMeasurementStartsOver() {
        val m = PressureMedian()
        val at = m.feed(0, List(26) { 1000f })
        assertEquals(1000f, m.median(at + 9_000)!!, 0f)
        // 센서가 닫힌 채 시간이 지났다.
        assertNull(m.median(at + 11_000))
        // 한 시간 뒤 다시 재기 시작하면 예전 값과 섞지 않고 5초를 새로 채운다.
        val later = at + 3_600_000
        m.add(later, 990f)
        assertNull(m.median(later))
        val end = m.feed(later + 200, List(25) { 990f })
        assertEquals(990f, m.median(end)!!, 0f)
        m.reset()
        assertNull(m.median(end))
    }

    @Test fun burstHandedOverAtOnceFillsTheWindowByMeasuredTime() {
        val m = PressureMedian()
        // 화면이 꺼진 15초 동안 센서가 모아 둔 값이 깨어난 순간(받은 시각 20초) 한꺼번에 온다.
        for (i in 0..75) m.add(5_000 + i * 200L, if (i < 50) 1000f else 999f, arrivedMs = 20_000)
        assertEquals(999f, m.median(20_050)!!, 0f)
        // 잰 시각의 기준이 받은 시각과 달라도(기기마다 다르다) 간격만 맞으면 된다.
        val off = PressureMedian()
        for (i in 0..25) off.add(900_000_000L + i * 200L, 1000f, arrivedMs = 20_000)
        assertEquals(1000f, off.median(20_050)!!, 0f)
        assertNull(off.median(31_000))
    }

    @Test fun sparseSamplesNeverPassForFiveSecondsOfMeasuring() {
        val m = PressureMedian()
        // 5초에 한 번 깨어날 때만 하나씩 받는 기기.
        for (i in 0..20) {
            m.add(i * 5_000L, 1000f)
            assertNull(m.median(i * 5_000L))
        }
    }

    @Test fun shortBreakDoesNotLeaveOneSampleAsTheMedian() {
        val m = PressureMedian()
        val at = m.feed(0, List(26) { 1000f })
        // 3초 끊겼다가 튄 값 하나가 들어왔다.
        m.add(at + 3_000, 1003f)
        assertNull(m.median(at + 3_000))
        val end = m.feed(at + 3_200, List(25) { 1000f })
        assertEquals(1000f, m.median(end)!!, 0f)
    }

    @Test fun unreadSensorValueIsIgnored() {
        val m = PressureMedian()
        m.add(0, 0f)
        m.add(100, Float.NaN)
        assertNull(m.median(100))
        val at = m.feed(200, List(26) { 1000f })
        m.add(at, 0f)
        assertEquals(1000f, m.median(at)!!, 0f)
    }
}
