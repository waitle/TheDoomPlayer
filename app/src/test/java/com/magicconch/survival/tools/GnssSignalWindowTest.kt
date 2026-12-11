package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Test

class GnssSignalWindowTest {
    private fun feed(last: GnssSignalWindow.Epoch): GnssSignalWindow.State {
        val detector = GnssSignalWindow()
        repeat(50) { assertEquals(GnssSignalWindow.State.WARMING, detector.add(GnssSignalWindow.Epoch(35.0, 10.0))) }
        repeat(9) { detector.add(last) }
        return detector.add(last)
    }

    @Test fun weakSignalWithoutGain() =
        assertEquals(GnssSignalWindow.State.SIGNAL_DROP, feed(GnssSignalWindow.Epoch(20.0, null)))

    @Test fun strongerSignalRequiresGainDrop() {
        assertEquals(GnssSignalWindow.State.STEADY, feed(GnssSignalWindow.Epoch(48.0, null)))
        assertEquals(GnssSignalWindow.State.GAIN_SIGNAL_DIVERGENCE, feed(GnssSignalWindow.Epoch(48.0, -1.0)))
    }
    @Test fun sustainedDropIsNotAStableReferenceEvenAfterAGap() {
        val window = GnssSignalWindow()
        val clear = GnssSignalWindow.Epoch(36.0, null)
        val weak = GnssSignalWindow.Epoch(14.0, null)
        repeat(60) { window.add(clear) }
        repeat(10) { window.add(weak) }
        window.afterGap()
        repeat(200) { assertEquals(GnssSignalWindow.State.SIGNAL_DROP, window.add(weak)) }
        repeat(9) { assertEquals(GnssSignalWindow.State.SIGNAL_DROP, window.add(clear)) }
        assertEquals(GnssSignalWindow.State.WARMING, window.add(clear))
        repeat(59) { window.add(clear) }
        assertEquals(GnssSignalWindow.State.STEADY, window.add(clear))
    }
}
