package com.magicconch.survival.kb

import android.content.Context
import kotlin.math.ln

data class Article(
    val id: String,
    val title: String,
    val category: String,
    val tags: List<String>,
    val emergency: Boolean,
    val body: String,
)

data class Chunk(
    val article: Article,
    val heading: String,
    val text: String,
    internal val termFreq: Map<String, Int>,
    internal val length: Int,
)

data class Hit(val chunk: Chunk, val score: Double)

/**
 * 오프라인 지식베이스. assets 의 kb 폴더에 있는 md 파일들을 읽어 메모리에 BM25 색인을 만든다.
 * 한국어는 형태소 분석기 없이 어절의 2-gram(+어절 첫 글자)으로 색인해 조사 변화에 강하다.
 * 임베딩 모델이 필요 없어 저장공간·배터리·초기 지연이 거의 없다.
 */
class KnowledgeBase private constructor(
    val articles: List<Article>,
    private val chunks: List<Chunk>,
) {
    private val byId = articles.associateBy { it.id }
    private val docFreq: Map<String, Int>
    private val avgLen: Double

    init {
        val df = HashMap<String, Int>()
        chunks.forEach { c -> c.termFreq.keys.forEach { df[it] = (df[it] ?: 0) + 1 } }
        docFreq = df
        avgLen = chunks.map { it.length }.average().takeIf { !it.isNaN() } ?: 1.0
    }

    val categories: List<String> get() = articles.map { it.category }.distinct()
    fun article(id: String): Article? = byId[id]
    fun emergencyArticles(): List<Article> = articles.filter { it.emergency }

    /** 상위 [k]개 청크 검색. 같은 문서의 청크는 [perArticle]개까지만 허용. */
    fun search(query: String, k: Int = 4, perArticle: Int = 2): List<Hit> {
        val qTerms = Tokenizer.tokenize(Synonyms.expand(query))
        if (qTerms.isEmpty()) return emptyList()
        val n = chunks.size.toDouble()
        val scored = ArrayList<Hit>()
        for (c in chunks) {
            var s = 0.0
            for (t in qTerms.distinct()) {
                val tf = c.termFreq[t] ?: continue
                val df = docFreq[t] ?: continue
                val idf = ln(1 + (n - df + 0.5) / (df + 0.5))
                val k1 = 1.2
                val b = 0.75
                s += idf * (tf * (k1 + 1)) / (tf + k1 * (1 - b + b * c.length / avgLen))
            }
            if (s > 0) scored += Hit(c, s)
        }
        scored.sortByDescending { it.score }
        val perCount = HashMap<String, Int>()
        val out = ArrayList<Hit>()
        for (h in scored) {
            val cnt = perCount[h.chunk.article.id] ?: 0
            if (cnt >= perArticle) continue
            perCount[h.chunk.article.id] = cnt + 1
            out += h
            if (out.size >= k) break
        }
        return out
    }

    /** 제목/태그 기반의 문서 단위 검색(라이브러리 화면용). */
    fun searchArticles(query: String): List<Article> {
        if (query.isBlank()) return articles
        val seen = LinkedHashSet<String>()
        search(query, k = 30, perArticle = 1).forEach { seen += it.chunk.article.id }
        return seen.mapNotNull { byId[it] }
    }

    companion object {
        fun load(context: Context): KnowledgeBase {
            val articles = ArrayList<Article>()
            val files = context.assets.list("kb")?.filter { it.endsWith(".md") }?.sorted().orEmpty()
            for (f in files) {
                val text = context.assets.open("kb/$f").bufferedReader(Charsets.UTF_8).use { it.readText() }
                articles += parse(text)
            }
            val chunks = articles.flatMap { chunkify(it) }
            return KnowledgeBase(articles, chunks)
        }

        internal fun parse(text: String): List<Article> {
            val out = ArrayList<Article>()
            var category = "기타"
            var id: String? = null
            var title = ""
            var tags: List<String> = emptyList()
            var emergency = false
            val body = StringBuilder()

            fun flush() {
                val i = id ?: return
                out += Article(i, title, category, tags, emergency, body.toString().trim())
                body.clear()
                id = null
            }
            for (line in text.lines()) {
                when {
                    line.startsWith("@category ") -> { flush(); category = line.removePrefix("@category ").trim() }
                    line.startsWith("@@ ") -> {
                        flush()
                        val p = line.removePrefix("@@ ").split("|").map { it.trim() }
                        id = p.getOrElse(0) { "x${out.size}" }
                        title = p.getOrElse(1) { id!! }
                        tags = p.getOrElse(2) { "" }.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                        emergency = p.getOrElse(3) { "0" } == "1"
                    }
                    else -> if (id != null) body.appendLine(line)
                }
            }
            flush()
            return out
        }

        private fun chunkify(a: Article): List<Chunk> {
            val parts = ArrayList<Pair<String, String>>()
            var heading = "개요"
            val buf = StringBuilder()
            fun flush() {
                val t = buf.toString().trim()
                if (t.isNotEmpty()) parts += heading to t
                buf.clear()
            }
            for (line in a.body.lines()) {
                if (line.startsWith("## ")) { flush(); heading = line.removePrefix("## ").trim() } else buf.appendLine(line)
            }
            flush()
            if (parts.isEmpty()) parts += "개요" to a.body
            return parts.map { (h, t) ->
                // 제목·태그는 가중(3배) 반영
                val indexed = buildString {
                    repeat(3) { append(a.title).append(' ').append(a.tags.joinToString(" ")).append(' ') }
                    append(h).append(' ').append(t)
                }
                val toks = Tokenizer.tokenize(indexed)
                val tf = HashMap<String, Int>()
                toks.forEach { tf[it] = (tf[it] ?: 0) + 1 }
                Chunk(a, h, t, tf, toks.size.coerceAtLeast(1))
            }
        }
    }
}

object Tokenizer {
    private fun isHangul(c: Char) = c in '가'..'힣'

    fun tokenize(text: String): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        fun flushWord() {
            if (sb.isEmpty()) return
            val w = sb.toString().lowercase()
            sb.clear()
            if (w.any { isHangul(it) }) {
                // 한글 어절: 첫 글자 + 2-gram
                val h = w.filter { isHangul(it) }
                if (h.isNotEmpty()) out += "^" + h[0]
                for (i in 0 until h.length - 1) out += h.substring(i, i + 2)
                if (h.length == 1) out += h
            } else if (w.length >= 2) {
                out += w
            }
        }
        for (c in text) {
            if (c.isLetterOrDigit()) sb.append(c) else flushWord()
        }
        flushWord()
        return out
    }
}

/** 구어체 표현을 문서 용어로 보강. 오프라인에서도 "숨 안 쉬어요" 같은 질의가 CPR 로 이어지게 한다. */
object Synonyms {
    private val rules: List<Pair<Regex, String>> = listOf(
        Regex("숨.{0,4}(안|못).{0,3}쉬|호흡.{0,3}(없|정지|멈)|심장.{0,4}(멈|정지)|의식.{0,3}없|쓰러졌|쓰러져") to "심정지 심폐소생술 CPR 가슴압박 AED",
        Regex("목에.{0,5}걸|캑캑|음식.{0,4}막|질식|숨.{0,3}막") to "기도폐쇄 질식 하임리히",
        Regex("피.{0,3}(나|난|흘|멈추지)|출혈|베였|베임|찔렸|찢어|칼에") to "출혈 지혈 상처 지혈대",
        Regex("데였|화상|뜨거운.{0,3}(물|기름)|불에") to "화상 데임",
        Regex("추워|떨려|얼어|저체온|체온.{0,3}(낮|떨어)") to "저체온증 보온",
        Regex("더워|열사병|일사병|어지러.{0,6}더") to "열사병 열탈진 탈수 폭염",
        Regex("뱀") to "뱀 독사 살모사",
        Regex("벌에|벌이|말벌|쏘였|쏘임") to "벌 말벌 벌침 아나필락시스",
        Regex("길.{0,3}잃|조난|헤매|방향.{0,3}(모르|몰라)|어디.{0,3}(인지|지)") to "길 잃음 조난 방향 STOP 위치",
        Regex("마실.{0,3}물|물.{0,3}(없|부족|구)|목말라|갈증") to "물 식수 정수 수원",
        Regex("불.{0,3}(피우|붙이|지피)|라이터|모닥불") to "불 점화 모닥불",
        Regex("잠.{0,3}(잘|자)|텐트|비박|쉘터|대피처") to "쉘터 야영 비박",
        Regex("구조.{0,4}(요청|신호)|살려|도와|신고") to "구조 신호 119 SOS 신고",
        Regex("골절|부러졌|삐었|삔|염좌|뼈") to "골절 부목 염좌",
        Regex("지진|흔들려") to "지진 대피",
        Regex("홍수|침수|물난리|떠내려") to "호우 침수 산사태",
        Regex("산불|불길") to "산불 대피",
        Regex("독버섯|버섯|풀.{0,3}먹|나물") to "독버섯 독초 중독 식량",
        Regex("전쟁|공습|사이렌|핵|방사능") to "민방위 경보 대피소 방사능",
    )

    fun expand(q: String): String {
        val extra = rules.filter { it.first.containsMatchIn(q) }.joinToString(" ") { it.second }
        return if (extra.isEmpty()) q else "$q $extra"
    }
}

/** 위급 키워드 감지. LLM 응답을 기다리지 않고 즉시 해당 프로토콜 카드를 보여준다. */
object Triage {
    data class Alert(val articleId: String, val headline: String)

    private val rules: List<Pair<Regex, Alert>> = listOf(
        Regex("숨.{0,4}(안|못).{0,3}쉬|호흡.{0,3}(없|정지|멈)|심장.{0,4}(멈|정지)|심정지|의식.{0,3}없|쓰러졌|쓰러져|cpr|cardiac") to
            Alert("cpr", "숨을 쉬지 않고 반응이 없다면 즉시 119 + 가슴압박을 시작하세요"),
        Regex("목에.{0,5}걸|음식.{0,4}막|기도.{0,3}막|질식|choking") to
            Alert("choking", "말을 못 하고 숨을 못 쉬면 등 두드리기 5회 → 복부 밀어내기 5회 반복"),
        Regex("피가?.{0,3}(많이|뿜|멈추지)|대량.{0,3}출혈|동맥|절단|bleeding out") to
            Alert("bleeding", "상처를 세게 직접 압박하세요. 멈추지 않는 팔다리 출혈은 지혈대"),
        Regex("아나필락시스|숨.{0,3}가쁘.{0,8}(벌|쏘)|벌.{0,6}(쏘|쏘였).{0,10}(숨|붓|두드러기)") to
            Alert("anaphylaxis", "심한 알레르기 의심: 119, 에피네프린이 있으면 허벅지에 즉시 주사"),
        Regex("익수|물에.{0,4}빠졌|빠져.{0,3}(죽|허우)") to
            Alert("drowning", "던져라·뻗어라·가지 마라. 119(바다 122)"),
        Regex("뇌졸중|한쪽.{0,4}(마비|처짐)|말.{0,3}어눌") to
            Alert("stroke-heart", "FAST 확인 후 즉시 119, 발병 시각을 기록하세요"),
    )

    fun detect(text: String): Alert? {
        val t = text.lowercase()
        return rules.firstOrNull { it.first.containsMatchIn(t) }?.second
    }
}
