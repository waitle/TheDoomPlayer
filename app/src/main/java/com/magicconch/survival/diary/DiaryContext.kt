package com.magicconch.survival.diary

import java.time.LocalDate

/**
 * 질문에 일지가 필요한지 가리고, 필요하면 프롬프트에 붙일 만큼만 골라 짧게 옮긴다.
 * 안드로이드에 기대지 않는 순수 함수라 단위 테스트로 규칙을 고정한다.
 *
 * 일지는 사용자가 쓴 사적인 기록이고 매 턴 다시 처리되는 입력을 늘린다. 그래서 두 경우에만 붙인다.
 *  1. 질문이 일지를 직접 가리킬 때("일지에 뭐라고 썼지", "어제 일기 요약해줘", "diary").
 *  2. 질문이 일지의 낱말과 여러 개 겹칠 때(일지에 쓴 일을 다시 물을 때). 한 낱말만 겹치는 것은 우연으로 본다.
 * 번역된 낱말은 원어민 검수 전이다. 놓치는 표현은 아래 표에 추가한다.
 */
object DiaryContext {
    /** [entries] 가 비어 있어도 [explicit] 이면 "기록 없음"을 알려야 모델이 지어내지 않는다. */
    data class Selection(val entries: List<DiaryEntry>, val explicit: Boolean) {
        val isEmpty: Boolean get() = entries.isEmpty() && !explicit
    }

    val NONE = Selection(emptyList(), false)

    private fun rx(vararg parts: String) = Regex(parts.joinToString("|"))

    /** 일지를 직접 가리키는 말. 언어 구분 없이 한꺼번에 검사한다. 입력은 소문자로 바꿔 비교한다. */
    private val DIARY_WORDS = rx(
        "일지|일기|다이어리|내 기록|적어 ?(둔|놓은|뒀)|써 ?(둔|놓은|뒀)|기록(해 ?)?(둔|놓은|뒀|한 )",
        "diary|journal|my (log|entries)|did i (write|note|record|log)|i (wrote|noted|recorded|logged)",
        "日记|日志|日誌",
        "日記|日誌|ダイアリー",
        "diario|bit[aá]cora",
        "carnet|mon journal",
        "дневник",
        "щоденник",
        "günce|günlüğ|gunlugum",
        "مذكرات|مذكراتي|يوميات",
        "دفتر ?خاطرات|خاطرات من|یادداشت روزانه",
        "יומן|יומני",
    )

    private val TODAY = rx("오늘", "today|tonight|this morning", "今日|きょう|今天", "hoy", "aujourd'hui", "сегодня", "сьогодні", "bugün")
    private val YESTERDAY = rx("어제", "yesterday", "昨日|きのう|昨天", "ayer", "(?<![\\p{L}-])hier", "вчера", "вчора", "(?<![\\p{L}])dün")
    private val DAY_BEFORE = rx(
        "그저께|그제|엊그제", "day before yesterday", "一昨日|おととい|前天", "anteayer|antes de ayer", "avant-hier", "позавчера", "позавчора", "evvelki gün|evvelsi gün",
    )
    private val RECENT = rx(
        "지난 ?주|이번 ?주|일주일|최근|요즘|며칠", "last week|this week|past week|recent|lately|these days|past few days",
        "先週|今週|最近|上周|上週|这周|本周", "semana pasada|esta semana|últimos días|reciente", "semaine dernière|cette semaine|récemment|derniers jours",
        "на прошлой неделе|на этой неделе|недавно|последние дни", "минулого тижня|цього тижня|нещодавно|останні дні", "geçen hafta|bu hafta|son günler",
    )
    private val DAYS_AGO = Regex("(\\d{1,2}) ?(?:일 ?전|days? ago|日前|天前|días|jours)")
    private val ISO_DATE = Regex("(\\d{4})-(\\d{1,2})-(\\d{1,2})")
    private val MONTH_DAY = Regex("(\\d{1,2}) ?(?:월|月) ?(\\d{1,2}) ?(?:일|日|号|號)")

    /** 낱말 겹침에서 뺄 흔한 말. 이런 말이 일지에도 질문에도 있다고 일지를 가리키는 것은 아니다. */
    private val STOP = setOf(
        "오늘", "어제", "내일", "너무", "정말", "그리고", "하지만", "그래서", "지금", "아주", "조금", "이제", "계속", "다시", "그냥", "있어", "없어", "했다", "했어",
        "the", "and", "for", "with", "was", "that", "this", "have", "had", "but", "not", "you", "are", "what", "how", "can", "today",
    )

    private const val MIN_OVERLAP = 2
    private const val RECENT_DAYS = 7L

    private fun isHangul(c: Char) = c in '가'..'힣'

    /** 낱말 하나에서 질문과 맞춰 볼 후보. 한국어는 조사가 붙은 낱말("개울에서")의 앞부분도 본다. */
    private fun candidates(word: String): List<String> {
        val out = arrayListOf(word)
        if (word.any(::isHangul) && word.length >= 3) {
            out += word.dropLast(1)
            if (word.length >= 4) out += word.dropLast(2)
        }
        return out.filter { it.length >= 2 && it !in STOP }
    }

    private val SPLIT = Regex("[^\\p{L}\\p{N}]+")

    private fun words(e: DiaryEntry): Set<String> =
        (e.title + " " + e.body + " " + e.supplies.joinToString(" ") { it.name })
            .lowercase().split(SPLIT)
            // 영문 두 글자("is", "to")는 우연히 겹치기 쉽다.
            .filter { w -> w.length >= 2 && !(w.all { it.code < 128 } && w.length < 3) }
            .toSet()

    /** 질문에 일지의 낱말이 몇 개나 나오는지. */
    internal fun overlap(question: String, e: DiaryEntry): Int {
        val q = question.lowercase()
        return words(e).count { w -> candidates(w).any { q.contains(it) } }
    }

    /** 질문이 가리키는 날들. 오늘·어제·그제·"3일 전"·"11월 5일"·"2026-11-05". */
    internal fun datesIn(question: String, today: LocalDate): Set<LocalDate> {
        val q = question.lowercase()
        val out = linkedSetOf<LocalDate>()
        val dayBefore = DAY_BEFORE.containsMatchIn(q)
        if (dayBefore) out += today.minusDays(2)
        // "day before yesterday" 에는 yesterday 가 들어 있다.
        else if (YESTERDAY.containsMatchIn(q)) out += today.minusDays(1)
        if (TODAY.containsMatchIn(q)) out += today
        DAYS_AGO.findAll(q).forEach { m -> m.groupValues[1].toLongOrNull()?.takeIf { it in 1..60 }?.let { out += today.minusDays(it) } }
        ISO_DATE.findAll(q).forEach { m ->
            runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull()?.let { out += it }
        }
        MONTH_DAY.findAll(q).forEach { m ->
            val mo = m.groupValues[1].toInt(); val d = m.groupValues[2].toInt()
            val thisYear = runCatching { LocalDate.of(today.year, mo, d) }.getOrNull() ?: return@forEach
            // 앞으로 올 날짜의 일지는 있을 수 없으므로 작년으로 본다.
            out += if (thisYear.isAfter(today)) thisYear.minusYears(1) else thisYear
        }
        return out
    }

    fun pointsAtDiary(question: String): Boolean = DIARY_WORDS.containsMatchIn(question.lowercase())

    /**
     * [max] 개 이하의 일지를 고른다. 일지를 직접 가리키면 (그 날짜 > 최근 일주일 > 낱말이 겹치는 것 > 가장 최근) 순,
     * 직접 가리키지 않으면 낱말이 [MIN_OVERLAP] 개 이상 겹치는 것만 뽑는다. 결과는 최신순이다.
     */
    fun select(question: String, entries: List<DiaryEntry>, today: LocalDate, max: Int): Selection {
        if (max <= 0 || question.isBlank()) return NONE
        val explicit = pointsAtDiary(question)
        val sorted = DiaryLogic.sorted(entries)
        val dates = datesIn(question, today).map { it.toString() }.toSet()

        val scored = sorted.map { it to overlap(question, it) }
        val onDates = if (dates.isEmpty()) emptyList() else scored.filter { it.first.date in dates }

        val picked: List<DiaryEntry> = when {
            explicit && dates.isNotEmpty() -> onDates.sortedByDescending { it.second }.map { it.first }
            explicit && RECENT.containsMatchIn(question.lowercase()) -> {
                val from = today.minusDays(RECENT_DAYS).toString()
                sorted.filter { it.date >= from && it.date <= today.toString() }
            }
            explicit -> scored.filter { it.second >= 1 }.sortedByDescending { it.second }.map { it.first }
                .ifEmpty { sorted }
            // 날짜를 짚으면서 그날 일지의 낱말이 하나라도 겹치면 일지를 가리킨 것으로 본다.
            else -> (onDates.filter { it.second >= 1 } + scored.filter { it.second >= MIN_OVERLAP })
                .distinctBy { it.first.id }.sortedByDescending { it.second }.map { it.first }
        }
        val out = DiaryLogic.sorted(picked.take(max))
        return Selection(out, explicit)
    }

    private fun num(d: Double) = if (d == Math.floor(d) && d < 1e9) d.toLong().toString() else "%.1f".format(java.util.Locale.ROOT, d)

    private const val MAX_SUPPLIES = 5

    private fun line(e: DiaryEntry, moodLabel: (Mood) -> String, bodyChars: Int): String = buildString {
        append(e.date).append(' ').append(e.mood.emoji).append(' ').append(moodLabel(e.mood))
        if (e.title.isNotBlank()) append(" | ").append(e.title.trim().take(60))
        val body = e.body.trim().replace(Regex("\\s*\\n\\s*"), " ")
        if (body.isNotEmpty()) append('\n').append(if (body.length > bodyChars) body.take(bodyChars).trimEnd() + "…" else body)
        if (e.supplies.isNotEmpty()) {
            append("\n+ ")
            append(e.supplies.take(MAX_SUPPLIES).joinToString(", ") { "${it.name} ${num(it.qty)}${it.unit}" })
            if (e.supplies.size > MAX_SUPPLIES) append(" +").append(e.supplies.size - MAX_SUPPLIES)
        }
    }

    /** 머리말 없이 일지만 옮긴 글. AI 가 꺼져 있을 때 채팅에 그대로 보여 주는 데도 쓴다. */
    fun entriesText(entries: List<DiaryEntry>, maxChars: Int, moodLabel: (Mood) -> String): String =
        keptLines(entries, maxChars, moodLabel).joinToString("\n\n")

    /** [maxChars] 안에 실제로 들어가는 일지 건수. "일지 N건 참고" 표시가 모델이 읽은 것과 같게 한다. */
    fun keptCount(entries: List<DiaryEntry>, maxChars: Int, moodLabel: (Mood) -> String): Int =
        keptLines(entries, maxChars, moodLabel).size

    private fun keptLines(entries: List<DiaryEntry>, maxChars: Int, moodLabel: (Mood) -> String): List<String> {
        if (entries.isEmpty()) return emptyList()
        // 한 건이 예산을 다 쓰지 않도록 본문 길이를 건수로 나눠 준다.
        val perEntry = (maxChars / entries.size).coerceIn(80, 400)
        val kept = ArrayList<String>()
        var used = 0
        for (e in entries) {
            val s = line(e, moodLabel, perEntry)
            if (kept.isNotEmpty() && used + s.length > maxChars) break
            kept += s; used += s.length
        }
        return kept
    }

    /**
     * 프롬프트에 붙일 "[내 일지]" 덩어리. 붙일 것이 없으면 빈 문자열이다.
     * 머리말에 쓰는 법을 같이 적어 두면 일지가 붙은 턴에만 입력이 늘고, 시스템 프롬프트는 그대로다.
     * [maxChars] 를 넘기면 오래된 일지부터 뺀다(가장 최근 하나는 본문을 줄여서라도 남긴다).
     */
    fun render(sel: Selection, today: LocalDate, maxChars: Int, moodLabel: (Mood) -> String): String {
        if (sel.isEmpty) return ""
        val body = if (sel.entries.isEmpty()) "(해당하는 기록이 없습니다)" else entriesText(sel.entries, maxChars, moodLabel)
        return "[내 일지] (사용자가 직접 쓴 기록, 오늘 $today. 질문과 관련 있을 때만 근거로 쓰고, 없는 내용은 지어내지 말고, 이 목록 자체는 언급하지 않습니다)\n$body"
    }
}
