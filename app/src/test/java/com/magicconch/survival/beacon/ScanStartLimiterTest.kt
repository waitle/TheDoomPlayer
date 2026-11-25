package com.magicconch.survival.beacon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanStartLimiterTest {
    @Test fun allowsStartsUpToTheLimit() {
        val l = ScanStartLimiter()
        repeat(ScanStartLimiter.MAX_STARTS) { i ->
            assertEquals(0L, l.waitMs(i * 1_000L))
            l.record(i * 1_000L)
        }
        assertTrue(l.waitMs(4_000L) > 0)
    }

    @Test fun staysUnderTheSystemLimitOfFiveIn30Seconds() {
        // 시스템은 앱 전체로 30초에 5번을 센다. 비콘만으로 그 한도를 채우지 않는다.
        assertTrue(ScanStartLimiter.MAX_STARTS < 5)
        assertEquals(30_000L, ScanStartLimiter.WINDOW_MS)
    }

    @Test fun waitsUntilTheOldestStartLeavesTheWindow() {
        val l = ScanStartLimiter()
        listOf(0L, 2_000L, 4_000L, 6_000L).forEach { l.record(it) }
        val wait = l.waitMs(10_000L)
        assertEquals(30_000L - 10_000L + ScanStartLimiter.MARGIN_MS, wait)
        // 기다린 뒤에는 바로 시작할 수 있다.
        assertEquals(0L, l.waitMs(10_000L + wait))
    }

    @Test fun neverWaitsLongerThanTheWindow() {
        val l = ScanStartLimiter()
        repeat(20) { l.record(it.toLong()) }
        assertTrue(l.waitMs(20L) <= ScanStartLimiter.WINDOW_MS + ScanStartLimiter.MARGIN_MS)
    }

    @Test fun aBluetoothRestartAfterQuietUseStartsAtOnce() {
        // 껐다 켠 직후 다시 시작하는 스캔은, 그 전 30초에 재시작이 몰리지 않았다면 미루지 않는다.
        val l = ScanStartLimiter()
        l.record(0L)
        assertEquals(0L, l.waitMs(45_000L))
    }

    @Test fun lessUrgentScansLeaveRoomForUrgentOnes() {
        val l = ScanStartLimiter()
        listOf(0L, 1_000L, 2_000L).forEach { l.record(it) }
        assertEquals(0L, l.waitMs(3_000L))
        // 자리 하나를 남기는 쪽은 가장 오래된 시작이 창을 벗어날 때까지 기다린다.
        assertEquals(30_000L - 3_000L + ScanStartLimiter.MARGIN_MS, l.waitMs(3_000L, reserve = 1))
        assertEquals(0L, l.waitMs(30_000L + ScanStartLimiter.MARGIN_MS, reserve = 1))
    }

    @Test fun unthrottledStartsBeyondTheLimitStillClearInOrder() {
        // 미루지 않는 스캔이 한도를 넘겨 적혀도, 창 안의 시작이 한도 아래로 내려가는 때를 정확히 알려 준다.
        val l = ScanStartLimiter()
        (0L until 6L).forEach { l.record(it * 1_000L) }
        val wait = l.waitMs(6_000L)
        assertEquals(2_000L + 30_000L - 6_000L + ScanStartLimiter.MARGIN_MS, wait)
        assertEquals(0L, l.waitMs(6_000L + wait))
    }

    @Test fun reservingEverythingStillAllowsOneStart() {
        val l = ScanStartLimiter()
        assertEquals(0L, l.waitMs(0L, reserve = 99))
        l.record(0L)
        assertTrue(l.waitMs(1L, reserve = 99) > 0)
    }

    @Test fun aFloodOfStartsDoesNotGrowWithoutBound() {
        val l = ScanStartLimiter()
        repeat(1_000) { l.record(it.toLong()) }
        // 가장 최근 것들만 남아도 기다릴 시간은 그대로 맞다.
        assertEquals(996L + 30_000L - 1_000L + ScanStartLimiter.MARGIN_MS, l.waitMs(1_000L))
        assertEquals(0L, l.waitMs(31_000L + ScanStartLimiter.MARGIN_MS))
    }
}
