package com.magicconch.survival.safety

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CheckInTest {
    private val t0 = 1_000_000L

    @Test
    fun `시각을 넘기면 알람, 유예가 끝나면 SOS 로 넘어간다`() {
        val armed = CheckInLogic.arm(t0, 60, impactWatch = false)
        assertEquals(t0 + 3_600_000L, armed.dueAt)
        assertEquals(armed, CheckInLogic.tick(armed, armed.dueAt - 1))
        val alerting = CheckInLogic.tick(armed, armed.dueAt)
        assertEquals(CheckInPhase.ALERTING, alerting.phase)
        assertEquals(armed.dueAt + CheckInLogic.DUE_GRACE_MS, alerting.graceUntil)
        assertEquals(alerting, CheckInLogic.tick(alerting, alerting.graceUntil - 1))
        assertEquals(CheckInPhase.ESCALATED, CheckInLogic.tick(alerting, alerting.graceUntil).phase)
    }

    @Test
    fun `한참 늦게 깨어나도 알람 없이 바로 SOS 가 나가지 않는다`() {
        val armed = CheckInLogic.arm(t0, 10, false)
        val late = armed.dueAt + 5 * 3_600_000L
        val s = CheckInLogic.tick(armed, late)
        assertEquals(CheckInPhase.ALERTING, s.phase)
        assertEquals(late + CheckInLogic.DUE_GRACE_MS, s.graceUntil)
    }

    @Test
    fun `연장하면 다시 지켜보는 단계로 돌아간다`() {
        val alerting = CheckInLogic.tick(CheckInLogic.arm(t0, 1, true), t0 + 60_000L)
        val again = CheckInLogic.extend(alerting, t0 + 90_000L, 30)
        assertEquals(CheckInPhase.ARMED, again.phase)
        assertEquals(t0 + 90_000L + 30 * 60_000L, again.dueAt)
        assertTrue(again.impactWatch)
        assertEquals(CheckInState(), CheckInLogic.extend(CheckInState(), t0, 30))
    }

    @Test
    fun `충격은 켜 두고 지켜보는 중일 때만 받는다`() {
        val on = CheckInLogic.arm(t0, 60, true)
        val hit = CheckInLogic.impact(on, t0 + 5)
        assertEquals(CheckInPhase.ALERTING, hit.phase)
        assertEquals(CheckInCause.IMPACT, hit.cause)
        assertEquals(t0 + 5 + CheckInLogic.IMPACT_GRACE_MS, hit.graceUntil)
        val off = CheckInLogic.arm(t0, 60, false)
        assertEquals(off, CheckInLogic.impact(off, t0 + 5))
        assertEquals(hit, CheckInLogic.impact(hit, t0 + 9))
    }

    @Test
    fun `시간은 범위 안으로 맞추고 다음 깨울 시각을 알려 준다`() {
        assertEquals(t0 + 60_000L, CheckInLogic.arm(t0, 0, false).dueAt)
        assertEquals(t0 + CheckInLogic.MAX_MINUTES * 60_000L, CheckInLogic.arm(t0, 999_999, false).dueAt)
        assertNull(CheckInLogic.nextWake(CheckInState()))
        assertNull(CheckInLogic.nextWake(CheckInState(CheckInPhase.ESCALATED)))
        assertEquals(5L, CheckInLogic.nextWake(CheckInState(CheckInPhase.ARMED, dueAt = 5L)))
        assertEquals(9L, CheckInLogic.nextWake(CheckInState(CheckInPhase.ALERTING, graceUntil = 9L)))
    }

    /** 50Hz 로 [ms] 동안 같은 크기의 표본을 넣고, 감지된 적이 있는지 돌려준다. */
    private fun feed(d: ImpactDetector, from: Long, ms: Long, mag: Float): Boolean {
        var hit = false
        var t = from
        while (t < from + ms) { if (d.onSample(t, mag)) hit = true; t += 20 }
        return hit
    }

    @Test
    fun `큰 충격 뒤 가만히 있으면 감지한다`() {
        val d = ImpactDetector()
        assertFalse(feed(d, 0, 5_000, 9.8f))
        assertFalse(d.onSample(5_000, 35f))
        assertTrue(feed(d, 5_020, 13_000, 9.8f))
    }

    @Test
    fun `충격 뒤 계속 움직이면 감지하지 않는다`() {
        val d = ImpactDetector()
        d.onSample(0, 40f)
        var hit = false
        var t = 20L
        // 걷는 것처럼 중력에서 크게 벗어나는 표본이 섞여 있다.
        while (t < 40_000) { if (d.onSample(t, if (t / 20 % 10 == 0L) 14f else 9.8f)) hit = true; t += 20 }
        assertFalse(hit)
    }

    @Test
    fun `충격이 없으면 가만히 있어도 감지하지 않는다`() {
        assertFalse(feed(ImpactDetector(), 0, 60_000, 9.8f))
    }
}
