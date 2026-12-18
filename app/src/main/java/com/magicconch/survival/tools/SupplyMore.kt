package com.magicconch.survival.tools

import com.magicconch.survival.agent.SupplyBatch
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.ceil

/**
 * 남은 일수를 세는 식의 값들. 사용자가 '계산 기준' 화면에서 바꾼다.
 *
 * 남은 일수 = 수량 × (1 − 안전 여유) ÷ (1인 하루 소모량 × 환산 인원 × 상황 배율 × 분류 배율)
 * 환산 인원 = 성인 + 어린이 × [childW] + 영유아 × [infantW] + 노약자 × [elderW]
 *
 * 물품에 적는 '1인 하루 소모량'은 성인 한 명 기준이라 성인 비율은 1 로 고정한다.
 */
data class SupplyFormula(
    val adults: Int = 1,
    val children: Int = 0,
    val infants: Int = 0,
    val elderly: Int = 0,
    val childW: Double = 0.7,
    val infantW: Double = 0.5,
    val elderW: Double = 1.0,
    /** 더위·활동량 같은 상황 배율. 1 이면 평상시. */
    val factor: Double = 1.0,
    /** 손대지 않고 남겨 둘 몫(%). 이만큼은 없는 셈 치고 센다. */
    val reservePct: Int = 0,
    /** 버텨야 할 목표 일수. 추천 물품 권장량과 요약의 부족 표시에 쓴다. */
    val targetDays: Int = 3,
    /** 분류(저장값)별 추가 배율. 없으면 1. */
    val catFactor: Map<String, Double> = emptyMap(),
) {
    val heads: Int get() = adults + children + infants + elderly

    /** 0 으로 나누지 않게 아주 작은 값 아래로는 내려가지 않는다. */
    val effectivePeople: Double get() = (adults + children * childW + infants * infantW + elderly * elderW).coerceAtLeast(0.1)

    fun catFactorOf(category: String): Double = catFactor[category]?.takeIf { it > 0 } ?: 1.0

    /** [category] 물품을 하루에 실제로 쓰는 양 = 1인 하루 소모량 × 이 값. */
    fun dailyMultiplier(category: String): Double = effectivePeople * factor * catFactorOf(category)

    fun usableShare(): Double = (1.0 - reservePct.coerceIn(0, 90) / 100.0)

    fun toJson(): String = JSONObject()
        .put("adults", adults).put("children", children).put("infants", infants).put("elderly", elderly)
        .put("childW", childW).put("infantW", infantW).put("elderW", elderW)
        .put("factor", factor).put("reserve", reservePct).put("target", targetDays)
        .put("cat", JSONObject().apply { catFactor.forEach { (k, v) -> put(k, v) } })
        .toString()

    /** 범위를 벗어난 값을 바로잡는다. 파일을 손으로 고쳤거나 오래된 형식이어도 계산이 깨지지 않게 한다. */
    fun sanitized(): SupplyFormula {
        fun w(d: Double, def: Double) = if (d.isNaN() || d.isInfinite() || d < 0) def else d.coerceAtMost(MAX_WEIGHT)
        val counts = listOf(adults, children, infants, elderly).map { it.coerceIn(0, MAX_COUNT) }
        val fixed = if (counts.sum() == 0) listOf(1, 0, 0, 0) else counts
        return copy(
            adults = fixed[0], children = fixed[1], infants = fixed[2], elderly = fixed[3],
            childW = w(childW, 0.7), infantW = w(infantW, 0.5), elderW = w(elderW, 1.0),
            factor = w(factor, 1.0).takeIf { it > 0 } ?: 1.0,
            reservePct = reservePct.coerceIn(0, 90), targetDays = targetDays.coerceIn(1, 365),
            catFactor = catFactor.filter { (k, v) -> k.isNotBlank() && v > 0 && !v.isNaN() && !v.isInfinite() }
                .mapValues { it.value.coerceAtMost(MAX_WEIGHT) },
        )
    }

    companion object {
        const val MAX_COUNT = 99
        const val MAX_WEIGHT = 10.0
        val FACTOR_CHOICES = listOf(1.0, 1.25, 1.5, 2.0)
        val RESERVE_CHOICES = listOf(0, 10, 20, 30)
        val TARGET_CHOICES = listOf(3, 7, 14, 30)

        fun fromJson(text: String): SupplyFormula {
            val o = JSONObject(text)
            val cat = o.optJSONObject("cat")
            val map = cat?.keys()?.asSequence()?.associateWith { cat.optDouble(it, 1.0) } ?: emptyMap()
            return SupplyFormula(
                o.optInt("adults", 1), o.optInt("children", 0), o.optInt("infants", 0), o.optInt("elderly", 0),
                o.optDouble("childW", 0.7), o.optDouble("infantW", 0.5), o.optDouble("elderW", 1.0),
                o.optDouble("factor", 1.0), o.optInt("reserve", 0), o.optInt("target", 3), map,
            ).sanitized()
        }
    }
}

/** 추천 물품 권장량을 인원·일수에 맞춰 늘리는 방식. */
enum class KitScale {
    /** 1인 3일치. 환산 인원 × 목표 일수 ÷ 3 배. 물·식량·소모품. */
    PERSON_DAYS,
    /** 1인당 하나. 실제 사람 수만큼. 담요·호루라기. */
    PERSON,
    /** 집에 하나면 되는 것. 라디오·손전등·구급상자. */
    FIXED,
}

enum class SupplyEventKind { ADD, USE, REFILL, SET, REMOVE, IMPORT }

/** 수량이 바뀐 기록 한 줄. 물품을 지워도 기록은 남도록 이름·단위를 같이 적어 둔다. */
data class SupplyEvent(
    val at: Long,
    val itemId: String,
    val name: String,
    val unit: String,
    val kind: SupplyEventKind,
    val delta: Double,
    val after: Double,
)

/** 같은 이름·같은 단위로 묶은 물품. [items] 는 먼저 쓸 순서(유통기한 이른 것 먼저, 없는 것은 끝). */
data class SupplyGroup(val key: String, val items: List<Supply>) {
    val name: String get() = items.first().name
    val unit: String get() = items.first().unit
    val total: Double get() = SupplyLogic.round(items.sumOf { it.qty })
    /** 지금 꺼내 쓸 묶음: 수량이 남은 것 중 유통기한이 가장 이른 것. */
    val fifo: Supply? get() = items.firstOrNull { it.qty > 0 }
}

/** 목록을 묶고 나누는 화면용 계산. 단위 테스트 대상. */
object SupplyView {
    fun groupKey(s: Supply): String = s.name.trim().lowercase(Locale.ROOT) + "\u0000" + s.unit.trim()

    /** 먼저 쓸 순서: 유통기한이 있는 것을 이른 순으로, 없는 것은 뒤로. */
    fun fifoOrder(list: List<Supply>, now: Long = System.currentTimeMillis()): List<Supply> =
        list.sortedWith(compareBy<Supply> { daysLeft(it.expiry, now) == null }.thenBy { daysLeft(it.expiry, now) ?: 0L })

    /** 같은 물품끼리 묶는다. 묶음 순서는 [list] 에서 처음 나온 순서를 따른다. */
    fun group(list: List<Supply>, now: Long = System.currentTimeMillis()): List<SupplyGroup> =
        list.groupBy { groupKey(it) }.map { (k, v) -> SupplyGroup(k, fifoOrder(v, now)) }

    /** 보관 위치별로 나눈다. 위치를 안 적은 물품은 빈 문자열 묶음으로 맨 끝에 둔다. */
    fun byLocation(list: List<Supply>): List<Pair<String, List<Supply>>> {
        val m = list.groupBy { it.location.trim() }
        return m.keys.filter { it.isNotEmpty() }.map { it to m.getValue(it) } + listOfNotNull(m[""]?.let { "" to it })
    }
}

/** 남은 일수·권장량·기록 계산. 단위 테스트 대상. */
object SupplyMath {
    private const val DAY = 86_400_000L

    fun batch(s: Supply, f: SupplyFormula, today: LocalDate, people: Double = f.effectivePeople,
              activity: Double = f.factor): SupplyBatch {
        val expiry = if (s.expiry.isBlank()) null else runCatching {
            ChronoUnit.DAYS.between(today, LocalDate.parse(s.expiry.trim())).coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
        }.getOrDefault(-1)
        val days = if (s.perDay > 0 && people > 0 && activity > 0)
            s.qty * f.usableShare() / (s.perDay * people * activity * f.catFactorOf(s.category))
        else null
        return SupplyBatch(days, expiry)
    }

    fun daysOfSupply(s: Supply, f: SupplyFormula): Double? =
        SupplyBatch.total(listOf(batch(s, f, LocalDate.now()))).days

    fun categoryDays(list: List<Supply>, f: SupplyFormula, today: LocalDate = LocalDate.now()): List<Pair<String, Double>> =
        list.groupBy { it.category }.mapNotNull { (category, items) ->
            SupplyBatch.total(items.map { batch(it, f, today) }).days?.let { category to it }
        }.sortedBy { it.second }

    /** 추천 물품 하나의 권장량을 지금 계산 기준에 맞춰. 0 이면 권장량 없음. */
    internal fun kitTarget(p: SupplyPreset, f: SupplyFormula): Double {
        if (p.recommend <= 0) return 0.0
        val raw = when (p.scale) {
            KitScale.PERSON_DAYS -> p.recommend / 3.0 * f.targetDays * f.dailyMultiplier(p.category)
            KitScale.PERSON -> p.recommend * f.heads
            KitScale.FIXED -> p.recommend
        }
        return ceil(raw - 1e-9).coerceAtLeast(1.0)
    }

    /**
     * 추천 물품 [p] 를 지금 얼마나 갖췄는지, [p] 의 단위로. 없으면 null.
     * 물처럼 L·kg 로 세는 것은 같은 분류에서 단위를 바꿀 수 있는 물품을 모두 더한다(생수 500 ml 과 2 L 을 따로 적어도).
     * 그 밖에는 이름이 맞는 물품 하나를 보고, 단위가 달라 견줄 수 없으면 [Double.NaN].
     */
    internal fun kitHave(p: SupplyPreset, name: String, items: List<Supply>): Double? {
        if (SupplyUnits.isMeasure(p.unit)) {
            val same = items.filter { it.category == p.category }.mapNotNull { SupplyUnits.convert(it.qty, it.unit, p.unit) }
            if (same.isNotEmpty()) return SupplyLogic.round(same.sum())
        }
        val s = SupplyLogic.findByName(items, name) ?: return null
        return SupplyUnits.convert(s.qty, s.unit, p.unit) ?: if (s.qty > 0) Double.NaN else 0.0
    }

    /** 권장량을 채웠는지. 권장량이 없거나 단위를 견줄 수 없으면 하나라도 있으면 채운 것으로 본다. */
    internal fun kitEnough(p: SupplyPreset, have: Double?, f: SupplyFormula): Boolean {
        if (have == null) return false
        if (have.isNaN()) return true
        if (have <= 0) return false
        val t = kitTarget(p, f)
        return t <= 0 || have >= t - 1e-9
    }

    /** 기록에 한 줄 더한다. 같은 물품을 1분 안에 계속 ± 하면 한 줄로 합친다. 오래된 것은 [cap] 개만 남긴다. */
    fun append(log: List<SupplyEvent>, e: SupplyEvent, mergeMs: Long = 60_000L, cap: Int = 1_000): List<SupplyEvent> {
        val last = log.lastOrNull()
        val merged = if (last != null && last.itemId == e.itemId && last.kind == e.kind &&
            e.kind in setOf(SupplyEventKind.USE, SupplyEventKind.REFILL, SupplyEventKind.SET) && e.at - last.at in 0..mergeMs
        ) log.dropLast(1) + e.copy(delta = SupplyLogic.round(last.delta + e.delta))
        else log + e
        return if (merged.size > cap) merged.takeLast(cap) else merged
    }

    /** 최근 [windowDays] 일 동안 쓴 양을 하루 평균으로. 쓴 기록이 없으면 null. */
    fun observedPerDay(log: List<SupplyEvent>, itemId: String, now: Long = System.currentTimeMillis(), windowDays: Int = 14): Double? {
        val from = now - windowDays * DAY
        val uses = log.filter { it.itemId == itemId && it.kind == SupplyEventKind.USE && it.at >= from && it.delta < 0 }
        if (uses.isEmpty()) return null
        val span = ceil((now - uses.minOf { it.at }).toDouble() / DAY).coerceIn(1.0, windowDays.toDouble())
        return SupplyLogic.round(-uses.sumOf { it.delta } / span)
    }
}

/** 목록을 CSV 로 주고받는다. 표 계산 프로그램에서 열어 고친 뒤 다시 가져올 수 있게 한다. */
object SupplyCsv {
    val HEADER = listOf("name", "category", "qty", "unit", "min", "expiry", "location", "per_day", "note", "pack")
    private const val BOM = '\uFEFF'
    const val MAX_ROWS = 2_000

    /** 머리줄 이름(영어·한국어)을 열 이름으로. */
    private val ALIASES = mapOf(
        "name" to "name", "이름" to "name", "물품" to "name",
        "category" to "category", "분류" to "category",
        "qty" to "qty", "quantity" to "qty", "수량" to "qty",
        "unit" to "unit", "단위" to "unit",
        "min" to "min", "부족 기준" to "min", "최소" to "min",
        "expiry" to "expiry", "유통기한" to "expiry",
        "location" to "location", "보관 위치" to "location", "위치" to "location",
        "per_day" to "per_day", "1인 하루 소모량" to "per_day", "하루 소모량" to "per_day",
        "note" to "note", "메모" to "note",
        "pack" to "pack", "pack_size" to "pack", "한 병 용량" to "pack", "용량" to "pack",
    )

    /** 엑셀이 한글을 깨뜨리지 않게 BOM 을 붙인다. */
    fun encode(list: List<Supply>): String = buildString {
        append(BOM)
        append(HEADER.joinToString(",")).append("\r\n")
        list.forEach { s ->
            append(listOf(s.name, s.category, editQty(s.qty), s.unit, if (s.minQty > 0) editQty(s.minQty) else "", s.expiry,
                s.location, if (s.perDay > 0) editQty(s.perDay) else "", s.note, if (s.pack > 0) editQty(s.pack) else "")
                .joinToString(",") { quote(it) }).append("\r\n")
        }
    }

    private fun quote(v: String): String =
        if (v.any { it == ',' || it == '"' || it == '\n' || it == '\r' } || v != v.trim()) "\"" + v.replace("\"", "\"\"") + "\"" else v

    /** RFC 4180. 따옴표 안의 쉼표·줄바꿈을 그대로 받는다. 세미콜론으로 나눈 파일(유럽식 엑셀)도 받는다. */
    fun parse(text: String): List<List<String>> {
        val t = text.removePrefix(BOM.toString())
        val firstLine = t.lineSequence().firstOrNull().orEmpty()
        val sep = if (firstLine.count { it == ';' } > firstLine.count { it == ',' }) ';' else ','
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var inQ = false
        var i = 0
        while (i < t.length) {
            val c = t[i]
            if (inQ) {
                if (c == '"') {
                    if (i + 1 < t.length && t[i + 1] == '"') { cell.append('"'); i++ } else inQ = false
                } else cell.append(c)
            } else when (c) {
                // 칸 첫 글자일 때만 따옴표로 감싼 칸으로 본다. 'TV 32"' 처럼 중간에 든 따옴표는 글자 그대로.
                '"' -> if (cell.isEmpty()) inQ = true else cell.append(c)
                sep -> { row.add(cell.toString()); cell.clear() }
                '\r' -> {}
                '\n' -> { row.add(cell.toString()); cell.clear(); rows.add(row); row = ArrayList() }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row.add(cell.toString()); rows.add(row) }
        return rows.filter { r -> r.any { it.isNotBlank() } }
    }

    /** yyyy-MM-dd 로 맞춘다. 2027/1/5, 2027.01.05 도 받는다. 읽을 수 없으면 빈 문자열. */
    fun normalizeDate(v: String): String {
        val m = Regex("^(\\d{4})[-./](\\d{1,2})[-./](\\d{1,2})\\.?$").find(v.trim()) ?: return ""
        val (y, mo, d) = m.destructured
        val ymd = "%s-%02d-%02d".format(Locale.US, y, mo.toInt(), d.toInt())
        return runCatching { SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }.parse(ymd); ymd }.getOrDefault("")
    }

    /**
     * 파일 바이트를 글자로. UTF-8 로 읽히지 않으면 한국어 윈도 엑셀이 'CSV' 로 저장하는 CP949 로 읽는다.
     */
    fun decodeBytes(bytes: ByteArray): String {
        runCatching {
            return java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        }
        val legacy = listOf("MS949", "x-windows-949", "EUC-KR").firstNotNullOfOrNull { n ->
            runCatching { java.nio.charset.Charset.forName(n) }.getOrNull()
        } ?: Charsets.ISO_8859_1
        return String(bytes, legacy)
    }

    /** 수량 칸. '1,000' 처럼 세 자리마다 쉼표를 찍은 수는 천 단위로, '1,5' 는 소수점으로 읽는다. */
    fun parseQty(v: String): Double? {
        val t = v.trim()
        return if (Regex("^\\d{1,3}(,\\d{3})+(\\.\\d+)?$").matches(t)) SupplyLogic.parseNum(t.replace(",", "")) else SupplyLogic.parseNum(t)
    }

    class Decoded(val items: List<Supply>, val skipped: Int)

    /** 이름이 빈 줄, 수량을 읽을 수 없는 줄은 건너뛴다. 머리줄이 없으면 [HEADER] 순서로 본다. */
    fun decode(text: String): Decoded {
        val rows = parse(text)
        if (rows.isEmpty()) return Decoded(emptyList(), 0)
        val head = rows.first().map { ALIASES[it.trim().lowercase(Locale.ROOT)] }
        val hasHeader = head.count { it != null } >= 2 && "name" in head
        val cols = if (hasHeader) head else HEADER
        val body = (if (hasHeader) rows.drop(1) else rows).take(MAX_ROWS)
        var skipped = 0
        val out = body.mapNotNull { r ->
            fun get(k: String): String = cols.indexOf(k).takeIf { it >= 0 }?.let { r.getOrNull(it) }?.trim().orEmpty()
            val name = get("name").take(40)
            val qtyText = get("qty")
            val qty = if (qtyText.isBlank()) 0.0 else parseQty(qtyText)
            if (name.isEmpty() || qty == null) { skipped++; return@mapNotNull null }
            Supply("", name, get("category").take(20).ifEmpty { "기타" }, qty, get("unit").take(8).ifEmpty { DEFAULT_UNIT },
                parseQty(get("min")) ?: 0.0, normalizeDate(get("expiry")), 0L, get("location").take(20),
                parseQty(get("per_day")) ?: 0.0, get("note").take(80), parseQty(get("pack"))?.takeIf { it > 0 } ?: 0.0)
        }
        return Decoded(out, skipped + (rows.size - (if (hasHeader) 1 else 0) - body.size).coerceAtLeast(0))
    }

    enum class Mode {
        /** 같은 물품이면 가져온 값으로 바꾼다. 같은 파일을 두 번 가져와도 수량이 불지 않는다. */
        OVERWRITE,
        /** 같은 물품이면 수량을 더한다. 다른 사람의 물품을 합칠 때. */
        ADD_QTY,
    }

    class Plan(val add: List<Supply>, val update: List<Supply>)

    /**
     * 이름·단위·유통기한·보관 위치가 같으면 같은 물품. 같은 물품이 양쪽에 여럿이면 순서대로 하나씩 짝짓는다.
     * 그래야 내보낸 파일을 그대로 다시 가져와도 줄마다 제자리에 돌아가고 수량이 불지 않는다.
     * 짝이 없는 가져온 줄은 새로 넣고, 짝이 없는 기존 물품은 그대로 둔다.
     */
    fun plan(existing: List<Supply>, incoming: List<Supply>, mode: Mode): Plan {
        fun key(s: Supply) = SupplyView.groupKey(s) + "\u0000" + s.expiry + "\u0000" + s.location.trim().lowercase(Locale.ROOT)
        val pool = existing.groupBy { key(it) }.mapValues { it.value.toMutableList() }
        val add = ArrayList<Supply>()
        val update = ArrayList<Supply>()
        incoming.forEach { n ->
            val old = pool[key(n)]?.removeFirstOrNull()
            if (old == null) add += n
            else update += when (mode) {
                Mode.ADD_QTY -> old.copy(qty = SupplyLogic.round(old.qty + n.qty))
                Mode.OVERWRITE -> old.copy(category = n.category, qty = n.qty, minQty = n.minQty, perDay = n.perDay,
                    note = n.note.ifEmpty { old.note }, pack = if (n.pack > 0) n.pack else old.pack)
            }
        }
        return Plan(add, update)
    }
}
