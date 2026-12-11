package com.magicconch.survival.map

import com.magicconch.survival.beacon.BeaconType
import com.magicconch.survival.beacon.Sighting
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapDisplayTest {
    private fun lightness(hex: String): Double {
        val rgb = hex.takeLast(6)
        val c = (0..2).map { rgb.substring(it * 2, it * 2 + 2).toInt(16) / 255.0 }
        return (c.max() + c.min()) / 2
    }

    private fun lightnessOf(css: String): Double {
        val c = requireNotNull(CssColor.parse(css)) { css }
        return (maxOf(c[0], c[1], c[2]) + minOf(c[0], c[1], c[2])) / 2.0
    }

    /** 바탕·땅·길·장소 이름이 하나씩 든 작은 바탕 스타일. */
    private val template = """{"version":8,"sources":{},"glyphs":"asset://map/fonts/{fontstack}/{range}.pbf","layers":[
      {"id":"background","type":"background","paint":{"background-color":"#f8f4f0"}},
      {"id":"wood","type":"fill","source":"openmaptiles","source-layer":"landcover","paint":{"fill-color":"hsl(82,46%,72%)","fill-outline-color":"#333333"}},
      {"id":"road","type":"line","source":"openmaptiles","source-layer":"transportation","paint":{"line-color":["interpolate",["linear"],["zoom"],5,"#ffffff",12,"rgba(40,40,40,0.5)"],"line-width":2}},
      {"id":"shield","type":"symbol","source":"openmaptiles","source-layer":"transportation_name","layout":{"text-field":["to-string",["get","ref"]],"text-size":10}},
      {"id":"poi","type":"symbol","source":"openmaptiles","source-layer":"poi","filter":[">=",["get","rank"],1],
       "layout":{"icon-image":["get","class"],"text-size":["interpolate",["linear"],["zoom"],10,11,16,14],
                 "text-field":["case",["has","name:nonlatin"],["concat",["get","name:latin"],"\n",["get","name:nonlatin"]],["coalesce",["get","name_en"],["get","name"]]]},
       "paint":{"text-color":"#666","text-halo-color":"#ffffff"}},
      {"id":"peak","type":"symbol","source":"openmaptiles","source-layer":"mountain_peak",
       "layout":{"text-size":11,"text-field":["concat",["get","name"],"\n",["to-string",["get","ele"]]," m"]}}
    ]}"""

    private fun build(display: MapDisplay = MapDisplay(), files: Int = 1, hidden: Set<LegendItem> = emptySet(), dem: MapStyle.Dem? = null) =
        JSONObject(MapStyle.build(template, List(files) { MapStyle.Source("pmtiles://file:///maps/$it.pmtiles") }, display, hidden, "ko", dem))

    private fun layers(style: JSONObject): List<JSONObject> = style.getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
    private fun layer(style: JSONObject, id: String) = layers(style).first { it.getString("id") == id }

    @Test fun darkThemeTurnsLightBackgroundsDarkAndDarkTextLight() {
        assertTrue(lightness(DarkTheme.darken("#F8F8F8")) < 0.2)
        assertTrue(lightness(DarkTheme.darken("#000000")) > 0.5)
        // 밝기 순서가 뒤집혀야 글자와 바탕의 대비가 그대로 남는다.
        assertTrue(lightness(DarkTheme.darken("#DDDDDD")) < lightness(DarkTheme.darken("#444444")))
    }

    @Test fun darkThemeKeepsHueAlphaAndIgnoresNonColors() {
        val water = DarkTheme.darken("#B5D6F1")
        val r = water.substring(1, 3).toInt(16); val b = water.substring(5, 7).toInt(16)
        assertTrue("물은 파란 기운이 남아야 한다: $water", b > r)
        assertTrue(DarkTheme.darken("#80FFFFFF").startsWith("#80"))
        assertEquals(9, DarkTheme.darken("#80FFFFFF").length)
        assertEquals("none", DarkTheme.darken("none"))
    }

    @Test fun deepDarkKeepsRoadsAndOutlinesVisibleOnNearBlack() {
        fun l(c: FloatArray) = (maxOf(c[0], c[1], c[2]) + minOf(c[0], c[1], c[2])) / 2.0
        val bg = l(DarkTheme.rgb(CssColor.parse("#f8f4f0")!!, deep = true))
        assertTrue("바탕은 거의 검정: $bg", bg < 0.04)
        // 흰 도로·회색 외곽선은 바탕보다 확실히 밝아야 한다(예전에는 도로가 바탕과 같이 검정이 됐다).
        for (line in listOf("#ffffff", "#fea", "#cfcdca", "hsl(0,0%,70%)")) {
            val v = l(DarkTheme.rgb(CssColor.parse(line)!!, deep = true, line = true))
            assertTrue("$line 선이 보여야 한다: $v", v - bg > 0.15)
        }
        // 물·건물 같은 면도 바탕과 구분된다.
        for (fill in listOf("rgb(158,189,255)", "hsl(35,8%,85%)")) {
            val v = l(DarkTheme.rgb(CssColor.parse(fill)!!, deep = true))
            assertTrue("$fill 면이 바탕과 달라야 한다: $v", v - bg > 0.025)
        }
    }

    @Test fun deepSoftMapStillShowsRoads() {
        val style = build(MapDisplay(dark = true, deep = true, soft = true))
        val bg = lightnessOf(layer(style, "background").getJSONObject("paint").getString("background-color"))
        val road = layer(style, "road@0").getJSONObject("paint").getJSONArray("line-color").getString(4)
        assertTrue("부드러운 완전 검정 지도에서도 도로가 보여야 한다", lightnessOf(road) - bg > 0.12)
    }

    @Test fun cssColorsParseInEveryNotationTheStyleUses() {
        assertEquals(listOf(1f, 1f, 1f, 1f), CssColor.parse("#fff")!!.toList())
        assertEquals(listOf(1f, 0f, 0f, 1f), CssColor.parse("#FF0000")!!.toList())
        assertEquals(0.5f, CssColor.parse("rgba(40, 40, 40, 0.5)")!![3], 1e-6f)
        val green = CssColor.parse("hsl(120, 100%, 50%)")!!
        assertEquals(listOf(0f, 1f, 0f), green.take(3))
        assertEquals(0.3f, CssColor.parse("hsla(0,0%,0%,0.3)")!![3], 1e-6f)
        assertEquals(null, CssColor.parse("airport_11"))
        assertEquals(null, CssColor.parse("#12"))
        assertEquals("rgba(255,0,0,0.5)", CssColor.format(floatArrayOf(1f, 0f, 0f, 0.5f)))
    }

    @Test fun oneCopyOfEveryMapLayerPerInstalledFile() {
        val one = build(files = 1)
        val two = build(files = 2)
        assertEquals(setOf("m0", MapStyle.WORLD_SOURCE), one.getJSONObject("sources").keys().asSequence().toSet())
        assertEquals("pmtiles://file:///maps/1.pmtiles", two.getJSONObject("sources").getJSONObject("m1").getString("url"))
        // 바탕과 세계 바탕(바다·국경·나라 이름)은 한 장, 나머지는 파일마다 한 벌.
        assertEquals(1 + 3 + 5, layers(one).size)
        assertEquals(1 + 3 + 5 * 2, layers(two).size)
        assertEquals("m1", layer(two, "road@1").getString("source"))
        assertEquals(layers(two).size, layers(two).map { it.getString("id") }.toSet().size)
    }

    @Test fun darkStyleRecolorsGroundAndTextButKeepsStructure() {
        val light = build()
        val dark = build(MapDisplay(dark = true))
        assertEquals(layers(light).map { it.getString("id") }, layers(dark).map { it.getString("id") })
        assertTrue(lightnessOf(layer(dark, "background").getJSONObject("paint").getString("background-color")) < 0.2)
        // 글자는 바탕보다 뚜렷이 밝고, 글자 테두리는 어두워진다.
        val bg = lightnessOf(layer(dark, "background").getJSONObject("paint").getString("background-color"))
        assertTrue(lightnessOf(layer(dark, "poi@0").getJSONObject("paint").getString("text-color")) > bg + 0.25)
        assertTrue(lightnessOf(layer(dark, "poi@0").getJSONObject("paint").getString("text-halo-color")) < 0.2)
        // 식 안에 든 색도 바뀌고, 배율·투명도·굵기는 그대로다.
        val line = layer(dark, "road@0").getJSONObject("paint")
        val expr = line.getJSONArray("line-color")
        assertEquals("interpolate", expr.getString(0))
        assertEquals(5, expr.getInt(3))
        assertTrue(lightnessOf(expr.getString(4)) < 0.2)
        assertEquals(0.5f, CssColor.parse(expr.getString(6))!![3], 1e-3f)
        assertEquals(2, line.getInt("line-width"))
        assertEquals(layer(light, "poi@0").getJSONObject("layout").get("icon-image").toString(), layer(dark, "poi@0").getJSONObject("layout").get("icon-image").toString())
    }

    @Test fun softStyleLowersContrastOnLightAndDarkAndLeavesTextAlone() {
        for (dark in listOf(false, true)) {
            val base = build(MapDisplay(dark = dark))
            val soft = build(MapDisplay(dark = dark, soft = true))
            assertEquals(layers(base).size, layers(soft).size)
            fun outline(s: JSONObject) = lightnessOf(layer(s, "wood@0").getJSONObject("paint").getString("fill-outline-color"))
            val bg = lightnessOf(layer(base, "background").getJSONObject("paint").getString("background-color"))
            // 외곽선이 바탕 쪽으로 다가간다.
            assertTrue("dark=$dark", Math.abs(outline(soft) - bg) < Math.abs(outline(base) - bg) - 0.2)
            assertNotEquals(layer(base, "wood@0").getJSONObject("paint").getString("fill-color"), layer(soft, "wood@0").getJSONObject("paint").getString("fill-color"))
            assertEquals(layer(base, "poi@0").getJSONObject("paint").toString(), layer(soft, "poi@0").getJSONObject("paint").toString())
        }
    }

    @Test fun textScaleMultipliesSizesButNotZoomStops() {
        val big = build(MapDisplay(textScale = 1.5f))
        assertEquals(15.0, layer(big, "shield@0").getJSONObject("layout").getDouble("text-size"), 1e-6)
        val expr = layer(big, "poi@0").getJSONObject("layout").getJSONArray("text-size")
        assertEquals(listOf(10, 16), listOf(expr.getInt(3), expr.getInt(5)))
        assertEquals(16.5, expr.getDouble(4), 1e-6)
        assertEquals(21.0, expr.getDouble(6), 1e-6)
        val stops = MapStyle.scaled(JSONObject("""{"stops":[[10,10],[14,12]]}"""), 2f) as JSONObject
        assertEquals("[[10,20],[14,24]]", stops.getJSONArray("stops").toString())
        assertEquals("[\"step\",[\"zoom\"],20,12,24]", MapStyle.scaled(JSONArray("""["step",["zoom"],10,12,12]"""), 2f).toString())
    }

    @Test fun placeNamesUseDeviceLanguageAndOtherTextStays() {
        val s = build()
        val name = """["coalesce",["get","name:ko"],["get","name"]]"""
        assertEquals(name, layer(s, "poi@0").getJSONObject("layout").get("text-field").toString())
        assertEquals("""["to-string",["get","ref"]]""", layer(s, "shield@0").getJSONObject("layout").get("text-field").toString())
        // 산봉우리는 이름만 바뀌고 높이는 남는다.
        assertEquals("""["concat",$name,"\n",["to-string",["get","ele"]]," m"]""", layer(s, "peak@0").getJSONObject("layout").get("text-field").toString())
    }

    @Test fun hiddenLegendAddsToThePoiFilterAndDropsWholeLayers() {
        val s = build(hidden = setOf(LegendItem.FUEL, LegendItem.NATURE))
        val f = layer(s, "poi@0").getJSONArray("filter")
        assertEquals("all", f.getString(0))
        assertEquals(">=", f.getJSONArray(1).getString(0)) // 원래 필터는 남는다
        assertTrue(f.get(2).toString().contains("\"fuel\""))
        assertEquals("case", f.getJSONArray(2).getString(0))
        assertFalse(layers(s).any { it.getString("id").startsWith("peak") })
        assertFalse(layer(build(), "poi@0").getJSONArray("filter").toString().contains("fuel"))
    }

    @Test fun hillshadeSitsAboveGroundAndBelowLinesOnlyWhenTurnedOnAndAvailable() {
        val dem = MapStyle.Dem("file:///dem/tiles/{z}/{x}/{y}.png", 8, 12, doubleArrayOf(126.0, 37.0, 128.0, 38.0))
        val on = build(MapDisplay(hills = true), dem = dem)
        val ids = layers(on).map { it.getString("id") }
        assertEquals(listOf("background", MapStyle.WORLD_OCEAN, MapStyle.WORLD_BORDER, "wood@0", MapStyle.HILLS_LAYER, "road@0"), ids.take(6))
        val src = on.getJSONObject("sources").getJSONObject(MapStyle.DEM_SOURCE)
        assertEquals("raster-dem", src.getString("type"))
        assertEquals("terrarium", src.getString("encoding"))
        assertEquals(listOf(126.0, 37.0, 128.0, 38.0), src.getJSONArray("bounds").let { b -> (0 until 4).map { b.getDouble(it) } })
        assertFalse(build(MapDisplay(hills = false), dem = dem).getJSONObject("sources").has(MapStyle.DEM_SOURCE))
        assertFalse(layers(build(MapDisplay(hills = true), dem = null)).any { it.getString("id") == MapStyle.HILLS_LAYER })
    }

    @Test fun worldBaseSitsUnderEveryMapAndFadesOutAsRegionsTakeOver() {
        for (files in listOf(0, 2)) {
            val s = build(files = files)
            val ids = layers(s).map { it.getString("id") }
            assertEquals(listOf("background", MapStyle.WORLD_OCEAN, MapStyle.WORLD_BORDER), ids.take(3))
            assertEquals(MapStyle.WORLD_LABEL, ids.last())
            assertEquals(MapStyle.WORLD_DATA, s.getJSONObject("sources").getJSONObject(MapStyle.WORLD_SOURCE).getString("data"))
        }
        val s = build()
        val ocean = layer(s, MapStyle.WORLD_OCEAN)
        assertEquals(8, ocean.getInt("maxzoom"))
        // 바다는 받은 지도의 물 색을 따른다.
        assertEquals("rgb(158,189,255)", ocean.getJSONObject("paint").getString("fill-color"))
        assertEquals("""["coalesce",["get","name:ko"],["get","name"]]""", layer(s, MapStyle.WORLD_LABEL).getJSONObject("layout").get("text-field").toString())
        val dark = build(MapDisplay(dark = true))
        assertTrue(lightnessOf(layer(dark, MapStyle.WORLD_LABEL).getJSONObject("paint").getString("text-color")) > 0.5)
    }

    @Test fun textScaleSnapsToTenthsAndStaysInRange() {
        assertEquals(1.2f, MapDisplay.snapText(1.234f), 0.0001f)
        assertEquals(0.8f, MapDisplay.snapText(0.1f), 0.0001f)
        assertEquals(2f, MapDisplay.snapText(9f), 0.0001f)
    }

    @Test fun rotationModeCyclesThroughAllThree() {
        assertEquals(MapDisplay.FREE, MapDisplay.nextRotation(MapDisplay.NORTH))
        assertEquals(MapDisplay.HEADING, MapDisplay.nextRotation(MapDisplay.FREE))
        assertEquals(MapDisplay.NORTH, MapDisplay.nextRotation(MapDisplay.HEADING))
    }

    @Test fun scaleBarPicksRoundLengthsThatFit() {
        val (m, dp) = ScaleBar.pick(metersPerDp = 7.3, maxDp = 100f)
        assertEquals(500.0, m, 1e-9)
        assertEquals(500f / 7.3f, dp, 1e-3f)
        assertEquals(2000.0, ScaleBar.pick(30.0, 100f).first, 1e-9)
        assertEquals(0.0, ScaleBar.pick(0.0, 100f).first, 1e-9)
        assertEquals("500 m", ScaleBar.label(500.0))
        assertEquals("2 km", ScaleBar.label(2000.0))
        assertEquals("50 cm", ScaleBar.label(0.5))
        assertEquals("", ScaleBar.label(0.0))
    }

    @Test fun beaconPinsChangeOnlyWhenWhatIsDrawnChanges() {
        fun seen(id: Int, type: BeaconType, lat: Double?, lon: Double?, rssi: Int = -60, lastSeen: Long = 1_000L, seq: Int = 1) = Sighting(
            id, type, lat, lon, batteryPercent = 80, batteryMinutes = null, accuracyM = 10, fixTime = null,
            seq = seq, rssi = rssi, firstSeen = 0L, lastSeen = lastSeen,
        )
        val byType = { s: Sighting -> s.type.name }
        val pins = beaconPins(
            listOf(seen(7, BeaconType.SOS, 37.5, 127.0), seen(8, BeaconType.SOS, null, null), seen(9, BeaconType.LOCATION, 37.6, null), seen(3, BeaconType.SAFE, 35.1, 129.0)),
            byType,
        )
        // 위치가 없는 비콘은 핀이 없다. 순서는 받은 그대로다.
        assertEquals(listOf(BeaconPin(7, "🆘", "SOS", 37.5, 127.0), BeaconPin(3, "✅", "SAFE", 35.1, 129.0)), pins)
        // 광고를 다시 받아 세기·받은 시각·순번만 달라진 목록은 같은 핀이다(지도에 다시 올리지 않는다).
        val heardAgain = listOf(seen(7, BeaconType.SOS, 37.5, 127.0, rssi = -91, lastSeen = 9_000L, seq = 5), seen(3, BeaconType.SAFE, 35.1, 129.0, rssi = -40))
        assertEquals(pins, beaconPins(heardAgain, byType))
        // 자리·글자·순서가 바뀌면 다른 핀이다.
        assertNotEquals(pins, beaconPins(listOf(seen(7, BeaconType.SOS, 37.5001, 127.0), seen(3, BeaconType.SAFE, 35.1, 129.0)), byType))
        assertNotEquals(pins, beaconPins(heardAgain) { "1분 전" })
        assertNotEquals(pins, beaconPins(heardAgain.reversed(), byType))
    }
}
