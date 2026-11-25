package com.magicconch.survival.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTextTest {
    @Test
    fun `마크다운 기호를 걷어 내고 줄마다 끊는다`() {
        val md = "## 즉시 할 일\n1. **119** 신고\n- 가슴 압박 `30회`\n> 주의: 멈추지 않는다\n\n[지도](map) 열기"
        assertEquals("즉시 할 일.\n119 신고.\n가슴 압박 30회.\n주의: 멈추지 않는다.\n지도 열기.", SpeechText.fromMarkdown(md))
    }

    @Test
    fun `표는 구분선을 버리고 칸을 쉼표로 잇는다`() {
        val md = "| 증상 | 조치 |\n|---|---|\n| 출혈 | 압박 |"
        assertEquals("증상, 조치.\n출혈, 압박.", SpeechText.fromMarkdown(md))
    }

    @Test
    fun `이미 문장 부호로 끝나면 덧붙이지 않는다`() {
        assertEquals("괜찮습니까?", SpeechText.fromMarkdown("괜찮습니까?"))
    }

    @Test
    fun `긴 글은 줄 경계에서 나누고 어떤 덩어리도 한도를 넘지 않는다`() {
        val text = (1..50).joinToString("\n") { "줄 $it " + "가".repeat(20) }
        val parts = SpeechText.chunks(text, 100)
        assertTrue(parts.size > 1)
        assertTrue(parts.all { it.length <= 100 })
        assertEquals(text.lines(), parts.flatMap { it.lines() })
        assertEquals(listOf("a".repeat(100), "a".repeat(50)), SpeechText.chunks("a".repeat(150), 100))
    }

    @Test
    fun `한글이 있으면 한국어로 읽는다`() {
        assertEquals("ko", SpeechText.languageTag("CPR 가슴 압박", "en"))
        assertEquals("en", SpeechText.languageTag("Chest compressions", "en"))
        assertEquals("ja", SpeechText.languageTag("abc", "ja"))
    }
}
