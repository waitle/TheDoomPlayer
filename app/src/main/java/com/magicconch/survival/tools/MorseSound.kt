package com.magicconch.survival.tools

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10

/*
 * 소리 모스 수신. 마이크로 들은 삐 소리의 세기를 불빛의 밝기 대신 [ReceiverEngine]에 넣는다.
 * 켜짐·꺼짐을 가르고 글자로 바꾸는 부분(LightTracker, MorseDecoder)은 불빛 수신과 같은 것을 그대로 쓴다.
 *
 * 삐 소리를 찾는 방법은 아마추어 무선의 CW 디코더(fldigi, OZ1JHM의 Goertzel CW 디코더 등)가 널리 쓰는 방식을 따랐다.
 * 짧은 토막마다 여러 주파수의 세기를 Goertzel 알고리즘으로 재고, 꾸준히 가장 센 주파수 하나에 귀를 맞춘다.
 * 코드는 옮기지 않고 새로 썼다.
 */

/** 1초에 재는 토막 수. 토막 하나가 20ms다. 15 WPM의 점(80ms)이 네 토막이라 넉넉하다. */
internal const val TONE_BLOCKS_PER_SECOND = 50

/**
 * 짧은 소리 토막에서 삐 소리가 잡음보다 몇 dB 큰지 잰다.
 *
 * [minHz]..[maxHz] 사이를 [stepHz] 간격으로 재고, 토막마다 각 주파수의 최고 세기를 천천히 내려오게 붙잡아 둔다.
 * 붙잡아 둔 값이 가장 큰 주파수에 귀를 맞추되, 다른 주파수가 [SWITCH_DB] 이상 커져야 옮긴다.
 * 돌려주는 값은 맞춘 주파수의 세기를 같은 토막의 모든 주파수 가운데값(잡음 바닥)과 견준 것이다. 박수나 말소리처럼
 * 넓게 퍼진 소리는 바닥도 함께 올라가 값이 작고, 한 주파수에 몰린 삐 소리만 값이 크다. 잡음만 있으면 0 근처다.
 */
internal class ToneMeter(
    val sampleRate: Int,
    minHz: Int = 300,
    maxHz: Int = 1500,
    stepHz: Int = 25,
) {
    val blockSize = sampleRate / TONE_BLOCKS_PER_SECOND
    private val freqs = (minHz..maxHz step stepHz).toList().toIntArray()
    private val coeffs = DoubleArray(freqs.size) { 2 * cos(2 * PI * freqs[it] / sampleRate) }
    private val window = DoubleArray(blockSize) { 0.5 - 0.5 * cos(2 * PI * it / (blockSize - 1)) }
    private val power = DoubleArray(freqs.size)
    private val sorted = DoubleArray(freqs.size)
    private val held = FloatArray(freqs.size) { Float.NEGATIVE_INFINITY }
    private var locked = -1

    /** 지금 귀를 맞춘 주파수. 아직 아무 소리도 듣지 않았으면 null. */
    val toneHz: Int? get() = locked.takeIf { it >= 0 }?.let { freqs[it] }

    /** [samples]의 [offset]부터 [blockSize]개를 재서 맞춘 주파수가 잡음 바닥보다 몇 dB 큰지 돌려준다(0 이상). */
    fun measure(samples: ShortArray, offset: Int = 0): Float {
        for (i in freqs.indices) {
            val c = coeffs[i]
            var s1 = 0.0
            var s2 = 0.0
            for (n in 0 until blockSize) {
                val s0 = samples[offset + n] * window[n] + c * s1 - s2
                s2 = s1
                s1 = s0
            }
            power[i] = s1 * s1 + s2 * s2 - c * s1 * s2 + 1.0
            held[i] = maxOf((10 * log10(power[i])).toFloat(), held[i] - HOLD_DECAY_DB)
        }
        var best = 0
        for (i in held.indices) if (held[i] > held[best]) best = i
        if (locked < 0 || held[best] > held[locked] + SWITCH_DB) locked = best
        // 삐 소리가 두 주파수 사이에 걸려도 세기가 깎이지 않게 이웃과 함께 잰다. 함께 재면 잡음의 들쭉날쭉도 준다.
        val from = maxOf(locked - 1, 0)
        val to = minOf(locked + 1, power.lastIndex)
        var tone = 0.0
        for (i in from..to) tone += power[i]
        tone /= (to - from + 1)
        power.copyInto(sorted)
        sorted.sort()
        val floor = sorted[sorted.size / 2]
        return maxOf(0f, (10 * log10(tone / floor)).toFloat())
    }

    fun reset() {
        held.fill(Float.NEGATIVE_INFINITY)
        locked = -1
    }

    private companion object {
        /** 붙잡아 둔 세기가 토막마다 내려오는 양. 초당 2.5dB이라 몇 초 들리지 않은 주파수는 잊힌다. */
        const val HOLD_DECAY_DB = 0.05f
        const val SWITCH_DB = 3f
    }
}

/**
 * 소리의 켜짐·꺼짐 문턱. 불빛과 같은 [LightTracker]를 쓰되, 값이 잡음 바닥과 견준 dB라 16dB 넘게 차이 나야 소리로 본다.
 * 잡음만 있을 때 20ms 토막 하나가 우연히 13dB 남짓 튀는 일이 있어 그보다 넉넉히 잡았다.
 * 토막이 불빛 프레임보다 잦으므로(50/30) 두 끝이 다가가는 속도를 그만큼 늦춘다.
 */
internal fun toneTracker() = LightTracker(minContrast = 16f, drift = 0.006f)

/**
 * 마이크로 삐 소리 모스를 듣는다. [MorseCamera]와 같은 방식으로 화면에 상태를 알린다.
 * 마이크는 화면이 보이는 동안만 연다([start]·[stop]). 소리는 기기 안에서 세기만 재고 저장하거나 보내지 않는다.
 */
internal class MorseMic(private val ctx: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()

    val state = MutableStateFlow(ReceiveState())
    val listening = MutableStateFlow(false)

    /** 귀를 맞춘 삐 소리의 주파수. 소리가 잡혔을 때만 값이 있다. */
    val toneHz = MutableStateFlow<Int?>(null)

    /** 메인 스레드에서 불린다. 정지하거나 마이크를 닫을 때 그동안 읽은 문구를 넘긴다. */
    var onFinished: ((String) -> Unit)? = null

    /** 메인 스레드에서 불린다. 마이크를 열 수 없거나 읽다가 끊겼다. */
    var onFailed: (() -> Unit)? = null

    @Volatile private var hintUnitMs: Double = morseUnitMs(MORSE_WPM_DEFAULT).toDouble()
    @Volatile private var running = false
    private var thread: Thread? = null

    // 아래는 [lock] 안에서만 쓴다.
    private var engine = ReceiverEngine(tracker = toneTracker())
    private var meter: ToneMeter? = null
    private var learnedUnitMs: Double? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "morse-mic").also { it.start() }
    }

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
        synchronized(lock) { finishListening() }
    }

    fun release() = stop()

    fun setExpectedUnitMs(ms: Double) { hintUnitMs = ms }

    fun startListening() = synchronized(lock) {
        engine.resetLight()
        engine.clearText()
        state.value = ReceiveState()
        listening.value = true
    }

    fun stopListening() = synchronized(lock) { finishListening() }

    fun clearText() = synchronized(lock) {
        engine.clearText()
        state.value = state.value.copy(decoded = MorseDecoded.EMPTY)
    }

    /** 귀를 맞춘 주파수와 소리 크기를 잊고 처음부터 다시 익힌다. 읽은 글자는 남는다. */
    fun relearn() = synchronized(lock) {
        meter?.reset()
        engine.resetLight()
        toneHz.value = null
        state.value = ReceiveState(decoded = engine.text)
    }

    private fun finishListening() {
        if (!listening.value) return
        listening.value = false
        val text = state.value.decoded.text.trim()
        engine.clearText()
        state.value = state.value.copy(decoded = MorseDecoded.EMPTY)
        if (text.isNotEmpty()) main.post { onFinished?.invoke(text) }
    }

    @SuppressLint("MissingPermission") // 화면이 마이크 권한을 받은 뒤에만 연다.
    private fun loop() {
        val record = open()
        if (record == null) {
            running = false
            main.post { onFailed?.invoke() }
            return
        }
        val m = ToneMeter(record.sampleRate)
        synchronized(lock) { meter = m }
        val block = ShortArray(m.blockSize)
        var samples = 0L
        val startNs = SystemClock.elapsedRealtimeNanos()
        try {
            record.startRecording()
            while (running) {
                var got = 0
                while (got < block.size && running) {
                    val n = record.read(block, got, block.size - got)
                    if (n < 0) throw IllegalStateException("read $n")
                    got += n
                }
                if (!running) break
                // 시각은 받은 소리의 길이로 센다. 처리가 늦어져도 켜짐이 늘어나지 않는다.
                samples += block.size
                val timeNs = startNs + samples * 1_000_000_000L / m.sampleRate
                synchronized(lock) {
                    val level = m.measure(block)
                    // 멈춰 있는 동안에도 재어 두어야 시작을 누르자마자 삐 소리를 안다.
                    if (!listening.value) return@synchronized
                    val next = engine.onFrame(level, timeNs, learnedUnitMs ?: hintUnitMs)
                    if (next.decoded.measured) learnedUnitMs = next.decoded.unitMs
                    state.value = next
                    toneHz.value = if (next.hasSignal) m.toneHz else null
                }
            }
        } catch (e: RuntimeException) {
            android.util.Log.w("MorseMic", "mic stopped", e)
            if (running) main.post { onFailed?.invoke() }
            running = false
        } finally {
            runCatching { record.stop() }
            record.release()
            synchronized(lock) { meter = null }
            toneHz.value = null
        }
    }

    /**
     * 소리를 다듬지 않은 입력을 먼저 고른다. 잡음 억제와 자동 음량은 일정한 삐 소리를 잡음으로 깎거나 쉼을 메운다.
     * 8kHz면 1500Hz까지 충분하다. 열리지 않는 기기를 위해 더 높은 표본율도 차례로 시도한다.
     */
    @SuppressLint("MissingPermission")
    private fun open(): AudioRecord? {
        val am = ctx.getSystemService(AudioManager::class.java)
        val unprocessed = am?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val sources = listOfNotNull(
            MediaRecorder.AudioSource.UNPROCESSED.takeIf { unprocessed },
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
        )
        for (source in sources) for (rate in intArrayOf(8000, 16000, 44100)) {
            val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) continue
            val record = runCatching {
                AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate / 5 * 2))
            }.getOrNull() ?: continue
            if (record.state == AudioRecord.STATE_INITIALIZED) return record
            record.release()
        }
        return null
    }
}
