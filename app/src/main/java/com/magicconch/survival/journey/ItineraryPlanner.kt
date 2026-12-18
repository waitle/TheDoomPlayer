package com.magicconch.survival.journey

import com.magicconch.survival.R
import com.magicconch.survival.location.Geo
import com.magicconch.survival.map.LatLong
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.GregorianCalendar
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Times and water budgets are estimates. A WATER pin is a conditional refill, never a guarantee. */
object ItineraryPlanner {
    fun plan(
        input: JourneyInput,
        path: List<LatLong>,
        profile: TerrainProfile,
        stops: List<Stop>,
        distanceM: Int,
        ascentM: Int,
    ): Itinerary {
        require(path.size >= 2 && distanceM > 0)
        require(input.dailyKm > 0 && input.speedKmh > 0 && input.maxHours > 0)
        return Schedule(input, path, profile, stops, distanceM, ascentM).build()
    }
}

private const val HOUR = 3_600_000L
private const val MINUTE = 60_000L
private const val MAX_DAYS = 90

private fun Stop.extraMeters(): Int = detour ?: (offset * 3)

/** Use HGT for the distribution of climb. Preserve BRouter's total even on a partly mapped trail. */
private class Effort(profile: TerrainProfile, private val length: Int, ascent: Int) {
    private val samples = profile.samples
    private val gain = DoubleArray(samples.size)
    private val drop = DoubleArray(samples.size)
    private val climb: Double

    init {
        for (i in 1 until samples.size) {
            val p = samples[i - 1]
            val q = samples[i]
            val dz = if (p.elevation != null && q.elevation != null) q.elevation - p.elevation else null
            val fallback = ascent.coerceAtLeast(0).toDouble() * (q.meters - p.meters) / length
            gain[i] = gain[i - 1] + (dz?.coerceAtLeast(0.0) ?: fallback)
            drop[i] = drop[i - 1] + (dz?.let { (-it).coerceAtLeast(0.0) } ?: fallback)
        }
        climb = if (ascent > 0) ascent.toDouble() else gain.lastOrNull() ?: 0.0
    }

    private fun interpolate(values: DoubleArray, m: Int): Double {
        if (samples.size < 2 || samples.first().meters != 0 || samples.last().meters != length) {
            return m.toDouble() * climb / length
        }
        val found = samples.binarySearchBy(m) { it.meters }
        if (found >= 0) return values[found]
        val i = -found - 1
        val previous = samples[i - 1].meters
        return values[i - 1] + (values[i] - values[i - 1]) * (m - previous) / (samples[i].meters - previous)
    }

    fun up(m: Int): Double {
        val raw = gain.lastOrNull() ?: 0.0
        return if (raw <= 0) climb * m / length else interpolate(gain, m) * climb / raw
    }

    fun down(m: Int): Double = interpolate(drop, m)
}

private class Schedule(
    private val input: JourneyInput,
    private val path: List<LatLong>,
    profile: TerrainProfile,
    stops: List<Stop>,
    private val length: Int,
    ascent: Int,
) {
    private val effort = Effort(profile, length, ascent)
    private val zone = ZoneId.systemDefault()
    private val start = Instant.ofEpochMilli(input.startMillis).atZone(zone)
    private val daily = (input.dailyKm * 1000).roundToInt().coerceAtLeast(1)
    private val waterRate = input.waterLPerDay / input.maxHours
    private val packFactor = 1 + input.packKg / 100
    private val restFactor = 1 + input.restMinPerHour / 60.0
    private val chain = DoubleArray(path.size).also { out ->
        for (i in 1 until path.size) {
            val a = path[i - 1]
            val b = path[i]
            out[i] = out[i - 1] + Geo.distance(a.latitude, a.longitude, b.latitude, b.longitude)
        }
    }
    private val candidates = stops.filter { it.meters in 0..length && it.offset >= 0 && (it.detour ?: 0) >= 0 }
        .sortedBy { it.meters }
    private val taps = candidates.filter { it.kind == StopKind.WATER }
    private val exits = candidates.filter { it.kind == StopKind.TRANSIT || it.kind == StopKind.SETTLEMENT }
    private val rooms = candidates.filter { it.kind == StopKind.LODGING || input.tent && it.kind == StopKind.CAMP }
    private val refillStops = chooseRefills()

    private fun point(m: Int): LatLong {
        val target = chain.last() * m / length
        val index = chain.binarySearch(target)
        if (index >= 0) return path[index]
        val end = (-index - 1).coerceIn(1, path.lastIndex)
        val a = path[end - 1]
        val b = path[end]
        val fraction = (target - chain[end - 1]) / (chain[end] - chain[end - 1])
        val delta = (b.longitude - a.longitude + 540) % 360 - 180
        return LatLong(a.latitude + (b.latitude - a.latitude) * fraction, (a.longitude + delta * fraction + 540) % 360 - 180)
    }

    // Distribute possible refills along the line without budgeting a trip to every adjacent fountain.
    private fun chooseRefills(): List<Stop> {
        val span = (minOf(input.dailyKm / 4, input.speedKmh * input.capacityL / (2 * waterRate)) * 1000)
            .toInt().coerceIn(250, 5000)
        return taps.filter { it.meters < length && it.extraMeters() < daily / 2 }
            .groupBy { it.meters / span }.values.map { cluster ->
                cluster.minBy { it.extraMeters() + if (it.detour == null) 300 else 0 }
            }
    }

    private data class Window(val date: LocalDate, val depart: Long, val sunset: Long?, val end: Long)

    private fun window(date: LocalDate, position: LatLong, earliest: Long): Window? {
        val sky = Geo.sunTimes(position.latitude, position.longitude, GregorianCalendar.from(date.atTime(12, 0).atZone(zone)))
        if (sky.polar == R.string.hm_polar_night) return null
        fun millis(clock: String): Long {
            val (h, m) = clock.split(':')
            return date.atTime(h.toInt(), m.toInt()).atZone(zone).toInstant().toEpochMilli()
        }
        val rise = sky.sunrise?.let(::millis) ?: date.atStartOfDay(zone).toInstant().toEpochMilli()
        val sunset = sky.sunset?.let(::millis)?.let { if (it < rise) it + 24 * HOUR else it }
        val depart = maxOf(rise, earliest)
        val limit = depart + (input.maxHours * HOUR).toLong()
        val end = sunset?.let { minOf(limit, it - input.sunsetBufferMin * MINUTE) } ?: limit
        return if (end > depart) Window(date, depart, sunset, end) else null
    }

    private fun hours(m: Double, up: Double, day: Int): Double =
        (m / (input.speedKmh * 1000) + up / 600) * packFactor * restFactor * (1 + 0.03 * minOf(day, 5))

    private fun roundTrip(window: Window): Int {
        val water = minOf(input.waterL ?: input.capacityL, input.capacityL)
        val time = minOf(
            (window.end - window.depart).toDouble() / HOUR,
            if (waterRate > 0) water / waterRate else input.maxHours,
            (input.foodDays ?: 1.0) * input.maxHours,
            (input.batteryHours ?: 24.0) - (window.depart - input.startMillis).toDouble() / HOUR,
        )
        return furthest(0, minOf(length, daily / 2)) { m ->
            hours(2.0 * m, effort.up(m) + effort.down(m), 0) <= time
        }
    }

    private fun furthest(from: Int, to: Int, feasible: (Int) -> Boolean): Int {
        var low = from
        var high = to
        while (low < high) {
            val middle = low + (high - low + 1) / 2
            if (feasible(middle)) low = middle else high = middle - 1
        }
        return low
    }

    private data class Stage(val stop: Stop?, val end: Int, val hours: Double, val extra: Int)

    private fun nearestTap(m: Int): Int {
        val index = taps.binarySearchBy(m) { it.meters }
        if (index >= 0) return 0
        return minOf(3000, taps.getOrNull(-index - 1)?.let { it.meters - m } ?: 3000,
            taps.getOrNull(-index - 2)?.let { m - it.meters } ?: 3000)
    }

    private inner class WalkingDay(val from: Int, val day: Int, val previous: Stop?, val window: Window) {
        private val uphillAtStart = effort.up(from)
        private val startWalk = previous?.extraMeters()?.div(2) ?: 0
        private val nearby = refillStops.filter {
            (it.meters > from || from == 0 && it.meters == 0) && it.meters <= from + daily
        }

        private fun time(end: Int, side: Int) = hours(
            (end - from + side).toDouble(), effort.up(end) - uphillAtStart, day,
        )

        private fun stage(end: Int, room: Stop? = null): Stage {
            val side = startWalk + nearby.takeWhile { it.meters <= end }.sumOf { it.extraMeters() } +
                ((room?.extraMeters() ?: 0) + 1) / 2
            return Stage(room, end, time(end, side), side)
        }

        private fun fits(s: Stage): Boolean =
            s.end - from + s.extra <= daily && ceil(s.hours * HOUR).toLong() <= window.end - window.depart

        val reach = furthest(from, minOf(length, from + daily)) { fits(stage(it)) }
        val possible by lazy { if (reach == length) emptyList() else rooms.asSequence()
            .filter { it.meters in (from + 1)..reach && it.extraMeters() < daily }
            .filter { hours(it.extraMeters() / 2.0, 0.0, day + 1) < input.maxHours }
            .map { stage(it.meters, it) }.filter(::fits)
            .sortedBy { choice ->
                val stop = requireNotNull(choice.stop)
                val remaining = reach - stop.meters
                val preferred = remaining + stop.extraMeters() + (if (stop.detour == null) 450 else 0)
                when (input.priority) {
                    Priority.SHORT -> preferred
                    Priority.SUPPLY -> preferred + nearestTap(stop.meters)
                    Priority.EASY -> preferred + abs(remaining - (reach - from) / 6) * 2
                }
            }.toList() }

        fun choose(): Stage {
            if (reach == length) return stage(length)
            val first = possible.firstOrNull() ?: return stage(reach)
            // Include the return walk from the lodging before accepting a two-day split.
            if (length - reach <= daily) {
                val tomorrow = window.date.plusDays(1)
                val earliest = tomorrow.atTime(7, 0).atZone(zone).toInstant().toEpochMilli()
                for (candidate in possible) {
                    if (length - candidate.end > daily) continue
                    val nextWindow = window(tomorrow, point(candidate.end), earliest) ?: continue
                    val next = WalkingDay(candidate.end, day + 1, candidate.stop, nextWindow)
                    if (next.reach == length) return candidate
                }
            }
            return first
        }

        fun assemble(stage: Stage, supply: WaterBudget): Leg {
            val climb = effort.up(stage.end).roundToInt() - uphillAtStart.roundToInt()
            val consumption = if (stage.end == length) stage.hours * waterRate else input.waterLPerDay
            val supplies = nearby.takeWhile { it.meters <= stage.end }
            var side = startWalk
            var used = 0.0
            var short = false
            for (tap in supplies) {
                val atTap = time(tap.meters, side + (tap.extraMeters() + 1) / 2) * waterRate
                if (!supply.use(atTap - used)) short = true
                supply.refill()
                used = atTap
                side += tap.extraMeters()
            }
            if (!supply.use(consumption - used)) short = true
            val exit = exits.asSequence().filter { it.meters in from..stage.end }
                .minByOrNull { abs(it.meters - stage.end) + it.extraMeters() / 2 + if (it.detour == null) 300 else 0 }
            val backups = possible.asSequence().mapNotNull { it.stop }
                .filter { it.id != stage.stop?.id }.distinctBy { it.id }.take(2).toList()
            return Leg(
                from, stage.end, window.depart, window.depart + ceil(stage.hours * HOUR).toLong(),
                window.sunset, climb, consumption, stage.stop, backups, supplies, exit, short,
                reach < length && reach - from + stage(reach).extra < daily &&
                    window.end - window.depart < input.maxHours * HOUR,
            )
        }
    }

    private inner class WaterBudget {
        var peak = 0.0
        private var sinceFill = 0.0
        private var available = minOf(input.waterL ?: input.capacityL, input.capacityL)

        fun use(litres: Double): Boolean {
            sinceFill += litres.coerceAtLeast(0.0)
            peak = maxOf(peak, sinceFill)
            return sinceFill <= available + 1e-8
        }

        fun refill() {
            available = input.capacityL
            sinceFill = 0.0
        }
    }

    fun build(): Itinerary {
        val days = mutableListOf<Leg>()
        val water = WaterBudget()
        var from = 0
        var date = start.toLocalDate()
        var range = 0
        for (index in 0 until MAX_DAYS) {
            val position = point(from)
            val earliest = if (index == 0) input.startMillis else
                maxOf(days.last().arrival, date.atTime(7, 0).atZone(zone).toInstant().toEpochMilli())
            var daylight = window(date, position, earliest)
            if (daylight == null && index == 0) {
                date = date.plusDays(1)
                daylight = window(date, position, date.atTime(7, 0).atZone(zone).toInstant().toEpochMilli())
            }
            if (daylight == null) break
            val walking = WalkingDay(from, index, days.lastOrNull()?.camp, daylight)
            if (walking.reach <= from) break
            if (index == 0 && date == start.toLocalDate()) range = roundTrip(daylight)
            val stage = walking.choose()
            days += walking.assemble(stage, water)
            from = stage.end
            if (from == length) break
            date = date.plusDays(1)
        }

        var gap = 0
        var gapStart = 0
        var previous = 0
        for (m in taps.map { it.meters } + length) {
            if (m - previous > gap) {
                gap = m - previous
                gapStart = previous
            }
            previous = m
        }
        val missing = days.count { it.endM != length && it.camp == null }
        val warnings = days.count { it.waterShort }
        val effort = days.sumOf { (it.arrival - it.departure).toDouble() / HOUR }
        val score = when (input.priority) {
            Priority.SHORT -> length.toDouble()
            Priority.SUPPLY -> gap + water.peak * 1000 + length * 0.15 + warnings * 8000 + missing * 5000
            Priority.EASY -> effort * 1000 + (days.maxOfOrNull { it.ascentM } ?: 0) + missing * 500 + warnings * 500
        }
        return Itinerary(days, gap, gapStart, water.peak, range, score + if (from == length) 0.0 else 1e9)
    }

}
