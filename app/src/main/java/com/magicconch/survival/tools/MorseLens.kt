package com.magicconch.survival.tools

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** 카메라2가 알려 준 렌즈 하나. [physicalId]가 있으면 논리 카메라 안의 물리 렌즈다. */
internal data class LensSpec(
    val cameraId: String,
    val physicalId: String?,
    val focalMm: Float,
    val sensorWidthMm: Float,
    val sensorHeightMm: Float,
)

internal enum class LensKind { ULTRA_WIDE, MAIN, TELE }

internal data class LensOption(
    val cameraId: String,
    val physicalId: String?,
    val kind: LensKind,
    /** 기본 렌즈를 1로 잡은 배율. */
    val zoom: Float,
)

internal data class FrameSize(val width: Int, val height: Int) {
    val area get() = width * height
}

internal data class StreamSizes(val preview: FrameSize, val analysis: FrameSize)

private const val FULL_FRAME_DIAGONAL_MM = 43.27f
private const val SAME_LENS_RATIO = 1.12f
private const val ULTRA_WIDE_BELOW = 0.8f
private const val TELE_FROM = 1.4f

private fun LensSpec.equivalentMm(): Float {
    val diagonal = sqrt(sensorWidthMm * sensorWidthMm + sensorHeightMm * sensorHeightMm)
    return if (diagonal > 0f) focalMm * FULL_FRAME_DIAGONAL_MM / diagonal else focalMm
}

/**
 * 화각이 같은 렌즈는 하나만 남기고 넓은 순으로 돌려준다.
 * 안드로이드는 번호가 가장 낮은 후면 카메라를 기본으로 정하므로 [specs]의 첫 항목을 일반 렌즈로 본다.
 * 직접 열 수 있는 카메라가 논리 카메라의 물리 스트림보다 잘 동작하므로 먼저 고른다.
 */
internal fun buildLensOptions(specs: List<LensSpec>): List<LensOption> {
    val main = specs.firstOrNull() ?: return emptyList()
    val mainMm = main.equivalentMm()
    val kept = ArrayList<LensSpec>()
    kept += main
    for (spec in specs.drop(1).sortedBy { if (it.physicalId == null) 0 else 1 }) {
        val mm = spec.equivalentMm()
        if (kept.none { val other = it.equivalentMm(); maxOf(mm, other) / minOf(mm, other) < SAME_LENS_RATIO }) kept += spec
    }
    return kept.sortedBy { it.equivalentMm() }.map { spec ->
        val zoom = spec.equivalentMm() / mainMm
        val kind = when {
            zoom < ULTRA_WIDE_BELOW -> LensKind.ULTRA_WIDE
            zoom >= TELE_FROM -> LensKind.TELE
            else -> LensKind.MAIN
        }
        LensOption(spec.cameraId, spec.physicalId, kind, zoom)
    }
}

/**
 * 지금 배율([magnification], 일반 렌즈를 1로 잡은 값)에서 렌즈 단추 가운데 켜 보일 것.
 * 여러 렌즈를 묶은 논리 카메라는 줌을 올리고 내리면 기기가 스스로 렌즈를 바꾸므로, 카메라 앱처럼 배율이 넘어선 가장 긴 렌즈를 고른다.
 * [zooms] 는 렌즈 단추의 배율로, 넓은 것부터 늘어서 있다.
 */
internal fun activeLensIndex(zooms: List<Float>, magnification: Float): Int =
    zooms.indices.lastOrNull { zooms[it] <= magnification * 1.01f } ?: 0

/** 1x, 0.6x, 2.5x처럼 짧게 적는다. */
internal fun zoomLabel(zoom: Float): String {
    val tenths = (zoom * 10).roundToInt()
    return if (tenths % 10 == 0) "${tenths / 10}x" else String.format(Locale.US, "%.1fx", tenths / 10f)
}

private const val MAX_ANALYSIS_WIDTH = 1280
private const val MAX_ANALYSIS_HEIGHT = 960
private const val MAX_PREVIEW_WIDTH = 1920
private const val MAX_PREVIEW_HEIGHT = 1080
private const val MIN_ANALYSIS_WIDTH = 320

/** MorseLightCrypt가 분석에 쓰는 크기. [LightMeter]의 칸과 움직임 기준이 이 크기에 맞춰져 있다. */
private const val TARGET_ANALYSIS_AREA = 640 * 480

/**
 * 분석과 미리보기의 화면비가 같아야 미리보기에 그린 가운데 네모가 실제로 재는 범위와 맞는다.
 * 모든 기기가 보장하는 크기(미리보기 크기 이하) 안에서 4:3, 16:9 순으로 고르고, 없으면 같은 비율 아무거나 쓴다.
 * 분석은 MorseLightCrypt처럼 640×480에 가장 가까운 크기다. 그 이상에서 가장 작은 것, 없으면 그 이하에서 가장 큰 것이다.
 */
internal fun pickStreamSizes(preview: List<FrameSize>, yuv: List<FrameSize>): StreamSizes? {
    fun sameRatio(a: FrameSize, b: FrameSize) = abs(a.width * b.height - b.width * a.height) <= a.height * b.height / 100
    fun best(sizes: List<FrameSize>, ratio: FrameSize, maxW: Int, maxH: Int) =
        sizes.filter { sameRatio(it, ratio) && it.width <= maxW && it.height <= maxH }.maxByOrNull { it.area }

    val usableYuv = yuv.filter { it.width in MIN_ANALYSIS_WIDTH..MAX_ANALYSIS_WIDTH && it.height <= MAX_ANALYSIS_HEIGHT }
    val ratios = listOf(FrameSize(4, 3), FrameSize(16, 9)) + usableYuv.sortedByDescending { it.area }
    for (ratio in ratios) {
        val same = usableYuv.filter { sameRatio(it, ratio) }
        val analysis = same.filter { it.area >= TARGET_ANALYSIS_AREA }.minByOrNull { it.area }
            ?: same.maxByOrNull { it.area } ?: continue
        val shown = best(preview, ratio, MAX_PREVIEW_WIDTH, MAX_PREVIEW_HEIGHT) ?: continue
        return StreamSizes(shown, analysis)
    }
    return null
}

/** 30fps를 넘으면 빛이 부족해지고, 낮으면 짧은 점을 놓친다. 30을 고정으로 낼 수 있으면 그 범위를 고른다. */
internal fun pickFpsRange(ranges: List<Pair<Int, Int>>): Pair<Int, Int>? =
    ranges.filter { it.second == 30 }.maxByOrNull { it.first }
        ?: ranges.filter { it.second < 30 }.maxByOrNull { it.second * 100 + it.first }
        ?: ranges.minByOrNull { it.second * 100 - it.first }
