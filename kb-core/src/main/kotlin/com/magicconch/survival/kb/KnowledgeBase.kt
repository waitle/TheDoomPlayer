package com.magicconch.survival.kb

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
    private val topicTerms: Map<String, Set<String>> = articles.associate { a ->
        a.id to Tokenizer.tokenize(a.title + " " + a.tags.joinToString(" ")).filterNot { it.startsWith("^") }.toSet()
    }
    private val tagWords: Set<String> = articles.flatMap { it.tags }.map { it.lowercase() }
        .filter { t -> t.length >= 2 && t.any { it.isLetter() } }.toSet()
    /** 문서마다 두 글자 이상인 태그([candidates]). */
    private val spokenTags: Map<String, List<String>> = articles.associate { a ->
        a.id to a.tags.map { it.trim().lowercase() }.filter { t -> t.length >= 2 && t.any { it.isLetter() } }
    }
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
        // 질문의 낱말과 그 희소성은 절마다 같으니 절을 훑기 전에 한 번만 구한다. 더하는 순서는 그대로라 점수도 그대로다.
        val terms = qTerms.distinct()
        val idfs = DoubleArray(terms.size) { idf(terms[it]) }
        val scored = ArrayList<Hit>()
        for (c in chunks) {
            var s = 0.0
            for (i in terms.indices) {
                val tf = c.termFreq[terms[i]] ?: continue
                s += Bm25.term(tf, idfs[i], c.length, avgLen)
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

    /**
     * 판단기가 제목을 읽고 고를 후보 [limit]절. 낱말 점수 순으로 뽑되, 질문이 그 문서의 태그를 말했는데도
     * 그 안에 들지 못한 문서가 있으면 점수가 높은 것부터 [NAMED_SEATS]개까지 한 절씩 넣고, 태그가 맞지 않는 절을 점수가 낮은 것부터 뺀다.
     *
     * 문서가 늘수록 본문 낱말만 겹친 문서가 자리를 채운다. "고산에 올라왔는데 머리가 아프고 토할 것 같아"에
     * 고산병 문서는 7위였고, 증상 낱말이 든 문서 하나를 새로 넣자 8위로 밀려 판단기가 보지도 못했다.
     * 밀려난 문서가 없으면 낱말 점수 순 그대로다.
     *
     * 태그는 두 글자 이상인 것을 통째로 본다(어절이 태그로 시작하거나, 띄어 쓴 태그가 말에 그대로 있다).
     * 조사를 가려내지 않으므로 태그로 시작하는 다른 낱말도 걸린다: "대피소"는 태그 "대피"에, "계곡물"은 "계곡"에 걸려
     * 지진·산불 문서와 길 잃음 문서가 후보에 들어왔다. 후보가 바뀐 5턴이 이런 경우였고, 그 턴들에 붙은 문서는 그대로였다.
     * 제목·태그의 낱말 조각으로 보면 "물", "차"가 든 말마다 정수·화상·차량 침수 문서가 들어와 시험한 91턴 가운데 31턴의 후보가 바뀌었고,
     * "차가 물에 잠기고 있어"에서는 홍수 절이 빠지고 정수 문서가 들어왔다.
     */
    fun candidates(query: String, limit: Int = 7): List<Hit> {
        val ranked = search(query, k = chunks.size, perArticle = 2)
        if (ranked.size <= limit) return ranked
        val said = query.lowercase()
        val words = Tokenizer.words(query)
        fun named(h: Hit) = spokenTags.getValue(h.chunk.article.id).any { tag ->
            if (' ' in tag) tag in said else words.any { it.startsWith(tag) }
        }
        val pool = ranked.take(limit).toMutableList()
        val seated = pool.mapTo(HashSet()) { it.chunk.article.id }
        val left = ranked.drop(limit).filter { named(it) && it.chunk.article.id !in seated }.distinctBy { it.chunk.article.id }
        for (h in left.take(NAMED_SEATS)) {
            val out = pool.indexOfLast { !named(it) }
            if (out < 0) break
            pool.removeAt(out)
            pool += h
        }
        return pool.sortedByDescending { it.score }
    }

    /**
     * AI 대화용 검색. [search] 는 조금이라도 겹치면 돌려주므로 일상 대화에도 무관한 문서가 붙는다.
     * 다음 중 하나를 만족하는 청크만 남기고, 1위보다 크게 뒤처지는 청크는 버린다.
     *  - 동의어 규칙이 발동했다.
     *  - 질문의 핵심어가 그 문서의 제목·태그에 있다("심장마비 같아요"처럼 어미가 붙어도 잡힌다).
     *  - 본문에만 있는 단어라면 질문의 핵심어를 대부분 담고 있다.
     * 응급 질문을 놓치는 쪽이 무관한 문서가 붙는 쪽보다 위험하므로, 애매하면 통과시키고 프롬프트에서 무시하게 한다.
     */
    fun retrieve(query: String, k: Int = 3, perArticle: Int = 2, wholeQuestion: String = query): List<Hit> {
        val synonymFired = Synonyms.matches(query)
        val terms = Tokenizer.keyTerms(query)
        if (!synonymFired && terms.isEmpty()) return emptyList()
        // 말의 일부를 뺀 검색어로 본문 일치율을 재면 "혼자라서 무서워"가 "혼자"만으로 통과한다. 일치율은 원래 말 전체로 잰다.
        val bodyTerms = Tokenizer.keyTerms(wholeQuestion).filter { it.length >= 2 }
        val bodyIdf = bodyTerms.sumOf { idf(it) }
        val realFire = Synonyms.isRealFire(query)
        val passed = search(query, k = chunks.size, perArticle = perArticle).filter { h ->
            if (realFire && h.chunk.article.id == FIRE_STARTING_ARTICLE) return@filter false
            synonymFired ||
                terms.any { it in topicTerms.getValue(h.chunk.article.id) } ||
                (bodyTerms.isNotEmpty() && bodyTerms.filter { it in h.chunk.termFreq }.sumOf { idf(it) } / bodyIdf >= MIN_COVERAGE)
        }
        val top = passed.firstOrNull()?.score ?: return emptyList()
        return passed.takeWhile { it.score >= top * MIN_RELATIVE_SCORE }.take(k)
    }

    /**
     * 이어지는 말이 직전 주제를 벗어나 새 주제를 말하는지("그럼 심장마비는?").
     * 어절이 다른 문서의 태그로 시작하고, 그 태그가 지금 주제 문서에 나오지 않을 때만 새 주제다.
     * 뱀 문서에 나오는 "얼음"을 새 주제로 보면 "그럼 얼음 대도 돼?"에서 뱀 문서의 금지 사항이 빠진다.
     */
    fun leavesTopic(question: String, topic: String): Boolean {
        if (Synonyms.matches(question)) return true
        // "그럼 붕대 감아도 돼?"는 붕대가 아니라 지금 상황에서 해도 되는지를 묻는다.
        if (ASKS_PERMISSION.containsMatchIn(question)) return false
        val text = topicText(topic)
        val words = Tokenizer.words(question)
        return tagWords.any { tag ->
            words.any { it.startsWith(tag) } && tag !in text &&
                !(tag == "아기" && INFANT_TERMS.split(" ").any { it in text })
        }
    }

    /** "비 오면 어떻게 해?"처럼 조건만 말한 질문이 직전 주제 문서에 나오는 것을 묻는지. 조건을 말하는 "~면" 어절은 보지 않는다. */
    fun mentionedInTopic(question: String, topic: String): Boolean {
        val text = topicText(topic)
        val nouns = question.trim().split(Regex("\\s+")).filterNot { it.trimEnd('?', '!', '.').endsWith("면") }.joinToString(" ")
        val terms = Tokenizer.keyTerms(nouns)
        // "그러면?", "그럼 움직이면?"은 조건 말고는 새로 말한 것이 없으니 앞 이야기를 잇는다.
        if (terms.isEmpty()) return REFERS_BACK.containsMatchIn(question)
        return terms.any { term ->
            when {
                term.length == 1 -> Regex("(^|\\s)$term").containsMatchIn(text)
                term == "아기" -> term in text || INFANT_TERMS.split(" ").any { it in text }
                else -> term in text
            }
        }
    }

    /** 함께 검색된 다른 문서는 빼고 1순위 문서만 본다. 다른 문서까지 보면 "쇼크"처럼 주제와 먼 단어도 주제 안으로 잡힌다. */
    private fun topicText(topic: String): String {
        val a = retrieve(topic).firstOrNull()?.chunk?.article ?: return ""
        return (a.title + " " + a.tags.joinToString(" ") + " " + a.body).lowercase()
    }

    /** 이어지는 질문의 근거. 직전 주제의 문서 안에서만 찾되, 질문에 맞는 절("그럼 아기는?" → 영아 절)이 앞에 오게 한다. */
    fun retrieveFollowUp(topic: String, question: String, k: Int = 3): List<Hit> {
        val base = retrieve(topic, k)
        val articleIds = base.map { it.chunk.article.id }.toSet()
        // 문서는 "영아·소아"라고 쓰고 사람은 "아기"라고 묻는다.
        val infant = if (INFANT_QUESTION.containsMatchIn(question)) INFANT_TERMS else ""
        val ranked = search("$topic $question $infant", k = chunks.size).filter { it.chunk.article.id in articleIds }
        return ranked.take(k).ifEmpty { base }
    }

    /** 응급 카드가 뜬 질문에는 검색 결과와 상관없이 그 문서를 근거로 넣는다. */
    fun articleHits(id: String, k: Int = 2): List<Hit> =
        chunks.filter { it.article.id == id }.take(k).map { Hit(it, 0.0) }

    /** 문서 [id] 안에서 [query]에 가장 맞는 절. 겹치는 낱말이 없으면 첫 절이다. */
    fun articleHit(id: String, query: String): Hit? =
        search(query, k = chunks.size).firstOrNull { it.chunk.article.id == id } ?: articleHits(id, 1).firstOrNull()

    /**
     * 문서 [id]의 절을 [query]에 맞는 순서로, 겹치는 낱말이 없는 절은 문서에 적힌 순서로 뒤에 붙여 [k]개까지.
     * 절차("해야 할 일")와 금지("하지 말 것")는 서로 다른 절에 있어서, 낱말이 겹친 절만 붙이면 한쪽이 빠진 채 답하게 된다.
     */
    fun sections(id: String, query: String, k: Int = 3): List<Hit> {
        val ranked = search(query, k = chunks.size, perArticle = chunks.size).filter { it.chunk.article.id == id }
        val rest = chunks.filter { c -> c.article.id == id && ranked.none { it.chunk === c } }.map { Hit(it, 0.0) }
        return (ranked + rest).take(k)
    }

    /** 색인에 없는 단어는 df=0 이라 값이 가장 크다. 덕분에 문서에 없는 단어가 많은 질문은 [retrieve] 를 통과하지 못한다. */
    private fun idf(term: String): Double = Bm25.idf(chunks.size, docFreq[term] ?: 0)

    /** 제목/태그 기반의 문서 단위 검색(라이브러리 화면용). */
    fun searchArticles(query: String): List<Article> {
        if (query.isBlank()) return articles
        val seen = LinkedHashSet<String>()
        search(query, k = 30, perArticle = 1).forEach { seen += it.chunk.article.id }
        return seen.mapNotNull { byId[it] }
    }

    companion object {
        /** 본문에만 있는 단어로 통과하려면 질문 핵심어의 idf 합 중 이 비율 이상이 청크에 있어야 한다. 자료 팩도 같은 기준을 쓴다. */
        internal const val MIN_COVERAGE = 0.6
        /** 1위 점수의 이 비율 아래로 뒤처진 청크는 버린다. */
        internal const val MIN_RELATIVE_SCORE = 0.4
        /** 낱말 점수로는 후보에 들지 못했지만 질문이 태그를 말해서 자리를 주는 문서 수([candidates]). */
        internal const val NAMED_SEATS = 2
        /** `## ` 제목이 나오기 전 글의 절 이름. */
        const val DEFAULT_HEADING = "개요"
        private const val FIRE_STARTING_ARTICLE = "fire"
        private const val INFANT_TERMS = "영아 소아"
        private val INFANT_QUESTION = Regex("아기|애기|갓난")
        private val ASKS_PERMISSION = Regex("도\\s?(돼|되나|될까|괜찮)")
        private val REFERS_BACK = Regex("^\\s*(그럼|그러면)")

        fun fromTexts(texts: List<String>): KnowledgeBase {
            val articles = texts.flatMap { parse(it) }
            return KnowledgeBase(articles, articles.flatMap { chunkify(it) })
        }

        fun parse(text: String): List<Article> {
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

        /** 문서를 `## ` 제목 단위로 자른다. 팩 빌드도 같은 규칙으로 잘라야 내장 가이드와 같은 입자가 된다. */
        fun chunkify(a: Article): List<Chunk> {
            val parts = ArrayList<Pair<String, String>>()
            var heading = DEFAULT_HEADING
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
            if (parts.isEmpty()) parts += DEFAULT_HEADING to a.body
            return parts.map { (h, t) ->
                val toks = Tokenizer.tokenize(Indexing.text(a.title, a.tags, h, t))
                Chunk(a, h, t, Indexing.termFreq(toks), toks.size.coerceAtLeast(1))
            }
        }
    }
}

object Tokenizer {
    private fun isHangul(c: Char) = c in '가'..'힣'

    /** 말투·의문사 어절의 앞부분. 주제를 말해 주지 않으므로 관련성 판단에서 뺀다. */
    private val conversational = setOf(
        "어떻", "자세", "설명", "해줘", "말해", "알려", "주세", "오늘", "지금", "무엇", "뭐야", "뭔가", "누구",
        "있어", "없어", "있나", "없나", "그게", "그건", "그거", "그런", "그럼", "거야", "하는", "하지", "하나", "할까",
        "도와", "핵심", "간단", "요약", "잠시", "잠깐", "같아", "해요", "돼요", "나요", "해야", "너무", "많이", "제발", "정말", "진짜",
        "많", "안", "못", "돼", "뭐", "뭘", "왜", "더", "또", "좀", "너", "나", "해", "수",
    )
    private val wordSplit = Regex("[^\\p{L}\\p{N}]+")
    private val oneCharNoun = Regex("^([가-힣])(이|가|을|를|은|는|도|에|에서|로|으로|한테|에게)$")

    /**
     * 질문의 어절마다 앞 2글자(어간)를 뽑는다. 뒤쪽 2-gram 은 조사·어미("기에", "렸어")라 문서에 없어도 주제와 무관하다.
     * "팔이", "개한테"처럼 한 글자 명사에 조사가 붙은 어절은 명사만 남긴다.
     */
    fun words(text: String): List<String> = text.lowercase().split(wordSplit).filter { it.isNotEmpty() }

    fun keyTerms(text: String): List<String> =
        text.split(wordSplit)
            .mapNotNull { word ->
                oneCharNoun.find(word)?.groupValues?.get(1) ?: tokenize(word).firstOrNull { !it.startsWith("^") }
            }
            .filter { it !in conversational }
            .distinct()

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
    /** 불을 피우려는 게 아니라 불이 난 상황. "이불", "불량", "모닥불이 붙었어", "불이 안 붙어"는 걸리지 않아야 한다. */
    private val REAL_FIRE = Regex(
        "(^|\\s|에)불[이을]?(\\s.{0,4})?(났|나서|나요|나면|번지|번져|번졌)|(^|\\s|에)불[이을]?\\s?(옮겨\\s?)?붙(었|으면|고)" +
            "|(^|\\s|에)불[이]?\\s?꺼지지|(^|\\s|에)불이(\\s.{0,3})?(커|안 ?꺼|안 ?잡|못 ?잡|올라)|(^|\\s|에)불[을]?\\s?(안 ?꺼|못 ?꺼|못 ?끄|못 ?잡)" +
            "|불타|불바다|불꽃이?\\s?튀|기름불|화재"
    )

    fun isRealFire(q: String): Boolean = REAL_FIRE.containsMatchIn(q) || MultiKeywords.isRealFire(q)

    /** 어절 시작을 앞에 붙여 쓴다. "특강에 빠졌어", "선물에 빠졌어"가 익수로 잡히면 안 된다. */
    const val WATER_BODY = "(물|우물|강물|바닷물|계곡물|호수물|냇물|바다|강|한강|낙동강|금강|섬진강|계곡|호수|저수지|연못|수영장)"

    /** 신체 부위가 있어야 처짐으로 본다. "커튼 한쪽이 처졌어"는 뇌졸중이 아니다. */
    const val ONE_SIDE_WEAK = "한쪽.{0,4}마비|한쪽.{0,2}(얼굴|입|팔|다리|몸).{0,4}(처짐|처졌|처져)|(얼굴|입|팔|다리|몸).{0,4}한쪽.{0,4}(처짐|처졌|처져)"

    private val rules: List<Pair<Regex, String>> = listOf(
        Regex("숨.{0,4}(안|못).{0,3}쉬|호흡.{0,3}(없|정지|멈)|심장.{0,4}(멈|정지)|의식.{0,3}(없|잃)|정신.{0,3}잃|맥박.{0,3}없|쓰러(졌|져|지)") to "심정지 심폐소생술 CPR 가슴압박 AED",
        Regex("(^|\\s)$WATER_BODY\\s?에.{0,6}빠") to "익수 구조",
        Regex("$ONE_SIDE_WEAK|말.{0,3}어눌") to "뇌졸중 FAST 마비",
        Regex("머리.{0,3}(다치|다쳤|부딪|박았|아파|아프)") to "머리 손상 뇌진탕 척추",
        Regex("가슴.{0,5}(아프|아파|답답|조여|쥐어)|흉통") to "가슴통증 흉통 심근경색 협심증",
        Regex("목에.{0,5}걸|캑캑|음식.{0,4}막|질식|숨.{0,3}막") to "기도폐쇄 질식 하임리히",
        Regex("(?<![커시카])피[가를도]\\s?.{0,6}(나|났|난|흘|많이|뿜|철철|줄줄|안 ?멈|멈추|멈춰)|(?<![커시카])피는\\s?.{0,4}(흘|멈추|멈춰)|(?<![커시카])피(\\s.{0,6})?(나와|흘|많이|뿜|철철|줄줄|안 ?멈|멈추|멈춰)|(?<![커시카꽃])(?<!(꽃이|꽃은|꽃|담배|언제|단풍|단풍이)\\s)피(\\s좀)?\\s?(나요|나는|나고|났|나면|나서|난다|나네|나와|나[\\s?!.]*$)|피[를]?\\s?토|토혈|피범벅|출혈|베였|베임|찔렸|찢어|칼에|잘렸") to "출혈 지혈 상처 지혈대",
        Regex("데였|데었|화상|뜨거운.{0,3}(물|기름)|(?<!이)불에") to "화상 데임",
        Regex("추워|춥|덜덜|떨려|얼어|저체온|체온.{0,3}(낮|떨어)") to "저체온증 보온",
        Regex("더워|열사병|일사병|어지러.{0,6}더") to "열사병 열탈진 탈수 폭염",
        Regex("뱀") to "뱀 독사 살모사",
        Regex("(^|\\s)벌(에|이|한테|에게)\\s?(쏘|물)|말벌|쏘였|쏘임|쏘여|쏘이") to "벌 말벌 벌침 아나필락시스",
        Regex("(개|고양이|동물|멧돼지|곰|쥐).{0,3}물(렸|리)") to "동물 물림 광견병",
        Regex("길.{0,3}잃|조난|헤매|방향.{0,3}(모르|몰라)|여기.{0,3}어디|어디지|어딘지|어디.{0,6}(모르|몰라)") to "길 잃음 조난 방향 STOP 위치",
        // "지금 내려갈까 아니면 여기서 밤을 보낼까?"는 길 찾는 법이 아니라 갈지 머물지를 묻는다. 그 기준은 생존 우선순위 문서의 "머물까, 움직일까"에 있다.
        Regex(
            "(내려갈까|걸어갈까|움직일까|이동할까|출발할까|나갈까|내려가야|걸어가야|움직여야|이동해야).{0,14}(있을까|있어야|머물|밤을|기다릴까|기다려야|버틸까)" +
                "|(있을까|있어야|머물까|머물러야|기다릴까|기다려야).{0,14}(내려갈까|걸어갈까|움직일까|이동할까|나갈까|내려가야|걸어가야|움직여야)",
        ) to "머물까 움직일까 생존 우선순위 STOP",
        Regex("(마실|먹을)\\s?물|(^|\\s)물[이을도은]?\\s?(없|부족|구해|구하|구할|떨어)|목말라|갈증") to "물 식수 정수 수원",
        // "계곡물 그냥 마셔도 돼?"는 한 어절이라 "계곡"만 걸려 길 잃음 문서로 갔다. 물에 빠진 것("계곡물에")은 익수 규칙이 맡는다.
        // "그냥"이나 "끓여"가 없는 "물 마셔도 돼?"는 넣지 않는다. 뱀에 물린 사람의 "그럼 물 마셔도 돼?"는 정수가 아니라 지금 몸에 괜찮은지를 묻는다.
        Regex("(계곡물|강물|냇물|빗물|개울물|시냇물|호수물|우물물|고인\\s?물|흙탕물)(?!\\s?에)|(^|\\s)물[을은이]?\\s?(그냥\\s?(마셔|마시)|끓여|끓이)") to "물 정수 끓이기 소독 식수",
        // "물 없이 며칠이나 버틸 수 있어?"는 물 찾는 법이 아니라 한계를 묻는다. 그 값은 생존 우선순위 문서의 "3의 법칙"에 있다.
        Regex("(물|음식|식량|밥|공기|숨).{0,4}(없이|안 ?(먹|마시)고|못 ?(먹|마시)고).{0,8}(며칠|몇 ?(일|시간|주)|얼마나|언제까지)|(며칠|몇 ?일|얼마나).{0,6}(굶|안 ?먹|못 ?먹|안 ?마시|못 ?마시)") to "3의 법칙 생존 우선순위 한계",
        Regex("(^|\\s)불[을]?\\s?(피우|피워|붙이|지피)|라이터|모닥불") to "불 점화 모닥불",
        Regex("(^|\\s)잠[을]?\\s?(잘|자야)|어디서 자|텐트|비박|쉘터|대피처") to "쉘터 야영 비박",
        Regex("구조.{0,4}(요청|신호)|살려|도와\\s?(줘|주|달)|신고") to "구조 신호 119 SOS 신고",
        Regex("골절|부러(졌|진|지)|삐었|삔|염좌|뼈[가를에]|뼈.{0,3}(부러|다쳤|아파|나갔)") to "골절 부목 염좌",
        Regex("지진|(땅|건물).{0,3}흔들|무너(졌|져)") to "지진 대피",
        Regex("홍수|침수|물난리|떠내려|물이?\\s?차올") to "호우 침수 산사태",
        REAL_FIRE to "화재 대피 소화기 연기",
        Regex("접질") to "염좌 골절 부목",
        Regex("어지러|어지럽|현기증") to "어지러움 열탈진 탈수 저혈당",
        Regex("숨\\s?쉬기.{0,3}(힘들|어려)|숨[이을]?\\s?(가빠|가쁘)|호흡.{0,3}곤란") to "호흡곤란",
        Regex("양수|진통.{0,3}(시작|와)") to "분만 출산 임산부",
        Regex("농약|독.{0,2}(마셨|먹)") to "중독 독극물",
        Regex("산불|불길") to "산불 대피",
        Regex("독버섯|버섯|풀.{0,3}먹|나물") to "독버섯 독초 중독 식량",
        Regex("전쟁|공습|사이렌|핵[이을]?\\s?(폭탄|무기|공격|전쟁|미사일|폭발|터|떨어)|방사능|원전") to "민방위 경보 대피소 방사능",
    )

    fun matches(q: String): Boolean = rules.any { it.first.containsMatchIn(q) } || MultiKeywords.matches(q)

    fun expand(q: String): String {
        val extra = (rules.filter { it.first.containsMatchIn(q) }.map { it.second } + MultiKeywords.expansion(q))
            .filter { it.isNotEmpty() }.joinToString(" ")
        return if (extra.isEmpty()) q else "$q $extra"
    }
}

/**
 * 대화 한 턴의 근거를 고른다. 응급 카드 문서 > 새 주제 > 이어지는 질문의 직전 주제 순이다.
 * 이어지는 질문을 단독으로 검색하면 우연히 다른 응급 문서가 걸려, 그 문서의 수치가 근거로 쓰일 수 있다.
 */
class ChatRetriever(private val kb: KnowledgeBase) {
    private var topic: String? = null
    /** 직전 턴에 실제로 검색한 글. 이어지는 질문이면 앞 주제가 합쳐져 있다. 자료 팩 검색이 같은 글을 쓴다. */
    var lastSearchText: String? = null
        private set

    /**
     * 사용자가 처해 있는 상황과 그 기준 문서. 곤란한 사정을 처음 알린 턴이나 응급 카드가 뜬 턴에 잡힌다.
     * 주제([topic])는 턴마다 바뀌어도 상황은 남는다. "뱀한테 물렸어" 다음의 "신호가 안 잡혀. 걸어 내려가도 돼?"는
     * 연락 문서를 찾지만, 걸어도 되는지는 뱀 문서가 답한다. 그래서 상황이 이어지는 동안에는 그 문서를 근거에서 빼지 않는다.
     */
    private class Situation(val articleId: String, val alert: Triage.Alert?) {
        /** 기준 문서가 스스로 걸리지 않은 턴이 몇 번 이어졌는지. 대화가 그 일에서 멀어졌다는 뜻이다. */
        var away = 0
    }

    private var situation: Situation? = null

    /**
     * 이어지고 있는 응급 상황의 카드. 응급 카드가 뜬 턴에 잡히고, 사용자가 그 상황을 이어 말하는 턴에만 값이 있다.
     * "친구 다리에서 피가 철철 나" 다음의 "눌렀는데도 안 멈춰"에는 응급 낱말이 없지만 같은 응급이다.
     */
    var ongoing: Triage.Alert? = null
        private set

    /**
     * 아직 떠나지 않은 응급 상황의 카드. [ongoing]과 달리 이번 턴이 그 응급을 이어 말하지 않았어도 값이 있다
     * ("집에서 가스 냄새가 나" 다음의 "알았어 고마워"). 대화가 그 응급을 떠나면(기준 문서를 떠난 턴이 넷) null 이다.
     * 대꾸에 답하는 쪽이 앞에 응급이 있었고 끝났다는 말이 없었다는 것을 알 수 있게 한다.
     */
    var standing: Triage.Alert? = null
        private set

    /**
     * 이번 턴이 이어 말한 상황의 기준 문서. 없으면 null.
     * 근거를 다시 고르는 쪽([candidates]를 읽는 판단기)이 이 문서를 빼지 않게 알려 준다.
     */
    var anchored: String? = null
        private set

    /**
     * 직전 턴에 실제로 근거로 붙은 문서의 id([used]가 받은 것). 이 대화가 이미 읽고 있는 문서다.
     * 근거를 다시 고르는 쪽이 이 문서를 새로 붙는 문서와 다르게 다룬다(이번 말만 보고 빼지 않는다).
     */
    var inUse: Set<String> = emptySet()
        private set

    /** 직전 [retrieve]가 상황의 기준 문서를 새로 잡았는지. */
    private var fresh = false

    /**
     * 턴을 조립한 뒤에 부른다: 이번 턴에 근거로 붙인 문서([attached])와, 낱말 규칙은 통과했지만 판단기가 맞지 않는다고 뺀 문서([dismissed]).
     *
     * 상황의 기준 문서는 [retrieve]가 낱말이 가장 많이 겹친 문서로 잡는다. 판단기가 그 문서를 엉뚱하다고 뺐는데도 기준으로 남겨 두면
     * 다음 턴부터 이어 말하는 상황의 문서로 근거에 다시 끼워진다("지하철이 터널 안에서 멈췄어"에 걸린 지하 침수 문서).
     * 그래서 이번 턴에 새로 잡힌 기준이 뺀 문서면 실제로 붙인 문서로 바꾸고, 붙인 것이 없으면 기준을 두지 않는다.
     * 앞 턴에서 이미 쓰인 기준과 응급 카드가 가리킨 문서는 건드리지 않는다.
     */
    fun used(attached: Collection<String>, dismissed: Collection<String> = emptyList()) {
        inUse = attached.toSet()
        val now = situation
        if (fresh && now != null && now.alert == null && now.articleId in dismissed) {
            // 자료 팩의 문서는 기준으로 삼지 않는다. 기준 문서의 절은 내장 가이드에서 꺼낸다.
            situation = attached.firstOrNull { kb.article(it) != null }?.let { Situation(it, null) }
        }
        fresh = false
    }

    /**
     * [limit] 은 붙일 근거 문서 수의 상한이다. 절전으로 줄어도 응급 카드가 뜬 질문은 3개 아래로 내리지 않는다.
     * [link]는 이번 말이 앞 대화와 어떻게 이어지는지다. 낱말 색인만으로는 알 수 없어 부르는 쪽이 알려 준다.
     */
    fun retrieve(question: String, alert: Triage.Alert?, limit: Int = 3, link: Continuity = Continuity.NONE): List<Hit> {
        val previous = topic
        // 응급 카드가 뜬 턴은 새 상황이다. 이어지는 질문으로 처리하면 다음 턴까지 앞 주제가 남는다.
        val stays = previous != null && alert == null && !kb.leavesTopic(question, previous)
        var follows = previous != null && stays && link.carry == null &&
            if (FollowUp.isConditional(question)) kb.mentionedInTopic(question, previous) else FollowUp.detect(question)
        // 사정을 덧붙인 말("성냥도 없어. 다른 방법 없어?")은 그 말만으로는 무엇에 대한 것인지 알 수 없어 우연히 겹친 문서가 걸린다.
        val adds = previous != null && stays && !follows && link.adds && link.carry == null
        val asked = when {
            // 되물음에 답한 말("타이레놀이야")은 되묻게 만든 앞 질문("이 약 먹어도 돼?")과 합쳐야 찾을 것이 생긴다.
            link.carry != null -> "${link.carry} $question"
            adds -> "$previous $question"
            else -> question
        }
        var hits = if (previous != null && follows) {
            lastSearchText = "$previous $question"
            kb.retrieveFollowUp(previous, question, k = limit)
        } else {
            val searchText = Feelings.strip(asked)
            lastSearchText = searchText
            kb.retrieve(searchText, k = limit, wholeQuestion = asked).also {
                topic = when {
                    // 제목은 카드 문서를 1순위로 고정하고, 질문은 동의어로 핵심 절("직접 압박")과 함께 일어난 응급을 찾는다.
                    alert != null -> "${kb.article(alert.articleId)?.title.orEmpty()} $question"
                    // 덧붙인 말이 쌓여 주제가 길어지지 않게, 주제는 처음 것 그대로 둔다.
                    adds -> previous
                    // 응급 상황 중에 "무서워요"라고 해도 상황은 끝나지 않았으니, 다음 "그럼 어떻게 해?"를 위해 주제를 남긴다.
                    it.isEmpty() -> if (Feelings.present(question)) previous else null
                    else -> searchText
                }
            }
        }
        // 스스로는 문서를 찾지 못했지만 앞 상황을 이어 말했다("눌렀는데도 안 멈춰"). 앞 주제의 문서에서 찾는다.
        if (previous != null && stays && !follows && hits.isEmpty() && link.continues) {
            follows = true
            topic = previous
            lastSearchText = "$previous $question"
            hits = kb.retrieveFollowUp(previous, question, k = limit)
        }

        val held = situation
        // 상황을 이어 말한 턴: 앞 주제를 이었거나, 사정을 알리거나 결정을 바랐다. 마음만 말한 턴("무서워")은 위로가 먼저라 붙이지 않는다.
        // 응급 카드의 상황이 이어지는 동안에는 한 일만 알린 말("창문은 열었어")도 그 응급을 이어 말한 것이다. 인사와 대꾸는 아니다([Continuity.says]).
        val attached = held != null && alert == null && (follows || link.continues || (held.alert != null && link.says))
        val own = held != null && hits.any { it.chunk.article.id == held.articleId }
        situation = when {
            alert != null -> Situation(alert.articleId, alert)
            held == null || (!own && ++held.away >= SITUATION_AWAY_TURNS) ->
                hits.firstOrNull()?.takeIf { link.trouble }?.let { Situation(it.chunk.article.id, null) }
            else -> held.also { if (own) it.away = 0 }
        }
        fresh = situation != null && situation !== held
        ongoing = alert ?: held?.alert.takeIf { attached && situation === held }
        standing = situation?.alert
        anchored = held?.articleId.takeIf { attached && situation === held }

        if (alert != null) {
            // 함께 일어난 다른 응급 문서("숨을 안 쉬고 피가 나요")가 밀려나지 않도록 다른 문서를 먼저 채운다.
            val (same, others) = hits.partition { it.chunk.article.id == alert.articleId }
            return (kb.articleHits(alert.articleId) + others + same).distinctBy { it.chunk }.take(limit.coerceAtLeast(3))
        }
        if (held == null || !attached || situation !== held) return hits
        // 이어지는 응급에는 카드 문서의 앞 절(핵심 조치)이 빠지지 않게 한다.
        if (held.alert != null) {
            val room = limit.coerceAtLeast(3)
            val all = (hits + kb.articleHits(held.articleId)).distinctBy { it.chunk }
            // 이번 말이 찾은 문서가 자리를 다 채워도 카드 문서의 첫 절은 남긴다. 뒤에 붙이기만 했을 때는
            // "밸브가 어디 있는지 모르겠어"가 찾은 문서 셋(생존 우선순위 둘, 길 잃음)에 가스 누출 문서가 밀려 빠졌다.
            return if (all.take(room).any { it.chunk.article.id == held.articleId }) all.take(room)
            else all.take(room - 1) + kb.articleHits(held.articleId, 1)
        }
        if (own) return hits
        // 이번 말이 찾은 문서 사이에 상황의 기준 문서를 한 절 끼운다. 자리는 늘리지 않는다.
        val anchor = kb.articleHit(held.articleId, question) ?: return hits
        return (hits.take(1) + anchor + hits.drop(1)).take(limit.coerceAtLeast(2))
    }

    /**
     * 직전 [retrieve]가 쓴 글로, 낱말 규칙을 거치지 않고 넓게 찾는다. 판단기가 제목을 읽고 고를 후보다.
     * 규칙을 통과하지 못한 문서도 들어 있으므로 판단 없이 근거로 쓰면 안 된다.
     */
    fun candidates(limit: Int = 7): List<Hit> =
        lastSearchText?.takeIf { it.isNotBlank() }?.let { kb.candidates(it, limit) }.orEmpty()

    /**
     * 문서 [articleId]의 절을 직전 [retrieve]가 쓴 글에 맞는 순서로 [limit]개까지([KnowledgeBase.sections]).
     * 근거가 한 문서로 정해졌을 때 그 문서의 나머지 절을 채우는 데 쓴다. 내장 가이드에 없는 문서면 비어 있다.
     */
    fun sections(articleId: String, limit: Int = 3): List<Hit> =
        kb.sections(articleId, lastSearchText.orEmpty(), limit)

    fun reset() {
        topic = null; lastSearchText = null; ongoing = null; anchored = null; situation = null
        inUse = emptySet(); fresh = false
    }

    private companion object {
        /** 기준 문서가 스스로 걸리지 않는 턴이 이만큼 이어지면 그 상황에서 벗어난 것으로 본다. */
        const val SITUATION_AWAY_TURNS = 4
    }
}

/**
 * 이번 말이 앞 대화와 어떻게 이어지는지. 검색기는 낱말만 보므로 말의 구실(사정을 알림, 결정을 바람, 되물음에 답함)은
 * 부르는 쪽([com.magicconch.survival.agent.AgentTurn.link])이 읽어서 알려 준다.
 */
data class Continuity(
    /** 앞 상황을 이어 말했다: 사정을 알리는 말("눌렀는데도 안 멈춰")이나 결정을 바라는 물음("그래도 돼?"). */
    val continues: Boolean = false,
    /** 곤란한 사정을 알렸다. 문서가 걸리면 그 문서가 상황의 기준이 된다. */
    val trouble: Boolean = false,
    /** 없는 것·안 되는 것·해 본 것을 덧붙였다("성냥도 없어"). 앞 주제와 합쳐서 찾는다. */
    val adds: Boolean = false,
    /** 앞 답이 되물었고 이번 말이 그 답일 때, 되묻게 만든 앞 질문. 둘을 합쳐서 찾는다. */
    val carry: String? = null,
    /**
     * 묻지 않았고 인사·대꾸·마음도 아닌 말을 했다("창문은 열었어", "다 했어", "점검원이 왔어").
     * 응급 카드의 상황이 이어지는 동안에만 그 응급을 이어 말한 것으로 본다. 다른 대화에서는 쓰지 않는다.
     */
    val says: Boolean = false,
) {
    companion object {
        val NONE = Continuity()
    }
}
