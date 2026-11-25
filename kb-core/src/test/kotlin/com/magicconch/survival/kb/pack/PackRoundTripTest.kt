package com.magicconch.survival.kb.pack

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.driver.bundled.SQLITE_OPEN_READONLY
import androidx.sqlite.driver.bundled.SQLITE_OPEN_URI
import androidx.sqlite.execSQL
import com.magicconch.survival.kb.HybridRetriever
import com.magicconch.survival.kb.KnowledgeBase
import com.magicconch.survival.kb.Triage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 내장 가이드 md 를 팩으로 만들어 다시 검색하면 내장 BM25 와 같은 문서·같은 점수가 나와야 한다. */
class PackRoundTripTest {
    private val texts = File("../app/src/main/assets/kb").listFiles { f -> f.name.endsWith(".md") }!!
        .sortedBy { it.name }.map { it.readText() }
    private val kb = KnowledgeBase.fromTexts(texts)

    private fun build(file: File, meta: PackMeta = PackMeta("sample", "내장 가이드 샘플")): PackBuilder.Stats {
        file.delete()
        val conn = BundledSQLiteDriver().open(file.path)
        try {
            PackBuilder(conn, meta).use { b ->
                texts.flatMap { KnowledgeBase.parse(it) }.forEach { b.add(it, "assets") }
                return b.finish()
            }
        } finally {
            conn.close()
        }
    }

    private fun open(file: File): PackStore {
        val conn = BundledSQLiteDriver().open(PackFormat.readOnlyUri(file.path), SQLITE_OPEN_READONLY or SQLITE_OPEN_URI)
        return PackStore(conn, file.path, file.length())
    }

    @Test
    fun packSearchMatchesBuiltInRanking() {
        val file = File.createTempFile("sample", ".kbpack")
        try {
            val stats = build(file)
            assertEquals(kb.articles.size.toLong(), stats.docs)
            assertTrue("clusters", stats.clusters >= 1)
            println("pack: ${file.length()} bytes, raw ${stats.rawBytes}, chunks ${stats.chunks}, clusters ${stats.clusters}, stop ${stats.stopTerms}")

            val store = open(file)
            val lib = PackLibrary().also { it.replace(listOf(store)) }
            assertEquals("sample", store.info.id)
            assertEquals(stats.chunks, store.info.chunkCount)

            val queries = listOf("숨을 안 쉬어요", "뱀에 물렸어요", "물을 어떻게 정수해", "길을 잃었어요", "저체온증 증상이 뭐야", "지진 났을 때 어떻게 해", "화상 입었어요")
            for (q in queries) {
                val expected = kb.retrieve(q)
                val got = lib.retrieve(q, 3)
                assertTrue(q, expected.isNotEmpty())
                assertTrue(q, got.isNotEmpty())
                val e = expected.first()
                val g = got.first()
                assertEquals(q, e.chunk.article.title, g.chunk.article.title)
                assertEquals(q, e.chunk.heading, g.chunk.heading)
                assertEquals(q, e.chunk.text, g.chunk.text)
                assertEquals(q, e.score, g.score, 1e-9)
            }
            // 일상 대화: 내장 관문과 같은 판정이어야 한다(내장이 비우면 팩도 비운다).
            for (q in listOf("오늘 기분이 좋아", "안녕", "뭐 하고 있어?", "고마워", "심심해", "밥 먹었어?", "1 더하기 1은?", "파이썬이 뭐야")) {
                assertEquals(q, kb.retrieve(q).isEmpty(), lib.retrieve(q, 3).isEmpty())
            }

            // 문서 복원: 본문에 절 제목이 다시 들어간다.
            val id = lib.retrieve("뱀에 물렸어요", 1).first().chunk.article.id
            val article = lib.article(id)
            assertNotNull(article)
            assertTrue(article!!.body.contains("## "))
            assertEquals(kb.retrieve("뱀에 물렸어요").first().chunk.article.title, article.title)
            lib.close()
        } finally {
            file.delete()
        }
    }

    @Test
    fun hybridRetrieverMixesBuiltInAndPack() {
        val file = File.createTempFile("sample", ".kbpack")
        try {
            build(file)
            val lib = PackLibrary().also { it.replace(listOf(open(file))) }
            val r = HybridRetriever(kb, lib)
            val hits = r.retrieve("뱀에 물렸어요", null, 4)
            assertEquals(4, hits.size)
            assertTrue(hits.any { !it.chunk.article.id.startsWith("pack:") })
            assertTrue(hits.any { it.chunk.article.id.startsWith("pack:") })
            // 응급 카드가 뜬 턴: 카드 문서가 맨 앞에 온다.
            val alert = Triage.detect("숨을 안 쉬어요")!!
            val h2 = r.retrieve("숨을 안 쉬어요", alert, 3)
            assertEquals("cpr", h2.first().chunk.article.id)
            // 이어지는 질문도 팩까지 간다.
            r.reset()
            r.retrieve("뱀에 물렸어요", null, 3)
            val follow = r.retrieve("그럼 얼음 대도 돼?", null, 3)
            assertTrue(follow.isNotEmpty())
            lib.close()
        } finally {
            file.delete()
        }
    }

    /** contentless 표에서 bm25() 는 detail=full 에서만 값을 낸다. column/none 은 모두 0 이라 후보를 고를 수 없다(포맷이 full 인 이유). */
    @Test
    fun bm25NeedsFullDetailOnContentlessTable() {
        for (detail in listOf("full", "column")) {
            val conn = BundledSQLiteDriver().open(":memory:")
            conn.execSQL("CREATE VIRTUAL TABLE t USING fts5(a, b, content='', detail=$detail, tokenize='ascii tokenchars ''^''')")
            conn.execSQL("INSERT INTO t(rowid, a, b) VALUES(1, '^불 불이', '화재 화재 화재 대피 연기 소화')")
            conn.execSQL("INSERT INTO t(rowid, a, b) VALUES(2, '^물 정수', '화재 정수')")
            conn.execSQL("INSERT INTO t(rowid, a, b) VALUES(3, '화재 대피', '^불 끄기')")
            conn.execSQL("INSERT INTO t(rowid, a, b) VALUES(4, '^기타', '그냥 글')")
            val order = ArrayList<Pair<Long, Double>>()
            conn.prepare("SELECT rowid, bm25(t, 3.0, 1.0) FROM t WHERE t MATCH '\"화재\"' ORDER BY bm25(t, 3.0, 1.0)").use { st ->
                while (st.step()) order += st.getLong(0) to st.getDouble(1)
            }
            println("detail=$detail bm25: $order")
            assertEquals(3, order.size)
            if (detail == "full") {
                assertTrue("scores negative", order.all { it.second < 0 })
                assertEquals("title column weighted", 3L, order.first().first)
            } else {
                assertTrue("no positions, no score", order.all { it.second == 0.0 })
            }
            conn.close()
        }
    }
}
