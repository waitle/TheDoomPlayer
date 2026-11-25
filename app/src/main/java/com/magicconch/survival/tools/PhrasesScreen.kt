package com.magicconch.survival.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
// 큰 카드는 늘 흰 바탕이라 검정 화면 모드의 버튼 대신 기본 버튼을 쓴다.
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.magicconch.survival.R
import com.magicconch.survival.i18n.AppLocale
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.SectionTitle
import com.magicconch.survival.ui.Speaker
import com.magicconch.survival.ui.ToolTitle
import com.magicconch.survival.ui.rememberSpeaker
import com.magicconch.survival.ui.toast

private const val TARGET_KEY = "phrase_target"
private val contentDir = TextStyle(textDirection = TextDirection.Content)

/** 말이 통하지 않는 사람에게 보여 주고 들려줄 비상 문장 카드. */
@Composable
fun PhrasesScreen() {
    val ctx = LocalContext.current
    val app = LocalApp.current
    val mine = AppLocale.effectiveCode(app.prefs.language)
    val book = remember {
        runCatching { PhraseBook.parse(ctx.assets.open(PhraseBook.ASSET).bufferedReader().use { it.readText() }) }.getOrNull()
    }
    val speaker = rememberSpeaker()
    val noVoice = stringResource(R.string.sp_no_voice)
    var target by remember {
        mutableStateOf(app.prefs.getString(TARGET_KEY) ?: if (mine == "en") "es" else "en")
    }
    var shown by remember { mutableStateOf<Phrase?>(null) }

    fun say(p: Phrase) {
        val b = book ?: return
        if (!speaker.speak(b.text(p, target), target)) ctx.toast(noVoice)
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ToolTitle(stringResource(R.string.tool_phrases))
        if (book == null) { Text(stringResource(R.string.train_missing)); return@Column }
        Text(stringResource(R.string.phr_target), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            book.langs.filter { it.code != mine }.forEach { l ->
                FilterChip(selected = target == l.code, onClick = { target = l.code; app.prefs.putString(TARGET_KEY, l.code) }, label = { Text(l.name) })
            }
        }
        book.categories.forEach { cat ->
            SectionTitle(stringResource(phraseCategoryLabel(cat)))
            book.phrases.filter { it.category == cat }.forEach { p ->
                InfoCard(Modifier.clickable { shown = p }) {
                    Text(book.text(p, mine), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, style = contentDir)
                    Text(book.text(p, target), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, style = contentDir)
                }
            }
        }
        Box(Modifier.padding(bottom = 24.dp))
    }

    val p = shown
    if (p != null && book != null) {
        BigCard(
            big = book.text(p, target), small = book.text(p, mine),
            speaking = speaker.state == Speaker.State.SPEAKING,
            onSpeak = { if (speaker.state == Speaker.State.SPEAKING) speaker.stop() else say(p) },
            onClose = { speaker.stop(); shown = null },
        )
    }
}

private fun phraseCategoryLabel(cat: String): Int = when (cat) {
    "urgent" -> R.string.phr_cat_urgent
    "medical" -> R.string.phr_cat_medical
    "needs" -> R.string.phr_cat_needs
    else -> R.string.phr_cat_talk
}

/** 상대에게 보여 줄 전체 화면 카드. 마주 보고 있으면 뒤집어 보여 준다. */
@Composable
private fun BigCard(big: String, small: String, speaking: Boolean, onSpeak: () -> Unit, onClose: () -> Unit) {
    var flipped by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color.White).padding(20.dp)) {
            Box(Modifier.weight(1f).fillMaxWidth().rotate(if (flipped) 180f else 0f), contentAlignment = Alignment.Center) {
                Text(big, color = Color.Black, fontSize = 44.sp, lineHeight = 52.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, style = contentDir)
            }
            Text(small, color = Color.DarkGray, fontSize = 15.sp, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), textAlign = TextAlign.Center, style = contentDir)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onSpeak, modifier = Modifier.weight(1f)) { Text(stringResource(if (speaking) R.string.sp_stop else R.string.phr_speak)) }
                OutlinedButton(onClick = { flipped = !flipped }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.phr_flip), color = Color.Black) }
                OutlinedButton(onClick = onClose, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.phr_close), color = Color.Black) }
            }
        }
    }
}
