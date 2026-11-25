package com.magicconch.survival.beacon

import com.magicconch.survival.R
import com.magicconch.survival.location.Fix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BeaconTest {
    private val now = 1_000_000_000L
    private fun fix(accuracy: Float, time: Long = now) = Fix(37.0, 127.0, 0.0, accuracy, 0f, -1f, time, "gps")

    @Test
    fun gpsPeriodIsLongEnoughToSaveBatteryAndShorterForSos() {
        assertEquals(10 * 60_000L, BeaconGps.periodMs(BeaconType.SAFE, powerSaver = false))
        assertEquals(3 * 60_000L, BeaconGps.periodMs(BeaconType.SOS, powerSaver = false))
        assertEquals(6 * 60_000L, BeaconGps.periodMs(BeaconType.SOS, powerSaver = true))
    }

    @Test
    fun firstFixGetsALongerSearchWindow() {
        assertEquals(60_000L, BeaconGps.windowMs(hasFix = true))
        assertEquals(180_000L, BeaconGps.windowMs(hasFix = false))
        assertEquals(false, BeaconGps.hasRecentFix(null, now))
        assertEquals(true, BeaconGps.hasRecentFix(fix(10f, now - 20 * 60_000L), now))
        assertEquals(false, BeaconGps.hasRecentFix(fix(10f, now - 2 * 3_600_000L), now)) // 시스템이 넘겨준 오래된 위치
    }

    @Test
    fun sampleEndsOnlyOnNewAccurateFreshFix() {
        val old = fix(5f, now - 600_000L)
        assertEquals(false, BeaconGps.sampleDone(null, null, now))
        assertEquals(false, BeaconGps.sampleDone(old, old, now)) // 측정 전부터 있던 값
        assertEquals(false, BeaconGps.sampleDone(old, null, now)) // 시스템이 넘겨준 오래된 위치
        assertEquals(false, BeaconGps.sampleDone(fix(80f), old, now)) // 대략적인 네트워크 위치
        assertEquals(false, BeaconGps.sampleDone(fix(-1f), old, now)) // 정확도를 모르는 위치
        assertEquals(true, BeaconGps.sampleDone(fix(12f), old, now))
    }

    @Test
    fun roundTripKeepsPositionAndBattery() {
        val p = BeaconPayload(BeaconType.SOS, 0xDEADBEEF.toInt(), 37.5665, 126.978, 42, 310, 3, 12, 65535)
        val bytes = BeaconCodec.encode(p)
        assertEquals(BeaconCodec.SIZE, bytes.size)
        val d = BeaconCodec.decode(bytes)!!
        assertEquals(BeaconType.SOS, d.type)
        assertEquals(p.id, d.id)
        assertEquals(37.5665, d.lat!!, 1e-6)
        assertEquals(126.978, d.lon!!, 1e-6)
        assertEquals(42, d.batteryPercent)
        assertEquals(300, d.batteryMinutes) // 15분 단위로 내림
        assertEquals(3, d.fixAgeMin)
        assertEquals(12, d.accuracyM)
        assertEquals(65535, d.seq)
    }

    @Test
    fun relayedBeaconIsMarkedAndDropsUwb() {
        val own = BeaconPayload(BeaconType.SOS, 9, 37.5, 127.0, 40, null, 1, 8, 12, uwb = BeaconUwb(0x1234, 7))
        val ownBytes = BeaconCodec.encode(own)
        assertEquals(false, BeaconCodec.decode(ownBytes)!!.relayed)
        val relayed = BeaconCodec.asRelayed(ownBytes)!!
        assertEquals(BeaconCodec.SIZE_RELAYED, relayed.size)
        val d = BeaconCodec.decode(relayed)!!
        assertEquals(true, d.relayed)
        assertEquals(null, d.uwb)
        assertEquals(own.id, d.id)
        assertEquals(37.5, d.lat!!, 1e-6)
        // 이전 버전처럼 앞 20바이트만 읽어도 같은 비콘이다.
        assertEquals(own.id, BeaconCodec.decode(relayed.copyOf(BeaconCodec.SIZE))!!.id)
        assertEquals(false, BeaconCodec.decode(BeaconCodec.encode(own.copy(uwb = null)))!!.relayed)
    }

    @Test
    fun locationBeaconKeepsItsTypeAndSafePeriod() {
        val d = BeaconCodec.decode(BeaconCodec.encode(BeaconPayload(BeaconType.LOCATION, 7, 37.5, 127.0, 50, null, 1, 10, 3)))!!
        assertEquals(BeaconType.LOCATION, d.type)
        assertEquals(37.5, d.lat!!, 1e-6)
        assertEquals(10 * 60_000L, BeaconGps.periodMs(BeaconType.LOCATION, powerSaver = false))
    }

    @Test
    fun beaconTypeCodesAndEmojiAreDistinct() {
        // 코드는 광고에 실려 다른 기기가 읽는 값이므로 겹치거나 바뀌면 안 된다.
        assertEquals(1, BeaconType.SAFE.code)
        assertEquals(2, BeaconType.SOS.code)
        assertEquals(3, BeaconType.LOCATION.code)
        assertEquals(BeaconType.entries.size, BeaconType.entries.map { it.emoji }.toSet().size)
    }

    @Test
    fun negativeCoordinatesAndMissingValues() {
        val d = BeaconCodec.decode(BeaconCodec.encode(BeaconPayload(BeaconType.SAFE, 1, -33.86, -151.2, null, null, null, null, 0)))!!
        assertEquals(-33.86, d.lat!!, 1e-6)
        assertEquals(-151.2, d.lon!!, 1e-6)
        assertNull(d.batteryPercent); assertNull(d.batteryMinutes); assertNull(d.fixAgeMin); assertNull(d.accuracyM)
        val noPos = BeaconCodec.decode(BeaconCodec.encode(BeaconPayload(BeaconType.SAFE, 1, null, null, 80, null, null, null, 7)))!!
        assertNull(noPos.lat); assertNull(noPos.lon)
    }

    @Test
    fun rejectsForeignOrShortData() {
        assertNull(BeaconCodec.decode(null))
        assertNull(BeaconCodec.decode(ByteArray(5)))
        val bytes = BeaconCodec.encode(BeaconPayload(BeaconType.SAFE, 1, 1.0, 1.0, 1, 1, 1, 1, 1))
        bytes[0] = 0x00
        assertNull(BeaconCodec.decode(bytes))
        val badType = BeaconCodec.encode(BeaconPayload(BeaconType.SAFE, 1, 1.0, 1.0, 1, 1, 1, 1, 1)); badType[1] = 0x1F
        assertNull(BeaconCodec.decode(badType))
    }

    @Test
    fun estimatorUsesDrainRate() {
        val e = BatteryEstimator()
        val min = 60_000L
        e.add(0, 80, false)
        e.add(10 * min, 79, false)
        assertNull(e.remainingMinutes(10 * min, 79, false)) // 아직 구간이 하나뿐
        e.add(40 * min, 77, false) // 79→77 을 30분에 → 15분에 1%
        val left = e.remainingMinutes(40 * min, 77, false)
        assertNotNull(left)
        assertEquals(77 * 15, left)
    }

    @Test
    fun estimatorChargingAndReset() {
        val e = BatteryEstimator()
        val min = 60_000L
        e.add(0, 50, true); e.add(5 * min, 51, true); e.add(25 * min, 55, true)
        assertEquals(45 * 5, e.remainingMinutes(25 * min, 55, true)) // 51→55 를 20분에 → 5분에 1%
        e.add(30 * min, 54, false) // 충전 해제하면 표본을 버린다
        assertNull(e.remainingMinutes(30 * min, 54, false))
    }

    @Test
    fun estimatorRestoresSamples() {
        val e = BatteryEstimator()
        val min = 60_000L
        e.add(0, 90, false); e.add(10 * min, 89, false); e.add(50 * min, 85, false)
        val e2 = BatteryEstimator()
        e2.restore(e.dump(), 50 * min)
        assertEquals(e.remainingMinutes(50 * min, 85, false), e2.remainingMinutes(50 * min, 85, false))
    }

    @Test
    fun formatAndCurrentFallback() {
        assertEquals(BatteryText(R.string.hm_batt_left_hm, listOf(5, 25)), BatteryEstimator.format(325, false))
        assertEquals(BatteryText(R.string.hm_batt_left_h, listOf(12)), BatteryEstimator.format(725, false))
        assertEquals(BatteryText(R.string.hm_batt_full_m, listOf(40)), BatteryEstimator.format(40, true))
        assertNull(BatteryEstimator.format(null, false))
        assertEquals(300, BatteryEstimator.fromCurrent(3_000_000, -600_000)) // 3000mAh / 600mA = 5시간
        assertNull(BatteryEstimator.fromCurrent(0, 1000))
    }

    @Test
    fun estimatorHasNoTimeLeftWhenFull() {
        val e = BatteryEstimator()
        val min = 60_000L
        e.add(0, 98, true); e.add(5 * min, 99, true); e.add(25 * min, 100, true)
        assertNull(e.remainingMinutes(25 * min, 100, true))
    }
}
