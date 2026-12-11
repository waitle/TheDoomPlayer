package com.magicconch.survival.map

import com.magicconch.survival.location.Geo
import java.util.PriorityQueue
import kotlin.math.*

/** HGT elevation for walking; HGT elevation and mapped buildings for line of sight. */
internal object TerrainAnalysis {
    const val SIGHT_METERS = 5_000
    const val WALK_METERS = 2_000
    const val PROFILE_METERS = 20_000
    private const val GRID_METERS = 50
    const val RADIUS = SIGHT_METERS / GRID_METERS
    const val WIDTH = 2 * RADIUS + 1
    const val STEP = GRID_METERS * 1.0
    private const val WALK_RADIUS = WALK_METERS / GRID_METERS
    const val EARTH = 6_371_000.0
    const val EYE = 1.7

    data class Point(val lat: Double, val lon: Double)
    data class Profile(val distance: Double, val heights: List<Double>, val ascent: Double, val minutes: Double, val visible: Boolean)
    data class Area(val sight: ByteArray, val minutes: DoubleArray, val high: Point?, val highMinutes: Double?)
    private data class Visit(val index: Int, val time: Double)

    internal fun move(p: Point, bearing: Double, distance: Double): Point {
        val lat = Math.toRadians(p.lat)
        val arc = distance / EARTH
        val dest = asin((sin(lat) * cos(arc) + cos(lat) * sin(arc) * cos(bearing)).coerceIn(-1.0, 1.0))
        val lonDelta = atan2(sin(bearing) * sin(arc) * cos(lat), cos(arc) - sin(lat) * sin(dest))
        return Point(Math.toDegrees(dest), (p.lon + Math.toDegrees(lonDelta) + 540) % 360 - 180)
    }

    /** Tobler walking function, horizontal distance in metres, time in minutes. */
    private fun walk(m: Double, rise: Double): Double = m / (100.0 * exp(-3.5 * abs(rise / m + 0.05)))

    fun profile(a: Point, b: Point, buildings: TerrainBuildings? = null, height: (Double, Double) -> Float?): Profile? {
        val length = Geo.distance(a.lat, a.lon, b.lat, b.lon)
        if (length !in 1.0..PROFILE_METERS.toDouble()) return null
        val steps = ceil(length / 30.0).toInt()
        val bearing = Math.toRadians(Geo.bearing(a.lat, a.lon, b.lat, b.lon))
        val heights = (0..steps).map { i ->
            val p = when (i) { 0 -> a; steps -> b; else -> move(a, bearing, length * i / steps) }
            height(p.lat, p.lon)?.toDouble() ?: return null
        }
        var time = 0.0
        var climb = 0.0
        var visible = true
        for (i in 1..steps) {
            val delta = heights[i] - heights[i - 1]
            time += walk(length / steps, delta)
            climb += max(0.0, delta)
            if (i < steps) {
                val t = i.toDouble() / steps
                val sight = EYE + heights.first() + t * (heights.last() - heights.first())
                if (heights[i] + length * length * t * (1 - t) / (2 * EARTH) >= sight) visible = false
            }
        }
        if (visible && buildings?.blocks(length * sin(bearing), length * cos(bearing), heights.first(), heights.last()) == true) {
            visible = false
        }
        return Profile(length, heights, climb, time, visible)
    }

    internal fun gridPoint(origin: Point, x: Double, y: Double): Point =
        move(origin, atan2(x, y), hypot(x, y) * STEP)

    private fun gridPoint(origin: Point, x: Int, y: Int) = gridPoint(origin, x.toDouble(), y.toDouble())

    fun area(
        origin: Point,
        targetElevation: Double,
        buildings: TerrainBuildings? = null,
        checkActive: () -> Unit = {},
        height: (Double, Double) -> Float?,
    ): Area? {
        val elevations = DoubleArray(WIDTH * WIDTH) { Double.NaN }
        val sight = ByteArray(elevations.size) { -1 }
        val middle = RADIUS * WIDTH + RADIUS
        fun index(x: Int, y: Int) = (y + RADIUS) * WIDTH + x + RADIUS
        fun insideWalk(x: Int, y: Int) = x * x + y * y <= WALK_RADIUS * WALK_RADIUS
        for (y in -RADIUS..RADIUS) {
            checkActive()
            for (x in -RADIUS..RADIUS) {
                if (x*x + y*y > RADIUS*RADIUS) continue
                val p = if (x == 0 && y == 0) origin else gridPoint(origin, x, y)
                elevations[index(x,y)] = height(p.lat,p.lon)?.toDouble() ?: continue
            }
        }
        val start = elevations[middle].takeIf { it.isFinite() } ?: return null
        for (y in -RADIUS..RADIUS) {
            checkActive()
            for (x in -RADIUS..RADIUS) {
                val i = index(x,y)
                val end = elevations[i].takeIf { it.isFinite() } ?: continue
                val steps = max(abs(x), abs(y))
                sight[i] = 1
                val curvature = (x*x + y*y) * STEP * STEP / (2 * EARTH)
                for (j in 1 until steps) {
                    val t = j.toDouble() / steps
                    val ground = elevations[index((x*t).roundToInt(), (y*t).roundToInt())]
                    if (!ground.isFinite()) { sight[i] = -1; break }
                    if (ground + curvature*t*(1-t) >= start + EYE + t*(end-start)) { sight[i] = 0; break }
                }
                if (sight[i] == 1.toByte() && buildings?.blocks(x * STEP, y * STEP, start, end) == true) sight[i] = 0
            }
        }
        val minutes = DoubleArray(elevations.size) { Double.POSITIVE_INFINITY }
        val queue = PriorityQueue(compareBy<Visit> { it.time })
        minutes[middle] = 0.0
        queue += Visit(middle,0.0)
        var highIndex: Int? = null
        while (queue.isNotEmpty()) {
            val (i,time) = queue.remove()
            if (time > minutes[i]) continue
            if (highIndex == null && elevations[i] >= targetElevation) highIndex = i
            val x = i % WIDTH - RADIUS
            val y = i / WIDTH - RADIUS
            for (dy in -1..1) for (dx in -1..1) {
                if ((dx == 0 && dy == 0) || !insideWalk(x + dx, y + dy)) continue
                val k = i + dy * WIDTH + dx
                if (!elevations[k].isFinite()) continue
                val diagonal = dx != 0 && dy != 0
                if (diagonal && (!insideWalk(x + dx, y) || !insideWalk(x, y + dy) ||
                        !elevations[i + dx].isFinite() || !elevations[i + dy * WIDTH].isFinite())) continue
                val next = time + walk(if (diagonal) STEP * sqrt(2.0) else STEP, elevations[k] - elevations[i])
                if (next < minutes[k]) {
                    minutes[k] = next
                    queue += Visit(k,next)
                }
            }
        }
        val point = highIndex?.let { if (it == middle) origin else gridPoint(origin,it%WIDTH-RADIUS,it/WIDTH-RADIUS) }
        return Area(sight,minutes,point,highIndex?.let { minutes[it] })
    }
}
