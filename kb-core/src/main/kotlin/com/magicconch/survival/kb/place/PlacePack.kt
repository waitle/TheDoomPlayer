package com.magicconch.survival.kb.place

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 위치 팩(.placepack). 대피소·AED·급수 시설처럼 "가장 가까운 곳"을 찾을 좌표 목록을 담은 SQLite 한 파일이다.
 * PC(packtool)에서 공공 데이터 CSV 로 만들고 기기에서는 읽기만 한다.
 */
object PlaceFormat {
    const val VERSION = 1
    const val EXTENSION = "placepack"

    object Meta {
        const val FORMAT = "format"
        const val TITLE = "title"
        const val SOURCE = "source"
        const val DATA_DATE = "data_date"
        const val COUNT = "count"
    }

    const val SHELTER = "shelter"
    const val CIVIL_DEFENSE_SHELTER_NOTE = "민방위 대피시설"
    const val AED = "aed"
    const val WATER = "water"
    const val HOSPITAL = "hospital"
    const val OTHER = "other"
    val KINDS = listOf(SHELTER, AED, WATER, HOSPITAL, OTHER)

    val SCHEMA: List<String> = listOf(
        "CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT NOT NULL)",
        "CREATE TABLE places(id INTEGER PRIMARY KEY, kind TEXT NOT NULL, name TEXT NOT NULL, address TEXT NOT NULL, " +
            "note TEXT NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL)",
        "CREATE INDEX places_lat ON places(lat)",
    )

    fun validCoord(lat: Double, lon: Double): Boolean =
        !lat.isNaN() && !lon.isNaN() && lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)

    /** 두 좌표 사이의 거리(m, 하버사인). */
    fun distance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * 6_371_000.0 * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }
}

class PlaceFormatException(message: String) : RuntimeException(message)

data class PlaceRecord(val kind: String, val name: String, val lat: Double, val lon: Double, val address: String = "", val note: String = "")

/** SQLite 연결에 위치 팩을 쓴다. [append] 면 이미 있는 팩에 이어 넣는다(여러 CSV 를 한 팩으로 묶을 때). */
class PlacePackBuilder(
    private val conn: SQLiteConnection,
    title: String,
    source: String,
    dataDate: String,
    append: Boolean = false,
) : AutoCloseable {
    private val seen = HashSet<String>()
    private var finished = false
    private var added = 0L
    private val ins: SQLiteStatement
    private val putMeta: SQLiteStatement

    init {
        conn.execSQL("PRAGMA journal_mode=MEMORY")
        conn.execSQL("PRAGMA synchronous=OFF")
        if (!append) PlaceFormat.SCHEMA.forEach { conn.execSQL(it) }
        conn.execSQL("BEGIN")
        ins = conn.prepare("INSERT INTO places(kind, name, address, note, lat, lon) VALUES(?,?,?,?,?,?)")
        putMeta = conn.prepare("INSERT OR REPLACE INTO meta(key, value) VALUES(?,?)")
        if (!append) {
            meta(PlaceFormat.Meta.FORMAT, PlaceFormat.VERSION.toString())
            meta(PlaceFormat.Meta.TITLE, title)
            meta(PlaceFormat.Meta.SOURCE, source)
        } else if (source.isNotBlank()) {
            val old = conn.prepare("SELECT value FROM meta WHERE key = '${PlaceFormat.Meta.SOURCE}'").use { if (it.step()) it.getText(0) else "" }
            if (!old.split(" · ").contains(source)) meta(PlaceFormat.Meta.SOURCE, listOf(old, source).filter { it.isNotBlank() }.joinToString(" · "))
        }
        meta(PlaceFormat.Meta.DATA_DATE, dataDate)
    }

    private fun meta(key: String, value: String) {
        putMeta.bindText(1, key)
        putMeta.bindText(2, value)
        putMeta.step()
        putMeta.reset()
    }

    /** 한 곳을 넣는다. 좌표가 틀렸거나 이름이 비었거나 같은 곳이 이미 있으면 건너뛰고 false. */
    fun add(r: PlaceRecord): Boolean {
        check(!finished) { "pack already finished" }
        val name = r.name.trim()
        if (name.isEmpty() || r.kind !in PlaceFormat.KINDS || !PlaceFormat.validCoord(r.lat, r.lon)) return false
        // 약 1m 안의 같은 이름·같은 설명은 같은 곳으로 본다. 설명이 다르면(한 건물의 다른 층에 있는 AED 등) 따로 둔다.
        if (!seen.add("${r.kind}|$name|${r.note.trim()}|${Math.round(r.lat * 1e5)}|${Math.round(r.lon * 1e5)}")) return false
        ins.bindText(1, r.kind)
        ins.bindText(2, name)
        ins.bindText(3, r.address.trim())
        ins.bindText(4, r.note.trim())
        ins.bindDouble(5, r.lat)
        ins.bindDouble(6, r.lon)
        ins.step()
        ins.reset()
        added++
        return true
    }

    /** 팩에 든 전체 개수를 돌려준다. */
    fun finish(): Long {
        check(!finished) { "pack already finished" }
        finished = true
        val total = conn.prepare("SELECT COUNT(*) FROM places").use { it.step(); it.getLong(0) }
        meta(PlaceFormat.Meta.COUNT, total.toString())
        conn.execSQL("COMMIT")
        closeStatements()
        conn.execSQL("VACUUM")
        return total
    }

    private fun closeStatements() = listOf(ins, putMeta).forEach { runCatching { it.close() } }

    override fun close() {
        closeStatements()
        if (!finished) runCatching { conn.execSQL("ROLLBACK") }
    }
}

data class PlacePackInfo(val title: String, val source: String, val dataDate: String, val count: Long, val kinds: Map<String, Long>)

data class Place(val id: Long, val kind: String, val name: String, val address: String, val note: String, val lat: Double, val lon: Double)

data class PlaceHit(val place: Place, val meters: Double)

/** 같은 자리(약 1m 안)에 있는 같은 종류의 곳들. 한 건물에 AED 가 여러 대 있으면 한 자리에 여럿이 든다. */
data class PlaceSpot(val places: List<Place>, val meters: Double) {
    val lat: Double get() = places.first().lat
    val lon: Double get() = places.first().lon
    val kind: String get() = places.first().kind
}

/**
 * 한 자리(약 1m 안의 같은 종류의 곳들)의 좌표와 거기 든 곳들의 id(작은 것부터). 이름·주소는 읽지 않아 넓은 범위를 다룰 때 가볍다.
 * 자세한 내용은 [PlaceStore.spotsOf] 로 읽는다.
 */
class SpotRef(val kind: String, val lat: Double, val lon: Double, val ids: List<Long>)

/** 열린 위치 팩. 연결은 스레드 안전하지 않으므로 모든 접근을 직렬화한다. */
class PlaceStore(private val conn: SQLiteConnection) : AutoCloseable {
    val info: PlacePackInfo
    private val lock = Any()

    /** 모든 곳의 좌표를 위도 순으로 든 색인. 지도에 넓은 범위의 핀을 올릴 때 처음 한 번 읽는다(10만 곳에 약 2MB). */
    private class Coords(val ids: LongArray, val kinds: ByteArray, val lats: DoubleArray, val lons: DoubleArray) {
        /** 위도가 [lat] 이상인 첫 자리. */
        fun lowerBound(lat: Double): Int {
            var lo = 0
            var hi = lats.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (lats[mid] < lat) lo = mid + 1 else hi = mid
            }
            return lo
        }
    }
    private var coords: Coords? = null

    private fun coords(): Coords = coords ?: run {
        val n = conn.prepare("SELECT COUNT(*) FROM places").use { it.step(); it.getLong(0).toInt() }
        val ids = LongArray(n)
        val kinds = ByteArray(n)
        val lats = DoubleArray(n)
        val lons = DoubleArray(n)
        var i = 0
        conn.prepare("SELECT id, kind, lat, lon FROM places ORDER BY lat").use { st ->
            while (i < n && st.step()) {
                ids[i] = st.getLong(0)
                kinds[i] = PlaceFormat.KINDS.indexOf(st.getText(1)).toByte()
                lats[i] = st.getDouble(2)
                lons[i] = st.getDouble(3)
                i++
            }
        }
        // 팩은 읽기 전용이라 줄 수가 달라질 일은 없지만, 덜 읽혔으면 읽은 만큼만 쓴다.
        (if (i == n) Coords(ids, kinds, lats, lons) else Coords(ids.copyOf(i), kinds.copyOf(i), lats.copyOf(i), lons.copyOf(i)))
            .also { coords = it }
    }

    /**
     * ([lat], [lon]) 에서 [km] 안에 있는 [kind] 종류의 자리들. 같은 자리의 곳들은 하나로 묶고, 가장 작은 id 순으로 돌려준다.
     * 디스크를 읽지 않고 메모리의 좌표 색인만 보므로, 지도를 옮길 때마다 불러도 가볍다.
     */
    fun spotRefs(lat: Double, lon: Double, kind: String, km: Double): List<SpotRef> = synchronized(lock) {
        val k = PlaceFormat.KINDS.indexOf(kind)
        if (k < 0 || km <= 0.0 || !PlaceFormat.validCoord(lat, lon)) return emptyList()
        val c = coords()
        val dLat = km / 111.0
        val dLon = km / (111.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.01))
        val max = km * 1000.0
        val groups = HashMap<Long, MutableList<Int>>()
        var i = c.lowerBound(lat - dLat)
        while (i < c.lats.size && c.lats[i] <= lat + dLat) {
            if (c.kinds[i].toInt() == k && c.lons[i] >= lon - dLon && c.lons[i] <= lon + dLon &&
                PlaceFormat.distance(lat, lon, c.lats[i], c.lons[i]) <= max
            ) {
                groups.getOrPut(spotKey(c.lats[i], c.lons[i])) { ArrayList(1) }.add(i)
            }
            i++
        }
        groups.values.map { g ->
            val first = g.minBy { c.ids[it] }
            SpotRef(kind, c.lats[first], c.lons[first], g.map { c.ids[it] }.sorted())
        }.sortedBy { it.ids.first() }
    }

    /** [refs] 자리들의 내용을 읽는다(받은 순서 그대로). 거리는 ([lat], [lon]) 에서 잰다. 팩에 없는 자리는 뺀다. */
    fun spotsOf(refs: List<SpotRef>, lat: Double, lon: Double): List<PlaceSpot> = synchronized(lock) {
        val byId = HashMap<Long, Place>()
        for (chunk in refs.flatMap { it.ids }.chunked(ID_CHUNK)) {
            val sql = "SELECT id, kind, name, address, note, lat, lon FROM places WHERE id IN (" + chunk.joinToString(",") + ")"
            conn.prepare(sql).use { st ->
                while (st.step()) {
                    val p = Place(st.getLong(0), st.getText(1), st.getText(2), st.getText(3), st.getText(4), st.getDouble(5), st.getDouble(6))
                    byId[p.id] = p
                }
            }
        }
        refs.mapNotNull { r ->
            val places = r.ids.mapNotNull { byId[it] }
            if (places.isEmpty()) null else PlaceSpot(places, PlaceFormat.distance(lat, lon, r.lat, r.lon))
        }
    }

    /** 같은 자리로 묶는 열쇠(약 1m 칸). [nearestSpots] 의 묶음과 같은 기준이다. */
    private fun spotKey(lat: Double, lon: Double): Long = (Math.round(lat * 1e5) shl 32) xor (Math.round(lon * 1e5) and 0xFFFFFFFFL)

    init {
        val meta = HashMap<String, String>()
        conn.prepare("SELECT key, value FROM meta").use { st -> while (st.step()) meta[st.getText(0)] = st.getText(1) }
        val format = meta[PlaceFormat.Meta.FORMAT]?.toIntOrNull()
        if (format != PlaceFormat.VERSION) throw PlaceFormatException("unsupported place pack format: $format")
        val kinds = LinkedHashMap<String, Long>()
        conn.prepare("SELECT kind, COUNT(*) FROM places GROUP BY kind").use { st -> while (st.step()) kinds[st.getText(0)] = st.getLong(1) }
        info = PlacePackInfo(
            title = meta[PlaceFormat.Meta.TITLE] ?: "",
            source = meta[PlaceFormat.Meta.SOURCE] ?: "",
            dataDate = meta[PlaceFormat.Meta.DATA_DATE] ?: "",
            count = meta[PlaceFormat.Meta.COUNT]?.toLongOrNull() ?: kinds.values.sum(),
            kinds = PlaceFormat.KINDS.filter { it in kinds }.associateWith { kinds.getValue(it) },
        )
        runCatching { conn.execSQL("PRAGMA query_only=1") }
    }

    /**
     * ([lat], [lon]) 에서 가까운 순으로 [limit] 곳. [kind] 가 null 이면 모든 종류.
     * 좁은 상자부터 넓혀 가며 찾아, 가까운 곳이 많을 때 전체를 훑지 않는다. [maxKm] 밖은 돌려주지 않는다.
     */
    fun nearest(lat: Double, lon: Double, kind: String? = null, limit: Int = 30, maxKm: Double = 300.0): List<PlaceHit> = synchronized(lock) {
        if (!PlaceFormat.validCoord(lat, lon)) return emptyList()
        var hits: List<PlaceHit> = emptyList()
        for (km in RINGS_KM.filter { it < maxKm } + maxKm) {
            hits = box(lat, lon, kind, km).filter { it.meters <= km * 1000.0 }
            // 상자 안에서 찾은 [limit] 번째가 반경 안이면, 상자 밖에 그보다 가까운 곳은 없다.
            if (hits.size >= limit) break
        }
        hits.sortedBy { it.meters }.take(limit)
    }

    /** [nearest] 와 같되 같은 자리의 곳들을 하나로 묶어, 자리 기준으로 가까운 [limit] 곳을 돌려준다. */
    fun nearestSpots(
        lat: Double, lon: Double, kind: String? = null, limit: Int = 30, maxKm: Double = 300.0,
        include: (Place) -> Boolean = { true },
    ): List<PlaceSpot> = synchronized(lock) {
        if (!PlaceFormat.validCoord(lat, lon)) return emptyList()
        var spots: List<PlaceSpot> = emptyList()
        for (km in RINGS_KM.filter { it < maxKm } + maxKm) {
            spots = box(lat, lon, kind, km).filter { it.meters <= km * 1000.0 && include(it.place) }
                .groupBy { Triple(it.place.kind, Math.round(it.place.lat * 1e5), Math.round(it.place.lon * 1e5)) }
                .values.map { g -> PlaceSpot(g.map { it.place }.sortedBy { it.id }, g.minOf { it.meters }) }
            if (spots.size >= limit) break
        }
        spots.sortedBy { it.meters }.take(limit)
    }

    private fun box(lat: Double, lon: Double, kind: String?, km: Double): List<PlaceHit> {
        val dLat = km / 111.0
        val dLon = km / (111.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.01))
        val out = ArrayList<PlaceHit>()
        val sql = "SELECT id, kind, name, address, note, lat, lon FROM places WHERE lat BETWEEN ?1 AND ?2 AND lon BETWEEN ?3 AND ?4" +
            if (kind != null) " AND kind = ?5" else ""
        conn.prepare(sql).use { st ->
            st.bindDouble(1, lat - dLat)
            st.bindDouble(2, lat + dLat)
            st.bindDouble(3, lon - dLon)
            st.bindDouble(4, lon + dLon)
            if (kind != null) st.bindText(5, kind)
            while (st.step()) {
                val p = Place(st.getLong(0), st.getText(1), st.getText(2), st.getText(3), st.getText(4), st.getDouble(5), st.getDouble(6))
                out += PlaceHit(p, PlaceFormat.distance(lat, lon, p.lat, p.lon))
            }
        }
        return out
    }

    override fun close() = synchronized(lock) { conn.close() }

    private companion object {
        val RINGS_KM = listOf(2.0, 10.0, 50.0)
        /** 한 번의 조회에 넣는 id 수. */
        const val ID_CHUNK = 500
    }
}

/** 따옴표·칸 안의 쉼표와 줄바꿈을 지키는 CSV 읽기(RFC 4180). 빈 줄은 건너뛴다. */
object Csv {
    fun parse(text: String, delimiter: Char = ','): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = if (text.startsWith('﻿')) 1 else 0
        fun endCell() { row.add(cell.toString()); cell.setLength(0) }
        fun endRow() {
            endCell()
            if (row.size > 1 || row[0].isNotBlank()) rows.add(row)
            row = ArrayList()
        }
        while (i < text.length) {
            val c = text[i]
            when {
                quoted -> when {
                    c == '"' && text.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                    c == '"' -> quoted = false
                    else -> cell.append(c)
                }
                c == '"' && cell.isEmpty() -> quoted = true
                c == delimiter -> endCell()
                c == '\r' -> if (text.getOrNull(i + 1) != '\n') endRow()
                c == '\n' -> endRow()
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) endRow()
        return rows
    }
}
