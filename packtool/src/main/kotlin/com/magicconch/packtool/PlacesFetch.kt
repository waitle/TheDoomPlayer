package com.magicconch.packtool

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.magicconch.survival.kb.place.PlaceFormat
import com.magicconch.survival.kb.place.PlacePackBuilder
import com.magicconch.survival.kb.place.PlaceRecord
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.time.LocalDate
import kotlin.math.atan
import kotlin.math.exp

/** 재난안전데이터 공유플랫폼(safetydata.go.kr) 자료 하나. 자료마다 인증키가 달라 [env] 환경 변수에서 읽는다. */
private class SafetySource(
    val id: String,
    val env: String,
    val api: String,
    val label: String,
    val kind: String,
    val record: (JSONObject) -> PlaceRecord?,
)

private const val SAFETY_BASE = "https://www.safetydata.go.kr/V2/api"
private const val SAFETY_ROWS = 1000

private fun JSONObject.num(name: String): Double? = text(name).toDoubleOrNull()

private fun capacity(o: JSONObject, name: String): String = o.num(name)?.toLong()?.takeIf { it > 0 }?.let { " · 수용 ${it}명" }.orEmpty()

/** 웹 메르카토르(EPSG:3857) 좌표를 위도·경도로. 지진옥외대피소는 이 좌표만 준다. */
internal fun mercatorToLatLon(x: Double, y: Double): Pair<Double, Double> {
    val r = 6_378_137.0
    return Math.toDegrees(2 * atan(exp(y / r)) - Math.PI / 2) to Math.toDegrees(x / r)
}

/** 생활안전지도 계열 자료(지진옥외대피소·비상급수시설)는 좌표를 XMAP_CRTS·YMAP_CRTS 로, 주소를 조각으로 준다. */
private fun mercatorOf(o: JSONObject): Pair<Double, Double>? {
    val x = o.num("XMAP_CRTS") ?: return null
    val y = o.num("YMAP_CRTS") ?: return null
    return mercatorToLatLon(x, y)
}

private fun roadAddress(o: JSONObject): String {
    val no = listOfNotNull(o.num("ADDR_MNO")?.toLong()?.takeIf { it > 0 }, o.num("ADDR_SNO")?.toLong()?.takeIf { it > 0 }).joinToString("-")
    return listOf(o.text("CTPV_NM"), o.text("SGG_NM"), o.text("ROAD_NM"), no).filter { it.isNotEmpty() }.joinToString(" ")
}

private val SAFETY_SOURCES = listOf(
    SafetySource("aed", "SAFETY_KEY_AED", "DSSP-IF-00068", "자동심장충격기(AED)", PlaceFormat.AED) { o ->
        val lat = o.num("LAT") ?: return@SafetySource null
        val lon = o.num("LOT") ?: return@SafetySource null
        PlaceRecord(PlaceFormat.AED, o.text("MNG_INST_NM").ifEmpty { o.text("INSTL_PSTN") }, lat, lon, o.text("ADDR"), o.text("INSTL_PSTN"))
    },
    SafetySource("quake", "SAFETY_KEY_QUAKE", "DSSP-IF-00103", "지진옥외대피소", PlaceFormat.SHELTER) { o ->
        val (lat, lon) = mercatorOf(o) ?: return@SafetySource null
        PlaceRecord(PlaceFormat.SHELTER, o.text("THINGS_NM"), lat, lon, roadAddress(o), "지진 옥외대피소")
    },
    SafetySource("temp", "SAFETY_KEY_TEMP", "DSSP-IF-10945", "이재민 임시주거시설", PlaceFormat.SHELTER) { o ->
        val lat = o.num("LA") ?: return@SafetySource null
        val lon = o.num("LO") ?: return@SafetySource null
        val address = o.text("RN_DTL_ADRES").ifEmpty { o.text("DTL_ADRES") }
        PlaceRecord(PlaceFormat.SHELTER, o.text("VT_ACMDFCLTY_NM"), lat, lon, address, "이재민 임시주거시설" + capacity(o, "VT_ACMD_PSBL_NMPR"))
    },
    SafetySource("tsunami", "SAFETY_KEY_TSUNAMI", "DSSP-IF-10944", "지진해일 긴급대피장소", PlaceFormat.SHELTER) { o ->
        if (o.text("USE_AT").equals("N", ignoreCase = true)) return@SafetySource null
        val lat = o.num("LA") ?: return@SafetySource null
        val lon = o.num("LO") ?: return@SafetySource null
        val address = o.text("RN_DTL_ADRES").ifEmpty { o.text("SHNT_PLACE_DTL_POSITION") }
        PlaceRecord(PlaceFormat.SHELTER, o.text("SHNT_PLACE_NM"), lat, lon, address, "지진해일 긴급대피장소" + capacity(o, "PSBL_NMPR"))
    },
    SafetySource("water", "SAFETY_KEY_WATER", "DSSP-IF-00098", "비상급수시설", PlaceFormat.WATER) { o ->
        val (lat, lon) = mercatorOf(o) ?: return@SafetySource null
        PlaceRecord(PlaceFormat.WATER, o.text("HALAREA_NM"), lat, lon, roadAddress(o), "민방위 비상급수시설")
    },
)

private fun safetyPage(s: SafetySource, key: String, page: Int): JSONObject {
    val url = "$SAFETY_BASE/${s.api}?serviceKey=${URLEncoder.encode(key, "UTF-8")}&returnType=json&pageNo=$page&numOfRows=$SAFETY_ROWS"
    var failure = ""
    repeat(4) { attempt ->
        try {
            val text = URI(url).toURL().openConnection().run {
                connectTimeout = 30_000
                readTimeout = 60_000
                getInputStream().use { it.readBytes().toString(Charsets.UTF_8) }
            }
            val o = JSONObject(text)
            val code = o.getJSONObject("header").optString("resultCode")
            if (code == "00") return o
            failure = "resultCode $code ${o.getJSONObject("header").optString("resultMsg")}"
        } catch (e: Exception) {
            // 예외 메시지에는 키가 든 주소가 들어갈 수 있어 종류만 남긴다.
            failure = e.javaClass.simpleName
        }
        Thread.sleep(2_000L * (attempt + 1))
    }
    throw IllegalStateException("${s.label} page $page 받기 실패: $failure")
}

/** 한 자료를 끝까지 받아 [raw] 에 한 줄에 한 건씩 쓴다. 다 받은 뒤에야 원래 이름으로 바꿔, 받다 만 원본이 남지 않게 한다. */
private fun safetyDownload(s: SafetySource, key: String, raw: File) {
    val part = File(raw.path + ".part")
    var seen = 0
    try {
        part.bufferedWriter(Charsets.UTF_8).use { w ->
            var page = 1
            while (true) {
                val body = safetyPage(s, key, page)
                val items = body.optJSONArray("body")
                val n = items?.length() ?: 0
                for (i in 0 until n) { w.write(items!!.getJSONObject(i).toString()); w.newLine() }
                seen += n
                val all = body.optInt("totalCount")
                if (seen >= all || n == 0) {
                    check(seen >= all && all > 0) { "${s.label}: 받은 건수($seen)가 전체($all)와 다릅니다" }
                    break
                }
                page++
            }
        }
    } catch (e: Exception) {
        part.delete()
        throw e
    }
    raw.delete()
    check(part.renameTo(raw)) { "이름을 바꾸지 못했습니다: $part" }
    println("${s.label}: 받음 $seen → ${raw.name}")
}

/**
 * 재난안전데이터 공유플랫폼에서 대피소·AED·비상급수시설 좌표를 받아 위치 팩(.placepack)을 만들고, 옆에 서버에 올릴 manifest.json 을 쓴다.
 * 인증키는 자료마다 따로 발급되므로 SAFETY_KEY_AED, SAFETY_KEY_QUAKE, SAFETY_KEY_TEMP, SAFETY_KEY_TSUNAMI, SAFETY_KEY_WATER 환경 변수로 준다.
 * 받은 원본은 `<폴더>/raw/<자료>.jsonl` 에 한 줄에 한 건씩 남긴다. 키마다 하루 호출 한도가 있어, `--reuse true` 면 이미 받아 둔 원본으로 팩만 다시 만든다.
 * 키도 원본도 없는 자료는 건너뛴다. 받다가 실패하면 팩을 만들지 않는다. 서버 규격은 docs/PACKAGING.md.
 */
fun placesFetch(a: Args) {
    // 같은 날 팩을 다시 내면 --rev 로 판을 올린다. 파일 이름과 version 이 달라져야 앱과 캐시가 새 팩으로 본다.
    val date = (a.get("--date") ?: LocalDate.now().toString()) + a.get("--rev")?.let { ".$it" }.orEmpty()
    val dir = File(a.require("--dir")).absoluteFile.also { it.mkdirs() }
    val only = a.get("--only")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
    only?.minus(SAFETY_SOURCES.map { it.id }.toSet())?.takeIf { it.isNotEmpty() }?.let { throw UsageException("--only 에 모르는 값: $it") }
    val reuse = a.get("--reuse")?.lowercase() in setOf("true", "1", "yes")
    val rawDir = File(dir, "raw").also { it.mkdirs() }
    val sources = SAFETY_SOURCES.filter { only == null || it.id in only }.mapNotNull { s ->
        val raw = File(rawDir, "${s.id}.jsonl")
        if (reuse && raw.isFile) { println("${s.label}: 받아 둔 원본을 씁니다 (${raw.name})"); return@mapNotNull s to raw }
        val key = System.getenv(s.env)?.takeIf { it.isNotBlank() }
        if (key == null) { println("${s.label}: 환경 변수 ${s.env} 가 없어 건너뜁니다"); null } else { safetyDownload(s, key, raw); s to raw }
    }
    if (sources.isEmpty()) throw UsageException("인증키가 하나도 없습니다. 환경 변수: ${SAFETY_SOURCES.joinToString(", ") { it.env }}")

    val out = File(dir, "places-$date.${PlaceFormat.EXTENSION}")
    val part = File(out.path + ".part").also { it.delete() }
    val conn = BundledSQLiteDriver().open(part.path)
    val kinds = LinkedHashMap<String, Long>()
    val total = try {
        PlacePackBuilder(conn, a.get("--title") ?: "대피소·AED·급수 위치", "행정안전부 재난안전데이터 공유플랫폼", date).use { b ->
            for ((s, raw) in sources) {
                var seen = 0
                var added = 0L
                raw.useLines(Charsets.UTF_8) { lines ->
                    for (line in lines) {
                        if (line.isBlank()) continue
                        seen++
                        if (s.record(JSONObject(line))?.let(b::add) == true) added++
                    }
                }
                kinds.merge(s.kind, added, Long::plus)
                println("${s.label}: 원본 $seen, 넣음 $added, 건너뜀(좌표 없음·중복·미사용) ${seen - added}")
            }
            b.finish()
        }
    } catch (e: Exception) {
        runCatching { conn.close() }
        part.delete()
        throw e
    }
    conn.close()
    out.delete()
    check(part.renameTo(out)) { "이름을 바꾸지 못했습니다: $part" }

    val manifest = JSONObject()
        .put("format", PlaceFormat.VERSION)
        .put("version", date)
        .put("file", out.name)
        .put("bytes", out.length())
        .put("sha256", sha256(out))
        .put("count", total)
    val manifestFile = File(dir, "manifest.json")
    manifestFile.writeText(manifest.toString(2) + "\n", Charsets.UTF_8)
    println("팩 전체 $total 곳 $kinds, 파일 ${out.length()} bytes → $out\n  ${manifestFile.name} → $manifestFile")
}
