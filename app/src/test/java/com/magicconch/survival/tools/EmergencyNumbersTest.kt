package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmergencyNumbersTest {
    @Test
    fun `한국은 119 112 122 세 줄이다`() {
        val kr = EmergencyNumbers.forCountry("kr")
        assertEquals(listOf("119", "112", "122"), kr.lines.map { it.number })
        assertEquals(listOf(EmergencyKind.MEDICAL, EmergencyKind.FIRE), kr.lines[0].kinds)
        assertEquals("119", kr.primary)
    }

    @Test
    fun `같은 번호는 한 줄로 묶인다`() {
        val us = EmergencyNumbers.forCountry("US")
        assertEquals(1, us.lines.size)
        assertEquals("911", us.lines[0].number)
        assertEquals(3, us.lines[0].kinds.size)
    }

    @Test
    fun `표에 없는 나라는 112 로 대신하고 모른다고 표시한다`() {
        val x = EmergencyNumbers.forCountry("ZZ")
        assertFalse(x.known)
        assertEquals("112", x.primary)
        assertTrue(EmergencyNumbers.forCountry("JP").known)
        assertFalse(EmergencyNumbers.forCountry(null).known)
    }

    @Test
    fun `기지국 나라가 SIM 과 지역 설정보다 먼저다`() {
        assertEquals("JP", EmergencyNumbers.pickCountry("jp", "kr", "US"))
        assertEquals("KR", EmergencyNumbers.pickCountry("", "kr", "US"))
        assertEquals("US", EmergencyNumbers.pickCountry(null, " ", "US"))
        assertEquals("", EmergencyNumbers.pickCountry(null, null, ""))
    }

    @Test
    fun `번역된 문구의 번호만 바꾼다`() {
        assertEquals("📞 911 다이얼 열기", dialLabel("📞 119 다이얼 열기", "911"))
    }

    @Test fun localizeSwapsKoreanNumbersOnlyOutsideKorea() {
        val kr = EmergencySet("KR", "119", "119", "112", "122")
        val us = EmergencySet("US", "911", "911", "911")
        val text = "Call 119 (122 at sea) or 112"
        assertEquals(text, kr.localize(text))
        assertEquals("Call 911 (911 at sea) or 911", us.localize(text))
    }
}
