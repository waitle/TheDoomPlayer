package com.magicconch.survival.journey

import com.magicconch.survival.map.LatLong
import com.magicconch.survival.map.Mvt
import com.magicconch.survival.map.MvtPolygon
import com.magicconch.survival.map.PmTiles
import com.magicconch.survival.map.TerrainAnalysis
import com.magicconch.survival.map.TileMath
import java.io.File
import kotlin.math.PI
import kotlin.math.abs

/** Nearby low-relief grassland to inspect, never evidence of legal access, safe ground or lodging. */
internal fun flatGroundHints(
    line: List<Pair<Int, LatLong>>,
    files: List<File>,
    height: (Double, Double) -> Float?,
    checkActive: () -> Unit,
): List<Stop> {
    val hints = mutableListOf<Stop>()
    val offsets = listOf(0.0, PI / 2, PI, 3 * PI / 2)
    for (file in files) {
        checkActive()
        val map = PmTiles.open(file) ?: continue
        map.use {
            if (map.header.tileType != PmTiles.TYPE_MVT || map.header.maxZoom < 13) return@use
            val z = minOf(map.header.maxZoom, 14)
            var currentTile: Pair<Int, Int>? = null
            var grass = emptyList<MvtPolygon>()
            var exclude = emptyList<MvtPolygon>()
            var next = 500
            for ((m, point) in line) {
                if (hints.size >= 60) break
                if (m < next || m > line.last().first - 500) continue
                next = m + 500
                checkActive()
                if (!map.header.contains(point.latitude, point.longitude) || hints.any { abs(it.meters - m) < 2_000 }) continue
                val base = TerrainAnalysis.Point(point.latitude, point.longitude)
                for (angle in offsets) {
                    val test = TerrainAnalysis.move(base, angle, 75.0)
                    if (!lowRelief(test, height)) continue
                    val x = TileMath.x(test.lon, z)
                    val y = TileMath.y(test.lat, z)
                    if (currentTile != x to y) {
                        currentTile = x to y
                        val tile = runCatching { map.tile(z, x, y) }.getOrNull()
                        grass = tile?.let { bytes ->
                            Mvt.polygons(bytes, "landcover").filter { poly ->
                                poly.tags["class"] in setOf("grass", "grassland", "meadow") &&
                                    poly.tags["access"] !in setOf("no", "private")
                            }
                        }.orEmpty()
                        exclude = if (tile == null || grass.isEmpty()) emptyList() else {
                            val urban = Mvt.polygons(tile, "landuse").filter {
                                it.tags["class"] !in setOf("grass", "grassland", "meadow")
                            }
                            urban + Mvt.polygons(tile, "water") + Mvt.polygons(tile, "building")
                        }
                    }
                    if (grass.isEmpty()) continue
                    val fx = (test.lon - TileMath.lon(x, 0.0, z)) / (TileMath.lon(x, 1.0, z) - TileMath.lon(x, 0.0, z))
                    val fy = (test.lat - TileMath.lat(y, 0.0, z)) / (TileMath.lat(y, 1.0, z) - TileMath.lat(y, 0.0, z))
                    if (grass.none { containsPoint(it, fx, fy) } || exclude.any { containsPoint(it, fx, fy) }) continue
                    hints += Stop("", StopKind.FLAT, LatLong(test.lat, test.lon), m, offset = 75)
                    next = m + 2_000
                    break
                }
            }
        }
    }
    return hints.sortedBy { it.meters }
}

internal fun lowRelief(point: TerrainAnalysis.Point, height: (Double, Double) -> Float?): Boolean {
    val z = height(point.lat, point.lon)?.takeIf { it in 1f..9000f } ?: return false
    for (i in 0..7) {
        val nearby = TerrainAnalysis.move(point, PI * i / 4, 90.0)
        val neighbor = height(nearby.lat, nearby.lon) ?: return false
        if (!neighbor.isFinite() || neighbor <= 0 || abs(neighbor - z) > 3f) return false
    }
    return true
}

internal fun containsPoint(poly: MvtPolygon, x: Double, y: Double): Boolean {
    var inside = false
    for (ring in poly.rings) {
        var a = ring.lastOrNull() ?: continue
        for (b in ring) {
            if ((a.fy > y) != (b.fy > y) && x < a.fx + (b.fx - a.fx) * (y - a.fy) / (b.fy - a.fy)) inside = !inside
            a = b
        }
    }
    return inside
}
