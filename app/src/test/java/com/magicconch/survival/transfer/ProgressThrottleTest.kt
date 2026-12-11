package com.magicconch.survival.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/** 보내는 쪽 진행량 묶기([ProgressThrottle]). 화면에 올리는 횟수는 줄이되 올린 양의 합은 보낸 양과 같아야 한다. */
class ProgressThrottleTest {
    private var now = 10_000L
    private val emitted = ArrayList<Long>()
    private fun throttle(intervalMs: Long = 300L) = ProgressThrottle(intervalMs, { now }) { emitted += it }

    @Test fun holdsProgressUntilTheIntervalHasPassed() {
        val t = throttle()
        t.add(10)
        now += 100; t.add(20)
        now += 199; t.add(30)
        // 만든 지 299ms. 아직 올리지 않는다.
        assertEquals(emptyList<Long>(), emitted)
        now += 1; t.add(40)
        assertEquals(listOf(100L), emitted)
        // 올린 때부터 다시 잰다.
        now += 299; t.add(5)
        assertEquals(listOf(100L), emitted)
        now += 1; t.add(6)
        assertEquals(listOf(100L, 11L), emitted)
    }

    @Test fun firstProgressAfterAQuietSpellGoesOutAtOnce() {
        val t = throttle()
        now += 5_000
        t.add(7)
        assertEquals(listOf(7L), emitted)
    }

    @Test fun flushSendsWhatIsLeftAndNothingWhenEmpty() {
        val t = throttle()
        t.flush()
        assertEquals(emptyList<Long>(), emitted)
        t.add(3); t.add(4)
        assertEquals(emptyList<Long>(), emitted)
        t.flush()
        assertEquals(listOf(7L), emitted)
        // 이미 올린 양을 다시 올리지 않는다.
        t.flush()
        assertEquals(listOf(7L), emitted)
        // 남은 것 없이 간격이 지나도 0 을 올리지 않는다.
        now += 1_000; t.add(0)
        assertEquals(listOf(7L), emitted)
    }

    @Test fun manyChunksBecomeFewUpdatesWithTheSameTotal() {
        val t = throttle()
        // 1MB 조각을 10ms 마다 3초 동안 보낸다.
        repeat(300) { now += 10; t.add(1L shl 20) }
        t.flush()
        assertEquals(300L shl 20, emitted.sum())
        // 300번이 0.3초마다 한 번, 열 번으로 줄어든다.
        assertEquals(List(10) { 30L shl 20 }, emitted)
    }

    @Test fun totalIsExactWhenConnectionsReportAtTheSameTime() {
        val total = AtomicLong()
        val updates = AtomicInteger()
        val t = ProgressThrottle(1L, { System.nanoTime() / 1_000_000 }) { total.addAndGet(it); updates.incrementAndGet() }
        val threads = List(4) { thread { repeat(50_000) { t.add(3) } } }
        threads.forEach { it.join() }
        t.flush()
        assertEquals(4L * 50_000 * 3, total.get())
        assertTrue(updates.get() >= 1)
    }
}
