package com.magicconch.survival.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GridRefTest {
    private fun near(lat: Double, lon: Double, p: Pair<Double, Double>?, meters: Double) {
        assertNotNull(p)
        val d = Geo.distance(lat, lon, p!!.first, p.second)
        assertTrue("off by $d m", d <= meters)
    }

    @Test
    fun mgrsKnownPoints() {
        // 적도·본초 자오선과 워싱턴 기념탑(널리 인용되는 값)
        assertEquals("31N AA 66021 00000", GridRef.toMgrs(0.0, 0.0))
        // 인용값 18S UJ 23487 06483 은 더 정밀한 좌표에서 나왔다. 네 자리 입력은 동距 323486.9 m 라 1 m 칸 경계에 걸리므로 10 m 로 견준다.
        assertEquals("18S UJ 2348 0648", GridRef.toMgrs(38.8895, -77.0352, 4))
        near(38.8895, -77.0352, GridRef.parseMgrs("18S UJ 23487 06483"), 2.0)
    }

    @Test
    fun mgrsLowerPrecisionTruncates() = assertEquals("18S UJ 2348 0648", GridRef.toMgrs(38.8895, -77.0352, 4))

    @Test
    fun mgrsRoundTripsAcrossHemispheresAndExceptions() {
        listOf(37.5665 to 126.978, -33.8568 to 151.2153, 60.0 to 5.0, 78.2 to 15.6, -54.8 to -68.3, 64.1 to -21.9).forEach { (la, lo) ->
            val s = GridRef.toMgrs(la, lo)!!
            near(la, lo, GridRef.parseMgrs(s), 1.5)
        }
        assertTrue(GridRef.toMgrs(60.0, 5.0)!!.startsWith("32V")) // 노르웨이 예외
        assertTrue(GridRef.toMgrs(78.2, 15.6)!!.startsWith("33X")) // 스발바르 예외
    }

    @Test
    fun mgrsParsesCompactAndLowercase() {
        near(38.8895, -77.0352, GridRef.parseMgrs("18suj2348706483"), 1.5)
        near(38.8895, -77.0352, GridRef.parseMgrs("18S UJ 234 064"), 120.0)
    }

    @Test
    fun mgrsRejectsBadInput() {
        assertNull(GridRef.parseMgrs("18S UJ 2348 064"))   // 자릿수가 다르다
        assertNull(GridRef.parseMgrs("61S UJ 23487 06483")) // 없는 구역
        assertNull(GridRef.parseMgrs("37.5, 126.9"))
    }

    @Test
    fun polarHasNoUtm() {
        assertNull(GridRef.toUtm(85.0, 0.0))
        assertNull(GridRef.toMgrs(-81.0, 0.0))
    }

    @Test
    fun koreanGridOriginAndSeoul() {
        // UTM-K 원점(동경 127.5°, 북위 38°)은 기준점에서 동쪽 300 km, 북쪽 700 km 이므로 '라아 0000 0000'.
        assertEquals("라아 0000 0000", GridRef.toKoreanGrid(38.0, 127.5))
        // 서울은 '다사' 격자(국가지점번호 해설)
        assertTrue(GridRef.toKoreanGrid(37.5665, 126.978)!!.startsWith("다사 "))
    }

    @Test
    fun koreanGridDokdoSign() {
        // 독도 동도 국가지점번호판 '사사 8787 2465'(2012년 보도)
        near(37.2410, 131.8695, GridRef.parseKoreanGrid("사사 8787 2465"), 300.0)
        assertTrue(GridRef.toKoreanGrid(37.2410, 131.8695)!!.startsWith("사사 87"))
    }

    @Test
    fun koreanGridRoundTripAndForms() {
        val s = GridRef.toKoreanGrid(35.1796, 129.0756)!!
        near(35.1796, 129.0756, GridRef.parseKoreanGrid(s), 8.0)
        near(35.1796, 129.0756, GridRef.parseKoreanGrid(s.replace(" ", "")), 8.0)
        val coarse = s.substring(0, 2) + " " + s.substring(3, 6) + " " + s.substring(8, 11)
        near(35.1796, 129.0756, GridRef.parseKoreanGrid(coarse), 150.0)
    }

    @Test
    fun bareWordsAndUnevenGroupsAreNotGrids() {
        listOf("바다", "사자", "아마", "다사 539 05195").forEach { assertNull(it, GridRef.parseKoreanGrid(it)) }
        assertNull(GridRef.parseMgrs("52S CG 234 59651"))
        assertNull(com.magicconch.survival.tools.CoordParser.parse("바다"))
    }

    @Test
    fun koreaAreaExcludesNeighbours() {
        // 후쿠오카, 쓰시마 남·북, 야마구치 하기
        listOf(33.59 to 130.40, 34.2 to 129.3, 34.65 to 129.4, 34.41 to 131.4).forEach { (la, lo) -> assertNull("$la,$lo", GridRef.toKoreanGrid(la, lo)) }
        // 부산, 거제 남단, 마라도, 울릉도, 백령도
        listOf(35.18 to 129.07, 34.72 to 128.6, 33.11 to 126.27, 37.5 to 130.9, 37.97 to 124.7).forEach { (la, lo) -> assertNotNull("$la,$lo", GridRef.toKoreanGrid(la, lo)) }
    }

    @Test
    fun koreanGridOnlyNearKorea() {
        assertNull(GridRef.toKoreanGrid(35.68, 139.76)) // 도쿄
        assertNull(GridRef.parseKoreanGrid("다사 5390 519"))
        assertNull(GridRef.parseKoreanGrid("ab 1234 5678"))
    }

    @Test
    fun compassPasteAcceptsGridRefs() {
        val p = com.magicconch.survival.tools.CoordParser
        near(37.2410, 131.8695, p.parse("국가지점번호 사사 8787 2465"), 300.0)
        near(38.8895, -77.0352, p.parse("MGRS: 18S UJ 23487 06483"), 2.0)
        // 반구 글자가 붙은 위경도는 여전히 위경도로 읽는다
        near(37.5, 127.0, p.parse("37.5N 127.0E"), 1.0)
    }

    @Test
    fun rescueSentenceIncludesPointNumberOnlyInKorea() {
        val kr = Geo.rescueParts(37.5665, 126.978, 5f, null).map { it.res }
        assertTrue(com.magicconch.survival.R.string.hm_rescue_grid in kr)
        val jp = Geo.rescueParts(35.68, 139.76, 5f, null).map { it.res }
        assertTrue(com.magicconch.survival.R.string.hm_rescue_grid !in jp)
    }

    @Test
    fun utmFormat() = assertEquals("31N 166021 E 0 N", GridRef.formatUtm(GridRef.toUtm(0.0, 0.0)!!))
}
