package com.magicconch.survival.llm

import android.app.ActivityManager; import android.content.Context; import com.google.ai.edge.litertlm.*; import com.magicconch.survival.data.Prefs; import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*; import kotlinx.coroutines.sync.*

data class Turn(val user: String, val model: String)

/** LiteRT-LM 래퍼: GPU→CPU 폴백, 턴마다 새 Conversation(직전 몇 턴만 시드)으로 컨텍스트 누적을 막는다. */
class LlmEngine(private val ctx: Context, private val prefs: Prefs) {
    sealed interface State {
        data object Unloaded : State
        data object Loading : State
        data class Ready(val backend: String, val lastStat: String? = null) : State // lastStat: 직전 생성 속도(예: "12.3자/s")
        data class Error(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Unloaded)
    val state: StateFlow<State> = _state
    val isReady: Boolean get() = _state.value is State.Ready
    private var engine: Engine? = null
    private var current: Conversation? = null
    private val lock = Mutex()

    suspend fun load(modelPath: String) = lock.withLock {
        if (engine?.isInitialized() == true) return@withLock
        val mi = ActivityManager.MemoryInfo().also { (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }
        // 가중치는 mmap 되므로 파일 크기만큼 여유 RAM이 필요하지 않다. 시스템이 이미 저메모리 상태일 때만 거부(권장 8GB 기기에서도 로드되게).
        if (mi.lowMemory) return@withLock run { _state.value = State.Error("메모리 부족: 다른 앱을 닫고 다시 시도") }
        _state.value = State.Loading
        _state.value = withContext(Dispatchers.Default) {
            val mode = prefs.backendMode
            var last: Throwable? = null
            for (name in if (mode == "cpu" || mode == "gpu") listOf(mode) else if (prefs.gpuBroken) listOf("cpu") else listOf("gpu", "cpu")) {
                prefs.llmInitBackend = name // 초기화 중 네이티브 크래시면 다음 실행에서 SurvivalApp 이 GPU 를 끈다
                prefs.llmInitPending = true
                runCatching { Engine(EngineConfig(modelPath = modelPath, backend = if (name == "gpu") Backend.GPU() else Backend.CPU(), maxNumTokens = 6144, cacheDir = ctx.cacheDir.path)).apply { initialize() } }
                    .also { prefs.llmInitPending = false }
                    .onSuccess { engine = it; return@withContext State.Ready(name.uppercase()) }
                    .onFailure { last = it; if (name == "gpu" && mode == "auto") prefs.gpuBroken = true }
            }
            State.Error(last?.message ?: "모델을 불러오지 못했습니다")
        }
    }

    /** [prompt] 의 답을 누적 문자열로 흘려보낸다. [history] 는 직전 몇 턴(RAG 제외 순수 Q/A)만. */
    fun generate(system: String, history: List<Turn>, prompt: String): Flow<String> = flow {
        val e = engine ?: error("모델이 로드되지 않았습니다")
        current?.runCatching { close() }
        val conv = e.createConversation(ConversationConfig(systemInstruction = Contents.of(system),
            initialMessages = history.flatMap { listOf(Message.user(it.user), Message.model(it.model)) },
            samplerConfig = SamplerConfig(topK = 40, topP = 0.9, temperature = 0.3),
            maxOutputToken = prefs.maxOutputTokens, thinkingConfig = ThinkingConfig(enableThinking = prefs.thinking)))
        current = conv
        val start = System.nanoTime()
        var acc = ""
        conv.sendMessageAsync(prompt).collect { msg ->
            val piece = msg.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
            if (piece.isEmpty()) return@collect
            acc = if (piece.length > acc.length && piece.startsWith(acc)) piece else acc + piece // 델타/누적 모두 처리
            emit(acc)
        }
        val secs = (System.nanoTime() - start) / 1e9
        (_state.value as? State.Ready)?.let { if (secs > 0) _state.value = it.copy(lastStat = "%.1f자/s".format(acc.length / secs)) }
    }.flowOn(Dispatchers.Default)

    fun cancel() { runCatching { current?.cancelProcess() } }

    fun unload() {
        runCatching { current?.close() }; runCatching { engine?.close() }
        current = null; engine = null
        _state.value = State.Unloaded
    }
}
