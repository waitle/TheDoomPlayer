package com.magicconch.survival.kb.pack

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL
import com.github.luben.zstd.Zstd
import com.magicconch.survival.kb.Article
import com.magicconch.survival.kb.Bm25
import com.magicconch.survival.kb.KnowledgeBase
import com.magicconch.survival.kb.Tokenizer
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import kotlin.math.ln

/**
 * 빈 SQLite 연결에 팩 하나를 쓴다. 문서를 [add] 로 넣고 [finish] 로 마무리한다.
 * 문서는 내장 가이드와 같은 규칙([KnowledgeBase.chunkify])으로 자르고 같은 토크나이저로 색인한다.
 *
 * [format] 이 2(기본)이면 문서 층(분류 경로·목차·핵심어·`dfts`)을 함께 만든다. 1 은 예전 팩과 같은 파일을 만든다(호환 시험용).
 * [bodyDetail] 은 본문 색인 `fts` 의 detail 값이다. 크기 측정용으로만 바꾼다([PackFormat.BODY_DETAIL]).
 */
class PackBuilder(
    private val conn: SQLiteConnection,
    meta: PackMeta,
    private val level: Int = 19,
    private val format: Int = PackFormat.VERSION,
    bodyDetail: String = PackFormat.BODY_DETAIL,
) : AutoCloseable {
    data class Stats(val docs: Long, val chunks: Long, val clusters: Long, val rawBytes: Long, val stopTerms: Int)

    private val tiered = format >= 2
    private val buf = ByteArrayOutputStream(PackFormat.CLUSTER_BYTES * 2)
    private var docId = 0L
    private var chunkId = 0L
    private var clusterId = 1L
    private var totalTokens = 0L
    private var rawBytes = 0L
    private var finished = false
    private val categories = java.util.TreeMap<String, Long>()
    private val insDoc: SQLiteStatement
    private val insChunk: SQLiteStatement
    private val insFts: SQLiteStatement
    private val insCluster: SQLiteStatement
    private val putMeta: SQLiteStatement
    private val insSection: SQLiteStatement?
    private val insKeyword: SQLiteStatement?

    init {
        require(PackFormat.isValidId(meta.id)) { "pack id must be [a-z0-9_-]: ${meta.id}" }
        require(format in PackFormat.MIN_VERSION..PackFormat.VERSION) { "unsupported pack format: $format" }
        require(bodyDetail in setOf("full", "column", "none")) { "fts detail must be full/column/none: $bodyDetail" }
        conn.execSQL("PRAGMA page_size=${PackFormat.PAGE_SIZE}")
        conn.execSQL("PRAGMA journal_mode=MEMORY")
        conn.execSQL("PRAGMA synchronous=OFF")
        conn.execSQL("PRAGMA cache_size=-65536")
        (if (tiered) PackFormat.schemaV2(bodyDetail) else PackFormat.SCHEMA).forEach { conn.execSQL(it) }
        // 핵심어 후보는 끝에서 본문 어휘표의 df 로 고른다. 임시 표라 팩 파일에는 남지 않는다.
        if (tiered) conn.execSQL("CREATE TEMP TABLE kw(doc INTEGER NOT NULL, term TEXT NOT NULL, tf INTEGER NOT NULL)")
        conn.execSQL("BEGIN")
        insDoc = if (tiered) {
            conn.prepare("INSERT INTO docs(id, key, title, category, tags, emergency, source, path, first_chunk, last_chunk) VALUES(?,?,?,?,?,?,?,?,?,?)")
        } else {
            conn.prepare("INSERT INTO docs(id, key, title, category, tags, emergency, source) VALUES(?,?,?,?,?,?,?)")
        }
        insChunk = conn.prepare("INSERT INTO chunks(id, doc, heading, cluster, off, len, tokens) VALUES(?,?,?,?,?,?,?)")
        insFts = conn.prepare("INSERT INTO fts(rowid, title, heading, body) VALUES(?,?,?,?)")
        insCluster = conn.prepare("INSERT INTO clusters(id, raw_size, data) VALUES(?,?,?)")
        putMeta = conn.prepare("INSERT OR REPLACE INTO meta(key, value) VALUES(?,?)")
        insSection = if (tiered) conn.prepare("INSERT INTO sections(doc, idx, heading, level, first_chunk, last_chunk) VALUES(?,?,?,?,?,?)") else null
        insKeyword = if (tiered) conn.prepare("INSERT INTO temp.kw(doc, term, tf) VALUES(?,?,?)") else null
        meta(PackFormat.Meta.FORMAT, format.toString())
        meta(PackFormat.Meta.TOKENIZER, PackFormat.TOKENIZER)
        meta(PackFormat.Meta.ID, meta.id)
        meta(PackFormat.Meta.TITLE, meta.title)
        meta(PackFormat.Meta.LANG, meta.lang)
        meta(PackFormat.Meta.VERSION, meta.version)
        meta(PackFormat.Meta.CREATED, LocalDate.now().toString())
        meta(PackFormat.Meta.DESCRIPTION, meta.description)
        meta(PackFormat.Meta.SOURCE, meta.source)
        meta(PackFormat.Meta.LICENSE, meta.license)
        meta(PackFormat.Meta.SHARD, meta.shard.toString())
        meta(PackFormat.Meta.SHARD_COUNT, meta.shardCount.toString())
        if (tiered) {
            meta(PackFormat.Meta.BODY_DETAIL, bodyDetail)
            meta(PackFormat.Meta.DOC_KEYWORDS, PackFormat.DOC_KEYWORDS.toString())
        }
    }

    private fun meta(key: String, value: String) {
        putMeta.bindText(1, key)
        putMeta.bindText(2, value)
        putMeta.step()
        putMeta.reset()
    }

    /** 지금까지 넣은 글의 원문 크기. 샤드를 나눌 때 기준으로 쓴다. */
    val rawSize: Long get() = rawBytes + buf.size()

    /**
     * 문서 하나를 넣고 팩 안 문서 번호를 돌려준다. [source] 는 출처(파일 이름·URL)로, 없어도 된다.
     * [path] 는 분류 경로(`응급/출혈`)다. 주지 않으면 [source] 의 폴더 부분, 그것도 없으면 문서 분류를 쓴다.
     */
    fun add(article: Article, source: String? = null, path: String? = null): Long {
        check(!finished) { "pack already finished" }
        val id = ++docId
        val chunks = KnowledgeBase.chunkify(article)
        val first = chunkId + 1
        val last = chunkId + chunks.size
        val catPath = PackFormat.normalizePath(path ?: source?.replace('\\', '/')?.substringBeforeLast('/', "").orEmpty())
            .ifEmpty { PackFormat.normalizePath(article.category) }
        insDoc.bindLong(1, id)
        insDoc.bindText(2, article.id.ifBlank { "doc$id" })
        insDoc.bindText(3, article.title)
        insDoc.bindText(4, article.category)
        insDoc.bindText(5, article.tags.joinToString(","))
        insDoc.bindLong(6, if (article.emergency) 1 else 0)
        if (source == null) insDoc.bindNull(7) else insDoc.bindText(7, source)
        if (tiered) {
            insDoc.bindText(8, catPath)
            insDoc.bindLong(9, first)
            insDoc.bindLong(10, last)
            categories[catPath] = (categories[catPath] ?: 0L) + 1
        }
        insDoc.step()
        insDoc.reset()
        val titleTokens = Tokenizer.tokenize(article.title + " " + article.tags.joinToString(" ")).joinToString(" ")
        val stems = if (tiered) HashMap<String, Int>() else null
        for (c in chunks) {
            val bytes = c.text.toByteArray(Charsets.UTF_8)
            if (buf.size() > 0 && buf.size() + bytes.size > PackFormat.CLUSTER_BYTES) flushCluster()
            val cid = ++chunkId
            insChunk.bindLong(1, cid)
            insChunk.bindLong(2, id)
            insChunk.bindText(3, c.heading)
            insChunk.bindLong(4, clusterId)
            insChunk.bindLong(5, buf.size().toLong())
            insChunk.bindLong(6, bytes.size.toLong())
            insChunk.bindLong(7, c.length.toLong())
            insChunk.step()
            insChunk.reset()
            buf.write(bytes)
            totalTokens += c.length
            insFts.bindLong(1, cid)
            insFts.bindText(2, titleTokens)
            insFts.bindText(3, Tokenizer.tokenize(c.heading).joinToString(" "))
            insFts.bindText(4, Tokenizer.tokenize(c.text).joinToString(" "))
            insFts.step()
            insFts.reset()
            if (stems != null) countStems(c.text, stems)
        }
        if (tiered) {
            writeSections(id, first, chunks.map { it.heading })
            writeKeywordCandidates(id, stems!!)
        }
        return id
    }

    /** 이어진 청크 가운데 절 이름(번호를 뗀 것)이 같은 것을 한 절로 묶어 목차를 적는다. */
    private fun writeSections(doc: Long, first: Long, headings: List<String>) {
        val st = insSection!!
        var idx = 0
        var start = 0
        while (start < headings.size) {
            val base = PackFormat.baseHeading(headings[start])
            var end = start
            while (end + 1 < headings.size && PackFormat.baseHeading(headings[end + 1]) == base) end++
            st.bindLong(1, doc)
            st.bindLong(2, idx.toLong())
            st.bindText(3, base)
            st.bindLong(4, PackFormat.headingLevel(base).toLong())
            st.bindLong(5, first + start)
            st.bindLong(6, first + end)
            st.step()
            st.reset()
            idx++
            start = end + 1
        }
    }

    /** 본문 어절의 어간(질의 핵심어와 같은 규칙: 첫 2-gram, 한글 아닌 낱말은 그대로)을 센다. */
    private fun countStems(text: String, into: HashMap<String, Int>) {
        val sb = StringBuilder()
        fun flush() {
            if (sb.isEmpty()) return
            val stem = Tokenizer.tokenize(sb.toString()).firstOrNull { !it.startsWith("^") }
            sb.clear()
            if (stem == null || stem.length < 2 || stem.all { it.isDigit() }) return
            into[stem] = (into[stem] ?: 0) + 1
        }
        for (ch in text) if (ch.isLetterOrDigit()) sb.append(ch) else flush()
        flush()
    }

    private fun writeKeywordCandidates(doc: Long, stems: Map<String, Int>) {
        val st = insKeyword!!
        val top = stems.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(PackFormat.DOC_KEYWORD_CANDIDATES)
        for (e in top) {
            st.bindLong(1, doc)
            st.bindText(2, e.key)
            st.bindLong(3, e.value.toLong())
            st.step()
            st.reset()
        }
    }

    private fun flushCluster() {
        if (buf.size() == 0) return
        val raw = buf.toByteArray()
        insCluster.bindLong(1, clusterId)
        insCluster.bindLong(2, raw.size.toLong())
        insCluster.bindBlob(3, Zstd.compress(raw, level))
        insCluster.step()
        insCluster.reset()
        rawBytes += raw.size
        clusterId++
        buf.reset()
    }

    /**
     * 통계 메타를 적고, 색인을 합치고(optimize), 흔한 토큰을 stop 표에 모은 뒤 파일을 다진다(VACUUM).
     * v2 는 그 사이에 문서별 핵심어를 고르고 문서 층 색인(`dfts`)과 샤드 메타(분류 목록 등)를 쓴다.
     */
    fun finish(): Stats {
        check(!finished) { "pack already finished" }
        finished = true
        flushCluster()
        val chunks = chunkId
        meta(PackFormat.Meta.DOC_COUNT, docId.toString())
        meta(PackFormat.Meta.CHUNK_COUNT, chunks.toString())
        meta(PackFormat.Meta.AVG_LEN, (if (chunks > 0) totalTokens.toDouble() / chunks else 1.0).toString())
        conn.execSQL("COMMIT")
        conn.execSQL("INSERT INTO fts(fts) VALUES('optimize')")
        val threshold = maxOf(PackFormat.STOP_MIN_DOCS.toLong(), (chunks * PackFormat.STOP_RATIO).toLong())
        val stop = HashSet<String>()
        conn.execSQL("BEGIN")
        conn.prepare("INSERT INTO stop(term) VALUES(?)").use { ins ->
            conn.prepare("SELECT term FROM fts_v WHERE doc > ?").use { st ->
                st.bindLong(1, threshold)
                while (st.step()) {
                    val t = st.getText(0)
                    ins.bindText(1, t)
                    ins.step()
                    ins.reset()
                    stop += t
                }
            }
        }
        if (tiered) {
            pickKeywords(chunks, stop)
            val docTokens = writeDocTier()
            meta(PackFormat.Meta.DOC_AVG_LEN, (if (docId > 0) docTokens.toDouble() / docId else 1.0).toString())
            meta(PackFormat.Meta.CATEGORIES, categories.entries.joinToString("\n") { "${it.key.replace('\t', ' ').replace('\n', ' ')}\t${it.value}" })
        }
        conn.execSQL("COMMIT")
        closeStatements()
        if (tiered) {
            conn.execSQL("INSERT INTO dfts(dfts) VALUES('optimize')")
            conn.execSQL("DROP TABLE temp.kw")
        }
        conn.execSQL("VACUUM")
        return Stats(docId, chunks, clusterId - 1, rawBytes, stop.size)
    }

    /** 문서마다 후보 어간을 (1 + ln tf) × idf 로 매겨 상위 [PackFormat.DOC_KEYWORDS] 개를 `docs.keywords` 에 적는다. idf 는 본문 어휘표의 청크 df 로 잰다. */
    private fun pickKeywords(chunks: Long, stop: Set<String>) {
        val n = chunks.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val df = HashMap<String, Int>()
        val dfSt = conn.prepare("SELECT doc FROM fts_v WHERE term = ?")
        fun dfOf(term: String): Int = df.getOrPut(term) {
            if (df.size > 500_000) df.clear()
            dfSt.bindText(1, term)
            val v = if (dfSt.step()) dfSt.getLong(0).coerceAtMost(Int.MAX_VALUE.toLong()).toInt() else 0
            dfSt.reset()
            v
        }
        val upd = conn.prepare("UPDATE docs SET keywords = ? WHERE id = ?")
        var cur = -1L
        val cand = ArrayList<Pair<String, Double>>()
        fun flush() {
            if (cur < 0) return
            val words = cand.sortedWith(compareByDescending<Pair<String, Double>> { it.second }.thenBy { it.first })
                .take(PackFormat.DOC_KEYWORDS).map { it.first }
            upd.bindText(1, words.joinToString(" "))
            upd.bindLong(2, cur)
            upd.step()
            upd.reset()
            cand.clear()
        }
        conn.prepare("SELECT doc, term, tf FROM temp.kw ORDER BY rowid").use { st ->
            while (st.step()) {
                val doc = st.getLong(0)
                if (doc != cur) { flush(); cur = doc }
                val term = st.getText(1)
                if (term in stop) continue
                val d = dfOf(term)
                if (d <= 0) continue
                cand += term to (1 + ln(st.getLong(2).toDouble())) * Bm25.idf(n, d)
            }
        }
        flush()
        upd.close()
        dfSt.close()
    }

    /** 문서 층 색인에 문서마다 한 행(제목·태그 / 분류 / 절 제목 / 핵심어)을 넣고, 넣은 토큰 수를 돌려준다. */
    private fun writeDocTier(): Long {
        var total = 0L
        val ins = conn.prepare("INSERT INTO dfts(rowid, title, category, headings, keywords) VALUES(?,?,?,?,?)")
        val headings = conn.prepare("SELECT heading FROM sections WHERE doc = ? ORDER BY idx")
        conn.prepare("SELECT id, title, tags, category, path, keywords FROM docs ORDER BY id").use { st ->
            while (st.step()) {
                val id = st.getLong(0)
                val title = Tokenizer.tokenize(st.getText(1) + " " + st.getText(2).replace(',', ' '))
                val cat = Tokenizer.tokenize(st.getText(4).replace('/', ' ') + " " + st.getText(3)).distinct()
                val hs = ArrayList<String>()
                headings.bindLong(1, id)
                while (headings.step()) {
                    val h = headings.getText(0)
                    if (h != KnowledgeBase.DEFAULT_HEADING) hs += h
                }
                headings.reset()
                val head = Tokenizer.tokenize(hs.joinToString(" "))
                val kw = st.getText(5).split(' ').filter { it.isNotEmpty() }
                total += title.size + cat.size + head.size + kw.size
                ins.bindLong(1, id)
                ins.bindText(2, title.joinToString(" "))
                ins.bindText(3, cat.joinToString(" "))
                ins.bindText(4, head.joinToString(" "))
                ins.bindText(5, kw.joinToString(" "))
                ins.step()
                ins.reset()
            }
        }
        headings.close()
        ins.close()
        return total
    }

    private fun closeStatements() {
        listOfNotNull(insDoc, insChunk, insFts, insCluster, putMeta, insSection, insKeyword).forEach { runCatching { it.close() } }
    }

    override fun close() {
        closeStatements()
        if (!finished) runCatching { conn.execSQL("ROLLBACK") }
    }
}
