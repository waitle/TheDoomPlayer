package com.magicconch.survival.tools

import com.magicconch.survival.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 저장한 지점이 아닌 나침반 목표(붙여 넣은 좌표, 지도에서 고른 자리). */
data class CoordTarget(val lat: Double, val lon: Double, val name: String) {
    fun encode(): String = "$lat,$lon," + name.replace('\n', ' ')

    companion object {
        fun decode(s: String): CoordTarget? {
            val p = s.split(',', limit = 3)
            if (p.size < 2) return null
            val lat = p[0].toDoubleOrNull() ?: return null
            val lon = p[1].toDoubleOrNull() ?: return null
            if (!CoordParser.valid(lat, lon)) return null
            return CoordTarget(lat, lon, p.getOrNull(2).orEmpty())
        }
    }
}

/**
 * 나침반 목표. 지도 화면에서 고른 자리를 나침반 화면이 이어받도록 앱 전체에서 하나만 둔다.
 * [picking] 은 나침반에서 "지도에서 고르기"를 눌러 지도로 간 상태다.
 */
object CompassTargets {
    private val _target = MutableStateFlow<CoordTarget?>(null)
    val target: StateFlow<CoordTarget?> = _target.asStateFlow()
    private var loaded = false

    /** 나침반에서 지도로 고르러 갔는지. 지도는 이 동안 안내 줄을 보여 준다. */
    val picking = MutableStateFlow(false)

    /** 지도에서 막 목표를 골라 나침반으로 넘어가는 중인지. 나침반은 이것을 보고 그 목표를 고른다. 한 번 읽으면 지운다. */
    var justPicked = false

    fun load(prefs: Prefs) {
        if (loaded) return
        loaded = true
        _target.value = CoordTarget.decode(prefs.compassTarget)
    }

    fun set(prefs: Prefs, t: CoordTarget?) {
        loaded = true
        _target.value = t
        prefs.compassTarget = t?.encode().orEmpty()
    }
}

/**
 * 붙여 넣은 글에서 위경도를 읽는다. 받는 꼴:
 * - `37.5665, 126.9780` · `37.5665 126.9780` · `geo:37.5,126.9` · 지도 주소의 `@37.5,126.9` · `q=37.5,126.9`
 * - `37°33'59"N 126°58'40"E` · `N 37°33.98' E 126°58.67'` · `37.5665N 126.978E` (S·W 는 음수)
 */
object CoordParser {
    fun valid(lat: Double, lon: Double) = lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)

    private val GRID_LABEL = Regex("""^\s*(?:국가지점번호|지점번호|MGRS|mgrs)\s*[:：]?\s*""")

    private val DECIMAL_PAIR =Regex("""(-?\d{1,3}(?:\.\d+)?)\s*[,;\s]\s*(-?\d{1,3}(?:\.\d+)?)""")

    // 도[분[초]]. 반구 글자는 앞에 붙는 꼴과 뒤에 붙는 꼴을 따로 읽는다(둘을 한 식에 넣으면 다음 값의 글자를 가져간다).
    private const val BODY = """(\d{1,3}(?:\.\d+)?)\s*[°º˚]?\s*(?:(\d{1,2}(?:\.\d+)?)\s*['′]\s*)?(?:(\d{1,2}(?:\.\d+)?)\s*(?:["″]|'')\s*)?"""
    private val PREFIX = Regex("""([NSEWnsew])\s*""" + BODY)
    private val SUFFIX = Regex(BODY + """([NSEWnsew])""")

    fun parse(input: String): Pair<Double, Double>? {
        val text = input.trim().replace('，', ',')
        if (text.isEmpty()) return null
        // 국가지점번호("다사 5390 5195")와 MGRS("52S CG 23495 59651")는 "52S" 가 도·반구로 읽히기 전에 본다.
        com.magicconch.survival.location.GridRef.parse(text.replace(GRID_LABEL, ""))?.let { (la, lo) -> if (valid(la, lo)) return la to lo }
        parseDms(text)?.let { return it }
        // 주소 안의 좌표(@lat,lon / q=lat,lon / geo:lat,lon)를 먼저 본다.
        Regex("""(?:@|[?&](?:q|ll|query|center)=|geo:)\s*(-?\d{1,3}(?:\.\d+)?)\s*,\s*(-?\d{1,3}(?:\.\d+)?)""").find(text)?.let { m ->
            val lat = m.groupValues[1].toDouble(); val lon = m.groupValues[2].toDouble()
            if (valid(lat, lon)) return lat to lon
        }
        DECIMAL_PAIR.findAll(text).forEach { m ->
            val lat = m.groupValues[1].toDoubleOrNull() ?: return@forEach
            val lon = m.groupValues[2].toDoubleOrNull() ?: return@forEach
            if (valid(lat, lon)) return lat to lon
        }
        return null
    }

    /** 반구 글자가 붙은 두 값. 글자가 없으면 null 이라 소수 짝으로 읽는다. */
    private fun parseDms(text: String): Pair<Double, Double>? {
        if (text.none { it in "NSEWnsew" } || text.contains("://") || text.startsWith("geo:", ignoreCase = true)) return null
        var lat: Double? = null
        var lon: Double? = null
        val firstLetter = text.indexOfFirst { it in "NSEWnsew" }
        val firstDigit = text.indexOfFirst { it.isDigit() }
        val prefix = firstDigit < 0 || firstLetter < firstDigit
        for (m in (if (prefix) PREFIX else SUFFIX).findAll(text)) {
            val g = m.groupValues
            val hemi = (if (prefix) g[1] else g[4]).uppercase()
            val off = if (prefix) 1 else 0
            val deg = g[1 + off].toDoubleOrNull() ?: continue
            val min = g[2 + off].toDoubleOrNull() ?: 0.0
            val sec = g[3 + off].toDoubleOrNull() ?: 0.0
            if (min >= 60 || sec >= 60) return null
            val v = deg + min / 60.0 + sec / 3600.0
            when (hemi) {
                "N" -> lat = v
                "S" -> lat = -v
                "E" -> lon = v
                "W" -> lon = -v
            }
        }
        val a = lat ?: return null
        val b = lon ?: return null
        return if (valid(a, b)) a to b else null
    }
}
