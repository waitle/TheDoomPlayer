package com.magicconch.survival.kb.guide

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FieldGuideTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun newFile(name: String): File = tmp.newFile(name).also { it.delete() }

    @Test
    fun `종과 사진과 출처를 써서 다시 읽는다`() {
        val f = newFile("a.fieldguide")
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3)
        BundledSQLiteDriver().open(f.path).let { conn ->
            try {
                FieldGuideBuilder(conn, "iNaturalist", "2026-11-18", 500).use { b ->
                    b.addSpecies("mushroom/amanita-virosa", FieldGuideFormat.Cat.MUSHROOM, "독우산광대버섯", "Amanita virosa", FieldGuideFormat.Danger.DEADLY, "", "한 개로도 죽을 수 있다", 1)
                    b.addPhoto("mushroom/amanita-virosa", 0, jpeg, "CC BY 4.0", "(c) 누군가", "https://example.org/1")
                    b.addSpecies("mushroom/lentinula-edodes", FieldGuideFormat.Cat.MUSHROOM, "표고", "Lentinula edodes", FieldGuideFormat.Danger.EDIBLE, "", "", 2)
                    b.addSpecies("knot/bowline", FieldGuideFormat.Cat.KNOT, "보라인", "Bowline", "", "", "고리 만들기", 1)
                    assertEquals(3L to 1L, b.finish())
                }
            } finally {
                conn.close()
            }
        }
        FieldGuideStore(BundledSQLiteDriver().open(f.path)).use { s ->
            assertEquals(3L, s.info.species)
            assertEquals(1L, s.info.photos)
            assertEquals("2026-11-18", s.info.dataDate)
            assertEquals(500, s.info.maxPx)
            assertEquals(mapOf("mushroom" to 2, "knot" to 1), s.counts())
            val mush = s.species(FieldGuideFormat.Cat.MUSHROOM)
            assertEquals(listOf("독우산광대버섯", "표고"), mush.map { it.ko })
            assertEquals(listOf(1, 0), mush.map { it.photoCount })
            assertEquals(3, s.species().size)
            assertArrayEquals(jpeg, s.photo("mushroom/amanita-virosa", 0))
            assertNull(s.photo("mushroom/amanita-virosa", 1))
            assertEquals(listOf(GuidePhotoCredit(0, "CC BY 4.0", "(c) 누군가", "https://example.org/1")), s.credits("mushroom/amanita-virosa"))
            assertEquals(
                GuidePhotoCredit(0, "CC BY 4.0", "(c) 누군가", "https://example.org/1"),
                s.allCredits().first { it.speciesKey == "mushroom/amanita-virosa" }.credit,
            )
            assertEquals("", s.info.embedModel)
            assertNull(s.vectors())
        }
    }

    @Test
    fun `사진 검색 벡터를 써서 닮은 종을 찾는다`() {
        val f = newFile("v.fieldguide")
        val a = "mushroom/a"; val b = "mushroom/b"; val c = "mushroom/c"
        BundledSQLiteDriver().open(f.path).let { conn ->
            try {
                FieldGuideBuilder(conn, "test", "2026-11-19", 0).use { bld ->
                    listOf(a, b, c).forEachIndexed { i, k -> bld.addSpecies(k, FieldGuideFormat.Cat.MUSHROOM, k, k, FieldGuideFormat.Danger.UNKNOWN, "", "", i) }
                    bld.setEmbedding("m1", 3)
                    // 학명 문장: a 는 x 축, b 는 y 축, c 는 z 축. 사진은 a·b 만 있다.
                    bld.addVector(a, FieldGuideFormat.VecKind.TEXT, 0, floatArrayOf(1f, 0f, 0f))
                    bld.addVector(b, FieldGuideFormat.VecKind.TEXT, 0, floatArrayOf(0f, 1f, 0f))
                    bld.addVector(c, FieldGuideFormat.VecKind.TEXT, 0, floatArrayOf(0f, 0f, 1f))
                    bld.addVector(a, FieldGuideFormat.VecKind.PHOTO, 0, floatArrayOf(0.9f, 0.1f, 0f))
                    bld.addVector(b, FieldGuideFormat.VecKind.PHOTO, 0, floatArrayOf(0.1f, 0.9f, 0f))
                    bld.finish()
                }
            } finally {
                conn.close()
            }
        }
        FieldGuideStore(BundledSQLiteDriver().open(f.path)).use { s ->
            assertEquals("m1", s.info.embedModel)
            val v = s.vectors()!!
            assertEquals(5, v.rows.size)
            assertEquals(listOf(b, a, c), v.search(floatArrayOf(0.2f, 0.98f, 0f), top = 3).map { it.speciesKey })
            // 사진이 없는 c 도 학명 쪽으로 1위가 될 수 있다.
            assertEquals(c, v.search(floatArrayOf(0f, 0.1f, 0.99f), top = 1).single().speciesKey)
        }
    }

    @Test
    fun `형식 번호가 다르면 열지 않는다`() {
        val f = newFile("b.fieldguide")
        BundledSQLiteDriver().open(f.path).let { conn ->
            try {
                conn.prepare("CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT NOT NULL)").use { it.step() }
                conn.prepare("INSERT INTO meta VALUES('format','99')").use { it.step() }
            } finally {
                conn.close()
            }
        }
        val conn = BundledSQLiteDriver().open(f.path)
        assertThrows(FieldGuideFormatException::class.java) { FieldGuideStore(conn) }
        conn.close()
    }
}
