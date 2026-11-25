package com.magicconch.survival.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.magicconch.survival.R
import com.magicconch.survival.mesh.AmrClip
import com.magicconch.survival.mesh.ChatMessage
import com.magicconch.survival.mesh.MeshEngine
import kotlinx.coroutines.delay
import java.io.File

/** 음성 메모 최대 길이. 4.75 kbps 로 15초면 약 9.8 KB 라 사진 한도(12 KB) 안에 든다. */
private const val MAX_VOICE_MS = 15_000

/** AMR-NB 4.75 kbps 로 녹음한다. 기기가 비트레이트를 무시하면 보낼 때 [AmrClip.fit] 이 자른다. */
private class VoiceRecorder(private val ctx: Context) {
    private var recorder: MediaRecorder? = null
    val file = File(ctx.cacheDir, "voice/rec.amr")

    fun start(): Boolean = runCatching {
        file.parentFile?.mkdirs()
        file.delete()
        @Suppress("DEPRECATION")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else MediaRecorder()
        r.setAudioSource(MediaRecorder.AudioSource.MIC)
        r.setOutputFormat(MediaRecorder.OutputFormat.AMR_NB)
        r.setAudioEncoder(MediaRecorder.AudioEncoder.AMR_NB)
        r.setAudioSamplingRate(8000)
        r.setAudioEncodingBitRate(4750)
        r.setMaxDuration(MAX_VOICE_MS)
        r.setOutputFile(file.absolutePath)
        r.prepare()
        r.start()
        recorder = r
        true
    }.getOrElse { release(); false }

    /** 멈추고 파일 바이트를 돌려준다. 너무 짧아 저장이 안 됐으면 null. */
    fun stop(): ByteArray? {
        val r = recorder ?: return null
        runCatching { r.stop() }
        release()
        return runCatching { file.readBytes() }.getOrNull()
    }

    fun release() {
        runCatching { recorder?.release() }
        recorder = null
    }
}

/** 채팅 첨부 "음성": 길게 말하지 않도록 15초까지만 녹음하고, 들어 본 뒤 보낸다. */
@Composable
fun VoiceMemoDialog(roomId: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val app = LocalApp.current
    val recorder = remember { VoiceRecorder(ctx) }
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    var recording by remember { mutableStateOf(false) }
    var startedAt by remember { mutableLongStateOf(0L) }
    var elapsed by remember { mutableLongStateOf(0L) }
    var clip by remember { mutableStateOf<ByteArray?>(null) }
    var sending by remember { mutableStateOf(false) }
    val failed = stringResource(R.string.vm_failed)
    val sendFailed = stringResource(R.string.vm_send_failed)
    DisposableEffect(Unit) { onDispose { recorder.release() } }

    fun finish() {
        recording = false
        val raw = recorder.stop()
        val fitted = raw?.let { AmrClip.fit(it, MeshEngine.MAX_PHOTO_BYTES) }
        if (fitted == null || AmrClip.durationMs(fitted) < 300) ctx.toast(failed)
        clip = fitted?.takeIf { AmrClip.durationMs(it) >= 300 }
    }

    LaunchedEffect(recording) {
        while (recording) {
            elapsed = System.currentTimeMillis() - startedAt
            // MediaRecorder 가 최대 길이에서 스스로 멈추므로 화면도 맞춰 끝낸다.
            if (elapsed >= MAX_VOICE_MS) { finish(); break }
            delay(100)
        }
    }

    AlertDialog(
        onDismissRequest = { if (!recording && !sending) onDismiss() },
        title = { Text(stringResource(R.string.vm_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.vm_help, MAX_VOICE_MS / 1000), fontSize = 13.sp)
                if (!granted) {
                    Text(stringResource(R.string.vm_need_mic), fontSize = 13.sp)
                    Button(onClick = { ask.launch(Manifest.permission.RECORD_AUDIO) }) { Text(stringResource(R.string.vm_allow_mic)) }
                } else {
                    val c = clip
                    if (recording) {
                        Text(AmrClip.label(elapsed), fontFamily = FontFamily.Monospace, fontSize = 28.sp, color = Sos)
                        LinearProgressIndicator(progress = { elapsed.toFloat() / MAX_VOICE_MS }, modifier = Modifier.fillMaxWidth())
                        Button(onClick = { finish() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.vm_stop)) }
                    } else {
                        if (c != null) VoicePlayer("preview", c, AmrClip.label(AmrClip.durationMs(c)))
                        Button(
                            onClick = {
                                clip = null
                                if (recorder.start()) { startedAt = System.currentTimeMillis(); elapsed = 0; recording = true } else ctx.toast(failed)
                            },
                            enabled = !sending, modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(if (c == null) R.string.vm_record else R.string.vm_rerecord)) }
                    }
                }
            }
        },
        confirmButton = {
            val c = clip
            TextButton(
                enabled = c != null && !recording && !sending,
                onClick = {
                    val data = c ?: return@TextButton
                    sending = true
                    app.mesh.sendVoice(roomId, AmrClip.label(AmrClip.durationMs(data)), data) { ok ->
                        sending = false
                        if (ok) onDismiss() else ctx.toast(sendFailed)
                    }
                },
            ) { Text(stringResource(R.string.vm_send)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !recording && !sending) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** 말풍선 안의 재생 버튼. 바이트를 캐시 파일로 써서 MediaPlayer 로 튼다. */
@Composable
fun VoicePlayer(key: String, data: ByteArray, label: String) {
    val ctx = LocalContext.current
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    val failed = stringResource(R.string.vm_play_failed)
    DisposableEffect(key) { onDispose { runCatching { player?.release() }; player = null } }
    Row(Modifier.widthIn(min = 160.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = {
            val p = player
            if (p != null) {
                runCatching { p.stop(); p.release() }
                player = null
                return@Button
            }
            val f = File(ctx.cacheDir, "voice/play_${key.take(32).filter { it.isLetterOrDigit() }}.amr")
            val mp = runCatching {
                f.parentFile?.mkdirs()
                f.writeBytes(data)
                MediaPlayer().apply {
                    setDataSource(f.absolutePath)
                    setOnCompletionListener { mp -> runCatching { mp.release() }; player = null }
                    prepare()
                    start()
                }
            }.getOrNull()
            if (mp == null) ctx.toast(failed)
            player = mp
        }) { Text(if (player != null) "■" else "▶") }
        Text("🎙 $label", fontFamily = FontFamily.Monospace)
    }
}

/** 받은·보낸 음성 메모 말풍선 내용. */
@Composable
fun VoiceContent(message: ChatMessage) {
    val data = message.data
    if (data == null || !com.magicconch.survival.mesh.PhotoFormat.isAmr(data)) {
        Text(stringResource(R.string.vm_unreadable))
        return
    }
    VoicePlayer(message.id, data, message.text.ifBlank { AmrClip.label(AmrClip.durationMs(data)) })
}
