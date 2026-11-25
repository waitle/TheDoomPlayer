package com.magicconch.survival.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 지역 단위 고도 묶음(.hgt.zip) 설치·삭제와 서버 목록에 견준 새 버전 판단. */
class ElevationPackTest {
    @get:Rule val tmp = TemporaryFolder()

    private val small = HillsStore.HGT_3S.toInt()

    /** 이름 → 크기인 칸들을 담은 묶음. */
    private fun pack(store: HillsStore, region: String, cells: Map<String, Int>): File = store.pack(region).also { f ->
        ZipOutputStream(f.outputStream()).use { z ->
            for ((name, size) in cells) { z.putNextEntry(ZipEntry(name)); z.write(ByteArray(size)); z.closeEntry() }
        }
    }

    private fun names(store: HillsStore) = store.files().map { it.name }

    @Test fun packIsUnpackedIntoCellsAndRemembersItsRegion() {
        val store = HillsStore(tmp.newFolder())
        assertFalse(store.has("south-korea"))
        val zip = pack(store, "south-korea", mapOf("N37E126.hgt" to small, "N37E127.hgt" to small))
        assertEquals(2, store.install("south-korea", zip))
        assertEquals(listOf("N37E126.hgt", "N37E127.hgt"), names(store))
        assertEquals(2L * small, store.totalBytes())
        assertTrue(store.has("south-korea"))
        assertTrue(store.installedAt("south-korea") > 0)
        // 묶음과 풀다 만 파일은 남지 않는다.
        assertFalse(zip.exists())
        assertEquals(emptyList<String>(), store.dir.list()!!.filter { it.endsWith(".part") || it.endsWith(".zip") })
    }

    @Test fun brokenPackChangesNothing() {
        val store = HillsStore(tmp.newFolder())
        store.install("south-korea", pack(store, "south-korea", mapOf("N37E126.hgt" to small)))
        val bad = listOf(
            mapOf("N37E127.hgt" to small, "../evil.hgt" to small),   // 폴더 밖으로 나가는 이름
            mapOf("N37E127.hgt" to small, "notes.txt" to 10),        // 고도 칸이 아닌 파일
            mapOf("N37E127.hgt" to 1000),                            // 크기가 다른 칸
            emptyMap(),
        )
        for (cells in bad) {
            val zip = pack(store, "north-korea", cells)
            assertEquals(cells.keys.toString(), -1, store.install("north-korea", zip))
            assertFalse(zip.exists())
            assertFalse(store.has("north-korea"))
            assertEquals(listOf("N37E126.hgt"), names(store))
            assertEquals(listOf("N37E126.hgt", "south-korea.cells"), store.dir.list()!!.sorted())
        }
        assertFalse(File(store.dir.parentFile, "evil.hgt").exists())
        val garbage = store.pack("north-korea").also { it.writeBytes(ByteArray(64) { 7 }) }
        assertEquals(-1, store.install("north-korea", garbage))
    }

    @Test fun cellsReceivedFromAnotherDeviceBecomeTheRegionsElevation() {
        val store = HillsStore(tmp.newFolder())
        assertNull(store.cellFiles("south-korea"))
        store.install("north-korea", pack(store, "north-korea", mapOf("N38E127.hgt" to small)))
        fun part(name: String, size: Int = small) = File(store.dir, "$name.abc.xfer").also { it.writeBytes(ByteArray(size)) }

        // 새로 받은 칸 하나와, 이웃 지역이 이미 가진 칸 하나로 이룬 지역.
        assertTrue(store.adopt("south-korea", listOf("N37E126.hgt", "N38E127.hgt"), mapOf("N37E126.hgt" to part("N37E126.hgt")), 1_700_000_000_000L))
        assertEquals(listOf("N37E126.hgt", "N38E127.hgt"), names(store))
        assertEquals(listOf("N37E126.hgt", "N38E127.hgt"), store.cellFiles("south-korea")!!.map { it.name })
        assertEquals(1_700_000_000_000L, store.installedAt("south-korea"))
        assertEquals(emptyList<String>(), store.dir.list()!!.filter { it.endsWith(".xfer") })
        store.remove("north-korea")
        assertEquals(listOf("N37E126.hgt", "N38E127.hgt"), names(store))

        // 빠진 칸, 깨진 칸, 칸이 아닌 이름, 목록에 없는 파일이 있으면 아무것도 바꾸지 않고 받은 파일은 지운다.
        val bad = listOf<() -> Pair<List<String>, Map<String, File>>>(
            { listOf("N40E127.hgt", "N41E127.hgt") to mapOf("N40E127.hgt" to part("N40E127.hgt")) },
            { listOf("N40E127.hgt") to mapOf("N40E127.hgt" to part("N40E127.hgt", 1000)) },
            { listOf("../evil.hgt") to mapOf("../evil.hgt" to part("evil.hgt")) },
            { listOf("N40E127.hgt") to mapOf("N40E127.hgt" to part("N40E127.hgt"), "N41E127.hgt" to part("N41E127.hgt")) },
            { emptyList<String>() to emptyMap() },
        )
        for (case in bad) {
            val (all, parts) = case()
            assertFalse(all.toString(), store.adopt("japan", all, parts, 1L))
            assertFalse(store.has("japan"))
            assertEquals(listOf("N37E126.hgt", "N38E127.hgt"), names(store))
            assertEquals(emptyList<String>(), store.dir.list()!!.filter { it.endsWith(".xfer") })
        }
        assertFalse(File(store.dir.parentFile, "evil.hgt").exists())
    }

    @Test fun signatureChangesWhenACellIsRewrittenWithTheSameSize() {
        val store = HillsStore(tmp.newFolder())
        store.install("kosovo", pack(store, "kosovo", mapOf("N42E020.hgt" to small)))
        val first = HillsTilesCache.signature(store.files())
        assertEquals(first, HillsTilesCache.signature(store.files()))
        store.install("kosovo", pack(store, "kosovo", mapOf("N42E020.hgt" to small)))
        store.files().single().setLastModified(store.files().single().lastModified() + 5_000)
        assertFalse(first == HillsTilesCache.signature(store.files()))
        assertEquals(setOf(42 to 20), HillsTilesCache.changed(first, HillsTilesCache.signature(store.files())))
    }

    @Test fun packWithARepeatedCellIsRefusedAndKeepsTheNeighboursCell() {
        val store = HillsStore(tmp.newFolder())
        store.install("south-korea", pack(store, "south-korea", mapOf("N38E127.hgt" to small)))
        // 같은 이름이 두 번 든 묶음(ZipOutputStream 은 막으므로 바이트를 이어 붙여 만든다).
        val one = java.io.ByteArrayOutputStream().also { o ->
            ZipOutputStream(o).use { z -> z.putNextEntry(ZipEntry("N38E127.hgt")); z.write(ByteArray(small)); z.closeEntry() }
        }.toByteArray()
        val cd = one.indexOfSeq(byteArrayOf(0x50, 0x4b, 0x01, 0x02)); val end = one.indexOfSeq(byteArrayOf(0x50, 0x4b, 0x05, 0x06))
        val local = one.copyOfRange(0, cd); val central = one.copyOfRange(cd, end)
        val second = central.copyOf().also { java.nio.ByteBuffer.wrap(it).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(42, local.size) }
        val eocd = java.nio.ByteBuffer.allocate(22).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .putInt(0x06054b50).putShort(0).putShort(0).putShort(2).putShort(2).putInt(central.size * 2).putInt(local.size * 2).putShort(0).array()
        val zip = store.pack("north-korea").also { it.writeBytes(local + local + central + second + eocd) }
        assertEquals(-1, store.install("north-korea", zip))
        assertEquals(listOf("N38E127.hgt"), names(store))
        assertFalse(store.has("north-korea"))
    }

    private fun ByteArray.indexOfSeq(p: ByteArray): Int {
        outer@ for (i in 0..size - p.size) { for (j in p.indices) if (this[i + j] != p[j]) continue@outer; return i }
        return -1
    }

    @Test fun removingARegionKeepsCellsSharedWithANeighbour() {
        val store = HillsStore(tmp.newFolder())
        store.install("south-korea", pack(store, "south-korea", mapOf("N37E126.hgt" to small, "N38E127.hgt" to small)))
        store.install("north-korea", pack(store, "north-korea", mapOf("N38E127.hgt" to small, "N39E127.hgt" to small)))
        assertEquals(listOf("N37E126.hgt", "N38E127.hgt", "N39E127.hgt"), names(store))
        store.remove("south-korea")
        assertFalse(store.has("south-korea"))
        assertEquals(listOf("N38E127.hgt", "N39E127.hgt"), names(store))
        store.remove("north-korea")
        assertEquals(emptyList<String>(), names(store))
    }

    @Test fun newerPackDropsCellsItNoLongerHasAndClearRemovesEverything() {
        val store = HillsStore(tmp.newFolder())
        store.install("kosovo", pack(store, "kosovo", mapOf("N42E020.hgt" to small, "N42E021.hgt" to small)))
        store.install("kosovo", pack(store, "kosovo", mapOf("N42E020.hgt" to small, "N43E020.hgt" to small)))
        assertEquals(listOf("N42E020.hgt", "N43E020.hgt"), names(store))
        store.clear()
        assertEquals(emptyList<String>(), names(store))
        assertFalse(store.has("kosovo"))
    }

    @Test fun onlyAddedAndRemovedCellsAreRedrawn() {
        val a = "N37E126.hgt:2884802:100"; val b = "N37E127.hgt:2884802:100"; val c = "N38E127.hgt:2884802:100"
        assertEquals(setOf(37 to 126, 37 to 127), HillsTilesCache.changed(null, "$a\n$b"))
        assertEquals(setOf(38 to 127), HillsTilesCache.changed("$a\n$b", "$a\n$b\n$c"))
        assertEquals(setOf(37 to 126), HillsTilesCache.changed("$a\n$b", b))
        // 같은 칸이 다른 해상도로 바뀌면 그 칸만 다시 그린다.
        assertEquals(setOf(37 to 126), HillsTilesCache.changed("$a\n$b", "N37E126.hgt:25934402:100\n$b"))
        // 크기가 같아도 새 묶음으로 다시 쓴 칸은 다시 그린다.
        assertEquals(setOf(37 to 127), HillsTilesCache.changed("$a\n$b", "$a\nN37E127.hgt:2884802:200"))
        assertEquals(emptySet<Pair<Int, Int>>(), HillsTilesCache.changed("$a\n$b", "$a\n$b"))
    }

    @Test fun regionPointsAtItsMapAndElevationPackOnTheServer() {
        val kr = MapManager.catalog.first { it.id == "kr" }
        assertEquals("https://doomplayer.devset.uk/maps/v6/asia/south-korea.pmtiles", kr.url)
        assertEquals("https://doomplayer.devset.uk/dem/v1/asia/south-korea.hgt.zip", kr.demUrl)
        assertEquals("south-korea", kr.stem)
        // 고도 묶음 이름이 겹치면 다른 지역의 고도를 덮어쓴다.
        assertEquals(MapManager.catalog.size, MapManager.catalog.map { it.stem }.toSet().size)
    }

    private val listing = """
        {"maps":[
          {"path":"asia/south-korea.pmtiles","url":"/maps/v6/asia/south-korea.pmtiles","country":"South Korea","group":"primary",
           "installed":true,"size":378201750,"mtime":"2026-11-01T02:03:04Z","installed_at":"2026-11-03T05:00:00.123456789Z","sha256":"ab",
           "dem":{"path":"asia/south-korea.hgt.zip","url":"/dem/v1/asia/south-korea.hgt.zip","installed":true,"size":40000000,"mtime":"2026-11-02T00:00:00Z"}},
          {"path":"europe/kosovo.pmtiles","installed":true,"size":35955458,"mtime":"2026-11-01T02:03:04Z"},
          {"path":"asia/japan.pmtiles","installed":false,"size":0,
           "dem":{"path":"asia/japan.hgt.zip","installed":false,"size":0}}
        ],"attribution":"© OpenStreetMap contributors"}
    """.trimIndent()

    @Test fun serverListingIsReadPerRegion() {
        val rows = MapCatalogApi.parse(listing)
        assertEquals(setOf("asia/south-korea.pmtiles", "europe/kosovo.pmtiles", "asia/japan.pmtiles"), rows.keys)
        val kr = rows.getValue("asia/south-korea.pmtiles")
        assertTrue(kr.map.installed)
        assertEquals(378201750L, kr.map.size)
        // 서버에 올라온 때(installed_at)를 쓰고, 없으면 만들어진 때(mtime)를 쓴다.
        assertEquals(java.time.Instant.parse("2026-11-03T05:00:00.123Z").toEpochMilli(), kr.map.at)
        assertEquals(java.time.Instant.parse("2026-11-02T00:00:00Z").toEpochMilli(), kr.dem!!.at)
        assertEquals(40000000L, kr.dem!!.size)
        assertNull(rows.getValue("europe/kosovo.pmtiles").dem)
        assertFalse(rows.getValue("asia/japan.pmtiles").map.installed)
    }

    @Test fun mapAndElevationAreRefreshedOnlyWhenTheServerCopyIsNewer() {
        val rows = MapCatalogApi.parse(listing)
        val kr = rows.getValue("asia/south-korea.pmtiles")
        val mapTime = kr.map.at; val demTime = kr.dem!!.at
        val day = 86_400_000L

        // 둘 다 서버 것보다 나중에 받았다.
        var u = MapCatalogApi.compare(kr, mapTime + day, demTime + day, wantDem = true)
        assertFalse(u.available); assertFalse(u.map); assertFalse(u.dem); assertEquals(0L, u.remoteSize)
        // 지도만 서버 것이 새롭다.
        u = MapCatalogApi.compare(kr, mapTime - day, demTime + day, wantDem = true)
        assertTrue(u.available); assertTrue(u.map); assertFalse(u.dem); assertEquals(378201750L, u.remoteSize)
        // 고도만 서버 것이 새롭다: 고도만 받는다.
        u = MapCatalogApi.compare(kr, mapTime + day, demTime - day, wantDem = false)
        assertTrue(u.available); assertFalse(u.map); assertTrue(u.dem); assertEquals(40000000L, u.remoteSize)
        // 고도를 아직 받지 않았다: 음영기복을 켠 경우에만 새로 받는다.
        assertTrue(MapCatalogApi.compare(kr, mapTime + day, null, wantDem = true).dem)
        assertFalse(MapCatalogApi.compare(kr, mapTime + day, null, wantDem = false).available)
        // 같은 때 받은 것은(시계 오차 1분 안) 새 버전으로 보지 않는다.
        assertFalse(MapCatalogApi.compare(kr, mapTime - 30_000, demTime - 30_000, wantDem = true).available)

        // 서버에 고도가 없거나 아직 올라오지 않은 지역은 받으라고 하지 않는다.
        assertFalse(MapCatalogApi.compare(rows.getValue("europe/kosovo.pmtiles"), mapTime + day, null, wantDem = true).available)
        assertFalse(MapCatalogApi.compare(rows.getValue("asia/japan.pmtiles"), 0L, null, wantDem = true).available)
    }
}
