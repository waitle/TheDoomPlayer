package com.magicconch.survival.walkie

import com.magicconch.survival.mesh.Room
import com.magicconch.survival.mesh.RoomKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WalkieRoomsTest {
    private fun room(keyByte: Int, name: String = "family") =
        Room(id = "ab12", kind = RoomKind.GROUP, name = name, key = ByteArray(32) { keyByte.toByte() })

    @Test
    fun roomMembersDeriveTheSameChannelCode() {
        val code = RoomChannel.codeOf(room(1))
        assertEquals(code, RoomChannel.codeOf(room(1, name = "renamed")))
        assertTrue(RoomChannel.isRoomCode(code))
        assertTrue(code.length <= WalkieChannels.MAX_CODE)
        assertEquals(code, WalkieChannels.clean(code))
    }

    @Test
    fun anotherRoomKeyGivesAnotherChannel() {
        // 멤버를 내보내 방 키가 바뀌면 채널도 바뀐다.
        assertNotEquals(RoomChannel.codeOf(room(1)), RoomChannel.codeOf(room(2)))
    }

    @Test
    fun roomChannelDoesNotCollideWithTypedCodes() {
        assertFalse(WalkieChannels.isPublic(RoomChannel.codeOf(room(1))))
        assertFalse(RoomChannel.isRoomCode("camp"))
    }

    @Test
    fun channelBookKeepsLabelsAndIgnoresCase() {
        val code = RoomChannel.codeOf(room(1))
        val book = ChannelBook.EMPTY.with(code, "가족 방")
        assertEquals("가족 방", book.labelOf(code.uppercase()))
        val restored = ChannelBook.decode(book.encode())
        assertEquals("가족 방", restored.labelOf(code))
        assertNull(restored.without(code).labelOf(code))
    }

    @Test
    fun channelBookDropsBlankLabelsAndBrokenLines() {
        assertNull(ChannelBook.EMPTY.with("@abc", "  ").labelOf("@abc"))
        val book = ChannelBook.decode("no-tab\n\t\n@a\t\n@b\tname")
        assertNull(book.labelOf("@a"))
        assertEquals("name", book.labelOf("@b"))
        assertEquals("a b", ChannelBook.EMPTY.with("@c", "a\tb\n").labelOf("@c"))
    }

    @Test
    fun deviceNameKeepsPlainNamesAndDropsControlCharacters() {
        assertEquals("Galaxy S23", DeviceName.clean("  Galaxy S23 \n"))
        assertEquals("ab", DeviceName.clean("a\u202Eb"))
        assertEquals("", DeviceName.clean(null))
    }

    private fun roomOf(kind: RoomKind, members: Int) = Room(
        id = "r", kind = kind, name = "r", key = ByteArray(32),
        members = List(members) { com.magicconch.survival.mesh.Member("pub$it", "n$it") },
    )

    @Test
    fun smallRoomsUseLongRangeWithoutLimit() {
        val longRange = RoomWalkiePlan(WalkieEngine.Mode.BLE, 0)
        assertEquals(longRange, RoomChannel.planOf(roomOf(RoomKind.DM, 2)))
        assertEquals(longRange, RoomChannel.planOf(roomOf(RoomKind.GROUP, 1)))
        assertEquals(longRange, RoomChannel.planOf(roomOf(RoomKind.GROUP, 3)))
        assertEquals(longRange, RoomChannel.planOf(roomOf(RoomKind.SOS, 0)))
        assertEquals(longRange, RoomChannel.planOf(roomOf(RoomKind.PUBLIC, 20)))
    }

    @Test
    fun groupsOfFourOrMoreUseQualityModeForSevenPeople() {
        val quality = RoomWalkiePlan(WalkieEngine.Mode.NEARBY, 7)
        assertEquals(quality, RoomChannel.planOf(roomOf(RoomKind.GROUP, 4)))
        assertEquals(quality, RoomChannel.planOf(roomOf(RoomKind.GROUP, 7)))
        assertEquals(quality, RoomChannel.planOf(roomOf(RoomKind.GROUP, 30)))
    }

    private fun heard(id: Int, mode: WalkieEngine.Mode, hub: Boolean) = Presence(WalkiePeer(id, "p$id"), PresenceStatus(mode, hub))

    @Test
    fun aLonePhoneFollowsAGroupInTheOtherMode() {
        val ble = WalkieEngine.Mode.BLE
        val nearby = WalkieEngine.Mode.NEARBY
        // 다른 방식으로 이미 붙어 있는 사람이 들리면 그 그룹으로 간다.
        assertEquals(nearby, RoomChannel.followMode(ble, 5, alone = true, heard = listOf(heard(9, nearby, hub = false))))
        // 같은 방식이거나 내가 혼자가 아니면 옮기지 않는다.
        assertNull(RoomChannel.followMode(ble, 5, alone = true, heard = listOf(heard(9, ble, hub = false))))
        assertNull(RoomChannel.followMode(ble, 5, alone = false, heard = listOf(heard(9, nearby, hub = false))))
        assertNull(RoomChannel.followMode(ble, 5, alone = true, heard = emptyList()))
    }

    @Test
    fun twoLoneHubsAgreeOnOneMode() {
        val ble = WalkieEngine.Mode.BLE
        val nearby = WalkieEngine.Mode.NEARBY
        // ID가 작은 쪽이 남고 큰 쪽만 옮긴다.
        assertEquals(ble, RoomChannel.followMode(nearby, 9, alone = true, heard = listOf(heard(3, ble, hub = true))))
        assertNull(RoomChannel.followMode(ble, 3, alone = true, heard = listOf(heard(9, nearby, hub = true))))
        // 부호 없는 비교라 음수 ID는 큰 쪽이다.
        assertNull(RoomChannel.followMode(ble, 3, alone = true, heard = listOf(heard(-1, nearby, hub = true))))
    }
}
