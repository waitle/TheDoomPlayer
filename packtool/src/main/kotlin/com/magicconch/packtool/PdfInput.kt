package com.magicconch.packtool

import com.magicconch.survival.kb.Article
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.pdfbox.text.TextPosition
import java.io.File
import kotlin.math.abs

/**
 * PDF 를 문서 하나로 읽는다(Apache PDFBox).
 * - 제목: 문서 정보의 Title → 맨 앞 최상위 제목 → 파일 이름.
 * - 절 제목: 책갈피(outline)가 있으면 책갈피를 쓰고, 없으면 글자 크기로 가린다(본문보다 15% 이상 큰 짧은 줄).
 * - 여러 쪽의 위·아래 가장자리에 되풀이되는 머리말·꼬리말과 쪽 번호를 뺀다.
 * - 줄 끝 하이픈으로 끊긴 낱말을 다시 잇고, 줄 간격이 크게 벌어진 곳에서 문단을 나눈다.
 * 글자 층이 없는 PDF(스캔본)는 [Result.Skipped] 로 알린다. 빈 문서를 만들지 않는다.
 */
object PdfInput {
    sealed interface Result
    data class Ok(val article: Article) : Result
    data class Skipped(val reason: String) : Result

    /** 쪽당 평균 글자 수가 이보다 적으면 글자 층이 없다고 본다. */
    private const val MIN_CHARS_PER_PAGE = 10
    /** 가장자리 줄로 보는 위·아래 줄 수. */
    private const val EDGE_LINES = 2
    private const val HEADING_RATIO = 1.15f
    private const val MAX_HEADING_CHARS = 120

    internal data class Line(val text: String, val size: Float, val y: Float)

    fun read(file: File, id: String, category: String): Result {
        val doc = try {
            Loader.loadPDF(file)
        } catch (e: org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException) {
            return Skipped("암호가 걸린 PDF")
        } catch (e: java.io.IOException) {
            return Skipped("PDF 를 열 수 없음: ${e.message}")
        } catch (e: RuntimeException) {
            // 깨진 PDF 가 PDFBox 안에서 런타임 예외로 터져도 그 파일만 건너뛰고 빌드는 이어 간다.
            return Skipped("PDF 를 열 수 없음: ${e.javaClass.simpleName} ${e.message}")
        }
        return try {
            doc.use { read(it, id, category, file.nameWithoutExtension) }
        } catch (e: RuntimeException) {
            Skipped("PDF 를 읽다 실패: ${e.javaClass.simpleName} ${e.message}")
        }
    }

    internal fun read(doc: PDDocument, id: String, category: String, fallbackTitle: String): Result {
        val pageCount = doc.numberOfPages
        if (pageCount == 0) return Skipped("쪽이 없는 PDF")
        val pages = LineCollector().collect(doc)
        val chars = pages.sumOf { p -> p.sumOf { l -> l.text.count { it.isLetterOrDigit() } } }
        if (chars < MIN_CHARS_PER_PAGE * pageCount) {
            return Skipped("글자 층이 없음(스캔본으로 보임): 글자 ${chars}자 / ${pageCount}쪽. OCR 을 먼저 돌려 글자 층을 넣는다")
        }
        val cleaned = dropEdges(pages)
        val bookmarks = bookmarks(doc)
        val blocks = if (bookmarks.isNotEmpty()) blocksWithBookmarks(cleaned, bookmarks) else blocksByFontSize(cleaned)
        val title = doc.documentInformation?.title?.trim()?.removePrefix("Microsoft Word - ")?.takeIf { it.isNotBlank() }
        val article = Structured.article(id, title, fallbackTitle, category, blocks)
            ?: return Skipped("머리말·쪽 번호를 빼고 나니 본문이 없음")
        return Ok(article)
    }

    /** 쪽마다 줄(글, 가장 큰 글자 크기, 기준선 y)을 모은다. */
    private class LineCollector : PDFTextStripper() {
        private val pages = ArrayList<MutableList<Line>>()
        private var cur: MutableList<Line>? = null
        private val sb = StringBuilder()
        private var size = 0f
        private var y = 0f

        init {
            sortByPosition = true
        }

        fun collect(doc: PDDocument): List<List<Line>> {
            getText(doc)
            return pages
        }

        override fun startPage(page: PDPage?) {
            super.startPage(page)
            cur = ArrayList<Line>().also { pages += it }
        }

        override fun endPage(page: PDPage?) {
            endLine()
            super.endPage(page)
        }

        override fun writeString(text: String, textPositions: MutableList<TextPosition>) {
            sb.append(text)
            for (p in textPositions) {
                if (p.fontSizeInPt > size) size = p.fontSizeInPt
                y = p.yDirAdj
            }
        }

        override fun writeWordSeparator() {
            sb.append(' ')
        }

        override fun writeLineSeparator() {
            endLine()
        }

        private fun endLine() {
            val t = sb.toString().replace(Regex("\\s+"), " ").trim()
            if (t.isNotEmpty()) cur?.add(Line(t, size, y))
            sb.clear()
            size = 0f
        }
    }

    // 로마 숫자 쪽 번호는 소문자 i..xxxix 만 본다. 대소문자를 안 가리고 낱글자 집합으로 받으면 "Civil"·"MD"·"mix" 같은 진짜 가장자리 줄이 지워진다.
    internal val PAGE_NUMBER = Regex(
        "^(?i:page|p\\.|쪽)?\\s*[-–—]?\\s*(\\d{1,4}|(?=[ivx])x{0,3}(?:ix|iv|v?i{0,3}))\\s*[-–—]?\\s*((?i:/|of|중)\\s*\\d{1,4})?\\s*(쪽|페이지)?$",
    )

    private fun edgeKey(s: String): String = s.lowercase().replace(Regex("\\d+"), "#").replace(Regex("\\s+"), " ").trim()

    /** 위·아래 가장자리 줄 가운데 쪽 번호와, 여러 쪽에 되풀이되는(숫자만 다른) 머리말·꼬리말을 뺀다. */
    internal fun dropEdges(pages: List<List<Line>>): List<List<Line>> {
        val counts = HashMap<String, Int>()
        for (p in pages) edgeIndexes(p.size).map { edgeKey(p[it].text) }.toSet().forEach { counts[it] = (counts[it] ?: 0) + 1 }
        val repeatAt = maxOf(3, (pages.size + 1) / 2)
        return pages.map { p ->
            val edges = edgeIndexes(p.size)
            p.filterIndexed { i, l ->
                if (i !in edges) return@filterIndexed true
                !(PAGE_NUMBER.matches(l.text) || (pages.size >= 3 && (counts[edgeKey(l.text)] ?: 0) >= repeatAt))
            }
        }
    }

    private fun edgeIndexes(n: Int): Set<Int> = (0 until minOf(EDGE_LINES, n)).toSet() + (maxOf(0, n - EDGE_LINES) until n).toSet()

    private class Mark(val page: Int, val level: Int, val title: String)

    /** 책갈피를 (쪽, 깊이, 제목)으로 편다. 쪽을 알 수 없는 책갈피는 버린다. */
    private fun bookmarks(doc: PDDocument): List<Mark> {
        val root = doc.documentCatalog?.documentOutline ?: return emptyList()
        val out = ArrayList<Mark>()
        fun walk(node: PDOutlineNode, level: Int) {
            for (item in node.children()) {
                val page = runCatching { item.findDestinationPage(doc) }.getOrNull()
                val index = if (page != null) doc.pages.indexOf(page) else -1
                val title = item.title?.trim().orEmpty()
                if (index >= 0 && title.isNotEmpty()) out += Mark(index, level, title)
                walk(item, level + 1)
            }
        }
        walk(root, 1)
        return out
    }

    /** 책갈피 제목과 같은 줄을 그 쪽에서 찾아 절 제목으로 바꾼다. 쪽에 그런 줄이 없으면 쪽 맨 앞에 제목을 넣는다. */
    private fun blocksWithBookmarks(pages: List<List<Line>>, marks: List<Mark>): List<Structured.Block> {
        val byPage = marks.groupBy { it.page }
        val tagged = pages.mapIndexed { pi, lines ->
            val heads = arrayOfNulls<Mark>(lines.size)
            val front = ArrayList<Mark>()
            for (m in byPage[pi].orEmpty()) {
                val key = Structured.normalize(m.title)
                val at = lines.indices.firstOrNull { heads[it] == null && Structured.normalize(lines[it].text) == key }
                if (at != null) heads[at] = m else front += m
            }
            Triple(lines, heads, front)
        }
        val out = ArrayList<Structured.Block>()
        val para = ParaBuilder(medianGap(pages))
        for ((lines, heads, front) in tagged) {
            para.pageBreak()
            if (front.isNotEmpty()) { para.flushTo(out); front.forEach { out += Structured.Heading(it.level, it.title) } }
            lines.forEachIndexed { i, l ->
                val h = heads[i]
                if (h != null) { para.flushTo(out); out += Structured.Heading(h.level, h.title) } else para.add(l, out)
            }
        }
        para.flushTo(out)
        return out
    }

    /** 본문 글자 크기(글자 수가 가장 많은 크기)보다 [HEADING_RATIO] 배 이상 큰 짧은 줄을 제목으로 본다. 크기가 클수록 상위다. */
    private fun blocksByFontSize(pages: List<List<Line>>): List<Structured.Block> {
        val bySize = HashMap<Float, Int>()
        pages.flatten().forEach { l -> val k = round(l.size); bySize[k] = (bySize[k] ?: 0) + l.text.length }
        val body = bySize.entries.maxWithOrNull(compareBy<Map.Entry<Float, Int>> { it.value }.thenBy { -it.key })?.key ?: 0f
        fun isHeading(l: Line) = body > 0 && round(l.size) >= body * HEADING_RATIO && l.text.length <= MAX_HEADING_CHARS && l.text.any { it.isLetter() }
        val sizes = pages.flatten().filter(::isHeading).map { round(it.size) }.distinct().sortedDescending()
        fun level(l: Line) = minOf(sizes.indexOf(round(l.size)) + 1, 3)
        val out = ArrayList<Structured.Block>()
        val para = ParaBuilder(medianGap(pages))
        for (lines in pages) {
            para.pageBreak()
            var i = 0
            while (i < lines.size) {
                val l = lines[i]
                if (!isHeading(l)) { para.add(l, out); i++; continue }
                para.flushTo(out)
                // 같은 크기로 이어진 제목 줄은 한 제목이다(두 줄로 넘어간 제목).
                val sb = StringBuilder(l.text)
                var j = i + 1
                while (j < lines.size && isHeading(lines[j]) && round(lines[j].size) == round(l.size)) { sb.append(' ').append(lines[j].text); j++ }
                out += Structured.Heading(level(l), sb.toString())
                i = j
            }
        }
        para.flushTo(out)
        return out
    }

    private fun round(f: Float): Float = Math.round(f * 2) / 2f

    /** 이어진 두 줄 사이 기준선 간격의 중앙값. 문단 나눔의 기준이다. */
    private fun medianGap(pages: List<List<Line>>): Float {
        val gaps = pages.flatMap { p -> p.zipWithNext { a, b -> b.y - a.y }.filter { it > 0 } }.sorted()
        return if (gaps.isEmpty()) 0f else gaps[gaps.size / 2]
    }

    /** 줄을 문단으로 잇는다. 줄 끝 하이픈은 떼고 붙여 쓰며, 간격이 중앙값의 1.5배를 넘으면 문단을 나눈다. */
    private class ParaBuilder(private val gap: Float) {
        private val sb = StringBuilder()
        private var lastY = Float.NaN
        private var newPage = false

        fun pageBreak() {
            newPage = true
        }

        fun add(l: Line, out: MutableList<Structured.Block>) {
            if (sb.isNotEmpty()) {
                val bigGap = !newPage && !lastY.isNaN() && gap > 0 && abs(l.y - lastY) > gap * 1.5f
                val pageEnds = newPage && !continues(sb, l.text)
                if (bigGap || pageEnds) flushTo(out)
            }
            newPage = false
            lastY = l.y
            if (sb.isEmpty()) { sb.append(l.text); return }
            val prev = sb.last()
            if (prev == '-' && sb.length >= 2 && sb[sb.length - 2].isLetter() && l.text.firstOrNull()?.let { it.isLetter() && !it.isUpperCase() } == true) {
                sb.setLength(sb.length - 1)
                sb.append(l.text)
            } else {
                sb.append(' ').append(l.text)
            }
        }

        /** 쪽이 넘어가도 문장이 이어지는지(앞 줄이 하이픈이나 마침표 없이 끝나고 다음 줄이 소문자·한글로 시작). */
        private fun continues(prev: CharSequence, next: String): Boolean {
            val p = prev.last()
            val n = next.firstOrNull() ?: return false
            if (p == '-') return true
            return p !in ".!?:;。" && n.isLetter() && !n.isUpperCase()
        }

        fun flushTo(out: MutableList<Structured.Block>) {
            if (sb.isNotBlank()) out += Structured.Para(sb.toString().trim())
            sb.clear()
            lastY = Float.NaN
        }
    }
}
