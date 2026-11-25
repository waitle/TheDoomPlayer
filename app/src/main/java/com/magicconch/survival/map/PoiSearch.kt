package com.magicconch.survival.map

import com.magicconch.survival.location.Geo
import java.io.File

/** 위치 팩에서 온 곳 하나의 설명. [note] 는 건물 안 설치 위치 같은 덧붙임이다. */
data class PoiDetail(val name: String, val address: String, val note: String)

/**
 * 검색으로 찾은 장소 하나. [item] 이 null 이면 이름으로만 찾은 것.
 * [details] 는 위치 팩에서 온 곳일 때 이 자리에 있는 것들이다(한 건물에 AED 가 여러 대면 여러 개). 지도 파일에서 찾은 곳은 비어 있다.
 */
data class PoiHit(
    val item: LegendItem?, val name: String, val lat: Double, val lon: Double, val meters: Double,
    val details: List<PoiDetail> = emptyList(),
    /** 재난 대피소면 이 자리의 대피소 종류들(한 학교가 이재민·지진 대피소를 겸하기도 한다). */
    val shelters: List<ShelterType> = emptyList(),
) {
    /** 지도 핀과 목록에 쓰는 기호. 대피소는 종류마다 다르다. */
    val emoji: String get() = shelters.firstOrNull()?.emoji ?: item?.emoji ?: "📍"
}

/** 지도 파일에서 읽은 점 하나(속성 + 위치). 속성은 지도 파일의 것 그대로(class, subclass, name …). */
class RawPoi(val tags: Map<String, String>, val lat: Double, val lon: Double)

/**
 * 설치된 오프라인 지도(.pmtiles)에 들어 있는 장소(POI)를 읽어 근처의 범례·이름을 찾는다. 인터넷이 필요 없다.
 * 지도 그림을 그리는 쪽과 따로 파일을 열어 읽으므로, 지도를 움직여도 서로 방해하지 않는다.
 */
object PoiSearch {
    /** 장소가 빠짐없이 들어 있는 배율. 지도 파일의 가장 큰 배율이 이보다 작으면 그 배율로 읽는다. */
    private const val ZOOM = 14

    /** [scan] 의 결과. [covered] 는 설치된 지도 중 이 자리를 덮는 것이 있었는지. */
    class Scan(val pois: List<RawPoi>, val covered: Boolean)

    /** 타일 한 칸에 든 장소를 [out] 에 더한다. 옆 칸과 겹치게 들어 있는 가장자리 밖의 점은 뺀다. */
    private fun readTile(pm: PmTiles, z: Int, x: Int, y: Int, out: MutableList<RawPoi>) {
        val bytes = runCatching { pm.tile(z, x, y) }.getOrNull() ?: return
        for ((layer, points) in Mvt.points(bytes, PoiClasses.LAYERS)) {
            for (p in points) {
                if (p.fx < 0.0 || p.fx >= 1.0 || p.fy < 0.0 || p.fy >= 1.0) continue
                val tags = if (layer == PoiClasses.POI) p.tags else p.tags + (PoiClasses.LAYER_KEY to layer)
                out += RawPoi(tags, TileMath.lat(y, p.fy, z), TileMath.lon(x, p.fx, z))
            }
        }
    }

    private fun zoomOf(pm: PmTiles) = minOf(ZOOM, pm.header.maxZoom)

    /** 중심에서 타일 [rings] 칸 떨어진 사각형(14레벨 한 칸은 중위도에서 약 2km) 안의 장소들. */
    fun scan(files: List<File>, center: LatLong, rings: Int): Scan {
        var covered = false
        val out = ArrayList<RawPoi>()
        for (f in files) {
            val pm = PmTiles.open(f) ?: continue
            pm.use {
                if (!pm.header.contains(center.latitude, center.longitude)) return@use
                covered = true
                val z = zoomOf(pm)
                val max = (1 shl z) - 1
                val cx = TileMath.x(center.longitude, z)
                val cy = TileMath.y(center.latitude, z)
                for (y in (cy - rings).coerceAtLeast(0)..(cy + rings).coerceAtMost(max)) {
                    for (x in (cx - rings).coerceAtLeast(0)..(cx + rings).coerceAtMost(max)) readTile(pm, z, x, y, out)
                }
            }
        }
        return Scan(out, covered)
    }

    /** 장소에 붙은 이름. 기기 언어 이름이 있으면 그것을 먼저 쓴다. */
    internal fun nameOf(tags: Map<String, String>, lang: String): String? =
        (tags["name:$lang"] ?: tags["name"] ?: tags["name:latin"] ?: tags["name:en"] ?: tags["name_en"])?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * [raws] 에서 [item] 범례(또는 이름에 [nameQuery] 가 든 곳)를 중심에서 가까운 순으로 고른다.
     * 같은 곳이 두 번 들어 있을 수 있어 가까운 같은 이름은 하나로 합친다.
     */
    fun pick(
        raws: List<RawPoi>, center: LatLong, lang: String, item: LegendItem?, nameQuery: String?,
        labelOf: (LegendItem) -> String, limit: Int = 60,
    ): List<PoiHit> {
        val q = nameQuery?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val hits = ArrayList<PoiHit>()
        for (r in raws) {
            val own = PoiClasses.itemOf(r.tags)?.takeIf { it.searchable }
            val name = nameOf(r.tags, lang)
            val matched: LegendItem? = when {
                item != null -> if (item == own) item else continue
                q != null -> if (name != null && name.lowercase().contains(q)) own else continue
                else -> continue
            }
            val d = Geo.distance(center.latitude, center.longitude, r.lat, r.lon)
            hits += PoiHit(matched, name ?: matched?.let(labelOf) ?: "", r.lat, r.lon, d)
        }
        return pick0(hits, limit)
    }

    /** 가까운 곳부터 넓혀 가며 찾는다(3×3칸 → 7×7칸). 충분히 나오면 거기서 멈춘다. */
    fun nearby(
        files: List<File>, center: LatLong, lang: String, item: LegendItem?, nameQuery: String?,
        enough: Int = 5, labelOf: (LegendItem) -> String,
    ): Result {
        var last = Result(emptyList(), 0, false)
        for (rings in intArrayOf(1, 3)) {
            val s = scan(files, center, rings)
            if (!s.covered) return last
            val hits = pick(s.pois, center, lang, item, nameQuery, labelOf)
            last = Result(hits, rings, true)
            if (hits.size >= enough) break
        }
        return last
    }

    /** 한 번에 읽는 타일 변 길이(칸). 이만큼씩 끊어 읽으며, 더 가까운 곳이 나올 수 없으면 거기서 멈춘다. */
    private const val BLOCK = 8

    /** [center] 에서 타일 구역 [b](x0, y0, x1, y1)의 가장 가까운 자리까지 거리(미터)의 하한. 안에 있으면 0. */
    internal fun blockDistance(center: LatLong, b: IntArray, z: Int): Double {
        val lat = center.latitude.coerceIn(TileMath.lat(b[3], 1.0, z), TileMath.lat(b[1], 0.0, z))
        val lon = center.longitude.coerceIn(TileMath.lon(b[0], 0.0, z), TileMath.lon(b[2], 1.0, z))
        // 경선 위의 가장 가까운 자리는 같은 위도보다 조금 더 가까울 수 있어 여유를 둔다.
        return Geo.distance(center.latitude, center.longitude, lat, lon) * 0.95
    }

    /**
     * 설치된 지도 파일 전체에서 찾는다(반경 제한 없음). 중심에 가까운 구역부터 [BLOCK]×[BLOCK] 칸씩 읽어
     * 결과를 모으고, 중심에서 가까운 순으로 [limit] 곳을 남긴다. [limit] 곳이 찼고 남은 구역이 모두 그보다
     * 멀면 더 읽지 않는다(드문 이름처럼 결과가 적을 때만 끝까지 읽는다). [alive] 가 false 가 되면 멈춘다.
     * [Result.covered] 는 지도 파일이 하나라도 있었는지, [Result.rings] 는 -1(전체)이다.
     */
    fun wholeMap(
        files: List<File>, center: LatLong, lang: String, item: LegendItem?, nameQuery: String?,
        labelOf: (LegendItem) -> String, limit: Int = 60, alive: () -> Boolean = { true },
        maxMeters: Double = Double.POSITIVE_INFINITY,
    ): Result {
        var any = false
        var all = emptyList<PoiHit>()
        for (f in files) {
            if (!alive()) break
            val pm = PmTiles.open(f) ?: continue
            pm.use {
                any = true
                val h = pm.header
                val z = zoomOf(pm)
                val x0 = TileMath.x(h.minLon, z); val x1 = TileMath.x(h.maxLon, z)
                val y0 = TileMath.y(h.maxLat, z); val y1 = TileMath.y(h.minLat, z)
                val blocks = ArrayList<IntArray>()
                var by = y0
                while (by <= y1) {
                    var bx = x0
                    while (bx <= x1) { blocks += intArrayOf(bx, by, minOf(bx + BLOCK - 1, x1), minOf(by + BLOCK - 1, y1)); bx += BLOCK }
                    by += BLOCK
                }
                // 중심에 가까운 구역부터 읽는다.
                val near = blocks.map { it to blockDistance(center, it, z) }.sortedBy { it.second }
                for ((b, d) in near) {
                    if (!alive()) break
                    if (all.size >= limit && d > all.last().meters) break
                    // 이미 더 가까운 곳으로 채울 수 있는 거리 밖은 읽지 않는다. 드문 기호는 이게 없으면 지도 전체를 읽는다.
                    if (d > maxMeters) break
                    val raws = ArrayList<RawPoi>()
                    for (y in b[1]..b[3]) for (x in b[0]..b[2]) readTile(pm, z, x, y, raws)
                    val part = pick(raws, center, lang, item, nameQuery, labelOf, limit)
                    if (part.isNotEmpty()) all = pick0(all + part, limit)
                }
            }
        }
        return Result(all, -1, any)
    }

    /** [hits] 를 가까운 순으로 정렬하고 같은 곳을 합쳐 [limit] 곳만 남긴다. */
    private fun pick0(hits: List<PoiHit>, limit: Int): List<PoiHit> {
        val kept = ArrayList<PoiHit>()
        for (h in hits.sortedBy { it.meters }) {
            if (kept.size >= limit) break
            if (kept.none { it.name == h.name && Math.abs(it.meters - h.meters) < 60 && Geo.distance(it.lat, it.lon, h.lat, h.lon) < 60 }) kept += h
        }
        return kept
    }

    /** [rings] 는 마지막으로 훑은 범위, [covered] 가 false 면 설치된 지도가 이 자리를 덮지 않는다. */
    class Result(val hits: List<PoiHit>, val rings: Int, val covered: Boolean)

    /** 훑은 범위의 대략적인 반지름(미터). 14레벨 한 칸 ≈ 위도에 따른 가로 길이. */
    fun radiusMeters(rings: Int, lat: Double): Double =
        (rings + 0.5) * 40_075_000.0 * Math.cos(Math.toRadians(lat)) / (1 shl ZOOM)
}
