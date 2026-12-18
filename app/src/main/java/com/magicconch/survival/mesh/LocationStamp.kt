package com.magicconch.survival.mesh

import java.time.Instant
import kotlin.math.roundToInt

/** Older clients can read the same timestamp in the existing location message text. */
internal data class LocationStamp(val measuredAt: Long, val accuracyMeters: Int?) {
    fun wireText(): String = "Location · ${Instant.ofEpochMilli(measuredAt)} · ${accuracyMeters?.let { "±$it m" } ?: "—"}"

    companion object {
        const val FRESH_MS = 60_000L
        private val pattern = Regex("""Location · (\S{1,32}) · (?:±([0-9]{1,7}) m|—)""")

        fun fromAge(now: Long, age: Long, accuracy: Float): LocationStamp = LocationStamp(
            measuredAt = now - age.coerceIn(0, now),
            accuracyMeters = accuracy.takeIf { it.isFinite() && it > 0 && it < 10_000_000 }?.roundToInt()?.coerceAtLeast(1),
        )

        fun read(text: String): LocationStamp? {
            val match = pattern.matchEntire(text) ?: return null
            val time = runCatching { Instant.parse(match.groupValues[1]).toEpochMilli() }.getOrNull() ?: return null
            return LocationStamp(time, match.groupValues[2].toIntOrNull()?.takeIf { it > 0 })
        }
    }
}
