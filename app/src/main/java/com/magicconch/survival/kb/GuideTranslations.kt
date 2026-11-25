package com.magicconch.survival.kb

import android.content.Context

/**
 * 내장 가이드의 영어 번역(assets/kb_en). 원문과 같은 id 를 쓰고 제목과 본문만 바꿔 보여 준다.
 * 검색 색인과 AI 근거는 한국어 원문 그대로다. 번역이 없는 문서는 원문을 보여 준다.
 */
class GuideTranslations(private val ctx: Context) {
    private val english: Map<String, Article> by lazy {
        val files = ctx.assets.list(DIR)?.filter { it.endsWith(".md") }?.sorted().orEmpty()
        files.flatMap { f -> KnowledgeBase.parse(ctx.assets.open("$DIR/$f").bufferedReader(Charsets.UTF_8).use { it.readText() }) }
            .associateBy { it.id }
    }

    fun localized(a: Article, langCode: String): Article = pick(a, langCode, english)

    fun isTranslated(a: Article, langCode: String): Boolean = langCode != SOURCE_LANG && a.id in english

    companion object {
        const val DIR = "kb_en"
        const val SOURCE_LANG = "ko"

        /** 한국어 화면이면 원문, 그 밖의 언어면 영어 번역이 있을 때만 제목과 본문을 바꾼다. 분류·응급 표시는 원문 것을 지킨다. */
        fun pick(a: Article, langCode: String, english: Map<String, Article>): Article {
            if (langCode == SOURCE_LANG) return a
            val t = english[a.id] ?: return a
            return a.copy(title = t.title, body = t.body)
        }
    }
}
