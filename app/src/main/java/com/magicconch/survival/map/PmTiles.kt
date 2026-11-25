package com.magicconch.survival.map

import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream

/** 위도·경도 한 점. */
data class LatLong(val latitude: Double, val longitude: Double)

/**
 * 오프라인 지도 파일(PMTiles v3) 읽기. 지도 그림은 MapLibre 가 직접 읽고,
 * 여기서는 파일 검사·범위·장소 검색에 필요한 머리말과 타일 찾기만 한다.
 */
class PmTiles private constructor(private val raf: RandomAccessFile, val header: Header) : Closeable {

    class Header(
        val rootOffset: Long, val rootLength: Long, val leafOffset: Long, val tileOffset: Long,
        val internalCompression: Int, val tileCompression: Int, val tileType: Int,
        val minZoom: Int, val maxZoom: Int,
        val minLon: Double, val minLat: Double, val maxLon: Double, val maxLat: Double,
    ) {
        val center get() = LatLong((minLat + maxLat) / 2, (minLon + maxLon) / 2)
        fun contains(lat: Double, lon: Double) = lat in minLat..maxLat && lon in minLon..maxLon
    }

    private class Dir(val ids: LongArray, val runs: IntArray, val lengths: IntArray, val offsets: LongArray)

    private val root: Dir by lazy { readDir(header.rootOffset, header.rootLength.toInt()) }
    // 잎 디렉터리는 가까운 타일끼리 같은 것을 쓰므로 마지막 몇 개만 들고 있는다.
    private val leaves = object : LinkedHashMap<Long, Dir>(8, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<Long, Dir>?) = size > 8
    }

    private fun read(offset: Long, length: Int): ByteArray {
        val b = ByteArray(length)
        synchronized(raf) { raf.seek(offset); raf.readFully(b) }
        return b
    }

    private fun inflate(b: ByteArray, compression: Int): ByteArray = when (compression) {
        COMPRESSION_NONE, COMPRESSION_UNKNOWN -> b
        COMPRESSION_GZIP -> GZIPInputStream(ByteArrayInputStream(b)).use { it.readBytes() }
        else -> throw IllegalStateException("unsupported compression $compression")
    }

    private fun readDir(offset: Long, length: Int): Dir {
        val buf = Varints(inflate(read(offset, length), header.internalCompression))
        val n = buf.next().toInt()
        val ids = LongArray(n); val runs = IntArray(n); val lengths = IntArray(n); val offsets = LongArray(n)
        var id = 0L
        for (i in 0 until n) { id += buf.next(); ids[i] = id }
        for (i in 0 until n) runs[i] = buf.next().toInt()
        for (i in 0 until n) lengths[i] = buf.next().toInt()
        for (i in 0 until n) {
            val v = buf.next()
            offsets[i] = if (v == 0L && i > 0) offsets[i - 1] + lengths[i - 1] else v - 1
        }
        return Dir(ids, runs, lengths, offsets)
    }

    /** 압축을 푼 타일 바이트. 그 자리에 타일이 없으면 null. */
    fun tile(z: Int, x: Int, y: Int): ByteArray? {
        if (z < header.minZoom || z > header.maxZoom) return null
        val id = tileId(z, x, y)
        var dir = root
        repeat(4) {
            var lo = 0; var hi = dir.ids.size - 1; var found = -1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (dir.ids[mid] <= id) { found = mid; lo = mid + 1 } else hi = mid - 1
            }
            if (found < 0) return null
            val run = dir.runs[found]
            if (run > 0) {
                if (id >= dir.ids[found] + run) return null
                return inflate(read(header.tileOffset + dir.offsets[found], dir.lengths[found]), header.tileCompression)
            }
            val off = header.leafOffset + dir.offsets[found]
            val len = dir.lengths[found]
            dir = synchronized(leaves) { leaves[off] } ?: readDir(off, len).also { synchronized(leaves) { leaves[off] = it } }
        }
        return null
    }

    override fun close() { runCatching { raf.close() } }

    private class Varints(private val b: ByteArray) {
        private var p = 0
        fun next(): Long {
            var shift = 0; var v = 0L
            while (true) {
                val c = b[p++].toInt()
                v = v or ((c and 0x7f).toLong() shl shift)
                if (c and 0x80 == 0) return v
                shift += 7
            }
        }
    }

    companion object {
        const val COMPRESSION_UNKNOWN = 0
        const val COMPRESSION_NONE = 1
        const val COMPRESSION_GZIP = 2
        const val TYPE_MVT = 1
        private const val HEADER_BYTES = 127
        private val MAGIC = "PMTiles".toByteArray(Charsets.US_ASCII)

        /** 머리말만 읽는다. PMTiles v3 가 아니면 null. */
        fun header(f: File): Header? = runCatching { RandomAccessFile(f, "r").use { parse(it) } }.getOrNull()

        /** 벡터 타일이 든 지도 파일인지. */
        fun isVectorMap(f: File): Boolean = header(f)?.tileType == TYPE_MVT

        fun open(f: File): PmTiles? = runCatching {
            val raf = RandomAccessFile(f, "r")
            val h = parse(raf)
            if (h == null) { raf.close(); null } else PmTiles(raf, h)
        }.getOrNull()

        private fun parse(raf: RandomAccessFile): Header? {
            if (raf.length() < HEADER_BYTES) return null
            val b = ByteArray(HEADER_BYTES)
            raf.seek(0); raf.readFully(b)
            if (!b.copyOfRange(0, 7).contentEquals(MAGIC) || b[7].toInt() != 3) return null
            val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            return Header(
                rootOffset = bb.getLong(8), rootLength = bb.getLong(16), leafOffset = bb.getLong(40), tileOffset = bb.getLong(56),
                internalCompression = b[97].toInt(), tileCompression = b[98].toInt(), tileType = b[99].toInt(),
                minZoom = b[100].toInt(), maxZoom = b[101].toInt(),
                minLon = bb.getInt(102) / 1e7, minLat = bb.getInt(106) / 1e7, maxLon = bb.getInt(110) / 1e7, maxLat = bb.getInt(114) / 1e7,
            )
        }

        /** 타일 좌표 → PMTiles 타일 번호(배율마다 힐베르트 곡선 순서). */
        fun tileId(z: Int, x: Int, y: Int): Long {
            var acc = 0L
            for (i in 0 until z) acc += 1L shl (2 * i)
            val n = 1 shl z
            var rx: Int; var ry: Int; var d = 0L
            var tx = x; var ty = y
            var s = n / 2
            while (s > 0) {
                rx = if (tx and s > 0) 1 else 0
                ry = if (ty and s > 0) 1 else 0
                d += s.toLong() * s * ((3 * rx) xor ry)
                if (ry == 0) {
                    if (rx == 1) { tx = s - 1 - tx; ty = s - 1 - ty }
                    val t = tx; tx = ty; ty = t
                }
                s /= 2
            }
            return acc + d
        }
    }
}
