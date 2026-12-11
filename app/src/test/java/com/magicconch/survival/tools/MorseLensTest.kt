package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MorseLensTest {
    private fun spec(id: String, focal: Float, w: Float = 7f, h: Float = 5.25f, physical: String? = null) =
        LensSpec(id, physical, focal, w, h)

    @Test
    fun separateCamerasBecomeWideMainAndTele() {
        val options = buildLensOptions(
            listOf(
                spec("0", 6f),
                spec("2", 2.4f),
                spec("3", 18f),
            ),
        )
        assertEquals(listOf("2", "0", "3"), options.map { it.cameraId })
        assertEquals(listOf(LensKind.ULTRA_WIDE, LensKind.MAIN, LensKind.TELE), options.map { it.kind })
        assertEquals(listOf("0.4x", "1x", "3x"), options.map { zoomLabel(it.zoom) })
    }

    @Test
    fun physicalLensesOfALogicalCameraAreOffered() {
        val options = buildLensOptions(
            listOf(
                spec("0", 6f),
                spec("0", 2.4f, physical = "5"),
                spec("0", 6f, physical = "6"),
                spec("0", 30f, physical = "7"),
            ),
        )
        assertEquals(listOf("5", null, "7"), options.map { it.physicalId })
        assertEquals(listOf(LensKind.ULTRA_WIDE, LensKind.MAIN, LensKind.TELE), options.map { it.kind })
    }

    @Test
    fun directCameraWinsOverTheSameLensAsPhysicalStream() {
        val options = buildLensOptions(
            listOf(
                spec("0", 6f),
                spec("0", 18f, physical = "4"),
                spec("4", 18f),
            ),
        )
        val tele = options.single { it.kind == LensKind.TELE }
        assertEquals("4", tele.cameraId)
        assertNull(tele.physicalId)
    }

    @Test
    fun zoomComparesFieldOfViewNotRawFocalLength() {
        // 초점 거리는 3배지만 센서가 3배 작아 화각은 같다. 망원이 아니다.
        val options = buildLensOptions(listOf(spec("0", 3f, 9f, 6f), spec("2", 9f, 27f, 18f)))
        assertEquals(1, options.size)
    }

    @Test
    fun noBackCameraMeansNoLens() {
        assertEquals(emptyList<LensOption>(), buildLensOptions(emptyList()))
    }

    @Test
    fun labelsAreShort() {
        assertEquals("1x", zoomLabel(1.02f))
        assertEquals("0.6x", zoomLabel(0.57f))
        assertEquals("2.5x", zoomLabel(2.5f))
    }

    @Test
    fun streamsShareOneAspectRatioWithinGuaranteedSizes() {
        val sizes = pickStreamSizes(
            preview = listOf(FrameSize(4032, 3024), FrameSize(1920, 1080), FrameSize(1440, 1080), FrameSize(1280, 720)),
            yuv = listOf(FrameSize(4032, 3024), FrameSize(1920, 1080), FrameSize(1280, 960), FrameSize(1280, 720), FrameSize(640, 480)),
        )
        assertEquals(StreamSizes(FrameSize(1440, 1080), FrameSize(640, 480)), sizes)
    }

    @Test
    fun fallsBackToWidescreenWhenNoFourByThree() {
        val sizes = pickStreamSizes(
            preview = listOf(FrameSize(1920, 1080), FrameSize(1280, 720)),
            yuv = listOf(FrameSize(1280, 720), FrameSize(640, 360)),
        )
        assertEquals(StreamSizes(FrameSize(1920, 1080), FrameSize(1280, 720)), sizes)
    }

    @Test
    fun noMatchingRatioMeansNoStreams() {
        assertNull(pickStreamSizes(listOf(FrameSize(1920, 1080)), listOf(FrameSize(640, 480))))
    }

    @Test
    fun prefersAFixedThirtyFps() {
        assertEquals(30 to 30, pickFpsRange(listOf(15 to 30, 30 to 30, 7 to 30, 15 to 15, 60 to 60)))
        assertEquals(15 to 30, pickFpsRange(listOf(7 to 30, 15 to 30, 15 to 60)))
        assertEquals(24 to 24, pickFpsRange(listOf(15 to 15, 24 to 24, 60 to 60)))
        assertEquals(60 to 60, pickFpsRange(listOf(60 to 60)))
        assertNull(pickFpsRange(emptyList()))
    }

    @Test
    fun lensButtonFollowsZoom() {
        val zooms = listOf(0.6f, 1f, 3f)
        assertEquals(1, activeLensIndex(zooms, 1f))
        assertEquals(1, activeLensIndex(zooms, 2.9f))
        // 논리 카메라가 줌 3배에서 망원으로 넘어가면 망원 단추가 켜진다.
        assertEquals(2, activeLensIndex(zooms, 3f))
        assertEquals(2, activeLensIndex(zooms, 8f))
        assertEquals(0, activeLensIndex(zooms, 0.6f))
        assertEquals(0, activeLensIndex(zooms, 0.8f))
        // 가장 넓은 렌즈보다 더 넓게 잡혀도 맨 앞 단추를 켠다.
        assertEquals(0, activeLensIndex(zooms, 0.5f))
    }
}
