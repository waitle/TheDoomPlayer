package com.magicconch.survival.walkie

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Build
import com.magicconch.survival.R
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

enum class WalkieOutput { SPEAKER, EARPIECE }

private const val SAMPLE_RATE = 8_000
private const val AMR_MIME = "audio/3gpp"
private const val PCM_FRAME_SAMPLES = 160 // 20ms

/** 음성이 오가는 동안만 통화 모드로 두고 선택한 출력 장치로 보낸다. 쉴 때는 다른 앱의 오디오에 영향을 주지 않는다. */
class WalkieAudioRoute(ctx: Context) {
    private val am = ctx.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var users = 0

    @get:Synchronized
    @set:Synchronized
    var output = WalkieOutput.SPEAKER
        set(value) {
            field = value
            if (users > 0) apply()
        }

    @Synchronized
    fun acquire() {
        if (users++ == 0) {
            runCatching { am.mode = AudioManager.MODE_IN_COMMUNICATION }
            apply()
        }
    }

    @Synchronized
    fun release() {
        if (users > 0 && --users == 0) {
            runCatching {
                if (Build.VERSION.SDK_INT >= 31) {
                    am.clearCommunicationDevice()
                } else {
                    @Suppress("DEPRECATION")
                    am.isSpeakerphoneOn = false
                }
                am.mode = AudioManager.MODE_NORMAL
            }
        }
    }

    private fun apply() {
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                val type = if (output == WalkieOutput.SPEAKER) AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                am.availableCommunicationDevices.firstOrNull { it.type == type }?.let { am.setCommunicationDevice(it) }
            } else {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = output == WalkieOutput.SPEAKER
            }
        }
    }

    companion object {
        fun hasEarpiece(ctx: Context): Boolean {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            return if (Build.VERSION.SDK_INT >= 31) {
                am.availableCommunicationDevices.any { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
            } else {
                ctx.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TELEPHONY)
            }
        }
    }
}

/**
 * 받은 음성을 재생한다. 말이 오갈 때만 오디오 장치를 열고 조용해지면 닫아 스피커 앰프와 오디오 칩의 전력을 아낀다.
 * 스레드는 큐에서 잠들어 있으므로 쉬는 동안 CPU를 깨우지 않는다.
 */
class WalkiePlayer(private val route: WalkieAudioRoute, private val onError: (RadioMsg) -> Unit) {
    private val queue = LinkedBlockingQueue<WalkieFrame>()
    @Volatile private var running = true
    private val thread = Thread(::loop, "walkie-play").apply { start() }

    fun play(frame: WalkieFrame) {
        if (queue.size >= MAX_QUEUED) queue.clear() // 밀린 음성은 버려 지연이 쌓이지 않게 한다.
        queue.offer(frame)
    }

    fun stop() {
        running = false
        thread.interrupt()
    }

    private fun loop() {
        try {
            while (running) {
                val first = queue.take()
                playBurst(first)
            }
        } catch (_: InterruptedException) {
            // 채널에서 나갈 때 멈춘다.
        }
    }

    private fun playBurst(first: WalkieFrame) {
        route.acquire()
        val minBuffer = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        var track: AudioTrack? = null
        var decoder: MediaCodec? = null
        try {
            track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(maxOf(minBuffer, PCM_FRAME_SAMPLES * 16))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track.play()
            Thread.sleep(PREBUFFER_MS) // 말이 시작될 때 잠깐 모아 끊김을 줄인다.
            var frame: WalkieFrame? = first
            while (running && frame != null) {
                when (frame) {
                    is WalkieFrame.Audio -> Adpcm.decode(frame.data, frame.predictor, frame.index).let { track.write(it, 0, it.size) }
                    is WalkieFrame.AmrAudio -> {
                        val d = decoder ?: amrDecoder().also { decoder = it }
                        Amr.split(frame.data)?.forEach { decodeAmr(d, it, track) }
                    }
                    else -> Unit
                }
                frame = queue.poll(IDLE_CLOSE_MS, TimeUnit.MILLISECONDS)
            }
        } catch (e: InterruptedException) {
            throw e
        } catch (_: Exception) {
            onError(PLAYBACK_FAILED)
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { track?.stop() }
            runCatching { track?.release() }
            route.release()
        }
    }

    private fun amrDecoder(): MediaCodec = MediaCodec.createDecoderByType(AMR_MIME).apply {
        configure(MediaFormat.createAudioFormat(AMR_MIME, SAMPLE_RATE, 1), null, null, 0)
        start()
    }

    private fun decodeAmr(codec: MediaCodec, data: ByteArray, track: AudioTrack) {
        val input = codec.dequeueInputBuffer(CODEC_WAIT_US)
        if (input >= 0) {
            codec.getInputBuffer(input)!!.apply {
                clear()
                put(data)
            }
            codec.queueInputBuffer(input, 0, data.size, 0, 0)
        }
        val info = MediaCodec.BufferInfo()
        var output = codec.dequeueOutputBuffer(info, CODEC_WAIT_US)
        while (output != MediaCodec.INFO_TRY_AGAIN_LATER) {
            if (output >= 0) {
                val buffer = codec.getOutputBuffer(output)!!
                buffer.position(info.offset).limit(info.offset + info.size)
                track.write(buffer, info.size, AudioTrack.WRITE_BLOCKING)
                codec.releaseOutputBuffer(output, false)
            }
            output = codec.dequeueOutputBuffer(info, 0)
        }
    }

    private companion object {
        const val MAX_QUEUED = 8
        val PLAYBACK_FAILED = RadioMsg(R.string.wk_err_playback)
        const val PREBUFFER_MS = 80L
        const val IDLE_CLOSE_MS = 1_500L
        const val CODEC_WAIT_US = 10_000L
    }
}

/** 녹음한 음성을 프레임으로 만든다. [emit]은 녹음 스레드에서 불린다. */
class WalkieCapture(
    private val route: WalkieAudioRoute,
    private val talker: Int,
    private val useAmr: Boolean,
    private val amrBitrate: Int,
    previous: WalkieCapture?,
    private val emit: (WalkieFrame) -> Unit,
    private val onFailed: () -> Unit,
    /** 읽은 소리의 크기(0~1, 최댓값 기준). 녹음 스레드에서 불린다. */
    private val onLevel: (Float) -> Unit = {},
) {
    @Volatile private var running = true
    private val thread: Thread = Thread({
        previous?.thread?.join() // 빠르게 다시 누르면 이전 녹음이 마이크를 놓은 뒤에 시작한다.
        run()
    }, "walkie-capture").apply { start() }

    fun stop() {
        running = false
    }

    @SuppressLint("MissingPermission") // 화면에서 RECORD_AUDIO를 받은 뒤에만 채널에 들어온다.
    private fun run() {
        if (!running) return
        route.acquire()
        var recorder: AudioRecord? = null
        var encoder: MediaCodec? = null
        try {
            val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            check(minBuffer > 0)
            val opened = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer, PCM_FRAME_SAMPLES * 16))
            recorder = opened
            check(opened.state == AudioRecord.STATE_INITIALIZED)
            opened.startRecording()
            val amr = if (useAmr) runCatching { amrEncoder() }.getOrNull() else null // AMR 인코더가 없는 기기는 ADPCM으로 보낸다.
            encoder = amr
            if (amr != null) runAmr(opened, amr) else runAdpcm(opened)
        } catch (_: Exception) {
            if (running) onFailed()
        } finally {
            runCatching { recorder?.stop() }
            runCatching { recorder?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            route.release()
        }
    }

    private fun readFully(recorder: AudioRecord, samples: ShortArray): Boolean {
        var filled = 0
        while (running && filled < samples.size) {
            val read = recorder.read(samples, filled, samples.size - filled)
            check(read > 0)
            filled += read
        }
        if (running) {
            var peak = 0
            for (s in samples) peak = maxOf(peak, kotlin.math.abs(s.toInt()))
            onLevel(peak / Short.MAX_VALUE.toFloat())
        }
        return running
    }

    private fun runAdpcm(recorder: AudioRecord) {
        val samples = ShortArray(PCM_FRAME_SAMPLES * 2) // 40ms
        val state = Adpcm.State()
        while (readFully(recorder, samples)) {
            val predictor = state.predictor
            val index = state.index
            emit(WalkieFrame.Audio(talker, predictor, index, Adpcm.encode(samples, state)))
        }
    }

    private fun amrEncoder(): MediaCodec = MediaCodec.createEncoderByType(AMR_MIME).apply {
        val format = MediaFormat.createAudioFormat(AMR_MIME, SAMPLE_RATE, 1)
        format.setInteger(MediaFormat.KEY_BIT_RATE, amrBitrate)
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, PCM_FRAME_SAMPLES * 2)
        configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        start()
    }

    private fun runAmr(recorder: AudioRecord, codec: MediaCodec) {
        val samples = ShortArray(PCM_FRAME_SAMPLES)
        val info = MediaCodec.BufferInfo()
        val pending = ArrayList<ByteArray>(Amr.FRAMES_PER_PACKET)
        while (readFully(recorder, samples)) {
            val input = codec.dequeueInputBuffer(CODEC_WAIT_US)
            if (input >= 0) {
                val buffer = codec.getInputBuffer(input)!!
                buffer.clear()
                buffer.asShortBuffer().put(samples)
                codec.queueInputBuffer(input, 0, samples.size * 2, 0, 0)
            }
            var output = codec.dequeueOutputBuffer(info, 0)
            while (output != MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (output >= 0) {
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                        val data = ByteArray(info.size)
                        codec.getOutputBuffer(output)!!.apply {
                            position(info.offset)
                            get(data)
                        }
                        pending += data
                        if (pending.size == Amr.FRAMES_PER_PACKET) {
                            emit(WalkieFrame.AmrAudio(talker, Amr.join(pending)))
                            pending.clear()
                        }
                    }
                    codec.releaseOutputBuffer(output, false)
                }
                output = codec.dequeueOutputBuffer(info, 0)
            }
        }
    }

    private companion object {
        const val CODEC_WAIT_US = 10_000L
    }
}
