package com.magicconch.survival.kb.pack

/**
 * 자료 팩 파일(.kbpack) 포맷. SQLite 한 파일 안에 글(zstd 묶음)·FTS5 색인·메타를 담는다.
 * 팩은 PC(packtool)에서 만들고 기기에서는 읽기만 하므로 기기 쪽에는 색인 작업이 없다.
 *
 * - `docs`     문서(제목·분류·태그). 내장 가이드의 [com.magicconch.survival.kb.Article] 과 같은 뜻이다.
 * - `chunks`   `## ` 제목 단위로 자른 글 조각. 글 자체는 `clusters` 의 압축 묶음 안 바이트 범위로 가리킨다.
 * - `clusters` 청크 글을 [CLUSTER_BYTES] 가까이 이어 붙여 zstd 로 압축한 묶음. 검색 한 번에 보통 서너 묶음만 푼다.
 * - `fts`      본문을 넣지 않는(contentless) FTS5 색인. 글은 이미 [com.magicconch.survival.kb.Tokenizer] 로 잘라 넣는다.
 *              detail=full 이어야 한다. 위치를 빼면(column/none) contentless 표에서 bm25() 가 모두 0 이 되어 후보를 고를 수 없다.
 * - `fts_v`    `fts` 의 어휘표. 토큰별 문서 빈도(df)를 여기서 읽어 기기에서 BM25 를 정확히 다시 매긴다.
 * - `stop`     너무 많은 청크에 나와 조사·어미 조각으로 보이는 토큰. 질의에서 뺀다.
 * - `meta`     키-값 메타.
 *
 * v2 는 위에 문서 층을 더한다. 질의는 먼저 작은 문서 층만 보고 샤드·문서를 고른 뒤, 고른 샤드에서만 본문 색인을 연다.
 * - `docs`     분류 경로(`path`, 입력 폴더 구조)·청크 범위(`first_chunk`..`last_chunk`)·핵심어(`keywords`)가 붙는다.
 * - `sections` 문서 목차. 절 제목과 그 절이 덮는 청크 범위.
 * - `dfts`     문서 하나가 한 행인 contentless FTS5. 제목·분류·절 제목·핵심어만 넣어 본문 색인의 수십분의 일 크기다.
 *              핵심어는 빌드 때 고른 문서별 TF-IDF 상위 어간이라 본문에만 있는 말도 이 층에서 걸린다.
 * - `dfts_v`   `dfts` 의 어휘표.
 * - `meta`     샤드 고르기에 쓰는 값([Meta.CATEGORIES], [Meta.DOC_AVG_LEN], [Meta.BODY_DETAIL])이 더 들어간다.
 * v1 팩은 그대로 읽고, 문서 층이 없으므로 예전처럼 본문 색인을 바로 찾는다.
 */
object PackFormat {
    /** 새로 만드는 팩의 포맷. 읽기는 [MIN_VERSION]..[VERSION] 을 받는다. */
    const val VERSION = 2
    const val MIN_VERSION = 1
    const val EXTENSION = "kbpack"
    /** [com.magicconch.survival.kb.Tokenizer] 규칙의 이름. 토크나이저가 바뀌면 값을 올리고 팩을 다시 만든다. */
    const val TOKENIZER = "ko2gram-v1"
    const val PAGE_SIZE = 8192
    const val CLUSTER_BYTES = 64 * 1024
    /** 이 비율보다 많은 청크에 나오는 토큰은 질의에서 뺀다. 작은 팩에서는 [STOP_MIN_DOCS] 미만이면 빼지 않는다. */
    const val STOP_RATIO = 0.10
    const val STOP_MIN_DOCS = 50
    /** FTS5 후보를 뽑을 때 OR 로 묶는 토큰 수 상한. idf 가 높은 것부터 고른다. */
    const val MAX_OR_TERMS = 48
    /** AND 로 모든 핵심어를 요구하는 1차 질의는 핵심어가 이 수를 넘으면 건너뛴다. */
    const val MAX_AND_TERMS = 6
    /** 문서 핵심어 수. 문서마다 본문에서 TF-IDF 가 높은 어간을 이만큼 문서 층에 넣는다. */
    const val DOC_KEYWORDS = 40
    /** 핵심어 후보로 문서마다 임시 표에 남기는 어간 수(tf 상위). */
    const val DOC_KEYWORD_CANDIDATES = 200
    /** 1단계(문서 층)에서 샤드마다 뽑는 문서 수. */
    const val ROUTE_DOCS = 24
    /** 1단계에서 질의 어간 하나마다 문서 층에서 읽는 문서 수 상한. */
    const val ROUTE_SCAN = 200
    /** 2단계(본문 색인)를 여는 샤드 수 상한. 서재가 커져도 본문 검색 시간은 이 수에 묶인다. */
    const val MAX_BODY_SHARDS = 4
    /**
     * 본문 낱말 조회([PackStore.wordDf])로 더 여는 샤드 수 상한. 문서 층에 못 든 드문 본문 낱말을 담은 샤드를 [MAX_BODY_SHARDS] 에 더해 연다.
     * 그래서 2단계 본문 샤드는 많아야 [MAX_BODY_SHARDS] + [MAX_VOCAB_SHARDS] 개다.
     */
    const val MAX_VOCAB_SHARDS = 2
    /** 본문 낱말 조회에서 낱말 하나마다 세는 청크 수 상한. 흔한 낱말은 여기서 멈춰 문서 목록을 끝까지 읽지 않는다. */
    const val WORD_DF_CAP = 64
    /** 본문 낱말 조회에 쓰는 질의 낱말 수 상한. */
    const val MAX_WORD_PROBES = 8
    /** 1단계에서 고른 문서 가운데 본문 후보를 따로 보장해 주는 문서 수와 문서당 청크 수. */
    const val FOCUS_DOCS = 8
    const val FOCUS_CHUNKS = 3
    /** v2 본문 색인의 detail 값. column/none 은 contentless 표에서 bm25() 가 0 이라 후보 순위가 무너진다(PackDetailTest). */
    const val BODY_DETAIL = "full"

    object Meta {
        const val FORMAT = "format"
        const val TOKENIZER = "tokenizer"
        const val ID = "pack_id"
        const val TITLE = "title"
        const val LANG = "lang"
        const val VERSION = "version"
        const val CREATED = "created"
        const val DESCRIPTION = "description"
        const val SOURCE = "source"
        const val LICENSE = "license"
        const val SHARD = "shard"
        const val SHARD_COUNT = "shard_count"
        const val DOC_COUNT = "doc_count"
        const val CHUNK_COUNT = "chunk_count"
        const val AVG_LEN = "avg_len"
        /** v2: `분류경로	문서수` 를 줄마다 적은 목록(경로 정렬). */
        const val CATEGORIES = "categories"
        /** v2: 문서 층 행의 평균 토큰 수. */
        const val DOC_AVG_LEN = "doc_avg_len"
        /** v2: 본문 색인 `fts` 의 detail 값. */
        const val BODY_DETAIL = "body_detail"
        /** v2: 문서당 핵심어 수 상한. */
        const val DOC_KEYWORDS = "doc_keywords"
    }

    /** 글은 이미 토큰으로 잘라 공백으로 이어 넣으므로 ASCII 공백만 끊고, 어절 첫 글자 표시 `^` 는 토큰에 남긴다. */
    private const val FTS_TOKENIZER = "ascii tokenchars ''^''"

    /** v1 스키마. [schema] 로 v1 팩을 만들 때(호환 시험) 그대로 쓴다. */
    val SCHEMA: List<String> = listOf(
        "CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT NOT NULL)",
        "CREATE TABLE docs(id INTEGER PRIMARY KEY, key TEXT NOT NULL UNIQUE, title TEXT NOT NULL, " +
            "category TEXT NOT NULL DEFAULT '', tags TEXT NOT NULL DEFAULT '', emergency INTEGER NOT NULL DEFAULT 0, source TEXT)",
        "CREATE TABLE clusters(id INTEGER PRIMARY KEY, raw_size INTEGER NOT NULL, data BLOB NOT NULL)",
        "CREATE TABLE chunks(id INTEGER PRIMARY KEY, doc INTEGER NOT NULL, heading TEXT NOT NULL, " +
            "cluster INTEGER NOT NULL, off INTEGER NOT NULL, len INTEGER NOT NULL, tokens INTEGER NOT NULL)",
        "CREATE INDEX chunks_doc ON chunks(doc)",
        "CREATE TABLE stop(term TEXT PRIMARY KEY)",
        "CREATE VIRTUAL TABLE fts USING fts5(title, heading, body, content='', detail=full, tokenize='$FTS_TOKENIZER')",
        "CREATE VIRTUAL TABLE fts_v USING fts5vocab('fts', 'row')",
    )

    /** v2 스키마. 본문 층은 v1 과 같고 `docs` 열과 문서 층 표가 더해진다. */
    fun schemaV2(bodyDetail: String = BODY_DETAIL): List<String> = listOf(
        "CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT NOT NULL)",
        "CREATE TABLE docs(id INTEGER PRIMARY KEY, key TEXT NOT NULL UNIQUE, title TEXT NOT NULL, " +
            "category TEXT NOT NULL DEFAULT '', tags TEXT NOT NULL DEFAULT '', emergency INTEGER NOT NULL DEFAULT 0, source TEXT, " +
            "path TEXT NOT NULL DEFAULT '', first_chunk INTEGER NOT NULL DEFAULT 0, last_chunk INTEGER NOT NULL DEFAULT -1, " +
            "keywords TEXT NOT NULL DEFAULT '')",
        "CREATE INDEX docs_path ON docs(path, id)",
        "CREATE TABLE sections(doc INTEGER NOT NULL, idx INTEGER NOT NULL, heading TEXT NOT NULL, level INTEGER NOT NULL, " +
            "first_chunk INTEGER NOT NULL, last_chunk INTEGER NOT NULL, PRIMARY KEY(doc, idx)) WITHOUT ROWID",
        "CREATE TABLE clusters(id INTEGER PRIMARY KEY, raw_size INTEGER NOT NULL, data BLOB NOT NULL)",
        "CREATE TABLE chunks(id INTEGER PRIMARY KEY, doc INTEGER NOT NULL, heading TEXT NOT NULL, " +
            "cluster INTEGER NOT NULL, off INTEGER NOT NULL, len INTEGER NOT NULL, tokens INTEGER NOT NULL)",
        "CREATE INDEX chunks_doc ON chunks(doc)",
        "CREATE TABLE stop(term TEXT PRIMARY KEY)",
        "CREATE VIRTUAL TABLE fts USING fts5(title, heading, body, content='', detail=$bodyDetail, tokenize='$FTS_TOKENIZER')",
        "CREATE VIRTUAL TABLE fts_v USING fts5vocab('fts', 'row')",
        "CREATE VIRTUAL TABLE dfts USING fts5(title, category, headings, keywords, content='', detail=full, tokenize='$FTS_TOKENIZER')",
        "CREATE VIRTUAL TABLE dfts_v USING fts5vocab('dfts', 'row')",
    )

    /** 분류 경로를 `a/b/c` 꼴로 맞춘다. 역슬래시는 `/` 로, 빈 단계와 앞뒤 공백은 없앤다. */
    fun normalizePath(path: String): String =
        path.replace('\\', '/').split('/').map { it.trim() }.filter { it.isNotEmpty() && it != "." }.joinToString("/")

    private val PART_SUFFIX = Regex("\\s\\(\\d+\\)$")

    /** 긴 절을 나눈 `제목 (2)` 꼴의 번호를 뗀 절 이름. 목차는 같은 절의 조각을 하나로 묶는다. */
    fun baseHeading(heading: String): String = heading.replace(PART_SUFFIX, "")

    /** `상위 > 하위` 로 편 절 제목의 깊이. */
    fun headingLevel(heading: String): Int = heading.split(" > ").size

    /** 팩 문서를 앱 전체에서 가리키는 문서 id. 내장 가이드 id 와 겹치지 않게 접두어를 붙인다. */
    fun articleId(packId: String, shard: Int, doc: Long): String = "pack:$packId:$shard:$doc"

    fun parseArticleId(id: String): Triple<String, Int, Long>? {
        if (!id.startsWith("pack:")) return null
        val p = id.split(':')
        if (p.size != 4) return null
        return Triple(p[1], p[2].toIntOrNull() ?: return null, p[3].toLongOrNull() ?: return null)
    }

    private val ID_RULE = Regex("[a-z0-9][a-z0-9_-]{0,63}")
    fun isValidId(id: String): Boolean = ID_RULE.matches(id)

    /**
     * 읽기 전용으로 열 때 쓰는 SQLite URI. `immutable=1` 은 파일이 바뀌지 않는다고 알려 잠금·저널 확인을 없앤다.
     * 팩은 내려받은 뒤 바뀌지 않으므로 안전하다. 드라이버에는 SQLITE_OPEN_URI 플래그를 함께 준다.
     */
    fun readOnlyUri(path: String): String {
        val p = path.replace('\\', '/')
        val sb = StringBuilder("file://")
        if (!p.startsWith("/")) sb.append('/')
        for (b in p.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xff
            val ch = c.toChar()
            if (ch.isLetterOrDigit() && c < 128 || ch in "-._~/:") sb.append(ch) else sb.append('%').append("%02X".format(c))
        }
        return sb.append("?immutable=1").toString()
    }
}

open class PackFormatException(message: String) : RuntimeException(message)

/** 이 앱이 읽는 것보다 새 포맷의 팩. 파일은 멀쩡하므로 지우지 않고 앱 업데이트를 기다린다. */
class PackTooNewException(message: String) : PackFormatException(message)

/** 팩을 만들 때 적는 메타. */
data class PackMeta(
    val id: String,
    val title: String,
    val lang: String = "ko",
    val version: String = "1",
    val description: String = "",
    val source: String = "",
    val license: String = "",
    val shard: Int = 1,
    val shardCount: Int = 1,
)

/** 열린 팩의 메타. 설정 화면 목록과 검색 통계에 쓴다. */
data class PackInfo(
    val id: String,
    val title: String,
    val lang: String,
    val version: String,
    val created: String,
    val description: String,
    val source: String,
    val license: String,
    val shard: Int,
    val shardCount: Int,
    val docCount: Long,
    val chunkCount: Long,
    val avgLen: Double,
    val path: String,
    val bytes: Long,
    /** 팩 포맷 번호. 2 이상이면 문서 층(분류·목차·핵심어)이 있다. */
    val format: Int = 1,
    /** v2: 이 샤드의 분류 경로별 문서 수(경로 정렬). v1 은 비어 있다. */
    val categories: Map<String, Long> = emptyMap(),
)
