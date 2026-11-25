package com.magicconch.survival.map

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MapExtrasTest {
    /** 앱에 든 실제 바탕 스타일. 기준 레이어 이름이 바뀌면 여기서 걸린다. */
    private val template: String = listOf("src/main/assets/map/style.json", "app/src/main/assets/map/style.json")
        .map(::File).first { it.exists() }.readText()

    private fun build(display: MapDisplay = MapDisplay()) =
        JSONObject(MapStyle.build(template, listOf(MapStyle.Source("pmtiles://file:///maps/kr.pmtiles")), display, emptySet(), "ko"))

    private fun ids(style: JSONObject): List<String> = style.getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("id") } }

    @Test fun extraLayersSitNextToTheirAnchorsInTheRealStyle() {
        val ids = ids(build())
        fun at(id: String) = ids.indexOf("$id@0").also { assertTrue("$id 가 없다", it >= 0) }
        // 땅은 길 아래, 비포장 점선은 길 위·다리 아래, 케이블카는 다리 위, 번지는 장소 기호 아래.
        assertTrue(at("landcover_farmland") > at("landcover_wetland") && at("landcover_farmland") < at("road_minor"))
        assertTrue(at("landcover_rock") < at("road_minor"))
        assertTrue(at("landuse_military_outline") > at("landuse_military") && at("landuse_military") < at("road_minor"))
        assertTrue(at("ferry") > at("water"))
        assertTrue(at("road_unpaved") > at("road_motorway") && at("road_unpaved") < at("bridge_motorway"))
        assertTrue(at("aerialway") > at("bridge_transit_rail_hatching"))
        assertEquals(at("poi_r20") - 1, at("housenumber"))
        for (id in listOf("landuse_industrial", "landuse_commercial", "landuse_quarry", "waterway_river_intermittent", "waterway_other_intermittent")) at(id)
    }

    @Test fun buildings3dHiddenUntilSwitchedOn() {
        fun ext(d: MapDisplay) = build(d).getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            .first { it.getString("id") == MapExtras.BUILDING_3D + "@0" }
        assertEquals("none", ext(MapDisplay()).getJSONObject("layout").getString("visibility"))
        assertEquals("visible", ext(MapDisplay(buildings3d = true)).getJSONObject("layout").getString("visibility"))
        val on = ids(build(MapDisplay(buildings3d = true)))
        assertEquals(on.indexOf("building@0") + 1, on.indexOf(MapExtras.BUILDING_3D + "@0"))
    }

    @Test fun intermittentWaterwaysAreDashedAndSplitFromPerennialOnes() {
        val layers = build().getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        val river = layers.first { it.getString("id") == "waterway_river@0" }
        val dry = layers.first { it.getString("id") == "waterway_river_intermittent@0" }
        assertTrue(dry.getJSONObject("paint").has("line-dasharray"))
        assertFalse(river.getJSONObject("paint").has("line-dasharray"))
        assertTrue(river.get("filter").toString().contains("\"!=\",[\"get\",\"intermittent\"],1"))
        assertTrue(dry.get("filter").toString().contains("\"==\",[\"get\",\"intermittent\"],1"))
    }

    @Test fun survivalTiersShowPriorityPlacesBeforeFullPoiZoom() {
        val layers = build().getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        val tiers = MapExtras.SURVIVAL_TIERS.indices.map { i -> layers.first { it.getString("id") == "${MapExtras.SURVIVAL_PREFIX}${i + 1}@0" } }
        // 단계가 앞설수록 더 축소해도 보이고, 모두 바탕 장소 레이어가 시작하는 배율 전에 끝난다.
        val minZooms = tiers.map { it.getDouble("minzoom") }
        assertEquals(minZooms.sorted(), minZooms)
        assertTrue(tiers.all { it.getDouble("maxzoom") == MapExtras.FULL_POI_ZOOM.toDouble() })
        assertEquals(MapExtras.FULL_POI_ZOOM.toDouble(), layers.first { it.getString("id") == "poi_r1@0" }.getDouble("minzoom"), 0.0)
        assertTrue(tiers[0].get("filter").toString().contains("hospital"))
        // 겹칠 때 먼저 자리를 잡도록 1단계가 맨 위(뒤)에 있다.
        val ids = ids(build())
        assertTrue(ids.indexOf("${MapExtras.SURVIVAL_PREFIX}1@0") > ids.indexOf("${MapExtras.SURVIVAL_PREFIX}4@0"))
        // 숨긴 범례는 단계 레이어에서도 빠진다.
        val hidden = JSONObject(MapStyle.build(template, listOf(MapStyle.Source("pmtiles://file:///maps/kr.pmtiles")), MapDisplay(), setOf(LegendItem.HOSPITAL), "ko"))
            .getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            .first { it.getString("id") == "${MapExtras.SURVIVAL_PREFIX}1@0" }
        assertTrue(hidden.get("filter").toString().contains("\"case\""))
    }

    @Test fun darkMapRecolorsExtraLayersToo() {
        val light = build().getJSONArray("layers").toString()
        val dark = build(MapDisplay(dark = true, buildings3d = true)).getJSONArray("layers")
        val ext = (0 until dark.length()).map { dark.getJSONObject(it) }.first { it.getString("id") == MapExtras.BUILDING_3D + "@0" }
        assertFalse(ext.getJSONObject("paint").getString("fill-extrusion-color").startsWith("hsl("))
        assertTrue(light.contains("hsla(0,75%,60%,0.13)"))
    }
}
