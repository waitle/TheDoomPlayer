package com.magicconch.survival.kb.pack

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL
import com.github.luben.zstd.Zstd
import com.magicconch.survival.kb.Article
import com.magicconch.survival.kb.Bm25
import com.magicconch.survival.kb.Chunk
import com.magicconch.survival.kb.Hit
import com.magicconch.survival.kb.Indexing
import com.magicconch.survival.kb.KnowledgeBase
import com.magicconch.survival.kb.Synonyms
import com.magicconch.survival.kb.Tokenizer
import java.util.TreeMap

/** 질의 하나를 여러 팩에서 같은 방식으로 풀어 쓰기 위해 한 번만 토큰화한 것. */
class PackQuery(val query: String, val wholeQuestion: String = query) {
    private val expanded = Synonyms.expand(query)
    /** 정확한 BM25 재채점에 쓰는 토큰(동의어 보강 포함). [KnowledgeBase.search] 와 같다. */
    val tokens: List<String> = Tokenizer.tokenize(expanded).distinct()
    /** 사용자가 직접 쓴 어절의 어간. 1차 AND 질의와 제목·태그 일치 판정에 쓴다. */
    val keyTerms: List<String> = Tokenizer.keyTerms(query)
    val synonymFired: Boolean = Synonyms.matches(query)
    /** 본문 일치율은 말의 일부를 뺀 검색어가 아니라 원래 말 전체로 잰다. */
    val bodyTerms: List<String> = Tokenizer.keyTerms(wholeQuestion).filter { it.length >= 2 }
    /** 문서 층(v2 `dfts`)에 묻는 어간. 사용자가 쓴 말과 동의어로 보강한 말의 어절 첫 2-gram 이다(문서 핵심어와 같은 규칙). */
    val routeTerms: List<String> = (keyTerms + Tokenizer.keyTerms(expanded)).distinct()
    /** 사용자가 쓴 낱말(소문자, 토큰이 나오는 것만, 앞에서 [PackFormat.MAX_WORD_PROBES] 개). 본문 낱말 조회([PackStore.wordDf])에 쓴다. */
    val words: List<String> = query.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
        .filter { Tokenizer.tokenize(it).isNotEmpty() }.distinct().take(PackFormat.MAX_WORD_PROBES)
}

/** 팩 하나에서 나온 후보. [relevant] 는 내장 [KnowledgeBase.retrieve] 와 같은 관문을 통과했는지다. */
class PackHit(val hit: Hit, val coverage: Double, val relevant: Boolean)

/**
 * 열린 팩 파일 하나. 연결은 스레드 안전하지 않으므로 모든 접근을 [lock] 으로 직렬화한다.
 * 검색은 FTS5 의 bm25() 로 후보를 뽑은 뒤 글을 풀어 내장 가이드와 같은 BM25 공식으로 다시 점수를 매긴다.
 * FTS5 쪽 점수는 열 가중치가 달라 후보 순서로만 쓰고, 최종 점수는 내장 가이드와 같은 식이라 두 결과를 한 목록에 섞을 수 있다.
 * v2 팩은 문서 층([route])과 훑어보기(분류·목차·절·앞뒤 청크)를 더 준다. v1 팩의 훑어보기는 문서 분류와 청크 제목으로 어림한다.
 */
class PackStore(private val conn: SQLiteConnection, path: String, bytes: Long) : AutoCloseable {
    val info: PackInfo
    private val stop: Set<String>
    private val lock = Any()
    private val dfCache = HashMap<String, Int>()
    private val ddfCache = HashMap<String, Int>()
    private val n: Int
    private val canMatchColumns: Boolean
    /** 문서 층(v2)이 있는지. 없으면 [route] 는 비고 [PackLibrary] 는 이 샤드의 본문 색인을 늘 찾는다. */
    val tiered: Boolean

    init {
        val meta = HashMap<String, String>()
        conn.prepare("SELECT key, value FROM meta").use { st -> while (st.step()) meta[st.getText(0)] = st.getText(1) }
        val format = meta[PackFormat.Meta.FORMAT]?.toIntOrNull()
        // 새 앱이 만든 팩은 지우지 말고 앱 업데이트를 기다려야 하므로 깨진 팩과 구분해 알린다.
        if (format != null && format > PackFormat.VERSION) throw PackTooNewException("pack format $format is newer than ${PackFormat.VERSION}")
        if (format == null || format !in PackFormat.MIN_VERSION..PackFormat.VERSION) throw PackFormatException("unsupported pack format: $format")
        val tokenizer = meta[PackFormat.Meta.TOKENIZER]
        if (tokenizer != PackFormat.TOKENIZER) throw PackFormatException("unsupported tokenizer: $tokenizer")
        info = PackInfo(
            id = meta[PackFormat.Meta.ID] ?: throw PackFormatException("pack_id missing"),
            title = meta[PackFormat.Meta.TITLE] ?: meta.getValue(PackFormat.Meta.ID),
            lang = meta[PackFormat.Meta.LANG] ?: "",
            version = meta[PackFormat.Meta.VERSION] ?: "",
            created = meta[PackFormat.Meta.CREATED] ?: "",
            description = meta[PackFormat.Meta.DESCRIPTION] ?: "",
            source = meta[PackFormat.Meta.SOURCE] ?: "",
            license = meta[PackFormat.Meta.LICENSE] ?: "",
            shard = meta[PackFormat.Meta.SHARD]?.toIntOrNull() ?: 1,
            shardCount = meta[PackFormat.Meta.SHARD_COUNT]?.toIntOrNull() ?: 1,
            docCount = meta[PackFormat.Meta.DOC_COUNT]?.toLongOrNull() ?: 0,
            chunkCount = meta[PackFormat.Meta.CHUNK_COUNT]?.toLongOrNull() ?: 0,
            avgLen = meta[PackFormat.Meta.AVG_LEN]?.toDoubleOrNull()?.takeIf { it > 0 } ?: 1.0,
            path = path,
            bytes = bytes,
            format = format,
            categories = parseCategories(meta[PackFormat.Meta.CATEGORIES]),
        )
        n = info.chunkCount.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        tiered = format >= 2
        canMatchColumns = meta[PackFormat.Meta.BODY_DETAIL] != "none"
        stop = HashSet<String>().also { s -> conn.prepare("SELECT term FROM stop").use { st -> while (st.step()) s += st.getText(0) } }
        // 읽기 전용 팩: 메모리 맵으로 읽고(256MB 창), 쓰기는 막는다. 실패해도 검색에는 지장이 없다.
        runCatching { conn.execSQL("PRAGMA mmap_size=268435456") }
        runCatching { conn.execSQL("PRAGMA query_only=1") }
        // 샤드가 수백 개여도 합이 커지지 않게 샤드당 페이지 캐시는 1MB 로 작게 둔다(전에는 8MB). 읽는 쪽은 mmap 이 맡는다.
        runCatching { conn.execSQL("PRAGMA cache_size=-1024") }
    }

    /** 토큰이 든 청크 수. 어휘표(fts5vocab)에서 읽는다. */
    fun df(term: String): Int = synchronized(lock) { dfLocked(term) }

    private fun dfLocked(term: String): Int {
        dfCache[term]?.let { return it }
        if (dfCache.size > DF_CACHE) dfCache.clear()
        val v = conn.prepare("SELECT doc FROM fts_v WHERE term = ?").use { st ->
            st.bindText(1, term)
            if (st.step()) st.getLong(0).coerceAtMost(Int.MAX_VALUE.toLong()).toInt() else 0
        }
        dfCache[term] = v
        return v
    }

    private fun idfLocked(term: String): Double = Bm25.idf(n, dfLocked(term))

    private class Row(val id: Long, val doc: Long, val heading: String, val cluster: Long, val off: Int, val len: Int, val tokens: Int)
    private class Doc(val key: String, val title: String, val category: String, val tags: List<String>, val emergency: Boolean, val path: String, val source: String) {
        val topic: Set<String> = Tokenizer.tokenize(title + " " + tags.joinToString(" ")).filterNot { it.startsWith("^") }.toSet()
    }

    /**
     * 후보를 뽑아 재채점한 결과를 점수순으로 돌려준다. 관문·상대 점수·문서당 개수 제한은 [PackLibrary] 가 여러 팩을 합친 뒤 적용한다.
     * 1차는 핵심어를 모두 담은 청크(AND), 모자라면 2차로 토큰 중 하나라도 담은 청크(OR)를 idf 높은 토큰부터 묶어 찾는다.
     */
    fun search(q: PackQuery, limit: Int): List<PackHit> = search(q, limit, emptyList())

    /**
     * [search] 에 1단계 결과를 더한 것. [focus] 문서(1단계 순위순) 앞쪽 [PackFormat.FOCUS_DOCS] 개는 문서마다
     * 질의 토큰이 든 청크를 [PackFormat.FOCUS_CHUNKS] 개까지 후보로 보장한다. 점수는 그대로 내장 가이드와 같은 BM25 라
     * 내장 결과와 한 목록에 섞을 수 있고, 가산점 대신 "후보에서 빠지지 않게" 하는 방식으로 1단계 문서를 끌어올린다.
     */
    fun search(q: PackQuery, limit: Int, focus: List<Long>): List<PackHit> = synchronized(lock) {
        if (n == 0 || q.tokens.isEmpty()) return emptyList()
        val want = limit * 3 + 20
        val keys = q.keyTerms.filterNot { it in stop }.ifEmpty { q.keyTerms }
        val ids = LinkedHashSet<Long>()
        if (keys.size in 1..PackFormat.MAX_AND_TERMS) ids += candidates(keys.joinToString(" AND ") { quote(it) }, want)
        val orTerms by lazy {
            q.tokens.filterNot { it in stop }.ifEmpty { q.tokens }
                .filter { dfLocked(it) > 0 }.sortedByDescending { idfLocked(it) }.take(PackFormat.MAX_OR_TERMS)
        }
        if (ids.size < limit && orTerms.isNotEmpty()) ids += candidates(orTerms.joinToString(" OR ") { quote(it) }, want)
        if (tiered && focus.isNotEmpty() && orTerms.isNotEmpty()) {
            val match = orTerms.joinToString(" OR ") { quote(it) }
            for (d in focus.take(PackFormat.FOCUS_DOCS)) {
                val (first, last) = chunkRange(d) ?: continue
                ids += candidates(match, PackFormat.FOCUS_CHUNKS, first, last)
            }
        }
        if (ids.isEmpty()) return emptyList()
        val docs = HashMap<Long, Doc>()
        val bodyIdf = q.bodyTerms.sumOf { idfLocked(it) }
        val out = ArrayList<PackHit>(ids.size)
        for (r in rows(ids)) {
            val d = docs.getOrPut(r.doc) { doc(r.doc) ?: continue }
            val text = textLocked(r)
            val tf = Indexing.termFreq(Tokenizer.tokenize(Indexing.text(d.title, d.tags, r.heading, text)))
            var score = 0.0
            for (t in q.tokens) {
                val f = tf[t] ?: continue
                score += Bm25.term(f, idfLocked(t), r.tokens, info.avgLen)
            }
            if (score <= 0) continue
            val coverage = if (bodyIdf > 0) q.bodyTerms.filter { it in tf }.sumOf { idfLocked(it) } / bodyIdf else 0.0
            val relevant = q.synonymFired || q.keyTerms.any { it in d.topic } || (q.bodyTerms.isNotEmpty() && coverage >= KnowledgeBase.MIN_COVERAGE)
            val article = Article(PackFormat.articleId(info.id, info.shard, r.doc), d.title, d.category, d.tags, d.emergency, "")
            out += PackHit(Hit(Chunk(article, r.heading, text, tf, r.tokens), score), coverage, relevant)
        }
        out.sortByDescending { it.hit.score }
        out
    }

    /** 팩 문서 하나를 본문까지 복원한다(가이드 화면용). */
    fun article(docId: Long): Article? = synchronized(lock) {
        val d = doc(docId) ?: return null
        val body = StringBuilder()
        conn.prepare("SELECT id, doc, heading, cluster, off, len, tokens FROM chunks WHERE doc = ? ORDER BY id").use { st ->
            st.bindLong(1, docId)
            var first = true
            while (st.step()) {
                val r = Row(st.getLong(0), st.getLong(1), st.getText(2), st.getLong(3), st.getInt(4), st.getInt(5), st.getInt(6))
                if (!(first && r.heading == KnowledgeBase.DEFAULT_HEADING)) body.append("## ").append(r.heading).append('\n')
                body.append(textLocked(r)).append("\n\n")
                first = false
            }
        }
        Article(PackFormat.articleId(info.id, info.shard, docId), d.title, d.category, d.tags, d.emergency, body.toString().trim())
    }

    /** 팩 안 문서 번호의 원래 키(md 의 `@@ id` 또는 파일 경로). 평가 도구가 기대 문서와 맞춰 보는 데 쓴다. */
    fun docKey(docId: Long): String? = synchronized(lock) { doc(docId)?.key }

    /** 제목·태그로 문서를 찾는다(가이드 목록용). */
    fun searchDocs(query: String, limit: Int): List<Article> {
        val q = PackQuery(query)
        return search(q, limit).map { it.hit.chunk.article }.distinctBy { it.id }.take(limit)
    }

    /** 찾기 화면의 리터럴 검색. 원본 키·경로는 FTS에 없으므로 작은 docs 표에서 찾고, 본문은 FTS 후보만 푼다. */
    internal fun browseMatches(text: String, limit: Int, namesOnly: Boolean): List<BrowseMatch> = synchronized(lock) {
        val found = LinkedHashMap<Long, BrowseMatch>()
        val sql = """SELECT id, CASE
            WHEN lower(title) = lower(?1) OR lower(key) = lower(?1) OR lower(source) = lower(?1)
              OR lower(substr(replace(source,'\','/'), -length(?1)-1)) = '/' || lower(?1) THEN 0
            WHEN instr(lower(title), lower(?1)) = 1 OR instr(lower(key), lower(?1)) = 1 THEN 1 ELSE 2 END AS priority
            FROM docs WHERE instr(lower(title), lower(?1)) > 0 OR instr(lower(key), lower(?1)) > 0
              OR instr(lower(source), lower(?1)) > 0 OR instr(lower(${pathColumn()}), lower(?1)) > 0
            ORDER BY priority, id LIMIT ?2"""
        conn.prepare(sql).use { st ->
            st.bindText(1, text)
            st.bindLong(2, limit.toLong())
            while (st.step()) {
                val id = st.getLong(0)
                found[id] = BrowseMatch(id, st.getInt(1))
            }
        }
        if (namesOnly || found.size >= limit) return found.values.toList()

        // 한글의 ^첫글자는 어절 중간 찾기를 막으므로 두 글자 조각을 쓴다. 영문은 단어 접두도 후보에 넣는다.
        val terms = Tokenizer.tokenize(text).filter { it.length >= 2 && !it.startsWith('^') }.distinct().take(PackFormat.MAX_OR_TERMS)
        if (terms.isEmpty()) return found.values.toList()
        val termsQuery = terms.joinToString(" AND ") { token -> if (token.any { it in '가'..'힣' }) quote(token) else quote(token) + "*" }
        val match = if (canMatchColumns) "{heading body} : ($termsQuery)" else termsQuery
        val bodySql = "SELECT c.id,c.doc,c.heading,c.cluster,c.off,c.len,c.tokens FROM fts JOIN chunks c ON c.id=fts.rowid " +
            "WHERE fts MATCH ? ORDER BY fts.rowid"
        conn.prepare(bodySql).use { st ->
            st.bindText(1, match)
            while (found.size < limit && st.step()) {
                val doc = st.getLong(1)
                if (doc in found) continue
                val row = readRow(st)
                val preview = matchingPreview(row, text) ?: continue
                found[doc] = BrowseMatch(doc, 3, row.id, row.heading, preview)
            }
        }
        found.values.toList()
    }

    internal fun browseResult(match: BrowseMatch): DocSearchResult? = synchronized(lock) {
        val doc = summaryLocked(match.docId) ?: return null
        val sectionIndex = match.chunkId?.let { chunk ->
            sectionsLocked(match.docId).firstOrNull { chunk in it.firstChunk..it.lastChunk }?.index
        }
        DocSearchResult(doc, match.heading, match.preview.ifEmpty { doc.source.ifEmpty { doc.key } }, sectionIndex, match.chunkId)
    }

    /** 특정 문서만 순서대로 훑으므로 FTS에 없는 한 글자·기호·단어 중간도 찾는다. */
    internal fun findInDocument(docId: Long, text: String, limit: Int): List<ChunkText> = synchronized(lock) {
        val result = ArrayList<ChunkText>()
        val articleId = PackFormat.articleId(info.id, info.shard, docId)
        conn.prepare("SELECT id,doc,heading,cluster,off,len,tokens FROM chunks WHERE doc=? ORDER BY id").use { st ->
            st.bindLong(1, docId)
            while (result.size < limit && st.step()) {
                val row = readRow(st)
                val preview = matchingPreview(row, text) ?: continue
                result += ChunkText(articleId, row.id, row.heading, preview)
            }
        }
        result
    }

    private fun matchingPreview(row: Row, query: String): String? {
        val body = textLocked(row).replace("**", "")
        val index = body.indexOf(query, ignoreCase = true)
        if (index < 0 && !row.heading.contains(query, ignoreCase = true)) return null
        val from = (index - 42).coerceAtLeast(0)
        val to = (from + 160).coerceAtMost(body.length)
        val preview = body.substring(from, to).replace(WHITESPACE, " ").trim()
        return (if (from > 0) "…" else "") + preview + (if (to < body.length) "…" else "")
    }

    private fun readRow(st: SQLiteStatement) = Row(st.getLong(0), st.getLong(1), st.getText(2), st.getLong(3), st.getInt(4), st.getInt(5), st.getInt(6))

    private fun quote(token: String): String = "\"" + token.replace("\"", "\"\"") + "\""

    private fun candidates(match: String, limit: Int): List<Long> {
        val out = ArrayList<Long>(limit)
        // 제목 3배·절 제목 1.5배: 내장 색인이 제목·태그를 3번 반복하는 것과 맞춘다.
        conn.prepare("SELECT rowid FROM fts WHERE fts MATCH ? ORDER BY bm25(fts, 3.0, 1.5, 1.0) LIMIT ?").use { st ->
            st.bindText(1, match)
            st.bindLong(2, limit.toLong())
            while (st.step()) out += st.getLong(0)
        }
        return out
    }

    /** 청크 번호 [first]..[last] 안에서만 찾는다. FTS5 가 rowid 범위를 색인 안에서 걸러 문서 하나 몫만 읽는다. */
    private fun candidates(match: String, limit: Int, first: Long, last: Long): List<Long> {
        val out = ArrayList<Long>(limit)
        conn.prepare("SELECT rowid FROM fts WHERE fts MATCH ? AND rowid BETWEEN ? AND ? ORDER BY bm25(fts, 3.0, 1.5, 1.0) LIMIT ?").use { st ->
            st.bindText(1, match)
            st.bindLong(2, first)
            st.bindLong(3, last)
            st.bindLong(4, limit.toLong())
            while (st.step()) out += st.getLong(0)
        }
        return out
    }

    private fun rows(ids: Collection<Long>): List<Row> {
        val out = ArrayList<Row>(ids.size)
        val marks = ids.joinToString(",") { "?" }
        conn.prepare("SELECT id, doc, heading, cluster, off, len, tokens FROM chunks WHERE id IN ($marks)").use { st ->
            ids.forEachIndexed { i, id -> st.bindLong(i + 1, id) }
            while (st.step()) out += readRow(st)
        }
        return out
    }

    // ---------------------------------------------------------------- 1단계: 문서 층

    /** 문서 층에서 토큰이 든 문서 수. */
    private fun ddfLocked(term: String): Int {
        ddfCache[term]?.let { return it }
        if (ddfCache.size > DF_CACHE) ddfCache.clear()
        val v = conn.prepare("SELECT doc FROM dfts_v WHERE term = ?").use { st ->
            st.bindText(1, term)
            if (st.step()) st.getLong(0).coerceAtMost(Int.MAX_VALUE.toLong()).toInt() else 0
        }
        ddfCache[term] = v
        return v
    }

    /**
     * 1단계 검색. 문서 하나가 한 행인 작은 색인(`dfts`: 제목·태그, 분류, 절 제목, 본문 핵심어)만 보고 문서를 점수순으로 고른다.
     * 본문 색인은 건드리지 않으므로 샤드 수가 많아도 싸다. v1 팩은 빈 목록을 돌려준다.
     */
    fun route(q: PackQuery, limit: Int = PackFormat.ROUTE_DOCS): List<DocRoute> {
        val docs = info.docCount.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        return route(q, routeDf(q).mapValues { Bm25.idf(docs, it.value) }, limit)
    }

    /** 문서 층에서 질의 어간마다 든 문서 수. 문서 층에 없는 어간은 빠진다. [PackLibrary] 가 여러 샤드를 합쳐 서재 전체 idf 를 만든다. */
    fun routeDf(q: PackQuery): Map<String, Int> = synchronized(lock) {
        if (!tiered || info.docCount == 0L) return emptyMap()
        val out = LinkedHashMap<String, Int>()
        for (t in routeTermsLocked(q)) ddfLocked(t).takeIf { it > 0 }?.let { out[t] = it }
        out
    }

    /**
     * 질의 낱말마다 그 낱말의 2-gram 을 모두 담은 본문 청크 수(많아야 [PackFormat.WORD_DF_CAP]). 0 인 낱말은 빠진다.
     * 본문 색인의 문서 목록만 읽고 청크 글은 풀지 않는다. 2-gram 하나하나는 여러 낱말이 나눠 쓰므로 어휘표(`fts_v`) 의 토큰 df 로는
     * 낱말이 샤드에 있는지 가릴 수 없어 낱말 단위로 센다. [PackLibrary] 가 샤드를 합쳐 드문 낱말을 담은 샤드를 2단계에 더한다.
     */
    fun wordDf(q: PackQuery): Map<String, Int> = synchronized(lock) {
        if (n == 0) return emptyMap()
        val out = LinkedHashMap<String, Int>()
        conn.prepare("SELECT count(*) FROM (SELECT rowid FROM fts WHERE fts MATCH ? LIMIT ?)").use { st ->
            for (w in q.words) {
                val grams = Tokenizer.tokenize(w).filterNot { it.startsWith("^") }.distinct().ifEmpty { Tokenizer.tokenize(w).distinct() }
                if (grams.isEmpty()) continue
                st.bindText(1, grams.joinToString(" AND ") { quote(it) })
                st.bindLong(2, PackFormat.WORD_DF_CAP.toLong())
                val c = if (st.step()) st.getLong(0).toInt() else 0
                st.reset()
                if (c > 0) out[w] = c
            }
        }
        out
    }

    private fun routeTermsLocked(q: PackQuery): List<String> = q.routeTerms.filterNot { it in stop }.ifEmpty { q.routeTerms }

    /**
     * [weights] (어간 → 무게, 보통 서재 전체 idf)로 문서를 고른다. 어간마다 문서 층을 따로 찾아 문서가 담은 어간의 무게를 더한다.
     * 여러 질의어를 함께 담은 문서가 한 낱말만 여러 번 담은 문서보다 앞선다. 같은 점수는 문서 층 bm25 합으로 가른다.
     */
    fun route(q: PackQuery, weights: Map<String, Double>, limit: Int = PackFormat.ROUTE_DOCS): List<DocRoute> = synchronized(lock) {
        if (!tiered || info.docCount == 0L) return emptyList()
        val terms = routeTermsLocked(q).filter { (weights[it] ?: 0.0) > 0 && ddfLocked(it) > 0 }
            .sortedByDescending { weights.getValue(it) }.take(PackFormat.MAX_OR_TERMS)
        if (terms.isEmpty()) return emptyList()
        val cover = HashMap<Long, Double>()
        val rank = HashMap<Long, Double>()
        // 제목·태그 3배, 분류 1배, 절 제목 1.5배, 핵심어 1배.
        conn.prepare("SELECT rowid, bm25(dfts, 3.0, 1.0, 1.5, 1.0) FROM dfts WHERE dfts MATCH ? ORDER BY 2 LIMIT ?").use { st ->
            for (t in terms) {
                st.bindText(1, quote(t))
                st.bindLong(2, PackFormat.ROUTE_SCAN.toLong())
                while (st.step()) {
                    val id = st.getLong(0)
                    cover[id] = (cover[id] ?: 0.0) + weights.getValue(t)
                    rank[id] = (rank[id] ?: 0.0) - st.getDouble(1)
                }
                st.reset()
            }
        }
        cover.entries.sortedWith(compareByDescending<Map.Entry<Long, Double>> { it.value }.thenByDescending { rank[it.key] }.thenBy { it.key })
            .take(limit).map { DocRoute(it.key, it.value, rank.getValue(it.key)) }
    }

    // ---------------------------------------------------------------- 훑어보기

    /** 분류 경로별 문서 수(경로 정렬). v1 은 문서 분류로 센다. */
    fun categoryCounts(): Map<String, Long> = synchronized(lock) {
        if (tiered) return info.categories
        val out = TreeMap<String, Long>()
        conn.prepare("SELECT category, count(*) FROM docs GROUP BY category").use { st ->
            while (st.step()) {
                val p = PackFormat.normalizePath(st.getText(0))
                out[p] = (out[p] ?: 0L) + st.getLong(1)
            }
        }
        out
    }

    private fun pathColumn(): String = if (tiered) "path" else "category"

    /** [path] 에 속한 문서 수. [recursive] 면 하위 경로까지 센다. */
    fun countDocs(path: String, recursive: Boolean): Long = synchronized(lock) {
        val p = PackFormat.normalizePath(path)
        conn.prepare("SELECT count(*) FROM docs WHERE ${pathWhere(p, recursive)}").use { st ->
            bindPath(st, p, recursive)
            if (st.step()) st.getLong(0) else 0L
        }
    }

    /** [path] 에 속한 문서를 문서 번호순으로 [offset] 부터 [limit] 개 돌려준다. */
    fun documents(path: String, recursive: Boolean, offset: Long, limit: Int): List<DocSummary> = synchronized(lock) {
        val ids = ArrayList<Long>()
        val p = PackFormat.normalizePath(path)
        conn.prepare("SELECT id FROM docs WHERE ${pathWhere(p, recursive)} ORDER BY id LIMIT ? OFFSET ?").use { st ->
            val next = bindPath(st, p, recursive)
            st.bindLong(next, limit.toLong())
            st.bindLong(next + 1, offset)
            while (st.step()) ids += st.getLong(0)
        }
        ids.mapNotNull { summaryLocked(it) }
    }

    // 하위 경로는 'p/' 이상 'p0' 미만이다('/' 다음 글자가 '0'). v2 는 docs_path 색인으로 범위만 읽는다.
    // 빈 경로(루트)의 하위는 전부라서 조건을 걸지 않는다('/' 로 시작하는 경로만 잡혀 거의 아무것도 안 나온다).
    private fun pathWhere(p: String, recursive: Boolean): String {
        val c = pathColumn()
        return if (recursive) (if (p.isEmpty()) "1=1" else "($c = ? OR ($c >= ? AND $c < ?))") else "$c = ?"
    }

    private fun bindPath(st: SQLiteStatement, p: String, recursive: Boolean): Int {
        if (recursive && p.isEmpty()) return 1
        st.bindText(1, p)
        if (!recursive) return 2
        st.bindText(2, "$p/")
        st.bindText(3, "${p}0")
        return 4
    }

    /** 문서 한 줄 요약. */
    fun summary(docId: Long): DocSummary? = synchronized(lock) { summaryLocked(docId) }

    private fun summaryLocked(docId: Long): DocSummary? {
        val d = doc(docId) ?: return null
        val (first, last) = chunkRange(docId) ?: (0L to -1L)
        val keywords = if (tiered) conn.prepare("SELECT keywords FROM docs WHERE id = ?").use { st ->
            st.bindLong(1, docId)
            if (st.step()) st.getText(0).split(' ').filter { it.isNotEmpty() } else emptyList()
        } else emptyList()
        return DocSummary(
            PackFormat.articleId(info.id, info.shard, docId), d.key, d.title, d.category, d.path, d.tags,
            (last - first + 1).coerceAtLeast(0).toInt(), keywords, d.emergency, d.source,
        )
    }

    /** 문서 목차. v2 는 `sections` 표를, v1 은 청크 제목을 이어 묶어 만든다. */
    fun outline(docId: Long): DocOutline? = synchronized(lock) {
        val s = summaryLocked(docId) ?: return null
        DocOutline(s, sectionsLocked(docId))
    }

    private fun sectionsLocked(docId: Long): List<OutlineSection> {
        val out = ArrayList<OutlineSection>()
        if (tiered) {
            conn.prepare("SELECT idx, heading, level, first_chunk, last_chunk FROM sections WHERE doc = ? ORDER BY idx").use { st ->
                st.bindLong(1, docId)
                while (st.step()) out += OutlineSection(st.getInt(0), st.getText(1), st.getInt(2), st.getLong(3), st.getLong(4))
            }
            return out
        }
        var base: String? = null
        var first = 0L
        var last = 0L
        fun flush() {
            val b = base ?: return
            out += OutlineSection(out.size, b, PackFormat.headingLevel(b), first, last)
        }
        conn.prepare("SELECT id, heading FROM chunks WHERE doc = ? ORDER BY id").use { st ->
            st.bindLong(1, docId)
            while (st.step()) {
                val id = st.getLong(0)
                val h = PackFormat.baseHeading(st.getText(1))
                if (h != base) { flush(); base = h; first = id }
                last = id
            }
        }
        flush()
        return out
    }

    /** 목차 [index] 번째 절의 글. */
    fun section(docId: Long, index: Int): SectionText? = synchronized(lock) {
        val sec = sectionsLocked(docId).firstOrNull { it.index == index } ?: return null
        SectionText(PackFormat.articleId(info.id, info.shard, docId), sec.index, sec.heading, sec.level, chunksLocked(docId, sec.firstChunk, sec.lastChunk))
    }

    /** 제목으로 절을 찾는다. 같은 제목이 먼저, 다음은 대소문자를 무시한 같은 제목, 그다음은 제목을 담은 첫 절이다. */
    fun section(docId: Long, heading: String): SectionText? {
        val secs = synchronized(lock) { sectionsLocked(docId) }
        val h = heading.trim()
        val sec = secs.firstOrNull { it.heading == h }
            ?: secs.firstOrNull { it.heading.equals(h, ignoreCase = true) }
            ?: secs.firstOrNull { h.isNotEmpty() && it.heading.contains(h, ignoreCase = true) }
            ?: return null
        return section(docId, sec.index)
    }

    /** 청크 [chunkId] 와 같은 문서 안 앞뒤 [n] 개씩(자기 자신 포함, 번호순). */
    fun neighbors(chunkId: Long, n: Int): List<ChunkText> = synchronized(lock) {
        val doc = conn.prepare("SELECT doc FROM chunks WHERE id = ?").use { st ->
            st.bindLong(1, chunkId)
            if (st.step()) st.getLong(0) else return emptyList()
        }
        val (first, last) = chunkRange(doc) ?: return emptyList()
        val k = n.coerceAtLeast(0).toLong()
        chunksLocked(doc, maxOf(first, chunkId - k), minOf(last, chunkId + k))
    }

    /** 검색 결과 청크의 번호를 찾는다. 같은 문서에서 절 제목과 글이 같은 청크다. */
    fun locate(docId: Long, heading: String, text: String): Long? = synchronized(lock) {
        val (first, last) = chunkRange(docId) ?: return null
        rowsInRange(first, last).firstOrNull { it.heading == heading && textLocked(it) == text }?.id
    }

    private fun chunksLocked(docId: Long, first: Long, last: Long): List<ChunkText> {
        val aid = PackFormat.articleId(info.id, info.shard, docId)
        return rowsInRange(first, last).filter { it.doc == docId }.map { ChunkText(aid, it.id, it.heading, textLocked(it)) }
    }

    private fun rowsInRange(first: Long, last: Long): List<Row> {
        val out = ArrayList<Row>()
        conn.prepare("SELECT id, doc, heading, cluster, off, len, tokens FROM chunks WHERE id BETWEEN ? AND ? ORDER BY id").use { st ->
            st.bindLong(1, first)
            st.bindLong(2, last)
            while (st.step()) out += readRow(st)
        }
        return out
    }

    /** 문서의 청크 번호 범위. v2 는 `docs` 에 적혀 있고, v1 은 `chunks_doc` 색인으로 구한다. */
    private fun chunkRange(docId: Long): Pair<Long, Long>? {
        val sql = if (tiered) "SELECT first_chunk, last_chunk FROM docs WHERE id = ?" else "SELECT min(id), max(id) FROM chunks WHERE doc = ?"
        return conn.prepare(sql).use { st ->
            st.bindLong(1, docId)
            if (!st.step() || st.isNull(0)) null else (st.getLong(0) to st.getLong(1)).takeIf { it.first <= it.second }
        }
    }

    private fun doc(id: Long): Doc? =
        conn.prepare("SELECT key, title, category, tags, emergency, ${pathColumn()}, coalesce(source,'') FROM docs WHERE id = ?").use { st ->
            st.bindLong(1, id)
            if (!st.step()) return null
            Doc(
                st.getText(0), st.getText(1), st.getText(2), st.getText(3).split(',').map { it.trim() }.filter { it.isNotEmpty() },
                st.getLong(4) != 0L, PackFormat.normalizePath(st.getText(5)), st.getText(6),
            )
        }

    private fun textLocked(r: Row): String = String(clusterLocked(r.cluster), r.off, r.len, Charsets.UTF_8)

    private fun clusterLocked(id: Long): ByteArray {
        val key = this to id
        synchronized(clusters) { clusters[key] }?.let { return it }
        val raw = conn.prepare("SELECT raw_size, data FROM clusters WHERE id = ?").use { st ->
            st.bindLong(1, id)
            if (!st.step()) throw PackFormatException("cluster $id missing")
            Zstd.decompress(st.getBlob(1), st.getLong(0).toInt())
        }
        synchronized(clusters) { clusters[key] = raw }
        return raw
    }

    override fun close() = synchronized(lock) {
        synchronized(clusters) { clusters.keys.removeAll { it.first === this } }
        conn.close()
    }

    private companion object {
        val WHITESPACE = Regex("\\s+")
        /** 열린 모든 샤드가 함께 쓰는 풀린 클러스터 캐시(LRU). 샤드마다 따로 두면 샤드 수에 비례해 메모리가 는다. */
        const val CLUSTER_CACHE = 48
        const val DF_CACHE = 4096
        val clusters = object : LinkedHashMap<Pair<PackStore, Long>, ByteArray>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<PackStore, Long>, ByteArray>?): Boolean = size > CLUSTER_CACHE
        }

        /** [PackFormat.Meta.CATEGORIES] 의 `경로\t수` 줄들을 읽는다. */
        fun parseCategories(raw: String?): Map<String, Long> {
            if (raw.isNullOrEmpty()) return emptyMap()
            val out = TreeMap<String, Long>()
            for (line in raw.split('\n')) {
                val tab = line.lastIndexOf('\t')
                if (tab < 0) continue
                out[line.substring(0, tab)] = line.substring(tab + 1).toLongOrNull() ?: continue
            }
            return out
        }
    }
}
