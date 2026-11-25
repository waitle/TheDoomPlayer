package com.magicconch.survival.map

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LegendTest {
    /** 스타일 필터 가운데 이 앱이 만드는 꼴(case, match-get)만 계산한다. */
    private fun eval(f: Any, props: Map<String, String>): Boolean {
        if (f is Boolean) return f
        f as JSONArray
        return when (f.getString(0)) {
            "all" -> (1 until f.length()).all { eval(f.get(it), props) }
            "any" -> (1 until f.length()).any { eval(f.get(it), props) }
            "case" -> if (eval(f.get(1), props)) eval(f.get(2), props) else eval(f.get(3), props)
            "match" -> {
                val value = props[f.getJSONArray(1).getString(1)]
                val labels = f.getJSONArray(2)
                val hit = (0 until labels.length()).any { labels.getString(it) == value }
                if (hit) f.getBoolean(3) else f.getBoolean(4)
            }
            else -> error("unexpected filter ${f.getString(0)}")
        }
    }

    private fun shown(hidden: Set<LegendItem>, cls: String, subclass: String): Boolean {
        val f = PoiClasses.hiddenFilter(hidden) ?: return true
        return eval(f, mapOf("class" to cls, "subclass" to subclass))
    }

    @Test fun nothingHiddenMeansNoFilter() {
        assertEquals(null, PoiClasses.hiddenFilter(emptySet()))
        assertEquals(emptySet<String>(), PoiClasses.hiddenLayers(emptySet()))
    }

    @Test fun hidingOneLegendRemovesOnlyItsPlaces() {
        val hidden = setOf(LegendItem.FUEL)
        assertFalse(shown(hidden, "fuel", "fuel"))
        assertTrue(shown(hidden, "hospital", "hospital"))
        assertTrue(shown(hidden, "grocery", "supermarket"))
        // 같은 묶음(class)이어도 범례가 다르면 남는다: 충전소는 주유소가 아니다.
        assertTrue(shown(hidden, "fuel", "charging_station"))
        assertFalse(shown(setOf(LegendItem.HOSPITAL), "hospital", "clinic"))
        // subclass 에 종교·종목이 들어 있는 장소는 class 로 고른다.
        assertFalse(shown(setOf(LegendItem.WORSHIP), "place_of_worship", "buddhist"))
        assertFalse(shown(setOf(LegendItem.SPORT), "pitch", "tennis"))
        assertTrue(shown(setOf(LegendItem.WORSHIP), "pitch", "tennis"))
        // subclass 가 없는 장소도 class 로 고른다.
        assertFalse(eval(PoiClasses.hiddenFilter(setOf(LegendItem.WORSHIP))!!, mapOf("class" to "place_of_worship")))
    }

    @Test fun shopsGoButVisibleMartStaysWhenOtherShopsAreHidden() {
        val hidden = setOf(LegendItem.SHOP)
        assertFalse(shown(hidden, "shop", "bakery"))
        assertFalse(shown(hidden, "clothing_store", "clothes"))
        assertTrue(shown(hidden, "grocery", "supermarket"))
        assertTrue(shown(hidden, "shop", "convenience"))
        assertTrue(shown(hidden, "restaurant", "restaurant"))
    }

    @Test fun everyShopGoesWhenShopsAndMartsAreHidden() {
        val hidden = setOf(LegendItem.SHOP, LegendItem.MART)
        assertFalse(shown(hidden, "grocery", "supermarket"))
        assertFalse(shown(hidden, "shop", "bakery"))
        assertTrue(shown(hidden, "bank", "atm"))
    }

    @Test fun everythingHiddenLeavesNoKnownPlace() {
        val all = LegendItem.entries.toSet()
        for ((c, s) in listOf("fuel" to "fuel", "shop" to "bakery", "railway" to "station", "toilets" to "toilets", "lodging" to "hotel")) {
            assertFalse("$c/$s", shown(all, c, s))
        }
        assertEquals(setOf(PoiClasses.PEAK, PoiClasses.AIRPORT), PoiClasses.hiddenLayers(all))
    }

    @Test fun querySearchFindsLegendByLabelOrOsmValue() {
        val labels = mapOf(LegendItem.PHARMACY to "약국", LegendItem.FUEL to "주유소·연료")
        val label = { i: LegendItem -> labels[i] ?: "?" }
        assertEquals(listOf(LegendItem.PHARMACY), matchLegend("약국", label))
        assertEquals(listOf(LegendItem.FUEL), matchLegend(" 주유 ", label))
        assertTrue(LegendItem.PHARMACY in matchLegend("pharmacy", label))
        assertEquals(emptyList<LegendItem>(), matchLegend("", label))
        // 신호등·벤치처럼 검색 대상이 아닌 것은 영어 값으로도 나오지 않는다.
        assertFalse(LegendItem.OTHER in matchLegend("bench", label))
    }

    @Test fun mapFeaturesMapToLegend() {
        assertEquals(LegendItem.FUEL, PoiClasses.itemOf(mapOf("class" to "fuel", "subclass" to "fuel", "name" to "x")))
        assertEquals(LegendItem.MART, PoiClasses.itemOf(mapOf("class" to "shop", "subclass" to "convenience")))
        assertEquals(LegendItem.SHOP, PoiClasses.itemOf(mapOf("class" to "shop", "subclass" to "bakery")))
        assertEquals(LegendItem.RAIL, PoiClasses.itemOf(mapOf("class" to "railway", "subclass" to "subway")))
        assertEquals(LegendItem.LODGING, PoiClasses.itemOf(mapOf("class" to "lodging", "subclass" to "hotel")))
        assertEquals(LegendItem.SHELTER, PoiClasses.itemOf(mapOf("class" to "lodging", "subclass" to "alpine_hut")))
        assertEquals(null, PoiClasses.itemOf(mapOf("class" to "fuel", "subclass" to "charging_station")))
        assertEquals(LegendItem.WORSHIP, PoiClasses.itemOf(mapOf("class" to "place_of_worship", "subclass" to "christian")))
        assertEquals(LegendItem.WORSHIP, PoiClasses.itemOf(mapOf("class" to "place_of_worship")))
        assertEquals(LegendItem.SPORT, PoiClasses.itemOf(mapOf("class" to "pitch", "subclass" to "soccer")))
        assertEquals(LegendItem.TOURISM, PoiClasses.itemOf(mapOf("class" to "information", "subclass" to "guidepost")))
        assertEquals(LegendItem.POLICE, PoiClasses.itemOf(mapOf("class" to "office", "subclass" to "diplomatic")))
        assertEquals(null, PoiClasses.itemOf(mapOf("class" to "office", "subclass" to "company")))
        // 필터와 표가 같은 답을 낸다.
        for ((c, sub) in listOf("fuel" to "fuel", "fuel" to "charging_station", "shop" to "bakery", "grocery" to "supermarket", "pitch" to "tennis", "office" to "company", "lodging" to "alpine_hut")) {
            for (item in LegendItem.entries) {
                assertEquals("$c/$sub $item", PoiClasses.item(PoiClasses.POI, c, sub) != item, shown(setOf(item), c, sub))
            }
        }
        // 산봉우리와 공항은 레이어로 가른다.
        assertEquals(LegendItem.NATURE, PoiClasses.itemOf(mapOf(PoiClasses.LAYER_KEY to PoiClasses.PEAK, "class" to "peak")))
        assertEquals(LegendItem.AIR, PoiClasses.itemOf(mapOf(PoiClasses.LAYER_KEY to PoiClasses.AIRPORT, "class" to "international")))
    }

    @Test fun pickSortsByDistanceMergesDuplicatesAndFiltersByLegendOrName() {
        val c = LatLong(37.5, 127.0)
        val near = 0.0009 // ≈ 100 m
        fun fuel(name: String?) = buildMap { put("class", "fuel"); put("subclass", "fuel"); if (name != null) put("name", name) }
        val raws = listOf(
            RawPoi(fuel("먼 주유소"), 37.5 + 5 * near, 127.0),
            RawPoi(fuel("가까운 주유소"), 37.5 + near, 127.0),
            // 같은 주유소가 옆 타일에도 들어 있다.
            RawPoi(fuel("가까운 주유소"), 37.5 + near + 0.0001, 127.0),
            RawPoi(mapOf("class" to "pharmacy", "subclass" to "pharmacy", "name" to "약국"), 37.5, 127.0 + near),
            RawPoi(fuel(null), 37.5 - 2 * near, 127.0),
        )
        val label = { i: LegendItem -> if (i == LegendItem.FUEL) "주유소" else i.name }
        val fuel = PoiSearch.pick(raws, c, "ko", LegendItem.FUEL, null, label)
        assertEquals(listOf("가까운 주유소", "주유소", "먼 주유소"), fuel.map { it.name })
        assertTrue(fuel.zipWithNext().all { (a, b) -> a.meters <= b.meters })

        val byName = PoiSearch.pick(raws, c, "ko", null, "약", label)
        assertEquals(listOf("약국"), byName.map { it.name })
        assertEquals(LegendItem.PHARMACY, byName.single().item)
    }

    @Test fun localizedNameWinsOverDefaultName() {
        assertEquals("서울역", PoiSearch.nameOf(mapOf("name" to "Seoul Station", "name:ko" to "서울역"), "ko"))
        assertEquals("Seoul Station", PoiSearch.nameOf(mapOf("name" to "Seoul Station"), "ko"))
        assertEquals(null, PoiSearch.nameOf(mapOf("class" to "fuel"), "ko"))
    }

    @Test fun hiddenNamesIgnoreUnknownAndNonLegendKeys() {
        assertEquals(setOf(LegendItem.FUEL), hiddenLegend(setOf("FUEL", "BEACON", "OLD_NAME")))
    }
}
