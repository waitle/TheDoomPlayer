/*
 * MorseLightCrypt(https://github.com/javimentallab/MorseLightCrypt)의 불빛 수신 방식을 옮겨 이 앱에 맞춘 것이다.
 * Copyright (c) 2026 javimentallab. MIT License. 라이선스 전문은 MorseDecoder.kt 머리말에 있다.
 */
package com.magicconch.survival.tools

import kotlin.math.max
import kotlin.math.min

/** 재는 네모의 한 변. 프레임 짧은 변에 대한 비율이다. */
internal const val ROI_FRACTION = 0.5f

/** 네모를 자르는 칸의 한 변. 카메라 픽셀이다. */
private const val BLOCK = 8

/**
 * 프레임 가운데 네모 안에서 깜빡이는 것의 밝기.
 *
 * 네모를 칸으로 자르고 칸마다 평균 밝기를 따라간다. 픽셀이 아니라 칸을 보므로 손에 든 휴대폰도 된다. 몇 픽셀 떨려도
 * 칸의 평균은 거의 그대로이고, 불빛이 켜지면 그 칸은 크게 바뀐다.
 *
 * 가장 밝은 칸을 찾지 않는다. 네모 안의 켜진 모니터나 창문이 약한 불빛보다 밝아 그것을 가리기 때문이다. 대신 칸마다 최근에
 * 본 가장 어두운 값과 가장 밝은 값을 기억해 두고, 가장 크게 오가는 칸의 절반 이상 오가는 칸들만 잰다. 깜빡이는 불빛은
 * 오가지만 아무리 밝아도 가만히 있는 화면은 오가지 않고, 손에 흔들린 경계는 불빛보다 훨씬 덜 오간다.
 *
 * 어느 칸도 뚜렷이([minSwing]) 오가지 않으면 따라갈 불빛이 없으므로 네모 전체의 평균을 돌려준다. 이 값은 흔들리지 않는다.
 *
 * 칸의 기억은 수십 초에 걸쳐 천천히 흐려진다. 문구 사이에 쉬어도 불빛이 어디 있었는지 잊지 않는다.
 *
 * 휴대폰이 움직이는 것과 불빛이 깜빡이는 것도 가른다. 불빛이 바뀌면 그 빛이 닿는 칸들이 함께 밝아지거나 함께 어두워진다.
 * 휴대폰이 움직이면 경계가 네모를 미끄러져 같은 프레임에서 어떤 칸은 밝아지고 어떤 칸은 어두워진다. 조금이면 손으로 든
 * 것이라 받아들이고 [Reading.shaky]로만 알린다. 많으면 휴대폰을 옮기는 것이라 읽기를 멈추고, 기억을 지우고, 잠시 가만히
 * 있을 때까지 멈춘 채로 둔다.
 *
 * 스레드에 안전하지 않다. 카메라 분석 스레드에서만 쓴다.
 */
internal class LightMeter(
    private val roiFraction: Float = ROI_FRACTION,
    /** 칸의 기억이 프레임마다 흐려지는 정도. */
    private val drift: Float = 0.003f,
    /** 이보다 덜 오가는 칸은 센서 잡음일 뿐이다. */
    private val minSwing: Int = 24,
    /** 프레임 사이 이만큼 바뀐 칸을 움직인 칸으로 센다. */
    private val motionStep: Int = 24,
    /** 밝아지는 칸과 어두워지는 칸이 함께 이만큼이면 손이 떨리는 것이다. */
    private val shakeShare: Float = 0.015f,
    /** 밝아지는 칸과 어두워지는 칸이 함께 이만큼이면 휴대폰이 움직이는 것이다. */
    private val motionShare: Float = 0.08f,
    /** 움직인 뒤 다시 읽기까지 가만히 있어야 하는 프레임 수. */
    private val settleFrames: Int = 15,
    /** 떨림을 알린 뒤 이어서 알리는 프레임 수. 경고가 깜빡이지 않게 한다. */
    private val shakeHoldFrames: Int = 20,
) {
    /**
     * [steady]가 아니면 [level]은 뜻이 없다. 휴대폰이 움직이고 있다.
     * [shaky]: 손이 떨린다. 읽기는 하지만 알릴 만하다.
     * [motion]: 이번 프레임에 양쪽으로 움직인 칸의 몫. 기준을 맞출 때 본다.
     */
    data class Reading(val level: Float, val steady: Boolean, val shaky: Boolean = false, val motion: Float = 0f)

    private var values = IntArray(0)
    private var previous = IntArray(0)
    private var low = FloatArray(0)
    private var high = FloatArray(0)
    private var unsettled = 0
    private var shakeHeld = 0

    /** [luma]는 한 줄에 [width]개씩 빈틈없이 담은 밝기(Y)다. */
    fun measure(luma: ByteArray, width: Int, height: Int): Reading {
        val blocks = (min(width, height) * roiFraction).toInt() / BLOCK
        val side = blocks * BLOCK
        val x0 = (width - side) / 2
        val y0 = (height - side) / 2
        val count = blocks * blocks
        if (values.size != count) values = IntArray(count)

        // 칸마다 가로세로 한 픽셀 건너 하나씩의 평균.
        var i = 0
        for (by in 0 until blocks) {
            for (bx in 0 until blocks) {
                var sum = 0
                for (dy in 0 until BLOCK step 2) {
                    val row = (y0 + by * BLOCK + dy) * width
                    for (dx in 0 until BLOCK step 2) sum += luma[row + x0 + bx * BLOCK + dx].toInt() and 0xFF
                }
                values[i++] = sum / ((BLOCK / 2) * (BLOCK / 2))
            }
        }
        return update(values)
    }

    /** 칸마다의 기억을 모두 지운다. 노출이 바뀌었을 때 쓴다. */
    fun reset() {
        low = FloatArray(0)
        high = FloatArray(0)
        previous = IntArray(0)
    }

    /** 한 프레임의 칸 값. 오가는 칸들의 밝기를 돌려준다. */
    internal fun update(blocks: IntArray): Reading {
        val n = blocks.size
        val motion = if (previous.size == n) motionShare(blocks) else 0f
        val moved = motion >= motionShare
        previous = blocks.copyOf()

        if (low.size != n || moved) {
            low = FloatArray(n) { blocks[it].toFloat() }
            high = FloatArray(n) { blocks[it].toFloat() }
        }
        if (moved) unsettled = settleFrames else if (unsettled > 0) unsettled--
        if (motion >= shakeShare) shakeHeld = shakeHoldFrames else if (shakeHeld > 0) shakeHeld--

        var strongest = 0f
        for (i in 0 until n) {
            val v = blocks[i].toFloat()
            high[i] = if (v > high[i]) v else high[i] - (high[i] - v) * drift
            low[i] = if (v < low[i]) v else low[i] + (v - low[i]) * drift
            strongest = max(strongest, high[i] - low[i])
        }

        // 아직 아무것도 깜빡이지 않으면 네모 전체. 아니면 가장 크게 오가는 칸의 절반 이상 오가는 칸들.
        val cut = if (strongest < minSwing) 0f else strongest / 2

        var sum = 0L
        var count = 0
        for (i in 0 until n) {
            if (high[i] - low[i] >= cut) {
                sum += blocks[i]
                count++
            }
        }
        val level = if (count == 0) 0f else sum.toFloat() / count
        return Reading(level, steady = unsettled == 0, shaky = shakeHeld > 0, motion = motion)
    }

    /**
     * [motionStep]을 넘게 밝아진 칸과 어두워진 칸 가운데 적은 쪽의 몫.
     * 움직이는 경계는 밝아지는 칸과 어두워지는 칸이 엇비슷하다. 방을 밝히는 불빛은 대부분의 칸을 밝히고, 그러면 카메라의
     * 부분 톤 보정이 몇 칸을 어둡게 만든다. 한쪽으로 치우치므로 움직임으로 치지 않는다.
     */
    private fun motionShare(blocks: IntArray): Float {
        var brighter = 0
        var darker = 0
        for (i in blocks.indices) {
            val step = blocks[i] - previous[i]
            if (step > motionStep) brighter++ else if (step < -motionStep) darker++
        }
        val fewer = min(brighter, darker)
        if (fewer * MOTION_BALANCE < max(brighter, darker)) return 0f
        return fewer.toFloat() / blocks.size
    }

    private companion object {
        /** 움직임으로 치려면 한쪽이 다른 쪽보다 이 배수 넘게 많지 않아야 한다. */
        const val MOTION_BALANCE = 3
    }
}

/**
 * 프레임마다 불빛이 켜졌는지 정한다.
 *
 * 최근에 본 가장 어두운 밝기와 가장 밝은 밝기를 따라가며 그 사이에서 켜짐과 꺼짐을 가른다. 문턱 근처의 센서 잡음에
 * 오락가락하지 않게 켤 때와 끌 때의 문턱을 달리 둔다. 두 끝은 지금 밝기 쪽으로 천천히 다가가므로, 휴대폰을 옮기거나 방이
 * 어두워져도 맞춰 간다.
 */
internal class LightTracker(
    private val minContrast: Float = 20f,
    private val drift: Float = 0.01f,
) {
    var low = Float.NaN
        private set
    var high = Float.NaN
        private set
    var isOn = false
        private set

    /** 가장 밝은 값과 가장 어두운 값의 차이가 불빛이라 할 만큼 큰지. */
    val hasSignal: Boolean get() = !low.isNaN() && high - low >= minContrast

    /** 켜짐으로 바뀌는 밝기. 그래프에 그린다. */
    val onThreshold: Float get() = low + ON_LEVEL * (high - low)

    /** 한 프레임을 넣는다. 켜짐과 꺼짐이 바뀌었으면 true. */
    fun update(level: Float): Boolean {
        if (low.isNaN()) {
            low = level
            high = level
            return false
        }
        high = if (level > high) level else high - (high - level) * drift
        low = if (level < low) level else low + (level - low) * drift

        val contrast = high - low
        val on = when {
            contrast < minContrast -> false
            isOn -> level > low + OFF_LEVEL * contrast
            else -> level > low + ON_LEVEL * contrast
        }
        val changed = on != isOn
        isOn = on
        return changed
    }

    fun reset() {
        low = Float.NaN
        high = Float.NaN
        isOn = false
    }

    private companion object {
        const val ON_LEVEL = 0.6f
        const val OFF_LEVEL = 0.4f
    }
}

/** 신호 그래프에 남기는 최근 밝기의 수. 30fps에서 5초다. */
internal const val LEVEL_HISTORY = 150

/** 화면에 보일 수신 상태. */
internal data class ReceiveState(
    val decoded: MorseDecoded = MorseDecoded.EMPTY,
    val isOn: Boolean = false,
    val hasSignal: Boolean = false,
    /** 최근 밝기. 오래된 것부터다. 신호 그래프에 그린다. */
    val levels: FloatArray = FloatArray(0),
    val low: Float = 0f,
    val high: Float = 0f,
    val threshold: Float = 0f,
    /** 휴대폰이 움직이고 있어 아무것도 읽지 않는다. */
    val moving: Boolean = false,
    /** 손이 떨린다. 읽기는 하지만 알릴 만하다. */
    val shaky: Boolean = false,
)

/**
 * 프레임마다의 밝기를 글자로 바꾼다. [LightTracker]가 켜짐과 꺼짐을 말하면 각각 얼마나 이어졌는지 적고, 그 기록을
 * [MorseDecoder]에 넘긴다.
 *
 * 시간은 프레임이 도착한 때가 아니라 카메라가 찍은 때를 쓴다. 처리가 늦어져도 켜짐이 늘어나지 않는다.
 *
 * 휴대폰이 움직이면 그때까지 읽은 것은 두고, 가만해지면 기록을 새로 시작한다. 그때까지 잰 속도를 첫 짐작으로 쓴다.
 * 그러지 않으면 흔들림이 깜빡임으로 읽히고, 지어낸 길이가 진짜 깜빡임을 읽는 것까지 흐트러뜨린다.
 */
internal class ReceiverEngine(
    private val historySize: Int = LEVEL_HISTORY,
    private val tracker: LightTracker = LightTracker(),
) {
    private val segments = ArrayList<MorseSegment>()
    private val levels = ArrayDeque<Float>(historySize)
    private var currentOn = false
    private var currentStartNs = -1L

    /** 마지막으로 휴대폰이 움직이기 전에 읽은 글자. */
    private var kept = MorseDecoded.EMPTY
    private var latest = MorseDecoded.EMPTY

    fun onFrame(
        level: Float,
        timestampNs: Long,
        hintUnitMs: Double,
        steady: Boolean = true,
        shaky: Boolean = false,
    ): ReceiveState {
        if (!steady) {
            if (segments.isNotEmpty() || currentStartNs >= 0) keepAndRestart()
            return ReceiveState(decoded = kept, levels = levels.toFloatArray(), moving = true, shaky = shaky)
        }

        tracker.update(level)

        if (currentStartNs < 0) {
            currentStartNs = timestampNs
            currentOn = tracker.isOn
        } else if (tracker.isOn != currentOn) {
            segments += MorseSegment(currentOn, (timestampNs - currentStartNs) / 1e6)
            currentOn = tracker.isOn
            currentStartNs = timestampNs
        }

        if (levels.size == historySize) levels.removeFirst()
        levels.addLast(level)

        val running = MorseSegment(currentOn, (timestampNs - currentStartNs) / 1e6)
        latest = MorseDecoder.decode(segments + running, kept.unitMs ?: hintUnitMs)
        return ReceiveState(
            decoded = join(kept, latest),
            isOn = tracker.isOn,
            hasSignal = tracker.hasSignal,
            levels = levels.toFloatArray(),
            low = tracker.low,
            high = tracker.high,
            threshold = tracker.onThreshold,
            shaky = shaky,
        )
    }

    /** 문구는 잊고 지금까지 익힌 밝기는 둔다. */
    fun clearText() {
        segments.clear()
        currentStartNs = -1L
        kept = MorseDecoded.EMPTY
        latest = MorseDecoded.EMPTY
    }

    /** 노출이나 줌이 바뀌었을 때 불빛을 처음부터 다시 익힌다. 읽은 글자는 남는다. 지우기를 눌러야만 지워진다. */
    fun resetLight() {
        keepAndRestart()
        levels.clear()
    }

    /** 지금까지 읽은 글자. 불빛을 다시 익히는 동안 화면에 보인다. */
    val text: MorseDecoded get() = kept

    private fun keepAndRestart() {
        // 흔들림에 잘린 글자는 믿을 수 없다. 끝난 글자만 남긴다.
        kept = join(kept, latest.copy(pending = ""))
        latest = MorseDecoded.EMPTY
        segments.clear()
        currentStartNs = -1L
        tracker.reset()
    }

    private fun join(before: MorseDecoded, after: MorseDecoded): MorseDecoded {
        if (before.text.isEmpty()) return after
        if (after.text.isEmpty() && after.pending.isEmpty()) return before.copy(unitMs = after.unitMs ?: before.unitMs)
        val space = !before.text.endsWith(' ') && !before.text.endsWith('\n') && after.text.isNotEmpty()
        return MorseDecoded(
            text = before.text + (if (space) " " else "") + after.text,
            morse = (before.morse + (if (space) " / " else " ") + after.morse).trim(),
            pending = after.pending,
            unitMs = after.unitMs ?: before.unitMs,
            measured = after.measured,
        )
    }
}
