package com.magicconch.survival.kb

import android.content.Context
import androidx.annotation.StringRes
import com.magicconch.survival.R
import com.magicconch.survival.data.Prefs
import com.magicconch.survival.i18n.AppLocale

/**
 * AI 탭에서 버튼 한 번으로 바로 보여 주는 재난 상황별 기본 대처 요령.
 * LLM 이 필요 없고(모델 미설치·로딩 중에도 동작) 항상 같은 내용이 나온다.
 * 자세한 내용은 [articleId] 가이드 문서로 이어진다. 일반 참고용이며 공식 안내(재난문자·방송·구조대)가 우선한다.
 * 본문은 assets/disaster/<언어코드>/<id>.md 에 있다. [DisasterGuides.markdown] 으로 읽는다.
 */
data class DisasterGuide(val id: String, val emoji: String, @StringRes val titleRes: Int, val articleId: String?)

object DisasterGuides {
    val all: List<DisasterGuide> = listOf(
        DisasterGuide("earthquake", "🌍", R.string.ch_guide_earthquake, "disaster-earthquake"),
        DisasterGuide("tsunami", "🌊", R.string.ch_guide_tsunami, "disaster-earthquake"),
        DisasterGuide("war", "🚨", R.string.ch_guide_war, "disaster-civil"),
        DisasterGuide("nuclear", "☢️", R.string.ch_guide_nuclear, "disaster-civil"),
        DisasterGuide("fire", "🔥", R.string.ch_guide_fire, "disaster-fire"),
        DisasterGuide("wildfire", "🌲", R.string.ch_guide_wildfire, "disaster-wildfire"),
        DisasterGuide("flood", "🌧️", R.string.ch_guide_flood, "disaster-flood"),
        DisasterGuide("storm", "🌀", R.string.ch_guide_storm, "disaster-typhoon"),
    )

    fun byId(id: String): DisasterGuide? = all.firstOrNull { it.id == id }

    /** 앱 언어의 본문. 그 언어 파일이 없으면 영어로 대체한다. 둘 다 없으면 빈 문자열. */
    fun markdown(ctx: Context, id: String): String {
        val code = AppLocale.effectiveCode(Prefs(ctx).language)
        return read(ctx, code, id) ?: read(ctx, "en", id) ?: ""
    }

    private fun read(ctx: Context, code: String, id: String): String? =
        runCatching { ctx.assets.open("disaster/$code/$id.md").bufferedReader(Charsets.UTF_8).use { it.readText() } }.getOrNull()
}
