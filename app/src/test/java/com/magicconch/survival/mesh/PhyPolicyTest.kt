package com.magicconch.survival.mesh

import com.magicconch.survival.mesh.PhyPolicy.Change
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhyPolicyTest {
    private fun via(
        coded: Boolean = true, legacy: Boolean = true, legacyRssi: Float = -90f,
        codedFailures: Int = 0, legacyFailures: Int = 0,
    ) = PhyPolicy.connectViaCoded(coded, legacy, legacyRssi, codedFailures, legacyFailures)

    @Test fun onlyCodedSeenConnectsCoded() = assertTrue(via(legacy = false))

    @Test fun onlyLegacySeenConnectsLegacy() = assertFalse(via(coded = false))

    @Test fun neitherFreshFallsBackToLegacy() = assertFalse(via(coded = false, legacy = false))

    @Test fun bothSeenWeakLegacyPrefersCoded() = assertTrue(via(legacyRssi = -88f))

    @Test fun bothSeenStrongLegacyPrefers1M() = assertFalse(via(legacyRssi = -60f))

    @Test fun legacyThresholdIsInclusiveOfStrong() = assertFalse(via(legacyRssi = PhyPolicy.UP_RSSI))

    @Test fun repeatedCodedFailuresSwitchToLegacy() = assertFalse(via(legacyRssi = -90f, codedFailures = 2))

    @Test fun repeatedLegacyFailuresSwitchToCoded() = assertTrue(via(legacyRssi = -60f, legacyFailures = 2))

    @Test fun bothPathsFailingFallsBackToSignalRule() {
        assertTrue(via(legacyRssi = -90f, codedFailures = 3, legacyFailures = 3))
        assertFalse(via(legacyRssi = -60f, codedFailures = 3, legacyFailures = 3))
    }

    @Test fun oneFailureDoesNotChangePath() = assertTrue(via(legacyRssi = -90f, codedFailures = 1))

    @Test fun strongSignalOnCodedMovesTo1MAfterConfirmations() {
        val t = PhyPolicy.Trend()
        assertEquals(Change.NONE, t.onRssi(-55, coded = true, now = 0))
        assertEquals(Change.TO_1M, t.onRssi(-55, coded = true, now = 5_000))
    }

    @Test fun weakSignalOn1MMovesToCodedAfterConfirmations() {
        val t = PhyPolicy.Trend()
        assertEquals(Change.NONE, t.onRssi(-92, coded = false, now = 0))
        assertEquals(Change.TO_CODED, t.onRssi(-92, coded = false, now = 5_000))
    }

    @Test fun middleBandNeverSwitches() {
        val coded = PhyPolicy.Trend()
        val oneM = PhyPolicy.Trend()
        repeat(10) { i ->
            assertEquals(Change.NONE, coded.onRssi(-78, coded = true, now = i * 5_000L))
            assertEquals(Change.NONE, oneM.onRssi(-78, coded = false, now = i * 5_000L))
        }
    }

    @Test fun codedLinkIgnoresWeakAnd1MLinkIgnoresStrong() {
        val coded = PhyPolicy.Trend()
        val oneM = PhyPolicy.Trend()
        repeat(5) { i ->
            assertEquals(Change.NONE, coded.onRssi(-95, coded = true, now = i * 5_000L))
            assertEquals(Change.NONE, oneM.onRssi(-50, coded = false, now = i * 5_000L))
        }
    }

    @Test fun singleStrongSampleDoesNotSwitch() {
        val t = PhyPolicy.Trend()
        t.onRssi(-80, coded = true, now = 0)
        assertEquals(Change.NONE, t.onRssi(-40, coded = true, now = 5_000)) // 강한 판단이 한 번뿐이라 아직 전환하지 않는다.
    }

    @Test fun votesResetWhenSignalDipsBetweenSamples() {
        val t = PhyPolicy.Trend()
        assertEquals(Change.NONE, t.onRssi(-50, coded = true, now = 0))
        assertEquals(Change.NONE, t.onRssi(-105, coded = true, now = 5_000)) // 평균이 -72로 내려가 표가 초기화된다.
        assertEquals(Change.NONE, t.onRssi(-50, coded = true, now = 10_000))
    }

    @Test fun cooldownBlocksRepeatedRequests() {
        val t = PhyPolicy.Trend()
        t.onRssi(-50, coded = true, now = 0)
        assertEquals(Change.TO_1M, t.onRssi(-50, coded = true, now = 5_000))
        // 요청이 거부되어 여전히 Coded인 상황.
        assertEquals(Change.NONE, t.onRssi(-50, coded = true, now = 10_000))
        assertEquals(Change.NONE, t.onRssi(-50, coded = true, now = 15_000))
        assertEquals(Change.NONE, t.onRssi(-50, coded = true, now = 34_000))
        assertEquals(Change.TO_1M, t.onRssi(-50, coded = true, now = 36_000))
    }

    @Test fun firstRequestIsNotBlockedByAnEarlyClock() {
        val t = PhyPolicy.Trend()
        t.onRssi(-50, coded = true, now = 0)
        assertEquals(Change.TO_1M, t.onRssi(-50, coded = true, now = 1))
    }

    @Test fun invalidRssiIsIgnored() {
        val t = PhyPolicy.Trend()
        assertEquals(Change.NONE, t.onRssi(127, coded = true, now = 0))
        assertEquals(Change.NONE, t.onRssi(0, coded = false, now = 5_000))
        assertNull(t.rssi)
    }

    @Test fun averageSmoothsSamples() {
        val t = PhyPolicy.Trend()
        t.onRssi(-60, coded = false, now = 0)
        t.onRssi(-100, coded = false, now = 1)
        assertEquals(-76f, t.rssi!!, 0.01f)
    }
}
