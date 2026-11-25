package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SosMorseTest {
    @Test
    fun patternFollowsMorseTiming() {
        // E(.) 와 T(-) 를 한 단어로: 점 1, 글자 사이 3, 선 3, 끝의 쉼 7
        assertEquals(listOf(true to 1, false to 3, true to 3, false to 7), morsePattern("ET"))
        // 단어 사이는 7칸 쉰다.
        assertEquals(listOf(true to 1, false to 7, true to 1, false to 7), morsePattern("E E"))
    }

    @Test
    fun lowerCaseIsSentTheSameAsUpperCase() {
        assertEquals(morsePattern("HELP"), morsePattern("help"))
    }

    @Test
    fun blankTextHasNothingToSend() {
        assertFalse(morsePattern("   ").any { it.first })
    }

    @Test
    fun inputKeepsOnlyWhatMorseCanSend() {
        assertEquals("Help 119", keepMorseChars("Help 도와줘119!"))
        assertEquals(30, keepMorseChars("A".repeat(50)).length)
    }
}
