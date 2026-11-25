package com.magicconch.survival.kb

import com.magicconch.survival.kb.pack.PackLibrary

/**
 * 내장 가이드와 자료 팩을 함께 근거로 고른다.
 * 주제 추적(이어지는 질문·응급 카드)은 [ChatRetriever] 가 하고, 팩에는 그가 실제로 검색한 글을 그대로 묻는다.
 * 내장 가이드는 짧은 요약이고 팩은 긴 원문이므로 자리를 절반씩 나누되, 한쪽이 모자라면 다른 쪽이 채운다.
 */
class HybridRetriever(private val kb: KnowledgeBase, private val packs: PackLibrary) {
    private val builtIn = ChatRetriever(kb)

    /** 이어지고 있는 응급 상황의 카드([ChatRetriever.ongoing]). */
    val ongoing: Triage.Alert? get() = builtIn.ongoing

    /** 아직 떠나지 않은 응급 상황의 카드([ChatRetriever.standing]). 이번 턴이 잇지 않았어도 값이 있다. */
    val standing: Triage.Alert? get() = builtIn.standing

    /** 이번 턴이 이어 말한 상황의 기준 문서([ChatRetriever.anchored]). */
    val anchored: String? get() = builtIn.anchored

    /** 직전 턴에 실제로 근거로 붙은 문서([ChatRetriever.inUse]). 자료 팩의 문서도 든다. */
    val inUse: Set<String> get() = builtIn.inUse

    /** 턴을 조립한 뒤에 부른다: 근거로 붙인 문서와 판단기가 뺀 문서([ChatRetriever.used]). */
    fun used(attached: Collection<String>, dismissed: Collection<String> = emptyList()) = builtIn.used(attached, dismissed)

    fun retrieve(question: String, alert: Triage.Alert?, limit: Int = 3, link: Continuity = Continuity.NONE): List<Hit> {
        val base = builtIn.retrieve(question, alert, limit, link)
        if (packs.isEmpty) return base
        val text = builtIn.lastSearchText?.takeIf { it.isNotBlank() } ?: return base
        val query = if (alert != null) "${kb.article(alert.articleId)?.title.orEmpty()} $text" else text
        val extra = runCatching { packs.retrieve(query, k = limit, wholeQuestion = question) }.getOrDefault(emptyList())
        if (extra.isEmpty()) return base
        if (base.isEmpty()) return extra
        val merged = LinkedHashSet<Hit>()
        merged += base.take((limit + 1) / 2)
        merged += extra.take(limit - merged.size)
        merged += base
        merged += extra
        return merged.take(maxOf(limit, base.size))
    }

    /**
     * 직전 [retrieve]의 글로 넓게 찾은 후보. 내장 가이드와 팩을 번갈아 놓는다. 판단기가 고르기 전에는 근거로 쓰지 않는다.
     *
     * 내장 가이드의 몫(절반, 팩이 모자라면 그만큼 더)을 먼저 정하고 그 수만큼만 내장 후보를 뽑는다.
     * [limit]개를 뽑아 놓고 번갈아 자르면, 태그가 맞아 끝자리에 들어온 내장 문서([KnowledgeBase.candidates])가 팩에 밀려 잘린다.
     */
    fun candidates(limit: Int = 7): List<Hit> {
        if (packs.isEmpty) return builtIn.candidates(limit)
        val text = builtIn.lastSearchText?.takeIf { it.isNotBlank() } ?: return builtIn.candidates(limit)
        val found = runCatching { packs.search(text, k = limit) }.getOrDefault(emptyList())
        val base = builtIn.candidates(maxOf((limit + 1) / 2, limit - found.size))
        val extra = found.take(limit - base.size)
        val out = ArrayList<Hit>()
        for (n in 0 until maxOf(base.size, extra.size)) {
            base.getOrNull(n)?.let { out += it }
            extra.getOrNull(n)?.let { out += it }
        }
        return out.take(limit)
    }

    /** 내장 가이드 문서의 절을 직전 검색에 맞는 순서로([ChatRetriever.sections]). 자료 팩의 문서면 비어 있다. */
    fun sections(articleId: String, limit: Int = 3): List<Hit> = builtIn.sections(articleId, limit)

    fun reset() = builtIn.reset()
}
