package com.magicconch.survival.kb.pack

import com.magicconch.survival.kb.Article
import com.magicconch.survival.kb.Bm25
import com.magicconch.survival.kb.Hit
import com.magicconch.survival.kb.KnowledgeBase
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 열려 있는 자료 팩들. 어느 팩이 열려 있는지는 앱(PackManager)이 정하고, 여기서는 여러 팩에 같은 질의를 던져 합친다.
 * 팩마다 연결이 따로이므로 팩 사이 검색은 병렬로 돈다.
 *
 * 검색은 두 단계다.
 *  1. 모든 v2 샤드의 작은 문서 층([PackStore.route])만 찾아 샤드·문서 순위를 매긴다.
 *  2. 문서 층 점수가 높은 샤드 [PackFormat.MAX_BODY_SHARDS] 개에서만 본문 색인을 찾고, 1단계 문서의 청크는 후보로 보장한다.
 *  3. 문서 층에 못 든 드문 본문 낱말을 위해 샤드마다 질의 낱말을 담은 본문 청크 수([PackStore.wordDf])를 세어, 이미 고른 샤드보다
 *     드문 낱말을 더 담은 샤드를 [PackFormat.MAX_VOCAB_SHARDS] 개까지 더한다. 1단계가 비면 이 점수로만
 *     [PackFormat.MAX_BODY_SHARDS] + [PackFormat.MAX_VOCAB_SHARDS] 개를 고르고, 질의 낱말이 어느 샤드에도 없을 때만 모든 v2 샤드를 찾는다.
 * v1 샤드는 문서 층이 없으므로 예전처럼 늘 본문 색인을 찾는다. v2 샤드가 [PackFormat.MAX_BODY_SHARDS] 개 이하면 모두 찾는다.
 */
class PackLibrary {
    private val stores = CopyOnWriteArrayList<PackStore>()

    val isEmpty: Boolean get() = stores.isEmpty()
    fun infos(): List<PackInfo> = stores.map { it.info }

    /** 마지막 [retrieve]/[search] 가 몇 샤드를 열었는지. 진단·시험용이다. */
    @Volatile
    var lastPlan: SearchPlan? = null
        private set

    /** 열린 팩 목록을 통째로 바꾼다. 빠진 팩은 닫는다. */
    fun replace(next: List<PackStore>) {
        val old = stores.toList()
        stores.clear()
        stores.addAll(next)
        old.filterNot { it in next }.forEach { runCatching { it.close() } }
    }

    /**
     * 대화 근거용 검색. 내장 [KnowledgeBase.retrieve] 와 같은 관문(동의어·제목 일치·본문 일치율)과
     * 상대 점수 기준을 적용해, 일상 대화에 무관한 글이 붙지 않게 한다.
     */
    fun retrieve(query: String, k: Int = 3, perDoc: Int = 2, wholeQuestion: String = query): List<Hit> {
        val q = PackQuery(query, wholeQuestion)
        if (q.tokens.isEmpty() || (!q.synonymFired && q.keyTerms.isEmpty())) return emptyList()
        val passed = collect(q, k).filter { it.relevant }.map { it.hit }
        val top = passed.firstOrNull()?.score ?: return emptyList()
        return capPerDoc(passed.takeWhile { it.score >= top * KnowledgeBase.MIN_RELATIVE_SCORE }, k, perDoc)
    }

    /** 관문 없는 점수순 검색(검색 화면용). */
    fun search(query: String, k: Int = 10, perDoc: Int = 2): List<Hit> {
        val q = PackQuery(query)
        if (q.tokens.isEmpty()) return emptyList()
        return capPerDoc(collect(q, k).map { it.hit }, k, perDoc)
    }

    private class Target(val store: PackStore, val focus: List<Long>)

    private fun collect(q: PackQuery, k: Int): List<PackHit> {
        val all = stores.toList()
        val v1 = all.filterNot { it.tiered }
        val v2 = all.filter { it.tiered }
        // 1단계: 문서 층만 본다. 먼저 샤드마다 어간의 문서 층 df 를 모아 서재 전체 idf 를 만들고, 그 무게로 문서를 고른다.
        // 샤드가 상한보다 많을 때만 본문 낱말 수도 같이 센다(문서 목록만 읽고 청크 글은 풀지 않는다).
        val bounded = v2.size > PackFormat.MAX_BODY_SHARDS
        val looks = parallel(v2) { s ->
            runCatching { s.routeDf(q) }.getOrDefault(emptyMap()) to
                (if (bounded) runCatching { s.wordDf(q) }.getOrDefault(emptyMap()) else emptyMap())
        }
        val dfs = looks.map { it.first to it.second.first }
        val docs = v2.sumOf { it.info.docCount }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val df = HashMap<String, Int>()
        dfs.forEach { (_, m) -> m.forEach { (t, n) -> df[t] = (df[t] ?: 0) + n } }
        val weights = df.mapValues { Bm25.idf(docs, it.value) }
        val routes: Map<PackStore, List<DocRoute>> =
            if (weights.isEmpty()) emptyMap()
            else parallel(dfs.filter { it.second.isNotEmpty() }.map { it.first }) { s -> runCatching { s.route(q, weights) }.getOrDefault(emptyList()) }
                .filter { it.second.isNotEmpty() }.toMap()
        val words = looks.map { it.first to it.second.second }
        val empty = routes.isEmpty() && v2.isNotEmpty()
        // 1단계가 비면 본문 낱말 조회로 샤드를 고른다. 질의 낱말을 담은 샤드가 하나도 없을 때만 모든 v2 샤드로 넓힌다.
        val rescue = if (bounded && empty) vocabShards(words, emptyList(), PackFormat.MAX_BODY_SHARDS + PackFormat.MAX_VOCAB_SHARDS) else emptyList()
        val fallback = empty && rescue.isEmpty()
        val chosen: List<PackStore> = when {
            v2.size <= PackFormat.MAX_BODY_SHARDS || fallback -> v2
            empty -> emptyList()
            // 샤드 점수: 가장 많은 질의어(무게)를 담은 문서의 점수, 같으면 그 문서와 다음 문서의 bm25.
            // 질의어 하나만 우연히 걸린 샤드보다 질의어를 함께 담은 문서가 있는 샤드를 앞에 둔다.
            else -> routes.entries.sortedWith(
                compareByDescending<Map.Entry<PackStore, List<DocRoute>>> { e -> e.value.first().score }
                    .thenByDescending { e -> e.value.take(2).sumOf { it.bm25 } }
                    .thenBy { it.key.info.id }.thenBy { it.key.info.shard },
            ).take(PackFormat.MAX_BODY_SHARDS).map { it.key }
        }
        val vocab = when {
            !bounded || fallback -> emptyList()
            empty -> rescue
            else -> vocabShards(words, chosen, PackFormat.MAX_VOCAB_SHARDS)
        }
        val body = chosen + vocab
        val targets = v1.map { Target(it, emptyList()) } + body.map { s -> Target(s, routes[s].orEmpty().map { it.docId }) }
        lastPlan = SearchPlan(v2.size, v1.size, routes.size, body.size, fallback, vocab.size)
        // 2단계: 고른 샤드의 본문 색인.
        val hits = parallel(targets) { t -> runCatching { t.store.search(q, k, t.focus) }.getOrDefault(emptyList()) }
        return hits.flatMap { it.second }.sortedByDescending { it.hit.score }
    }

    /**
     * 문서 층 순위 밖에서 본문 낱말 조회로 더 열 샤드. 샤드 점수는 그 샤드 본문에 든 질의 낱말의 서재 전체 idf 합이다
     * (낱말 df 는 샤드마다 [PackFormat.WORD_DF_CAP] 에서 멈춘 값의 합이라 흔한 낱말은 낮게 어림된다).
     * 어디에나 있는 낱말은 모든 샤드에 같은 값을 더하므로 순위를 가르는 것은 드문 낱말이다. 같으면 idf·ln(1+df) 합으로 가른다.
     * 이미 고른 샤드보다 점수가 높은 샤드만 [limit] 개까지 더한다(문서 층이 놓친 드문 본문 낱말). [chosen] 이 비면 낱말이 하나라도 든 샤드다.
     */
    private fun vocabShards(dfs: List<Pair<PackStore, Map<String, Int>>>, chosen: List<PackStore>, limit: Int): List<PackStore> {
        val chunks = dfs.sumOf { it.first.info.chunkCount }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val lib = HashMap<String, Int>()
        dfs.forEach { (_, m) -> m.forEach { (t, n) -> lib[t] = (lib[t] ?: 0) + n } }
        val idf = lib.mapValues { Bm25.idf(chunks, it.value) }
        class Score(val store: PackStore, val cover: Double, val weight: Double)
        val scores = dfs.map { (s, m) -> Score(s, m.keys.sumOf { idf.getValue(it) }, m.entries.sumOf { idf.getValue(it.key) * kotlin.math.ln(1.0 + it.value) }) }
        val bar = scores.filter { it.store in chosen }.maxOfOrNull { it.cover } ?: 0.0
        return scores.filter { it.store !in chosen && it.cover > bar + 1e-9 }
            .sortedWith(compareByDescending<Score> { it.cover }.thenByDescending { it.weight }.thenBy { it.store.info.id }.thenBy { it.store.info.shard })
            .take(limit).map { it.store }
    }

    private fun <T, R> parallel(items: List<T>, f: (T) -> R): List<Pair<T, R>> =
        if (items.size <= 1) items.map { it to f(it) }
        else items.parallelStream().map { it to f(it) }.toList()

    private fun capPerDoc(hits: List<Hit>, k: Int, perDoc: Int): List<Hit> {
        val perCount = HashMap<String, Int>()
        val out = ArrayList<Hit>()
        for (h in hits) {
            val id = h.chunk.article.id
            val cnt = perCount[id] ?: 0
            if (cnt >= perDoc) continue
            perCount[id] = cnt + 1
            out += h
            if (out.size >= k) break
        }
        return out
    }

    /** `pack:` 으로 시작하는 문서 id 를 본문까지 복원한다. */
    fun article(id: String): Article? {
        val (store, doc) = resolve(id) ?: return null
        return runCatching { store.article(doc) }.getOrNull()
    }

    private fun resolve(articleId: String): Pair<PackStore, Long>? {
        val (packId, shard, doc) = PackFormat.parseArticleId(articleId) ?: return null
        val store = stores.firstOrNull { it.info.id == packId && it.info.shard == shard } ?: return null
        return store to doc
    }

    private fun shardsOf(packId: String): List<PackStore> = stores.filter { it.info.id == packId }.sortedBy { it.info.shard }

    // ---------------------------------------------------------------- 훑어보기 (AI 도구 층용)

    /** 설치된 팩 목록. 샤드는 팩 하나로 합치고 제목순으로 돌려준다. */
    fun packs(): List<PackSummary> =
        stores.groupBy { it.info.id }.map { (id, shards) ->
            val first = shards.minBy { it.info.shard }.info
            PackSummary(
                id = id, title = first.title, description = first.description, lang = first.lang, version = first.version,
                format = shards.minOf { it.info.format }, shardCount = shards.size,
                docCount = shards.sumOf { it.info.docCount }, chunkCount = shards.sumOf { it.info.chunkCount },
                bytes = shards.sumOf { it.info.bytes },
            )
        }.sortedWith(compareBy({ it.title }, { it.id }))

    /** 팩의 분류 경로와 문서 수(경로 정렬). [prefix] 를 주면 그 경로와 하위 경로만 돌려준다. */
    fun categories(packId: String, prefix: String = ""): List<CategoryInfo> {
        val p = PackFormat.normalizePath(prefix)
        val sum = java.util.TreeMap<String, Long>()
        for (s in shardsOf(packId)) {
            val counts = runCatching { s.categoryCounts() }.getOrDefault(emptyMap())
            for ((path, n) in counts) if (p.isEmpty() || path == p || path.startsWith("$p/")) sum[path] = (sum[path] ?: 0L) + n
        }
        return sum.map { CategoryInfo(it.key, it.value) }
    }

    /**
     * 분류 [category] 의 문서를 [offset] 부터 [limit] 개. 샤드 번호순·문서 번호순이라 쪽을 넘겨도 순서가 같다.
     * [recursive] 면 하위 분류의 문서까지 담는다.
     */
    fun documents(packId: String, category: String, offset: Int = 0, limit: Int = 20, recursive: Boolean = false): DocPage {
        val out = ArrayList<DocSummary>()
        var total = 0L
        var skip = offset.coerceAtLeast(0).toLong()
        val want = limit.coerceAtLeast(0)
        for (s in shardsOf(packId)) {
            val n = runCatching { s.countDocs(category, recursive) }.getOrDefault(0L)
            total += n
            if (out.size >= want || n == 0L) continue
            if (skip >= n) { skip -= n; continue }
            out += runCatching { s.documents(category, recursive, skip, want - out.size) }.getOrDefault(emptyList())
            skip = 0
        }
        return DocPage(packId, PackFormat.normalizePath(category), offset, total, out)
    }

    /** 설치한 모든 팩에서 문서 제목·키·원본 경로를 찾는다. 본문 색인과 압축 글은 읽지 않는다. */
    fun searchDocumentNames(query: String, limit: Int = 30): List<DocSearchResult> =
        browseSearch(stores.toList(), query, limit, namesOnly = true)

    /** 고른 팩의 모든 샤드에서 파일명과 내용을 찾는다. 한 문서의 여러 일치는 한 줄로 돌려준다. */
    fun searchDocuments(packId: String, query: String, limit: Int = 40): List<DocSearchResult> =
        browseSearch(shardsOf(packId), query, limit, namesOnly = false)

    private fun browseSearch(selected: List<PackStore>, query: String, limit: Int, namesOnly: Boolean): List<DocSearchResult> {
        val text = query.trim()
        val count = limit.coerceIn(0, 100)
        if (text.isEmpty() || count == 0) return emptyList()
        val matches = parallel(selected) { store -> runCatching { store.browseMatches(text, count, namesOnly) }.getOrDefault(emptyList()) }
        return matches.flatMap { (store, rows) -> rows.map { store to it } }
            .sortedWith(compareBy({ it.second.priority }, { it.first.info.id }, { it.first.info.shard }, { it.second.docId }))
            .take(count).mapNotNull { (store, match) -> runCatching { store.browseResult(match) }.getOrNull() }
    }

    /** 한 문서 안의 실제 문자열 일치. [ChunkText.text]는 일치 위치 주변의 화면 표시용 발췌다. */
    fun findInDocument(articleId: String, query: String, limit: Int = 40): List<ChunkText> {
        val text = query.trim()
        if (text.isEmpty() || limit <= 0) return emptyList()
        val (store, doc) = resolve(articleId) ?: return emptyList()
        return runCatching { store.findInDocument(doc, text, limit.coerceAtMost(100)) }.getOrDefault(emptyList())
    }

    /** 본문과 목차를 읽지 않고 문서 한 줄의 메타데이터를 연다. */
    fun summary(articleId: String): DocSummary? {
        val (store, doc) = resolve(articleId) ?: return null
        return runCatching { store.summary(doc) }.getOrNull()
    }

    /** 문서 목차. */
    fun outline(articleId: String): DocOutline? {
        val (store, doc) = resolve(articleId) ?: return null
        return runCatching { store.outline(doc) }.getOrNull()
    }

    /** 목차 [index] 번째 절의 글. */
    fun section(articleId: String, index: Int): SectionText? {
        val (store, doc) = resolve(articleId) ?: return null
        return runCatching { store.section(doc, index) }.getOrNull()
    }

    /** 제목으로 절의 글을 읽는다. 같은 제목이 없으면 제목을 담은 첫 절이다. */
    fun section(articleId: String, heading: String): SectionText? {
        val (store, doc) = resolve(articleId) ?: return null
        return runCatching { store.section(doc, heading) }.getOrNull()
    }

    /** 검색 결과 [hit] 의 청크 번호와 글. 팩 결과가 아니면(내장 가이드) null 이다. */
    fun locate(hit: Hit): ChunkText? {
        val (store, doc) = resolve(hit.chunk.article.id) ?: return null
        val id = runCatching { store.locate(doc, hit.chunk.heading, hit.chunk.text) }.getOrNull() ?: return null
        return ChunkText(hit.chunk.article.id, id, hit.chunk.heading, hit.chunk.text)
    }

    /** 같은 문서 안에서 청크 [chunkId] 의 앞뒤 [n] 개씩(자기 포함, 순서대로). 문서 경계를 넘지 않는다. */
    fun neighbors(articleId: String, chunkId: Long, n: Int = 1): List<ChunkText> {
        val (store, _) = resolve(articleId) ?: return emptyList()
        return runCatching { store.neighbors(chunkId, n) }.getOrDefault(emptyList()).filter { it.articleId == articleId }
    }

    /** 검색 결과 [hit] 의 앞뒤 [n] 개 청크. */
    fun neighbors(hit: Hit, n: Int = 1): List<ChunkText> {
        val c = locate(hit) ?: return emptyList()
        return neighbors(c.articleId, c.chunkId, n)
    }

    fun close() = replace(emptyList())
}
