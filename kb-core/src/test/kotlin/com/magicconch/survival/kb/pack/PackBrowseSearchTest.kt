package com.magicconch.survival.kb.pack

import com.magicconch.survival.kb.Article
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PackBrowseSearchTest {
    private fun store(id: String, shard: Int, format: Int, vararg docs: Pair<Article, String?>): PackStore {
        val file = PackFixtures.temp("browse-$id-$shard")
        PackFixtures.build(file, docs.toList(), PackMeta(id, id, shard = shard, shardCount = if (id == "guide") 2 else 1), format, level = 1)
        return PackFixtures.open(file)
    }

    private fun document(key: String, title: String, body: String) = Article(key, title, "준비", emptyList(), true, body)

    @Test
    fun scopesBeforeLimitingAndPreservesOriginalFileAndSectionForBothFormats() {
        for (format in 1..2) {
            val library = PackLibrary()
            val phrase = "장비보온포와 충전기를 챙긴다."
            val body = "## 목차\n기본 점검.\n## 준비물\n" + "다른 내용. ".repeat(55) + phrase + "\n## 다시 점검\n$phrase"
            val first = store("guide", 1, format, document("x1", "전원 확인", "입구를 확인한다.") to "도서/energy.md")
            val second = store("guide", 2, format, document("file_key", "기상 확인", body) to "자료/배터리_100%\\안내.pdf")
            val other = store("other", 1, format, document("irrelevant", "보온포", phrase) to "다른/energy.md")
            try {
                library.replace(listOf(other, second, first))
                val hit = library.searchDocuments("guide", "보온포", 1).single()
                assertEquals("file_key", hit.doc.key)
                assertEquals("준비물", hit.heading)
                assertEquals(1, hit.sectionIndex)
                assertTrue(hit.preview.startsWith("…"))
                assertTrue(hit.preview.contains("보온포"))
                assertTrue(hit.preview.length <= 162)
                assertEquals("준비물", library.section(hit.doc.articleId, hit.sectionIndex!!)!!.heading)
                assertEquals(hit.doc, library.summary(hit.doc.articleId))
                assertTrue(hit.doc.emergency)
                assertEquals("자료/배터리_100%\\안내.pdf", hit.source)
                assertEquals(1, library.searchDocuments("guide", "보온포").size)
                assertEquals("x1", library.searchDocuments("guide", "ENERGY.MD").single().doc.key)
                for (literal in listOf("Le_Ke", "100%", "\\", "안내.PDF")) {
                    assertEquals("file_key", library.searchDocuments("guide", literal).single().doc.key)
                }
                assertTrue(library.searchDocuments("absent", "전원").isEmpty())
                assertTrue(library.searchDocuments("guide", "  ").isEmpty())
                assertTrue(library.searchDocuments("guide", "보온포", 0).isEmpty())
                assertTrue(library.searchDocuments("guide", "자료 '미등록' 안내").isEmpty())
            } finally {
                library.close()
            }
        }
    }

    @Test
    fun globalNameSearchPreservesDistinctPacksAndRanksNamesBeforeBody() {
        val library = PackLibrary()
        try {
            library.replace(listOf(
                store("a", 1, 1, document("one", "Backup handbook", "Text only") to "misc.txt"),
                store("z", 1, 2, document("two", "Backup", "Power cells") to "reference/handle.pdf",
                    document("three", "Unrelated", "Backup appears only inside this article") to "another.txt"),
            ))
            val first = library.searchDocumentNames("backup", 1).single()
            assertEquals("two", first.doc.key)
            assertNull(first.heading)
            assertNull(first.chunkId)
            assertEquals(listOf("two", "one"), library.searchDocumentNames("Backup").map { it.doc.key })
            assertEquals(listOf("two", "three"), library.searchDocuments("z", "Backup").map { it.doc.key })
            assertTrue(library.searchDocumentNames("cells").isEmpty())
            assertEquals("two", library.searchDocumentNames("handle.pd").single().doc.key)
        } finally {
            library.close()
        }
    }

    @Test
    fun withinDocumentStreamsLiteralMatchesAndPreviewsFromTheRequestedArticleOnly() {
        val library = PackLibrary()
        val content = "## One\n" + "early text ".repeat(25) + "100% battery\n## Two\n100% charger\n## Three\nreserve."
        try {
            library.replace(listOf(store("guide", 1, 1,
                document("a", "A", content) to null,
                document("b", "B", "## Other doc\n100% other") to null)))
            val id = "pack:guide:1:1"
            val hits = library.findInDocument(id, "%", 2)
            assertEquals(listOf("One", "Two"), hits.map { it.heading })
            assertTrue(hits.all { it.articleId == id && "%" in it.text })
            assertFalse(hits.first().text.startsWith("early"))
            assertEquals(1, library.findInDocument(id, "%", 1).size)
            assertEquals("One", library.findInDocument(id, "aTtEr").single().heading)
            assertTrue(library.findInDocument(id, "Other doc").isEmpty())
            assertTrue(library.findInDocument(id, "\n").isEmpty())
            assertTrue(library.findInDocument("invalid", "%").isEmpty())
        } finally {
            library.close()
        }
    }

    @Test
    fun longDocumentCannotCrowdOtherFilesOutOfTheSearchPage() {
        val library = PackLibrary()
        val repeated = (1..140).joinToString("\n") { "## Part $it\nKeep a water bottle." }
        try {
            library.replace(listOf(store("guide", 1, 2,
                document("first", "Field notes", repeated) to "field.md",
                document("second", "Packing list", "Keep a water bottle.") to "bag.md")))
            assertEquals(listOf("first", "second"), library.searchDocuments("guide", "water bottle", 2).map { it.doc.key })
            assertEquals(100, library.findInDocument("pack:guide:1:1", "water bottle", Int.MAX_VALUE).size)
            assertTrue(library.searchDocuments("guide", "  \n\t", Int.MAX_VALUE).isEmpty())
        } finally {
            library.close()
        }
    }

    @Test
    fun bodyMatchPointsAtTheLaterChunkOfOneSection() {
        val content = "## Supplies\nIntroduction.\n## Supplies (2)\nSecond part.\n## Supplies (3)\nStore the handlamp here."
        for (format in 1..2) {
            val library = PackLibrary()
            try {
                library.replace(listOf(store("guide", 1, format, document("kit", "Equipment", content) to "kit.md")))
                val hit = library.searchDocuments("guide", "handlamp").single()
                val section = library.section(hit.doc.articleId, hit.sectionIndex!!)!!
                assertEquals("Supplies", section.heading)
                assertEquals(3, section.chunks.size)
                assertEquals(section.chunks.last().chunkId, hit.chunkId)
                assertTrue(section.chunks.last().text.contains("handlamp"))
                assertEquals(library.findInDocument(hit.doc.articleId, "handlamp").single().chunkId, hit.chunkId)
            } finally {
                library.close()
            }
        }
    }
}
