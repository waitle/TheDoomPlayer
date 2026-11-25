package com.magicconch.packtool

import com.magicconch.survival.kb.Article
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.io.File

/**
 * HTML 을 문서 하나로 읽는다(jsoup).
 * - 제목: `<title>` → 맨 앞 `h1` → 파일 이름.
 * - `h1`~`h6` 이 절 제목이다. 하위 제목은 `## 상위 > 하위` 로 편다.
 * - `nav`, `script`, `style`, `header`(글 밖), `footer`, `aside`, `form`, `noscript`, `iframe`, `svg` 와 `role=navigation` 은 뺀다.
 * - 블록 요소(p, li, div, pre 등)의 경계에서 문단을 나눈다. 표는 통째로 한 문단이고 행마다 한 줄(칸은 ` | `)이다. 글자 인코딩은 `<meta charset>` 을 따른다(없으면 UTF-8).
 */
object HtmlInput {
    private val SKIP = setOf("nav", "script", "style", "header", "footer", "aside", "form", "noscript", "iframe", "svg", "template", "button", "select")
    private val BLOCK = setOf(
        "p", "div", "section", "article", "main", "li", "ul", "ol", "dl", "dt", "dd", "pre", "blockquote", "table", "tr",
        "figure", "figcaption", "address", "hr", "br", "caption", "details", "summary",
    )
    private val HEADING = Regex("h([1-6])")

    /** 표를 줄바꿈으로 이은 행들로 편다. 행은 칸을 ` | ` 로 잇고, 빈 칸과 빈 행은 뺀다. 안쪽 표의 행은 안쪽 표가 가진다. */
    private fun tableText(table: Element): String {
        val lines = ArrayList<String>()
        table.selectFirst("caption")?.text()?.trim()?.takeIf { it.isNotEmpty() }?.let { lines += it }
        for (tr in table.select("tr")) {
            if (tr.closest("table") !== table) continue
            val cells = tr.children().filter { it.normalName() == "td" || it.normalName() == "th" }.map { it.text().trim() }.filter { it.isNotEmpty() }
            if (cells.isNotEmpty()) lines += cells.joinToString(" | ")
        }
        return lines.joinToString("\n")
    }

    fun read(file: File, id: String, category: String): Article? = parse(Jsoup.parse(file, null), id, category, file.nameWithoutExtension)

    fun parse(html: String, id: String, category: String, fallbackTitle: String): Article? = parse(Jsoup.parse(html), id, category, fallbackTitle)

    private fun parse(doc: Document, id: String, category: String, fallbackTitle: String): Article? {
        doc.select("[role=navigation], [aria-hidden=true]").remove()
        val blocks = ArrayList<Structured.Block>()
        val sb = StringBuilder()
        fun flush() {
            val t = sb.toString().replace(Regex("[ \\t\\x0B\\f\\r\\u00a0]+"), " ").lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
            if (t.isNotEmpty()) blocks += Structured.Para(t)
            sb.clear()
        }
        fun walk(node: Node) {
            for (child in node.childNodes()) {
                when (child) {
                    is TextNode -> sb.append(child.text())
                    is Element -> {
                        val tag = child.normalName()
                        val h = HEADING.matchEntire(tag)
                        when {
                            // 글 안의 header(`<article><header><h1>`)는 본문이다. 사이트 머리(메뉴·로고)만 뺀다.
                            tag == "header" && child.parents().any { it.normalName() == "article" || it.normalName() == "main" } -> walk(child)
                            tag in SKIP -> {}
                            h != null -> { flush(); blocks += Structured.Heading(h.groupValues[1].toInt(), child.text()) }
                            tag == "pre" -> { flush(); sb.append(child.wholeText()); flush() }
                            // 표는 한 문단이고 행마다 한 줄(`10 kg | 2.5 mL`)이다. 칸마다 문단을 나누면 용량표의 짝이 다른 청크로 갈라진다.
                            tag == "table" -> { flush(); sb.append(tableText(child)); flush() }
                            tag == "br" -> sb.append('\n')
                            tag in BLOCK -> { flush(); walk(child); flush() }
                            else -> walk(child)
                        }
                    }
                }
            }
        }
        walk(doc.body() ?: return null)
        flush()
        val title = doc.title().trim().takeIf { it.isNotEmpty() }
        return Structured.article(id, title, fallbackTitle, category, blocks)
    }
}
