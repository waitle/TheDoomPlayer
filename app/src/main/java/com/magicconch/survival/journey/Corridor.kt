package com.magicconch.survival.journey

import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.i18n.localized
import com.magicconch.survival.kb.place.PlaceFormat
import com.magicconch.survival.location.Geo
import com.magicconch.survival.map.LatLong
import com.magicconch.survival.map.LegendItem
import com.magicconch.survival.map.Mvt
import com.magicconch.survival.map.PmTiles
import com.magicconch.survival.map.PoiClasses
import com.magicconch.survival.map.PoiSearch
import com.magicconch.survival.map.Route
import com.magicconch.survival.map.RouteOutcome
import com.magicconch.survival.map.RouteTracker
import com.magicconch.survival.map.TileMath
import com.magicconch.survival.map.TravelMode
import com.magicconch.survival.map.project
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt

/** The 500 m corridor is a candidate filter only. Never use it as a walking distance. */
internal object Corridor {
    private val layers = setOf(PoiClasses.POI, "place")
    private val settlements = setOf("city", "town", "village", "hamlet")

    suspend fun scan(app: SurvivalApp, route: Route): List<Stop> = withContext(Dispatchers.IO) {
        val index = CorridorIndex(route)
        val context = app.localized()
        val lang = context.resources.configuration.locales[0].language
        val matches = mutableListOf<Stop>()
        for (file in app.maps.installed.value) {
            scanMap(index, file, lang, matches) { context.getString(it.labelRes) }
        }
        // The current public pack identifies civil emergency supplies but omits water quality.
        if (app.places.info.value != null) {
            var position = 0
            while (position <= route.meters) {
                ensureActive()
                val center = index.at(position)
                val spots = app.places.spotsPicked(center.latitude, center.longitude, PlaceFormat.WATER, 3.0) { refs ->
                    refs.filter { index.near(LatLong(it.lat, it.lon)) != null }
                }
                for (spot in spots) {
                    val at = LatLong(spot.lat, spot.lon)
                    val name = spot.places.first().name.ifBlank { context.getString(LegendItem.WATER.labelRes) }
                    index.stop(name, StopKind.UNVERIFIED_WATER, at)?.let(matches::add)
                }
                if (position == route.meters) break
                position = minOf(position + 4000, route.meters)
            }
        }
        for (pin in app.waypoints.items.value) {
            val kind = if (pin.type == "물") StopKind.UNVERIFIED_WATER else StopKind.SAVED
            index.stop(pin.name, kind, LatLong(pin.lat, pin.lon))?.let(matches::add)
        }
        compact(matches)
    }

    internal suspend fun scanMap(
        index: CorridorIndex, file: File, lang: String, matches: MutableList<Stop>, label: (LegendItem) -> String,
    ) {
        val context = currentCoroutineContext()
        val map = PmTiles.open(file) ?: return
        map.use {
            val header = map.header
            if (header.maxZoom < 0) return
            val zoom = minOf(header.maxZoom, CorridorIndex.ZOOM)
            val shift = CorridorIndex.ZOOM - zoom
            val columns = TileMath.x(header.minLon, zoom)..TileMath.x(header.maxLon, zoom)
            val rows = TileMath.y(header.maxLat, zoom)..TileMath.y(header.minLat, zoom)
            val tiles = index.tiles.mapTo(linkedSetOf()) { (x, y) -> (x shr shift) to (y shr shift) }
            for ((x, y) in tiles) {
                context.ensureActive()
                if (x !in columns || y !in rows) continue
                val bytes = runCatching { map.tile(zoom, x, y) }.getOrNull() ?: continue
                for ((layer, pois) in Mvt.points(bytes, layers)) {
                    for ((i, point) in pois.withIndex()) {
                        if (i % 256 == 0) context.ensureActive()
                        if (point.fx < 0 || point.fx >= 1 || point.fy < 0 || point.fy >= 1) continue
                        val kind = classify(layer, point.tags) ?: continue
                        val at = LatLong(TileMath.lat(y, point.fy, zoom), TileMath.lon(x, point.fx, zoom))
                        val hit = index.near(at) ?: continue
                        val title = PoiSearch.nameOf(point.tags, lang)
                            ?: PoiClasses.itemOf(point.tags)?.let(label)
                            ?: point.tags["subclass"] ?: point.tags["class"] ?: continue
                        matches += Stop(title.safeTitle(), kind, at, hit.first, hit.second)
                    }
                }
            }
        }
    }

    internal fun classify(layer: String, tags: Map<String, String>): StopKind? {
        if (tags["access"] == "private" || tags["access"] == "no") return null
        val type = tags["subclass"] ?: tags["class"]
        if (layer == "place") return if (tags["class"] in settlements) StopKind.SETTLEMENT else null
        if (tags["drinking_water"] == "no" && type in setOf("spring", "water_point")) return null
        if (type == "spring" || type == "water_point") return StopKind.UNVERIFIED_WATER
        return when (PoiClasses.itemOf(tags)) {
            LegendItem.WATER -> if (tags["drinking_water"] == "no") null else StopKind.WATER
            LegendItem.MART -> StopKind.SHOP
            LegendItem.LODGING -> if (type == "dormitory") null else StopKind.LODGING
            LegendItem.CAMP -> StopKind.CAMP
            LegendItem.SHELTER -> StopKind.SHELTER
            LegendItem.BUS, LegendItem.RAIL -> StopKind.TRANSIT
            else -> null
        }
    }

    /** Limit repeated city facilities while preserving water, campsite and personal markers. */
    internal fun compact(matches: List<Stop>): List<Stop> {
        val counts = mutableMapOf<Pair<StopKind, Int>, Int>()
        return matches.distinctBy { it.id }.sortedBy { it.offset }.filter { stop ->
            when (stop.kind) {
                StopKind.SHOP, StopKind.LODGING, StopKind.TRANSIT, StopKind.SHELTER, StopKind.SETTLEMENT -> {
                    val key = stop.kind to (stop.meters / 500)
                    val count = counts.getOrDefault(key, 0)
                    counts[key] = count + 1
                    count < 2
                }
                else -> true
            }
        }.sortedBy { it.meters }
    }

    suspend fun verify(
        app: SurvivalApp, route: Route, stops: List<Stop>, avoid: LatLong? = null,
    ): List<Stop> = withContext(Dispatchers.IO) {
        val index = CorridorIndex(route)
        stops.map { stop ->
            ensureActive()
            val anchor = index.at(stop.meters)
            val extra = roundTrip(anchor, stop.at) { a, b ->
                ensureActive()
                (app.routes.previewRoute(a, b, TravelMode.WALK, avoid) as? RouteOutcome.Found)?.route
            }
            stop.copy(detour = extra)
        }
    }

    /** Include both directions and the short last metres between a POI and the snapped footpath. */
    internal suspend fun roundTrip(start: LatLong, end: LatLong, walk: suspend (LatLong, LatLong) -> Route?): Int {
        if (distance(start, end) < 1.0) return 0
        var total = 0.0
        for ((a, b) in listOf(start to end, end to start)) {
            val route = walk(a, b) ?: return -1
            if (route.points.size < 2 || route.meters <= 0) return -1
            val first = distance(a, route.points.first())
            val last = distance(b, route.points.last())
            if (first > 30.0 || last > 30.0) return -1
            total += route.meters + first + last
        }
        return ceil(total).toInt()
    }

    private fun distance(a: LatLong, b: LatLong) = Geo.distance(a.latitude, a.longitude, b.latitude, b.longitude)
}

/** Same z14 buckets serve as a map reading plan and a short list of segments for each POI. */
internal class CorridorIndex(private val route: Route) {
    companion object {
        const val ZOOM = 14
        const val RADIUS = 500.0
    }

    private val tracker = RouteTracker(route)
    private val segments = mutableMapOf<Pair<Int, Int>, MutableList<Int>>()
    val tiles get() = segments.keys

    init {
        require(route.points.size >= 2 && route.meters > 0 && tracker.length > 0)
        val dy = RADIUS / 110_000.0
        for (i in 1 until route.points.size) {
            val a = route.points[i - 1]
            val b = route.points[i]
            val steps = ceil((tracker.along(i) - tracker.along(i - 1)) / 1000).toInt().coerceAtLeast(1)
            var start = a
            for (step in 1..steps) {
                val end = if (step == steps) b else interpolate(a, b, step.toDouble() / steps)
                val lat = maxOf(abs(start.latitude), abs(end.latitude)) + dy
                val dx = dy / cos(Math.toRadians(lat)).coerceAtLeast(0.01)
                // Wrap the narrow search strip rather than scanning every tile at the date line.
                val lon = start.longitude + wrap(end.longitude - start.longitude)
                val x0 = TileMath.x(wrap(minOf(start.longitude, lon) - dx), ZOOM)
                val x1 = TileMath.x(wrap(maxOf(start.longitude, lon) + dx), ZOOM)
                val width = 1 shl ZOOM
                val last = if (x1 < x0) x1 + width else x1
                val y0 = TileMath.y(maxOf(start.latitude, end.latitude) + dy, ZOOM)
                val y1 = TileMath.y(minOf(start.latitude, end.latitude) - dy, ZOOM)
                for (x in x0..last) for (y in y0..y1) {
                    val bucket = segments.getOrPut((x % width) to y) { mutableListOf() }
                    if (bucket.lastOrNull() != i) bucket.add(i)
                }
                start = end
            }
        }
    }

    fun stop(name: String, kind: StopKind, at: LatLong): Stop? =
        near(at)?.let { (meters, offset) ->
            Stop(name.safeTitle(), kind, at, meters, offset)
        }

    fun near(point: LatLong): Pair<Int, Int>? {
        val key = TileMath.x(wrap(point.longitude), ZOOM) to TileMath.y(point.latitude, ZOOM)
        val candidates = segments[key] ?: return null
        var best = Double.POSITIVE_INFINITY
        var along = 0.0
        for (i in candidates) {
            val projected = project(point, route.points[i - 1], route.points[i])
            if (projected.distance >= best) continue
            best = projected.distance
            along = tracker.along(i - 1) + projected.fraction * (tracker.along(i) - tracker.along(i - 1))
        }
        if (best > RADIUS) return null
        return (along / tracker.length * route.meters).roundToInt() to best.roundToInt()
    }

    fun at(meters: Int): LatLong {
        val arc = meters.coerceIn(0, route.meters).toDouble() / route.meters * tracker.length
        var lo = 0
        var hi = route.points.lastIndex
        while (hi - lo > 1) {
            val mid = (lo + hi) / 2
            if (tracker.along(mid) < arc) lo = mid else hi = mid
        }
        val span = tracker.along(hi) - tracker.along(lo)
        return interpolate(route.points[lo], route.points[hi], if (span == 0.0) 0.0 else (arc - tracker.along(lo)) / span)
    }

    private fun wrap(degrees: Double) = (degrees + 540.0) % 360.0 - 180.0

    private fun interpolate(a: LatLong, b: LatLong, fraction: Double) = LatLong(
        a.latitude + (b.latitude - a.latitude) * fraction,
        wrap(a.longitude + wrap(b.longitude - a.longitude) * fraction),
    )
}

private fun String.safeTitle() = filterNot(Char::isISOControl).trim().take(512)
