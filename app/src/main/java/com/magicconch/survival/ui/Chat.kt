package com.magicconch.survival.ui

import androidx.compose.foundation.layout.heightIn

import androidx.compose.foundation.layout.FlowRow

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.core.content.FileProvider
import com.magicconch.survival.llm.ImageUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.foundation.background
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.AssistChip
import com.magicconch.survival.ui.Button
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
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.res.stringResource
import com.magicconch.survival.R
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.i18n.localized
import androidx.compose.foundation.gestures.scrollBy
import com.magicconch.survival.diary.DiaryContext
import com.magicconch.survival.diary.labelRes
import com.magicconch.survival.kb.HybridRetriever
import com.magicconch.survival.kb.Triage
import com.magicconch.survival.llm.ContextSizing
import com.magicconch.survival.llm.HistoryWindow
import com.magicconch.survival.llm.LlmEngine
import com.magicconch.survival.llm.ModelManager
import com.magicconch.survival.llm.PromptPlanner
import com.magicconch.survival.llm.AppSnapshots
import com.magicconch.survival.agent.DirectAnswer
import com.magicconch.survival.agent.ShortTurn
import com.magicconch.survival.agent.AgentInput
import com.magicconch.survival.agent.AgentOutput
import com.magicconch.survival.agent.AgentTurn
import com.magicconch.survival.agent.Topics
import com.magicconch.survival.decide.DecisionTurn
import com.magicconch.survival.llm.Turn
import com.magicconch.survival.power.PowerPolicy
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

data class Source(val articleId: String, val label: String)

data class ChatMsg(
    val id: Long,
    val fromUser: Boolean,
    val text: String,
    val sources: List<Source> = emptyList(),
    val alert: Triage.Alert? = null,
    val streaming: Boolean = false,
    val note: String? = null,
    val image: Bitmap? = null,
    /** 이 답을 만들 때 참고한 일지 건수. 0 이면 일지를 쓰지 않았다. */
    val diaryRefs: Int = 0,
    /** 기록에서 불러온 말인데 사진을 붙였었다. 사진은 기록에 남지 않는다. */
    val photoGone: Boolean = false,
    val fromInventory: Boolean = false,
)

class ChatViewModel(app: Application) : AndroidViewModel(app) {
    private val sa = app as SurvivalApp
    private val _msgs = MutableStateFlow<List<ChatMsg>>(emptyList())
    val msgs: StateFlow<List<ChatMsg>> = _msgs
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy
    private var job: Job? = null
    private var nextId = 1L
    private val lc: Context get() = getApplication<Application>().localized()
    private val retriever by lazy { HybridRetriever(sa.kb, sa.packs.library) }
    private val historyWindow = HistoryWindow()

    /**
     * 이 대화에서 사용자가 한 말 전부(오래된 것부터). 모델에게 보내는 이전 대화는 컨텍스트에 맞춰 잘리지만,
     * "전화가 안 터져", "라이터가 없어" 같은 사정은 대화가 길어져도 잊으면 안 된다. 턴을 조립할 때 이것으로 사정을 읽는다.
     */
    private val said = ArrayList<String>()

    /**
     * [said] 가운데 판단기가 곤란한 사정이라고 본 말([AgentOutput.plight]). 낱말 규칙에 걸리지 않는 말("강아지가 초콜릿을 먹었어")이라
     * 다시 읽어서는 알 수 없고, 판단기의 답은 그 턴에만 있다. 다음 말을 곤란한 대화 가운데 한 말로 보는 데 쓴다.
     */
    private val plights = HashSet<String>()

    private val _pending = MutableStateFlow<ImageUtil.Prepared?>(null)
    /** 보내기 전에 첨부해 둔 사진. */
    val pending: StateFlow<ImageUtil.Prepared?> = _pending
    val visionSupported: Boolean get() = sa.models.spec.vision

    fun attach(uri: Uri) {
        viewModelScope.launch {
            val p = withContext(Dispatchers.IO) { ImageUtil.prepare(getApplication(), uri) }
            _pending.value = p
            if (p == null) Toast.makeText(getApplication(), lc.getString(R.string.ch_photo_load_failed), Toast.LENGTH_SHORT).show()
        }
    }

    fun clearImage() { _pending.value = null }

    // ---------- 대화 기록 ----------

    private val store get() = sa.chatHistory
    val history get() = store.chats

    /** 지금 화면의 대화가 기록에 저장된 id. 아직 한 번도 저장하지 않았으면 null. */
    var currentChatId: Long? = null
        private set

    /** 지금 대화를 기록에 남긴다. 사용자가 한 말이 없으면 남기지 않는다. 답이 나오는 중인 말풍선은 빼고 남긴다. */
    private fun persist() {
        val list = _msgs.value.filter { !it.streaming }
        val first = list.firstOrNull { it.fromUser } ?: return
        val now = System.currentTimeMillis()
        val id = currentChatId ?: now.also { currentChatId = it }
        val title = first.text.replace(Regex("\\s+"), " ").trim().ifEmpty { "📷" }.take(ChatHistoryStore.TITLE_CHARS)
        val chat = SavedChat(id, title, now, list.map {
            SavedMsg(it.fromUser, it.text, it.sources, it.note, it.alert, it.diaryRefs,
                hadImage = it.image != null || it.photoGone, fromInventory = it.fromInventory)
        })
        viewModelScope.launch(Dispatchers.IO) { store.save(chat) }
    }

    /** 화면과 대화 문맥을 비운다. 기록은 건드리지 않는다. */
    private fun reset() {
        _msgs.value = emptyList()
        currentChatId = null
        retriever.reset()
        historyWindow.reset()
        said.clear()
        plights.clear()
    }

    /**
     * 기록에 남긴 대화를 불러와 이어 말한다. 이전 대화와 사용자가 말한 사정은 다시 채우고,
     * 검색기가 붙잡아 둔 문서와 판단기가 본 곤란한 사정은 그 턴에만 있던 값이라 새로 시작한다.
     */
    fun resume(id: Long) {
        if (id == currentChatId) return
        val chat = store.get(id) ?: return
        stop()
        persist()
        reset()
        // 번호는 계속 늘린다. 멈춘 답이 뒤늦게 정리될 때 불러온 말과 번호가 겹치지 않게 한다.
        _msgs.value = chat.msgs.map {
            ChatMsg(nextId++, it.fromUser, it.text, it.sources, it.alert, note = it.note, diaryRefs = it.diaryRefs,
                photoGone = it.hadImage && it.fromUser, fromInventory = it.fromInventory)
        }
        chat.msgs.filter { it.fromUser && it.text.isNotBlank() }.forEach { said += it.text.trim() }
        currentChatId = id
    }

    fun deleteChat(id: Long) {
        if (id == currentChatId) { stop(); reset() }
        viewModelScope.launch(Dispatchers.IO) { store.remove(id) }
    }

    fun deleteAllChats() {
        stop()
        reset()
        viewModelScope.launch(Dispatchers.IO) { store.clear() }
    }

    val llmState get() = sa.llm.state
    val modelState get() = sa.models.state

    /** 모델이 설치되어 있고 아직 올라가 있지 않다면 메모리에 올린다. */
    fun ensureLoaded() {
        if (!sa.models.isInstalled) return
        val s = sa.llm.state.value
        if (s is LlmEngine.State.Unloaded) {
            viewModelScope.launch { sa.llm.loadModel(sa.models) }
        }
    }

    fun retryLoad() {
        viewModelScope.launch { sa.llm.loadModel(sa.models) }
    }

    /** 내장 재난 대처 요령을 대화에 바로 보여 준다(AI 호출 없음, 모델 상태와 무관). */
    fun showGuide(g: com.magicconch.survival.kb.DisasterGuide) {
        if (_busy.value) return
        val src = g.articleId?.let { id -> sa.kb.article(id)?.let { listOf(Source(it.id, it.title)) } } ?: emptyList()
        _msgs.value = _msgs.value +
            ChatMsg(nextId++, true, lc.getString(R.string.ch_guide_user_msg, g.emoji, lc.getString(g.titleRes))) +
            ChatMsg(nextId++, false, com.magicconch.survival.kb.DisasterGuides.markdown(getApplication(), g.id), src, note = lc.getString(R.string.ch_guide_note))
        persist()
    }

    /** 지금 대화는 기록에 남겨 두고 새 대화를 연다. */
    fun newChat() {
        stop()
        persist()
        reset()
    }

    fun stop() {
        sa.llm.cancel()
        job?.cancel()
        _busy.value = false
        _msgs.value = _msgs.value.map { if (it.streaming) it.copy(streaming = false) else it }
    }

    /** [searchKey] 가 있으면 검색과 응급 감지는 [text] 대신 이것으로 한다. 빠른 질문 칩이 쓴다. */
    fun sendForecast(summary: String) {
        if (_busy.value) return
        val journey = summary.startsWith(lc.getString(R.string.jy_title))
        val label = lc.getString(if (journey) R.string.jy_title else R.string.fs_prompt)
        val id = nextId++
        val answerId = nextId++
        val canGenerate = sa.models.isInstalled
        _msgs.value = _msgs.value + ChatMsg(id, true, label) +
            ChatMsg(answerId, false, summary, streaming = canGenerate)
        said += label
        if (!canGenerate) {
            persist()
            return
        }
        _busy.value = true
        job = viewModelScope.launch {
            try {
                ensureLoaded()
                val ready = sa.llm.state.first { it is LlmEngine.State.Ready || it is LlmEngine.State.Error }
                if (ready is LlmEngine.State.Ready) {
                    val language = com.magicconch.survival.i18n.AppLocale.englishName(sa.prefs.language)
                    sa.llm.generate(
                        if (journey) "Using only the provided walking plan, explain the route tradeoff and the most important unresolved stop or resource constraint in $language. Do not infer access, potability, shelter availability or safety. Keep all numbers as supplied. Three sentences."
                        else "Use only the supplied forecast. Explain the first constraint and one way to conserve resources in $language. Do not invent missing values or recalculate. Two sentences.",
                        emptyList(), "$summary\n$label", outputLimit = 160,
                    ).conflate().collect { text -> update(answerId) { it.copy(text = "$summary\n\n$text") } }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                update(answerId) { it.copy(text = summary, note = lc.getString(R.string.ch_error_note)) }
            } finally {
                update(answerId) { it.copy(streaming = false) }
                _busy.value = false
                persist()
            }
        }
    }

    fun send(text: String, searchKey: String? = null) {
        // 사진을 붙인 뒤 설정에서 이미지 미지원 모델로 바꾸면 첨부가 화면에서 숨겨진다. 보이지 않는 사진을 보내지 않는다.
        val img = _pending.value?.takeIf { visionSupported }
        val typed = text.trim()
        if ((typed.isEmpty() && img == null) || _busy.value) return
        val q = typed.ifEmpty { "이 사진 속 상황을 보고 어떻게 해야 하는지 알려주세요." }
        _pending.value = null
        val alert = Triage.detect(searchKey ?: q, com.magicconch.survival.i18n.AppLocale.effectiveCode(sa.prefs.language))
        val saver = sa.power.isActive
        // 모델이 아직 안 올라왔으면 0 이다. 그때는 검색 결과만 보여 주므로 기본 크기로 고른다.
        val ctxTokens = sa.llm.contextTokens.takeIf { it > 0 } ?: ContextSizing.MIN_TOKENS
        // 일지는 질문이 일지를 가리키거나 일지의 낱말과 여러 개 겹칠 때만 붙는다. 사진만 보낸 턴에는 붙이지 않는다.
        val today = java.time.LocalDate.now()
        val diarySel = if (sa.prefs.aiReadsDiary && typed.isNotEmpty()) {
            DiaryContext.select(q, sa.diary.entries.value, today, PowerPolicy.diaryEntries(saver, ctxTokens))
        } else DiaryContext.NONE
        val moodLabel = { m: com.magicconch.survival.diary.Mood -> lc.getString(m.labelRes()) }
        val diaryLimit = PowerPolicy.diaryChars(saver, ctxTokens)
        val history = _msgs.value.chunked2(ctxTokens)
        // 직전 답의 원문. 이전 대화로 보내는 답은 길면 잘려 답 끝의 되물음이 빠지므로, 이번 말이 그 물음에 대한 답인지는 이것으로 본다.
        val lastAnswer = _msgs.value.lastOrNull()?.takeIf { !it.fromUser && it.note == null && !it.streaming }?.text?.takeIf { it.isNotBlank() }
        val saidBefore = said.toList()
        if (typed.isNotEmpty()) said += typed
        val userMsg = ChatMsg(nextId++, true, typed, image = img?.thumb)
        val aId = nextId++
        _msgs.value = _msgs.value + userMsg + ChatMsg(aId, false, "", alert = alert, streaming = true)
        _busy.value = true

        job = viewModelScope.launch {
            try {
                val lang = com.magicconch.survival.i18n.AppLocale.effectiveCode(sa.prefs.language)
                val topics = Topics.detect(q)
                val initial = if (img == null && alert == null && searchKey == null && lang == "ko" &&
                    !diarySel.explicit && retriever.standing == null) AppSnapshots.take(sa, topics, false) else null
                if (initial != null) {
                    val direct = withContext(Dispatchers.Default) {
                        DirectAnswer.resolve(q, initial, saidBefore) ?: ShortTurn.direct(
                            AgentInput(q, contextTokens = ctxTokens, maxOutputTokens = 128,
                                snapshot = initial, topics = topics, said = saidBefore),
                        )?.let { DirectAnswer.Result(it, false) }
                    }
                    if (direct != null) {
                        retriever.reset()
                        update(aId) { it.copy(text = direct.text, streaming = false, fromInventory = direct.fromInventory) }
                        return@launch
                    }
                }
                // 사진만 보낸 경우 q 는 고정 문구라 검색어가 되지 못한다. 자료 팩은 파일을 읽으므로 화면 스레드 밖에서 찾는다.
                val searched = sa.prefs.useRag && typed.isNotEmpty()
                val hitLimit = PowerPolicy.ragCount(saver, alert != null, ctxTokens)
                val hits = if (searched) {
                    // 이번 말이 앞 대화와 어떻게 이어지는지(사정을 덧붙였는지, 되물음에 답했는지)는 낱말 색인만으로 알 수 없어 함께 넘긴다.
                    val link = AgentTurn.link(q, saidBefore, listOfNotNull(lastAnswer))
                    withContext(Dispatchers.IO) { retriever.retrieve(searchKey ?: q, alert, hitLimit, link) }
                } else emptyList()
                // 응급 카드는 뜨지 않았지만 앞 턴의 응급 상황을 이어 말하는 턴("눌렀는데도 안 멈춰").
                val ongoing = if (searched && alert == null) retriever.ongoing else null
                val emergency = alert != null || ongoing != null

                // 받아 둔 모델이 아직 안 올라와 있으면 이 질문으로 올리기 시작하고, 다 올라오면 그 모델로 답한다.
                // 올리는 동안은 빈 답변 말풍선(생각 중)과 상단의 불러오는 중 배너가 보인다.
                val llmNow = sa.llm.state.value
                if (sa.models.isInstalled && (llmNow is LlmEngine.State.Unloaded || llmNow is LlmEngine.State.Loading)) {
                    if (llmNow is LlmEngine.State.Unloaded) viewModelScope.launch { sa.llm.loadModel(sa.models) }
                    sa.llm.state.first { it is LlmEngine.State.Ready || it is LlmEngine.State.Error }
                }

                if (!sa.llm.isReady) {
                    // 모델이 없거나 올리지 못함: 검색 결과만 보여주는 오프라인 모드
                    val diaryBody = DiaryContext.entriesText(diarySel.entries, diaryLimit, moodLabel)
                        .let { if (it.isEmpty()) "" else "## ${lc.getString(R.string.tool_diary)}\n$it" }
                    val body = if (hits.isEmpty() && diaryBody.isEmpty()) lc.getString(R.string.ch_offline_none)
                    else (listOf(diaryBody) + hits.take(3).map { "## ${it.chunk.article.title} · ${it.chunk.heading}\n${it.chunk.text}" })
                        .filter { it.isNotEmpty() }.joinToString("\n\n")
                    val note = if (img != null) lc.getString(R.string.ch_note_photo_skipped) else when (sa.llm.state.value) {
                        is LlmEngine.State.Loading -> lc.getString(R.string.ch_note_loading)
                        else -> if (sa.models.isInstalled) lc.getString(R.string.ch_note_off) else lc.getString(R.string.ch_note_not_installed)
                    }
                    val sources = hits.map { it.chunk.article }.distinctBy { it.id }.map { Source(it.id, it.title) }
                    update(aId) { it.copy(text = body, sources = sources, note = note, streaming = false, diaryRefs = DiaryContext.keptCount(diarySel.entries, diaryLimit, moodLabel)) }
                    // 검색 결과만 보여 준 턴에는 답에 쓰인 문서가 없다. 앞 턴의 것이 남아 있지 않게 비운다.
                    if (searched) retriever.used(emptyList())
                    return@launch
                }

                // 대화 종류, 앱 데이터, 되물을 말, 컨텍스트 몫은 PC 실험실과 같은 AgentTurn 이 정한다.
                val snapshot = initial ?: AppSnapshots.take(sa, topics, emergency)
                val thinking = PowerPolicy.thinking(sa.prefs.thinking, saver)
                val input = AgentInput(
                    question = q,
                    langCode = lang,
                    langName = com.magicconch.survival.i18n.AppLocale.englishName(sa.prefs.language),
                    contextTokens = sa.llm.contextTokens.takeIf { it > 0 } ?: ctxTokens,
                    maxOutputTokens = PowerPolicy.maxOutputTokens(sa.prefs.maxOutputTokens, saver),
                    thinking = thinking,
                    concise = saver,
                    // 판단 문항을 통과하지 못한 작은 모델은 메모를 제대로 쓰지 못하고 답에 흘린다(LFM3 실측). 판단기와 같은 기준으로 가린다.
                    memo = sa.prefs.judgmentMemo && com.magicconch.survival.llm.TurnJudge.qualified(sa.models.spec.family),
                    emergency = emergency,
                    ongoing = ongoing != null,
                    card = (alert ?: ongoing)?.articleId,
                    // 이번 말이 잇지 않았어도 아직 떠나지 않은 응급("알았어 고마워"에 답하는 쪽이 알아야 한다). 검색하지 않은 턴에는 앞 턴의 값이 남아 있으니 쓰지 않는다.
                    standing = if (searched) retriever.standing?.articleId else null,
                    ragEnabled = sa.prefs.useRag,
                    hits = hits,
                    hasImage = img != null,
                    snapshot = snapshot,
                    topics = topics,
                    diaryExplicit = diarySel.explicit,
                    diary = { chars -> DiaryContext.render(diarySel, today, minOf(chars, diaryLimit), moodLabel) },
                    history = history,
                    tokenFactor = sa.llm.tokenFactor,
                    // 낮은 사양 등급 모델에는 짧은 규칙을 쓴다.
                    compact = sa.models.spec.tier == com.magicconch.survival.llm.ModelSpec.Tier.LOW,
                    said = saidBefore,
                    lastAnswer = lastAnswer,
                    anchor = if (searched) retriever.anchored else null,
                    inUse = if (searched) retriever.inUse else emptySet(),
                    plights = plights.toSet(),
                    hitLimit = hitLimit,
                    sections = retriever::sections,
                )
                fun diaryRefs(plan: PromptPlanner.Plan) =
                    if (plan.diaryUsed) DiaryContext.keptCount(diarySel.entries, minOf(plan.diaryChars, diaryLimit), moodLabel) else 0
                // 판단기는 이 블록 안에서만 새로 묻는다. 끝난 뒤에는 계산해 둔 답만 돌려주므로 넘쳐서 다시 조립할 때도 같은 것을 쓴다.
                // 턴을 조립하는 엔진. 결정 엔진은 쓸 수 없는 구성(판단기 없음, 작은 컨텍스트, 사진)이면 스스로 낱말 규칙 엔진에 맡긴다.
                val build: (AgentInput) -> AgentOutput = if (sa.prefs.decisionEngine) DecisionTurn::build else AgentTurn::build
                val short = if (searchKey == null) ShortTurn.build(input) else null
                val prepared = if (short == null && searched && sa.llm.judgeCalls > 0)
                    input.copy(candidates = withContext(Dispatchers.IO) { retriever.candidates() }) else input
                val (first, judge) = if (short != null) short to com.magicconch.survival.llm.TurnJudge.NONE
                    else sa.llm.withJudge { j -> build(prepared.copy(judge = j)) to j }
                first.decision?.let { Log.i("LlmDecision", it.line()) }
                update(aId) { it.copy(sources = first.plan.sources(), diaryRefs = diaryRefs(first.plan)) }
                // 턴이 정한 것을 다음 턴에 넘긴다: 근거로 붙인 문서와 판단기가 뺀 문서는 검색기에, 판단기가 곤란한 사정이라고 본 말은 여기에.
                if (searched) retriever.used(first.plan.hits.map { it.chunk.article.id }, first.dismissed)
                if (first.plight && typed.isNotEmpty()) plights += typed

                // acc 는 누적 문자열이라 중간값을 건너뛰어도 된다. 토큰마다 다시 그리지 않도록 화면 갱신 간격을 둔다.
                suspend fun answer(turn: AgentOutput) {
                    val plan = turn.plan
                    var last = ""
                    Log.i("LlmContext", "context=$ctxTokens estimatedInput=${plan.estimatedInputTokens} turns=${plan.history.size} hits=${plan.hits.size}")
                    sa.llm.generate(turn.system, plan.history, turn.user, img?.jpeg, turn.temperature,
                        // 사진의 실제 토큰 수와 생각 토큰은 어림에 맞지 않아, 글만 있는 턴으로만 배수를 고친다.
                        if (img == null && !thinking) plan.estimatedInputTokens else 0, turn.stable, turn.outputLimit).conflate().collect { acc ->
                        last = acc
                        // 판단 메모를 쓰는 동안은 빈 글이라 "생각 중"이 보인다.
                        update(aId) { it.copy(text = turn.shown(acc)) }
                        // 절전 중에는 화면을 덜 자주 다시 그린다.
                        delay(PowerPolicy.streamUpdateMs(sa.power.isActive))
                    }
                    // 모델이 시키지 않고 붙인 꼬리(되물음, "미리:" 줄)를 떼고, 코드가 정한 되물음을 붙인다. 이 글이 다음 턴의 이전 대화가 된다.
                    val final = turn.finish(last)
                    update(aId) { it.copy(text = final.ifBlank { lc.getString(R.string.ch_empty_answer) }, streaming = false) }
                }
                try {
                    answer(first)
                } catch (t: Throwable) {
                    // 토큰 수는 어림값이라 모델에 따라 넘칠 수 있다. 입력이 넘치면 답변이 시작되기 전에 실패하므로 줄여서 한 번 더 보낸다.
                    if (!PromptPlanner.isOverflow(t)) throw t
                    val smaller = withContext(Dispatchers.Default) { build(prepared.copy(judge = judge, freeScale = PromptPlanner.RETRY_SCALE)) }
                    update(aId) { it.copy(sources = smaller.plan.sources(), diaryRefs = diaryRefs(smaller.plan)) }
                    // 줄여서 다시 조립하면 붙인 문서가 줄 수 있다. 실제로 읽힌 것으로 고쳐 둔다.
                    if (searched) retriever.used(smaller.plan.hits.map { it.chunk.article.id })
                    answer(smaller)
                }
            } catch (t: kotlinx.coroutines.CancellationException) {
                // 답이 한 글자도 나오기 전에(자료를 고르거나 입력을 읽는 동안) 멈췄으면 빈 말풍선을 남기지 않는다.
                if (_msgs.value.any { it.id == aId && it.alert == null && it.text.isBlank() }) _msgs.value = _msgs.value.filterNot { it.id == aId }
                else update(aId) { it.copy(streaming = false) }
            } catch (t: Throwable) {
                update(aId) { it.copy(text = it.text.ifBlank { lc.getString(R.string.ch_error_text, t.message ?: "") }, streaming = false, note = lc.getString(R.string.ch_error_note)) }
            } finally {
                _busy.value = false
                persist()
            }
        }
    }

    private fun update(id: Long, f: (ChatMsg) -> ChatMsg) {
        _msgs.value = _msgs.value.map { if (it.id == id) f(it) else it }
    }

    private fun PromptPlanner.Plan.sources(): List<Source> =
        hits.map { it.chunk.article }.distinctBy { it.id }.map { Source(it.id, it.title) }

    /**
     * 다시 보낼 수 있는 이전 대화. 답변은 짧게 줄여 턴을 더 많이 담고, 그중 실제로 들어갈 턴은 [PromptPlanner] 가 남은 토큰으로 고른다.
     * 어느 턴부터 보낼지는 [HistoryWindow] 가 붙잡아 둔다. 턴마다 한 칸씩 밀면 llama.cpp 가 이전 대화를 매번 처음부터 다시 읽는다.
     */
    private fun List<ChatMsg>.chunked2(contextTokens: Int): List<Turn> {
        val saver = sa.power.isActive
        val turns = PowerPolicy.historyTurns(contextTokens, saver)
        val answerChars = PowerPolicy.historyAnswerChars(contextTokens, saver)
        val out = ArrayList<Turn>()
        var i = 0
        while (i < size - 1) {
            val u = this[i]; val a = this[i + 1]
            if (u.fromUser && !a.fromUser && a.note == null && a.text.isNotBlank() && !a.streaming) {
                out += Turn(u.text, PromptPlanner.shortenAnswer(a.text, answerChars)); i += 2
            } else i++
        }
        // 이전 대화를 캐시에서 다시 쓰는 모델일 때만 시작점을 붙잡는다. 그 밖에는(LiteRT, LFM3, 모델이 아직 없음) 최근 턴을 그대로 준다.
        return if (sa.llm.reusesHistory) historyWindow.select(out, turns, HistoryWindow.capTokens(contextTokens, sa.llm.tokenFactor)) else out.takeLast(turns)
    }
}


@Composable
fun ChatScreen(
    onOpenArticle: (String) -> Unit,
    onOpenSettings: () -> Unit,
    vm: ChatViewModel = viewModel(),
    onOpenSupplies: (() -> Unit)? = null,
) {
    val msgs by vm.msgs.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val llm by vm.llmState.collectAsStateWithLifecycle()
    // 내려받기 진행률마다 대화 화면 전체를 다시 그리지 않게 설치 여부만 본다.
    val modelState = vm.modelState.collectAsStateWithLifecycle()
    val modelMissing by remember { derivedStateOf { modelState.value !is ModelManager.State.Installed } }
    var input by remember { mutableStateOf("") }
    val pending by vm.pending.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val spec by LocalApp.current.models.selected.collectAsStateWithLifecycle()
    val vision = spec.vision
    var camUri by remember { mutableStateOf<Uri?>(null) }
    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> if (uri != null) vm.attach(uri) }
    val camLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) camUri?.let { vm.attach(it) } }
    val cameraGate = rememberCameraGate()
    val listState = rememberLazyListState()
    var showHistory by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }

    // 화면을 열기만 해서는 모델을 올리지 않는다. 배너의 불러오기 버튼이나 첫 질문을 보낼 때 올린다.
    // 답변 중에는 send 가 무시되므로 끝날 때까지 기다렸다가 보낸다.
    val app = LocalApp.current
    val asked by app.pendingChatQuestion.collectAsStateWithLifecycle()
    val forecast by app.pendingForecast.collectAsStateWithLifecycle()
    LaunchedEffect(asked, forecast, busy) {
        if (forecast != null && !vm.busy.value && app.pendingForecast.compareAndSet(forecast, null)) {
            vm.sendForecast(requireNotNull(forecast))
            return@LaunchedEffect
        }
        val q = asked
        // 화면의 busy 는 한 박자 늦을 수 있어, 질문을 비우기 전에 실제 상태를 본다.
        if (q != null && !vm.busy.value) {
            app.pendingChatQuestion.value = null
            vm.send(q)
        }
    }
    val animateScroll = !LocalReduceMotion.current
    LaunchedEffect(msgs.size) {
        if (msgs.isNotEmpty()) listState.scrollToItem(msgs.size - 1, animateScroll)
    }
    // 답변이 늘어나는 동안에는 애니메이션을 매번 다시 시작하지 않고 바로 맨 아래로 붙인다.
    // streaming 도 키에 넣어, 답변이 끝나며 나타나는 근거 칩까지 보이게 한다.
    LaunchedEffect(msgs.lastOrNull()?.text?.length, msgs.lastOrNull()?.streaming) {
        if (msgs.lastOrNull()?.fromUser == false && !listState.isScrollInProgress) listState.scrollBy(100_000f)
    }

    if (showHistory) {
        ChatHistoryPane(vm, onClose = { showHistory = false })
        return
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        // 상태 배너
        val banner: String? = when {
            modelMissing -> stringResource(R.string.ch_banner_not_installed)
            llm is LlmEngine.State.Loading -> stringResource(R.string.ch_banner_loading)
            llm is LlmEngine.State.Error -> stringResource(R.string.ch_banner_error, (llm as LlmEngine.State.Error).message)
            llm is LlmEngine.State.Unloaded -> stringResource(R.string.ch_banner_off)
            else -> null
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.ch_title), fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (llm is LlmEngine.State.Ready) Text("● ${(llm as LlmEngine.State.Ready).backend}", color = Moss, fontSize = 12.sp)
            IconButton(onClick = { showHistory = true }) { Icon(Icons.Default.History, contentDescription = stringResource(R.string.ch_history)) }
            IconButton(onClick = { vm.newChat() }) { Icon(Icons.Default.Add, contentDescription = stringResource(R.string.ch_new_chat)) }
        }
        if (banner != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).tile(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp)).padding(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (llm is LlmEngine.State.Loading) BusyIndicator(Modifier.padding(end = 10.dp).size(24.dp), strokeWidth = 2.dp)
                Text(banner, fontSize = 13.sp, modifier = Modifier.weight(1f))
                if (modelMissing) TextButton(onClick = onOpenSettings) { Text(stringResource(R.string.ch_install)) }
                else if (llm is LlmEngine.State.Unloaded) TextButton(onClick = { vm.retryLoad() }) { Text(stringResource(R.string.ch_load)) }
                else if (llm is LlmEngine.State.Error) TextButton(onClick = { vm.retryLoad() }) { Text(stringResource(R.string.ch_retry)) }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (msgs.isEmpty()) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.Center) {
                    Text(stringResource(R.string.ch_welcome), fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 14.dp))
                    // 글자를 크게 설정해도 칸이 화면 밖으로 밀리지 않게, 들어가는 만큼 줄을 바꿔 놓고 긴 문구는 칸 안에서 줄바꿈한다.
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        com.magicconch.survival.kb.QuickAsks.all.forEach { ask ->
                            val q = stringResource(ask.labelRes)
                            WrapChip(q) { vm.send(q, ask.searchKey) }
                        }
                    }
                    Text(stringResource(R.string.ch_guides_title), fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 18.dp, bottom = 2.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        com.magicconch.survival.kb.DisasterGuides.all.forEach { g ->
                            WrapChip("${g.emoji} ${stringResource(g.titleRes)}") { vm.showGuide(g) }
                        }
                    }
                }
            } else {
                LazyColumn(state = listState, contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
                    items(msgs, key = { it.id }) { m -> MessageBubble(m, onOpenArticle, onOpenSupplies) }
                }
            }
        }

        pending?.takeIf { vision }?.let { p ->
            Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.Top) {
                Image(p.thumb.asImageBitmap(), stringResource(R.string.ch_photo_attached), Modifier.size(72.dp).clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop)
                IconButton(onClick = { vm.clearImage() }) { Icon(Icons.Default.Close, stringResource(R.string.ch_photo_cancel)) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            // 이미지 인식을 지원하지 않는 모델에서는 사진 버튼 자체를 숨긴다.
            if (vision) {
                IconButton(onClick = {
                    cameraGate {
                        val f = File(File(ctx.cacheDir, "chat").also { it.mkdirs() }, "cam_${System.currentTimeMillis()}.jpg")
                        val u = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
                        camUri = u
                        runCatching { camLauncher.launch(u) }
                    }
                }, enabled = !busy) { Icon(Icons.Default.AddAPhoto, stringResource(R.string.ch_take_photo)) }
                IconButton(onClick = { pickLauncher.launch("image/*") }, enabled = !busy) { Icon(Icons.Default.PhotoLibrary, stringResource(R.string.ch_attach_photo)) }
            }
            val voiceLang = com.magicconch.survival.i18n.AppLocale.effectiveCode(LocalApp.current.prefs.language)
            var heard by remember { mutableStateOf("") }
            VoiceInputButton(
                languageTag = voiceLang, enabled = !busy,
                onText = { said -> input = if (input.isBlank()) said else input.trimEnd() + " " + said },
                onPartial = { heard = it },
            )
            OutlinedTextField(
                // 듣는 동안에는 중간 결과를 이어 붙여 보여 주기만 하고, 끝나면 확정된 글이 들어간다.
                value = if (heard.isEmpty()) input else listOf(input.trimEnd(), heard).filter { it.isNotEmpty() }.joinToString(" "),
                onValueChange = { if (heard.isEmpty()) input = it },
                modifier = Modifier.weight(1f), placeholder = { Text(stringResource(if (pending != null && vision) R.string.ch_hint_photo else R.string.ch_hint_default)) },
                maxLines = 4, shape = RoundedCornerShape(20.dp),
            )
            if (busy) {
                Button(onClick = { vm.stop() }, colors = ButtonDefaults.buttonColors(containerColor = Sos, contentColor = androidx.compose.ui.graphics.Color.White)) {
                    Icon(Icons.Default.Stop, contentDescription = stringResource(R.string.ch_stop))
                }
            } else {
                Button(onClick = { vm.send(input); input = "" }, enabled = input.isNotBlank() || (pending != null && vision)) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.ch_send))
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(m: ChatMsg, onOpenArticle: (String) -> Unit, onOpenSupplies: (() -> Unit)?) {
    if (m.fromUser) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Column(Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f), RoundedCornerShape(16.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                m.image?.let { Image(it.asImageBitmap(), stringResource(R.string.ch_photo_attached), Modifier.size(160.dp).clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop) }
                if (m.photoGone) Text("📷 " + stringResource(R.string.ch_history_photo_gone), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (m.text.isNotEmpty()) Text(m.text, fontSize = 15.sp)
            }
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        m.alert?.let { a ->
            Column(Modifier.fillMaxWidth().background(Color0x33Sos, RoundedCornerShape(12.dp)).padding(12.dp)) {
                Text("🚨 " + a.headline, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onOpenArticle(a.articleId) }) { Text(stringResource(R.string.ch_open_protocol)) }
                    // 손을 쓸 수 없는 응급 상황에서 절차를 바로 들을 수 있게 한다.
                    val app = LocalApp.current
                    val lang = remember { com.magicconch.survival.i18n.AppLocale.effectiveCode(app.prefs.language) }
                    remember(a.articleId, lang) { app.kb.article(a.articleId)?.let { app.guideText.localized(it, lang) } }?.let { art ->
                        SpeakButton(remember(art.id) { art.title + ".\n" + SpeechText.fromMarkdown(art.body) })
                    }
                }
            }
        }
        if (m.text.isNotEmpty() || m.streaming || m.note != null) {
            Column(Modifier.fillMaxWidth().tile(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                m.note?.let { Text(it, fontSize = 12.sp, color = Amber) }
                when {
                    m.fromInventory -> Text(m.text)
                    m.text.isEmpty() && m.streaming -> Text(stringResource(R.string.ch_thinking), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> MarkdownText(m.text)
                }
            }
        }
        if (m.fromInventory && onOpenSupplies != null) {
            AssistChip(onClick = onOpenSupplies, label = { Text(stringResource(R.string.tool_supplies)) })
        }
        if ((m.sources.isNotEmpty() || m.diaryRefs > 0) && !m.streaming) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (m.diaryRefs > 0) Text("📔 " + stringResource(R.string.dy_ai_used, m.diaryRefs), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (m.sources.isNotEmpty()) Text(stringResource(R.string.ch_sources), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                m.sources.forEach { s ->
                    AssistChip(onClick = { onOpenArticle(s.articleId) }, label = { Text(s.label, fontSize = 12.sp) })
                }
            }
        }
    }
}

private val Color0x33Sos = androidx.compose.ui.graphics.Color(0x33E53935)

/** 줄바꿈되는 칩. 머티리얼 칩은 높이가 정해져 있어 큰 글자에서 잘리므로, 글이 길면 칩이 세로로 늘어난다. */
@Composable
private fun WrapChip(label: String, onClick: () -> Unit) {
    androidx.compose.material3.Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = androidx.compose.ui.graphics.Color.Transparent,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.heightIn(min = 32.dp),
    ) {
        Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), contentAlignment = Alignment.CenterStart) {
            Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}
