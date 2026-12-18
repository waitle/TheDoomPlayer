package com.magicconch.survival.tools

import java.text.Normalizer
import java.time.LocalDate

internal data class SupplyLabel(val names: List<String>, val expiries: List<LocalDate>)

internal object SupplyLabelReader {
    private val expiry = Regex("""(?:소\s*비|유\s*통|사\s*용|유\s*효|품\s*질\s*유\s*지)\s*기\s*한|\b(?:EXP(?:IRY|IRES)?\b\.?(?:\s+DATE\b)?|BEST\s+BEFORE\b|USE\s+BY\b)""", RegexOption.IGNORE_CASE)
    private val manufactured = Regex("""제조\s*(?:일|연월일)|포장\s*일|\b(?:MFG|MFD|MANUFACTURED|PRODUCED|PACKED)\b""", RegexOption.IGNORE_CASE)
    private val metadata = Regex("""영양\s*정보|원재료|주의\s*사항|보관\s*방법|^\s*(?:수량|QTY\b|QUANTITY\b|LOT\b|BATCH\b|NET\s+(?:WT|WEIGHT)\b)""", RegexOption.IGNORE_CASE)
    private val date = Regex("""(?<!\d)(20\d{2})\s*[./년-]\s*(\d{1,2})\s*[./월-]\s*(\d{1,2})(?!\d)""")
    private val compactDate = Regex("""(?<!\d)(20\d{2})(\d{2})(\d{2})(?!\d)""")
    private val named = Regex("""^\s*(?:(?:제품\s*명|품\s*명)\s*[:：]?\s*|(?:PRODUCT\s+)?NAME\b\s*[:：]?\s*)""", RegexOption.IGNORE_CASE)

    fun read(raw: String): SupplyLabel {
        val lines = Normalizer.normalize(raw.take(8_000), Normalizer.Form.NFKC)
            .lineSequence().map { it.trim() }.filter(String::isNotBlank).take(60).toList()
        val expiries = lines.flatMapIndexed { i, line ->
            val cue = expiry.find(line)
            // 같은 줄에 제조일이 있어도 소비기한 표시와 다음 제조일 표시 사이에 있는 날짜만 제안한다.
            when {
                cue != null -> {
                    val field = line.substring(cue.range.last + 1).split(manufactured, limit = 2).first()
                    val next = lines.getOrNull(i + 1).orEmpty()
                    val markedDates = dates(field)
                    when {
                        markedDates.isNotEmpty() -> markedDates
                        date.containsMatchIn(field) || compactDate.containsMatchIn(field) -> emptyList()
                        manufactured.containsMatchIn(next) || expiry.containsMatchIn(next) -> emptyList()
                        field.trim(' ', ':', '.', '-', '：').isNotEmpty() -> emptyList()
                        else -> dates(next)
                    }
                }
                line.endsWith("까지") && !manufactured.containsMatchIn(line) -> dates(line)
                else -> emptyList()
            }
        }.distinct()
        val cleanNames = lines.filter { line ->
            !expiry.containsMatchIn(line) && !manufactured.containsMatchIn(line) && !metadata.containsMatchIn(line) &&
                !date.containsMatchIn(line) && !compactDate.containsMatchIn(line) && line.count(Char::isLetter) >= 2
        }
        val names = (cleanNames.filter { named.containsMatchIn(it) } + cleanNames)
            .map { named.replaceFirst(it, "").trim().take(40) }
            .filter { it.count(Char::isLetter) >= 2 }.distinct().take(5)
        return SupplyLabel(names, expiries.take(5))
    }

    private fun dates(line: String): List<LocalDate> =
        (date.findAll(line) + compactDate.findAll(line)).mapNotNull {
            val (year, month, day) = it.destructured
            runCatching { LocalDate.of(year.toInt(), month.toInt(), day.toInt()) }.getOrNull()
        }.toList()
}
