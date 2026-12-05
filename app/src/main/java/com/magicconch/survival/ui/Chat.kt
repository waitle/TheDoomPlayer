package com.magicconch.survival.ui

import android.app.Application; import androidx.compose.foundation.*; import androidx.compose.foundation.layout.*; import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape; import androidx.compose.material.icons.Icons; import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*; import androidx.compose.material3.*; import androidx.compose.runtime.*; import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color; import androidx.compose.ui.text.font.FontWeight; import androidx.compose.ui.unit.*; import androidx.lifecycle.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle; import androidx.lifecycle.viewmodel.compose.viewModel; import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.kb.Triage; import com.magicconch.survival.llm.*; import com.magicconch.survival.location.Geo; import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow; import java.text.SimpleDateFormat; import java.util.Date; import java.util.Locale

data class Source(val articleId: String, val label: String)
data class ChatMsg(
    val id: Long, val fromUser: Boolean, val text: String, val sources: List<Source> = emptyList(),
    val alert: Triage.Alert? = null, val streaming: Boolean = false, val note: String? = null,
)

class ChatViewModel(app: Application) : AndroidViewModel(app) {
    private val sa = app as SurvivalApp
    val msgs = MutableStateFlow<List<ChatMsg>>(emptyList())
    val busy = MutableStateFlow(false)
    private var job: Job? = null
    private var nextId = 0L

    fun load(force: Boolean = false) {
        if (sa.models.isInstalled && (force || sa.llm.state.value is LlmEngine.State.Unloaded)) viewModelScope.launch { sa.llm.load(sa.models.file.path) }
    }
    fun newChat() { stop(); msgs.value = emptyList() }
    fun stop() { sa.llm.cancel(); job?.cancel(); busy.value = false; msgs.value = msgs.value.map { it.copy(streaming = false) } }
    private fun update(id: Long, f: (ChatMsg) -> ChatMsg) { msgs.value = msgs.value.map { if (it.id == id) f(it) else it } }
    private fun situation() = buildString {
        append("시각 ${SimpleDateFormat("M월 d일 HH:mm", Locale.KOREA).format(Date())}")
        sa.batteryPercent().takeIf { it >= 0 }?.let { append(", 배터리 $it%") }
        sa.location.fix.value?.let { f ->
            append(", 위치 ${Geo.formatCoord(f.lat, f.lon, false)}")
            Geo.minutesUntilSunset(f.lat, f.lon)?.let { append(if (it >= 0) ", 일몰까지 ${it / 60}시간 ${it % 60}분" else ", 해가 진 시간") }
        }
    }
    private fun fallbackNote() = when {
        sa.llm.state.value is LlmEngine.State.Loading -> "AI 모델을 불러오는 중입니다. 지금은"
        sa.models.isInstalled -> "AI가 꺼져 있어"
        else -> "AI 모델이 설치되지 않아"
    } + " 가이드 검색 결과만 보여드립니다." + if (sa.models.isInstalled) "" else " (설정에서 설치)"

    fun send(text: String) {
        val q = text.trim()
        if (q.isEmpty() || busy.value) return
        val hits = if (sa.prefs.useRag) sa.kb.search(q, k = 4, perArticle = 2) else emptyList()
        val history = msgs.value.zipWithNext() // 직전 2턴만 시드로(컨텍스트 폭주 방지)
            .filter { (u, a) -> u.fromUser && !a.fromUser && a.note == null && a.text.isNotBlank() && !a.streaming }
            .map { (u, a) -> Turn(u.text, a.text.take(1200)) }.takeLast(2)
        val ready = sa.llm.isReady
        val body = when {
            ready -> ""
            hits.isEmpty() -> "관련된 가이드를 찾지 못했습니다. 다른 표현으로 다시 검색해 보세요."
            else -> hits.take(3).joinToString("\n\n") { "## ${it.chunk.article.title} · ${it.chunk.heading}\n${it.chunk.text}" }
        }
        nextId += 2
        val id = nextId
        msgs.value += listOf(
            ChatMsg(id - 1, true, q),
            ChatMsg(id, false, body, hits.map { it.chunk.article }.distinctBy { it.id }.map { Source(it.id, it.title) }, Triage.detect(q),
                streaming = ready, note = if (ready) null else fallbackNote()),
        )
        if (!ready) return load()
        busy.value = true
        job = viewModelScope.launch {
            runCatching { sa.llm.generate(Prompts.SYSTEM, history, Prompts.build(q, hits, situation())).collect { t -> update(id) { it.copy(text = t) } } }
                .onFailure { t -> if (t !is CancellationException) update(id) { it.copy(text = it.text.ifBlank { "오류: ${t.message}" }, note = "생성 중 오류가 발생했습니다.") } }
            update(id) { it.copy(streaming = false, text = it.text.ifBlank { "답변을 생성하지 못했습니다." }) }
            busy.value = false
        }
    }
}

private val quick = listOf("길을 잃었어요", "출혈이 멈추지 않아요", "물을 어떻게 정수하죠?", "저체온증 증상과 대처", "뱀에 물렸어요", "불을 피우는 방법", "지진이 났어요", "구조 신호 보내는 법")

@Composable
fun ChatScreen(onOpenArticle: (String) -> Unit, onOpenSettings: () -> Unit, vm: ChatViewModel = viewModel()) {
    val msgs by vm.msgs.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val app = LocalApp.current
    val llm by app.llm.state.collectAsStateWithLifecycle()
    val installed = app.models.state.collectAsStateWithLifecycle().value is ModelManager.State.Installed
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val cs = MaterialTheme.colorScheme
    LaunchedEffect(Unit) { vm.load() }
    LaunchedEffect(msgs.size, msgs.lastOrNull()?.text?.length) { if (msgs.isNotEmpty()) listState.animateScrollToItem(msgs.size - 1) }
    val loading = llm is LlmEngine.State.Loading
    val banner = if (!installed) "AI 모델이 설치되지 않았습니다. 지금은 가이드 검색 모드입니다." else when (val s = llm) {
        is LlmEngine.State.Loading -> "AI 모델을 불러오는 중… (처음엔 수십 초 걸릴 수 있어요)"
        is LlmEngine.State.Error -> "모델 로딩 오류: ${s.message}"
        is LlmEngine.State.Unloaded -> "AI가 꺼져 있습니다."
        else -> null
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("AI 상담", Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            // 생성 속도(Google AI Edge Gallery 방식): "● GPU · 12.3자/s"
            (llm as? LlmEngine.State.Ready)?.let { Text("● ${it.backend}" + it.lastStat?.let { s -> " · $s" }.orEmpty(), color = Moss, fontSize = 12.sp) }
            IconButton(onClick = vm::newChat) { Icon(Icons.Default.Add, "새 대화") }
        }
        if (banner != null) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).background(cs.surfaceVariant, RoundedCornerShape(10.dp)).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (loading) CircularProgressIndicator(Modifier.padding(end = 10.dp).size(24.dp), strokeWidth = 2.dp)
            Text(banner, Modifier.weight(1f), fontSize = 13.sp)
            if (!installed) TextButton(onOpenSettings) { Text("설치") } else if (!loading) TextButton({ vm.load(force = true) }) { Text("다시 시도") }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (msgs.isEmpty()) Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center) {
                Text("무엇을 도와드릴까요?", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("인터넷 없이 기기 안에서 답합니다. 위급하면 먼저 119에 신고하세요.", Modifier.padding(top = 4.dp, bottom = 14.dp), cs.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { quick.forEach { q -> AssistChip({ vm.send(q) }, { Text(q, fontSize = 13.sp) }) } }
            } else LazyColumn(Modifier.fillMaxSize(), listState, PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(msgs, key = { it.id }) { m -> MessageBubble(m, onOpenArticle) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), Arrangement.spacedBy(6.dp), Alignment.Bottom) {
            OutlinedTextField(input, { input = it }, Modifier.weight(1f), placeholder = { Text("상황을 적어주세요") }, maxLines = 4, shape = RoundedCornerShape(20.dp))
            if (busy) Button(vm::stop, colors = ButtonDefaults.buttonColors(Sos, Color.White)) { Icon(Icons.Default.Stop, "중지") }
            else Button({ vm.send(input); input = "" }, enabled = input.isNotBlank()) { Icon(Icons.AutoMirrored.Filled.Send, "보내기") }
        }
    }
}

@Composable
private fun MessageBubble(m: ChatMsg, open: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    fun Modifier.bubble(c: Color, r: Int = 16) = background(c, RoundedCornerShape(r.dp)).padding(12.dp)
    if (m.fromUser) return Row(Modifier.fillMaxWidth(), Arrangement.End) { Text(m.text, Modifier.bubble(cs.primary.copy(alpha = 0.18f)), fontSize = 15.sp) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        m.alert?.let { a ->
            Column(Modifier.fillMaxWidth().bubble(SosBg, 12)) {
                Text("🚨 " + a.headline, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                TextButton({ open(a.articleId) }) { Text("응급 프로토콜 열기") }
            }
        }
        Column(Modifier.fillMaxWidth().bubble(cs.surfaceVariant), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            m.note?.let { Text(it, color = Amber, fontSize = 12.sp) }
            if (m.text.isEmpty() && m.streaming) Text("생각 중…", color = cs.onSurfaceVariant) else MarkdownText(m.text)
        }
        if (m.sources.isNotEmpty() && !m.streaming) Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Text("근거", color = cs.onSurfaceVariant, fontSize = 12.sp)
            m.sources.forEach { s -> AssistChip({ open(s.articleId) }, { Text(s.label, fontSize = 12.sp) }) }
        }
    }
}
