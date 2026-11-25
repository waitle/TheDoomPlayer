package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ReadinessTest {
    private val ready = ReadySnapshot(
        maps = 1, modelInstalled = true, locationPermission = true, gpsEnabled = true, fixAgeMs = 30_000L,
        bluetoothOn = true, blePermission = true, notifications = true, batteryPercent = 90, charging = false,
        medicalFilled = true, contacts = 1, placePack = true, supplies = 5, suppliesLow = 0, suppliesExpiring = 0,
    )

    private fun level(s: ReadySnapshot, item: ReadyItem) = ReadinessLogic.evaluate(s).single { it.item == item }.level

    @Test
    fun `다 갖추면 모두 준비됨이다`() {
        val rows = ReadinessLogic.evaluate(ready)
        assertEquals(ReadyItem.entries.toSet(), rows.map { it.item }.toSet())
        assertEquals(ReadyLevel.OK, ReadinessLogic.worst(rows))
    }

    @Test
    fun `지도와 위치는 없으면 꼭 고쳐야 한다`() {
        assertEquals(ReadyLevel.FAIL, level(ready.copy(maps = 0), ReadyItem.MAP))
        assertEquals(ReadyLevel.FAIL, level(ready.copy(locationPermission = false), ReadyItem.LOCATION))
        assertEquals(ReadyLevel.FAIL, level(ready.copy(gpsEnabled = false), ReadyItem.LOCATION))
        assertEquals(ReadyLevel.FAIL, level(ready.copy(gpsEnabled = false), ReadyItem.GPS_FIX))
    }

    @Test
    fun `위치를 못 받았거나 오래됐으면 보완 권장이다`() {
        assertEquals(ReadyLevel.WARN, level(ready.copy(fixAgeMs = null), ReadyItem.GPS_FIX))
        assertEquals(ReadyLevel.WARN, level(ready.copy(fixAgeMs = ReadinessLogic.FIX_FRESH_MS + 1), ReadyItem.GPS_FIX))
        assertEquals(ReadyLevel.OK, level(ready.copy(fixAgeMs = ReadinessLogic.FIX_FRESH_MS), ReadyItem.GPS_FIX))
    }

    @Test
    fun `배터리는 충전 중이면 낮아도 실패가 아니다`() {
        assertEquals(ReadyLevel.FAIL, level(ready.copy(batteryPercent = 19), ReadyItem.BATTERY))
        assertEquals(ReadyLevel.WARN, level(ready.copy(batteryPercent = 19, charging = true), ReadyItem.BATTERY))
        assertEquals(ReadyLevel.WARN, level(ready.copy(batteryPercent = 49), ReadyItem.BATTERY))
        assertEquals(ReadyLevel.OK, level(ready.copy(batteryPercent = 50), ReadyItem.BATTERY))
    }

    @Test
    fun `없어도 핵심은 돌아가는 것은 보완 권장에 그친다`() {
        val bare = ready.copy(
            modelInstalled = false, bluetoothOn = false, notifications = false, medicalFilled = false,
            contacts = 0, placePack = false, supplies = 0,
        )
        val rows = ReadinessLogic.evaluate(bare)
        assertEquals(0, ReadinessLogic.count(rows, ReadyLevel.FAIL))
        assertEquals(7, ReadinessLogic.count(rows, ReadyLevel.WARN))
        assertEquals(ReadyLevel.WARN, ReadinessLogic.worst(rows))
        assertEquals(ReadyLevel.WARN, level(ready.copy(suppliesLow = 1), ReadyItem.SUPPLIES))
        assertEquals(ReadyLevel.WARN, level(ready.copy(suppliesExpiring = 2), ReadyItem.SUPPLIES))
        assertEquals(ReadyLevel.WARN, level(ready.copy(blePermission = false), ReadyItem.BLUETOOTH))
    }

    @Test
    fun `모든 항목은 고치러 갈 화면이 있다`() {
        ReadyItem.entries.forEach { assertNotNull(ReadinessLogic.route(it)) }
    }
}
