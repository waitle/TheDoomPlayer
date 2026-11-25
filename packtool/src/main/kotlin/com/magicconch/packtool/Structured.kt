package com.magicconch.packtool

import com.magicconch.survival.kb.Article

/**
 * PDF·HTML 에서 뽑은 제목·문단 차례를 팩 입력 문서(md 본문)로 바꾼다.
 * 청크는 `## ` 줄에서만 나뉘므로 하위 제목은 `## 상위 > 하위` 로 편다(PACKAGING.md 2.4 와 같은 규칙).
 */
object Structured {
    sealed interface Block
    data class Heading(val level: Int, val text: String) : Block
    data class Para(val text: String) : Block

    /**
     * [blocks] 로 문서 하나를 만든다. [title] 이 없으면 맨 앞 최상위 제목을 쓰고, 그것도 없으면 [fallbackTitle] 이다.
     * 맨 앞 최상위 제목이 문서 제목과 같으면 본문 절에서 뺀다(제목이 절 이름에 매번 붙지 않게).
     * 본문 글이 없으면 null 이다.
     */
    fun article(id: String, title: String?, fallbackTitle: String, category: String, blocks: List<Block>): Article? {
        val list = blocks.filter { b -> when (b) { is Heading -> b.text.isNotBlank(); is Para -> b.text.isNotBlank() } }.toMutableList()
        val first = list.firstOrNull() as? Heading
        val top = list.filterIsInstance<Heading>().minOfOrNull { it.level }
        var docTitle = title?.trim()?.takeIf { it.isNotEmpty() }
        if (first != null && first.level == top && list.count { it is Heading && it.level == top } == 1 &&
            (docTitle == null || normalize(first.text) == normalize(docTitle))
        ) {
            if (docTitle == null) docTitle = first.text.trim()
            list.removeAt(0)
        }
        val body = StringBuilder()
        val stack = ArrayList<Heading>()
        var chars = 0
        for (b in list) {
            when (b) {
                is Heading -> {
                    while (stack.isNotEmpty() && stack.last().level >= b.level) stack.removeAt(stack.size - 1)
                    stack += b.copy(text = oneLine(b.text))
                    if (body.isNotEmpty()) body.append('\n')
                    body.append("## ").append(stack.joinToString(" > ") { it.text }).append('\n')
                }
                is Para -> {
                    val t = b.text.trim()
                    chars += t.count { it.isLetterOrDigit() }
                    // 본문 줄이 `## ` 로 시작하면 절 제목으로 읽히므로 `#` 하나를 뗀다.
                    t.lines().forEach { line -> body.append(if (line.startsWith("## ")) line.removePrefix("#") else line).append('\n') }
                    body.append('\n')
                }
            }
        }
        if (chars == 0) return null
        return Article(id, docTitle ?: fallbackTitle, category, emptyList(), emergency = false, body = body.toString().trim())
    }

    private fun oneLine(s: String): String = s.replace(Regex("\\s+"), " ").trim()

    fun normalize(s: String): String = s.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "")
}
