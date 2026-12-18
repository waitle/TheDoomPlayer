package com.magicconch.survival.beacon

internal enum class BatteryUse { SCREEN_OFF, SCREEN_ON, SAVER }

internal data class BatteryEstimate(val minutes: Int, val samples: Int, val drainPctPerHour: Double)

/** Learns from whole one-percent discharge intervals spent in a single mode. */
internal class BatteryUsage {
    private data class Sample(val mode: BatteryUse, val at: Long, val ms: Long)
    private data class Boundary(val mode: BatteryUse, val pct: Int, val elapsed: Long)

    private val samples = mutableListOf<Sample>()
    private var mode: BatteryUse? = null
    private var previousPercent: Int? = null
    private var boundary: Boundary? = null

    fun add(mode: BatteryUse, pct: Int, charging: Boolean, elapsed: Long, wall: Long): Boolean {
        if (this.mode != mode || charging || pct !in 1..100) {
            this.mode = mode
            previousPercent = if (!charging && pct in 1..100) pct else null
            boundary = null
            return false
        }
        val previous = previousPercent
        if (previous == pct) return false
        previousPercent = pct
        val first = boundary
        boundary = if (previous == pct + 1) Boundary(mode, pct, elapsed) else null
        if (first == null || boundary == null || first.pct != pct + 1) return false
        val duration = elapsed - first.elapsed
        if (duration !in MIN_INTERVAL..MAX_INTERVAL) return false
        samples.removeAll { it.at !in (wall - MAX_AGE)..wall }
        samples.add(Sample(mode, wall, duration))
        while (samples.count { it.mode == mode } > MAX_SAMPLES) samples.removeAt(samples.indexOfFirst { it.mode == mode })
        return true
    }

    fun estimates(pct: Int, wall: Long): Map<BatteryUse, BatteryEstimate> {
        if (pct !in 1..100) return emptyMap()
        return BatteryUse.entries.mapNotNull { mode ->
            val recent = samples.filter { it.mode == mode && it.at in (wall - MAX_AGE)..wall }.sortedBy { it.ms }
            if (recent.size < MIN_SAMPLES || recent.sumOf { it.ms } < MIN_TOTAL) return@mapNotNull null
            val median = recent[recent.size / 2].ms
            val minutes = (median * pct / 60_000L).toInt().coerceIn(1, BatteryEstimator.MAX_MINUTES)
            mode to BatteryEstimate(minutes, recent.size, 3_600_000.0 / median)
        }.toMap()
    }

    fun restore(value: String?) {
        samples.clear()
        value.orEmpty().lineSequence().take(MAX_SAMPLES * BatteryUse.entries.size).forEach {
            val fields = it.split(',')
            if (fields.size != 3) return@forEach
            val mode = BatteryUse.entries.find { m -> m.name == fields[0] } ?: return@forEach
            val at = fields[1].toLongOrNull() ?: return@forEach
            val ms = fields[2].toLongOrNull()?.takeIf { n -> n in MIN_INTERVAL..MAX_INTERVAL } ?: return@forEach
            samples.add(Sample(mode, at, ms))
        }
    }

    fun dump() = samples.joinToString("\n") { "${it.mode.name},${it.at},${it.ms}" }

    private companion object {
        const val MIN_INTERVAL = 60_000L
        const val MAX_INTERVAL = 6 * 60 * 60_000L
        const val MIN_TOTAL = 15 * 60_000L
        const val MIN_SAMPLES = 3
        const val MAX_SAMPLES = 24
        const val MAX_AGE = 14 * 24 * 60 * 60_000L
    }
}
