package com.magicconch.survival.tools

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.magicconch.survival.R
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * 라디오 채널. [uuid] 는 방송국 목록(radio-browser)에서 고른 채널에만 있고, 재생 때 스트림 주소를 새로 받는 데 쓴다.
 * [preset] 이 있으면(기본 채널) 화면에는 번역된 이름을, 없으면 [name] 을 그대로 보인다.
 */
data class Station(
    val name: String,
    val url: String,
    val uuid: String = "",
    val country: String = "",
    val tags: String = "",
    val codec: String = "",
    val bitrate: Int = 0,
    val group: String = "",
    val preset: String = "",
) {
    /** 목록(uuid)에서 왔든 주소로 넣었든 같은 채널을 가리키는 식별자. */
    val id: String get() = uuid.ifEmpty { url }
}

@StringRes
private fun presetName(preset: String): Int = when (preset) {
    "bbc" -> R.string.tl_radio_st_bbc
    "npr" -> R.string.tl_radio_st_npr
    "ebs" -> R.string.tl_radio_st_ebs
    else -> 0
}

fun Station.label(ctx: Context): String = presetName(preset).let { if (it != 0) ctx.getString(it) else name }

/** "AAC 128 kbps · news, talk" 처럼 채널 이름 아래 보이는 한 줄. */
fun Station.detail(): String = listOfNotNull(
    flagEmoji(country).ifEmpty { null },
    codec.takeIf { it.isNotBlank() && !it.equals("UNKNOWN", ignoreCase = true) }?.let { c -> if (bitrate > 0) "$c $bitrate kbps" else c },
    tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(3).joinToString(", ").ifEmpty { null },
).joinToString(" · ")

/** ISO 국가 코드를 국기 이모지로 바꾼다. 두 글자 영문이 아니면 빈 문자열. */
fun flagEmoji(code: String): String {
    val c = code.uppercase(Locale.ROOT)
    if (c.length != 2 || c.any { it !in 'A'..'Z' }) return ""
    return c.map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")
}

/** 채널 목록을 다루는 순수 함수. 안드로이드에 기대지 않아 단위 테스트한다. */
object StationOps {
    /** 내 채널 화면의 필터: 전체·최근 재생 또는 그룹·국가 하나. */
    const val FILTER_ALL = "all"
    const val FILTER_RECENT = "recent"
    fun groupFilter(group: String) = "g:$group"
    fun countryFilter(code: String) = "c:$code"

    fun filtered(list: List<Station>, recents: List<Station>, filter: String): List<Station> = when {
        filter == FILTER_RECENT -> recents
        filter.startsWith("g:") -> list.filter { it.group == filter.drop(2) }
        filter.startsWith("c:") -> list.filter { it.country == filter.drop(2) }
        else -> list
    }

    /** 필터로 일부만 보이는 상태에서도 전체 순서가 어긋나지 않도록, 끌어 놓은 자리의 채널 위치로 옮긴다. */
    fun moved(list: List<Station>, fromId: String, toId: String): List<Station> {
        val from = list.indexOfFirst { it.id == fromId }
        val to = list.indexOfFirst { it.id == toId }
        if (from < 0 || to < 0 || from == to) return list
        return list.toMutableList().apply { add(to, removeAt(from)) }
    }

    fun toTop(list: List<Station>, id: String): List<Station> {
        val s = list.firstOrNull { it.id == id } ?: return list
        return listOf(s) + list.filter { it.id != id }
    }

    fun contains(list: List<Station>, s: Station): Boolean = list.any { it.id == s.id || it.url == s.url }

    /** 이미 있는 채널은 건너뛰고 끝에 붙인다. */
    fun added(list: List<Station>, more: List<Station>): List<Station> {
        val out = list.toMutableList()
        more.forEach { if (!contains(out, it)) out += it }
        return out
    }

    fun removed(list: List<Station>, id: String): List<Station> = list.filter { it.id != id }

    fun replaced(list: List<Station>, id: String, s: Station): List<Station> = list.map { if (it.id == id) s else it }

    fun sortedByName(list: List<Station>, label: (Station) -> String): List<Station> =
        list.sortedBy { label(it).lowercase(Locale.ROOT) }

    /** 국가로 묶되 같은 국가 안의 순서는 그대로 둔다. 국가를 모르는 채널은 뒤로 보낸다. */
    fun sortedByCountry(list: List<Station>): List<Station> =
        list.sortedBy { it.country.ifEmpty { "￿" } }

    fun groups(list: List<Station>): List<String> = list.map { it.group }.filter { it.isNotBlank() }.distinct()

    fun countries(list: List<Station>): List<String> = list.map { it.country }.filter { it.isNotBlank() }.distinct()

    /** 새 이름이 비어 있으면 그룹만 풀고 채널은 남긴다. */
    fun renamedGroup(list: List<Station>, old: String, new: String): List<Station> =
        list.map { if (it.group == old) it.copy(group = new.trim()) else it }

    fun pushRecent(recents: List<Station>, s: Station, limit: Int = 20): List<Station> =
        (listOf(s) + recents.filter { it.id != s.id }).take(limit)

    fun encode(list: List<Station>): String {
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject().put("name", it.name).put("url", it.url).put("uuid", it.uuid).put("country", it.country)
                    .put("tags", it.tags).put("codec", it.codec).put("bitrate", it.bitrate).put("group", it.group).put("preset", it.preset),
            )
        }
        return arr.toString()
    }

    /** 예전 형식([{name,url}])도 그대로 읽는다. 깨진 데이터는 빈 목록으로 본다. */
    fun decode(json: String?): List<Station> = runCatching {
        val arr = JSONArray(json.orEmpty().ifEmpty { "[]" })
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Station(
                name = o.getString("name"), url = o.getString("url"), uuid = o.optString("uuid"), country = o.optString("country"),
                tags = o.optString("tags"), codec = o.optString("codec"), bitrate = o.optInt("bitrate"),
                group = o.optString("group"), preset = o.optString("preset"),
            )
        }
    }.getOrDefault(emptyList())

    /** 다른 플레이어와 주고받을 수 있는 확장 M3U. 그룹과 국가, 방송국 목록 id 는 속성으로 함께 적는다. */
    fun toM3u(list: List<Station>, label: (Station) -> String): String = buildString {
        append("#EXTM3U\n")
        list.forEach { s ->
            append("#EXTINF:-1")
            if (s.uuid.isNotEmpty()) append(" tvg-id=\"").append(attr(s.uuid)).append('"')
            if (s.country.isNotEmpty()) append(" tvg-country=\"").append(attr(s.country)).append('"')
            if (s.group.isNotEmpty()) append(" group-title=\"").append(attr(s.group)).append('"')
            append(',').append(label(s).replace('\n', ' ')).append('\n')
            append(s.url).append('\n')
        }
    }

    private fun attr(v: String) = v.replace("\"", "").replace('\n', ' ')

    private val UUID_FORM = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")

    fun parseM3u(text: String): List<Station> {
        val out = mutableListOf<Station>()
        var info = ""
        text.lineSequence().map { it.trim().removePrefix("\uFEFF") }.forEach { line ->
            when {
                line.startsWith("#EXTINF", ignoreCase = true) -> info = line
                line.isEmpty() || line.startsWith("#") -> Unit
                line.startsWith("http://", ignoreCase = true) || line.startsWith("https://", ignoreCase = true) -> {
                    val name = infoName(info).ifBlank { line.take(40) }
                    out += Station(
                        name = name, url = line,
                        // 다른 앱의 tvg-id 는 방송국 목록 id 가 아니므로 형식이 맞을 때만 받는다.
                        uuid = infoAttr(info, "tvg-id").takeIf { UUID_FORM.matches(it) }.orEmpty(), country = infoAttr(info, "tvg-country").uppercase(Locale.ROOT).take(2),
                        group = infoAttr(info, "group-title"),
                    )
                    info = ""
                }
            }
        }
        return out
    }

    private fun infoAttr(info: String, key: String): String =
        Regex("""(?:^|\s)$key="([^"]*)"""").find(info)?.groupValues?.get(1).orEmpty()

    /** 속성값 안의 쉼표에 속지 않도록 따옴표 바깥의 첫 쉼표 뒤를 이름으로 본다. */
    private fun infoName(info: String): String {
        var quoted = false
        info.forEachIndexed { i, c ->
            if (c == '"') quoted = !quoted
            else if (c == ',' && !quoted) return info.substring(i + 1).trim()
        }
        return ""
    }
}

/** 내 채널 목록·최근 재생·보기 방식을 저장한다. 화면과 재생기, 알림이 같은 상태를 본다. */
object RadioLibrary {
    private const val PREFS = "magic_conch"
    private const val KEY = "radio_library"
    private const val KEY_LEGACY = "radio_stations"
    private const val KEY_RECENT = "radio_recent"
    private const val KEY_GRID = "radio_grid"
    private const val KEY_FILTER = "radio_filter"
    private const val KEY_COUNTRY = "radio_country"

    // 연결을 확인한 공개 스트림. 방송사 사정으로 주소가 바뀔 수 있다.
    val presets = listOf(
        Station("BBC World Service", "https://stream.live.vc.bbcmedia.co.uk/bbc_world_service", country = "GB", tags = "news", preset = "bbc"),
        Station("NPR", "https://npr-ice.streamguys1.com/live.mp3", country = "US", tags = "news", preset = "npr"),
        Station("EBS FM", "https://ebsonair.ebs.co.kr/fmradiofamilypc/familypc1m/playlist.m3u8", country = "KR", preset = "ebs"),
    )

    var stations by mutableStateOf(emptyList<Station>())
        private set
    var recents by mutableStateOf(emptyList<Station>())
        private set
    var grid by mutableStateOf(false)
        private set
    var filter by mutableStateOf(StationOps.FILTER_ALL)
        private set

    private var loaded = false

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun ensureLoaded(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = prefs(ctx)
        // 처음 열 때는 기본 채널 뒤에 예전에 직접 넣은 채널을 이어 붙인다. 이후에는 사용자가 지운 기본 채널을 되살리지 않는다.
        // 예전 화면은 같은 주소를 두 번 넣을 수 있었는데, 목록의 키가 겹치면 안 되므로 여기서 걸러 낸다.
        stations = if (p.contains(KEY)) StationOps.added(emptyList(), StationOps.decode(p.getString(KEY, null)))
        else StationOps.added(presets, StationOps.decode(p.getString(KEY_LEGACY, null)))
        recents = StationOps.decode(p.getString(KEY_RECENT, null))
        grid = p.getBoolean(KEY_GRID, false)
        filter = p.getString(KEY_FILTER, null) ?: StationOps.FILTER_ALL
    }

    /** 끄는 동안에는 [persist] 를 꺼 두고, 놓을 때 한 번만 저장한다. */
    fun update(ctx: Context, list: List<Station>, persist: Boolean = true) {
        stations = list
        if (persist) save(ctx)
    }

    fun save(ctx: Context) {
        prefs(ctx).edit().putString(KEY, StationOps.encode(stations)).apply()
    }

    fun noteRecent(ctx: Context, s: Station) {
        recents = StationOps.pushRecent(recents, s)
        prefs(ctx).edit().putString(KEY_RECENT, StationOps.encode(recents)).apply()
    }

    fun chooseGrid(ctx: Context, on: Boolean) {
        grid = on
        prefs(ctx).edit().putBoolean(KEY_GRID, on).apply()
    }

    fun chooseFilter(ctx: Context, f: String) {
        filter = f
        prefs(ctx).edit().putString(KEY_FILTER, f).apply()
    }

    /** 고른 적이 없으면 기기 지역에서 시작한다. 빈 문자열은 "모든 국가". */
    fun country(ctx: Context): String = prefs(ctx).getString(KEY_COUNTRY, null) ?: Locale.getDefault().country

    fun chooseCountry(ctx: Context, code: String) {
        prefs(ctx).edit().putString(KEY_COUNTRY, code).apply()
    }
}
