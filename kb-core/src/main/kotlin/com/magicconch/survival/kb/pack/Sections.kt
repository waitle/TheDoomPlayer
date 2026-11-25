package com.magicconch.survival.kb.pack

/** 긴 절을 문단 경계에서 나눈다. 나눈 절은 `## 제목 (2)` 처럼 번호를 붙여 어느 절에서 왔는지 남긴다. */
object Sections {
    fun limit(body: String, title: String, maxChars: Int): String {
        if (maxChars <= 0 || body.length <= maxChars) return body
        val out = StringBuilder()
        var heading: String? = null
        val buf = ArrayList<String>()
        fun flush() {
            val text = buf.joinToString("\n").trim()
            buf.clear()
            if (text.isEmpty()) { if (heading != null) out.append("## ").append(heading).append('\n'); return }
            val parts = windows(text, maxChars)
            if (parts.size == 1) {
                if (heading != null) out.append("## ").append(heading).append('\n')
                out.append(parts[0]).append("\n\n")
            } else {
                val base = heading ?: title
                parts.forEachIndexed { i, p -> out.append("## ").append(base).append(" (").append(i + 1).append(")\n").append(p).append("\n\n") }
            }
        }
        for (line in body.lines()) {
            if (line.startsWith("## ")) { flush(); heading = line.removePrefix("## ").trim() } else buf += line
        }
        flush()
        return out.toString().trim()
    }

    /** 문단(빈 줄) 단위로 묶되 [max] 를 넘지 않게 한다. 문단 하나가 너무 길면 줄, 그다음 문장 단위로 쪼갠다. */
    fun windows(text: String, max: Int): List<String> {
        if (text.length <= max) return listOf(text)
        val units = text.split(Regex("\\n\\s*\\n")).flatMap { para -> if (para.length <= max) listOf(para) else splitLong(para, max) }
        val out = ArrayList<String>()
        val cur = StringBuilder()
        for (u in units) {
            if (cur.isNotEmpty() && cur.length + 2 + u.length > max) { out += cur.toString().trim(); cur.clear() }
            if (cur.isNotEmpty()) cur.append("\n\n")
            cur.append(u)
        }
        if (cur.isNotEmpty()) out += cur.toString().trim()
        return out.filter { it.isNotEmpty() }
    }

    private val sentenceEnd = Regex("(?<=[.!?。！？])\\s+")

    private fun splitLong(para: String, max: Int): List<String> {
        val units = para.split('\n').flatMap { line -> if (line.length <= max) listOf(line) else line.split(sentenceEnd) }
        val out = ArrayList<String>()
        val cur = StringBuilder()
        for (u in units) {
            if (u.length > max) {
                // 문장 하나가 그래도 길면 글자 수로 자른다(공백 없는 글).
                if (cur.isNotEmpty()) { out += cur.toString(); cur.clear() }
                var i = 0
                while (i < u.length) { out += u.substring(i, minOf(u.length, i + max)); i += max }
                continue
            }
            if (cur.isNotEmpty() && cur.length + 1 + u.length > max) { out += cur.toString(); cur.clear() }
            if (cur.isNotEmpty()) cur.append('\n')
            cur.append(u)
        }
        if (cur.isNotEmpty()) out += cur.toString()
        return out
    }
}
