package com.magicconch.survival.tools

/** Compares GPS L1 epochs only, keeping band/constellation changes out of the baseline. */
internal class GnssSignalWindow {
    enum class State { WARMING, STEADY, SIGNAL_DROP, GAIN_SIGNAL_DIVERGENCE }
    data class Epoch(val cn0: Double, val gain: Double?)
    private val history = ArrayDeque<Epoch>()
    private var reference: Epoch? = null
    private var alarm = State.WARMING
    private var recovery = 0

    fun afterGap() {
        history.clear()
        recovery = 0
        // Keep the pre-event reference: a silent interval is not evidence of recovery.
    }

    fun add(epoch: Epoch): State {
        val baseline = reference
        if (!epoch.cn0.isFinite()) return if (baseline != null) alarm else State.WARMING
        if (baseline != null) {
            val gain = epoch.gain
            val gainRecovered = alarm != State.GAIN_SIGNAL_DIVERGENCE ||
                (gain != null && baseline.gain != null && gain >= baseline.gain - 3)
            recovery = if (kotlin.math.abs(epoch.cn0 - baseline.cn0) <= 4 && gainRecovered) recovery + 1 else 0
            if (recovery < 10) return alarm
            reference = null
            afterGap()
        }
        history.addLast(epoch)
        if (history.size > 60) history.removeFirst()
        if (history.size < 60) return State.WARMING
        val previous = history.take(50)
        val recent = history.takeLast(10)
        val beforeCn0 = previous.map { it.cn0 }.average()
        val delta = recent.map { it.cn0 }.average() - beforeCn0
        val before = previous.mapNotNull { it.gain }.takeIf { it.size >= 40 }?.average()
        val after = recent.mapNotNull { it.gain }.takeIf { it.size >= 8 }?.average()
        alarm = when {
            delta < -8 -> State.SIGNAL_DROP
            delta > 8 && before != null && after != null && after < before - 5 -> State.GAIN_SIGNAL_DIVERGENCE
            else -> State.STEADY
        }
        if (alarm != State.STEADY) reference = Epoch(beforeCn0, before)
        return alarm
    }
}
