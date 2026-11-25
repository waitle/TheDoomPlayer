package com.magicconch.survival.tools

import android.content.Context
import android.telephony.TelephonyManager
import androidx.annotation.StringRes
import com.magicconch.survival.R
import com.magicconch.survival.data.Prefs
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import java.util.Locale

enum class EmergencyKind(@StringRes val label: Int) {
    MEDICAL(R.string.em_medical),
    FIRE(R.string.em_fire),
    POLICE(R.string.em_police),
    COAST(R.string.em_coast),
}

/** 한 번호가 맡는 일. 같은 번호가 여러 일을 맡으면 한 줄로 묶인다. */
data class EmergencyLine(val number: String, val kinds: List<EmergencyKind>)

/** 한 나라의 긴급 번호. [known] 이 false 면 표에 없는 나라라 GSM 공통 번호(112)를 대신 보여 주는 것이다. */
data class EmergencySet(
    val country: String,
    val medical: String,
    val fire: String,
    val police: String,
    val coast: String? = null,
    val known: Boolean = true,
) {
    /** 다이얼 버튼 하나에 쓸 대표 번호(구급). */
    val primary: String get() = medical

    val lines: List<EmergencyLine>
        get() {
            val pairs = buildList {
                add(medical to EmergencyKind.MEDICAL)
                add(fire to EmergencyKind.FIRE)
                add(police to EmergencyKind.POLICE)
                coast?.let { add(it to EmergencyKind.COAST) }
            }
            return pairs.groupBy({ it.first }, { it.second }).map { EmergencyLine(it.key, it.value) }
        }
}

/**
 * 나라별 긴급 번호 표. 인터넷 없이 쓰는 앱이라 표를 앱 안에 둔다.
 * 번호는 바뀔 수 있고 지역마다 다른 나라도 있으므로, 화면에는 "여행 전에 직접 확인" 안내를 함께 보여 준다.
 */
object EmergencyNumbers {
    const val AUTO = "auto"
    private const val PREF = "em_country"

    private fun same(country: String, n: String) = EmergencySet(country, n, n, n)

    /** 구급·소방·경찰이 모두 112 인 나라(유럽 공통 번호). */
    private val all112 = listOf(
        "AT", "BE", "BG", "HR", "CY", "CZ", "DK", "EE", "FI", "FR", "DE", "GR", "HU", "IE", "IT", "LV", "LT", "LU",
        "MT", "NL", "PL", "PT", "RO", "SK", "SI", "ES", "SE", "IS", "NO", "LI", "CH", "TR", "IN",
    )

    private val table: Map<String, EmergencySet> = buildMap {
        all112.forEach { put(it, same(it, "112")) }
        listOf("US", "CA", "MX", "PH").forEach { put(it, same(it, "911")) }
        listOf("GB", "HK", "MY").forEach { put(it, same(it, "999")) }
        put("KR", EmergencySet("KR", "119", "119", "112", "122"))
        put("JP", EmergencySet("JP", "119", "119", "110", "118"))
        put("CN", EmergencySet("CN", "120", "119", "110"))
        put("TW", EmergencySet("TW", "119", "119", "110"))
        put("SG", EmergencySet("SG", "995", "995", "999"))
        put("AU", same("AU", "000"))
        put("NZ", same("NZ", "111"))
        put("RU", EmergencySet("RU", "103", "101", "102"))
        put("UA", EmergencySet("UA", "103", "101", "102"))
        put("IL", EmergencySet("IL", "101", "102", "100"))
        put("IR", EmergencySet("IR", "115", "125", "110"))
        put("SA", EmergencySet("SA", "997", "998", "999"))
        put("AE", EmergencySet("AE", "998", "997", "999"))
        put("EG", EmergencySet("EG", "123", "180", "122"))
        put("BR", EmergencySet("BR", "192", "193", "190"))
        put("AR", EmergencySet("AR", "107", "100", "911"))
        put("CL", EmergencySet("CL", "131", "132", "133"))
        put("CO", same("CO", "123"))
        put("TH", EmergencySet("TH", "1669", "199", "191"))
        put("VN", EmergencySet("VN", "115", "114", "113"))
        put("ID", EmergencySet("ID", "119", "113", "110"))
    }

    /** 고를 수 있는 나라 코드(알파벳 순). */
    val countries: List<String> = table.keys.sorted()

    fun forCountry(iso: String?): EmergencySet {
        val c = iso.orEmpty().trim().uppercase(Locale.ROOT)
        return table[c] ?: EmergencySet(c, "112", "112", "112", known = false)
    }

    /**
     * 지금 있는 나라를 고른다. 접속한 기지국의 나라가 가장 믿을 만하고(로밍 중에도 현지를 가리킨다),
     * 신호가 없으면 SIM, 그것도 없으면 휴대폰 지역 설정을 쓴다.
     */
    fun pickCountry(network: String?, sim: String?, locale: String?): String =
        listOf(network, sim, locale).firstOrNull { it != null && it.trim().length == 2 }?.trim()?.uppercase(Locale.ROOT).orEmpty()

    fun detectCountry(ctx: Context): String {
        val tm = runCatching { ctx.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager }.getOrNull()
        val net = runCatching { tm?.networkCountryIso }.getOrNull()
        val sim = runCatching { tm?.simCountryIso }.getOrNull()
        return pickCountry(net, sim, Locale.getDefault().country)
    }

    /** 설정에서 고른 나라. [AUTO] 면 자동 판별. */
    fun chosen(prefs: Prefs): String = prefs.getString(PREF, AUTO)?.ifBlank { AUTO } ?: AUTO

    fun choose(prefs: Prefs, country: String) = prefs.putString(PREF, country)

    fun current(ctx: Context): EmergencySet {
        val pick = chosen(Prefs(ctx))
        return forCountry(if (pick == AUTO) detectCountry(ctx) else pick)
    }

    fun countryName(iso: String): String =
        if (iso.length == 2) Locale("", iso).getDisplayCountry(Locale.getDefault()).ifBlank { iso } else iso
}

/** "119 구급 · 소방" 처럼 번호와 맡은 일을 한 줄로. */
fun EmergencyLine.label(ctx: Context): String = number + " " + kinds.joinToString(" · ") { ctx.getString(it.label) }

/** 화면에서 쓰는 지금 나라의 긴급 번호. */
@Composable
fun rememberEmergency(): EmergencySet {
    val ctx = LocalContext.current
    return remember { EmergencyNumbers.current(ctx) }
}

/**
 * 번역 문구에 박힌 한국 번호(119 구급·소방, 112 경찰, 122 해상)를 지금 나라의 번호로 바꾼다.
 * 한국이면 글이 그대로다. 표에 없는 나라는 [EmergencySet] 의 대체 번호(112)가 들어간다.
 */
fun EmergencySet.localize(text: String): String =
    if (country == "KR") text
    else text.replace("119", primary).replace("112", police).replace("122", coast ?: primary)

/** 119 가 박힌 기존 번역 문구("📞 119 다이얼 열기")의 번호만 지금 나라 것으로 바꾼다. */
fun dialLabel(template: String, number: String): String = template.replace("119", number)
