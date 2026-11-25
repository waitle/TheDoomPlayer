package com.magicconch.survival.diary

import android.content.Context
import com.magicconch.survival.data.SafeFile
import com.magicconch.survival.tools.Supply
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** 컨디션. 저장되는 값은 [key] 라서 이모지나 표시 문구를 바꿔도 기존 일지가 그대로 읽힌다. */
enum class Mood(val key: String, val emoji: String) {
    GREAT("great", "😄"),
    GOOD("good", "🙂"),
    OKAY("okay", "😐"),
    TIRED("tired", "😫"),
    SICK("sick", "🤒"),
    ANXIOUS("anxious", "😨"),
    ;

    companion object {
        fun fromKey(key: String?): Mood = entries.firstOrNull { it.key == key } ?: OKAY
    }
}

/** 일지를 쓰던 때의 물품 모습. 나중에 물품을 쓰거나 지워도 그날 기록은 그대로 남도록 값을 복사해 둔다. */
data class DiarySupply(val id: String, val name: String, val category: String, val qty: Double, val unit: String)

data class DiaryEntry(
    val id: String,
    /** 일지가 속한 날(yyyy-MM-dd). 지난 날을 나중에 써도 그 날에 모인다. */
    val date: String,
    val createdAt: Long,
    val updatedAt: Long,
    val title: String,
    val body: String,
    val mood: Mood,
    /** 이 일지를 쓰면서 함께 저장한, 새로 추가한 생존 물품. */
    val supplies: List<DiarySupply> = emptyList(),
    val lat: Double? = null,
    val lon: Double? = null,
)

object DiaryJson {
    fun encode(entries: List<DiaryEntry>): String {
        val arr = JSONArray()
        entries.forEach { e ->
            val sup = JSONArray()
            e.supplies.forEach { s ->
                sup.put(JSONObject().put("id", s.id).put("name", s.name).put("cat", s.category).put("qty", s.qty).put("unit", s.unit))
            }
            val o = JSONObject().put("id", e.id).put("date", e.date).put("at", e.createdAt).put("upd", e.updatedAt)
                .put("title", e.title).put("body", e.body).put("mood", e.mood.key).put("sup", sup)
            if (e.lat != null && e.lon != null) o.put("lat", e.lat).put("lon", e.lon)
            arr.put(o)
        }
        return arr.toString()
    }

    /** 형식이 깨져 있으면 예외를 던진다. 호출한 쪽([SafeFile.loadList])이 원본을 옆으로 치워 둔다. */
    fun decode(text: String): List<DiaryEntry> {
        val arr = JSONArray(text)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val createdAt = o.optLong("at", 0L)
            val sup = o.optJSONArray("sup")
            DiaryEntry(
                id = o.getString("id"),
                date = o.optString("date").takeIf { DiaryLogic.parseDate(it) != null } ?: DiaryLogic.dateOf(createdAt).toString(),
                createdAt = createdAt,
                updatedAt = o.optLong("upd", createdAt),
                title = o.optString("title", ""),
                body = o.optString("body", ""),
                mood = Mood.fromKey(o.optString("mood")),
                supplies = if (sup == null) emptyList() else (0 until sup.length()).map { j ->
                    val s = sup.getJSONObject(j)
                    DiarySupply(s.optString("id"), s.optString("name"), s.optString("cat", "기타"), s.optDouble("qty", 0.0), s.optString("unit", "개"))
                },
                lat = if (o.has("lat") && o.has("lon")) o.getDouble("lat") else null,
                lon = if (o.has("lat") && o.has("lon")) o.getDouble("lon") else null,
            )
        }
    }
}

/** 일지를 앱 내부 JSON 파일로 저장한다. */
class DiaryStore(ctx: Context) {
    private val file = File(ctx.filesDir, "diary.json")
    private val _entries = MutableStateFlow(DiaryLogic.sorted(SafeFile.loadList(file) { DiaryJson.decode(it) }))

    /** 최근 날짜 순, 같은 날이면 나중에 쓴 것이 앞. */
    val entries: StateFlow<List<DiaryEntry>> = _entries

    private fun save() = SafeFile.writeAtomic(file, DiaryJson.encode(_entries.value))

    /** 같은 id 가 있으면 바꾸고, 없으면 새로 넣는다. */
    fun upsert(e: DiaryEntry) {
        val rest = _entries.value.filterNot { it.id == e.id }
        _entries.value = DiaryLogic.sorted(rest + e)
        save()
    }

    fun remove(id: String) {
        _entries.value = _entries.value.filterNot { it.id == id }
        save()
    }
}

object DiaryLogic {
    fun dateOf(ms: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    fun parseDate(s: String): LocalDate? = runCatching { LocalDate.parse(s) }.getOrNull()

    fun sorted(list: List<DiaryEntry>): List<DiaryEntry> =
        list.sortedWith(compareByDescending<DiaryEntry> { it.date }.thenByDescending { it.createdAt })

    /**
     * [date] 일지에 함께 저장할 '새로 추가한' 물품.
     * 그 날이 끝나기 전에 목록에 넣었고, 다른 일지에 아직 붙지 않은 것만 고른다.
     * 일지를 안 쓴 날 추가한 물품도 다음에 쓰는 일지에 실린다. [ownId] 는 지금 고치는 일지라서 그 일지에 붙은 것은 다시 후보가 된다.
     * 넣은 시각을 모르는 물품(addedAt 0)은 '새로 추가'가 아니므로 뺀다.
     */
    fun pendingSupplies(
        supplies: List<Supply>,
        entries: List<DiaryEntry>,
        date: LocalDate,
        ownId: String? = null,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<DiarySupply> {
        val limit = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val taken = entries.filter { it.id != ownId }.flatMap { e -> e.supplies.map { it.id } }.toSet()
        return supplies.filter { it.addedAt in 1 until limit && it.id !in taken }
            .sortedBy { it.addedAt }
            .map { DiarySupply(it.id, it.name, it.category, it.qty, it.unit) }
    }

    /** 달력 칸. 첫 주 앞과 마지막 주 뒤는 null 로 채워 항상 7 의 배수다. */
    fun monthCells(month: YearMonth, firstDay: DayOfWeek): List<LocalDate?> {
        val lead = (month.atDay(1).dayOfWeek.value - firstDay.value + 7) % 7
        val cells = ArrayList<LocalDate?>()
        repeat(lead) { cells.add(null) }
        for (d in 1..month.lengthOfMonth()) cells.add(month.atDay(d))
        while (cells.size % 7 != 0) cells.add(null)
        return cells
    }

    /** [firstDay] 부터 시작하는 요일 순서. */
    fun weekdays(firstDay: DayOfWeek): List<DayOfWeek> = (0 until 7).map { firstDay.plus(it.toLong()) }

    /** 제목·본문·물품 이름에서 찾는다. 대소문자를 가리지 않고, 빈 검색어는 아무것도 찾지 않는다. */
    fun search(entries: List<DiaryEntry>, query: String): List<DiaryEntry> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return entries.filter { e ->
            e.title.contains(q, ignoreCase = true) || e.body.contains(q, ignoreCase = true) ||
                e.supplies.any { it.name.contains(q, ignoreCase = true) }
        }
    }

    /** 그 날을 대표하는 컨디션. 가장 나중에 쓴 일지의 것이다. */
    fun dayMood(dayEntries: List<DiaryEntry>): Mood? = dayEntries.maxByOrNull { it.createdAt }?.mood

    /** [month] 에 쓴 일지의 컨디션별 개수. 많은 순, 같으면 [Mood] 선언 순. */
    fun moodCounts(entries: List<DiaryEntry>, month: YearMonth): List<Pair<Mood, Int>> {
        val prefix = month.toString()
        return entries.filter { it.date.startsWith(prefix) }.groupingBy { it.mood }.eachCount()
            .toList().sortedWith(compareByDescending<Pair<Mood, Int>> { it.second }.thenBy { it.first.ordinal })
    }

    /** [month] 에 일지를 쓴 날 수. */
    fun daysLogged(entries: List<DiaryEntry>, month: YearMonth): Int {
        val prefix = month.toString()
        return entries.filter { it.date.startsWith(prefix) }.map { it.date }.toSet().size
    }
}
