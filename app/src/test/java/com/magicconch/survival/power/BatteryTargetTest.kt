package com.magicconch.survival.power

import com.magicconch.survival.beacon.BatteryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryTargetTest {
    private val hour = BatteryTarget.HOUR_MS
    private val now = 1_800_000_000_000L

    @Test fun remainingBudgetUsesTheOriginalDeadlineAcrossRestarts() {
        for (hours in BatteryTarget.choices) {
            val plan = BatteryTarget(hours, now + hours * hour)
            val restored = BatteryTarget.decode(plan.encode(), now + hour)!!
            assertEquals(plan, restored)
            val budget = restored.budget(now + hour, BatteryState(60, false, 12 * 60))!!
            assertEquals(60.0 / (hours - 1), budget.percentPerHour!!, 0.0001)
            assertTrue(budget.save)
            assertNull(plan.budget(plan.until, BatteryState(45, false, 100)))
            assertNull(BatteryTarget.decode(plan.encode(), plan.until))
            assertNull(BatteryTarget.decode(plan.encode(), now - hour))
        }
        assertNull(BatteryTarget.decode("12,broken", now))
        assertNull(BatteryTarget.decode("12,${now + hour}", now))
    }

    @Test fun chargingAndAnImprovedSaverEstimateDoNotCauseFeedback() {
        val target = BatteryTarget(48, now + 48 * hour)
        val baseline = BatteryState(90, false, 30 * 60)
        assertTrue(target.budget(now, baseline)!!.save)
        assertTrue(target.budget(now, baseline.copy(remainingMin = 60 * 60))!!.save)
        assertFalse(target.budget(now, baseline.copy(charging = true))!!.save)
        assertFalse(target.budget(now + 19 * hour, baseline)!!.save)
        assertTrue(target.budget(now, BatteryState(80, false, null))!!.save)
        assertNull(target.budget(now, BatteryState.UNKNOWN)!!.percentPerHour)
    }
}
