package com.magicconch.survival.power

import com.magicconch.survival.beacon.BatteryState

/** A fixed deadline survives app restarts. The allowed hourly drain is recomputed after charging. */
internal data class BatteryTarget(val hours: Int, val until: Long) {
    fun encode() = "$hours,$until"

    fun budget(now: Long, battery: BatteryState): BatteryBudget? {
        if (hours !in choices || until <= now || until > now + hours * HOUR_MS) return null
        val remainingMs = until - now
        val allowance = battery.percent.takeIf { it in 0..100 }?.let { it * HOUR_MS.toDouble() / remainingMs }
        // Compare with the normal-use estimate so a better saver estimate cannot turn itself off.
        val normal = battery.normalMinutes
        val save = !battery.charging && (normal == null || normal * 60_000L < remainingMs)
        return BatteryBudget(this, allowance, save)
    }

    companion object {
        const val HOUR_MS = 3_600_000L
        val choices = listOf(24, 48, 72)

        fun decode(raw: String?, now: Long): BatteryTarget? {
            val fields = raw?.split(',') ?: return null
            if (fields.size != 2) return null
            val hours = fields[0].toIntOrNull()?.takeIf { it in choices } ?: return null
            val until = fields[1].toLongOrNull() ?: return null
            return BatteryTarget(hours, until).takeIf { until > now && until <= now + hours * HOUR_MS }
        }
    }
}

internal data class BatteryBudget(val target: BatteryTarget, val percentPerHour: Double?, val save: Boolean)
