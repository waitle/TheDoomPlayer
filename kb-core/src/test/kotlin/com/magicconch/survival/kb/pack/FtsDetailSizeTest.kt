package com.magicconch.survival.kb.pack

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.magicconch.survival.kb.KnowledgeBase
import com.magicconch.survival.kb.Tokenizer
import org.junit.Test
import java.io.File

/** detail 모드별 FTS5 색인 크기. 팩 포맷을 정하는 근거를 남기기 위한 측정이라 단언은 없다. */
class FtsDetailSizeTest {
    @Test
    fun printIndexSizes() {
        val texts = File("../app/src/main/assets/kb").listFiles { f -> f.name.endsWith(".md") }!!.sortedBy { it.name }.map { it.readText() }
        val articles = texts.flatMap { KnowledgeBase.parse(it) }
        var rawTokens = 0L
        var rawBytes = 0L
        for (detail in listOf("full", "column", "none")) {
            val conn = BundledSQLiteDriver().open(":memory:")
            conn.execSQL("CREATE VIRTUAL TABLE fts USING fts5(title, heading, body, content='', detail=$detail, tokenize='ascii tokenchars ''^''')")
            conn.execSQL("BEGIN")
            val ins = conn.prepare("INSERT INTO fts(title, heading, body) VALUES(?,?,?)")
            rawTokens = 0; rawBytes = 0
            for (a in articles) for (c in KnowledgeBase.chunkify(a)) {
                val t = Tokenizer.tokenize(a.title + " " + a.tags.joinToString(" "))
                val h = Tokenizer.tokenize(c.heading)
                val b = Tokenizer.tokenize(c.text)
                rawTokens += t.size + h.size + b.size
                rawBytes += c.text.toByteArray().size
                ins.bindText(1, t.joinToString(" ")); ins.bindText(2, h.joinToString(" ")); ins.bindText(3, b.joinToString(" "))
                ins.step(); ins.reset()
            }
            ins.close()
            conn.execSQL("COMMIT")
            conn.execSQL("INSERT INTO fts(fts) VALUES('optimize')")
            var data = 0L; var docsize = 0L; var idx = 0L
            conn.prepare("SELECT coalesce(sum(length(block)),0) FROM fts_data").use { if (it.step()) data = it.getLong(0) }
            conn.prepare("SELECT coalesce(sum(length(sz)),0) FROM fts_docsize").use { if (it.step()) docsize = it.getLong(0) }
            conn.prepare("SELECT coalesce(sum(length(term)),0) FROM fts_idx").use { if (it.step()) idx = it.getLong(0) }
            println("detail=$detail fts_data=$data docsize=$docsize idx=$idx  (text bytes=$rawBytes tokens=$rawTokens)")
            conn.close()
        }
    }
}
