package com.magicconch.survival.map

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPOutputStream

/** 지도 파일(PMTiles)·벡터 타일 읽기와 그 위의 장소 검색, 고도 타일 만들기. */
class MapFileTest {
    @get:Rule val tmp = TemporaryFolder()

    // ---- 시험용 파일 만들기 ----

    private fun varint(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while (v >= 0x80) { out.write(((v and 0x7f) or 0x80).toInt()); v = v ushr 7 }
        out.write(v.toInt())
    }

    private fun gzip(b: ByteArray): ByteArray = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()

    private class Entry(val id: Long, val run: Int, val length: Int, val offset: Long)

    private fun directory(entries: List<Entry>): ByteArray {
        val o = ByteArrayOutputStream()
        varint(o, entries.size.toLong())
        var last = 0L
        for (e in entries) { varint(o, e.id - last); last = e.id }
        for (e in entries) varint(o, e.run.toLong())
        for (e in entries) varint(o, e.length.toLong())
        for (e in entries) varint(o, e.offset + 1)
        return gzip(o.toByteArray())
    }

    /** 타일 번호 → 타일 바이트로 PMTiles v3 파일을 만든다. [leaf] 면 잎 디렉터리를 한 단 둔다. */
    private fun pmtiles(
        tiles: Map<Long, ByteArray>, minZoom: Int, maxZoom: Int, leaf: Boolean = false,
        type: Int = PmTiles.TYPE_MVT, bounds: DoubleArray = doubleArrayOf(126.0, 37.0, 128.0, 38.0),
    ): File {
        val ids = tiles.keys.sorted()
        val data = ByteArrayOutputStream()
        val entries = ids.map { id -> val z = gzip(tiles.getValue(id)); Entry(id, 1, z.size, data.size().toLong()).also { data.write(z) } }
        val leafBytes = if (leaf) directory(entries) else ByteArray(0)
        val root = if (leaf) directory(listOf(Entry(ids.first(), 0, leafBytes.size, 0))) else directory(entries)
        val h = ByteBuffer.allocate(127).order(ByteOrder.LITTLE_ENDIAN)
        h.put("PMTiles".toByteArray()); h.put(3)
        val rootOffset = 127L; val leafOffset = rootOffset + root.size; val tileOffset = leafOffset + leafBytes.size
        h.putLong(8, rootOffset); h.putLong(16, root.size.toLong())
        h.putLong(40, leafOffset); h.putLong(48, leafBytes.size.toLong())
        h.putLong(56, tileOffset); h.putLong(64, data.size().toLong())
        h.put(97, 2); h.put(98, 2); h.put(99, type.toByte())
        h.put(100, minZoom.toByte()); h.put(101, maxZoom.toByte())
        bounds.forEachIndexed { i, degrees -> h.putInt(102 + 4 * i, (degrees * 1e7).toInt()) }
        return tmp.newFile().also { f -> f.outputStream().use { it.write(h.array()); it.write(root); it.write(leafBytes); it.write(data.toByteArray()) } }
    }

    private fun field(o: ByteArrayOutputStream, number: Int, bytes: ByteArray) {
        varint(o, ((number shl 3) or 2).toLong()); varint(o, bytes.size.toLong()); o.write(bytes)
    }

    private fun field(o: ByteArrayOutputStream, number: Int, value: Long) { varint(o, (number shl 3).toLong()); varint(o, value) }

    private fun zig(v: Int): Long = ((v shl 1) xor (v shr 31)).toLong() and 0xFFFFFFFFL

    /** 점 하나짜리 피처들로 벡터 타일 레이어 하나를 만든다. 값은 문자열, 숫자(Long)는 정수로 적는다. */
    private fun mvtLayer(name: String, features: List<Triple<Map<String, Any>, Int, Int>>, extent: Int = 4096): ByteArray {
        val keys = features.flatMap { it.first.keys }.distinct()
        val values = features.flatMap { it.first.values }.distinct()
        val layer = ByteArrayOutputStream()
        field(layer, 15, 2L)
        field(layer, 1, name.toByteArray())
        for ((tags, x, y) in features) {
            val f = ByteArrayOutputStream()
            val packedTags = ByteArrayOutputStream()
            for ((k, v) in tags) { varint(packedTags, keys.indexOf(k).toLong()); varint(packedTags, values.indexOf(v).toLong()) }
            field(f, 2, packedTags.toByteArray())
            field(f, 3, 1L)
            val geom = ByteArrayOutputStream()
            varint(geom, ((1 shl 3) or 1).toLong()); varint(geom, zig(x)); varint(geom, zig(y))
            field(f, 4, geom.toByteArray())
            field(layer, 2, f.toByteArray())
        }
        for (k in keys) field(layer, 3, k.toByteArray())
        for (v in values) {
            val value = ByteArrayOutputStream()
            if (v is Long) field(value, 4, v) else field(value, 1, v.toString().toByteArray())
            field(layer, 4, value.toByteArray())
        }
        field(layer, 5, extent.toLong())
        return ByteArrayOutputStream().also { field(it, 3, layer.toByteArray()) }.toByteArray()
    }

    // ---- PMTiles ----

    @Test fun tileIdsFollowTheHilbertCurveOfTheSpec() {
        assertEquals(0L, PmTiles.tileId(0, 0, 0))
        assertEquals(listOf(1L, 2L, 3L, 4L), listOf(PmTiles.tileId(1, 0, 0), PmTiles.tileId(1, 0, 1), PmTiles.tileId(1, 1, 1), PmTiles.tileId(1, 1, 0)))
        assertEquals(5L, PmTiles.tileId(2, 0, 0))
        // 한 배율 안에서 번호는 빠짐없이 한 번씩 나온다.
        val z = 5
        val ids = (0 until (1 shl z)).flatMap { x -> (0 until (1 shl z)).map { y -> PmTiles.tileId(z, x, y) } }.sorted()
        val first = PmTiles.tileId(z, 0, 0)
        assertEquals((first until first + (1L shl (2 * z))).toList(), ids)
        // 번호가 이웃한 타일은 자리도 이웃한다.
        val at = HashMap<Long, Pair<Int, Int>>()
        for (x in 0 until (1 shl z)) for (y in 0 until (1 shl z)) at[PmTiles.tileId(z, x, y)] = x to y
        for (i in first until first + (1L shl (2 * z)) - 1) {
            val (ax, ay) = at.getValue(i); val (bx, by) = at.getValue(i + 1)
            assertEquals(1, Math.abs(ax - bx) + Math.abs(ay - by))
        }
    }

    @Test fun readsHeaderAndTilesThroughRootAndLeafDirectories() {
        val a = "tile-a".toByteArray(); val b = "tile-b".toByteArray()
        for (leaf in listOf(false, true)) {
            val f = pmtiles(mapOf(PmTiles.tileId(14, 13975, 6344) to a, PmTiles.tileId(14, 13976, 6344) to b, PmTiles.tileId(3, 6, 3) to b), 0, 14, leaf)
            assertTrue(PmTiles.isVectorMap(f))
            val pm = requireNotNull(PmTiles.open(f))
            pm.use {
                assertEquals(14, pm.header.maxZoom)
                assertEquals(37.5, pm.header.center.latitude, 1e-6)
                assertEquals(127.0, pm.header.center.longitude, 1e-6)
                assertTrue(pm.header.contains(37.5, 127.0))
                assertFalse(pm.header.contains(35.0, 127.0))
                assertArrayEquals("leaf=$leaf", a, pm.tile(14, 13975, 6344))
                assertArrayEquals(b, pm.tile(14, 13976, 6344))
                assertArrayEquals(b, pm.tile(3, 6, 3))
                assertNull(pm.tile(14, 13977, 6344))
                assertNull(pm.tile(14, 0, 0))
                assertNull(pm.tile(15, 0, 0))
            }
        }
    }

    @Test fun otherFilesAreNotMaps() {
        assertFalse(PmTiles.isVectorMap(tmp.newFile().also { it.writeText("mapsforge binary OSM") }))
        assertFalse(PmTiles.isVectorMap(tmp.newFile().also { it.writeBytes(ByteArray(300)) }))
        // 그림 타일(PNG)이 든 PMTiles 는 지도 파일로 받지 않는다.
        assertFalse(PmTiles.isVectorMap(pmtiles(mapOf(0L to ByteArray(1)), 0, 0, type = 2)))
        assertNull(PmTiles.open(File(tmp.root, "none.pmtiles")))
    }

    // ---- 벡터 타일 ----

    @Test fun decodesPointsAndTagsOfWantedLayersOnly() {
        val tile = mvtLayer("water", listOf(Triple(mapOf("class" to "lake"), 10, 10))) +
            mvtLayer("poi", listOf(
                Triple(mapOf("class" to "fuel", "subclass" to "fuel", "name" to "소라 주유소", "rank" to 3L), 2048, 1024),
                Triple(mapOf("class" to "shop", "subclass" to "bakery"), -64, 4100),
            ))
        val got = Mvt.points(tile, setOf("poi", "mountain_peak"))
        assertEquals(setOf("poi"), got.keys)
        val (fuel, bakery) = got.getValue("poi")
        assertEquals(mapOf("class" to "fuel", "subclass" to "fuel", "name" to "소라 주유소", "rank" to "3"), fuel.tags)
        assertEquals(0.5, fuel.fx, 1e-9)
        assertEquals(0.25, fuel.fy, 1e-9)
        assertTrue(bakery.fx < 0 && bakery.fy > 1)
        assertEquals(emptyMap<String, List<MvtPoint>>(), Mvt.points(byteArrayOf(0x1a, 0x7f, 1, 2), setOf("poi")))
    }

    private fun buildingTile(rings: List<List<Pair<Int, Int>>>, roof: Float, base: Long): ByteArray {
        val geometry = ByteArrayOutputStream()
        var x = 0
        var y = 0
        for (ring in rings) {
            varint(geometry, 9)
            for ((i, vertex) in ring.withIndex()) {
                if (i == 1) varint(geometry, (((ring.size - 1) shl 3) or 2).toLong())
                varint(geometry, zig(vertex.first - x))
                varint(geometry, zig(vertex.second - y))
                x = vertex.first
                y = vertex.second
            }
            varint(geometry, 15)
        }

        val polygon = ByteArrayOutputStream().apply {
            field(this, 2, byteArrayOf(0, 0, 1, 1))
            field(this, 3, 3L)
            field(this, 4, geometry.toByteArray())
        }
        val layer = ByteArrayOutputStream().apply {
            field(this, 15, 2L)
            field(this, 1, "building".toByteArray())
            field(this, 2, polygon.toByteArray())
            field(this, 2, byteArrayOf(0x18, 1, 0x22, 3, 9, 0, 0))
            field(this, 3, "render_height".toByteArray())
            field(this, 3, "render_min_height".toByteArray())
            field(this, 4, ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN).put(21).putFloat(roof).array())
            field(this, 4, ByteArrayOutputStream().apply { field(this, 5, base) }.toByteArray())
            field(this, 5, 100L)
        }
        return ByteArrayOutputStream().apply { field(this, 3, layer.toByteArray()) }.toByteArray()
    }

    @Test fun decodesBuildingRingsAndHeightsAcrossTileEdges() {
        val sourceRings = listOf(
            listOf(-10 to 10, 60 to 10, 60 to 80, -10 to 80),
            listOf(10 to 20, 10 to 60, 40 to 60, 40 to 20),
            listOf(70 to 90, 105 to 90, 105 to 99, 70 to 99),
        )
        val tile = buildingTile(sourceRings, roof = 12.5f, base = 4L)
        val buildings = Mvt.polygons(tile, "building")
        val rings = sourceRings.map { ring -> ring.map { (x, y) -> MvtVertex(x / 100.0, y / 100.0) } }
        assertEquals(listOf(rings.take(2), rings.drop(2)), buildings.map { it.rings })
        val heights = mapOf("render_height" to "12.5", "render_min_height" to "4")
        assertEquals(listOf(heights, heights), buildings.map { it.tags })
        assertTrue(Mvt.polygons(tile, "poi").isEmpty())
    }

    @Test fun longProfileReadsBuildingsBeyondViewshedAcrossDateLine() {
        val zoom = 14
        val y = TileMath.y(0.01, zoom)
        val latitude = TileMath.lat(y, 0.5, zoom)
        val origin = TerrainAnalysis.Point(latitude, 179.98)
        val target = TerrainAnalysis.Point(latitude, -179.94)
        val tile = buildingTile(listOf(listOf(49 to 45, 51 to 45, 51 to 55, 49 to 55)), roof = 12.5f, base = 0L)
        val file = pmtiles(mapOf(PmTiles.tileId(zoom, 2, y) to tile), zoom, zoom, leaf = true,
            bounds = doubleArrayOf(-180.0, 0.0, -179.9, 0.022))
        val height = { _: Double, _: Double -> 50f }

        val groundOnly = requireNotNull(TerrainAnalysis.profile(origin, target, height = height))
        assertTrue(groundOnly.visible)
        assertTrue(groundOnly.distance > TerrainAnalysis.SIGHT_METERS)
        val areaBuildings = readTerrainBuildings(listOf(file), origin, null, height) {}
        assertEquals(groundOnly, TerrainAnalysis.profile(origin, target, areaBuildings, height))
        val profileBuildings = readTerrainBuildings(listOf(file), origin, target, height) {}
        assertEquals(groundOnly.copy(visible = false), TerrainAnalysis.profile(origin, target, profileBuildings, height))
    }

    @Test fun tileMathRoundTrips() {
        assertEquals(13975, TileMath.x(127.07, 14))
        assertEquals(6345, TileMath.y(37.55, 14))
        assertEquals(127.07, TileMath.lon(13975, (127.07 + 180) / 360 * 16384 - 13975, 14), 1e-9)
        val fy = 0.3
        assertEquals(6345, TileMath.y(TileMath.lat(6345, fy, 14), 14))
        assertEquals(0, TileMath.y(89.9, 3))
        assertEquals(7, TileMath.y(-89.9, 3))
    }

    // ---- 장소 검색 ----

    @Test fun blockDistanceNeverExceedsTheDistanceToAnyPlaceInside() {
        val z = 14
        val c = LatLong(37.55, 127.07)
        val cx = TileMath.x(c.longitude, z); val cy = TileMath.y(c.latitude, z)
        assertEquals(0.0, PoiSearch.blockDistance(c, intArrayOf(cx - 1, cy - 1, cx + 1, cy + 1), z), 0.0)
        for (b in listOf(intArrayOf(cx + 40, cy - 90, cx + 47, cy - 83), intArrayOf(cx - 300, cy + 10, cx - 293, cy + 17), intArrayOf(cx - 3, cy + 200, cx + 4, cy + 207))) {
            val bound = PoiSearch.blockDistance(c, b, z)
            assertTrue(bound > 10_000)
            var nearest = Double.MAX_VALUE
            for (i in 0..20) for (j in 0..20) {
                val lat = TileMath.lat(b[1], (b[3] - b[1] + 1) * i / 20.0, z)
                val lon = TileMath.lon(b[0], (b[2] - b[0] + 1) * j / 20.0, z)
                nearest = minOf(nearest, com.magicconch.survival.location.Geo.distance(c.latitude, c.longitude, lat, lon))
            }
            assertTrue("$bound <= $nearest", bound <= nearest)
            assertTrue(bound > nearest * 0.9)
        }
    }

    @Test fun blockDistanceFindsNearbyTilesAcrossTheAntimeridian() {
        val z = 14
        val y = TileMath.y(0.0, z)
        val block = intArrayOf(0, y, 3, y + 3)
        val distance = PoiSearch.blockDistance(LatLong(0.0, 179.99), block, z)
        assertEquals(1111.949, distance, 1.0)
        assertEquals(distance, PoiSearch.blockDistance(LatLong(0.0, 539.99), block, z), 1.0e-6)
    }

    @Test fun searchReadsPlacesFromInstalledMapFile() {
        val z = 14; val x = TileMath.x(127.0, z); val y = TileMath.y(37.5, z)
        val here = mvtLayer("poi", listOf(
            Triple(mapOf("class" to "fuel", "subclass" to "fuel", "name" to "Near", "name:ko" to "가까운 주유소"), 2048, 2048),
            // 옆 타일과 겹쳐 들어 있는 가장자리 밖의 점은 세지 않는다.
            Triple(mapOf("class" to "fuel", "subclass" to "fuel", "name" to "Buffer"), 4200, 100),
        )) + mvtLayer("mountain_peak", listOf(Triple(mapOf("class" to "peak", "name" to "남산", "ele" to 262L), 100, 100)))
        val next = mvtLayer("poi", listOf(Triple(mapOf("class" to "fuel", "subclass" to "fuel", "name" to "Next"), 2048, 2048)))
        val far = mvtLayer("poi", listOf(Triple(mapOf("class" to "fuel", "subclass" to "fuel", "name" to "Far"), 10, 10)))
        val f = pmtiles(mapOf(PmTiles.tileId(z, x, y) to here, PmTiles.tileId(z, x + 1, y) to next, PmTiles.tileId(z, x + 30, y - 20) to far), 0, 14, leaf = true)
        val c = LatLong(37.5, 127.0)
        val label = { i: LegendItem -> i.name }

        val near = PoiSearch.nearby(listOf(f), c, "ko", LegendItem.FUEL, null, enough = 2, labelOf = label)
        assertTrue(near.covered)
        assertEquals(1, near.rings)
        assertEquals(listOf("가까운 주유소", "Next"), near.hits.map { it.name })
        val hit = near.hits.first()
        assertEquals(TileMath.lat(y, 0.5, z), hit.lat, 1e-9)
        assertEquals(TileMath.lon(x, 0.5, z), hit.lon, 1e-9)
        assertTrue(hit.meters < 2500)

        assertEquals(listOf("남산"), PoiSearch.nearby(listOf(f), c, "ko", LegendItem.NATURE, null, labelOf = label).hits.map { it.name })
        assertEquals(listOf("남산"), PoiSearch.nearby(listOf(f), c, "ko", null, "남", labelOf = label).hits.map { it.name })

        val whole = PoiSearch.wholeMap(listOf(f), c, "ko", LegendItem.FUEL, null, label)
        assertEquals(-1, whole.rings)
        assertEquals(listOf("가까운 주유소", "Next", "Far"), whole.hits.map { it.name })
        assertEquals(emptyList<PoiHit>(), PoiSearch.wholeMap(listOf(f), c, "ko", LegendItem.FUEL, null, label, alive = { false }).hits)

        // 지도가 덮지 않는 자리.
        assertFalse(PoiSearch.nearby(listOf(f), LatLong(35.0, 129.0), "ko", LegendItem.FUEL, null, labelOf = label).covered)
    }

    // ---- 장소 검색이 기억해 두는 구역 ----

    private fun found(n: Int) = List(n) { PoiMatch(null, "p$it", 37.0, 127.0) }

    @Test fun blockCacheRemembersBlocksIncludingEmptyOnes() {
        val cache = PoiBlockCache<String>(maxBlocks = 4, maxMatches = 100)
        val s = Any()
        assertNull(cache.get("a", s))
        val three = found(3)
        cache.put("a", three, s)
        cache.put("b", emptyList(), s)
        assertSame(three, cache.get("a", s))
        // 아무것도 없던 구역도 "없다"로 기억한다. 아직 모르는 구역(null)과 다르다.
        assertEquals(emptyList<PoiMatch>(), cache.get("b", s))
        cache.clear()
        assertNull(cache.get("a", s))
        assertNull(cache.get("b", s))
    }

    @Test fun blockCacheDropsWhatOtherSearchesLeftOldestFirst() {
        val cache = PoiBlockCache<String>(maxBlocks = 3, maxMatches = 100)
        val first = Any()
        val second = Any()
        for (k in listOf("a", "b", "c")) cache.put(k, found(1), first)
        // 두 번째 검색이 b 를 다시 쓰고 새 구역 d 를 담는다. 가장 오래 안 쓴 a 가 나간다.
        assertNotNull(cache.get("b", second))
        cache.put("d", found(1), second)
        val probe = Any()
        assertNull(cache.get("a", probe))
        for (k in listOf("b", "c", "d")) assertNotNull(k, cache.get(k, probe))
    }

    @Test fun blockCacheKeepsTheNearestBlocksOfASearchLargerThanItself() {
        val cache = PoiBlockCache<Int>(maxBlocks = 3, maxMatches = 100)
        // 검색 한 번은 가까운 구역부터 차례로 본다. 기억해 둔 구역은 그대로 쓰고, 없던 구역은 읽어서 담는다.
        fun search(blocks: IntRange): List<Int> {
            val s = Any()
            val remembered = ArrayList<Int>()
            for (b in blocks) if (cache.get(b, s) != null) remembered += b else cache.put(b, found(1), s)
            return remembered
        }
        assertEquals(emptyList<Int>(), search(0..9))
        // 자리가 셋뿐이어도 가장 가까운 세 구역은 남는다. 먼 구역으로 가까운 구역을 밀어내면 다음 검색에서 하나도 맞지 않는다.
        assertEquals(listOf(0, 1, 2), search(0..9))
        assertEquals(listOf(0, 1, 2), search(0..9))
        // 지도를 멀리 옮기면 전 검색의 구역이 나가고 새 자리의 가까운 구역이 들어온다.
        assertEquals(emptyList<Int>(), search(5..14))
        assertEquals(listOf(5, 6, 7), search(5..14))
    }

    @Test fun blockCacheIsBoundedByTheNumberOfPlacesToo() {
        val cache = PoiBlockCache<String>(maxBlocks = 100, maxMatches = 10)
        val first = Any()
        cache.put("a", found(4), first)
        cache.put("b", found(4), first)
        // 같은 검색 안에서는 먼저 담은(가까운) 구역을 내보내지 않는다. 넘치는 새 구역을 담지 않는다.
        cache.put("c", found(4), first)
        assertNull(cache.get("c", first))
        // 다른 검색은 오래된 것을 내보내고 담는다.
        cache.put("d", found(4), Any())
        val probe = Any()
        assertNull(cache.get("a", probe))
        assertEquals(4, cache.get("b", probe)!!.size)
        assertEquals(4, cache.get("d", probe)!!.size)
    }

    @Test fun blockCacheDoesNotKeepABlockLargerThanItself() {
        val cache = PoiBlockCache<String>(maxBlocks = 100, maxMatches = 10)
        val s = Any()
        cache.put("a", found(3), s)
        // 통째로 넘치는 구역은 담지 않는다. 같은 구역의 옛 결과도 남기지 않는다.
        cache.put("a", found(11), Any())
        assertNull(cache.get("a", s))
        // 옛 결과가 차지하던 자리도 돌려받아, 꽉 채우는 구역이 들어간다.
        cache.put("b", found(10), s)
        assertEquals(10, cache.get("b", s)!!.size)
    }

    @Test fun blockCacheCountsAReplacedBlockOnce() {
        val cache = PoiBlockCache<String>(maxBlocks = 100, maxMatches = 10)
        val s = Any()
        cache.put("a", found(6), s)
        cache.put("a", found(3), s)
        // 앞의 여섯 곳을 그대로 세고 있었다면 일곱 곳이 든 구역은 들어가지 못한다.
        cache.put("b", found(7), s)
        assertEquals(3, cache.get("a", s)!!.size)
        assertEquals(7, cache.get("b", s)!!.size)
    }

    @Test fun blockCacheWithoutRoomKeepsNothing() {
        val cache = PoiBlockCache<String>(maxBlocks = 0, maxMatches = 10)
        val s = Any()
        cache.put("a", found(1), s)
        assertNull(cache.get("a", s))
    }

    private val label = { i: LegendItem -> i.name }
    private val here = LatLong(37.5, 127.0)

    /** [here] 가 든 구역에 주유소 둘("가까운 주유소"/"Near", "Next"), 먼 구역에 하나("Far")가 든 지도 파일. */
    private fun fuelMap(prefix: String = ""): File {
        val z = 14; val x = TileMath.x(here.longitude, z); val y = TileMath.y(here.latitude, z)
        val fuel = mapOf("class" to "fuel", "subclass" to "fuel")
        fun tile(names: Map<String, String>) = mvtLayer("poi", listOf(Triple(fuel + names, 2048, 2048)))
        return pmtiles(mapOf(
            PmTiles.tileId(z, x, y) to tile(mapOf("name" to "${prefix}Near", "name:ko" to "${prefix}가까운 주유소")),
            PmTiles.tileId(z, x + 1, y) to tile(mapOf("name" to "${prefix}Next")),
            PmTiles.tileId(z, x + 30, y - 20) to tile(mapOf("name" to "${prefix}Far")),
        ), 0, 14)
    }

    private fun fuelNames(f: File, lang: String = "ko") = PoiSearch.wholeMap(listOf(f), here, lang, LegendItem.FUEL, null, label).hits.map { it.name }

    /** 파일 내용을 바꾼다. 수정 시각을 [stamp] 로 맞춰, 크기가 같으면 검색이 같은 파일로 본다. */
    private fun rewrite(f: File, bytes: ByteArray, stamp: Long) {
        f.writeBytes(bytes)
        assertTrue(f.setLastModified(stamp))
        assertEquals(stamp, f.lastModified())
    }

    @Test fun wholeMapSearchGivesTheSameResultFromRememberedBlocks() {
        PoiSearch.trimCache()
        val f = fuelMap()
        val z = 14
        // "Far" 가 놓인 자리.
        val there = LatLong(TileMath.lat(TileMath.y(here.latitude, z) - 20, 0.5, z), TileMath.lon(TileMath.x(here.longitude, z) + 30, 0.5, z))
        fun search(c: LatLong) = PoiSearch.wholeMap(listOf(f), c, "ko", LegendItem.FUEL, null, label)

        val cold = search(here)
        assertEquals(listOf("가까운 주유소", "Next", "Far"), cold.hits.map { it.name })
        val warm = search(here)
        assertEquals(cold.hits, warm.hits)
        assertEquals(-1, warm.rings)
        assertTrue(warm.covered)

        // 지도를 옮기면 기억해 둔 같은 구역에서 거리와 순서만 새로 매긴다. 처음부터 읽은 것과 같아야 한다.
        val moved = search(there)
        assertEquals(listOf("Far", "Next", "가까운 주유소"), moved.hits.map { it.name })
        assertEquals(0.0, moved.hits.first().meters, 1.0)
        PoiSearch.trimCache()
        assertEquals(search(there).hits, moved.hits)
    }

    @Test fun wholeMapSearchPublishesNearbyHitsBeforeFinishing() {
        PoiSearch.trimCache()
        val z = 14
        val x = TileMath.x(here.longitude, z)
        val y = TileMath.y(here.latitude, z)
        val farTile = mvtLayer("poi", listOf(Triple(mapOf("class" to "fuel", "subclass" to "fuel", "name" to "Other map"), 2048, 2048)))
        val farMap = pmtiles(mapOf(PmTiles.tileId(z, x + 55, y - 20) to farTile), 0, z,
            bounds = doubleArrayOf(128.0, 37.0, 130.0, 38.0))
        val partials = ArrayList<PoiSearch.Result>()
        val final = PoiSearch.wholeMap(listOf(farMap, fuelMap()), here, "ko", LegendItem.FUEL, null, label, onPartial = { partials += it })
        assertFalse(partials.first().complete)
        assertEquals("가까운 주유소", partials.first().hits.first().name)
        assertTrue(final.complete)
        assertEquals(listOf("가까운 주유소", "Next", "Far", "Other map"), final.hits.map { it.name })
    }

    @Test fun destinationSearchPrefersTheNearestExactNameWithinRange() {
        val z = 14
        val x = TileMath.x(here.longitude, z)
        val y = TileMath.y(here.latitude, z)
        val center = LatLong(TileMath.lat(y, 0.5, z), TileMath.lon(x, 0.5, z))
        val shop = mvtLayer("poi", listOf(Triple(mapOf("name" to "서울역 앞 편의점"), 2048, 2048)))
        val station = mvtLayer("poi", listOf(Triple(mapOf("name" to "서울역"), 2048, 2048)))
        val tiles = mapOf(PmTiles.tileId(z, x, y) to shop, PmTiles.tileId(z, x + 4, y) to station)
        val bounds = doubleArrayOf(TileMath.lon(x, 0.0, z), TileMath.lat(y, 1.0, z), TileMath.lon(x + 4, 1.0, z), TileMath.lat(y, 0.0, z))
        val file = pmtiles(tiles, z, z, leaf = true, bounds = bounds)
        fun result(radius: Double) = PoiSearch.wholeMap(listOf(file), center, "ko", null, "서울역", label,
            limit = 1, exactNameWithinMeters = radius).hits.single().name
        assertEquals("서울역 앞 편의점", result(500.0))
        assertEquals("서울역", result(10_000.0))
    }

    @Test fun wholeMapSearchDoesNotReadRememberedBlocksAgain() {
        PoiSearch.trimCache()
        val f = fuelMap()
        val good = f.readBytes()
        val stamp = 1_700_000_000_000L
        rewrite(f, good, stamp)
        assertEquals(listOf("가까운 주유소", "Next", "Far"), fuelNames(f))

        // 타일 자료를 못 읽게 지운다(크기와 수정 시각은 그대로). 기억해 둔 구역은 파일을 다시 읽지 않으므로 결과가 그대로다.
        val broken = good.copyOf().also { it.fill(0, PmTiles.header(f)!!.tileOffset.toInt(), it.size) }
        rewrite(f, broken, stamp)
        assertEquals(listOf("가까운 주유소", "Next", "Far"), fuelNames(f))

        // 비우면 파일에서 다시 읽는데, 이제는 읽히지 않는다.
        PoiSearch.trimCache()
        assertEquals(emptyList<String>(), fuelNames(f))
        // 읽다가 오류가 난 구역은 "없다"로 기억하지 않는다. 파일이 멀쩡해지면 다시 나온다.
        rewrite(f, good, stamp)
        assertEquals(listOf("가까운 주유소", "Next", "Far"), fuelNames(f))
    }

    @Test fun rememberedBlocksAreKeptApartByLegendNameAndLanguage() {
        PoiSearch.trimCache()
        val f = fuelMap()
        fun names(lang: String, item: LegendItem?, q: String?) = PoiSearch.wholeMap(listOf(f), here, lang, item, q, label).hits.map { it.name }
        // 같은 구역을 조건을 바꿔 가며 두 번씩 찾는다. 두 번째는 기억해 둔 것에서 나온다.
        repeat(2) {
            assertEquals(listOf("가까운 주유소", "Next", "Far"), names("ko", LegendItem.FUEL, null))
            assertEquals(listOf("Near", "Next", "Far"), names("en", LegendItem.FUEL, null))
            assertEquals(listOf("가까운 주유소"), names("ko", null, "주유"))
            assertEquals(listOf("Next"), names("ko", null, " NEX "))
            assertEquals(emptyList<String>(), names("ko", null, "약국"))
            assertEquals(emptyList<String>(), names("ko", LegendItem.PHARMACY, null))
            // 범례로 찾을 때는 이름 검색어를 보지 않는다.
            assertEquals(listOf("가까운 주유소", "Next", "Far"), names("ko", LegendItem.FUEL, "약국"))
        }
    }

    @Test fun rememberedBlocksStillRespectDistanceLimitAndCancellation() {
        PoiSearch.trimCache()
        val f = fuelMap()
        assertEquals(3, fuelNames(f).size)
        fun search(limit: Int = 60, maxMeters: Double = Double.POSITIVE_INFINITY, alive: () -> Boolean = { true }) =
            PoiSearch.wholeMap(listOf(f), here, "ko", LegendItem.FUEL, null, label, limit, alive, maxMeters).hits.map { it.name }
        // 먼 구역을 기억하고 있어도 거리 한계 밖이면 내놓지 않는다.
        assertEquals(listOf("가까운 주유소", "Next"), search(maxMeters = 10_000.0))
        assertEquals(listOf("가까운 주유소"), search(limit = 1))
        assertEquals(emptyList<String>(), search(alive = { false }))
    }

    @Test fun replacedMapFileIsReadAgain() {
        PoiSearch.trimCache()
        val f = fuelMap()
        assertEquals(listOf("Near", "Next", "Far"), fuelNames(f, "en"))
        // 같은 자리에 새 지도 파일이 놓이면 기억해 둔 것을 쓰지 않는다.
        rewrite(f, fuelMap(prefix = "New ").readBytes(), f.lastModified() / 2000 * 2000 + 60_000)
        assertEquals(listOf("New Near", "New Next", "New Far"), fuelNames(f, "en"))
    }

    // ---- 고도 타일 ----

    @Test fun terrariumRoundTripsElevations() {
        for (m in listOf(-11000f, -0.5f, 0f, 0.25f, 1947.5f, 8848.75f)) assertEquals(m, Terrarium.meters(Terrarium.argb(m)), 1f / 256f)
        assertEquals(0xFF800000.toInt(), Terrarium.argb(0f)) // 0 m = 32768 = R 128, G 0, B 0
        assertEquals(0xFF, Terrarium.argb(100f) ushr 24)
    }

    /** 동쪽으로 갈수록 높아지는(경도 1도에 [n]−1 미터) 3초 고도 파일. */
    private fun hgt(dir: File, name: String, n: Int = 1201): File = File(dir, name).also { f ->
        val b = ByteBuffer.allocate(n * n * 2)
        for (row in 0 until n) for (col in 0 until n) b.putShort(col.toShort())
        f.writeBytes(b.array())
    }

    @Test fun hgtCellsAreNamedBySouthWestCornerAndInterpolate() {
        assertEquals(37 to 126, HgtCell.corner("N37E126.hgt"))
        assertEquals(-34 to -58, HgtCell.corner("S34W058.hgt"))
        assertNull(HgtCell.corner("N37E126.hgt.part"))
        assertNull(HgtCell.corner("tiles"))
        val dir = tmp.newFolder()
        HgtSet(listOf(hgt(dir, "N37E126.hgt"))).use { set ->
            assertEquals(0f, set.elevation(37.5, 126.0)!!, 1e-3f)
            assertEquals(600f, set.elevation(37.5, 126.5)!!, 1e-2f)
            assertEquals(600.5f, set.elevation(37.9, 126.0 + 600.5 / 1200)!!, 1e-2f)
            assertNull(set.elevation(37.5, 127.5))
            assertNull(set.elevation(36.5, 126.5))
        }
    }

    @Test fun gapsBesideElevationDataFadeToTheMeanWithoutACliff() {
        val n = 64
        // 왼쪽 절반만 고도가 있다(500 m 고원). 위쪽 8줄은 통째로 비어 있다.
        val e = FloatArray(n * n) { i -> if (i / n >= 8 && i % n < 32) 500f + (i / n) else Float.NaN }
        val before = e.copyOf()
        HillsTilesCache.fillGaps(e, n)
        assertTrue(e.none { it.isNaN() })
        for (i in e.indices) if (!before[i].isNaN()) assertEquals(before[i], e[i], 0f)
        val mean = before.filter { !it.isNaN() }.average().toFloat()
        // 이웃한 칸 사이에 벼랑이 없다(원래 자료의 기울기는 1 m/칸).
        for (y in 0 until n) for (x in 0 until n - 1) assertTrue("$x,$y", Math.abs(e[y * n + x + 1] - e[y * n + x]) < 3f)
        for (y in 0 until n - 1) for (x in 0 until n) assertTrue("$x,$y", Math.abs(e[(y + 1) * n + x] - e[y * n + x]) < 3f)
        // 멀리 떨어진 곳은 평균 고도에 가깝다.
        assertEquals(mean, e[0 * n + 63], 12f)
        // 값이 다 있거나 하나도 없으면 손대지 않는다.
        val full = FloatArray(16) { it.toFloat() }; HillsTilesCache.fillGaps(full, 4)
        assertEquals(5f, full[5], 0f)
        val none = FloatArray(16) { Float.NaN }; HillsTilesCache.fillGaps(none, 4)
        assertTrue(none.all { it.isNaN() })
    }

    @Test fun hillTilesCoverTheCellAndCarryItsElevations() {
        val (xs, ys) = HillsTilesCache.tilesOf(37, 126, 12)
        assertEquals(TileMath.x(126.0, 12), xs.first)
        assertEquals(TileMath.x(126.999, 12), xs.last)
        assertEquals(TileMath.y(37.999, 12), ys.first)
        assertEquals(TileMath.y(37.0, 12), ys.last)
        assertTrue(xs.count() in 11..13 && ys.count() in 13..16)

        val dir = tmp.newFolder()
        HgtSet(listOf(hgt(dir, "N37E126.hgt"))).use { set ->
            for (z in listOf(HillsTilesCache.MAX_ZOOM, HillsTilesCache.MIN_ZOOM)) {
                val x = TileMath.x(126.5, z); val y = TileMath.y(37.5, z)
                val px = requireNotNull(HillsTilesCache.render(set, z, x, y))
                assertEquals(256 * 256, px.size)
                // 가운데 줄의 한 점: 그 경도의 고도와 같아야 한다(작은 배율은 평균이라 조금 다르다).
                val col = 100
                val lon = TileMath.lon(x, (col + 0.5) / 256, z)
                if (lon in 126.0..127.0) assertEquals("z=$z", ((lon - 126.0) * 1200).toFloat(), Terrarium.meters(px[128 * 256 + col]), 2f)
                // 동쪽으로 갈수록 높아진다.
                val inside = (0 until 256).filter { TileMath.lon(x, (it + 0.5) / 256, z) in 126.01..126.99 }
                assertTrue(Terrarium.meters(px[128 * 256 + inside.last()]) > Terrarium.meters(px[128 * 256 + inside.first()]))
            }
            // 고도 파일이 걸치지 않는 타일은 만들지 않는다.
            assertNull(HillsTilesCache.render(set, 12, TileMath.x(130.5, 12), TileMath.y(37.5, 12)))
            assertNotNull(HillsTilesCache.render(set, 8, TileMath.x(126.5, 8), TileMath.y(37.5, 8)))
        }
        assertEquals("N37E126.hgt:2884802:" + File(dir, "N37E126.hgt").lastModified(), HillsTilesCache.signature(listOf(File(dir, "N37E126.hgt"))))
    }
}
