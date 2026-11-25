package com.magicconch.survival.map

import com.magicconch.survival.kb.place.PlaceFormat
import com.magicconch.survival.kb.place.PlaceSpot
import com.magicconch.survival.location.Geo

/**
 * 앱에 내장된 위치 팩(대피소·AED·급수·병원)을 지도 범례 검색에 섞는다.
 * 지도 파일(OSM)에 없는 공공 데이터라서, 같은 범례를 고르면 두 곳의 결과를 가까운 순으로 합쳐 보여 준다.
 */
object PlaceLegend {
    /** 지도 파일에 없어 위치 팩에서만 찾는 범례. 지도 파일은 읽지 않는다. */
    fun packOnly(item: LegendItem?): Boolean = item != null && item.tags.isEmpty() && kindOf(item) != null

    /** 이 범례를 위치 팩의 어느 종류에서 찾는지. 팩에 없는 범례는 null. */
    fun kindOf(item: LegendItem?): String? = when (item) {
        LegendItem.EVAC -> PlaceFormat.SHELTER
        LegendItem.AED -> PlaceFormat.AED
        LegendItem.WATER -> PlaceFormat.WATER
        LegendItem.HOSPITAL -> PlaceFormat.HOSPITAL
        else -> null
    }

    private const val SAME_SPOT_M = 40.0

    /** 위치 팩의 한 자리를 검색 결과 하나로. 그 자리에 있는 것들은 [PoiHit.details] 에 담는다. */
    fun hitOf(item: LegendItem?, spot: PlaceSpot): PoiHit = PoiHit(
        item, spot.places.first().name, spot.lat, spot.lon, spot.meters, spot.places.map { PoiDetail(it.name, it.address, it.note) },
        spot.places.filter { it.kind == PlaceFormat.SHELTER }.map { ShelterType.of(it.note) }.distinct().sorted(),
    )

    /**
     * 두 목록을 가까운 순으로 합친다. 위치 팩의 곳([pack])은 자리마다 하나로 이미 묶여 있으므로 모두 남긴다.
     * 지도 파일의 곳([map])은 같은 범례의 팩 자리나 앞선 지도 자리와 [SAME_SPOT_M] 안에 겹치면 뺀다. 팩 쪽이 설치 위치까지 알려 주기 때문이다.
     */
    fun merge(map: List<PoiHit>, pack: List<PoiHit>, limit: Int = 60): List<PoiHit> {
        fun near(a: PoiHit, b: PoiHit) = a.item == b.item && Geo.distance(a.lat, a.lon, b.lat, b.lon) < SAME_SPOT_M
        val kept = ArrayList<PoiHit>()
        for (h in map.sortedBy { it.meters }) {
            if (pack.none { near(it, h) } && kept.none { near(it, h) }) kept += h
        }
        return (pack + kept).sortedBy { it.meters }.take(limit)
    }
}
