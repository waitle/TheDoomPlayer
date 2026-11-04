package com.magicconch.survival.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.kb.Triage
import com.magicconch.survival.llm.LlmEngine
import com.magicconch.survival.llm.ModelManager
import com.magicconch.survival.llm.Prompts
import com.magicconch.survival.llm.Turn
import com.magicconch.survival.location.Geo
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Source(val articleId: String, val label: String)

data class ChatMsg(
    val id: Long,
    val fromUser: Boolean,
    val text: String,
    val sources: List<Source> = emptyList(),
    val alert: Triage.Alert? = null,
    val streaming: Boolean = false,
    val note: String? = null,
)

class ChatViewModel(app: Application) : AndroidViewModel(app) {
    private val sa = app as SurvivalApp
    private val _msgs = MutableStateFlow<List<ChatMsg>>(emptyList())
    val msgs: StateFlow<List<ChatMsg>> = _msgs
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy
    private var job: Job? = null
    private var nextId = 1L

    val llmState get() = sa.llm.state
    val modelState get() = sa.models.state

    /** 모델이 설치되어 있고 아직 올라가 있지 않다면 메모리에 올린다. */
    fun ensureLoaded() {
        if (!sa.models.isInstalled) return
        val s = sa.llm.state.value
        if (s is LlmEngine.State.Unloaded) {
            viewModelScope.launch { sa.llm.load(sa.models.file.path) }
        }
    }

    fun retryLoad() {
        viewModelScope.launch { sa.llm.load(sa.models.file.path) }
    }

    fun newChat() {
        stop()
        _msgs.value = emptyList()
    }

    fun stop() {
        sa.llm.cancel()
        job?.cancel()
        _busy.value = false
        _msgs.value = _msgs.value.map { if (it.streaming) it.copy(streaming = false) else it }
    }

    private fun situation(): String {
        val ctx: Context = getApplication()
        val sb = StringBuilder()
        sb.append("시각 ").append(SimpleDateFormat("M월 d일 HH:mm", Locale.KOREA).format(Date()))
        val bi: Intent? = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val lvl = bi?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = bi?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        if (lvl >= 0) sb.append(", 배터리 ").append(lvl * 100 / scale).append("%")
        val fix = sa.location.fix.value
        if (fix != null) {
            sb.append(", 위치 ").append(Geo.formatCoord(fix.lat, fix.lon, false))
            Geo.minutesUntilSunset(fix.lat, fix.lon)?.let {
                if (it >= 0) sb.append(", 일몰까지 ").append(it / 60).append("시간 ").append(it % 60).append("분")
                else sb.append(", 해가 진 시간")
            }
        }
        return sb.toString()
    }

    fun send(text: String) {
        val q = text.trim()
        if (q.isEmpty() || _busy.value) return
        val kb = sa.kb
        val alert = Triage.detect(q)
        val hits = if (sa.prefs.useRag) kb.search(q, k = 4, perArticle = 2) else emptyList()
        val sources = hits.map { it.chunk.article }.distinctBy { it.id }
            .map { Source(it.id, it.title) }
        val history = _msgs.value.chunked2()
        val userMsg = ChatMsg(nextId++, true, q)
        val aId = nextId++
        _msgs.value = _msgs.value + userMsg

        val ready = sa.llm.isReady
        if (!ready) {
            // 모델이 없거나 아직 로딩 중: 검색 결과만 보여주는 오프라인 모드
            val body = if (hits.isEmpty()) "관련된 가이드를 찾지 못했습니다. 다른 표현으로 다시 검색해 보세요."
            else hits.take(3).joinToString("\n\n") { "## ${it.chunk.article.title} · ${it.chunk.heading}\n${it.chunk.text}" }
            val note = when (sa.llm.state.value) {
                is LlmEngine.State.Loading -> "AI 모델을 불러오는 중입니다. 지금은 가이드 검색 결과만 보여드립니다."
                else -> if (sa.models.isInstalled) "AI가 꺼져 있어 가이드 검색 결과만 보여드립니다." else "AI 모델이 설치되지 않아 가이드 검색 결과만 보여드립니다. (설정에서 설치)"
            }
            _msgs.value = _msgs.value + ChatMsg(aId, false, body, sources, alert, note = note)
            if (sa.models.isInstalled) ensureLoaded()
            return
        }

        _msgs.value = _msgs.value + ChatMsg(aId, false, "", sources, alert, streaming = true)
        _busy.value = true
        job = viewModelScope.launch {
            try {
                val prompt = Prompts.build(q, hits, situation())
                var last = ""
                sa.llm.generate(Prompts.SYSTEM, history, prompt).collect { acc ->
                    last = acc
                    update(aId) { it.copy(text = acc) }
                }
                update(aId) { it.copy(text = last.ifBlank { "답변을 생성하지 못했습니다." }, streaming = false) }
            } catch (t: kotlinx.coroutines.CancellationException) {
                update(aId) { it.copy(streaming = false) }
            } catch (t: Throwable) {
                update(aId) { it.copy(text = it.text.ifBlank { "오류: ${t.message}" }, streaming = false, note = "생성 중 오류가 발생했습니다.") }
            } finally {
                _busy.value = false
            }
        }
    }

    private fun update(id: Long, f: (ChatMsg) -> ChatMsg) {
        _msgs.value = _msgs.value.map { if (it.id == id) f(it) else it }
    }

    /** 직전 대화 2턴만 시드로 사용(컨텍스트 폭주 방지). */
    private fun List<ChatMsg>.chunked2(): List<Turn> {
        val out = ArrayList<Turn>()
        var i = 0
        while (i < size - 1) {
            val u = this[i]; val a = this[i + 1]
            if (u.fromUser && !a.fromUser && a.note == null && a.text.isNotBlank() && !a.streaming) {
                out += Turn(u.text, a.text.take(1200)); i += 2
            } else i++
        }
        return out.takeLast(2)
    }
}

private val quick = listOf(
    "길을 잃었어요", "출혈이 멈추지 않아요", "물을 어떻게 정수하죠?", "저체온증 증상과 대처",
    "뱀에 물렸어요", "불을 피우는 방법", "지진이 났어요", "구조 신호 보내는 법",
)

@Composable
fun ChatScreen(onOpenArticle: (String) -> Unit, onOpenSettings: () -> Unit, vm: ChatViewModel = viewModel()) {
    val msgs by vm.msgs.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val llm by vm.llmState.collectAsStateWithLifecycle()
    val model by vm.modelState.collectAsStateWithLifecycle()
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(Unit) { vm.ensureLoaded() }
    LaunchedEffect(msgs.size, msgs.lastOrNull()?.text?.length) {
        if (msgs.isNotEmpty()) listState.animateScrollToItem(msgs.size - 1)
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        // 상태 배너
        val banner: String? = when {
            model !is ModelManager.State.Installed -> "AI 모델이 설치되지 않았습니다. 지금은 가이드 검색 모드입니다."
            llm is LlmEngine.State.Loading -> "AI 모델을 불러오는 중… (처음엔 수십 초 걸릴 수 있어요)"
            llm is LlmEngine.State.Error -> "모델 로딩 오류: " + (llm as LlmEngine.State.Error).message
            llm is LlmEngine.State.Unloaded -> "AI가 꺼져 있습니다."
            else -> null
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("AI 상담", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (llm is LlmEngine.State.Ready) Text("● ${(llm as LlmEngine.State.Ready).backend}", color = Moss, fontSize = 12.sp)
            IconButton(onClick = { vm.newChat() }) { Icon(Icons.Default.Add, contentDescription = "새 대화") }
        }
        if (banner != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp)).padding(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (llm is LlmEngine.State.Loading) CircularProgressIndicator(Modifier.padding(end = 10.dp).size(24.dp), strokeWidth = 2.dp)
                Text(banner, fontSize = 13.sp, modifier = Modifier.weight(1f))
                if (model !is ModelManager.State.Installed) TextButton(onClick = onOpenSettings) { Text("설치") }
                else if (llm is LlmEngine.State.Error || llm is LlmEngine.State.Unloaded) TextButton(onClick = { vm.retryLoad() }) { Text("다시 시도") }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (msgs.isEmpty()) {
                Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center) {
                    Text("무엇을 도와드릴까요?", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text("인터넷 없이 기기 안에서 답합니다. 위급하면 먼저 119에 신고하세요.", color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp, bottom = 14.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        quick.chunked(2).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { q -> AssistChip(onClick = { vm.send(q) }, label = { Text(q, fontSize = 13.sp) }) }
                            }
                        }
                    }
                }
            } else {
                LazyColumn(state = listState, contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
                    items(msgs, key = { it.id }) { m -> MessageBubble(m, onOpenArticle) }
                }
            }
        }

        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                value = input, onValueChange = { input = it },
                modifier = Modifier.weight(1f), placeholder = { Text("상황을 적어주세요") },
                maxLines = 4, shape = RoundedCornerShape(20.dp),
            )
            if (busy) {
                Button(onClick = { vm.stop() }, colors = ButtonDefaults.buttonColors(containerColor = Sos, contentColor = androidx.compose.ui.graphics.Color.White)) {
                    Icon(Icons.Default.Stop, contentDescription = "중지")
                }
            } else {
                Button(onClick = { vm.send(input); input = "" }, enabled = input.isNotBlank()) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "보내기")
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(m: ChatMsg, onOpenArticle: (String) -> Unit) {
    if (m.fromUser) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Text(m.text, modifier = Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f), RoundedCornerShape(16.dp)).padding(12.dp), fontSize = 15.sp)
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        m.alert?.let { a ->
            Column(Modifier.fillMaxWidth().background(Color0x33Sos, RoundedCornerShape(12.dp)).padding(12.dp)) {
                Text("🚨 " + a.headline, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                TextButton(onClick = { onOpenArticle(a.articleId) }) { Text("응급 프로토콜 열기") }
            }
        }
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp)).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            m.note?.let { Text(it, fontSize = 12.sp, color = Amber) }
            if (m.text.isEmpty() && m.streaming) Text("생각 중…", color = MaterialTheme.colorScheme.onSurfaceVariant)
            else MarkdownText(m.text)
        }
        if (m.sources.isNotEmpty() && !m.streaming) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("근거", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                m.sources.forEach { s ->
                    AssistChip(onClick = { onOpenArticle(s.articleId) }, label = { Text(s.label, fontSize = 12.sp) })
                }
            }
        }
    }
}

private val Color0x33Sos = androidx.compose.ui.graphics.Color(0x33E53935)
