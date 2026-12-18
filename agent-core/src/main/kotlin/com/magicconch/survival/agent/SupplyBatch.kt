package com.magicconch.survival.agent

/** A lot's potential duration, before applying a shared expiry deadline. */
data class SupplyBatch(val days: Double?, val daysToExpiry: Int?) {
    data class Total(val days: Double?, val limited: Int, val expired: Int)

    companion object {
        /** Use earlier lots first. A printed expiry date includes that day. */
        fun total(batches: List<SupplyBatch>): Total {
            var days: Double? = null
            var limited = 0
            var expired = 0
            for (batch in batches.sortedBy { it.daysToExpiry ?: Int.MAX_VALUE }) {
                val deadline = batch.daysToExpiry
                if (deadline != null && deadline < 0) {
                    expired++
                    continue
                }
                val duration = batch.days?.takeIf { it.isFinite() && it >= 0 } ?: continue
                val end = (days ?: 0.0) + duration
                val limit = deadline?.let { it + 1.0 } ?: Double.POSITIVE_INFINITY
                if (end > limit) limited++
                days = minOf(end, limit)
            }
            return Total(days?.takeIf(Double::isFinite), limited, expired)
        }
    }
}
