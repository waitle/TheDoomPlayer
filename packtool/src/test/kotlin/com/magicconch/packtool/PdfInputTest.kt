package com.magicconch.packtool

import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** PDFBox 로 만든 작은 PDF 로 절 제목·머리말·쪽 번호·하이픈·스캔본 처리를 확인한다. */
class PdfInputTest {
    private val font = PDType1Font(Standard14Fonts.FontName.HELVETICA)

    /** 쪽 하나에 놓을 줄(글자 크기, 글). */
    private class PageSpec(val lines: List<Pair<Float, String>>)

    /** 쪽마다 맨 위에 머리말, 맨 아래에 `Page n of N` 꼬리말을 넣는다. 본문은 위에서부터 14pt 간격으로 쓴다. */
    private fun writePdf(file: File, pages: List<PageSpec>, title: String? = null, header: String? = "ACME Field Manual", outline: ((PDDocument) -> Unit)? = null) {
        PDDocument().use { doc ->
            pages.forEachIndexed { pi, spec ->
                val page = PDPage()
                doc.addPage(page)
                PDPageContentStream(doc, page).use { cs ->
                    fun line(size: Float, x: Float, y: Float, text: String) {
                        cs.beginText(); cs.setFont(font, size); cs.newLineAtOffset(x, y); cs.showText(text); cs.endText()
                    }
                    if (header != null) line(9f, 72f, 760f, header)
                    var y = 720f
                    for ((size, text) in spec.lines) {
                        if (size > 12f) y -= 10f
                        line(size, 72f, y, text)
                        y -= if (size > 12f) 24f else 14f
                    }
                    if (header != null) line(9f, 280f, 40f, "Page ${pi + 1} of ${pages.size}")
                }
            }
            if (title != null) doc.documentInformation.title = title
            outline?.invoke(doc)
            doc.save(file)
        }
    }

    private fun temp(): File = File.createTempFile("pdf-in", ".pdf").also { it.deleteOnExit() }

    private fun body(vararg s: String) = s.map { 11f to it }

    @Test
    fun fontSizeHeadingsEdgesAndHyphenation() {
        val f = temp()
        writePdf(
            f,
            listOf(
                PageSpec(listOf(18f to "Water") + body("Find a stream that runs fast and clear.", "Use chemical puri-", "fication tablets when boiling is not possible.")),
                PageSpec(listOf(14f to "Boiling") + body("Bring the water to a rolling boil for one minute.", "Let it cool before drinking it slowly.")),
                PageSpec(listOf(18f to "Shelter") + body("Pick high ground away from flood paths.", "The opening of the shelter should face away from")),
                PageSpec(body("the wind and the rain so the bed stays dry.", "Insulate the floor with dry leaves and branches.")),
            ),
            title = "Field Manual",
        )
        val r = PdfInput.read(f, "manual", "guides")
        assertTrue("$r", r is PdfInput.Ok)
        val a = (r as PdfInput.Ok).article
        assertEquals("Field Manual", a.title)
        assertEquals("guides", a.category)
        val headings = a.body.lines().filter { it.startsWith("## ") }
        assertEquals(listOf("## Water", "## Water > Boiling", "## Shelter"), headings)
        assertTrue(a.body, "chemical purification tablets" in a.body)
        // 쪽이 넘어가도 문장이 이어지면 한 문단이다.
        assertTrue(a.body, "face away from the wind and the rain" in a.body)
        assertFalse("repeated header removed\n${a.body}", "ACME" in a.body)
        assertFalse("page numbers removed\n${a.body}", Regex("Page \\d").containsMatchIn(a.body))
    }

    @Test
    fun bookmarksGiveHeadingsWhenFontSizesAreFlat() {
        val f = temp()
        writePdf(
            f,
            listOf(
                PageSpec(body("Fire", "Gather tinder, kindling and fuel before you strike.", "Keep the fire small and watch it.")),
                PageSpec(body("Signals", "Three of anything is a distress signal.", "Mirror", "Flash the mirror toward aircraft on the horizon.")),
            ),
            header = null,
        ) { doc ->
            val outline = PDDocumentOutline()
            doc.documentCatalog.documentOutline = outline
            fun item(title: String, page: Int) = PDOutlineItem().also { it.title = title; it.setDestination(doc.getPage(page)) }
            outline.addLast(item("Fire", 0))
            val signals = item("Signals", 1)
            signals.addLast(item("Mirror", 1))
            outline.addLast(signals)
        }
        val a = (PdfInput.read(f, "signals", "기타") as PdfInput.Ok).article
        assertEquals(f.nameWithoutExtension, a.title)
        assertEquals(listOf("## Fire", "## Signals", "## Signals > Mirror"), a.body.lines().filter { it.startsWith("## ") })
        assertTrue(a.body, a.body.substringAfter("## Signals > Mirror").contains("Flash the mirror"))
    }

    @Test
    fun pagesWithoutTextLayerAreSkipped() {
        val f = temp()
        PDDocument().use { doc ->
            repeat(3) { doc.addPage(PDPage()) }
            doc.save(f)
        }
        val r = PdfInput.read(f, "scan", "기타")
        assertTrue("$r", r is PdfInput.Skipped && "스캔본" in r.reason)
    }

    @Test
    fun pageNumberPatternDropsOnlyPlausiblePageNumbers() {
        for (s in listOf("12", "iv", "xii", "- iv -", "Page 3 of 10", "p. 7", "3 / 20", "ix", "- 5 -", "12쪽")) assertTrue(s, PdfInput.PAGE_NUMBER.matches(s))
        // 대문자·단어·로마 숫자가 아닌 글자 모음은 진짜 가장자리 줄이라 남는다.
        for (s in listOf("Civil", "MD", "IV", "mix", "dim", "mild", "did", "cdm", "Chapter", "")) assertFalse(s, PdfInput.PAGE_NUMBER.matches(s))
    }

    @Test
    fun edgeLineThatLooksLikeRomanLettersSurvives() {
        fun p(vararg t: String) = t.mapIndexed { i, s -> PdfInput.Line(s, 11f, 100f + i * 14f) }
        val pages = List(2) { p("Civil", "Body text here.", "MD", "iv") }
        val kept = PdfInput.dropEdges(pages).map { page -> page.map { it.text } }
        assertEquals(List(2) { listOf("Civil", "Body text here.", "MD") }, kept)
    }

    @Test
    fun brokenFileIsSkippedNotThrown() {
        val f = temp().also { it.writeText("not a pdf") }
        assertTrue(PdfInput.read(f, "bad", "기타") is PdfInput.Skipped)
    }
}
