package com.magicconch.survival.beacon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class BatteryUsageTest {
    private val minute = 60_000L
    private val wall = 20L * 24 * 60 * minute

    @Test fun learnsEachModeFromCompleteDischargeAndPreservesAcrossRestart() {
        val usage = BatteryUsage()
        for (i in 0..4) usage.add(BatteryUse.SCREEN_ON, 80 - i, false, i * 5 * minute, wall + i * 5 * minute)
        for (i in 0..4) usage.add(BatteryUse.SCREEN_OFF, 76 - i, false, (20 + i * 10) * minute, wall + (20 + i * 10) * minute)
        val restored = BatteryUsage().apply { restore(usage.dump()) }
        assertEquals(mapOf(
            BatteryUse.SCREEN_ON to BatteryEstimate(360, 3, 12.0),
            BatteryUse.SCREEN_OFF to BatteryEstimate(720, 3, 6.0),
        ), restored.estimates(72, wall + 60 * minute))
        assertEquals(emptyMap<BatteryUse, BatteryEstimate>(), restored.estimates(72, wall + 15 * 24 * 60 * minute))
    }

    @Test fun ignoresChargingAndPartialIntervalsAndModeTransitions() {
        val usage = BatteryUsage()
        assertFalse(usage.add(BatteryUse.SCREEN_ON, 80, false, 0, wall))
        assertFalse(usage.add(BatteryUse.SCREEN_ON, 79, false, 5 * minute, wall))
        assertFalse(usage.add(BatteryUse.SAVER, 78, false, 10 * minute, wall))
        assertFalse(usage.add(BatteryUse.SAVER, 77, false, 15 * minute, wall))
        assertFalse(usage.add(BatteryUse.SAVER, 77, true, 20 * minute, wall))
        assertFalse(usage.add(BatteryUse.SAVER, 77, false, 21 * minute, wall))
        assertFalse(usage.add(BatteryUse.SAVER, 74, false, 23 * minute, wall))
        assertEquals("", usage.dump())
    }
}
