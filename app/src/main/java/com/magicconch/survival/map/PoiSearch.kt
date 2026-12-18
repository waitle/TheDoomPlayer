package com.magicconch.survival.map

import com.magicconch.survival.location.Geo
import java.io.File
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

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

/** 검색 조건에 맞은 곳 하나. 거리는 지도 중심에 따라 달라 담지 않는다. [item] 과 [name] 은 [PoiHit] 에 그대로 들어간다. */
internal class PoiMatch(val item: LegendItem?, val name: String?, val lat: Double, val lon: Double)

/**
 * 구역마다 검색 조건에 맞은 곳을 기억해 둔다. 범례·이름 검색 중에는 지도를 옮길 때마다 같은 구역을 다시 찾는데,
 * 그때마다 타일 수십~수천 칸을 풀어 읽지 않게 한다. 지도 파일의 속성은 버리고 맞은 곳만 남겨 한 곳에 100바이트쯤 든다.
 *
 * 검색 한 번([search])은 가까운 구역부터 읽는다. 자리가 모자라면 다른 검색이 남긴 것을 오래 안 쓴 순으로 내보내고,
 * 그래도 모자라면 지금 읽은 먼 구역을 담지 않는다. 가까운 구역을 밀어내면 다음에 같은 순서로 찾을 때 하나도 맞지 않는다.
 */
internal class PoiBlockCache<K : Any>(private val maxBlocks: Int, private val maxMatches: Int) {
    private class Entry(val matches: List<PoiMatch>, var search: Any)

    private val entries = LinkedHashMap<K, Entry>(64, 0.75f, true)
    private var matchCount = 0

    @Synchronized
    fun get(key: K, search: Any): List<PoiMatch>? = entries[key]?.also { it.search = search }?.matches

    @Synchronized
    fun put(key: K, matches: List<PoiMatch>, search: Any) {
        entries.remove(key)?.let { matchCount -= it.matches.size }
        if (maxBlocks <= 0 || matches.size > maxMatches) return
        val oldest = entries.values.iterator()
        while (entries.size >= maxBlocks || matchCount + matches.size > maxMatches) {
            val e = oldest.next()
            if (e.search === search) return
            matchCount -= e.matches.size
            oldest.remove()
        }
        entries[key] = Entry(matches, search)
        matchCount += matches.size
    }

    @Synchronized
    fun clear() { entries.clear(); matchCount = 0 }
}

/**
 * 설치된 오프라인 지도(.pmtiles)에 들어 있는 장소(POI)를 읽어 근처의 범례·이름을 찾는다. 인터넷이 필요 없다.
 * 지도 그림을 그리는 쪽과 따로 파일을 열어 읽으므로, 지도를 움직여도 서로 방해하지 않는다.
 */
object PoiSearch {
    /** 장소가 빠짐없이 들어 있는 배율. 지도 파일의 가장 큰 배율이 이보다 작으면 그 배율로 읽는다. */
    private const val ZOOM = 14

    /** [scan] 의 결과. [covered] 는 설치된 지도 중 이 자리를 덮는 것이 있었는지. */
    class Scan(val pois: List<RawPoi>, val covered: Boolean)

    /** 구역 하나의 검색 결과를 찾는 열쇠. [file] 은 경로·크기·수정 시각이라 지도 파일이 바뀌면 다른 열쇠가 된다. */
    private data class BlockKey(
        val file: String, val z: Int, val x0: Int, val y0: Int, val x1: Int, val y1: Int,
        val lang: String, val item: LegendItem?, val query: String?,
    )

    // 빈 구역도 "여기엔 없다"를 기억해 둘 값어치가 있어 구역 수는 넉넉히 두고(구역마다 150바이트쯤, 다 차도 1MB 아래),
    // 메모리는 맞은 곳의 수로 묶는다(한 곳에 100바이트쯤, 다 차면 3MB 안팎).
    private const val CACHE_BLOCKS = 4096
    private const val CACHE_MATCHES = 30_000
    private val cache = PoiBlockCache<BlockKey>(CACHE_BLOCKS, CACHE_MATCHES)

    private fun fileKey(f: File) = "${f.absolutePath}|${f.length()}|${f.lastModified()}"

    /** 기억해 둔 검색 결과를 비운다. 다음 검색은 지도 파일에서 다시 읽는다. */
    fun trimCache() = cache.clear()

    /**
     * 타일 한 칸에 든 장소를 [out] 에 더한다. 옆 칸과 겹치게 들어 있는 가장자리 밖의 점은 뺀다.
     * 읽다가 오류가 났으면 false. 그 자리에 타일이 없는 것은 오류가 아니다.
     */
    private fun readTile(pm: PmTiles, z: Int, x: Int, y: Int, out: MutableList<RawPoi>, nameQuery: String? = null): Boolean {
        val read = runCatching { pm.tile(z, x, y) }
        val bytes = read.getOrNull() ?: return read.isSuccess
        for ((layer, points) in Mvt.points(bytes, PoiClasses.LAYERS, nameQuery)) {
            for (p in points) {
                if (p.fx < 0.0 || p.fx >= 1.0 || p.fy < 0.0 || p.fy >= 1.0) continue
                val tags = if (layer == PoiClasses.POI) p.tags else p.tags + (PoiClasses.LAYER_KEY to layer)
                out += RawPoi(tags, TileMath.lat(y, p.fy, z), TileMath.lon(x, p.fx, z))
            }
        }
        return true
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
    ): List<PoiHit> = hitsOf(matches(raws, lang, item, queryOf(nameQuery)), center, labelOf, limit)

    /** 이름 검색어. 앞뒤 공백을 빼고 소문자로 맞춘다. 비어 있으면 null. */
    private fun queryOf(nameQuery: String?): String? = nameQuery?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

    /** [raws] 가운데 [item] 범례인 곳, [item] 이 없으면 이름에 [q] 가 든 곳. 순서는 [raws] 그대로다. */
    private fun matches(raws: List<RawPoi>, lang: String, item: LegendItem?, q: String?): List<PoiMatch> {
        val found = ArrayList<PoiMatch>()
        for (r in raws) {
            val own = PoiClasses.itemOf(r.tags)?.takeIf { it.searchable }
            val name = nameOf(r.tags, lang)
            val matched: LegendItem? = when {
                item != null -> if (item == own) item else continue
                q != null -> if (name != null && name.lowercase().contains(q)) own else continue
                else -> continue
            }
            found += PoiMatch(matched, name, r.lat, r.lon)
        }
        return if (found.isEmpty()) emptyList() else found
    }

    /** 맞은 곳들에 [center] 에서의 거리를 매겨 가까운 순으로 [limit] 곳을 고른다. */
    private fun hitsOf(found: List<PoiMatch>, center: LatLong, labelOf: (LegendItem) -> String, limit: Int): List<PoiHit> {
        if (found.isEmpty()) return emptyList()
        val hits = ArrayList<PoiHit>(found.size)
        for (m in found) {
            val d = Geo.distance(center.latitude, center.longitude, m.lat, m.lon)
            hits += PoiHit(m.item, m.name ?: m.item?.let(labelOf) ?: "", m.lat, m.lon, d)
        }
        return pick0(hits, limit)
    }

    /** 구역 [b] 에서 조건에 맞은 곳. 전에 찾아 둔 구역이면 지도 파일을 다시 읽지 않는다. */
    private fun blockMatches(
        source: SearchMap, b: IntArray, lang: String, item: LegendItem?, q: String?, search: Any, alive: () -> Boolean,
    ): List<PoiMatch> {
        // 범례로 찾을 때는 이름 검색어를 보지 않으므로 열쇠에도 넣지 않는다.
        val nameQuery = if (item == null) q else null
        val key = BlockKey(source.file, source.zoom, b[0], b[1], b[2], b[3], lang, item, nameQuery)
        cache.get(key, search)?.let { return it }
        val raws = ArrayList<RawPoi>()
        var complete = true
        for (y in b[1]..b[3]) for (x in b[0]..b[2]) {
            if (!alive()) return emptyList()
            if (!readTile(source.pm, source.zoom, x, y, raws, nameQuery)) complete = false
        }
        val found = matches(raws, lang, item, nameQuery)
        // 읽다가 오류가 난 구역은 담아 두지 않는다. 다음에 다시 읽으면 나올 수 있다.
        if (complete) cache.put(key, found, search)
        return found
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
    private const val BLOCK = 4
    private const val PROGRESS_INTERVAL_NANOS = 120_000_000L

    private class SearchMap(val pm: PmTiles, val file: String, val zoom: Int)
    private class Region(val source: SearchMap, val bounds: IntArray, val meters: Double)

    /** [center] 에서 타일 구역 [b](x0, y0, x1, y1)의 가장 가까운 자리까지 거리(미터)의 하한. 안에 있으면 0. */
    internal fun blockDistance(center: LatLong, b: IntArray, z: Int): Double {
        val south = TileMath.lat(b[3], 1.0, z)
        val north = TileMath.lat(b[1], 0.0, z)
        val west = TileMath.lon(b[0], 0.0, z)
        val east = TileMath.lon(b[2], 1.0, z)
        val centerLon = if (center.longitude in -180.0..180.0) center.longitude
            else ((center.longitude % 360.0 + 540.0) % 360.0) - 180.0
        if (centerLon in west..east) {
            return Geo.distance(center.latitude, centerLon, center.latitude.coerceIn(south, north), centerLon)
        }
        fun longitudeGap(lon: Double): Double = abs(lon - centerLon).let { minOf(it, 360.0 - it) }
        val lon = if (longitudeGap(west) <= longitudeGap(east)) west else east
        val latitude = Math.toRadians(center.latitude)
        // 같은 경선에서 가장 가까운 위도는 구역 안에 있거나 남·북쪽 경계 중 하나다.
        val closestLat = Math.toDegrees(atan2(sin(latitude), cos(latitude) * cos(Math.toRadians(longitudeGap(lon)))))
        fun distanceAt(lat: Double): Double = Geo.distance(center.latitude, centerLon, lat, lon)
        val distance = if (closestLat in south..north) distanceAt(closestLat) else minOf(distanceAt(south), distanceAt(north))
        if (distance.isNaN()) return 0.0
        return (distance - 0.001).coerceAtLeast(0.0)
    }

    /** 읽는 동안 가까운 검색 결과를 보여 주고 마지막에 설치된 지도 전체의 결과를 보낸다. */
    fun updates(
        files: List<File>, center: LatLong, lang: String, item: LegendItem?, nameQuery: String?,
        labelOf: (LegendItem) -> String, limit: Int = 60, maxMeters: Double = Double.POSITIVE_INFINITY,
        exactNameWithinMeters: Double = 0.0,
    ): Flow<Result> = channelFlow {
        val result = withContext(Dispatchers.IO) {
            wholeMap(files, center, lang, item, nameQuery, labelOf, limit, { isActive }, maxMeters, exactNameWithinMeters) {
                trySend(it)
            }
        }
        send(result)
    }.conflate()

    /**
     * 설치된 지도 파일 전체에서 찾는다(반경 제한 없음). 중심에 가까운 구역부터 [BLOCK]×[BLOCK] 칸씩 읽어
     * 결과를 모으고, 중심에서 가까운 순으로 [limit] 곳을 남긴다. [limit] 곳이 찼고 남은 구역이 모두 그보다
     * 멀면 더 읽지 않는다(드문 이름처럼 결과가 적을 때만 끝까지 읽는다). [alive] 가 false 가 되면 멈춘다.
     * [exactNameWithinMeters] 안에 이름이 일치하는 곳이 있으면 그중 가장 가까운 곳을 맨 앞에 둔다.
     * [Result.covered] 는 지도 파일이 하나라도 있었는지, [Result.rings] 는 -1(전체)이다.
     */
    fun wholeMap(
        files: List<File>, center: LatLong, lang: String, item: LegendItem?, nameQuery: String?,
        labelOf: (LegendItem) -> String, limit: Int = 60, alive: () -> Boolean = { true },
        maxMeters: Double = Double.POSITIVE_INFINITY,
        exactNameWithinMeters: Double = 0.0,
        onPartial: (Result) -> Unit = {},
    ): Result {
        var all = emptyList<PoiHit>()
        val q = queryOf(nameQuery)
        val exactRadius = if (q != null && item == null) minOf(exactNameWithinMeters, maxMeters) else 0.0
        var exact: PoiHit? = null
        fun searchBoundary(): Double = if (all.size < limit) maxMeters else maxOf(all.last().meters, exact?.meters ?: exactRadius)
        fun rankedHits(): List<PoiHit> {
            val first = exact ?: return all
            return listOf(first) + all.asSequence().filterNot { samePlace(first, it) }.take(limit - 1)
        }
        // 이번 검색이 쓴 구역을 알아보는 표. 기억해 둔 것 가운데 이번에 쓴(가까운) 구역은 내보내지 않게 한다.
        val search = Any()
        val opened = ArrayList<PmTiles>()
        val pending = PriorityQueue(compareBy<Region> { it.meters })
        fun queue(source: SearchMap, x0: Int, y0: Int, x1: Int, y1: Int) {
            if (x0 > x1 || y0 > y1) return
            val bounds = intArrayOf(x0, y0, x1, y1)
            val meters = blockDistance(center, bounds, source.zoom)
            if (meters <= searchBoundary()) {
                pending.add(Region(source, bounds, meters))
            }
        }
        var nextPublishAt = System.nanoTime()
        try {
            for (f in files) {
                if (!alive()) break
                val pm = PmTiles.open(f) ?: continue
                opened += pm
                val h = pm.header
                val z = zoomOf(pm)
                if (limit > 0 && (item != null || q != null)) {
                    queue(SearchMap(pm, fileKey(f), z), TileMath.x(h.minLon, z), TileMath.y(h.maxLat, z), TileMath.x(h.maxLon, z), TileMath.y(h.minLat, z))
                }
            }
            // Split the closest regions first across all installed maps, keeping final block boundaries fixed for the cache.
            while (pending.isNotEmpty() && alive()) {
                val region = pending.remove()
                if (region.meters > searchBoundary()) break
                val source = region.source
                val (x0, y0, x1, y1) = region.bounds
                val blocksX = (x1 - x0) / BLOCK + 1
                val blocksY = (y1 - y0) / BLOCK + 1
                if (blocksX >= blocksY && blocksX > 1) {
                    val x = x0 + blocksX / 2 * BLOCK
                    queue(source, x0, y0, x - 1, y1)
                    queue(source, x, y0, x1, y1)
                    continue
                }
                if (blocksY > 1) {
                    val y = y0 + blocksY / 2 * BLOCK
                    queue(source, x0, y0, x1, y - 1)
                    queue(source, x0, y, x1, y1)
                    continue
                }
                val matched = blockMatches(source, region.bounds, lang, item, q, search, alive)
                if (exactRadius > 0 && region.meters <= (exact?.meters ?: exactRadius)) {
                    val candidate = hitsOf(matched.filter { it.name.equals(q, ignoreCase = true) }, center, labelOf, 1).firstOrNull()
                    if (candidate != null && candidate.meters <= (exact?.meters ?: exactRadius)) exact = candidate
                }
                val part = hitsOf(matched, center, labelOf, limit)
                if (part.isEmpty() || !alive()) continue
                all = pick0(all + part.takeWhile { it.meters <= maxMeters }, limit)
                val now = System.nanoTime()
                if (all.isNotEmpty() && now - nextPublishAt >= 0L) {
                    onPartial(Result(rankedHits(), -1, true, complete = false))
                    nextPublishAt = now + PROGRESS_INTERVAL_NANOS
                }
            }
            return Result(rankedHits(), -1, opened.isNotEmpty())
        } finally {
            opened.forEach { it.close() }
        }
    }

    /** [hits] 를 가까운 순으로 정렬하고 같은 곳을 합쳐 [limit] 곳만 남긴다. */
    private fun pick0(hits: List<PoiHit>, limit: Int): List<PoiHit> {
        val kept = ArrayList<PoiHit>()
        for (h in hits.sortedBy { it.meters }) {
            if (kept.size >= limit) break
            if (kept.none { samePlace(it, h) }) kept += h
        }
        return kept
    }

    private fun samePlace(a: PoiHit, b: PoiHit) =
        a.name == b.name && abs(a.meters - b.meters) < 60 && Geo.distance(a.lat, a.lon, b.lat, b.lon) < 60

    /** [rings] 는 마지막으로 훑은 범위, [covered] 가 false 면 설치된 지도가 이 자리를 덮지 않는다. */
    class Result(val hits: List<PoiHit>, val rings: Int, val covered: Boolean, val complete: Boolean = true)

    /** 훑은 범위의 대략적인 반지름(미터). 14레벨 한 칸 ≈ 위도에 따른 가로 길이. */
    fun radiusMeters(rings: Int, lat: Double): Double =
        (rings + 0.5) * 40_075_000.0 * Math.cos(Math.toRadians(lat)) / (1 shl ZOOM)
}
