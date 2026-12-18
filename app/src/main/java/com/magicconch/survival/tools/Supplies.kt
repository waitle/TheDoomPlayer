package com.magicconch.survival.tools

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import com.magicconch.survival.R
import com.magicconch.survival.data.SafeFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

data class Supply(
    val id: String,
    val name: String,
    val category: String,
    val qty: Double,
    val unit: String,
    /** 이 수량 이하이면 '부족'으로 표시. 0 이면 수량이 0 일 때만 부족. */
    val minQty: Double,
    /** yyyy-MM-dd, 없으면 빈 문자열 */
    val expiry: String,
    /** 목록에 새로 넣은 시각(ms). 이 기능 전에 넣은 물품은 알 수 없어 0 이며, 일지에 '새로 추가'로 붙지 않는다. */
    val addedAt: Long = 0L,
    /** 보관 위치(집·비상가방·차량 등). 사용자가 쓴 글자 그대로 저장한다. */
    val location: String = "",
    /** 하루 소모량. 0 이면 모름. 있으면 '약 N일분'을 계산해 보여 준다. */
    val perDay: Double = 0.0,
    val note: String = "",
    /**
     * 한 병(봉지)에 든 양, [unit] 기준. 0 이면 없음. 물처럼 L·kg 로 세는 물품에서 500 ml 과 2 L 을 가르고,
     * −/+ 가 한 병씩 움직이게 한다. 수량은 언제나 [unit] 로 센 전체 양이다.
     */
    val pack: Double = 0.0,
)

/** 저장되는 값은 한국어 그대로 두고(기존 데이터 유지), 화면에는 [categoryLabel] 로 바꿔 보인다. */
object SupplyCategories {
    val all = listOf("식수", "식량", "의약품", "장비", "위생", "기타")
}

/** 기본 분류가 아닌, 사용자가 직접 넣은 값은 null 이라 그대로 보여 준다. */
@StringRes
private fun categoryLabelRes(c: String): Int? = when (c) {
    "식수" -> R.string.tl_sup_cat_water
    "식량" -> R.string.tl_sup_cat_food
    "의약품" -> R.string.tl_sup_cat_medicine
    "장비" -> R.string.tl_sup_cat_gear
    "위생" -> R.string.tl_sup_cat_hygiene
    "기타" -> R.string.tl_sup_cat_other
    else -> null
}

@Composable
internal fun categoryLabel(c: String): String = categoryLabelRes(c)?.let { stringResource(it) } ?: c

/** 기본 단위로 저장된 "개" 만 현재 언어의 기본 단위로 보여 주고, 사용자가 쓴 단위는 그대로 둔다. */
internal const val DEFAULT_UNIT = "개"

@Composable
internal fun unitLabel(u: String): String = if (u == DEFAULT_UNIT) stringResource(R.string.tl_sup_unit_default) else u

/** (숫자, 단위) 글자. L·ml·kg·g 는 보기 좋은 쪽(1 L 아래는 ml, 1000 g 이상은 kg)으로 바꾼다. */
internal fun qtyParts(res: android.content.res.Resources, q: Double, unit: String): Pair<String, String> =
    if (SupplyUnits.isMeasure(unit)) SupplyUnits.pretty(q, unit).let { (n, u) -> fmtQty(n) to u }
    else fmtQty(q) to (if (unit == DEFAULT_UNIT) res.getString(R.string.tl_sup_unit_default) else unit)

internal fun qtyText(res: android.content.res.Resources, q: Double, unit: String): String = qtyParts(res, q, unit).let { (n, u) -> "$n $u" }

@Composable
internal fun qtyParts(q: Double, unit: String): Pair<String, String> = qtyParts(LocalResources.current, q, unit)

@Composable
internal fun qtyText(q: Double, unit: String): String = qtyText(LocalResources.current, q, unit)

/** '500 ml × 12'. 한 병 용량이 없으면 null. */
internal fun packLine(s: Supply): String? = SupplyUnits.packs(s)?.let { n ->
    val (v, u) = SupplyUnits.pretty(s.pack, s.unit)
    "${fmtQty(v)} $u × ${fmtQty(n)}"
}

/**
 * 추천 비상 물품. 행정안전부·Ready.gov 등 공공 지침의 '최소 3일, 1인 하루 물 3 L' 기준으로
 * 1인 3일치 권장량을 [recommend] 에 둔다(0 이면 권장량 표시 없음).
 */
internal data class SupplyPreset(
    @StringRes val name: Int,
    val category: String,
    val unit: String = DEFAULT_UNIT,
    val recommend: Double = 0.0,
    val perDay: Double = 0.0,
    val scale: KitScale = KitScale.FIXED,
)

internal val SUPPLY_PRESETS = listOf(
    SupplyPreset(R.string.tl_sup_p_water, "식수", "L", 9.0, 3.0, KitScale.PERSON_DAYS),
    SupplyPreset(R.string.tl_sup_p_rice, "식량", recommend = 9.0, perDay = 3.0, scale = KitScale.PERSON_DAYS),
    SupplyPreset(R.string.tl_sup_p_canned, "식량", recommend = 3.0, scale = KitScale.PERSON_DAYS),
    SupplyPreset(R.string.tl_sup_p_bar, "식량", recommend = 6.0, scale = KitScale.PERSON_DAYS),
    SupplyPreset(R.string.tl_sup_p_firstaid, "의약품", recommend = 1.0),
    SupplyPreset(R.string.tl_sup_p_meds, "의약품"),
    SupplyPreset(R.string.tl_sup_p_flashlight, "장비", recommend = 1.0),
    SupplyPreset(R.string.tl_sup_p_batteries, "장비", recommend = 8.0),
    SupplyPreset(R.string.tl_sup_p_radio, "장비", recommend = 1.0),
    SupplyPreset(R.string.tl_sup_p_powerbank, "장비", recommend = 1.0),
    SupplyPreset(R.string.tl_sup_p_whistle, "장비", recommend = 1.0, scale = KitScale.PERSON),
    SupplyPreset(R.string.tl_sup_p_blanket, "장비", recommend = 1.0, scale = KitScale.PERSON),
    SupplyPreset(R.string.tl_sup_p_lighter, "장비", recommend = 1.0),
    SupplyPreset(R.string.tl_sup_p_mask, "위생", recommend = 10.0, scale = KitScale.PERSON_DAYS),
    SupplyPreset(R.string.tl_sup_p_wipes, "위생", recommend = 2.0, scale = KitScale.PERSON_DAYS),
    SupplyPreset(R.string.tl_sup_p_tissue, "위생", recommend = 2.0, scale = KitScale.PERSON_DAYS),
)

/**
 * 생존 물품을 앱 내부 JSON 파일로 저장한다. 수량이 바뀔 때마다 [history] 에 한 줄씩 남기고,
 * 남은 일수를 세는 [formula] 도 여기서 같이 들고 있어 화면 어디서 바꿔도 바로 따라간다.
 * [initialPeople] 은 계산 기준을 처음 만들 때 예전 '인원' 설정을 성인 수로 옮겨 오는 데만 쓴다.
 */
class SupplyStore(ctx: Context, initialPeople: () -> Int = { 1 }) {
    private val file = File(ctx.filesDir, "supplies.json")
    private val logFile = File(ctx.filesDir, LOG_FILE)
    private val formulaFile = File(ctx.filesDir, FORMULA_FILE)
    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<Supply>> = _items
    private val _history = MutableStateFlow(loadLog())
    val history: StateFlow<List<SupplyEvent>> = _history
    private val _formula = MutableStateFlow(loadFormula(initialPeople))
    val formula: StateFlow<SupplyFormula> = _formula

    private fun load(): List<Supply> = SafeFile.loadList(file) { text ->
        val arr = JSONArray(text)
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Supply(o.getString("id"), o.getString("name"), o.optString("cat", "기타"), o.optDouble("qty", 0.0),
                o.optString("unit", "개"), o.optDouble("min", 0.0), o.optString("exp", ""), o.optLong("at", 0L),
                o.optString("loc", ""), o.optDouble("day", 0.0), o.optString("note", ""), o.optDouble("pack", 0.0).takeIf { it > 0 } ?: 0.0)
        }
    }

    private fun loadLog(): List<SupplyEvent> = SafeFile.loadList(logFile) { text ->
        val arr = JSONArray(text)
        (0 until arr.length()).mapNotNull {
            val o = arr.getJSONObject(it)
            val kind = runCatching { SupplyEventKind.valueOf(o.optString("k")) }.getOrNull() ?: return@mapNotNull null
            SupplyEvent(o.optLong("at"), o.optString("id"), o.optString("name"), o.optString("unit", DEFAULT_UNIT), kind,
                o.optDouble("d", 0.0), o.optDouble("q", 0.0))
        }
    }

    private fun loadFormula(initialPeople: () -> Int): SupplyFormula =
        if (formulaFile.exists()) runCatching { SupplyFormula.fromJson(formulaFile.readText()) }.getOrElse { SupplyFormula() }
        else SupplyFormula(adults = initialPeople().coerceIn(1, SupplyFormula.MAX_COUNT))

    private fun save() {
        val arr = JSONArray()
        _items.value.forEach {
            arr.put(JSONObject().put("id", it.id).put("name", it.name).put("cat", it.category).put("qty", it.qty)
                .put("unit", it.unit).put("min", it.minQty).put("exp", it.expiry).put("at", it.addedAt)
                .put("loc", it.location).put("day", it.perDay).put("note", it.note).put("pack", it.pack))
        }
        SafeFile.writeAtomic(file, arr.toString())
    }

    private fun saveLog() {
        val arr = JSONArray()
        _history.value.forEach {
            arr.put(JSONObject().put("at", it.at).put("id", it.itemId).put("name", it.name).put("unit", it.unit)
                .put("k", it.kind.name).put("d", it.delta).put("q", it.after))
        }
        SafeFile.writeAtomic(logFile, arr.toString())
    }

    private fun event(s: Supply, kind: SupplyEventKind, delta: Double, after: Double): SupplyEvent? =
        if (delta == 0.0 && kind != SupplyEventKind.ADD && kind != SupplyEventKind.IMPORT && kind != SupplyEventKind.REMOVE) null
        else SupplyEvent(System.currentTimeMillis(), s.id, s.name, s.unit, kind, SupplyLogic.round(delta), after)

    private fun log(s: Supply, kind: SupplyEventKind, delta: Double, after: Double) = logAll(listOfNotNull(event(s, kind, delta, after)))

    /** 여러 줄을 붙이고 파일은 한 번만 쓴다. 가져오기·일괄 삭제가 줄마다 디스크를 동기화하지 않게 한다. */
    private fun logAll(events: List<SupplyEvent>) {
        if (events.isEmpty()) return
        _history.value = events.fold(_history.value) { acc, e -> SupplyMath.append(acc, e) }
        saveLog()
    }

    fun setFormula(f: SupplyFormula) {
        _formula.value = f.sanitized()
        SafeFile.writeAtomic(formulaFile, _formula.value.toJson())
    }

    fun add(s: Supply): Supply {
        val n = s.copy(id = UUID.randomUUID().toString(), addedAt = System.currentTimeMillis())
        _items.value = _items.value + n
        save()
        log(n, SupplyEventKind.ADD, n.qty, n.qty)
        return n
    }

    /**
     * 여러 개를 한 번에 넣는다. 가져오기·추천 물품 일괄 추가는 실제로 새로 산 것이 아닐 수 있어
     * 일지의 '새로 추가'에 붙지 않게 addedAt 을 0 으로 둔다.
     */
    fun addAll(list: List<Supply>, kind: SupplyEventKind = SupplyEventKind.IMPORT): List<Supply> {
        if (list.isEmpty()) return emptyList()
        val timestamp = if (kind == SupplyEventKind.ADD) System.currentTimeMillis() else 0L
        val added = list.map { it.copy(id = UUID.randomUUID().toString(), addedAt = timestamp) }
        _items.value = _items.value + added
        save()
        logAll(added.mapNotNull { event(it, kind, it.qty, it.qty) })
        return added
    }

    fun update(s: Supply) {
        val old = _items.value.firstOrNull { it.id == s.id }
        _items.value = _items.value.map { if (it.id == s.id) s else it }
        save()
        if (old != null && old.qty != s.qty) log(s, SupplyEventKind.SET, s.qty - old.qty, s.qty)
    }

    /** 여러 물품을 한 번에 고친다(위치·분류·유통기한 옮기기, 가져오기 덮어쓰기). 수량이 바뀐 것만 기록한다. */
    fun updateAll(list: List<Supply>, kind: SupplyEventKind = SupplyEventKind.SET) {
        if (list.isEmpty()) return
        val byId = list.associateBy { it.id }
        val old = _items.value.associateBy { it.id }
        _items.value = _items.value.map { byId[it.id] ?: it }
        save()
        logAll(list.mapNotNull { n -> old[n.id]?.takeIf { it.qty != n.qty }?.let { o -> event(n, kind, n.qty - o.qty, n.qty) } })
    }

    /** 수량을 [delta] 만큼 바꾼다(소모는 음수). 0 아래로는 내려가지 않는다. */
    fun adjust(id: String, delta: Double) {
        val old = _items.value.firstOrNull { it.id == id } ?: return
        val q = SupplyLogic.round(old.qty + delta).coerceAtLeast(0.0)
        _items.value = _items.value.map { if (it.id == id) it.copy(qty = q) else it }
        save()
        log(old, if (delta < 0) SupplyEventKind.USE else SupplyEventKind.REFILL, q - old.qty, q)
    }

    fun setQty(id: String, qty: Double, kind: SupplyEventKind = SupplyEventKind.SET) {
        val old = _items.value.firstOrNull { it.id == id } ?: return
        val q = qty.coerceAtLeast(0.0)
        _items.value = _items.value.map { if (it.id == id) it.copy(qty = q) else it }
        save()
        log(old, kind, q - old.qty, q)
    }

    fun remove(id: String) { removeAll(setOf(id)) }

    /** 지운 물품과 원래 자리를 돌려준다. 되돌리기에 쓴다. */
    fun removeAll(ids: Set<String>): List<Pair<Supply, Int>> {
        val gone = _items.value.withIndex().filter { it.value.id in ids }.map { it.value to it.index }
        if (gone.isEmpty()) return gone
        _items.value = _items.value.filterNot { it.id in ids }
        save()
        logAll(gone.mapNotNull { (s, _) -> event(s, SupplyEventKind.REMOVE, -s.qty, 0.0) })
        return gone
    }

    /** 삭제 취소. 지운 자리에 그대로 되돌리고, 삭제 기록도 지운다. */
    fun restore(s: Supply, index: Int) = restoreAll(listOf(s to index))

    fun restoreAll(list: List<Pair<Supply, Int>>) {
        val todo = list.filter { (s, _) -> _items.value.none { it.id == s.id } }.sortedBy { it.second }
        if (todo.isEmpty()) return
        val out = _items.value.toMutableList()
        todo.forEach { (s, i) -> out.add(i.coerceIn(0, out.size), s) }
        _items.value = out
        save()
        val ids = todo.map { it.first.id }.toSet()
        val h = _history.value
        // 각 물품의 마지막 기록이 삭제이면 그 줄만 지운다.
        val lastIdx = ids.mapNotNull { id -> h.indexOfLast { it.itemId == id }.takeIf { it >= 0 && h[it].kind == SupplyEventKind.REMOVE } }.toSet()
        if (lastIdx.isNotEmpty()) { _history.value = h.filterIndexed { i, _ -> i !in lastIdx }; saveLog() }
    }

    fun clearHistory() { _history.value = emptyList(); saveLog() }

    companion object {
        const val LOG_FILE = "supply_log.json"
        const val FORMULA_FILE = "supply_formula.json"
    }
}

/** 소수는 둘째 자리까지(0.25 L 이 0.3 으로 보이지 않게), 끝의 0 은 뗀다. */
internal fun fmtQty(d: Double): String =
    if (d == Math.floor(d) && d < 1e9) d.toLong().toString()
    else "%.2f".format(d).trimEnd('0').trimEnd('.', ',').ifEmpty { "0" }

/** 편집 칸에 넣는 값. 표시용 [fmtQty] 와 달리 언어와 상관없이 그대로 다시 읽을 수 있고 반올림하지 않는다. */
internal fun editQty(d: Double): String = if (d == Math.floor(d) && d < 1e9) d.toLong().toString() else d.toString()

/** 유통기한까지 남은 일수. 날짜가 없거나 잘못되면 null. */
internal fun daysLeft(expiry: String, now: Long = System.currentTimeMillis()): Long? {
    if (expiry.isBlank()) return null
    val today = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    return runCatching { java.time.temporal.ChronoUnit.DAYS.between(today, java.time.LocalDate.parse(expiry.trim())) }.getOrNull()
}

enum class SupplySort { ADDED, EXPIRY, NAME, LOW_FIRST }

enum class SupplyStatus { ALL, LOW, EXPIRING }

/** 물품 화면을 칩 하나를 고른 채로 여는 경로 조각("tool/supplies/view/{filter}"). 홈 위젯의 물품 현황판이 쓴다. */
object SupplyFilter {
    const val EXPIRING = "expiring"
    const val LOW = "low"
    const val WATER = "water"
    const val FOOD = "food"

    /** 그 칩을 고른 채로 여는 물품 화면 경로. */
    fun route(filter: String) = "tool/supplies/view/$filter"

    /** 경로 조각을 (분류, 상태)로 바꾼다. 분류 이름은 저장된 물품의 분류 값(한국어)이다. */
    fun parse(filter: String?): Pair<String?, SupplyStatus> = when (filter) {
        EXPIRING -> null to SupplyStatus.EXPIRING
        LOW -> null to SupplyStatus.LOW
        WATER -> "식수" to SupplyStatus.ALL
        FOOD -> "식량" to SupplyStatus.ALL
        else -> null to SupplyStatus.ALL
    }
}

/** 화면과 떨어진 순수 계산. 단위 테스트 대상. */
object SupplyLogic {
    /** 유통기한이 이 날수 안으로 들어오면 '임박'. 사용자가 [EXPIRING_CHOICES] 중에서 바꿀 수 있고, 이 값은 기본값이다. */
    const val EXPIRING_DAYS = 30L
    val EXPIRING_CHOICES = listOf(7, 14, 30, 60, 90)

    fun isLow(s: Supply) = if (s.minQty > 0) s.qty <= s.minQty else s.qty <= 0.0

    fun isExpiring(s: Supply, now: Long = System.currentTimeMillis(), days: Long = EXPIRING_DAYS) = daysLeft(s.expiry, now)?.let { it <= days } == true

    /** 1인 하루 소모량과 [people] 명으로 계산한 남은 일수. 모르면 null. */
    fun daysOfSupply(s: Supply, people: Int = 1): Double? = if (s.perDay > 0) s.qty / (s.perDay * people.coerceAtLeast(1)) else null

    /** 0.1 + 0.2 같은 부동소수 찌꺼기를 지운다. */
    fun round(d: Double): Double = Math.round(d * 1000.0) / 1000.0

    /** 입력 칸 문자열을 수로. 쉼표 소수점도 받는다. */
    fun parseNum(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { !it.isNaN() && !it.isInfinite() && it >= 0 }

    /** 숫자 입력 칸에 허용하는 글자만 남긴다. */
    fun numInput(s: String): String = s.filter { it.isDigit() || it == '.' || it == ',' }.take(8)

    fun matches(s: Supply, query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        return s.name.contains(q, true) || s.location.contains(q, true) || s.note.contains(q, true) || s.category.contains(q, true)
    }

    fun filter(list: List<Supply>, category: String?, status: SupplyStatus, query: String, now: Long = System.currentTimeMillis(),
               days: Long = EXPIRING_DAYS) =
        list.filter { s ->
            (category == null || s.category == category) && matches(s, query) && when (status) {
                SupplyStatus.ALL -> true
                SupplyStatus.LOW -> isLow(s)
                SupplyStatus.EXPIRING -> isExpiring(s, now, days)
            }
        }

    fun sort(list: List<Supply>, sort: SupplySort, now: Long = System.currentTimeMillis(), days: Long = EXPIRING_DAYS): List<Supply> = when (sort) {
        SupplySort.ADDED -> list
        SupplySort.NAME -> list.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        SupplySort.EXPIRY -> list.sortedWith(compareBy<Supply> { daysLeft(it.expiry, now) == null }.thenBy { daysLeft(it.expiry, now) ?: 0L })
        SupplySort.LOW_FIRST -> list.sortedWith(compareByDescending<Supply> { isLow(it) }.thenByDescending { isExpiring(it, now, days) })
    }

    /** 다시 채워야 할 물품: 부족하거나 유통기한이 지났거나 곧 지나는 것. */
    fun restock(list: List<Supply>, now: Long = System.currentTimeMillis(), days: Long = EXPIRING_DAYS) =
        list.filter { isLow(it) || isExpiring(it, now, days) }

    /** [s] 이름으로 이미 목록에 있는 물품을 찾는다(추천 물품 체크용). 대소문자·앞뒤 공백 무시, 서로 포함하면 같은 것으로 본다. */
    fun findByName(list: List<Supply>, name: String): Supply? {
        val n = name.trim()
        if (n.isEmpty()) return null
        return list.firstOrNull { it.name.trim().equals(n, true) }
            ?: list.firstOrNull { it.name.isNotBlank() && (it.name.contains(n, true) || n.contains(it.name.trim(), true)) }
    }

    /** 오늘(기기 시간대)에서 [months] 개월 뒤 날짜, yyyy-MM-dd. */
    fun plusMonths(months: Int, now: Long = System.currentTimeMillis()): String {
        val c = Calendar.getInstance().apply { timeInMillis = now; add(Calendar.MONTH, months) }
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(c.time)
    }

    /** DatePicker 는 UTC 자정 ms 를 쓴다. */
    fun ymdToUtcMillis(ymd: String): Long? = runCatching {
        SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false; timeZone = TimeZone.getTimeZone("UTC") }.parse(ymd.trim())!!.time
    }.getOrNull()

    fun utcMillisToYmd(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(java.util.Date(ms))
}
