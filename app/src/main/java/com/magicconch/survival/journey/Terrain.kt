package com.magicconch.survival.journey

import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.location.BaroAlt
import com.magicconch.survival.location.Geo
import com.magicconch.survival.location.TrackPoint
import com.magicconch.survival.map.HgtCell
import com.magicconch.survival.map.HgtSet
import com.magicconch.survival.map.HillsStore
import com.magicconch.survival.map.LatLong
import com.magicconch.survival.map.Route
import com.magicconch.survival.map.RouteTracker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

internal object JourneyTerrain {
    private const val SAMPLE_SPACING_M = 60
    private const val SAMPLE_LIMIT = 12_000

    suspend fun sample(app: SurvivalApp, route: Route): TerrainProfile = withContext(Dispatchers.IO) {
        val line = sampleLine(route)
        if (line.isEmpty()) return@withContext TerrainProfile(emptyList())
        val cells = line.mapTo(hashSetOf()) { (_, point) ->
            floor(point.latitude).toInt() to floor(point.longitude).toInt()
        }
        val files = app.maps.hills.files().filter {
            HgtCell.corner(it.name) in cells && it.length() in setOf(HillsStore.HGT_1S, HillsStore.HGT_3S)
        }
        if (files.isEmpty()) return@withContext TerrainProfile(emptyList())
        HgtSet(files).use { dem ->
            val samples = line.map { (m, point) ->
                coroutineContext.ensureActive()
                val z = dem.measured(point.latitude, point.longitude)?.toDouble()?.takeIf { it in -500.0..9000.0 }
                Sample(m, z)
            }
            val flats = flatGroundHints(line, app.maps.installed.value, dem::measured) { coroutineContext.ensureActive() }
            TerrainProfile(samples, flats)
        }
    }

    /** Interpolate along the actual polyline. The route engine may round its segment lengths. */
    internal fun sampleLine(route: Route): List<Pair<Int, LatLong>> {
        if (route.meters < 1 || route.points.size < 2) return emptyList()
        val tracker = RouteTracker(route)
        if (!tracker.length.isFinite() || tracker.length <= 0) return emptyList()
        val intervals = ceil(route.meters.toDouble() / SAMPLE_SPACING_M).toInt().coerceAtMost(SAMPLE_LIMIT)
        var next = 1
        return (0..intervals).map { i ->
            val ratio = i.toDouble() / intervals
            val target = ratio * tracker.length
            while (next < route.points.lastIndex && tracker.along(next) < target) next++
            val startM = tracker.along(next - 1)
            val len = tracker.along(next) - startM
            val t = if (len > 0) ((target - startM) / len).coerceIn(0.0, 1.0) else 0.0
            val a = route.points[next - 1]
            val b = route.points[next]
            val deltaLon = (b.longitude - a.longitude + 540) % 360 - 180
            val point = when (i) {
                0 -> route.points.first()
                intervals -> route.points.last()
                else -> LatLong(a.latitude + (b.latitude - a.latitude) * t, (a.longitude + deltaLon * t + 540) % 360 - 180)
            }
            (ratio * route.meters).roundToInt() to point
        }
    }

    /** Use timestamped movement only; saved planned lines have duplicate or artificial times. */
    suspend fun learnPace(app: SurvivalApp): Double? = withContext(Dispatchers.IO) {
        val active = app.tracks.activeFile()?.takeIf { app.tracks.recording.value }
        val speeds = mutableListOf<Double>()
        for (file in app.tracks.saved().filterNot { it == active }.take(20)) {
            coroutineContext.ensureActive()
            if (file.length() !in 1L..5_000_000L) continue
            speeds += paceWindows(app.tracks.readFileCached(file))
        }
        medianPace(speeds)
    }

    internal fun medianPace(speeds: List<Double>): Double? {
        if (speeds.size < 3) return null
        val sorted = speeds.sorted()
        return (sorted[(sorted.lastIndex) / 2] + sorted[sorted.size / 2]) / 2.0
    }

    /** Estimate a flat walking pace from independent 200 m windows, excluding pauses and fast travel. */
    internal fun paceWindows(points: List<TrackPoint>): List<Double> = buildList {
        var start = 0
        var meters = 0.0
        for (i in 1..points.lastIndex) {
            val previous = points[i - 1]
            val current = points[i]
            val elapsed = current.time - previous.time
            val length = Geo.distance(previous.lat, previous.lon, current.lat, current.lon)
            if (elapsed !in 1_000L..120_000L || length * 3600 / elapsed !in 0.6..8.0) {
                meters = 0.0
                start = i
                continue
            }
            meters += length
            if (meters < 200) continue
            val first = points[start]
            val hours = (current.time - first.time) / 3_600_000.0
            // Only correct for elevation when both pressure readings are available. GPS altitude is noisy.
            val climb = if (first.pressure != null && current.pressure != null) {
                (BaroAlt.of(current.pressure) - BaroAlt.of(first.pressure)).coerceAtLeast(0.0)
            } else 0.0
            val flatHours = hours - climb / 600.0
            if (flatHours > 0 && i - start >= 3) {
                val speed = meters / 1000.0 / flatHours
                if (speed in 1.0..7.0) add(speed)
            }
            meters = 0.0
            start = i
        }
    }
}
