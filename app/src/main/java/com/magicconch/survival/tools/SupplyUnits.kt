package com.magicconch.survival.tools

import java.util.Locale

/**
 * 용량·무게 단위. 물은 병 크기가 제각각이라 '병' 수로 세면 500 ml 한 병과 2 L 한 병이 같은 1 이 된다.
 * 그래서 이런 물품은 L·kg 같은 양으로 세고, 한 병(봉지)에 든 양은 [Supply.pack] 에 따로 적는다.
 */
object SupplyUnits {
    enum class Dim(val small: String, val big: String) { VOLUME("ml", "L"), MASS("g", "kg") }

    /** 소문자로 바꾼 단위 → (종류, 작은 단위로 몇). */
    private val TABLE: Map<String, Pair<Dim, Double>> = buildMap {
        listOf("ml", "cc", "밀리리터", "мл", "毫升", "ミリリットル").forEach { put(it, Dim.VOLUME to 1.0) }
        listOf("l", "ℓ", "리터", "л", "升", "公升", "リットル").forEach { put(it, Dim.VOLUME to 1000.0) }
        listOf("g", "그램", "г", "克", "グラム").forEach { put(it, Dim.MASS to 1.0) }
        listOf("kg", "킬로그램", "킬로", "кг", "千克", "公斤", "キロ").forEach { put(it, Dim.MASS to 1000.0) }
    }

    private fun entry(unit: String) = TABLE[unit.trim().lowercase(Locale.ROOT)]

    fun dim(unit: String): Dim? = entry(unit)?.first

    fun isMeasure(unit: String) = entry(unit) != null

    /** [unit] 1 이 작은 단위(ml·g)로 몇인지. 용량·무게 단위가 아니면 null. */
    fun factor(unit: String): Double? = entry(unit)?.second

    /** 같은 종류 단위끼리 바꾼다. 둘 다 같은 글자이면 그대로, 바꿀 수 없으면 null. */
    fun convert(v: Double, from: String, to: String): Double? {
        val a = entry(from) ?: return if (from.trim() == to.trim()) v else null
        val b = entry(to) ?: return null
        if (a.first != b.first) return null
        return v * a.second / b.second
    }

    /** 화면에 보일 단위 글자. 'l'·'리터'처럼 적어도 L 로 맞춘다. 용량·무게가 아니면 그대로. */
    fun canonical(unit: String): String = entry(unit)?.let { (d, f) -> if (f == 1.0) d.small else d.big } ?: unit

    /** 보기 좋은 단위로: 1 L 아래는 ml, 1000 ml 이상은 L. 용량·무게가 아니면 그대로. */
    fun pretty(v: Double, unit: String): Pair<Double, String> {
        val (d, f) = entry(unit) ?: return v to unit
        if (v == 0.0) return 0.0 to canonical(unit)
        val small = v * f
        return if (small >= 1000.0) SupplyLogic.round(small / 1000.0) to d.big else SupplyLogic.round(small) to d.small
    }

    /** −/+ 한 번에 바뀌는 양. 한 병 용량을 적었으면 한 병, ml·g 이면 100, 나머지는 1. */
    fun step(s: Supply): Double = when {
        s.pack > 0 -> s.pack
        entry(s.unit)?.second == 1.0 -> 100.0
        else -> 1.0
    }

    /** 몇 병(봉지)인지. 한 병 용량이 없으면 null. */
    fun packs(s: Supply): Double? = if (s.pack > 0) SupplyLogic.round(s.qty / s.pack) else null

    private val SIZE = Regex("(\\d+(?:[.,]\\d+)?)\\s*(ml|cc|l|ℓ|리터|밀리리터|kg|킬로그램|g|그램)(?![\\p{L}])", RegexOption.IGNORE_CASE)

    fun baseName(s: Supply): String? = if (s.pack > 0) {
        SIZE.replace(s.name, "").trim(' ', '(', ')', '-', '[', ']').takeIf { it.isNotBlank() && it != s.name }
    } else null

    private val THOUSANDS = Regex("^\\d{1,3},\\d{3}$")

    /** 이름 속 '500ml', '2L', '1.5 리터', '10kg' 를 읽어 (양, 단위)로. 없으면 null. */
    fun sizeIn(name: String): Pair<Double, String>? {
        val m = SIZE.find(name) ?: return null
        val raw = m.groupValues[1]
        // '1,000ml' 은 천, '1,5L' 는 소수점.
        val num = if (THOUSANDS.matches(raw)) raw.replace(",", "") else raw.replace(',', '.')
        val v = num.toDoubleOrNull()?.takeIf { it > 0 } ?: return null
        return v to canonical(m.groupValues[2])
    }

    /** 이름에 적힌 용량을 [unit] 으로 바꾼 값. 이름에 없거나 종류가 다르면 null. */
    fun packFromName(name: String, unit: String): Double? =
        sizeIn(name)?.let { (v, u) -> convert(v, u, unit) }?.let { SupplyLogic.round(it) }

    /** 고를 수 있는 한 병(봉지) 용량. 작은 단위 값. */
    fun packChoices(d: Dim): List<Double> = when (d) {
        Dim.VOLUME -> listOf(500.0, 1000.0, 1500.0, 2000.0, 18_900.0)
        Dim.MASS -> listOf(200.0, 500.0, 1000.0, 5000.0, 10_000.0)
    }
}
