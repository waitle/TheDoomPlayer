package com.magicconch.survival.power

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerSaverTest {
    // ---------- 켜짐 조건 ----------

    @Test fun manualAlwaysWins() {
        assertTrue(PowerPolicy.isActive(manual = true, auto = false, percent = 100, charging = true))
        assertTrue(PowerPolicy.isActive(manual = true, auto = true, percent = 100, charging = false))
    }

    @Test fun autoNeedsLowBatteryAndNoCharger() {
        assertTrue(PowerPolicy.isActive(manual = false, auto = true, percent = 20, charging = false))
        assertTrue(PowerPolicy.isActive(manual = false, auto = true, percent = 0, charging = false))
        assertFalse(PowerPolicy.isActive(manual = false, auto = true, percent = 21, charging = false))
        assertFalse(PowerPolicy.isActive(manual = false, auto = true, percent = 5, charging = true))
    }

    @Test fun autoOffNeverTurnsOnByItself() {
        assertFalse(PowerPolicy.isActive(manual = false, auto = false, percent = 1, charging = false))
    }

    @Test fun unknownBatteryDoesNotTriggerAuto() {
        assertFalse(PowerPolicy.isActive(manual = false, auto = true, percent = -1, charging = false))
    }

    // ---------- 위치·비콘 ----------

    @Test fun locationIntervalOnlyGrows() {
        assertEquals(1_000L, PowerPolicy.locationIntervalMs(1_000L, saver = false))
        assertEquals(10_000L, PowerPolicy.locationIntervalMs(1_000L, saver = true))
        assertEquals(30_000L, PowerPolicy.locationIntervalMs(30_000L, saver = true))
    }

    @Test fun trackingIsSparserInSaver() {
        assertTrue(PowerPolicy.trackIntervalMs(true) > PowerPolicy.trackIntervalMs(false))
        assertTrue(PowerPolicy.trackMinDistanceM(true) > PowerPolicy.trackMinDistanceM(false))
    }

    @Test fun beaconCyclesAreLongerInSaver() {
        assertTrue(PowerPolicy.beaconTickMs(true) > PowerPolicy.beaconTickMs(false))
        assertTrue(PowerPolicy.beaconRefreshMs(true) > PowerPolicy.beaconRefreshMs(false))
    }

    @Test fun advertisingIsBalancedNormallyAndLowPowerInSaver() {
        for (sos in listOf(false, true)) {
            assertEquals(AdvRate.BALANCED, PowerPolicy.beaconAdvRate(sos = sos, saver = false))
            assertEquals(AdvRate.LOW_POWER, PowerPolicy.beaconAdvRate(sos = sos, saver = true))
        }
    }

    @Test fun findingAndRadarKeepTheirScanRateInSaver() {
        assertEquals(ScanRate.LOW_LATENCY, PowerPolicy.beaconScanRate(highRate = true, radar = false, uiVisible = true, saver = true))
        assertEquals(ScanRate.BALANCED, PowerPolicy.beaconScanRate(highRate = false, radar = true, uiVisible = false, saver = true))
    }

    @Test fun idleScreenScanDropsInSaver() {
        assertEquals(ScanRate.BALANCED, PowerPolicy.beaconScanRate(highRate = false, radar = false, uiVisible = true, saver = false))
        assertEquals(ScanRate.LOW_POWER, PowerPolicy.beaconScanRate(highRate = false, radar = false, uiVisible = true, saver = true))
        assertEquals(ScanRate.LOW_POWER, PowerPolicy.beaconScanRate(highRate = false, radar = false, uiVisible = false, saver = false))
    }

    // ---------- 메시 ----------

    @Test fun meshSilenceTolerance() {
        // 상대가 절전이어도 정상 기기가 연결을 끊었다고 오판하지 않아야 한다.
        assertTrue(PowerPolicy.meshLinkSilenceMs(false) > PowerPolicy.meshKeepaliveMs(true))
        // 둘 다 절전이어도 신호 2번 이상은 놓쳐야 끊는다.
        assertTrue(PowerPolicy.meshLinkSilenceMs(true) >= PowerPolicy.meshKeepaliveMs(true) * 2.5)
        assertTrue(PowerPolicy.meshKeepaliveMs(true) > PowerPolicy.meshKeepaliveMs(false))
    }

    // ---------- AI ----------

    @Test fun answerLengthIsCappedOnlyInSaver() {
        assertEquals(1500, PowerPolicy.maxOutputTokens(1500, saver = false))
        assertEquals(600, PowerPolicy.maxOutputTokens(1500, saver = true))
        assertEquals(300, PowerPolicy.maxOutputTokens(300, saver = true))
    }

    @Test fun thinkingTurnsOffInSaver() {
        assertTrue(PowerPolicy.thinking(pref = true, saver = false))
        assertFalse(PowerPolicy.thinking(pref = true, saver = true))
        assertFalse(PowerPolicy.thinking(pref = false, saver = false))
    }

    @Test fun emergencyQuestionsKeepFullEvidence() {
        assertEquals(3, PowerPolicy.ragCount(saver = false, emergency = false))
        assertEquals(2, PowerPolicy.ragCount(saver = true, emergency = false))
        assertEquals(3, PowerPolicy.ragCount(saver = true, emergency = true))
    }

    @Test fun biggerContextReadsMoreEvidenceAndDiary() {
        assertEquals(4, PowerPolicy.ragCount(saver = false, emergency = false, contextTokens = 8192))
        assertEquals(6, PowerPolicy.ragCount(saver = false, emergency = true, contextTokens = 32000))
        assertEquals(2, PowerPolicy.ragCount(saver = true, emergency = false, contextTokens = 32000))
        assertEquals(5, PowerPolicy.diaryEntries(saver = false, contextTokens = 8192))
        assertEquals(2000, PowerPolicy.diaryChars(saver = false, contextTokens = 8192))
    }

    @Test fun historyGrowsWithContextAndShrinksInSaver() {
        assertEquals(4, PowerPolicy.historyTurns(4096, saver = false))
        assertEquals(8, PowerPolicy.historyTurns(8192, saver = false))
        assertEquals(31, PowerPolicy.historyTurns(32000, saver = false))
        for (ctx in listOf(4096, 8192, 32000)) {
            assertTrue(PowerPolicy.historyTurns(ctx, true) < PowerPolicy.historyTurns(ctx, false))
            assertTrue(PowerPolicy.historyAnswerChars(ctx, true) < PowerPolicy.historyAnswerChars(ctx, false))
        }
        assertTrue(PowerPolicy.historyTurns(4096, true) >= 1)
    }

    @Test fun streamingRedrawsLessOften() {
        assertTrue(PowerPolicy.streamUpdateMs(true) > PowerPolicy.streamUpdateMs(false))
    }

    // ---------- 지도 ----------

    @Test fun mapDrawsLessOftenAndPrefetchesNothingInSaver() {
        assertTrue(PowerPolicy.mapMaxFps(saver = true) < PowerPolicy.mapMaxFps(saver = false))
        assertEquals(0, PowerPolicy.mapPrefetchZoomDelta(saver = true))
        assertTrue(PowerPolicy.mapPrefetchZoomDelta(saver = false) > 0)
    }

    @Test fun gameAiReadsOneMoveLessInSaverButNeverBelowOne() {
        assertEquals(3, PowerPolicy.gameAiDepth(3, saver = false))
        assertEquals(2, PowerPolicy.gameAiDepth(3, saver = true))
        assertEquals(1, PowerPolicy.gameAiDepth(2, saver = true))
        assertEquals(1, PowerPolicy.gameAiDepth(1, saver = true))
        assertTrue(PowerPolicy.gameAiNodes(saver = true) < PowerPolicy.gameAiNodes(saver = false))
    }

    @Test fun homeGpsSlowsDownOnceThereIsAFreshFixButStaysUnderTheStaleLimit() {
        assertEquals(15_000L, PowerPolicy.homeGpsIntervalMs(freshFix = false, saver = false))
        assertEquals(15_000L, PowerPolicy.homeGpsIntervalMs(freshFix = false, saver = true))
        assertEquals(60_000L, PowerPolicy.homeGpsIntervalMs(freshFix = true, saver = false))
        assertEquals(90_000L, PowerPolicy.homeGpsIntervalMs(freshFix = true, saver = true))
        // 홈은 2분이 지난 위치를 오래된 것으로 표시한다. 갱신 주기가 그보다 길면 멀쩡한 위치가 늘 오래됨으로 보인다.
        assertTrue(PowerPolicy.homeGpsIntervalMs(freshFix = true, saver = true) < 120_000L)
    }

    @Test fun walkieSlowsDownInSaver() {
        assertTrue(PowerPolicy.walkieAdvIntervalUnits(true) > PowerPolicy.walkieAdvIntervalUnits(false))
        assertTrue(PowerPolicy.walkieHubScanOnMs(true) < PowerPolicy.walkieHubScanOnMs(false))
        assertTrue(PowerPolicy.walkieHubScanOffMs(true) > PowerPolicy.walkieHubScanOffMs(false))
    }
    // ---------- BLE 송신 세기·스캔 묶음·비콘 안전 신호 ----------

    @Test fun txPowerDropsOnlyNonSosInSaver() {
        assertEquals(TxPower.HIGH, PowerPolicy.txPower(sos = false, saver = false))
        assertEquals(TxPower.HIGH, PowerPolicy.txPower(sos = true, saver = false))
        assertEquals(TxPower.HIGH, PowerPolicy.txPower(sos = true, saver = true))
        assertEquals(TxPower.MEDIUM, PowerPolicy.txPower(sos = false, saver = true))
    }

    @Test fun scanReportDelay() {
        assertEquals(0L, PowerPolicy.bleReportDelayMs(live = true, saver = false))
        assertEquals(0L, PowerPolicy.bleReportDelayMs(live = true, saver = true))
        assertEquals(5_000L, PowerPolicy.bleReportDelayMs(live = false, saver = false))
        assertEquals(15_000L, PowerPolicy.bleReportDelayMs(live = false, saver = true))
    }

    @Test fun safeBeaconRunsEveryTwoMinutes() {
        assertEquals(120_000L, PowerPolicy.beaconTickMs(saver = false, safe = true))
        assertEquals(120_000L, PowerPolicy.beaconRefreshMs(saver = false, safe = true))
        assertEquals(120_000L, PowerPolicy.beaconRefreshMs(saver = true, safe = true))
        assertEquals(60_000L, PowerPolicy.beaconTickMs(saver = false, safe = false))
        assertEquals(30_000L, PowerPolicy.beaconRefreshMs(saver = false, safe = false))
    }

    @Test fun meshRssiPollSlowsWhenHidden() {
        assertEquals(5_000L, PowerPolicy.meshRssiPollMs(uiVisible = true))
        assertTrue(PowerPolicy.meshRssiPollMs(uiVisible = false) > PowerPolicy.meshRssiPollMs(uiVisible = true))
    }
}
