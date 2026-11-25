package com.magicconch.survival.map

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    private fun pmtiles(tiles: Map<Long, ByteArray>, minZoom: Int, maxZoom: Int, leaf: Boolean = false, type: Int = PmTiles.TYPE_MVT): File {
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
        h.putInt(102, (126.0 * 1e7).toInt()); h.putInt(106, (37.0 * 1e7).toInt())
        h.putInt(110, (128.0 * 1e7).toInt()); h.putInt(114, (38.0 * 1e7).toInt())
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
