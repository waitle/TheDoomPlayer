package com.magicconch.survival.kb.pack

/*
 * 자료 팩을 단계별로 훑어보는 API 의 결과 형식. AI 도구 층이 서재 → 팩 → 분류 → 문서 → 절 → 청크 순으로 내려가며 읽는다.
 * 안드로이드 형식에 기대지 않는 평범한 데이터 클래스다. 문서는 [PackLibrary.article] 과 같은 `pack:<id>:<샤드>:<번호>` id 로 가리킨다.
 */

/** 설치된 팩 하나(샤드를 합친 것). */
data class PackSummary(
    val id: String,
    val title: String,
    val description: String,
    val lang: String,
    val version: String,
    /** 샤드 가운데 가장 낮은 포맷 번호. 2 미만이면 분류·목차가 문서 분류와 청크에서 어림한 값이다. */
    val format: Int,
    val shardCount: Int,
    val docCount: Long,
    val chunkCount: Long,
    val bytes: Long,
)

/** 분류 경로(`응급/출혈`)와 그 경로에 바로 속한 문서 수. */
data class CategoryInfo(val path: String, val docCount: Long)

/** 문서 목록의 한 줄. [keywords] 는 빌드 때 고른 본문 핵심어 어간(v1 팩은 비어 있다). */
data class DocSummary(
    val articleId: String,
    val key: String,
    val title: String,
    val category: String,
    val path: String,
    val tags: List<String>,
    val chunkCount: Int,
    val keywords: List<String>,
    val emergency: Boolean = false,
    val source: String = "",
)

/** 파일 찾기의 문서 한 건. 본문에서 찾았으면 실제로 일치한 절·발췌·목차 번호를 함께 제공한다. */
data class DocSearchResult(val doc: DocSummary, val heading: String?, val preview: String, val sectionIndex: Int?, val chunkId: Long? = null) {
    val source: String get() = doc.source
}

/** 여러 샤드의 이름 일치를 본문 일치보다 먼저 정렬한 뒤 실제 표시할 문서만 읽는다. */
internal data class BrowseMatch(val docId: Long, val priority: Int, val chunkId: Long? = null, val heading: String? = null, val preview: String = "")

/** [PackLibrary.documents] 의 한 쪽. [total] 은 쪽과 상관없는 전체 문서 수다. */
data class DocPage(val packId: String, val category: String, val offset: Int, val total: Long, val docs: List<DocSummary>)

/** 목차 한 줄. 절은 [firstChunk]..[lastChunk] 청크를 덮는다. [level] 은 `상위 > 하위` 로 편 제목의 깊이다. */
data class OutlineSection(val index: Int, val heading: String, val level: Int, val firstChunk: Long, val lastChunk: Long)

data class DocOutline(val doc: DocSummary, val sections: List<OutlineSection>)

/** 청크 하나의 글. [chunkId] 는 샤드 안 청크 번호로, [PackLibrary.neighbors] 에 다시 넘긴다. */
data class ChunkText(val articleId: String, val chunkId: Long, val heading: String, val text: String)

/** 절 하나의 글. 긴 절은 여러 청크로 나뉘어 있으므로 [chunks] 를 이어 읽는다. */
data class SectionText(val articleId: String, val index: Int, val heading: String, val level: Int, val chunks: List<ChunkText>) {
    val text: String get() = chunks.joinToString("\n\n") { it.text }
}

/**
 * 1단계(문서 층) 검색이 고른 문서. [score] 는 문서 층에 든 질의 어간의 무게(서재 전체 idf) 합이고,
 * [bm25] 는 같은 점수끼리 가르는 문서 층 bm25 합(양수)이다.
 */
data class DocRoute(val docId: Long, val score: Double, val bm25: Double)

/**
 * 마지막 검색이 실제로 연 샤드 수(v1 샤드 제외). [bodyShards] 는 2단계에서 본문 색인을 찾은 v2 샤드 수로
 * [vocabShards] 를 포함하며, [PackFormat.MAX_BODY_SHARDS] + [PackFormat.MAX_VOCAB_SHARDS] 를 넘지 않는다.
 * [vocabShards] 는 문서 층 순위 밖에서 본문 낱말 조회(드문 낱말)로 고른 샤드 수다. 보통 [PackFormat.MAX_VOCAB_SHARDS] 이하이고,
 * 1단계가 비었을 때는 이 조회로만 고르므로 [PackFormat.MAX_BODY_SHARDS] + [PackFormat.MAX_VOCAB_SHARDS] 이하다.
 * [fallback] 은 1단계도 본문 낱말 조회도 아무것도 못 찾아 2단계를 모든 v2 샤드로 넓혔다는 뜻이다.
 */
data class SearchPlan(
    val v2Shards: Int,
    val v1Shards: Int,
    val routedShards: Int,
    val bodyShards: Int,
    val fallback: Boolean,
    val vocabShards: Int = 0,
)
