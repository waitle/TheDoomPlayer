package com.magicconch.survival.walkie

import java.security.SecureRandom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateRoomTest {
    private val roomKey = ByteArray(16) { it.toByte() }

    @Test
    fun sameSecretAlwaysGivesSameTenCharName() {
        val a = PrivateRoom.forRoomKey(roomKey)
        assertEquals(a, PrivateRoom.forRoomKey(roomKey.copyOf()))
        assertEquals(PrivateRoom.LENGTH, a.length)
        assertTrue(a.all { it in PrivateRoom.ALPHABET })
    }

    @Test
    fun ruleIsPinnedSoOtherVersionsMeetInTheSameRoom() {
        // SHA-256("mc-walkie-private-v1|<salt>|" || secret) 앞 50비트를 base32로 바꾼 값(파이썬으로 따로 계산).
        assertEquals("d6c7a9ysfb", PrivateRoom.forRoomKey(roomKey))
        assertEquals("5t30bs2bq9", PrivateRoom.derive("secret".toByteArray(), PrivateRoom.NEW_SALT))
        assertEquals("rc73jymdg8", PrivateRoom.derive(ByteArray(0), ""))
    }

    @Test
    fun differentInputsGiveDifferentNames() {
        val other = roomKey.copyOf().also { it[0] = 99 }
        assertNotEquals(PrivateRoom.forRoomKey(roomKey), PrivateRoom.forRoomKey(other))
        // 같은 비밀값이어도 쓰임(salt)이 다르면 다른 방이다.
        assertNotEquals(PrivateRoom.derive(roomKey, PrivateRoom.ROOM_SALT), PrivateRoom.derive(roomKey, PrivateRoom.NEW_SALT))
        val random = SecureRandom()
        val made = (1..200).map { PrivateRoom.create(random) }.toSet()
        assertEquals(200, made.size)
        assertTrue(made.all { PrivateRoom.isPrivate(it) })
    }

    @Test
    fun parsesWhatPeopleTypeBack() {
        val name = PrivateRoom.forRoomKey(roomKey)
        assertEquals("D6C7A-9YSFB", PrivateRoom.pretty(name))
        assertEquals(name, PrivateRoom.parse(PrivateRoom.pretty(name)))
        assertEquals(name, PrivateRoom.parse(" d6c7a 9ysfb "))
        // 헷갈리는 글자는 Crockford 규칙대로 읽는다.
        assertEquals("0123456789", PrivateRoom.parse("Oi23456789"))
        assertNull(PrivateRoom.parse("d6c7a9ysf"))
        assertNull(PrivateRoom.parse("d6c7a9ysfbb"))
        assertNull(PrivateRoom.parse("d6c7a9ysfu"))
    }

    @Test
    fun publicChannelsAreNotPrivateNames() {
        assertFalse(PrivateRoom.isPrivate("1"))
        assertFalse(PrivateRoom.isPrivate("@0011223344556677"))
        assertTrue(PrivateRoom.isPrivate("D6C7A9YSFB"))
        assertEquals(WalkieChannel.serviceId("d6c7a9ysfb"), WalkieChannel.serviceId("D6C7A9YSFB"))
    }
}
