package com.magicconch.survival.llm

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import com.magicconch.survival.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 한 번의 대화 턴 이전 기록(질문/답변 텍스트). RAG 컨텍스트는 포함하지 않는다. */
data class Turn(val user: String, val model: String)

/**
 * LiteRT-LM 엔진 래퍼.
 *  - GPU 우선 → 실패하면 CPU 로 자동 폴백. 네이티브 크래시도 다음 실행에서 감지해 GPU 를 끈다.
 *  - 턴마다 새 Conversation 을 만들고 직전 대화 몇 개만 시드로 넣어, RAG 문맥이 누적되어 컨텍스트가 넘치는 일을 막는다.
 */
class LlmEngine(private val ctx: Context, private val prefs: Prefs) {

    sealed interface State {
        data object Unloaded : State
        data object Loading : State
        data class Ready(val backend: String) : State
        data class Error(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Unloaded)
    val state: StateFlow<State> = _state

    private var engine: Engine? = null
    private var current: Conversation? = null
    private val lock = Mutex()

    val isReady: Boolean get() = _state.value is State.Ready

    suspend fun load(modelPath: String) = lock.withLock {
        if (engine?.isInitialized() == true) return@withLock
        _state.value = State.Loading
        withContext(Dispatchers.Default) {
            val order = when (prefs.backendMode) {
                "cpu" -> listOf("cpu")
                "gpu" -> listOf("gpu")
                else -> if (prefs.gpuBroken) listOf("cpu") else listOf("gpu", "cpu")
            }
            var last: Throwable? = null
            for (name in order) {
                try {
                    prefs.llmInitBackend = name
                    prefs.llmInitPending = true
                    val cfg = EngineConfig(
                        modelPath = modelPath,
                        backend = if (name == "gpu") Backend.GPU() else Backend.CPU(),
                        maxNumTokens = 6144,
                        cacheDir = ctx.cacheDir.path,
                    )
                    val e = Engine(cfg)
                    e.initialize()
                    engine = e
                    prefs.llmInitPending = false
                    _state.value = State.Ready(name.uppercase())
                    return@withContext
                } catch (t: Throwable) {
                    prefs.llmInitPending = false
                    last = t
                    if (name == "gpu" && prefs.backendMode == "auto") prefs.gpuBroken = true
                }
            }
            _state.value = State.Error(last?.message ?: "모델을 불러오지 못했습니다")
        }
    }

    /**
     * 질문 [prompt] 에 대한 답을 토큰 단위로 흘려보낸다.
     * [history] 는 직전 몇 턴(순수 Q/A)만 전달한다.
     */
    fun generate(system: String, history: List<Turn>, prompt: String): Flow<String> = flow {
        val e = engine ?: error("모델이 로드되지 않았습니다")
        current?.runCatching { close() }
        val seed = history.flatMap { listOf(Message.user(it.user), Message.model(it.model)) }
        val conv = e.createConversation(
            ConversationConfig(
                systemInstruction = Contents.of(system),
                initialMessages = seed,
                samplerConfig = SamplerConfig(topK = 40, topP = 0.9, temperature = 0.3),
                maxOutputToken = prefs.maxOutputTokens,
                thinkingConfig = ThinkingConfig(enableThinking = prefs.thinking),
            )
        )
        current = conv
        var acc = ""
        conv.sendMessageAsync(prompt).collect { msg ->
            val piece = msg.plainText()
            if (piece.isEmpty()) return@collect
            // 델타/누적 어느 쪽으로 오든 안전하게 처리
            acc = if (piece.length > acc.length && piece.startsWith(acc)) piece else acc + piece
            emit(acc)
        }
    }.flowOn(Dispatchers.Default)

    fun cancel() {
        runCatching { current?.cancelProcess() }
    }

    fun unload() {
        runCatching { current?.close() }
        runCatching { engine?.close() }
        current = null
        engine = null
        _state.value = State.Unloaded
    }

    private fun Message.plainText(): String =
        contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
}
