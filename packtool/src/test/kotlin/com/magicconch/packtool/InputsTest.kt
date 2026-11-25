package com.magicconch.packtool

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.driver.bundled.SQLITE_OPEN_READONLY
import androidx.sqlite.driver.bundled.SQLITE_OPEN_URI
import com.magicconch.survival.kb.pack.CategoryInfo
import com.magicconch.survival.kb.pack.PackBuilder
import com.magicconch.survival.kb.pack.PackFormat
import com.magicconch.survival.kb.pack.PackLibrary
import com.magicconch.survival.kb.pack.PackMeta
import com.magicconch.survival.kb.pack.PackStore
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** 섞인 입력 폴더(md·html·pdf·스캔 pdf)를 읽어 팩까지 만들고, 폴더 구조가 분류 경로가 되는지 본다. */
class InputsTest {
    private fun tree(): File {
        val root = Files.createTempDirectory("pack-in").toFile()
        fun put(rel: String, text: String) = File(root, rel).also { it.parentFile.mkdirs(); it.writeText(text) }
        put("응급/출혈/지혈.md", "# 지혈하기\n\n## 누르기\n깨끗한 천으로 상처를 세게 누른다.\n")
        put("응급/화상.html", "<html><head><title>화상 처치</title></head><body><nav>메뉴</nav><h2>식히기</h2><p>찬물에 십 분 식힌다.</p></body></html>")
        put("메모.txt", "물은 끓여 마신다.")
        put("응급/빈.html", "<html><body><nav>메뉴만 있다</nav></body></html>")
        val font = PDType1Font(Standard14Fonts.FontName.HELVETICA)
        PDDocument().use { doc ->
            val page = PDPage().also(doc::addPage)
            PDPageContentStream(doc, page).use { cs ->
                cs.beginText(); cs.setFont(font, 11f); cs.newLineAtOffset(72f, 700f)
                cs.showText("Signal mirrors flash sunlight toward rescuers."); cs.endText()
            }
            File(root, "생존/신호").mkdirs()
            doc.save(File(root, "생존/신호/mirror.pdf"))
        }
        PDDocument().use { doc -> repeat(2) { doc.addPage(PDPage()) }; doc.save(File(root, "생존/scan.pdf")) }
        return root
    }

    @Test
    fun collidingDocKeysGetDeterministicSuffixesAndBuildSucceeds() {
        val root = Files.createTempDirectory("pack-dup").toFile()
        try {
            fun put(rel: String, text: String) = File(root, rel).also { it.parentFile.mkdirs(); it.writeText(text) }
            put("a/b_c.md", "# 첫째\n\n내용 하나.")
            put("a_b/c.md", "# 둘째\n\n내용 둘.")
            put("guide.html", "<html><head><title>셋째</title></head><body><p>내용 셋.</p></body></html>")
            put("guide.md", "# 넷째\n\n내용 넷.")
            val docs = Inputs.articles(listOf(root), 1200).toList()
            val keys = docs.associate { it.second to it.first.id }
            assertEquals(
                mapOf("a/b_c.md" to "a_b_c", "a_b/c.md" to "a_b_c_2", "guide.html" to "guide", "guide.md" to "guide_2"),
                keys,
            )
            assertEquals(keys, Inputs.articles(listOf(root), 1200).toList().associate { it.second to it.first.id })
            val pack = File.createTempFile("pack-dup", ".kbpack").also { it.delete(); it.deleteOnExit() }
            val conn = BundledSQLiteDriver().open(pack.path)
            try {
                PackBuilder(conn, PackMeta("dup", "중복")).use { b ->
                    docs.forEach { (a, rel) -> b.add(a, rel) }
                    b.finish()
                }
            } finally {
                conn.close()
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun mixedFolderBecomesCategoryPathsAndSkipsAreReported() {
        val root = tree()
        try {
            val skipped = ArrayList<Pair<String, String>>()
            val docs = Inputs.articles(listOf(root), 1200) { f, why -> skipped += f.name to why }.toList()
            assertEquals(
                listOf("메모.txt", "생존/신호/mirror.pdf", "응급/출혈/지혈.md", "응급/화상.html"),
                docs.map { it.second },
            )
            val byRel = docs.associate { it.second to it.first }
            assertEquals("지혈하기", byRel.getValue("응급/출혈/지혈.md").title)
            assertEquals("화상 처치", byRel.getValue("응급/화상.html").title)
            assertEquals("신호", byRel.getValue("생존/신호/mirror.pdf").category)
            assertEquals("기타", byRel.getValue("메모.txt").category)
            assertEquals(listOf("scan.pdf", "빈.html"), skipped.map { it.first })
            assertTrue(skipped.toString(), "스캔본" in skipped[0].second)

            // 팩으로 만들면 출처 폴더가 분류 경로가 된다. 입력 폴더 바로 아래 파일은 폴더가 없어 문서 분류(`기타`)가 경로다.
            val pack = File.createTempFile("pack-in", ".kbpack").also { it.delete(); it.deleteOnExit() }
            val conn = BundledSQLiteDriver().open(pack.path)
            try {
                PackBuilder(conn, PackMeta("mixed", "섞인 자료")).use { b ->
                    docs.forEach { (a, rel) -> b.add(a, rel) }
                    b.finish()
                }
            } finally {
                conn.close()
            }
            val store = PackStore(
                BundledSQLiteDriver().open(PackFormat.readOnlyUri(pack.path), SQLITE_OPEN_READONLY or SQLITE_OPEN_URI), pack.path, pack.length(),
            )
            val lib = PackLibrary().also { it.replace(listOf(store)) }
            try {
                assertEquals(
                    listOf(CategoryInfo("기타", 1), CategoryInfo("생존/신호", 1), CategoryInfo("응급", 1), CategoryInfo("응급/출혈", 1)),
                    lib.categories("mixed"),
                )
                assertEquals(listOf("지혈하기"), lib.documents("mixed", "응급/출혈").docs.map { it.title })
                assertEquals(2L, lib.documents("mixed", "응급", recursive = true).total)
                assertTrue(lib.search("mirrors").any { it.chunk.article.title == "mirror" })
            } finally {
                lib.close()
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
