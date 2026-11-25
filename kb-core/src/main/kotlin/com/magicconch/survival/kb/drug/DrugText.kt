package com.magicconch.survival.kb.drug

/**
 * 식약처 자료의 설명 글을 화면에 쓸 평문으로 바꾼다.
 * e약은요 글은 `<p>`·`<br>` 이 섞인 HTML 조각이고, 허가정보의 효능·용법·주의 문서(EE/UD/NB)는 `<DOC><SECTION><ARTICLE><PARAGRAPH>` XML 이다.
 */
object DrugText {
    private val BREAK = Regex("(?i)<\\s*br\\s*/?>|</\\s*(p|div|li|tr|h[1-6])\\s*>")
    private val TAG = Regex("<[^>]*>")
    private val CDATA = Regex("<!\\[CDATA\\[(.*?)]]>", RegexOption.DOT_MATCHES_ALL)
    private val ENTITY = Regex("&(#[0-9]+|#[xX][0-9a-fA-F]+|[a-zA-Z]+);")
    private val NAMED = mapOf("nbsp" to " ", "lt" to "<", "gt" to ">", "amp" to "&", "quot" to "\"", "apos" to "'", "middot" to "·", "times" to "×")
    private val SPACES = Regex("[ \\t\\u00A0\\u3000]+")

    /** 태그를 벗기고 엔티티를 풀며, 줄마다 공백을 정리하고 빈 줄을 하나로 줄인다. 남는 글이 없으면 null. */
    fun clean(html: String?): String? {
        if (html.isNullOrBlank()) return null
        val s = html.replace(CDATA) { it.groupValues[1] }.replace("\r", "").replace(BREAK, "\n").replace(TAG, "")
        val lines = unescape(s).lines().map { it.replace(SPACES, " ").trim() }
        val out = StringBuilder()
        var blank = false
        for (l in lines) {
            if (l.isEmpty()) { blank = out.isNotEmpty(); continue }
            if (out.isNotEmpty()) out.append(if (blank) "\n\n" else "\n")
            out.append(l)
            blank = false
        }
        return out.toString().ifEmpty { null }
    }

    fun unescape(s: String): String = s.replace(ENTITY) { m ->
        val e = m.groupValues[1]
        when {
            e.startsWith("#x") || e.startsWith("#X") -> e.substring(2).toIntOrNull(16)?.let(::codePoint)
            e.startsWith("#") -> e.substring(1).toIntOrNull()?.let(::codePoint)
            else -> NAMED[e]
        } ?: m.value
    }

    private fun codePoint(c: Int): String? = if (Character.isValidCodePoint(c)) String(Character.toChars(c)) else null

    private val ARTICLE = Regex("<ARTICLE\\b([^>]*?)(/>|>(.*?)</ARTICLE>)", RegexOption.DOT_MATCHES_ALL)
    private val PARAGRAPH = Regex("<PARAGRAPH\\b[^>]*?(/>|>(.*?)</PARAGRAPH>)", RegexOption.DOT_MATCHES_ALL)
    private val TITLE = Regex("\\btitle\\s*=\\s*\"([^\"]*)\"")

    /**
     * 허가정보 문서 XML 을 평문으로 바꾼다. 조항 제목은 한 줄로, 문단은 그 아래 줄로 둔다.
     * 문단 글은 CDATA 나 이스케이프된 HTML 일 수 있어 [clean] 으로 한 번 더 다듬는다. XML 이 아니면 그냥 [clean] 한다.
     */
    fun permitDoc(xml: String?): String? = join(permitArticles(xml))

    /** 조항 목록을 [permitDoc] 과 같은 모양의 글로 잇는다. 비면 null. */
    fun join(articles: List<PermitArticle>): String? =
        articles.joinToString("\n\n") { a -> listOfNotNull(a.title, a.body).joinToString("\n") }.ifEmpty { null }

    /** 허가정보 문서 XML 을 조항(제목, 본문)으로 나눈다. 제목도 본문도 없는 조항은 뺀다. XML 이 아니면 제목 없는 조항 하나다. */
    fun permitArticles(xml: String?): List<PermitArticle> {
        if (xml.isNullOrBlank()) return emptyList()
        if (!xml.contains("<ARTICLE")) return listOfNotNull(clean(xml)?.let { PermitArticle(null, it) })
        val out = ArrayList<PermitArticle>()
        for (a in ARTICLE.findAll(xml)) {
            val title = TITLE.find(a.groupValues[1])?.let { t -> clean(unescape(t.groupValues[1])) }
            val lines = ArrayList<String>()
            for (p in PARAGRAPH.findAll(a.groupValues[3])) {
                val raw = p.groupValues[2]
                // 이스케이프된 HTML(&lt;br&gt;)이면 풀어서 태그로 다룬다.
                clean(if (raw.contains("<![CDATA[")) raw else unescape(raw))?.let(lines::add)
            }
            val body = lines.joinToString("\n").ifEmpty { null }
            if (title != null || body != null) out += PermitArticle(title, body)
        }
        return out
    }
}

/** 허가정보 문서의 조항 하나. 제목은 "3. 이상반응" 처럼 번호가 붙어 있기도 하다. */
data class PermitArticle(val title: String?, val body: String?)

/**
 * 한 품목의 설명서 글. 모두 식약처 원문(한국어) 그대로이며, 자료에 없는 칸은 null 이다.
 * [source] 는 [DrugLeaflet.EASY](e약은요, 주로 일반의약품) 또는 [DrugLeaflet.PERMIT](허가정보 문서)이다.
 */
data class DrugLeaflet(
    val efficacy: String? = null,
    val usage: String? = null,
    val precautions: String? = null,
    val interactions: String? = null,
    val sideEffects: String? = null,
    val storage: String? = null,
    val source: String = EASY,
) {
    val isEmpty: Boolean get() = fields().all { it == null }

    internal fun fields(): List<String?> = listOf(efficacy, usage, precautions, interactions, sideEffects, storage)

    /** 칸을 정해진 순서로 이어 붙인다. 칸 구분은 [SEP], 빈 칸은 빈 글자다. 압축 전 원문이다. */
    internal fun encode(): String = (listOf(source) + fields().map { it.orEmpty() }).joinToString(SEP)

    companion object {
        const val EASY = "easy"
        const val PERMIT = "permit"
        private const val SEP = "\u001E"

        internal fun decode(s: String): DrugLeaflet {
            val f = s.split(SEP).map { it.ifEmpty { null } }
            fun at(i: Int) = f.getOrNull(i)
            return DrugLeaflet(at(1), at(2), at(3), at(4), at(5), at(6), at(0) ?: EASY)
        }
    }
}
