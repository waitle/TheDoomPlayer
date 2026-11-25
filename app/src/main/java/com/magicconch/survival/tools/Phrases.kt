package com.magicconch.survival.tools

import org.json.JSONObject

/** 비상 문장 하나. [text] 는 언어 코드 → 문장. */
data class Phrase(val id: String, val category: String, val text: Map<String, String>)

data class PhraseLang(val code: String, val name: String)

class PhraseBook(val langs: List<PhraseLang>, val phrases: List<Phrase>) {
    /** [lang] 문장이 없으면 영어로 대신한다. */
    fun text(p: Phrase, lang: String): String = p.text[lang] ?: p.text["en"].orEmpty()

    val categories: List<String> get() = phrases.map { it.category }.distinct()

    companion object {
        const val ASSET = "phrases/phrases.json"
        val RTL = setOf("ar", "fa", "he")

        fun parse(json: String): PhraseBook {
            val root = JSONObject(json)
            val ls = root.getJSONArray("langs")
            val langs = (0 until ls.length()).map { ls.getJSONObject(it).let { o -> PhraseLang(o.getString("code"), o.getString("name")) } }
            val ps = root.getJSONArray("phrases")
            val phrases = (0 until ps.length()).map { i ->
                val o = ps.getJSONObject(i)
                val t = o.getJSONObject("t")
                Phrase(o.getString("id"), o.getString("cat"), t.keys().asSequence().associateWith { t.getString(it) })
            }
            return PhraseBook(langs, phrases)
        }
    }
}
