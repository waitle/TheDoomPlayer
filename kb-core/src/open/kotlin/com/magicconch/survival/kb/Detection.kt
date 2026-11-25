package com.magicconch.survival.kb

/*
 * 공개 저장소용 기본 구현. 배포판은 비공개 소스(src/private)의 같은 이름 객체로 빌드한다.
 * 앱이 돌 만큼만 단순하게 판단한다. 공개 API(이름·시그니처)는 비공개 구현과 같아야 한다.
 */

/** 앞 질문을 이어 묻는 짧은 말("왜?", "더 자세히")인지. */
object FollowUp {
    private val pattern = Regex("^\\s*(왜|그럼|그래서|계속|자세히|더 )")

    fun detect(text: String): Boolean = text.length <= 30 && pattern.containsMatchIn(text)

    /** "비 오면 어떻게 해?" 같은 조건 질문. 기본 구현은 이어지는 말로 보지 않는다. */
    fun isConditional(text: String): Boolean = false
}

/** 감정 표현을 검색어에서 빼는 일. 기본 구현은 하지 않는다. */
object Feelings {
    fun present(text: String): Boolean = false

    fun strip(text: String): String = text
}

/** 위급 키워드 감지. 응답을 기다리지 않고 해당 응급 문서 카드를 바로 보여 준다. */
object Triage {
    data class Alert(val articleId: String, val headline: String)

    private val rules: List<Pair<Regex, Alert>> = listOf(
        Regex("심정지|숨을? ?안 ?쉬|의식이? ?없|cpr") to Alert("cpr", "숨을 쉬지 않고 반응이 없으면 즉시 119에 신고하고 가슴압박을 시작하세요"),
        Regex("질식|목에 ?걸|choking") to Alert("choking", "숨을 못 쉬면 즉시 119에 신고하고 기도폐쇄 응급처치를 하세요"),
        Regex("대량 ?출혈|피가 ?안 ?멈|bleeding") to Alert("bleeding", "상처를 세게 직접 압박하고 119에 신고하세요"),
        Regex("아나필락시스") to Alert("anaphylaxis", "심한 알레르기 반응이 의심되면 즉시 119에 신고하세요"),
        Regex("익수|물에 ?빠졌") to Alert("drowning", "직접 뛰어들지 말고 119(바다 122)에 신고하세요"),
        Regex("뇌졸중|흉통|심근경색") to Alert("stroke-heart", "즉시 119에 신고하고 증상이 시작된 시각을 기록하세요"),
        Regex("경련|발작") to Alert("seizure", "주변 위험물을 치우고 머리를 보호하세요. 길어지면 119"),
        Regex("감전") to Alert("electric", "전원을 먼저 차단한 뒤 다가가고 119에 신고하세요"),
        Regex("일산화탄소|연탄가스") to Alert("co-smoke", "즉시 환기된 곳으로 옮기고 119에 신고하세요"),
        Regex("열사병") to Alert("heat-illness", "그늘로 옮겨 몸을 식히고 119에 신고하세요"),
        Regex("저체온") to Alert("hypothermia", "바람과 젖은 옷을 피해 몸을 감싸고 119에 신고하세요"),
        Regex("독버섯|농약|중독") to Alert("poison", "억지로 토하게 하지 말고 즉시 119에 신고하세요"),
    )

    /** [lang] 은 카드 문구의 언어 코드. 한국어가 아니면 [MultiKeywords] 의 번역 문구를 쓴다. */
    fun detect(text: String, lang: String = "ko"): Alert? {
        val t = text.lowercase()
        // 흉통은 뇌졸중과 같은 문서를 열지만 번역 문구는 따로 있다.
        val (alert, headlineKey) = rules.firstOrNull { it.first.containsMatchIn(t) }?.second?.let { it to it.articleId }
            ?: MultiKeywords.triageArticle(t)?.let { id ->
                val articleId = if (id == MultiKeywords.CHEST_PAIN_ID) "stroke-heart" else id
                rules.firstOrNull { it.second.articleId == articleId }?.second?.let { it to id }
            }
            ?: return null
        if (lang == "ko") return alert
        return MultiKeywords.headline(headlineKey, lang)?.let { alert.copy(headline = it) } ?: alert
    }
}
