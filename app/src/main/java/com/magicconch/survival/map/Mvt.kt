package com.magicconch.survival.map

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sinh
import kotlin.math.tan

/** 웹 메르카토르 타일 좌표 계산. */
internal object TileMath {
    fun x(lon: Double, z: Int): Int = floor((lon + 180.0) / 360.0 * (1 shl z)).toInt().coerceIn(0, (1 shl z) - 1)

    fun y(lat: Double, z: Int): Int {
        val r = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
        return floor((1.0 - ln(tan(r) + 1.0 / kotlin.math.cos(r)) / PI) / 2.0 * (1 shl z)).toInt().coerceIn(0, (1 shl z) - 1)
    }

    /** 타일 안의 자리([fx], [fy] 는 0..1) → 경도·위도. */
    fun lon(x: Int, fx: Double, z: Int): Double = (x + fx) / (1 shl z) * 360.0 - 180.0
    fun lat(y: Int, fy: Double, z: Int): Double = Math.toDegrees(atan(sinh(PI * (1.0 - 2.0 * (y + fy) / (1 shl z)))))
}

/** 벡터 타일(Mapbox Vector Tile) 안의 점 하나. [fx], [fy] 는 타일 안의 자리(0..1). */
internal class MvtPoint(val tags: Map<String, String>, val fx: Double, val fy: Double)

internal data class MvtVertex(val fx: Double, val fy: Double)
internal class MvtPolygon(val tags: Map<String, String>, val rings: List<List<MvtVertex>>)

/** 필요한 벡터 타일 레이어의 지오메트리와 속성을 읽는다. */
internal object Mvt {
    private const val POLYGON = 3
    private const val MOVE_TO = 1
    private const val LINE_TO = 2
    private const val CLOSE_PATH = 7

    private class Reader(val b: ByteArray, var p: Int, val end: Int) {
        fun more() = p < end
        fun varint(): Long {
            var shift = 0; var v = 0L
            while (true) {
                check(more() && shift < 64)
                val c = b[p++].toInt()
                v = v or ((c and 0x7f).toLong() shl shift)
                if (c and 0x80 == 0) return v
                shift += 7
            }
        }
        fun sub(): Reader {
            val n = varint().toInt()
            val start = p
            advance(n)
            return Reader(b, start, p)
        }
        fun advance(n: Int) {
            check(n in 0..end - p)
            p += n
        }
        fun skip(wire: Int) {
            when (wire) {
                0 -> varint()
                1 -> advance(8)
                2 -> advance(varint().toInt())
                5 -> advance(4)
                else -> throw IllegalStateException("wire type $wire")
            }
        }
    }

    /** 레이어별 점 목록. 선과 면은 첫 점을 사용한다. */
    fun points(tile: ByteArray, layers: Set<String>, nameQuery: String? = null): Map<String, List<MvtPoint>> =
        read(tile, layers, nameQuery) { _, geometry, extent, tags ->
            if (!geometry.more() || (geometry.varint().toInt() and 7) != MOVE_TO) null
            else MvtPoint(tags, zigzag(geometry.varint()).toDouble() / extent,
                zigzag(geometry.varint()).toDouble() / extent)
        }

    /** 타일 경계의 버퍼를 포함한 다각형. 외곽 링마다 내부 링을 묶어 반환한다. */
    fun polygons(tile: ByteArray, layer: String): List<MvtPolygon> =
        read(tile, setOf(layer)) { type, geometry, extent, tags ->
            if (type == POLYGON) footprints(geometry, extent, tags) else null
        }[layer].orEmpty().flatten()

    /** 타일이 깨졌으면 읽은 데까지만 돌려준다. */
    private fun <T> read(
        tile: ByteArray, layers: Set<String>, nameQuery: String? = null,
        decode: (Int, Reader, Int, Map<String, String>) -> T?,
    ): Map<String, List<T>> {
        val out = HashMap<String, List<T>>()
        runCatching {
            val r = Reader(tile, 0, tile.size)
            while (r.more()) {
                val key = r.varint().toInt()
                if (key ushr 3 == 3 && key and 7 == 2) {
                    layer(r.sub(), layers, nameQuery, decode)?.let { (name, features) -> out[name] = features }
                } else {
                    r.skip(key and 7)
                }
            }
        }
        return out
    }

    private fun <T> layer(
        r: Reader, wanted: Set<String>, nameQuery: String?, decode: (Int, Reader, Int, Map<String, String>) -> T?,
    ): Pair<String, List<T>>? {
        var name = ""
        var extent = 4096
        val keys = ArrayList<String>()
        val values = ArrayList<String>()
        val features = ArrayList<Reader>()
        while (r.more()) {
            val key = r.varint().toInt()
            when (key ushr 3) {
                1 -> { val s = r.sub(); name = String(s.b, s.p, s.end - s.p, Charsets.UTF_8); if (name !in wanted) return null }
                2 -> features += r.sub()
                3 -> { val s = r.sub(); keys += String(s.b, s.p, s.end - s.p, Charsets.UTF_8) }
                4 -> values += value(r.sub())
                5 -> extent = r.varint().toInt()
                else -> r.skip(key and 7)
            }
        }
        if (name !in wanted || extent <= 0) return null
        // Features refer to the shared value table. A name absent from that table cannot match any point.
        if (nameQuery != null && values.none { it.lowercase().contains(nameQuery) }) return null
        val decoded = ArrayList<T>(features.size)
        for (f in features) {
            var tags: Reader? = null
            var geom: Reader? = null
            var type = 0
            while (f.more()) {
                val key = f.varint().toInt()
                when (key ushr 3) {
                    2 -> tags = f.sub()
                    3 -> type = f.varint().toInt()
                    4 -> geom = f.sub()
                    else -> f.skip(key and 7)
                }
            }
            val g = geom ?: continue
            val map = HashMap<String, String>()
            tags?.let { t ->
                while (t.more()) {
                    val k = t.varint().toInt(); val v = t.varint().toInt()
                    if (k in keys.indices && v in values.indices) map[keys[k]] = values[v]
                }
            }
            decode(type, g, extent, map)?.let { decoded += it }
        }
        return name to decoded
    }

    private fun footprints(geometry: Reader, extent: Int, tags: Map<String, String>): List<MvtPolygon>? {
        val polygons = ArrayList<MvtPolygon>()
        var current: MutableList<List<MvtVertex>>? = null
        var x = 0L
        var y = 0L
        fun vertex(): MvtVertex {
            x += zigzag(geometry.varint())
            y += zigzag(geometry.varint())
            return MvtVertex(x.toDouble() / extent, y.toDouble() / extent)
        }
        while (geometry.more()) {
            if (geometry.varint().toInt() != ((1 shl 3) or MOVE_TO)) return null
            val first = vertex()
            val line = geometry.varint().toInt()
            val count = line ushr 3
            if ((line and 7) != LINE_TO || count !in 2..(geometry.end - geometry.p) / 2) return null
            val ring = ArrayList<MvtVertex>(count + 1)
            ring += first
            var area = 0.0
            repeat(count) {
                val previous = ring.last()
                val next = vertex()
                area += (previous.fx - first.fx) * (next.fy - first.fy) -
                    (previous.fy - first.fy) * (next.fx - first.fx)
                ring += next
            }
            if (geometry.varint().toInt() != ((1 shl 3) or CLOSE_PATH)) return null
            // ClosePath closes the ring without moving the cursor.
            // Tile Y increases downward, so clockwise outer rings have positive area.
            if (area > 0) {
                val rings = arrayListOf<List<MvtVertex>>(ring)
                polygons += MvtPolygon(tags, rings)
                current = rings
            } else if (area < 0) {
                current?.add(ring)
            }
        }
        return polygons
    }

    private fun zigzag(v: Long): Long = (v ushr 1) xor -(v and 1)

    private fun value(r: Reader): String {
        var out = ""
        while (r.more()) {
            val key = r.varint().toInt()
            when (key ushr 3) {
                1 -> { val s = r.sub(); out = String(s.b, s.p, s.end - s.p, Charsets.UTF_8) }
                2 -> { out = java.lang.Float.intBitsToFloat(le(r, 4).toInt()).toString() }
                3 -> { out = java.lang.Double.longBitsToDouble(le(r, 8)).toString() }
                4, 5 -> out = r.varint().toString()
                6 -> out = zigzag(r.varint()).toString()
                7 -> out = (r.varint() != 0L).toString()
                else -> r.skip(key and 7)
            }
        }
        return out
    }

    private fun le(r: Reader, n: Int): Long {
        var v = 0L
        val start = r.p
        r.advance(n)
        for (i in 0 until n) v = v or ((r.b[start + i].toLong() and 0xff) shl (8 * i))
        return v
    }
}
