package com.magicconch.survival.kb.pack

import com.magicconch.survival.kb.Article
import com.magicconch.survival.kb.KnowledgeBase

/**
 * 사용자가 고른 폴더의 글 파일을 문서로 바꾼다. 기기 안에서 [PackBuilder] 로 팩을 만들 때 쓴다.
 * PC 의 packtool 과 달리 PDF·jsoup 없이 글 파일만 읽는다.
 * - md/txt 등: 파일 하나가 문서 하나. 제목은 맨 앞 `---` 머리말의 `title:` → 첫 `# ` 줄 → 파일 이름. `# ` 아래 제목(`### ` 등)은 `## ` 절로 편다.
 * - 내장 가이드 형식(`@@ id | 제목 | …`)은 그대로 여러 문서로 읽는다.
 * - HTML: 스크립트·스타일을 빼고 태그를 걷어 `h1~h6` 은 절, 블록 경계는 줄바꿈으로 남긴다.
 * 분류는 폴더 안 상대 경로의 폴더 부분이고, 바로 아래 파일이면 [rootCategory] 다.
 */
object PlainDocs {
    val TEXT_EXT = setOf("md", "markdown", "txt", "text", "csv", "tsv", "json", "log")
    val HTML_EXT = setOf("html", "htm", "xhtml")
    val ALL_EXT = TEXT_EXT + HTML_EXT

    fun supports(fileName: String): Boolean = fileName.substringAfterLast('.', "").lowercase() in ALL_EXT

    /**
     * [relPath] 는 고른 폴더 기준 상대 경로(`장비/발전기.md`). [usedIds] 로 같은 키가 두 번 나오지 않게 한다.
     * 본문이 비면 빈 목록이다.
     */
    fun articles(relPath: String, text: String, rootCategory: String, maxChunkChars: Int, usedIds: MutableSet<String>): List<Article> {
        val name = relPath.substringAfterLast('/')
        val ext = name.substringAfterLast('.', "").lowercase()
        val folder = relPath.substringBeforeLast('/', "")
        val category = folder.ifEmpty { rootCategory }
        val clean = text.removePrefix("﻿").replace("\r\n", "\n").replace('\r', '\n')
        val list = when {
            ext in HTML_EXT -> listOfNotNull(html(clean, name.substringBeforeLast('.'), category))
            ext in setOf("md", "markdown", "txt", "text") && clean.lineSequence().any { it.startsWith("@@ ") } -> KnowledgeBase.parse(clean)
            else -> listOfNotNull(plain(clean, name.substringBeforeLast('.'), category, markdown = ext in setOf("md", "markdown")))
        }
        return list.filter { it.body.isNotBlank() }.map { a ->
            val base = (if (list.size == 1) docId(relPath) else "${docId(relPath)}_${a.id}").take(120)
            var id = base
            var n = 2
            while (!usedIds.add(id)) id = "${base}_${n++}"
            a.copy(id = id, body = Sections.limit(a.body, a.title, maxChunkChars))
        }
    }

    private val badIdChars = Regex("[^A-Za-z0-9가-힣._-]+")
    private fun docId(rel: String): String = rel.substringBeforeLast('.').replace(badIdChars, "_").trim('_').ifEmpty { "doc" }

    private val frontMatter = Regex("^---\\s*\\n(.*?)\\n---\\s*\\n", RegexOption.DOT_MATCHES_ALL)
    private val subHeading = Regex("^#{2,6}\\s+(.*)$")

    private fun plain(raw: String, fallbackTitle: String, category: String, markdown: Boolean): Article? {
        var text = raw
        val fm = HashMap<String, String>()
        if (markdown) frontMatter.find(text)?.let { m ->
            m.groupValues[1].lines().forEach { l ->
                val i = l.indexOf(':')
                if (i > 0) fm[l.substring(0, i).trim().lowercase()] = l.substring(i + 1).trim().trim('"', '\'')
            }
            text = text.substring(m.range.last + 1)
        }
        val lines = text.lines()
        val titleLine = if (markdown) lines.indexOfFirst { it.startsWith("# ") } else -1
        val title = fm["title"]?.takeIf { it.isNotBlank() }
            ?: (if (titleLine >= 0) lines[titleLine].removePrefix("# ").trim() else fallbackTitle)
        val body = lines.filterIndexed { i, _ -> i != titleLine }.joinToString("\n") { l ->
            // 절은 `## ` 한 층만 자른다. 더 깊은 제목도 절로 편다. 그 밖의 `# ` 줄은 절 제목으로 본다.
            if (!markdown) l
            else subHeading.matchEntire(l)?.let { "## " + it.groupValues[1].trim() } ?: if (l.startsWith("# ")) "## " + l.removePrefix("# ").trim() else l
        }.trim()
        if (body.isEmpty()) return null
        val tags = fm["tags"]?.trim('[', ']')?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        return Article("", title.ifBlank { fallbackTitle }, fm["category"] ?: category, tags, emergency = false, body = body)
    }

    private val dropBlocks = Regex("<(script|style|noscript|template|svg|head)\\b[^>]*>.*?</\\1\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val comments = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    private val titleTag = Regex("<title\\b[^>]*>(.*?)</title\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val headingTag = Regex("<h[1-6]\\b[^>]*>(.*?)</h[1-6]\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val blockTag = Regex("</?(p|div|section|article|li|ul|ol|tr|table|br|pre|blockquote|dt|dd|hr)\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val cellEnd = Regex("</t[dh]\\s*>", RegexOption.IGNORE_CASE)
    private val anyTag = Regex("<[^>]+>")

    private fun html(raw: String, fallbackTitle: String, category: String): Article? {
        val title = titleTag.find(raw)?.groupValues?.get(1)?.let { entities(it.replace(anyTag, "")).trim() }?.takeIf { it.isNotEmpty() }
        var s = comments.replace(raw, " ")
        s = dropBlocks.replace(s, " ")
        s = headingTag.replace(s) { "\n## " + entities(it.groupValues[1].replace(anyTag, "")).replace('\n', ' ').trim() + "\n" }
        s = cellEnd.replace(s, " | ")
        s = blockTag.replace(s, "\n")
        s = entities(anyTag.replace(s, ""))
        val body = s.lines().map { it.replace(Regex("[ \\t\\u00a0]+"), " ").trim().removeSuffix(" |").removeSuffix("|").trim() }
            .filter { it.isNotEmpty() }.joinToString("\n").trim()
        if (body.isEmpty()) return null
        return Article("", title ?: fallbackTitle, category, emptyList(), emergency = false, body = body)
    }

    private fun entities(s: String): String = s
        .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
        .replace(Regex("&#(\\d+);")) { m -> m.groupValues[1].toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value }
        .replace("&amp;", "&")
}
