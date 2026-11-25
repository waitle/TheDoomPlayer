package com.magicconch.survival.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrackLineTest {
    @Test fun readsCompleteLine() {
        assertEquals(TrackPoint(37.5, 126.9, 12.0, 1000L), parseTrackLine("37.5,126.9,12.0,1000"))
    }

    @Test fun skipsLineCutOffByKilledProcess() {
        assertNull(parseTrackLine("37.5,126.9,12.0,"))
        assertNull(parseTrackLine("37.5,126"))
        assertNull(parseTrackLine(""))
    }

    @Test fun readsPressureAndHeightFromGround() {
        assertEquals(TrackPoint(37.5, 126.9, 12.0, 1000L, 1009.5f, -8.25f), parseTrackLine("37.5,126.9,12.0,1000,1009.5,-8.25"))
        // 지면을 아직 못 잡은 점은 높이 칸이 비어 있다.
        assertEquals(TrackPoint(37.5, 126.9, 12.0, 1000L, 1009.5f), parseTrackLine("37.5,126.9,12.0,1000,1009.5,"))
    }

    @Test fun writesLinesItCanReadBack() {
        val old = TrackPoint(37.5, 126.9, 12.0, 1000L)
        assertEquals("37.5,126.9,12.0,1000\n", old.toLine())
        for (p in listOf(old, TrackPoint(37.5, 126.9, 12.0, 1000L, 1009.53f), TrackPoint(37.5, 126.9, 12.0, 1000L, 987.1f, 23.4f))) {
            assertEquals(p, parseTrackLine(p.toLine().trimEnd('\n')))
        }
    }

    @Test fun skipsLineCutOffInsidePressure() {
        assertNull(parseTrackLine("37.5,126.9,12.0,1000,10"))
        assertNull(parseTrackLine("37.5,126.9,12.0,1000,1009.5,-"))
    }

    @Test fun skipsNextPointGluedOntoCutOffLine() {
        // 잘린 줄 뒤에 기록을 이어 쓰면 줄바꿈 없이 붙는다.
        assertNull(parseTrackLine("37.5,12637.6,126.9,12.0,1000"))
        assertNull(parseTrackLine("3737.6,126.9,12.0,1000"))
    }
}

class TrackViewTest {
    private val a = listOf(TrackPoint(37.5, 126.9, 0.0, 1L), TrackPoint(37.6, 126.9, 0.0, 1L))

    @Test fun deletedRouteShownOnMapIsTakenOffTheMap() {
        assertEquals(true, viewShowsFile(a, a.toList()))
    }

    @Test fun otherRouteOrEmptyViewIsLeftAlone() {
        assertEquals(false, viewShowsFile(a, a.take(1)))
        assertEquals(false, viewShowsFile(emptyList(), emptyList()))
    }
}
