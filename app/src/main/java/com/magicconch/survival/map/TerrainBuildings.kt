package com.magicconch.survival.map

import com.magicconch.survival.location.Geo
import com.magicconch.survival.map.TerrainAnalysis.Point
import java.io.File
import kotlin.math.*

/** Building footprints in metres east and north of the observer. One instance serves one analysis. */
internal class TerrainBuildings(private val origin: Point) {
    private data class Vertex(val x: Double, val y: Double)

    private class Building(val rings: List<List<Vertex>>, val base: Double, val roof: Double) {
        val minX = rings.minOf { ring -> ring.minOf { it.x } }
        val maxX = rings.maxOf { ring -> ring.maxOf { it.x } }
        val minY = rings.minOf { ring -> ring.minOf { it.y } }
        val maxY = rings.maxOf { ring -> ring.maxOf { it.y } }
        var lastRay = 0
    }

    private val grid = arrayOfNulls<MutableList<Building>>(INDEX_WIDTH * INDEX_WIDTH)
    private var crossings = DoubleArray(0)
    private var ray = 0

    fun add(rings: List<List<Point>>, base: Double, roof: Double) {
        val building = Building(rings.map { ring -> ring.map { point ->
            val distance = Geo.distance(origin.lat, origin.lon, point.lat, point.lon)
            val bearing = Math.toRadians(Geo.bearing(origin.lat, origin.lon, point.lat, point.lon))
            Vertex(distance * sin(bearing), distance * cos(bearing))
        } }, base, roof)
        val west = cell(building.minX).coerceAtLeast(-INDEX_RADIUS)
        val east = cell(building.maxX).coerceAtMost(INDEX_RADIUS)
        val south = cell(building.minY).coerceAtLeast(-INDEX_RADIUS)
        val north = cell(building.maxY).coerceAtMost(INDEX_RADIUS)
        if (west > east || south > north) return
        val vertices = building.rings.sumOf { it.size }
        if (crossings.size < vertices) crossings = DoubleArray(vertices)
        for (y in south..north) for (x in west..east) {
            val k = index(x, y)
            val bucket = grid[k] ?: ArrayList<Building>().also { grid[k] = it }
            bucket += building
        }
    }

    fun blocks(east: Double, north: Double, start: Double, end: Double): Boolean {
        if (crossings.isEmpty() || (east == 0.0 && north == 0.0)) return false
        val lengthSquared = east * east + north * north
        val curvature = lengthSquared / (2 * TerrainAnalysis.EARTH)
        val eye = start + TerrainAnalysis.EYE
        val rise = end - start
        ray++

        // Visit just the cells the ray crosses, in order from the observer.
        var x = 0
        var y = 0
        val dx = if (east >= 0) 1 else -1
        val dy = if (north >= 0) 1 else -1
        val stepX = CELL / abs(east)
        val stepY = CELL / abs(north)
        var nextX = stepX / 2
        var nextY = stepY / 2
        while (x in -INDEX_RADIUS..INDEX_RADIUS && y in -INDEX_RADIUS..INDEX_RADIUS) {
            for (building in grid[index(x, y)].orEmpty()) {
                if (building.lastRay == ray) continue
                building.lastRay = ray
                if (intersects(building, east, north, lengthSquared, eye, rise, curvature)) return true
            }
            if (min(nextX, nextY) > 1) break
            if (nextX <= nextY) {
                x += dx
                nextX += stepX
            } else {
                y += dy
                nextY += stepY
            }
        }
        return false
    }

    private fun intersects(
        b: Building, east: Double, north: Double, lengthSquared: Double,
        eye: Double, rise: Double, curvature: Double,
    ): Boolean {
        val minSide = east * (if (east >= 0) b.minY else b.maxY) - north * (if (north >= 0) b.maxX else b.minX)
        val maxSide = east * (if (east >= 0) b.maxY else b.minY) - north * (if (north >= 0) b.minX else b.maxX)
        if (minSide > 0 || maxSide < 0) return false

        fun along(p: Vertex) = (east * p.x + north * p.y) / lengthSquared
        fun altitude(t: Double) = eye + rise * t - curvature * t * (1 - t)
        fun hitsVolume(a: Double, z: Double): Boolean {
            val from = min(a, z).coerceAtLeast(0.0)
            val to = max(a, z).coerceAtMost(1.0)
            if (from > to) return false
            val highest = max(altitude(from), altitude(to))
            val lowest = altitude(((curvature - rise) / (2 * curvature)).coerceIn(from, to))
            return lowest <= b.roof && highest >= b.base
        }

        var count = 0
        for (ring in b.rings) {
            var previous = ring.last()
            var previousSide = east * previous.y - north * previous.x
            for (current in ring) {
                val side = east * current.y - north * current.x
                if ((previousSide > 0) != (side > 0)) {
                    val fraction = previousSide / (previousSide - side)
                    crossings[count++] = along(previous) + fraction * (along(current) - along(previous))
                } else if (previousSide == 0.0 && side == 0.0 && hitsVolume(along(previous), along(current))) {
                    return true
                }
                previous = current
                previousSide = side
            }
        }
        // Pair crossings of the full line so that courtyard holes and endpoints inside a footprint work.
        java.util.Arrays.sort(crossings, 0, count)
        for (i in 0 until count - 1 step 2) if (hitsVolume(crossings[i], crossings[i + 1])) return true
        return false
    }

    private companion object {
        const val CELL = 200
        const val INDEX_RADIUS = TerrainAnalysis.PROFILE_METERS / CELL
        const val INDEX_WIDTH = INDEX_RADIUS * 2 + 1
        fun cell(meters: Double) = floor(meters / CELL + 0.5).toInt()
        fun index(x: Int, y: Int) = (y + INDEX_RADIUS) * INDEX_WIDTH + x + INDEX_RADIUS
    }
}

internal fun readTerrainBuildings(
    files: List<File>, origin: Point, target: Point?,
    height: (Double, Double) -> Float?, checkActive: () -> Unit,
): TerrainBuildings? {
    if (files.isEmpty()) return null
    val buildings = TerrainBuildings(origin)
    val tilesByZoom = HashMap<Int, Set<Pair<Int, Int>>>()
    for (file in files) {
        val map = PmTiles.open(file) ?: continue
        map.use {
            if (map.header.tileType != PmTiles.TYPE_MVT || map.header.maxZoom < 0) return@use
            val zoom = minOf(14, map.header.maxZoom)
            val tiles = tilesByZoom.getOrPut(zoom) { terrainBuildingTiles(origin, target, zoom) }
            for ((x, y) in tiles) {
                checkActive()
                val tile = runCatching { map.tile(zoom, x, y) }.getOrNull() ?: continue
                fun point(v: MvtVertex) = Point(TileMath.lat(y, v.fy, zoom), TileMath.lon(x, v.fx, zoom))
                for (shape in Mvt.polygons(tile, "building")) {
                    if (shape.tags["hide_3d"] == "true") continue
                    val top = shape.tags["render_height"]?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: continue
                    val base = shape.tags["render_min_height"]?.toDoubleOrNull()
                        ?.takeIf { it.isFinite() && it >= 0 } ?: 0.0
                    if (top <= base) continue
                    val exterior = shape.rings.first()
                    val center = point(MvtVertex(
                        (exterior.minOf { it.fx } + exterior.maxOf { it.fx }) / 2,
                        (exterior.minOf { it.fy } + exterior.maxOf { it.fy }) / 2,
                    ))
                    val ground = height(center.lat, (center.lon + 540) % 360 - 180) ?: continue
                    buildings.add(shape.rings.map { ring -> ring.map(::point) }, ground + base, ground + top)
                }
            }
        }
    }
    return buildings
}

/** Cover the area plus short overlapping circles along the profile. Tile x wraps at the date line. */
private fun terrainBuildingTiles(origin: Point, target: Point?, zoom: Int): Set<Pair<Int, Int>> = buildSet {
    fun addCircle(center: Point, meters: Double) {
        val angle = meters / TerrainAnalysis.EARTH
        val latitude = Math.toDegrees(angle)
        val south = center.lat - latitude
        val north = center.lat + latitude
        if (south > 85.051129 || north < -85.051129) return
        val longitude = Math.toDegrees(asin((sin(angle) / cos(Math.toRadians(center.lat))).coerceIn(0.0, 1.0)))
        val count = 1 shl zoom
        val west = floor((center.lon - longitude + 180) / 360 * count).toInt()
        val east = floor((center.lon + longitude + 180) / 360 * count).toInt()
        for (y in TileMath.y(north, zoom)..TileMath.y(south, zoom)) {
            for (x in west..east) add(Math.floorMod(x, count) to y)
        }
    }

    addCircle(origin, TerrainAnalysis.SIGHT_METERS.toDouble())
    if (target != null) {
        val distance = Geo.distance(origin.lat, origin.lon, target.lat, target.lon)
        if (distance > TerrainAnalysis.SIGHT_METERS && distance <= TerrainAnalysis.PROFILE_METERS) {
            val bearing = Math.toRadians(Geo.bearing(origin.lat, origin.lon, target.lat, target.lon))
            val steps = ceil((distance - TerrainAnalysis.SIGHT_METERS) / 1_000).toInt()
            val step = (distance - TerrainAnalysis.SIGHT_METERS) / steps
            for (i in 0 until steps) {
                val center = TerrainAnalysis.move(origin, bearing, TerrainAnalysis.SIGHT_METERS + (i + 0.5) * step)
                addCircle(center, step / 2 + 1)
            }
        }
    }
}
