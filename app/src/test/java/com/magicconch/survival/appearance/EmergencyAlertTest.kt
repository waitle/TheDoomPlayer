package com.magicconch.survival.appearance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class EmergencyAlertTest {
    private val cb = "com.android.cellbroadcastreceiver"
    private val sms = "com.samsung.android.messaging"

    @Test fun cellBroadcastEarthquake() {
        val a = EmergencyAlert.parse(cb, "긴급 재난 문자", "[기상청] 경북 경주시 남남서쪽 9km 지역 규모5.8 지진발생")
        assertEquals("earthquake", a?.guess)
    }

    @Test fun tsunamiBeatsEarthquake() {
        assertEquals("tsunami", EmergencyAlert.guess("지진해일 경보 발령, 해안가 주민은 대피"))
    }

    @Test fun wildfireBeatsFire() {
        assertEquals("wildfire", EmergencyAlert.guess("산불 확산 중, 인근 주민 대피 바랍니다"))
    }

    @Test fun airRaidIsWar() {
        assertEquals("war", EmergencyAlert.guess("[행정안전부] 오늘 06:41 서울지역에 경계경보 발령. 국민 여러분께서는 대피할 준비를 하시고"))
    }

    @Test fun messagingAppNeedsTitleMarker() {
        assertNull(EmergencyAlert.parse(sms, "엄마", "지진 났대 괜찮아?"))
        assertNotNull(EmergencyAlert.parse(sms, "위급 재난 문자", "공습경보 발령"))
    }

    @Test fun lowTierWithoutDisasterIsIgnored() {
        assertNull(EmergencyAlert.parse(sms, "안전 안내 문자", "실종자를 찾습니다. 김OO(남, 80세)"))
        assertEquals("flood", EmergencyAlert.parse(sms, "안전 안내 문자", "호우경보 발효, 하천 접근 금지")?.guess)
    }

    @Test fun cellBroadcastUnknownTypeStillAsks() {
        val a = EmergencyAlert.parse(cb, "Extreme alert", "Shelter in place now")
        assertNotNull(a)
        assertNull(a?.guess)
    }

    @Test fun ongoingIgnored() {
        assertNull(EmergencyAlert.parse(cb, "Emergency alert", "Earthquake", ongoing = true))
    }

    @Test fun englishWordBoundary() {
        assertNull(EmergencyAlert.guess("Fireworks tonight downtown"))
        assertEquals("fire", EmergencyAlert.guess("Building fire on Main St"))
    }
}
