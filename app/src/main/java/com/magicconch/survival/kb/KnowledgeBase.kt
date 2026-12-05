package com.magicconch.survival.kb

import android.content.Context; import kotlin.math.ln

data class Article(val id: String, val title: String, val category: String, val tags: List<String>, val emergency: Boolean, val body: String)
data class Chunk(val article: Article, val heading: String, val text: String, internal val termFreq: Map<String, Int>, internal val length: Int)
data class Hit(val chunk: Chunk, val score: Double)

/** 오프라인 지식베이스: assets/kb 아래 .md 를 메모리 BM25(K1=1.2, B=0.75)로 색인. 한국어는 어절 2-gram(+첫 글자). */
class KnowledgeBase private constructor(val articles: List<Article>, private val chunks: List<Chunk>) {
    private val byId = articles.associateBy { it.id }
    private val docFreq = HashMap<String, Int>().also { df -> chunks.forEach { c -> c.termFreq.keys.forEach { df.merge(it, 1, Int::plus) } } }
    private val avgLen = chunks.map { it.length }.average().takeIf { !it.isNaN() } ?: 1.0
    val categories: List<String> get() = articles.map { it.category }.distinct()
    fun article(id: String): Article? = byId[id]

    /** 상위 [k]개 청크. 같은 문서의 청크는 [perArticle]개까지. */
    fun search(query: String, k: Int = 4, perArticle: Int = 2): List<Hit> {
        val qTerms = Tokenizer.tokenize(Synonyms.expand(query)).distinct()
        val n = chunks.size.toDouble()
        val perCount = HashMap<String, Int>()
        return chunks.mapNotNull { c ->
            qTerms.sumOf { t ->
                val tf = c.termFreq[t] ?: return@sumOf 0.0
                val df = docFreq[t] ?: return@sumOf 0.0
                ln(1 + (n - df + 0.5) / (df + 0.5)) * (tf * 2.2) / (tf + 1.2 * (0.25 + 0.75 * c.length / avgLen))
            }.takeIf { it > 0 }?.let { Hit(c, it) }
        }.sortedByDescending { it.score }.filter { perCount.merge(it.chunk.article.id, 1, Int::plus)!! <= perArticle }.take(k)
    }

    fun searchArticles(query: String): List<Article> = if (query.isBlank()) articles else search(query, k = 30, perArticle = 1).map { it.chunk.article }

    companion object {
        fun load(context: Context): KnowledgeBase {
            val articles = context.assets.list("kb").orEmpty().filter { it.endsWith(".md") }.sorted()
                .flatMap { f -> parse(context.assets.open("kb/$f").bufferedReader().use { it.readText() }) }
            return KnowledgeBase(articles, articles.flatMap { chunkify(it) })
        }

        /** [at] 으로 시작하는 줄마다 (헤더에서 [marker]를 뺀 것, 본문)으로 나눈다. 첫 헤더 앞부분은 헤더가 null. */
        private fun sections(text: String, marker: String, at: String = marker) = text.replace("\r\n", "\n").split(Regex("(?m)^(?=$at)"))
            .map { s -> if (s.startsWith(marker)) s.substringBefore('\n').removePrefix(marker).trim() to s.substringAfter('\n', "") else null to s }

        /** `@category 분류` 와 `@@ id | 제목 | 태그,.. | 응급(1)` 헤더로 문서를 나눈다. */
        internal fun parse(text: String): List<Article> {
            var category = "기타"
            return sections(text, "@", "@category |@@ ").mapNotNull { (head, body) ->
                if (head?.startsWith("category ") == true) category = head.removePrefix("category ").trim()
                val p = head?.takeIf { it.startsWith("@ ") }?.removePrefix("@ ")?.split("|")?.map { it.trim() } ?: return@mapNotNull null
                Article(p[0], p.getOrElse(1) { p[0] }, category, p.getOrElse(2) { "" }.split(",").map { it.trim() }.filter { it.isNotEmpty() }, p.getOrNull(3) == "1", body.trim())
            }
        }

        private fun chunkify(a: Article): List<Chunk> {
            val boost = "${a.title} ${a.tags.joinToString(" ")} ".repeat(3) // 제목·태그 3배 가중
            return sections(a.body, "## ").mapNotNull { (h, t) -> t.trim().takeIf { it.isNotEmpty() }?.let { (h ?: "개요") to it } }
                .ifEmpty { listOf("개요" to a.body) }
                .map { (h, t) -> Tokenizer.tokenize("$boost$h $t").let { Chunk(a, h, t, it.groupingBy { w -> w }.eachCount(), it.size.coerceAtLeast(1)) } }
        }
    }
}

object Tokenizer {
    /** 한글 어절은 '^첫글자' + 2-gram(한 글자면 그 글자), 그 외는 2자 이상 단어 그대로. */
    fun tokenize(text: String): List<String> = text.split(Regex("[^\\p{L}\\p{Nd}]+")).flatMap { raw ->
        val w = raw.lowercase()
        val h = w.filter { it in '가'..'힣' }
        if (h.isNotEmpty()) listOf("^" + h[0]) + (if (h.length == 1) listOf(h) else h.windowed(2)) else listOfNotNull(w.takeIf { it.length >= 2 })
    }
}

/** Synonyms·Triage 가 함께 쓰는 위급 표현 패턴. */
private const val CARDIAC = "숨.{0,4}(안|못).{0,3}쉬|호흡.{0,3}(없|정지|멈)|심장.{0,4}(멈|정지)|의식.{0,3}없|쓰러졌|쓰러져"
private const val CHOKING = "목에.{0,5}걸|음식.{0,4}막|질식"

/** 구어체 표현을 문서 용어로 보강. "숨 안 쉬어요" 같은 질의도 CPR 문서로 이어지게 한다. */
object Synonyms {
    private val rules = listOf(
        CARDIAC to "심정지 심폐소생술 CPR 가슴압박 AED",
        "$CHOKING|캑캑|숨.{0,3}막" to "기도폐쇄 질식 하임리히",
        "피.{0,3}(나|난|흘|멈추지)|출혈|베였|베임|찔렸|찢어|칼에" to "출혈 지혈 상처 지혈대",
        "데였|화상|뜨거운.{0,3}(물|기름)|불에" to "화상 데임",
        "추워|떨려|얼어|저체온|체온.{0,3}(낮|떨어)" to "저체온증 보온",
        "더워|열사병|일사병|어지러.{0,6}더" to "열사병 열탈진 탈수 폭염",
        "뱀" to "뱀 독사 살모사",
        "벌에|벌이|말벌|쏘였|쏘임" to "벌 말벌 벌침 아나필락시스",
        "길.{0,3}잃|조난|헤매|방향.{0,3}(모르|몰라)|어디.{0,3}(인지|지)" to "길 잃음 조난 방향 STOP 위치",
        "마실.{0,3}물|물.{0,3}(없|부족|구)|목말라|갈증" to "물 식수 정수 수원",
        "불.{0,3}(피우|붙이|지피)|라이터|모닥불" to "불 점화 모닥불",
        "잠.{0,3}(잘|자)|텐트|비박|쉘터|대피처" to "쉘터 야영 비박",
        "구조.{0,4}(요청|신호)|살려|도와|신고" to "구조 신호 119 SOS 신고",
        "골절|부러졌|삐었|삔|염좌|뼈" to "골절 부목 염좌",
        "지진|흔들려" to "지진 대피",
        "홍수|침수|물난리|떠내려" to "호우 침수 산사태",
        "산불|불길" to "산불 대피",
        "독버섯|버섯|풀.{0,3}먹|나물" to "독버섯 독초 중독 식량",
        "전쟁|공습|사이렌|핵|방사능" to "민방위 경보 대피소 방사능",
    ).map { (re, words) -> Regex(re) to words }

    fun expand(q: String): String = (listOf(q) + rules.filter { it.first.containsMatchIn(q) }.map { it.second }).joinToString(" ")
}

/** 위급 키워드 감지. LLM 응답을 기다리지 않고 즉시 해당 프로토콜 카드를 보여준다. */
object Triage {
    data class Alert(val articleId: String, val headline: String)
    private val rules = listOf(
        "$CARDIAC|심정지|cpr|cardiac" to Alert("cpr", "숨을 쉬지 않고 반응이 없다면 즉시 119 + 가슴압박을 시작하세요"),
        "$CHOKING|기도.{0,3}막|choking" to Alert("choking", "말을 못 하고 숨을 못 쉬면 등 두드리기 5회 → 복부 밀어내기 5회 반복"),
        "피가?.{0,3}(많이|뿜|멈추지)|대량.{0,3}출혈|동맥|절단|bleeding out" to Alert("bleeding", "상처를 세게 직접 압박하세요. 멈추지 않는 팔다리 출혈은 지혈대"),
        "아나필락시스|숨.{0,3}가쁘.{0,8}(벌|쏘)|벌.{0,6}(쏘|쏘였).{0,10}(숨|붓|두드러기)" to Alert("anaphylaxis", "심한 알레르기 의심: 119, 에피네프린이 있으면 허벅지에 즉시 주사"),
        "익수|물에.{0,4}빠졌|빠져.{0,3}(죽|허우)" to Alert("drowning", "던져라·뻗어라·가지 마라. 119(바다 122)"),
        "뇌졸중|한쪽.{0,4}(마비|처짐)|말.{0,3}어눌" to Alert("stroke-heart", "FAST 확인 후 즉시 119, 발병 시각을 기록하세요"),
    ).map { (re, alert) -> Regex(re) to alert }

    fun detect(text: String): Alert? = text.lowercase().let { t -> rules.firstOrNull { it.first.containsMatchIn(t) }?.second }
}
