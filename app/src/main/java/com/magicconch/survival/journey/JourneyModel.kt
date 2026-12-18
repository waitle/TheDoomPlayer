package com.magicconch.survival.journey

import android.app.Application
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.magicconch.survival.R
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.location.Geo
import com.magicconch.survival.map.*
import kotlinx.coroutines.*
import java.time.ZonedDateTime

internal val LocalJourney = staticCompositionLocalOf<JourneyModel> { error("Journey model missing") }
internal data class Place(val name: String, val at: LatLong)
internal enum class Pick { START, END }
internal data class Stage(val label: Int, val number: Int = 0)
internal data class WalkLine(val route: Route, val terrain: TerrainProfile, val stops: List<Stop>)

internal fun tomorrowMorning(): Long = ZonedDateTime.now().plusDays(1).withHour(8).withMinute(0)
    .withSecond(0).withNano(0).toInstant().toEpochMilli()

/** Rank complete walking options under the same assumptions. Different goals may share the same path. */
internal fun compareWalks(
    lines: List<WalkLine>, input: JourneyInput, origin: String, destination: String, excluded: Set<String>,
): List<Journey> {
    val options = lines.map { line ->
        val route = line.route
        val available = line.stops.filter { it.id !in excluded && (it.detour ?: 0) >= 0 }
        val terrain = line.terrain.copy(flats = line.terrain.flats.filter { it.id !in excluded })
        Priority.entries.map { priority ->
            val settings = input.copy(priority = priority)
            val schedule = ItineraryPlanner.plan(settings, route.points, terrain, available, route.meters, route.ascend)
            Journey(origin, destination, settings, route.points, terrain, available, schedule, route.meters, route.ascend)
        }
    }
    return Priority.entries.map { priority ->
        options.map { it[priority.ordinal] }.minBy { it.plan.score }
    }
}

internal class JourneyModel(application: Application) : AndroidViewModel(application) {
    private val app = application as SurvivalApp
    var origin by mutableStateOf<Place?>(null)
    var destination by mutableStateOf<Place?>(null)
    var input by mutableStateOf(JourneyInput(tomorrowMorning()))
    var packing by mutableStateOf("")
    var editing by mutableStateOf(true)
    var picking by mutableStateOf<Pick?>(null)
    var focus by mutableStateOf<Stop?>(null)
    var following by mutableStateOf(false)
    var selected by mutableIntStateOf(0)
    var journeys by mutableStateOf(emptyList<Journey>())
        private set
    var stage by mutableStateOf<Stage?>(null)
        private set
    var error by mutableIntStateOf(0)
    var missing by mutableStateOf("")
    var excluded by mutableStateOf(emptySet<String>())
        private set
    var avoid by mutableStateOf<LatLong?>(null)
    var replan by mutableStateOf(false)
    var editId by mutableIntStateOf(0)
    private var job: Job? = null
    private var candidates = emptyList<WalkLine>()
    val current get() = journeys.getOrNull(selected)

    fun pick(place: Place) {
        if (picking == Pick.START) origin = place else destination = place
        editing = true
        picking = null
        focus = null
        error = 0
        missing = ""
    }

    fun open(saved: List<Journey>) {
        val first = saved.first()
        origin = Place(first.origin, first.path.first())
        destination = Place(first.destination, first.path.last())
        input = first.input
        candidates = emptyList()
        journeys = saved
        selected = 0
        excluded = emptySet()
        editing = false
        packing = ""
        error = 0
        missing = ""
        following = false
        replan = false
        avoid = null
        editId++
    }

    fun edit(fromHere: Boolean = false) {
        current?.let { trip ->
            input = trip.input
            origin = if (fromHere) null else Place(trip.origin, trip.path.first())
            destination = Place(trip.destination, trip.path.last())
            if (fromHere) {
                input = input.copy(startMillis = System.currentTimeMillis(), waterL = null, foodDays = null,
                    batteryHours = app.battery.state.value.takeUnless { it.charging }?.remainingMin?.div(60.0))
                packing = ""
            }
        }
        replan = fromHere
        editing = true
        error = 0
        editId++
    }

    fun exclude(stop: Stop?) {
        val trip = current ?: return
        val updated = if (stop == null) emptySet() else excluded + stop.id
        val lines = candidates.ifEmpty {
            journeys.distinctBy { it.path }.map { j ->
                WalkLine(j.asRoute(), j.profile, j.stops)
            }.also { candidates = it }
        }
        launchPlan {
            stage = Stage(R.string.jy_schedule)
            val plans = withContext(Dispatchers.Default) {
                compareWalks(lines, trip.input, trip.origin, trip.destination, updated)
            }
            excluded = updated
            journeys = plans
            selected = trip.input.priority.ordinal
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
        stage = null
    }

    private fun launchPlan(block: suspend () -> Unit) {
        if (stage != null) return
        missing = ""
        error = 0
        job = viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("Journey", "Planning failed: ${e.javaClass.simpleName}")
                error = R.string.jy_no_route
            } finally {
                if (isActive) stage = null
            }
        }
    }

    fun calculate(start: Place, end: Place, params: JourneyInput) {
        if (Geo.distance(start.at.latitude, start.at.longitude, end.at.latitude, end.at.longitude) < 25) {
            error = R.string.jy_same
            return
        }
        val omit = if (replan || current?.destination == end.name && current?.origin == start.name) excluded else emptySet()
        val bypass = avoid
        launchPlan {
            val options = mutableListOf<WalkLine>()
            for (i in 0..2) {
                stage = Stage(R.string.jy_route, i + 1)
                val result = app.routes.journeyRoute(start.at, end.at, i, bypass)
                if (result !is RouteOutcome.Found) {
                    if (i > 0) break
                    if (result is RouteOutcome.NoData) missing = result.tiles.joinToString(", ")
                    else error = R.string.jy_no_route
                    return@launchPlan
                }
                val route = result.route
                if (route.meters <= 0 || route.points.size < 2) continue
                fun tooFar(a: LatLong, b: LatLong) =
                    Geo.distance(a.latitude, a.longitude, b.latitude, b.longitude) > 200.0
                if (tooFar(route.points.first(), start.at) || tooFar(route.points.last(), end.at)) continue
                if (options.any { it.route.points == route.points }) continue
                if (options.isNotEmpty() && route.meters > 2.0 * options.first().route.meters) continue
                stage = Stage(R.string.jy_scan, i + 1)
                val profile = JourneyTerrain.sample(app, route)
                val nearby = Corridor.scan(app, route) + profile.flats
                val base = WalkLine(route, profile, nearby)
                stage = Stage(R.string.jy_verify, i + 1)
                val shortlist = withContext(Dispatchers.Default) {
                    val days = compareWalks(listOf(base), params, start.name, end.name, omit).flatMap { it.plan.days }
                    val essential = days.mapNotNull { it.camp } + days.flatMap { it.water }
                    val backups = days.mapNotNull { it.exit } + days.flatMap { it.alternates }
                    (essential + backups).distinctBy { it.id }.take(12)
                }
                val checked = Corridor.verify(app, route, shortlist, bypass).associateBy { it.id }
                val stops = nearby.map { checked[it.id] ?: it }.filter { (it.detour ?: 0) >= 0 }
                options += base.copy(stops = stops)
            }
            if (options.isEmpty()) {
                error = R.string.jy_no_route
                return@launchPlan
            }
            stage = Stage(R.string.jy_schedule)
            val plans = withContext(Dispatchers.Default) {
                compareWalks(options, params, start.name, end.name, omit)
            }
            input = params
            candidates = options
            excluded = omit
            selected = params.priority.ordinal
            journeys = plans
            editing = false
            following = replan
            replan = false
        }
    }
}

internal fun Journey.asRoute() = Route(TravelMode.WALK, path, distanceM, 0, ascentM, emptyList())

