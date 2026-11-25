package com.magicconch.survival.satellite

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LivePacerTest {
    /** 화질 q 의 640×480 JPEG 크기를 대충 흉내 낸다(q15 ≈ 12KB, q60 ≈ 27KB). 반 해상도는 약 1/3. */
    private fun frameBytes(q: Int, half: Boolean) = (7_000 + q * 330) / (if (half) 3 else 1)

    private class Result(val throughput: Double, val maxDelayMs: Long, val fps: Double, val quality: Int, val half: Boolean)

    /**
     * 한 줄로 [capacity] 바이트/초만 흘리는 연결을 흉내 낸다. 카메라 장면은 늘 있다. 받는 쪽은 다 받은 장을 [ackDelayMs] 뒤에 알린다.
     * 장면을 찍은 때부터 받는 쪽에 다 닿은 때까지가 지연이다.
     */
    private fun simulate(capacity: Long, seconds: Int, ackDelayMs: Long = 30, capacityAfter: Long? = null): Result {
        val p = LivePacer()
        val queue = ArrayDeque<Triple<Long, Int, Long>>() // 순번, 남은 바이트, 보낸 시각
        val acks = ArrayDeque<Pair<Long, Long>>() // 알릴 시각, 순번
        var n = 0L
        var deliveredBytes = 0L
        var deliveredFrames = 0
        var maxDelay = 0L
        val end = seconds * 1000L
        var t = 0L
        while (t < end) {
            val cap = if (capacityAfter != null && t >= end / 2) capacityAfter else capacity
            while (acks.isNotEmpty() && acks.first().first <= t) p.onAck(acks.removeFirst().second, t)
            if (p.canSend()) {
                val bytes = frameBytes(p.quality, p.half)
                p.onSent(++n, bytes, t)
                queue.addLast(Triple(n, bytes, t))
            }
            var budget = cap / 100 // 10ms 동안 흐르는 바이트
            while (budget > 0 && queue.isNotEmpty()) {
                val (id, left, at) = queue.removeFirst()
                if (left <= budget) {
                    budget -= left
                    acks.addLast(t + ackDelayMs to id)
                    if (t >= end - 5_000) {
                        deliveredFrames++
                        maxDelay = maxOf(maxDelay, t - at)
                    }
                } else {
                    queue.addFirst(Triple(id, left - budget.toInt(), at))
                    budget = 0
                }
            }
            if (t >= end - 5_000) deliveredBytes += (cap / 100 - budget)
            t += 10
        }
        return Result(deliveredBytes / 5.0, maxDelay, deliveredFrames / 5.0, p.quality, p.half)
    }

    @Test
    fun slowLinkHalvesResolutionAndKeepsDelayShort() {
        val r = simulate(capacity = 35_000, seconds = 30)
        assertTrue("half", r.half)
        assertTrue("throughput ${r.throughput}", r.throughput >= 35_000 * 0.8)
        assertTrue("delay ${r.maxDelayMs}", r.maxDelayMs <= 700)
        assertTrue("fps ${r.fps}", r.fps >= 3.5)
    }

    @Test
    fun fastLinkKeepsFullResolution() {
        val r = simulate(capacity = 200_000, seconds = 30)
        assertFalse("half", r.half)
        assertTrue("q ${r.quality}", r.quality >= 40)
        assertTrue("delay ${r.maxDelayMs}", r.maxDelayMs <= 600)
    }

    @Test
    fun halfKeepsEveryOtherPixel() {
        val w = 8
        val h = 4
        val nv21 = ByteArray(w * h * 3 / 2) { it.toByte() }
        val f = LiveScale.half(LiveFrame(nv21, w, h, 90))
        assertTrue(f.width == 4 && f.height == 2 && f.rotation == 90 && f.nv21.size == 12)
        // Y: (0,0),(2,0),(4,0),(6,0) / (0,2)... = 0,2,4,6 / 16,18,20,22
        assertTrue(f.nv21.copyOfRange(0, 8).contentEquals(byteArrayOf(0, 2, 4, 6, 16, 18, 20, 22)))
        // VU: 원래 첫 줄(32부터)의 0번·2번 짝 = 32,33 / 36,37
        assertTrue(f.nv21.copyOfRange(8, 12).contentEquals(byteArrayOf(32, 33, 36, 37)))
    }

    @Test
    fun followsALinkThatSlowsDown() {
        val r = simulate(capacity = 120_000, seconds = 40, capacityAfter = 30_000)
        assertTrue("delay ${r.maxDelayMs}", r.maxDelayMs <= 1_500)
        assertTrue("throughput ${r.throughput}", r.throughput >= 30_000 * 0.8)
    }

    @Test
    fun alwaysAllowsOneFrameAndIgnoresUnknownAcks() {
        val p = LivePacer()
        assertTrue(p.canSend())
        p.onSent(1, 200_000, 0)
        assertFalse(p.canSend())
        assertFalse(p.onAck(7, 10))
        assertTrue(p.onAck(1, 500))
        assertTrue(p.canSend())
    }
}
