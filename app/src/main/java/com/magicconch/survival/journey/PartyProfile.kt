package com.magicconch.survival.journey

import com.magicconch.survival.tools.Supply
import com.magicconch.survival.tools.SupplyFormula
import com.magicconch.survival.tools.SupplyMath
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

internal data class PartyProfile(
    val walkers: List<Walker>,
    val counts: Map<String, String> = emptyMap(),
    val weights: Map<String, String> = emptyMap(),
    val room: String = "",
    val bankWh: String = "0",
    val phoneWh: String = "",
    val mapHours: String = "2",
    val commHours: String = "1",
) {
    fun encode(): String = JSONObject().apply {
        put("walkers", JSONArray().apply {
            walkers.forEach { put(JSONArray().put(it.name).put(it.speed).put(it.limit).put(it.base)) }
        })
        put("room", room)
        put("counts", JSONObject(counts))
        put("weights", JSONObject(weights))
        put("bank", bankWh)
        put("phone", phoneWh)
        put("map", mapHours)
        put("comm", commHours)
    }.toString()

    companion object {
        const val KEY = "journey_pack_local_v1"
        const val MAX_MEMBERS = 16

        fun initial(input: JourneyInput, saved: String?): PartyProfile {
            val initial = PartyProfile(List(input.people.coerceIn(1, MAX_MEMBERS)) {
                Walker("", input.speedKmh, maxOf(12.0, input.packKg), input.packKg)
            })
            if (saved.isNullOrBlank()) return initial
            return runCatching {
                val obj = JSONObject(saved)
                fun fields(key: String): Map<String, String> {
                    val values = obj.getJSONObject(key)
                    return values.keys().asSequence().associateWith { values.getString(it) }
                }
                val members = obj.getJSONArray("walkers")
                require(members.length() in 1..MAX_MEMBERS)
                val savedGroup = List(members.length()) {
                    val row = members.getJSONArray(it)
                    Walker(row.getString(0), row.getDouble(1), row.getDouble(2), row.getDouble(3))
                }
                PartyProfile(
                    savedGroup, fields("counts"), fields("weights"), obj.optString("room"),
                    obj.getString("bank"), obj.getString("phone"), obj.getString("map"), obj.getString("comm"),
                )
            }.getOrDefault(initial)
        }
    }
}

internal data class PackedGroup(
    val input: JourneyInput,
    val loads: List<Assignment>,
    val filteredCount: Int,
)

internal fun packJourney(
    input: JourneyInput,
    walkers: List<Walker>,
    cargo: List<PackItem>,
    formula: SupplyFormula,
    departure: LocalDate,
    batteryHours: Double?,
): PackedGroup? {
    if (walkers.size !in 1..PartyProfile.MAX_MEMBERS || walkers.any { it.speed !in 0.5..12.0 }) return null
    val eligible = cargo.filter { PackItem.eligible(it.item, departure) }
    val loads = PartyLoads.distribute(walkers, eligible) ?: return null
    val water = eligible.filter { it.item.category == "식수" }
    val liters = water.mapNotNull { it.liters }.takeIf { it.size == water.size && it.isNotEmpty() }?.sum()
    val days = SupplyMath.categoryDays(
        eligible.map { it.item }, formula.copy(adults = walkers.size, children = 0, elderly = 0, infants = 0), departure,
    ).firstOrNull { it.first == "식량" }?.second
    val result = input.copy(
        people = walkers.size,
        speedKmh = walkers.minOf { it.speed },
        packKg = loads.maxOf { it.kg },
        waterL = if (cargo.none { it.item.category == "식수" }) input.waterL
            else liters?.times(formula.usableShare()),
        waterLPerDay = input.waterLPerDay / input.people.coerceAtLeast(1) * walkers.size,
        foodDays = if (cargo.none { it.item.category == "식량" })
            input.foodDays?.let { it * input.people / walkers.size } else days,
        batteryHours = batteryHours,
    )
    return PackedGroup(result, loads, cargo.size - eligible.size)
}
