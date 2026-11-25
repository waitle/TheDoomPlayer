package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class ToolMenuTest {
    private val all = listOf("a", "b", "c")

    @Test
    fun emptySavedOrderUsesDefault() = assertEquals(all, ToolMenu.ordered(emptyList(), all))

    @Test
    fun savedOrderDropsRemovedAndAppendsNewTools() =
        assertEquals(listOf("c", "a", "b"), ToolMenu.ordered(listOf("c", "gone", "a", "c"), all))

    @Test
    fun homeToolsFollowOrderAndSkipHiddenAndThoseAlreadyOnHome() {
        val order = listOf("tool/sos", "tool/timer", "tool/radio", "tool/beacon", "tool/mesh", "tool/diary", "tool/cpr", "tool/games", "tool/compass")
        assertEquals(listOf("tool/timer", "tool/cpr", "tool/games", "tool/compass"), ToolMenu.forHome(order, setOf("tool/radio")))
    }

    @Test
    fun homeToolsCanBeFewerThanFour() {
        assertEquals(listOf("tool/radio"), ToolMenu.forHome(listOf("tool/sos", "tool/radio"), emptySet()))
        assertEquals(emptyList<String>(), ToolMenu.forHome(listOf("tool/radio"), setOf("tool/radio")))
    }

    @Test
    fun moveSwapsNeighboursAndStopsAtEnds() {
        assertEquals(listOf("b", "a", "c"), ToolMenu.move(all, "b", -1))
        assertEquals(listOf("a", "c", "b"), ToolMenu.move(all, "b", 1))
        assertEquals(all, ToolMenu.move(all, "a", -1))
        assertEquals(all, ToolMenu.move(all, "c", 1))
        assertEquals(all, ToolMenu.move(all, "gone", 1))
    }
}

class CompassMathTest {
    private fun rad(deg: Double) = Math.toRadians(deg)

    /** 방위 [az]를 향해 위쪽을 [pitch]만큼 든 폰의 기기→동·북·위 행렬. */
    private fun matrix(az: Double, pitch: Double): FloatArray {
        val forwardE = sin(rad(az))
        val forwardN = cos(rad(az))
        val rightE = cos(rad(az))
        val rightN = -sin(rad(az))
        val yE = forwardE * cos(rad(pitch)); val yN = forwardN * cos(rad(pitch)); val yU = sin(rad(pitch))
        val zE = -forwardE * sin(rad(pitch)); val zN = -forwardN * sin(rad(pitch)); val zU = cos(rad(pitch))
        return floatArrayOf(
            rightE.toFloat(), yE.toFloat(), zE.toFloat(),
            rightN.toFloat(), yN.toFloat(), zN.toFloat(),
            0f, yU.toFloat(), zU.toFloat(),
        )
    }

    @Test
    fun headingStaysCorrectFromFlatToUpright() {
        for (az in listOf(0.0, 45.0, 135.0, 270.0)) {
            for (pitch in listOf(0.0, 30.0, 60.0, 85.0, 90.0, 110.0)) {
                assertEquals("az=$az pitch=$pitch", az.toFloat(), CompassMath.heading(matrix(az, pitch))!!, 0.01f)
            }
        }
    }

    @Test
    fun screenFacingGroundHasNoHeading() = assertNull(CompassMath.heading(matrix(10.0, 135.0)))

    @Test
    fun diffTakesShortestWayAcrossNorth() {
        assertEquals(20f, CompassMath.diff(10f, 350f), 0.001f)
        assertEquals(-20f, CompassMath.diff(350f, 10f), 0.001f)
    }
}

class CompassFilterTest {
    private fun run(f: CompassFilter, fused: Float, mag: Float, field: Float, accuracy: Int, seconds: Int, fusedAccuracy: Float? = null) {
        repeat(seconds * 50) { i ->
            f.onFused(fused, fusedAccuracy)
            f.onMagnetic(mag, field, accuracy, 1_000L + clock + i * 20L)
        }
        clock += seconds * 1000L
    }

    private var clock = 0L

    @Test
    fun driftedFusedHeadingIsPulledToTrustedMagnetometer() {
        val f = CompassFilter()
        run(f, fused = 100f, mag = 140f, field = 50f, accuracy = 3, seconds = 1)
        f.onMagnetic(140f, 50f, 3, 1_000L + clock + 20L) // 경고는 차이가 1초 이어진 뒤에 뜬다.
        assertEquals(CompassQuality.CORRECTING, f.quality)
        run(f, fused = 100f, mag = 140f, field = 50f, accuracy = 3, seconds = 40)
        assertEquals(140f, f.heading!!, 2f)
        assertEquals(CompassQuality.GOOD, f.quality)
    }

    @Test
    fun turningThePhoneIsNotMistakenForDrift() {
        val f = CompassFilter()
        var fusedLag = 0f
        repeat(500) { i ->
            val truth = i * 1.2f // 초당 60도
            f.onFused(truth, null)
            f.onMagnetic(truth, 50f, 3, 1_000L + i * 20L)
            fusedLag = CompassMath.diff(truth, f.heading!!)
            assertEquals("tick=$i", CompassQuality.GOOD, f.quality)
        }
        assertEquals(0f, fusedLag, 12f) // 평균으로 생기는 지연만 남고 보정값이 밀리지 않는다.
    }

    @Test
    fun abnormalFieldWarnsAndFreezesCorrection() {
        val f = CompassFilter()
        run(f, fused = 100f, mag = 200f, field = 150f, accuracy = 3, seconds = 5)
        assertEquals(CompassQuality.DISTURBED, f.quality)
        assertEquals(100f, f.heading!!, 0.5f)
    }

    @Test
    fun expectedFieldFromLocationTightensTheRange() {
        val f = CompassFilter()
        f.expectedFieldUt = 50f
        run(f, fused = 100f, mag = 100f, field = 25f, accuracy = 3, seconds = 2) // 지구 전체 범위 안이지만 이 위치에서는 비정상이다.
        assertEquals(CompassQuality.DISTURBED, f.quality)
    }

    @Test
    fun uncalibratedSensorAsksForFigureEight() {
        val f = CompassFilter()
        run(f, fused = 100f, mag = 140f, field = 50f, accuracy = 1, seconds = 2)
        assertEquals(CompassQuality.LOW, f.quality)
        assertEquals(100f, f.heading!!, 0.5f)
    }

    @Test
    fun largeFusedErrorEstimateAlsoWarns() {
        val f = CompassFilter()
        run(f, fused = 100f, mag = 100f, field = 50f, accuracy = 3, seconds = 2, fusedAccuracy = 45f)
        assertEquals(CompassQuality.LOW, f.quality)
    }

    @Test
    fun briefSpikeDoesNotFlashAWarning() {
        val f = CompassFilter()
        run(f, fused = 100f, mag = 100f, field = 50f, accuracy = 3, seconds = 2)
        f.onMagnetic(100f, 150f, 3, 1_000L + clock)
        f.onMagnetic(100f, 150f, 3, 1_000L + clock + 200)
        f.onMagnetic(100f, 50f, 3, 1_000L + clock + 400)
        assertEquals(CompassQuality.GOOD, f.quality)
    }

    @Test
    fun worksWithoutFusedSensor() {
        val f = CompassFilter()
        repeat(100) { i -> f.onMagnetic(30f, 50f, 3, 1_000L + i * 20L) }
        assertEquals(30f, f.heading!!, 0.5f)
    }
}
