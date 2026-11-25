package com.magicconch.survival.ui

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.magicconch.survival.ui.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.magicconch.survival.R
import java.util.Locale

/** 화면 글을 소리 내어 읽을 글로 바꾼다. */
object SpeechText {
    /** 음성 엔진이 한 번에 받는 길이(약 4000자)보다 넉넉히 짧게 자른다. */
    const val CHUNK = 3000

    private val link = Regex("""\[([^\]]+)]\([^)]*\)""")
    private val listMark = Regex("""^\s*(?:[-*•]|\d+[.)])\s+""")
    private val heading = Regex("""^\s*#{1,6}\s*""")
    private val quote = Regex("""^\s*>\s?""")
    private val tableRule = Regex("""^\s*\|?[\s:|-]+\|?\s*$""")

    /** 마크다운 기호를 걷어 내고, 줄마다 쉬어 읽도록 마침표를 붙인다. */
    fun fromMarkdown(md: String): String = md.lines().mapNotNull { raw ->
        if (raw.contains('|') && tableRule.matches(raw) && raw.contains('-')) return@mapNotNull null
        var s = heading.replace(raw, "")
        s = quote.replace(s, "")
        s = listMark.replace(s, "")
        s = link.replace(s, "$1")
        s = s.replace("**", "").replace("__", "").replace("`", "")
        if (s.contains('|')) s = s.trim().trim('|').split('|').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")
        s = s.trim()
        when {
            s.isEmpty() -> null
            s.last() in ".!?。:：" -> s
            else -> "$s."
        }
    }.joinToString("\n")

    /** 줄 경계를 지키며 [max] 자 이하 덩어리로 나눈다. 한 줄이 너무 길면 그 줄만 잘라 넣는다. */
    fun chunks(text: String, max: Int = CHUNK): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        fun flush() { if (cur.isNotEmpty()) { out.add(cur.toString()); cur.clear() } }
        text.lines().filter { it.isNotBlank() }.forEach { line ->
            if (line.length > max) {
                flush()
                line.chunked(max).forEach { out.add(it) }
            } else {
                if (cur.length + line.length + 1 > max) flush()
                if (cur.isNotEmpty()) cur.append('\n')
                cur.append(line)
            }
        }
        flush()
        return out
    }

    /** 한글이 들어 있으면 한국어로, 아니면 앱 언어로 읽는다. */
    fun languageTag(text: String, appLanguage: String): String =
        if (text.any { it in '가'..'힣' }) "ko" else appLanguage
}

/**
 * 기기의 음성 합성(TTS) 엔진으로 글을 읽는다. 인터넷은 쓰지 않지만 그 언어의 음성 데이터가 기기에 있어야 한다.
 * 엔진 준비는 비동기라, 준비 전에 요청한 글은 준비되는 대로 읽는다.
 */
class Speaker(ctx: Context, private val onUnavailable: () -> Unit = {}) {
    enum class State { IDLE, SPEAKING, UNAVAILABLE }

    var state by mutableStateOf(State.IDLE)
        private set

    private var ready = false
    private var pending: Pair<String, String>? = null
    private var lastId = ""
    private val tts: TextToSpeech? = runCatching {
        TextToSpeech(ctx.applicationContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            val wanted = pending
            pending = null
            if (!ready) { state = State.UNAVAILABLE; if (wanted != null) onUnavailable() }
            else if (wanted != null && !speak(wanted.first, wanted.second)) onUnavailable()
        }
    }.getOrNull()

    init {
        if (tts == null) state = State.UNAVAILABLE
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { if (utteranceId == lastId) state = State.IDLE }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { if (utteranceId == lastId) state = State.IDLE }
            override fun onStop(utteranceId: String?, interrupted: Boolean) { if (utteranceId == lastId) state = State.IDLE }
        })
    }

    /** [text] 를 처음부터 읽는다. 읽던 것은 끊는다. 음성 데이터가 없으면 false. */
    fun speak(text: String, languageTag: String): Boolean {
        val engine = tts ?: return false
        if (text.isBlank()) return false
        if (!ready) {
            if (state == State.UNAVAILABLE) return false
            pending = text to languageTag
            state = State.SPEAKING
            return true
        }
        val lang = runCatching { engine.setLanguage(Locale.forLanguageTag(languageTag)) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        if (lang == TextToSpeech.LANG_MISSING_DATA || lang == TextToSpeech.LANG_NOT_SUPPORTED) {
            state = State.UNAVAILABLE
            return false
        }
        val parts = SpeechText.chunks(text)
        parts.forEachIndexed { i, part ->
            val id = "u${System.nanoTime()}_$i"
            if (i == parts.lastIndex) lastId = id
            engine.speak(part, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, Bundle(), id)
        }
        state = State.SPEAKING
        return true
    }

    fun stop() {
        pending = null
        runCatching { tts?.stop() }
        if (state == State.SPEAKING) state = State.IDLE
    }

    fun shutdown() {
        pending = null
        runCatching { tts?.stop(); tts?.shutdown() }
    }
}

/** 화면을 떠나면 읽기를 멈추고 엔진을 놓는 [Speaker]. */
@Composable
fun rememberSpeaker(): Speaker {
    val ctx = LocalContext.current
    val speaker = remember { Speaker(ctx) }
    DisposableEffect(Unit) { onDispose { speaker.shutdown() } }
    return speaker
}

/** "읽어 주기" 버튼. 읽는 중에는 "멈춤"으로 바뀐다. [text] 는 이미 읽기 좋게 다듬은 글. */
@Composable
fun SpeakButton(text: String, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val app = LocalApp.current
    // 누르기 전에는 엔진을 띄우지 않는다.
    var speaker by remember { mutableStateOf<Speaker?>(null) }
    DisposableEffect(Unit) { onDispose { speaker?.shutdown() } }
    val speaking = speaker?.state == Speaker.State.SPEAKING
    val noVoice = stringResource(R.string.sp_no_voice)
    OutlinedButton(modifier = modifier, onClick = {
        val s = speaker ?: Speaker(ctx) { ctx.toast(noVoice) }.also { speaker = it }
        if (speaking) s.stop()
        else {
            val tag = SpeechText.languageTag(text, com.magicconch.survival.i18n.AppLocale.effectiveCode(app.prefs.language))
            if (!s.speak(text, tag)) ctx.toast(noVoice)
        }
    }) { Text(stringResource(if (speaking) R.string.sp_stop else R.string.sp_read)) }
}
