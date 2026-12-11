package com.magicconch.survival.tools

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal object AcousticAudio {
    suspend fun play(frame: AcousticCodec.Frame) = withContext(Dispatchers.IO) {
        val samples = AcousticCodec.modulate(frame)
        val format = AudioFormat.Builder().setSampleRate(AcousticCodec.RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val track = AudioTrack.Builder().setAudioFormat(format)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(samples.size * 2).build()
        try {
            check(track.write(samples, 0, samples.size) == samples.size)
            track.play()
            while (track.playbackHeadPosition < samples.size) delay(20)
        } finally {
            runCatching { track.stop() }
            track.release()
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun listen(): AcousticCodec.Frame = withContext(Dispatchers.IO) {
        val min = AudioRecord.getMinBufferSize(AcousticCodec.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(min > 0)
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, AcousticCodec.RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(3200, min))
        try {
            mic.startRecording()
            check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            val samples = ShortArray(480)
            var receiver = AcousticCodec.Receiver()
            val assembly = AcousticFragments.Assembly()
            var frame: AcousticCodec.Frame? = null
            while (frame == null) {
                currentCoroutineContext().ensureActive()
                val count = mic.read(samples, 0, samples.size, AudioRecord.READ_NON_BLOCKING)
                check(count >= 0)
                if (count == 0) delay(8)
                else {
                    val part = receiver.feed(samples, count) ?: continue
                    frame = if (part.type == AcousticCodec.FRAGMENT) {
                        receiver = AcousticCodec.Receiver()
                        assembly.add(part.data)?.let { AcousticCodec.Frame(AcousticCodec.MESH, it) }
                    } else part
                }
            }
            frame
        } finally {
            runCatching { mic.stop() }
            mic.release()
        }
    }
}
