package com.magicconch.survival.journey

import com.magicconch.survival.tools.Supply
import com.magicconch.survival.tools.SupplyUnits
import java.time.LocalDate
import kotlin.math.floor

internal data class Walker(val name: String, val speed: Double, val limit: Double, val base: Double)

/** A unit is the quantity stored by Supply (e.g. one kg, one litre or one can). */
internal data class PackItem(val item: Supply, val kgPerUnit: Double) {
    val step: Double get() = when {
        item.pack > 0 && item.pack.isFinite() -> item.pack
        SupplyUnits.isMeasure(item.unit) -> 0.0
        else -> 1.0
    }
    val liters: Double? get() = if (item.category == "식수") SupplyUnits.convert(item.qty, item.unit, "L") else null

    companion object {
        fun defaultMass(item: Supply): Double? =
            SupplyUnits.convert(1.0, item.unit, "kg")
                ?: if (item.category == "식수") SupplyUnits.convert(1.0, item.unit, "L") else null

        fun eligible(supply: Supply, day: LocalDate): Boolean = supply.qty.isFinite() && supply.qty > 0 &&
            (supply.expiry.isBlank() || runCatching { !LocalDate.parse(supply.expiry.trim()).isBefore(day) }.getOrDefault(false))
    }
}

internal data class Assignment(val kg: Double, val items: List<Supply>)

/** Distribute sealed packs before loose weights. Never silently drop unassigned items. */
internal object PartyLoads {
    fun distribute(group: List<Walker>, cargo: List<PackItem>): List<Assignment>? {
        if (group.isEmpty() || group.any { it.limit <= 0 || it.base < 0 || it.base > it.limit ||
                !it.base.isFinite() || !it.limit.isFinite() }) return null
        val loads = group.map { it.base }.toDoubleArray()
        val items = group.map { mutableListOf<Supply>() }
        for (entry in cargo.sortedByDescending { it.step * it.kgPerUnit }) {
            val size = entry.kgPerUnit
            if (!size.isFinite() || size <= 0 || !entry.item.qty.isFinite() || entry.item.qty <= 0) return null
            var left = entry.item.qty
            val amounts = DoubleArray(group.size)
            // Pour divisible quantities in proportion to remaining capacity, preserving pack boundaries otherwise.
            fun divide(amount: Double): Boolean {
                val available = group.indices.sumOf { (group[it].limit - loads[it]).coerceAtLeast(0.0) }
                if (available <= 0.0 || amount * size > available + 1e-8) return false
                for (i in group.indices) {
                    val share = amount * ((group[i].limit - loads[i]).coerceAtLeast(0.0) / available)
                    amounts[i] += share
                    loads[i] += share * size
                }
                return true
            }
            if (entry.step > 0.0) {
                val full = floor(left / entry.step + 1e-9).toInt()
                if (full > 10_000) return null
                repeat(full) {
                    val weight = entry.step * size
                    val i = group.indices.filter { loads[it] + weight <= group[it].limit + 1e-8 }
                        .minByOrNull { (loads[it] + weight) / group[it].limit } ?: return null
                    amounts[i] += entry.step
                    loads[i] += weight
                    left -= entry.step
                }
            }
            if (left > 1e-8 && !divide(left)) return null
            for (i in group.indices) if (amounts[i] > 0) items[i] += entry.item.copy(qty = amounts[i])
        }
        return group.indices.map { Assignment(loads[it], items[it]) }
    }
}
