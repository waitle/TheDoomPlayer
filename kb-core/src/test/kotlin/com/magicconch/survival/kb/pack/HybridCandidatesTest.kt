package com.magicconch.survival.kb.pack

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.driver.bundled.SQLITE_OPEN_READONLY
import androidx.sqlite.driver.bundled.SQLITE_OPEN_URI
import com.magicconch.survival.kb.HybridRetriever
import com.magicconch.survival.kb.KnowledgeBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 자료 팩이 후보 자리를 나눠 가질 때도, 질문이 태그를 말한 내장 문서는 판단기 앞에 남아야 한다([HybridRetriever.candidates]). */
class HybridCandidatesTest {
    private val question = "고산에 올라왔는데 머리가 아프고 토할 것 같아"

    private val builtIn = KnowledgeBase.fromTexts(
        listOf(
            "@category 시험\n" +
                (1..8).joinToString("\n") { "@@ f$it | 채움 $it | 채움$it | 0\n- 머리가 아프고 토할 것 같아 올라왔는데 쉬어도 낫지 않는다." } + "\n" +
                (1..30).joinToString("\n") { "@@ o$it | 다른 글 $it | 다른$it | 0\n- 매듭을 묶는 법과 줄을 고르는 법을 적는다." } + "\n" +
                "@@ altitude | 고산병 | 고산병,고산 | 0\n- 높은 곳에 급하게 오르면 생긴다.",
        ),
    )

    private fun pack(file: File, docs: Int): PackLibrary {
        file.delete()
        val text = "@category 팩\n" + (1..docs).joinToString("\n") { "@@ p$it | 팩 글 $it | 팩$it | 0\n- 머리가 아프고 토할 것 같아 올라왔는데 약을 먹었다." }
        val conn = BundledSQLiteDriver().open(file.path)
        try {
            PackBuilder(conn, PackMeta("cand", "후보 시험")).use { b ->
                KnowledgeBase.parse(text).forEach { b.add(it, "test") }
                b.finish()
            }
        } finally {
            conn.close()
        }
        val store = PackStore(BundledSQLiteDriver().open(PackFormat.readOnlyUri(file.path), SQLITE_OPEN_READONLY or SQLITE_OPEN_URI), file.path, file.length())
        return PackLibrary().also { it.replace(listOf(store)) }
    }

    @Test fun aNamedBuiltInDocumentKeepsItsSeatWhenAPackSharesThePool() {
        val file = File.createTempFile("cand", ".kbpack")
        try {
            val lib = pack(file, 8)
            val r = HybridRetriever(builtIn, lib)
            r.retrieve(question, null, 3)
            val ids = r.candidates(7).map { it.chunk.article.id }
            assertEquals(ids.toString(), 7, ids.size)
            assertEquals("자리는 내장 가이드 넷, 팩 셋으로 나눈다: $ids", 3, ids.count { it.startsWith("pack:") })
            assertTrue("태그가 맞는 내장 문서가 남아 있다: $ids", "altitude" in ids)
            lib.close()
        } finally {
            file.delete()
        }
    }

    @Test fun theBuiltInGuideFillsTheSeatsAPackLeavesEmpty() {
        val file = File.createTempFile("cand", ".kbpack")
        try {
            val lib = pack(file, 1)
            val r = HybridRetriever(builtIn, lib)
            r.retrieve(question, null, 3)
            val ids = r.candidates(7).map { it.chunk.article.id }
            assertEquals(ids.toString(), 7, ids.size)
            assertEquals(ids.toString(), 1, ids.count { it.startsWith("pack:") })
            assertTrue(ids.toString(), "altitude" in ids)
            lib.close()
        } finally {
            file.delete()
        }
    }
}
