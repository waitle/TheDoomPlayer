package com.magicconch.survival.appearance

/**
 * 휴대폰에 뜬 알림이 재난문자(셀 방송·긴급재난문자)인지 가리고, 본문에서 재난 종류를 추정한다.
 * 일반 앱은 셀 방송을 직접 받을 수 없어(시스템 권한) 기기의 재난문자 앱이 띄운 알림을 읽는다.
 */
object EmergencyAlert {
    data class Alert(val text: String, val guess: String?)

    /** 셀 방송 수신 앱. 이 앱이 띄운 알림은 제목과 상관없이 재난문자로 본다. */
    private val CB_PACKAGES = setOf(
        "com.android.cellbroadcastreceiver",
        "com.android.cellbroadcastreceiver.module",
        "com.google.android.cellbroadcastreceiver",
        "com.samsung.android.cellbroadcastreceiver",
        "com.sec.android.app.cmas",
        "com.lge.cmas",
    )

    /** 문자 앱이 재난문자를 대화처럼 보여 줄 때 제목(보낸 사람)에 들어가는 말. 공백을 지우고 소문자로 비교한다. */
    private val TITLE_MARKERS = listOf(
        "위급재난", "긴급재난", "재난문자", "안전안내문자", "재난안전",
        "emergencyalert", "presidentialalert", "nationalalert", "extremealert", "severealert",
        "wirelessemergency", "publicsafety", "amberalert", "緊急速報", "緊急地震速報", "警报", "預警",
    )

    /** 낮은 등급(안전 안내·실종 경보·시험). 재난 종류가 짚일 때만 물어본다. */
    private val LOW_TIER = listOf("안전안내", "실종", "amber", "publicsafety", "test", "시험")

    /** 순서가 중요하다: '지진해일'은 지진보다 해일로, '산불'은 화재보다 먼저 본다. */
    private val KEYWORDS: List<Pair<String, List<String>>> = listOf(
        "tsunami" to listOf("지진해일", "해일", "쓰나미", "tsunami", "津波"),
        "earthquake" to listOf("지진", "earthquake", "地震"),
        "nuclear" to listOf("방사능", "방사선", "원전", "원자력", "radiation", "radiological", "nuclear", "放射"),
        "war" to listOf("공습", "민방공", "미사일", "경계경보", "전쟁", "air raid", "missile", "attack", "ミサイル", "空袭"),
        "wildfire" to listOf("산불", "wildfire", "bushfire", "forest fire", "山火"),
        "fire" to listOf("화재", "fire", "火災", "火灾"),
        "flood" to listOf("호우", "홍수", "침수", "범람", "하천", "방류", "flood", "flash flood", "大雨", "洪水"),
        "storm" to listOf("태풍", "강풍", "폭풍", "typhoon", "hurricane", "cyclone", "tornado", "storm", "台風", "台风"),
    )

    /** 재난문자면 본문과 추정 종류를, 아니면 null 을 준다. [ongoing] 인 고정 알림은 보지 않는다. */
    fun parse(pkg: String, title: String?, text: String?, ongoing: Boolean = false): Alert? {
        if (ongoing) return null
        val t = title.orEmpty()
        val body = text.orEmpty().trim()
        val nt = norm(t)
        val fromCb = pkg in CB_PACKAGES || pkg.contains("cellbroadcast")
        val marked = TITLE_MARKERS.any { nt.contains(it) }
        if (!fromCb && !marked) return null
        if (body.isEmpty() && t.isBlank()) return null
        val guess = guess("$t\n$body")
        val low = LOW_TIER.any { nt.contains(it) }
        if (low && guess == null) return null
        return Alert(body.ifEmpty { t.trim() }, guess)
    }

    /** 본문에서 재난 종류([com.magicconch.survival.kb.DisasterGuides] 의 id)를 짐작한다. 모르면 null. */
    fun guess(text: String): String? {
        val lower = text.lowercase()
        return KEYWORDS.firstOrNull { (_, words) -> words.any { w -> matches(lower, w) } }?.first
    }

    // 영어 단어는 'fire' 가 'firework' 같은 말에 걸리지 않게 단어 단위로 본다.
    private fun matches(lower: String, word: String): Boolean =
        if (word.all { it.code < 128 }) Regex("\\b" + Regex.escape(word) + "\\b").containsMatchIn(lower) else lower.contains(word)

    private fun norm(s: String) = s.lowercase().filterNot { it.isWhitespace() }
}
