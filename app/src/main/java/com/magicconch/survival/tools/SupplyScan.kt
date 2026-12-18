package com.magicconch.survival.tools

import com.magicconch.survival.R
import java.text.Normalizer
import java.time.LocalDate

internal data class SupplyDraft(val name: String, val expiry: String, val count: Int? = null) {
    val category get() = SupplyScan.category(name)
    val perDay: Double get() {
        val preset = when {
            category == "식수" && SupplyUnits.sizeIn(name)?.second?.let(SupplyUnits::dim) == SupplyUnits.Dim.VOLUME -> R.string.tl_sup_p_water
            category == "식량" && SupplyScan.rice.containsMatchIn(name) -> R.string.tl_sup_p_rice
            else -> return 0.0
        }
        val daily = SUPPLY_PRESETS.first { it.name == preset }.perDay
        return if (category == "식량") daily * (SupplyUnits.packFromName(name, "kg") ?: 1.0) else daily
    }

    fun supply(): Supply? {
        val quantity = count?.takeIf { it in 1..999 } ?: return null
        if (name.isBlank()) return null
        val size = SupplyUnits.sizeIn(name)
        val unit = size?.let { SupplyUnits.dim(it.second)?.big } ?: DEFAULT_UNIT
        val pack = SupplyUnits.packFromName(name, unit) ?: 0.0
        if (size != null && (pack <= 0.0 || !pack.isFinite())) return null
        val total = SupplyLogic.round(quantity * (pack.takeIf { it > 0 } ?: 1.0))
        if (!total.isFinite() || total <= 0 || total > 1_000_000) return null
        return Supply("", name.trim(), category, total, unit, 0.0, expiry, perDay = perDay, pack = pack)
    }
}

internal object SupplyScan {
    private val product = Regex("""^(?:제품\s*명|품\s*명|(?:product\s+)?name\b)\s*[:：]?\s*""", RegexOption.IGNORE_CASE)
    private val quantity = Regex("""(?:^|\s)(?:수량|qty|quantity)\s*[:：]?\s*(\d{1,3})\s*(?:개|병|봉|캔|팩|pcs?)?(?=\s|$)|(?:^|\s|[x×])(\d{1,3})\s*(?:개입|개|병|봉|캔|팩|pcs?|pieces|packs?)\s*$|(?:\s[x×]|(?<=\d)[×]|(?<=ml)[x×])\s*(\d{1,3})\s*$""", RegexOption.IGNORE_CASE)
    private val dated = Regex("""소\s*비\s*기한|유\s*통\s*기한|제조일|\b(?:exp|mfg|best before|use by)\b""", RegexOption.IGNORE_CASE)
    val rice = Regex("""즉석밥|햇반|햇쌀밥|instant rice""", RegexOption.IGNORE_CASE)
    private val categories = listOf(
        "위생" to Regex("""마스크|물티슈|비누|휴지|\b(?:masks?|wipes?|soap|tissue)\b""", RegexOption.IGNORE_CASE),
        "장비" to Regex("""건전지|배터리|손전등|랜턴|라디오|담요|\b(?:batter(?:y|ies)|flashlight|lantern|radio|blanket)\b""", RegexOption.IGNORE_CASE),
        "의약품" to Regex("""붕대|구급|약품|\b(?:bandages?|first aid)\b""", RegexOption.IGNORE_CASE),
        "식수" to Regex("""생수|먹는샘물|삼다수|식수|\b(?:mineral|bottled|drinking|spring) water\b""", RegexOption.IGNORE_CASE),
        "식량" to Regex("""통조림|참치|라면|건빵|에너지바|시리얼|오트밀|\b(?:oat|beans|tuna|cereal|noodles|energy bars?)\b""", RegexOption.IGNORE_CASE),
    )

    fun category(name: String) = if (rice.containsMatchIn(name)) "식량"
        else categories.firstOrNull { it.second.containsMatchIn(name) }?.first ?: "기타"

    data class Batch(val rows: List<SupplyDraft>, val automatic: Boolean)

    /** Split only at product markers or clearly separated inventory rows. Never pool expiry dates across rows. */
    fun parse(raw: String, confidence: Int, existing: List<Supply>, today: LocalDate = LocalDate.now()): Batch {
        val lines = Normalizer.normalize(raw.take(8_000), Normalizer.Form.NFKC).lines()
            .map { it.trim() }.filter { it.isNotEmpty() }.take(60)
        val marked = lines.indices.filter { product.containsMatchIn(lines[it]) }
        val starts = marked.ifEmpty {
            lines.indices.filter { index ->
                val line = lines[index]
                val match = quantity.find(line)
                val next = lines.getOrNull(index + 1)
                val ownCount = match != null && line.take(match.range.first).count(Char::isLetter) >= 2
                val nextCount = match == null && next != null && quantity.matches(next) &&
                    SupplyLabelReader.read(line).names.isNotEmpty()
                !dated.containsMatchIn(line) && (ownCount || nextCount)
            }
        }
        var safe = confidence >= 85 && marked.firstOrNull() == 0 && lines.size < 60 && raw.length < 8_000
        val rows = starts.mapIndexedNotNull { index, start ->
            val block = lines.subList(start, starts.getOrNull(index + 1) ?: lines.size)
            val matches = block.flatMap { quantity.findAll(it).toList() }
            val count = matches.singleOrNull()?.groupValues?.drop(1)?.firstNotNullOfOrNull { it.toIntOrNull() }
                ?.takeIf { it in 1..999 }
            val name = quantity.replace(product.replaceFirst(block.first(), ""), "").trim().take(40)
            val label = SupplyLabelReader.read(block.joinToString("\n"))
            val expiry = label.expiries.singleOrNull()
            val draft = SupplyDraft(name, expiry?.toString().orEmpty(), count)
            if (name.count(Char::isLetter) < 2 || dated.containsMatchIn(name)) {
                safe = false
                return@mapIndexedNotNull null
            }
            if (count == null || expiry == null || expiry.isBefore(today) || draft.category in setOf("기타", "의약품") ||
                draft.supply() == null || SupplyLogic.findByName(existing, name) != null ||
                existing.any { it.name.filterNot(Char::isWhitespace).equals(name.filterNot(Char::isWhitespace), true) } ||
                block.first().length > 40 || block.drop(1).any { !dated.containsMatchIn(it) && !quantity.matches(it) }
            ) safe = false
            draft
        }
        val unique = rows.distinctBy { it.name.lowercase().filterNot(Char::isWhitespace) to it.expiry }
        return Batch(unique, safe && unique.isNotEmpty() && unique.size == rows.size)
    }
}
