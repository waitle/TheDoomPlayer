package com.magicconch.survival.journey

import com.magicconch.survival.map.LatLong

enum class StopKind { WATER, UNVERIFIED_WATER, SHOP, CAMP, LODGING, SHELTER, TRANSIT, SETTLEMENT, FLAT, SAVED }
enum class Priority { SHORT, SUPPLY, EASY }

/** Distances in metres along the walking line, detour is extra metres out and back. */
data class Stop(
    val name: String, val kind: StopKind, val at: LatLong, val meters: Int,
    val offset: Int, val detour: Int? = null,
) {
    val id get() = "${kind.name}:${at.latitude}:${at.longitude}"
}

data class Sample(val meters: Int, val elevation: Double?)
data class TerrainProfile(val samples: List<Sample>, val flats: List<Stop> = emptyList())

/** Group totals. A null inventory means the amount has not been recorded. */
data class JourneyInput(
    val startMillis: Long,
    val dailyKm: Double = 20.0, val speedKmh: Double = 4.0, val maxHours: Double = 8.0,
    val restMinPerHour: Int = 10, val sunsetBufferMin: Int = 60, val packKg: Double = 0.0,
    val people: Int = 1, val waterL: Double? = null, val capacityL: Double = 3.0,
    val waterLPerDay: Double = 3.0, val foodDays: Double? = null, val batteryHours: Double? = null,
    val tent: Boolean = false, val priority: Priority = Priority.SHORT,
)

data class Leg(
    val startM: Int, val endM: Int, val departure: Long, val arrival: Long,
    val sunset: Long?, val ascentM: Int, val waterL: Double, val camp: Stop?,
    val alternates: List<Stop>, val water: List<Stop>, val exit: Stop?,
    val waterShort: Boolean, val daylightShort: Boolean,
)

data class Itinerary(
    val days: List<Leg>, val longestGapM: Int, val gapStartM: Int,
    val requiredWaterL: Double, val roundTripM: Int, val score: Double,
)

data class Journey(
    val origin: String, val destination: String, val input: JourneyInput,
    val path: List<LatLong>, val profile: TerrainProfile, val stops: List<Stop>,
    val plan: Itinerary, val distanceM: Int, val ascentM: Int,
)
