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

/** 벡터 타일에서 필요한 레이어의 점과 속성만 읽는다. 선·면은 첫 점을 그 자리로 본다. */
internal object Mvt {
    private class Reader(val b: ByteArray, var p: Int, val end: Int) {
        fun more() = p < end
        fun varint(): Long {
            var shift = 0; var v = 0L
            while (true) {
                val c = b[p++].toInt()
                v = v or ((c and 0x7f).toLong() shl shift)
                if (c and 0x80 == 0) return v
                shift += 7
            }
        }
        fun sub(): Reader { val n = varint().toInt(); val r = Reader(b, p, p + n); p += n; return r }
        fun skip(wire: Int) {
            when (wire) {
                0 -> varint()
                1 -> p += 8
                2 -> p += varint().toInt()
                5 -> p += 4
                else -> throw IllegalStateException("wire type $wire")
            }
        }
    }

    /** [layers] 에 든 이름의 레이어마다 점 목록. 타일이 깨졌으면 읽은 데까지만 돌려준다. */
    fun points(tile: ByteArray, layers: Set<String>): Map<String, List<MvtPoint>> {
        val out = HashMap<String, List<MvtPoint>>()
        runCatching {
            val r = Reader(tile, 0, tile.size)
            while (r.more()) {
                val key = r.varint().toInt()
                if (key ushr 3 == 3 && key and 7 == 2) layer(r.sub(), layers)?.let { out[it.first] = it.second } else r.skip(key and 7)
            }
        }
        return out
    }

    private fun layer(r: Reader, wanted: Set<String>): Pair<String, List<MvtPoint>>? {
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
        if (name !in wanted) return null
        val pts = ArrayList<MvtPoint>(features.size)
        for (f in features) {
            var tags: Reader? = null
            var geom: Reader? = null
            while (f.more()) {
                val key = f.varint().toInt()
                when (key ushr 3) {
                    2 -> tags = f.sub()
                    4 -> geom = f.sub()
                    else -> f.skip(key and 7)
                }
            }
            val g = geom ?: continue
            // 첫 명령은 MoveTo(1) 이고 뒤에 지그재그로 적힌 x, y 가 온다.
            if (!g.more() || (g.varint().toInt() and 7) != 1) continue
            val x = zigzag(g.varint()); val y = zigzag(g.varint())
            val map = HashMap<String, String>()
            tags?.let { t ->
                while (t.more()) {
                    val k = t.varint().toInt(); val v = t.varint().toInt()
                    if (k < keys.size && v < values.size) map[keys[k]] = values[v]
                }
            }
            pts += MvtPoint(map, x.toDouble() / extent, y.toDouble() / extent)
        }
        return name to pts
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
        for (i in 0 until n) v = v or ((r.b[r.p + i].toLong() and 0xff) shl (8 * i))
        r.p += n
        return v
    }
}
