package com.magicconch.survival.mesh

/** 채팅방 안 검색. Android에 의존하지 않아 단위 시험이 된다. */
object MessageSearch {
    /** 검색에 쓰는 본문. 장소는 "분류\n이름" 꼴로 실려 오므로 이름만 본다. */
    fun searchableText(m: ChatMessage): String =
        if (m.kind == MessageKind.PLACE) m.text.substringAfter('\n', m.text) else m.text

    /** 검색어가 들어 있는 메시지의 위치(오래된 것부터). 앞뒤 공백은 무시하고 대소문자를 가리지 않는다. */
    fun matches(messages: List<ChatMessage>, query: String): List<Int> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return messages.indices.filter { searchableText(messages[it]).contains(q, ignoreCase = true) }
    }

    /** [text] 안에서 검색어가 나오는 구간들. 하이라이트에 쓴다. */
    fun ranges(text: String, query: String): List<IntRange> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val found = mutableListOf<IntRange>()
        var from = 0
        while (true) {
            val at = text.indexOf(q, from, ignoreCase = true)
            if (at < 0) break
            found += at until at + q.length
            from = at + q.length
        }
        return found
    }
}

/** 받은 사진 바이트의 포맷. 메시지에는 포맷이 저장되지 않으므로 내용을 보고 알아낸다. */
object ImageFormats {
    class Kind(val mime: String, val extension: String)

    val WEBP = Kind("image/webp", "webp")
    val HEIC = Kind("image/heic", "heic")

    private val HEIF_BRANDS = setOf("heic", "heix", "hevc", "hevx", "heim", "heis", "mif1", "msf1")

    fun sniff(d: ByteArray): Kind? {
        if (d.size >= 12 && ascii(d, 0, 4) == "RIFF" && ascii(d, 8, 4) == "WEBP") return WEBP
        if (d.size >= 12 && ascii(d, 4, 4) == "ftyp" && ascii(d, 8, 4) in HEIF_BRANDS) return HEIC
        return null
    }

    private fun ascii(d: ByteArray, from: Int, n: Int) = String(d, from, n, Charsets.ISO_8859_1)
}
