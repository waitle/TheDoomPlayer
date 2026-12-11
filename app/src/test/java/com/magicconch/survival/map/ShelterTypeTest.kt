package com.magicconch.survival.map

import com.magicconch.survival.kb.place.Place
import com.magicconch.survival.kb.place.PlaceFormat
import com.magicconch.survival.kb.place.PlaceSpot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelterTypeTest {
    @Test fun `위치 팩 설명 앞머리로 대피소 종류를 가른다`() {
        // packtool PlacesFetch 가 남기는 설명 그대로.
        assertEquals(ShelterType.QUAKE, ShelterType.of("지진 옥외대피소"))
        assertEquals(ShelterType.DISPLACED, ShelterType.of("이재민 임시주거시설 · 수용 120명"))
        assertEquals(ShelterType.TSUNAMI, ShelterType.of("지진해일 긴급대피장소 · 수용 300명"))
        assertEquals(ShelterType.CIVIL_DEFENSE, ShelterType.of("민방위 대피시설 · 지하 1층 · 수용 300명"))
        assertEquals(ShelterType.OTHER, ShelterType.of(""))
    }

    @Test fun `한 자리가 여러 대피소를 겸하면 종류를 모두 담는다`() {
        val a = Place(1, PlaceFormat.SHELTER, "초등학교", "", "이재민 임시주거시설 · 수용 80명", 37.0, 127.0)
        val b = Place(2, PlaceFormat.SHELTER, "초등학교", "", "지진 옥외대피소", 37.0, 127.0)
        val c = Place(3, PlaceFormat.SHELTER, "초등학교 지하", "", "민방위 대피시설", 37.0, 127.0)
        val h = PlaceLegend.hitOf(LegendItem.EVAC, PlaceSpot(listOf(a, b, c), 5.0))
        assertEquals(listOf(ShelterType.QUAKE, ShelterType.CIVIL_DEFENSE, ShelterType.DISPLACED), h.shelters)
        assertEquals(ShelterType.QUAKE.emoji, h.emoji)
        // AED 같은 다른 종류에는 붙지 않는다.
        val aed = PlaceLegend.hitOf(LegendItem.AED, PlaceSpot(listOf(Place(4, PlaceFormat.AED, "역", "", "1층", 37.0, 127.0)), 5.0))
        assertTrue(aed.shelters.isEmpty())
        assertEquals(LegendItem.AED.emoji, aed.emoji)
    }

    @Test fun `재난 대피소는 위치 팩에서만 찾고 쉼터는 지도 파일에서 찾는다`() {
        assertTrue(PlaceLegend.packOnly(LegendItem.EVAC))
        assertEquals(null, PlaceLegend.kindOf(LegendItem.SHELTER))
        assertEquals(PlaceFormat.SHELTER, PlaceLegend.kindOf(LegendItem.EVAC))
    }
}
