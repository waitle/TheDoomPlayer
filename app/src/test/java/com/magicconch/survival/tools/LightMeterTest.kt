package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * MorseLightCrypt의 LightMeterTest를 옮긴 것에 카메라 프레임을 직접 재는 확인을 더했다.
 * 원본: https://github.com/javimentallab/MorseLightCrypt, Copyright (c) 2026 javimentallab, MIT License.
 */
class LightMeterTest {

    /**
     * 네모의 절반은 하얗게 포화된 모니터이고 나머지는 어두운 잡음이다. 약한 등이 그 2 %를 덮고 켜지면 40에서 70이 된다.
     * 가장 밝은 픽셀을 재면 매 프레임 255다. 등을 따라가야 한다.
     */
    @Test
    fun followsADimLampNextToABrightScreen() {
        val n = 3600
        val lamp = 0 until 72
        val screen = 1800 until n
        val random = Random(5)
        val meter = LightMeter()

        fun frame(lit: Boolean) = IntArray(n) { i ->
            when (i) {
                in lamp -> (if (lit) 70 else 40) + random.nextInt(-3, 4)
                in screen -> 255
                else -> 20 + random.nextInt(-4, 5)
            }
        }

        // 몇 번 깜빡여 등의 칸이 드러나게 한다.
        repeat(6) {
            repeat(5) { meter.update(frame(true)) }
            repeat(5) { meter.update(frame(false)) }
        }
        val on = (1..5).map { meter.update(frame(true)).level }.average()
        val off = (1..5).map { meter.update(frame(false)).level }.average()
        assertTrue("on=$on off=$off", on > 60 && off < 50 && on - off > 20)
    }

    @Test
    fun steadySceneGivesASteadyLevel() {
        val random = Random(9)
        val meter = LightMeter()
        val levels = (1..200).map {
            meter.update(IntArray(2000) { i -> if (i < 500) 255 else 30 + random.nextInt(-4, 5) }).level
        }.drop(30)
        assertTrue("spread ${levels.max() - levels.min()}", levels.max() - levels.min() < 20)
    }

    /**
     * 밝은 등이 방을 밝힌다. 칸의 60 %가 크게 밝아지고 카메라의 톤 보정이 12 %를 조금 어둡게 한다.
     * 한쪽으로 치우쳐 움직임이 아니다. 문구의 첫 깜빡임을 버리지 않는다.
     */
    @Test
    fun roomLightingUpWithToneMappingIsNotMotion() {
        val meter = LightMeter()
        val dark = IntArray(1000) { 60 }
        val lit = IntArray(1000) { i ->
            when {
                i < 600 -> 200
                i < 720 -> 20
                else -> 60
            }
        }
        repeat(5) {
            assertTrue(meter.update(dark).steady)
            assertTrue(meter.update(lit).steady)
        }
    }

    /** 네모 전체를 밝히는 등은 모든 픽셀을 한꺼번에 밝힌다. 움직임이 아니다. */
    @Test
    fun aLampLightingTheRoomIsNotMotion() {
        val meter = LightMeter()
        val dark = IntArray(2000) { 20 + it % 7 }
        val lit = IntArray(2000) { 150 + it % 7 }
        repeat(10) {
            assertTrue(meter.update(dark).steady)
            assertTrue(meter.update(lit).steady)
        }
    }

    /**
     * 휴대폰을 돌릴 때의 경계처럼 옆으로 미끄러지는 줄무늬: 어떤 픽셀은 밝아지고 어떤 픽셀은 어두워진다.
     * 움직임이고, 한동안 가만히 있어야 다시 읽는다.
     */
    @Test
    fun slidingEdgesAreMotion() {
        val meter = LightMeter()
        fun stripes(shift: Int) = IntArray(2000) { i -> if ((i + shift) / 10 % 2 == 0) 200 else 30 }

        repeat(5) { assertTrue(meter.update(stripes(0)).steady) }
        assertFalse(meter.update(stripes(5)).steady)
        assertFalse(meter.update(stripes(10)).steady)
        val afterwards = (1..30).map { meter.update(stripes(10)).steady }
        assertFalse(afterwards.first())
        assertTrue(afterwards.last())
    }

    /**
     * 손 떨림: 등이 깜빡이는 동안 경계의 칸 몇 개(프레임마다 4 %씩)가 양쪽으로 오간다.
     * 받아들인다. 읽기는 이어지고 떨림으로 알리며 여전히 등을 따라간다.
     */
    @Test
    fun aShakyHandIsToleratedAndTheLampStillRead() {
        val n = 900
        val lamp = 0 until 6
        val edges = 100 until 172
        val meter = LightMeter()
        var frame = 0
        fun blocks(lit: Boolean) = IntArray(n) { i ->
            when (i) {
                in lamp -> if (lit) 220 else 30
                // 경계 칸의 절반은 밝아지고 절반은 어두워지며 번갈아 바뀐다.
                in edges -> if ((i + frame) % 2 == 0) 120 else 60
                else -> 40
            }
        }.also { frame++ }

        val readings = (1..20).flatMap { listOf(true, true, true, false, false, false) }
            .map { lit -> lit to meter.update(blocks(lit)) }
            .drop(12)
        assertTrue(readings.all { it.second.steady })
        assertTrue(readings.all { it.second.shaky })
        val on = readings.filter { it.first }.map { it.second.level }.average()
        val off = readings.filter { !it.first }.map { it.second.level }.average()
        assertTrue("on=$on off=$off", on - off > 100)
    }

    // 아래는 이 앱이 더한 것이다. 카메라가 준 밝기 프레임을 그대로 잰다.

    /**
     * 장면 좌표(0..1)로 그린 프레임. 모니터가 네모의 왼쪽을 하얗게 채우고, 작은 등이 네모 안 오른쪽에서 깜빡인다.
     * [lampX]를 바꾸면 등을 네모 밖으로 옮길 수 있다.
     */
    private fun scene(width: Int, height: Int, lit: Boolean, lampX: Float = 0.58f, lampY: Float = 0.5f): ByteArray {
        val out = ByteArray(width * height)
        val radius = 0.025f * height
        for (y in 0 until height) {
            for (x in 0 until width) {
                val u = x / width.toFloat()
                val dx = x - lampX * width
                val dy = y - lampY * height
                val v = when {
                    dx * dx + dy * dy <= radius * radius -> if (lit) 210 else 45
                    u in 0.36f..0.46f -> 255
                    else -> 30
                }
                out[y * width + x] = v.toByte()
            }
        }
        return out
    }

    /** 네모 밖에서 깜빡이는 것은 재지 않는다. 등을 네모 밖 왼쪽 위로 옮긴다. */
    @Test
    fun aLightOutsideTheSquareIsNotMeasured() {
        val meter = LightMeter()
        val levels = (1..60).map { i ->
            meter.measure(scene(640, 480, lit = i / 5 % 2 == 0, lampX = 0.08f, lampY = 0.1f), 640, 480).level
        }
        assertEquals(levels.first(), levels.max(), 0.01f)
        assertEquals(levels.first(), levels.min(), 0.01f)
    }

    /**
     * 짧은 변이 1080이나 288처럼 480이 아니어도 네모가 프레임 안에 머물고(벗어나면 배열 밖을 읽어 멈춘다)
     * 그 안의 등을 따라간다.
     */
    @Test
    fun readsTheLampAtCommonFrameSizes() {
        for ((w, h) in listOf(1440 to 1080, 1920 to 1080, 352 to 288, 1280 to 720)) {
            val meter = LightMeter()
            val readings = (1..8).flatMap { listOf(true, true, true, true, true, false, false, false, false, false) }
                .map { lit -> lit to meter.measure(scene(w, h, lit), w, h).level }
                .drop(20)
            val on = readings.filter { it.first }.map { it.second }.average()
            val off = readings.filter { !it.first }.map { it.second }.average()
            assertTrue("$w×$h on=$on off=$off", on - off > 100)
        }
    }
}
