package com.magicconch.survival.tools

import com.magicconch.survival.walkie.PrivateRoom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class UxRound2Test {
    private fun near(expected: Pair<Double, Double>, actual: Pair<Double, Double>?) {
        assertNotNull(actual)
        assertEquals(expected.first, actual!!.first, 1e-4)
        assertEquals(expected.second, actual.second, 1e-4)
    }

    @Test fun parsesDecimalPairs() {
        near(37.5665 to 126.978, CoordParser.parse("37.5665, 126.9780"))
        near(37.5665 to 126.978, CoordParser.parse("  37.5665 126.9780 "))
        near(-33.8688 to 151.2093, CoordParser.parse("-33.8688,151.2093"))
        near(37.5 to 126.9, CoordParser.parse("geo:37.5,126.9?z=10"))
        near(37.5665 to 126.978, CoordParser.parse("https://www.google.com/maps/@37.5665,126.978,15z"))
    }

    @Test fun parsesHemisphereForms() {
        near(37.566389 to 126.977778, CoordParser.parse("37°33'59\"N 126°58'40\"E"))
        near(37.5663 to 126.9778, CoordParser.parse("N 37°33.98' E 126°58.67'"))
        near(-22.9068 to -43.1729, CoordParser.parse("22.9068S 43.1729W"))
    }

    @Test fun rejectsNonCoordinates() {
        assertNull(CoordParser.parse(""))
        assertNull(CoordParser.parse("hello"))
        assertNull(CoordParser.parse("95.0, 10.0"))
        assertNull(CoordParser.parse("0, 0"))
    }

    @Test fun coordTargetRoundTrips() {
        val t = CoordTarget(37.1, 127.2, "캠프, 북쪽")
        assertEquals(t, CoordTarget.decode(t.encode()))
        assertNull(CoordTarget.decode(""))
    }

    @Test fun daysScaleWithPeople() {
        val s = Supply("a", "물", "식수", 12.0, DEFAULT_UNIT, 0.0, "", perDay = 2.0)
        assertEquals(6.0, SupplyLogic.daysOfSupply(s)!!, 1e-9)
        assertEquals(2.0, SupplyLogic.daysOfSupply(s, 3)!!, 1e-9)
        assertEquals(6.0, SupplyLogic.daysOfSupply(s, 0)!!, 1e-9)
    }

    @Test fun phraseGivesStablePrivateRoom() {
        val a = PrivateRoom.fromPhrase("우리 가족")!!
        assertEquals(PrivateRoom.LENGTH, a.length)
        assertEquals(a, PrivateRoom.fromPhrase("  우리   가족 "))
        assertEquals(PrivateRoom.fromPhrase("BlueFox"), PrivateRoom.fromPhrase("bluefox"))
        assertNotEquals(a, PrivateRoom.fromPhrase("우리 가족2"))
        assertNull(PrivateRoom.fromPhrase("a"))
    }

    @Test fun resolveAcceptsSharedCodeOrPhrase() {
        val code = PrivateRoom.fromPhrase("camp7")!!
        assertEquals(code, PrivateRoom.resolve(PrivateRoom.pretty(code)))
        assertEquals(code, PrivateRoom.resolve("camp7"))
        // 하이픈 없이 넣은 코드도 코드로 받는다.
        assertEquals(code, PrivateRoom.resolve(code))
        // i·l·o·u 가 든 글은 코드 꼴이어도 암호다.
        assertNull(PrivateRoom.asCode("hello-world"))
        assertEquals(PrivateRoom.fromPhrase("hello-world"), PrivateRoom.resolve("hello-world"))
    }

    @Test fun groupedOrderFollowsGroupOrder() {
        val groupOf = mapOf("a1" to "A", "a2" to "A", "b1" to "B", "b2" to "B")
        val order = listOf("b1", "a1", "b2", "a2")
        assertEquals(listOf("b1", "b2", "a1", "a2"), ToolMenu.grouped(order, listOf("B", "A")) { groupOf.getValue(it) })
        val g = ToolMenu.grouped(order, listOf("A", "B")) { groupOf.getValue(it) }
        assertEquals(listOf("a2", "a1", "b1", "b2"), ToolMenu.moveInGroup(g, "a2", -1) { groupOf.getValue(it) })
        // 다른 종류로는 넘어가지 않는다.
        assertEquals(g, ToolMenu.moveInGroup(g, "a2", 1) { groupOf.getValue(it) })
    }

    @Test fun toolGroupOrderKeepsUnknownAndNew() {
        assertEquals(ToolGroup.entries.toList(), ToolGroup.ordered(emptyList()))
        val custom = ToolGroup.ordered(listOf("PREP", "NOPE", "SIGNAL"))
        assertEquals(ToolGroup.PREP, custom[0])
        assertEquals(ToolGroup.SIGNAL, custom[1])
        assertEquals(ToolGroup.entries.size, custom.size)
    }
}
