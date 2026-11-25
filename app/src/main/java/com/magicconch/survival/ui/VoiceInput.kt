package com.magicconch.survival.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import com.magicconch.survival.R

/**
 * 기기의 음성 인식 서비스로 말을 글로 바꾼다. 따로 모델을 넣지 않으므로 앱 용량이 늘지 않는다.
 * Android 13+ 에서 기기 안 인식이 되면 그것만 쓰고(인터넷 없이 동작), 아니면 오프라인 우선으로 요청한다.
 * 이 경우 인터넷이 없을 때는 기기에 그 언어의 오프라인 음성 팩이 있어야 한다.
 */
private class Dictation(private val ctx: Context, private val onPartial: (String) -> Unit, private val onFinal: (String?) -> Unit) {
    private var recognizer: SpeechRecognizer? = null

    fun start(languageTag: String): Boolean {
        stop()
        val onDevice = Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)
        if (!onDevice && !SpeechRecognizer.isRecognitionAvailable(ctx)) return false
        val r = runCatching {
            if (onDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx) else SpeechRecognizer.createSpeechRecognizer(ctx)
        }.getOrNull() ?: return false
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onError(error: Int) { finish(null) }
            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(onPartial)
            }
            override fun onResults(results: Bundle?) {
                finish(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull())
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        recognizer = r
        return runCatching { r.startListening(intent); true }.getOrElse { finish(null); false }
    }

    private fun finish(text: String?) {
        stop()
        onFinal(text?.trim()?.takeIf { it.isNotEmpty() })
    }

    /** 말을 다 했다고 알린다. 결과는 [onFinal] 로 온다. */
    fun done() { runCatching { recognizer?.stopListening() } }

    fun stop() {
        runCatching { recognizer?.destroy() }
        recognizer = null
    }
}

/**
 * 입력줄의 마이크 버튼. 누르면 듣고, 다시 누르면 끝낸다. 알아들은 글은 [onText] 로 넘겨 입력칸에 붙인다.
 * 듣는 동안의 중간 결과는 [onPartial] 로 보낸다(빈 글이면 끝).
 */
@Composable
fun VoiceInputButton(languageTag: String, enabled: Boolean, onText: (String) -> Unit, onPartial: (String) -> Unit = {}) {
    val ctx = LocalContext.current
    var listening by remember { mutableStateOf(false) }
    val unavailable = stringResource(R.string.vi_unavailable)
    val nothing = stringResource(R.string.vi_nothing)
    val dictation = remember {
        Dictation(ctx, onPartial = onPartial, onFinal = { text ->
            listening = false
            onPartial("")
            if (text != null) onText(text) else ctx.toast(nothing)
        })
    }
    DisposableEffect(Unit) { onDispose { dictation.stop() } }

    fun begin() {
        listening = dictation.start(languageTag)
        if (!listening) ctx.toast(unavailable)
    }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) begin() }
    IconButton(enabled = enabled || listening, onClick = {
        when {
            listening -> dictation.done()
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
                ask.launch(Manifest.permission.RECORD_AUDIO)
            else -> begin()
        }
    }) {
        Icon(
            if (listening) Icons.Default.Stop else Icons.Default.Mic,
            stringResource(if (listening) R.string.vi_stop else R.string.vi_start),
            tint = if (listening) Sos else androidx.compose.material3.LocalContentColor.current,
        )
    }
}
