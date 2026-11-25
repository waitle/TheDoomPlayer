package com.magicconch.survival.kb.drug

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DrugDocsTest {
    private val makers = listOf("가나제약", "다라약품", "마바바이오", "사아헬스", "자차팜")
    private val ingredients = listOf("아목시실린", "독시사이클린", "아세트아미노펜", "이부프로펜", "메트포르민", "암로디핀")

    /** 실제 허가 문서처럼 같은 주의 문구가 되풀이되고 품목마다 조금씩 다른 글. */
    private fun leaflet(i: Int): DrugLeaflet {
        val ing = ingredients[i % ingredients.size]
        return DrugLeaflet(
            efficacy = "$ing 에 감수성인 균에 의한 감염증 ${i % 7}형",
            usage = "성인 1회 ${250 + i % 4 * 250}mg, 1일 ${2 + i % 2}회 경구투여한다. 연령, 증상에 따라 적절히 증감한다.",
            precautions = "1. 경고\n이 약에 과민반응의 병력이 있는 환자에는 투여하지 말 것.\n\n2. 다음 환자에는 신중히 투여할 것.\n" +
                "신장애 환자, 고령자, 임부 또는 임신하고 있을 가능성이 있는 여성 (${makers[i % makers.size]} 품목 $i)",
            sideEffects = if (i % 3 == 0) null else "구역, 구토, 설사 등의 위장관계 이상반응이 나타날 수 있다. 빈도 ${i % 11}%",
            storage = "기밀용기, 실온(1~30℃) 보관",
            source = DrugLeaflet.PERMIT,
        )
    }

    private fun build(file: File, n: Int): Long {
        val conn = BundledSQLiteDriver().open(file.path)
        try {
            DrugDocBuilder(conn, "식약처 허가정보", "2026-11-12", dictBytes = 8 shl 10).use { b ->
                for (i in 0 until n) assertTrue(b.add("2000${"%05d".format(i)}", leaflet(i)))
                assertFalse("duplicate item keeps the first", b.add("200000000", leaflet(1)))
                assertFalse("empty leaflet is skipped", b.add("299999999", DrugLeaflet()))
                return b.finish()
            }
        } finally {
            conn.close()
        }
    }

    @Test
    fun roundTripsEveryLeafletThroughTheDictionary() {
        val file = File.createTempFile("docs", ".drugdoc").also { it.delete() }
        try {
            assertEquals(600L, build(file, 600))
            DrugDocStore(BundledSQLiteDriver().open(file.path)).use { store ->
                assertEquals(DrugDocInfo("2026-11-12", "식약처 허가정보", 600), store.info)
                for (i in listOf(0, 1, 2, 299, 599)) assertEquals(leaflet(i), store.leaflet("2000${"%05d".format(i)}"))
                assertNull(store.leaflet("299999999"))
                assertNull(store.leaflet("nope"))
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun rejectsOtherFormats() {
        val file = File.createTempFile("docs", ".drugdoc").also { it.delete() }
        try {
            BundledSQLiteDriver().open(file.path).use { c ->
                DrugDocFormat.SCHEMA.forEach { c.prepare(it).use { st -> st.step() } }
                c.prepare("INSERT INTO meta VALUES('format','99')").use { it.step() }
            }
            assertThrows(DrugFormatException::class.java) { DrugDocStore(BundledSQLiteDriver().open(file.path)) }
        } finally {
            file.delete()
        }
    }
}
