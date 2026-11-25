package com.magicconch.survival.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class RadioCountry(val code: String, val name: String, val count: Int)

/** radio-browser 의 정렬 기준. */
enum class RadioOrder(val api: String, val reverse: Boolean) {
    VOTES("votes", true),
    CLICKS("clickcount", true),
    TREND("clicktrend", true),
    NAME("name", false),
}

data class RadioQuery(val text: String = "", val country: String = "", val tag: String = "", val order: RadioOrder = RadioOrder.VOTES)

/**
 * radio-browser.info 공개 방송국 목록. 사용자들이 등록·투표하는 목록이라 투표와 재생 수로 유명한 채널을 가린다.
 * 검색어와 국가는 이 서버로 전해진다. 찾기 탭을 열었을 때만 접속한다.
 */
object RadioDirectory {
    const val PAGE = 40

    // 서버는 자원봉사로 운영되어 일부가 멈춰 있을 수 있으므로 차례로 시도한다. all 은 살아 있는 서버들의 DNS 묶음이다.
    private val HOSTS = listOf("all.api.radio-browser.info", "de2.api.radio-browser.info", "de1.api.radio-browser.info")
    private const val TIMEOUT_MS = 8_000
    private const val AGENT = "MagicConch/0.1"

    private var countriesCache: List<RadioCountry>? = null

    fun searchPath(q: RadioQuery, offset: Int, limit: Int = PAGE): String = buildString {
        append("/json/stations/search?hidebroken=true")
        append("&order=").append(q.order.api).append("&reverse=").append(q.order.reverse)
        append("&limit=").append(limit).append("&offset=").append(offset)
        if (q.text.isNotBlank()) append("&name=").append(URLEncoder.encode(q.text.trim(), "UTF-8"))
        if (q.country.isNotEmpty()) append("&countrycode=").append(URLEncoder.encode(q.country, "UTF-8"))
        if (q.tag.isNotEmpty()) append("&tag=").append(URLEncoder.encode(q.tag, "UTF-8"))
    }

    fun parseStations(json: String): List<Station> {
        val arr = JSONArray(json)
        val out = LinkedHashMap<String, Station>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val url = o.optString("url_resolved").ifBlank { o.optString("url") }
            val name = o.optString("name").trim()
            if (name.isEmpty() || !(url.startsWith("http://") || url.startsWith("https://"))) continue
            // 같은 방송이 이름만 같게 여러 번 등록된 경우가 많아 위쪽(인기 높은) 것만 남긴다.
            out.getOrPut(name.lowercase() + "|" + o.optString("countrycode")) {
                Station(
                    name = name, url = url, uuid = o.optString("stationuuid"), country = o.optString("countrycode"),
                    tags = o.optString("tags"), codec = o.optString("codec"), bitrate = o.optInt("bitrate"),
                )
            }
        }
        return out.values.toList()
    }

    fun parseCountries(json: String): List<RadioCountry> {
        val arr = JSONArray(json)
        return (0 until arr.length()).map { arr.getJSONObject(it) }
            .map { RadioCountry(it.optString("iso_3166_1"), it.optString("name"), it.optInt("stationcount")) }
            .filter { it.code.length == 2 && it.count > 0 }
    }

    fun parseResolved(json: String): String? = runCatching {
        val o = JSONObject(json)
        o.optString("url").takeIf { o.optBoolean("ok") && (it.startsWith("http://") || it.startsWith("https://")) }
    }.getOrNull()

    suspend fun search(q: RadioQuery, offset: Int): List<Station> = parseStations(get(searchPath(q, offset)))

    suspend fun countries(): List<RadioCountry> = countriesCache
        ?: parseCountries(get("/json/countries?hidebroken=true&order=stationcount&reverse=true")).also { countriesCache = it }

    /**
     * 재생 직전에 최신 스트림 주소를 받는다. 일부 방송은 서명이 만료되는 주소를 쓰기 때문이다.
     * 이 호출이 곧 목록의 재생 수 집계이기도 해서, API 문서가 재생 때 부르도록 권한다.
     */
    suspend fun resolve(uuid: String): String? = runCatching {
        parseResolved(get("/json/url/" + URLEncoder.encode(uuid, "UTF-8")))
    }.getOrNull()

    private suspend fun get(path: String): String = withContext(Dispatchers.IO) {
        var last: Exception? = null
        for (host in HOSTS) {
            try {
                return@withContext fetch("https://$host$path")
            } catch (e: IOException) {
                last = e
            }
        }
        throw last ?: IOException("no host")
    }

    private fun fetch(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = TIMEOUT_MS
            c.readTimeout = TIMEOUT_MS
            c.setRequestProperty("User-Agent", AGENT)
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }
}
