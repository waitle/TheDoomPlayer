package com.magicconch.survival.walkie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WalkieChannelsTest {
    @Test
    fun startsWithPublicChannelsButRemembersDeletingThemAll() {
        assertEquals(listOf("1", "2", "3"), WalkieChannels.decode(null))
        // 예전 기본 목록을 그대로 저장해 둔 사람도 새 기본 목록을 본다. 손댄 목록은 그대로 둔다.
        assertEquals(listOf("1", "2", "3"), WalkieChannels.decode("1\n2\n3\n4\n5"))
        assertEquals(listOf("1", "2", "3", "4", "5", "camp"), WalkieChannels.decode("1\n2\n3\n4\n5\ncamp"))
        assertEquals(emptyList<String>(), WalkieChannels.decode(WalkieChannels.encode(emptyList())))
    }

    @Test
    fun roundTripKeepsCodesWithSeparatorsLikeCommas() {
        val codes = listOf("camp, north", "1", "우리 가족")
        assertEquals(codes, WalkieChannels.decode(WalkieChannels.encode(codes)))
    }

    @Test
    fun addTrimsAndSkipsSameChannelInOtherCase() {
        val codes = WalkieChannels.add(listOf("Camp"), "  river ")
        assertEquals(listOf("Camp", "river"), codes)
        assertEquals(codes, WalkieChannels.add(codes, "CAMP"))
        assertEquals(codes, WalkieChannels.add(codes, "   "))
    }

    @Test
    fun addCannotBreakTheStoredList() {
        val codes = WalkieChannels.add(emptyList(), "a\nb")
        assertEquals(listOf("a b"), WalkieChannels.decode(WalkieChannels.encode(codes)))
        assertEquals(WalkieChannels.MAX_CODE, WalkieChannels.add(emptyList(), "x".repeat(99)).single().length)
    }

    @Test
    fun removeMatchesLikeTheProtocolDoes() =
        assertEquals(listOf("river"), WalkieChannels.remove(listOf("Camp", "river"), "camp "))

    @Test
    fun publicChannelsAreOneToFive() {
        assertTrue(WalkieChannels.isPublic("3"))
        assertFalse(WalkieChannels.isPublic("6"))
        assertFalse(WalkieChannels.isPublic("camp"))
    }
}
