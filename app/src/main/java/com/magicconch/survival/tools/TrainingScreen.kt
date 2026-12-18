package com.magicconch.survival.tools

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.magicconch.survival.ui.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.magicconch.survival.ui.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicconch.survival.R
import com.magicconch.survival.i18n.AppLocale
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.Moss
import com.magicconch.survival.ui.SectionTitle
import com.magicconch.survival.ui.Sos
import com.magicconch.survival.ui.ToolTitle

private const val QUIZ_LEN = 10
private fun bestKey(module: String) = "training_best_$module"

@Composable
internal fun rememberTrainingModules(): List<TrainingModule> {
    val ctx = LocalContext.current
    val app = LocalApp.current
    val lang = AppLocale.effectiveCode(app.prefs.language)
    return remember(lang) {
        val assets = ctx.assets
        val text = runCatching { assets.open(TrainingBank.assetPath(lang)).bufferedReader().use { it.readText() } }
            .recoverCatching { assets.open(TrainingBank.assetPath("en")).bufferedReader().use { it.readText() } }
            .getOrNull()
        text?.let { runCatching { TrainingBank.parse(it) }.getOrNull() }.orEmpty()
    }
}

/** 상황 퀴즈. 문제는 assets/training/<언어>.json 에 있고, 틀리면 해설과 근거 가이드를 보여 준다. */
@Composable
fun TrainingScreen(onOpenArticle: (String) -> Unit, onOpenDrill: (() -> Unit)? = null) {
    val app = LocalApp.current
    val modules = rememberTrainingModules()
    var session by remember { mutableStateOf<TrainingSession?>(null) }
    var moduleId by remember { mutableStateOf(TrainingBank.ALL) }
    // 세션 안 상태는 일반 객체라 화면이 다시 그려지도록 고를 때마다 숫자를 올린다.
    var tick by remember { mutableIntStateOf(0) }
    var prevBest by remember { mutableIntStateOf(0) }

    fun start(id: String) {
        val qs = if (id == TrainingBank.ALL) modules.flatMap { it.questions } else modules.firstOrNull { it.id == id }?.questions.orEmpty()
        if (qs.isEmpty()) return
        moduleId = id
        session = TrainingSession(qs, QUIZ_LEN, System.nanoTime())
        tick++
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ToolTitle(stringResource(R.string.tool_training))
        val s = session
        if (s == null && onOpenDrill != null) {
            OutlinedButton(onClick = onOpenDrill, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.tool_drill))
            }
        }
        key(tick) {
            when {
                modules.isEmpty() -> Text(stringResource(R.string.train_missing))
                s == null -> ModulePicker(modules, onStart = ::start, best = { app.prefs.getString(bestKey(it))?.toIntOrNull() })
                s.finished -> Results(s, s.score * 100 / s.items.size, prevBest, onOpenArticle, onRetry = { start(moduleId) }, onMenu = { session = null })
                else -> QuestionCard(s, onChoose = { s.choose(it); tick++ }, onNext = {
                    s.next()
                    if (s.finished) {
                        // 끝난 순간 한 번만 최고 점수를 비교해 저장한다.
                        prevBest = app.prefs.getString(bestKey(moduleId))?.toIntOrNull() ?: 0
                        val pct = s.score * 100 / s.items.size
                        if (pct > prevBest) app.prefs.putString(bestKey(moduleId), pct.toString())
                    }
                    tick++
                }, onOpenArticle = onOpenArticle, onQuit = { session = null })
            }
        }
        Box(Modifier.padding(bottom = 24.dp))
    }
}

@Composable
private fun ModulePicker(modules: List<TrainingModule>, onStart: (String) -> Unit, best: (String) -> Int?) {
    val total = modules.sumOf { it.questions.size }
    ModuleRow(stringResource(R.string.train_all), total, best(TrainingBank.ALL)) { onStart(TrainingBank.ALL) }
    modules.forEach { m -> ModuleRow(m.title, m.questions.size, best(m.id)) { onStart(m.id) } }
}

@Composable
private fun ModuleRow(title: String, count: Int, best: Int?, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            Text(stringResource(R.string.train_count, count), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (best != null) Text(stringResource(R.string.train_best, best), fontSize = 13.sp, color = Moss)
    }
}

@Composable
private fun QuestionCard(s: TrainingSession, onChoose: (Int) -> Unit, onNext: () -> Unit, onOpenArticle: (String) -> Unit, onQuit: () -> Unit) {
    val item = s.current ?: return
    val chosen = s.chosen()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.train_progress, s.index + 1, s.items.size), Modifier.weight(1f), fontSize = 13.sp)
        TextButton(onClick = onQuit) { Text(stringResource(R.string.train_quit)) }
    }
    LinearProgressIndicator(progress = { s.index.toFloat() / s.items.size }, modifier = Modifier.fillMaxWidth())
    Text(item.q.question, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 6.dp))
    item.order.indices.forEach { slot ->
        val isCorrect = slot == item.correctSlot
        val border = when {
            chosen == null -> null
            isCorrect -> BorderStroke(2.dp, Moss)
            slot == chosen -> BorderStroke(2.dp, Sos)
            else -> null
        }
        // 색만으로 맞고 틀림을 알리지 않도록 기호를 붙인다.
        val mark = when {
            chosen == null -> ""
            isCorrect -> "✓ "
            slot == chosen -> "✗ "
            else -> ""
        }
        OutlinedButton(
            onClick = { if (chosen == null) onChoose(slot) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            border = border ?: BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) { Text(mark + item.option(slot), Modifier.fillMaxWidth(), fontSize = 15.sp) }
    }
    if (chosen != null) {
        val right = chosen == item.correctSlot
        InfoCard {
            Text(stringResource(if (right) R.string.train_right else R.string.train_wrong), fontWeight = FontWeight.Bold, color = if (right) Moss else Sos)
            Text(item.q.explain, fontSize = 14.sp)
            item.q.article?.let { a -> TextButton(onClick = { onOpenArticle(a) }) { Text(stringResource(R.string.train_open_guide)) } }
        }
        Button(onClick = onNext, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Text(stringResource(if (s.index + 1 >= s.items.size) R.string.train_see_result else R.string.train_next))
        }
    }
}

@Composable
private fun Results(s: TrainingSession, pct: Int, prevBest: Int, onOpenArticle: (String) -> Unit, onRetry: () -> Unit, onMenu: () -> Unit) {
    InfoCard {
        Text(stringResource(R.string.train_score, s.score, s.items.size), fontSize = 26.sp, fontWeight = FontWeight.Bold, color = if (pct >= 80) Moss else Amber)
        Text(stringResource(if (pct > prevBest) R.string.train_new_best else R.string.train_prev_best, prevBest), fontSize = 13.sp)
    }
    val wrong = s.wrong()
    if (wrong.isNotEmpty()) {
        SectionTitle(stringResource(R.string.train_review))
        wrong.forEach { q ->
            InfoCard {
                Text(q.question, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text("✓ " + q.options[q.answer], color = Moss, fontSize = 14.sp)
                Text(q.explain, fontSize = 13.sp)
                q.article?.let { a -> TextButton(onClick = { onOpenArticle(a) }) { Text(stringResource(R.string.train_open_guide)) } }
            }
        }
    }
    Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.train_retry)) }
    OutlinedButton(onClick = onMenu, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.train_menu)) }
}
