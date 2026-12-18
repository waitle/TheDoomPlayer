package com.magicconch.survival.transfer

import btools.util.Crc32
import com.magicconch.survival.map.RouteSegments
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.zip.CRC32

internal object RoutingSegment {
    private val namePattern = Regex("""([EW])(\d{1,3})_([NS])(\d{1,2})\.rd5""")

    fun validName(name: String): Boolean {
        val (ew, longitude, ns, latitude) = namePattern.matchEntire(name)?.destructured ?: return false
        val lon = longitude.toInt() * if (ew == "W") -1 else 1
        val lat = latitude.toInt() * if (ns == "S") -1 else 1
        return lon in -180..175 && lat in -90..85 && name == "${RouteSegments.tileName(lat + 0.5, lon + 0.5)}.rd5"
    }

    fun validSize(bytes: Long) = bytes in 312L..1_073_741_824L

    /** Check the file and cell indexes and every checksummed payload before BRouter decodes data. */
    fun validFile(file: File, lookupVersion: Int): Boolean = runCatching {
        RandomAccessFile(file, "r").use { input ->
            if (!validSize(input.length())) return false
            val indexBytes = ByteArray(200).also(input::readFully)
            val index = ByteBuffer.wrap(indexBytes)
            val offsets = LongArray(25) {
                val encoded = index.long
                if (it == 0 && (encoded ushr 48).toInt() != lookupVersion) return false
                encoded and 0xFFFFFFFFFFFFL
            }
            if (offsets[0] < 200L || offsets[24] > input.length() - 112L) return false
            input.seek(offsets[24] + 8)
            val indexCrc = Crc32.crc(indexBytes, 0, indexBytes.size)
            val marker = input.readInt()
            val cellCount = when (marker) {
                indexCrc -> 80 * 80
                indexCrc xor 2 -> 32 * 32
                else -> return false
            }
            val areaChecksums = IntArray(25) { input.readInt() }
            val cellIndex = ByteArray(cellCount * 4)
            val buffer = ByteArray(128 * 1024)
            val crc = CRC32()
            for (area in offsets.indices) {
                val start = if (area == 0) 200L else offsets[area - 1]
                val end = offsets[area]
                if (end == start) continue
                if (end - start < cellIndex.size) return false
                input.seek(start)
                input.readFully(cellIndex)
                if (Crc32.crc(cellIndex, 0, cellIndex.size) != areaChecksums[area]) return false
                val ends = ByteBuffer.wrap(cellIndex)
                var offset = cellIndex.size
                repeat(cellCount) {
                    val next = ends.int
                    if (next < offset || next.toLong() > end - start) return false
                    if (next != offset) {
                        if (next - offset < 5) return false
                        crc.reset()
                        var left = next - offset - 4
                        while (left > 0) {
                            val count = minOf(left, buffer.size)
                            input.readFully(buffer, 0, count)
                            crc.update(buffer, 0, count)
                            left -= count
                        }
                        if ((crc.value.toInt().inv() xor 2) != input.readInt()) return false
                    }
                    offset = next
                }
                if (start + offset != end) return false
            }
            true
        }
    }.getOrDefault(false)
}
