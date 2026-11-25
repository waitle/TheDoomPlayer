package com.magicconch.survival.map

import com.magicconch.survival.kb.place.Place
import com.magicconch.survival.kb.place.PlaceFormat
import com.magicconch.survival.kb.place.PlaceSpot
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaceLegendTest {
    private fun hit(name: String, lat: Double, lon: Double, meters: Double, pack: Boolean = false) =
        PoiHit(LegendItem.AED, name, lat, lon, meters, if (pack) listOf(PoiDetail(name, "", "")) else emptyList())

    @Test
    fun `한 자리의 여러 곳은 결과 하나에 모두 담긴다`() {
        val a = Place(1, PlaceFormat.AED, "시청", "세종대로 110", "지하 3층 로비", 37.5665, 126.978)
        val b = Place(2, PlaceFormat.AED, "시청", "세종대로 110", "본청 3층", 37.5665, 126.978)
        val h = PlaceLegend.hitOf(LegendItem.AED, PlaceSpot(listOf(a, b), 16.0))
        assertEquals("시청", h.name)
        assertEquals(16.0, h.meters, 0.0)
        assertEquals(listOf("지하 3층 로비", "본청 3층"), h.details.map { it.note })
    }

    @Test
    fun `팩의 곳은 서로 가까워도 모두 남고 겹치는 지도의 곳만 빠진다`() {
        // 위도 0.0001 도는 약 11 m.
        val pack = listOf(hit("팩1", 37.0, 127.0, 10.0, pack = true), hit("팩2", 37.0001, 127.0, 20.0, pack = true))
        val map = listOf(hit("겹침", 37.00005, 127.0, 15.0), hit("멀리", 37.01, 127.0, 1100.0), hit("멀리 중복", 37.0101, 127.0, 1111.0))
        assertEquals(listOf("팩1", "팩2", "멀리"), PlaceLegend.merge(map, pack).map { it.name })
    }

    @Test
    fun `범례가 다르면 같은 자리여도 남긴다`() {
        val pack = listOf(hit("팩", 37.0, 127.0, 10.0, pack = true))
        val map = listOf(PoiHit(LegendItem.SHELTER, "대피소", 37.0, 127.0, 10.0))
        assertEquals(2, PlaceLegend.merge(map, pack).size)
        assertEquals(1, PlaceLegend.merge(map, pack, limit = 1).size)
    }
}
