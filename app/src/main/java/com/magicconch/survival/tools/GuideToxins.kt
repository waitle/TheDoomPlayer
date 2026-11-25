package com.magicconch.survival.tools

import com.magicconch.survival.kb.guide.FieldGuideFormat.Danger
import org.json.JSONObject

/** 도감 종 하나의 독 정보. [toxin] 이 빈 문자열이면 성분을 모르는 것이다. */
data class ToxinInfo(val toxin: String, val symptoms: String, val aid: String)

/**
 * assets/fieldguide/toxins.json(tools/field_guide/toxins.py 가 만든다). 도감 팩과 따로 앱에 들어 있어 팩을 다시 받지 않아도 된다.
 * 학명 → 속 → 위험 동물 무리 순으로 찾고, 못 찾은 치명·독성 종은 분류별 일반 안내를 쓴다. 식용·무해·미상은 독 정보가 없다.
 */
class GuideToxins(
    private val profiles: Map<String, ToxinInfo>,
    private val species: Map<String, String>,
    private val genus: Map<String, String>,
    private val group: Map<String, String>,
    private val fallback: Map<String, String>,
) {
    fun of(cat: String, sci: String, danger: String, grp: String): ToxinInfo? {
        if (danger in NONE) return null
        val id = species[sci]
            ?: genus[sci.substringBefore(' ')]
            ?: group[grp]
            ?: fallback[cat]?.takeIf { danger in SEVERE }
            ?: return null
        return profiles[id]
    }

    companion object {
        const val ASSET = "fieldguide/toxins.json"
        private val NONE = setOf(Danger.EDIBLE, Danger.HARMLESS, Danger.UNKNOWN, "")
        private val SEVERE = setOf(Danger.DEADLY, Danger.TOXIC, Danger.PSYCHOACTIVE)

        /** [lang] 글이 없는 항목은 영어를 쓴다. */
        fun parse(json: String, lang: String): GuideToxins {
            val root = JSONObject(json)
            val ps = root.getJSONObject("profiles")
            val profiles = ps.keys().asSequence().associateWith { id ->
                val p = ps.getJSONObject(id)
                val t = p.optJSONObject(lang) ?: p.getJSONObject("en")
                ToxinInfo(t.optString("toxin"), t.optString("symptoms"), t.optString("aid"))
            }
            fun map(name: String): Map<String, String> {
                val o = root.optJSONObject(name) ?: return emptyMap()
                return o.keys().asSequence().associateWith { o.getString(it) }
            }
            return GuideToxins(profiles, map("species"), map("genus"), map("group"), map("fallback"))
        }
    }
}
