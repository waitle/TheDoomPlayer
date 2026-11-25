package com.magicconch.survival.i18n

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.telephony.TelephonyManager
import java.util.Locale

/**
 * 앱 표시 언어. 기본값("system")은 휴대폰 언어를 그대로 따르고, 설정에서 고르면 그 언어로 고정한다.
 * 지원하지 않는 언어의 휴대폰은 영어(기본 리소스)로 보인다.
 */
object AppLocale {
    const val SYSTEM = "system"

    data class Lang(val code: String, val nativeName: String, val englishName: String)

    val supported = listOf(
        Lang("en", "English", "English"),
        Lang("ko", "한국어", "Korean"),
        Lang("zh", "中文", "Chinese"),
        Lang("ja", "日本語", "Japanese"),
        Lang("es", "Español", "Spanish"),
        Lang("fr", "Français", "French"),
        Lang("ru", "Русский", "Russian"),
        Lang("uk", "Українська", "Ukrainian"),
        Lang("ar", "العربية", "Arabic"),
        Lang("fa", "فارسی", "Persian"),
        Lang("he", "עברית", "Hebrew"),
        Lang("tr", "Türkçe", "Turkish"),
    )

    private fun normalize(language: String) = if (language == "iw") "he" else language

    /** [pref] 가 "system" 이면 휴대폰의 현재 로케일, 아니면 고른 언어. */
    fun effectiveLocale(pref: String): Locale =
        if (pref == SYSTEM || pref.isBlank()) Locale.getDefault() else Locale.forLanguageTag(pref)

    /** 앱이 실제로 보여 주는 언어 코드(지원 목록 안의 값). 모르는 언어는 en. */
    fun effectiveCode(pref: String): String {
        val l = normalize(effectiveLocale(pref).language)
        return if (supported.any { it.code == l }) l else "en"
    }

    fun englishName(pref: String): String = supported.first { it.code == effectiveCode(pref) }.englishName

    /** 이 언어로 리소스를 읽는 Context. "system" 이면 그대로 돌려준다. */
    fun wrap(base: Context, pref: String): Context {
        if (pref == SYSTEM || pref.isBlank()) return base
        val loc = Locale.forLanguageTag(pref)
        val cfg = Configuration(base.resources.configuration)
        cfg.setLocale(loc)
        cfg.setLayoutDirection(loc)
        return base.createConfigurationContext(cfg)
    }

    /** 휴대폰의 국가 코드(대문자 ISO 3166). 로케일에 국가가 없으면 SIM 국가를 쓰고, 그래도 없으면 빈 문자열. */
    fun deviceCountry(ctx: Context): String {
        Locale.getDefault().country.takeIf { it.length == 2 }?.let { return it.uppercase(Locale.ROOT) }
        val sim = runCatching { (ctx.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager)?.simCountryIso }.getOrNull()
        return sim?.takeIf { it.length == 2 }?.uppercase(Locale.ROOT).orEmpty()
    }
}

/** 앱 언어 설정이 적용된 Context. Application·Service 의 기본 Context 는 설정을 따르지 않으므로 화면 밖 문자열은 이것으로 읽는다. */
fun Context.localized(): Context = AppLocale.wrap(this, com.magicconch.survival.data.Prefs(this).language)

fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}
