package com.magicconch.survival.llm

import android.app.ActivityManager
import android.content.Context
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingMode
import com.google.ai.edge.litertlm.ThinkingConfig
import com.magicconch.survival.data.Prefs
import com.magicconch.survival.decide.DecisionTurn
import com.magicconch.survival.R
import com.magicconch.survival.i18n.localized
import com.magicconch.survival.power.PowerPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 추론 엔진 래퍼. 백엔드가 둘이다.
 *  - llama.cpp(GGUF): 우선 백엔드. Hexagon NPU → Adreno GPU → CPU 순으로 올려 보고, 앞 턴과 겹치는 입력은 다시 계산하지 않는다.
 *    가속 장치는 모델을 올린 뒤 남은 메모리로 컨텍스트를 고르고(NPU 32K, GPU 16K 까지), CPU 는 KV 캐시를 8비트로 줄여 8K 까지 쓴다.
 *  - LiteRT-LM(.litertlm): 호환 백엔드. 이전 버전에서 받은 파일을 그대로 쓰고, llama.cpp 가 이 기기에서 돌지 않으면
 *    받아 둔 같은 모델의 LiteRT 파일로 넘어간다. GPU 우선 → 실패하면 CPU 로 자동 폴백하고, 네이티브 크래시도 다음 실행에서 감지해 GPU 를 끈다.
 *
 * 어느 쪽이든 턴마다 직전 대화 몇 개만 넣어, RAG 문맥이 누적되어 컨텍스트가 넘치는 일을 막는다.
 */
class LlmEngine(private val ctx: Context, private val prefs: Prefs, private val powerSaver: () -> Boolean = { false }) {

    sealed interface State {
        data object Unloaded : State
        data object Loading : State
        data class Ready(val backend: String) : State
        data class Error(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Unloaded)
    val state: StateFlow<State> = _state

    /** 우선 백엔드. 이것이 있으면 [engine] 은 비어 있다. */
    @Volatile private var llama: LlamaSession? = null
    private var engine: Engine? = null
    private var current: Conversation? = null
    private val lock = Mutex()
    /** llama.cpp 세션은 한 번에 한 턴만 돈다. 멈춘 턴이 네이티브 코드에서 빠져나오기 전에 다음 턴이 들어오지 않게 한다. */
    private val llamaTurn = Mutex()
    /** unload 와 생성 종료가 서로 다른 스레드에서 엔진을 닫지 않게 묶는다. */
    private val closeLock = Any()
    @Volatile private var unloadPending = false
    /**
     * 돌고 있는 생성 흐름의 수. 멈춘 턴이 네이티브 코드에서 빠져나오기 전에 다음 질문이 시작될 수 있어 둘이 겹친다.
     * 하나가 끝났다고 '생성 끝'으로 보면 남은 하나가 쓰는 세션을 unload 가 닫는다. [closeLock] 안에서만 바꾼다.
     */
    private var activeFlows = 0

    val isReady: Boolean get() = _state.value is State.Ready

    /**
     * 이전 대화를 KV 캐시에서 다시 쓰는 모델이 올라와 있는지. 그때만 이전 대화의 시작점을 붙잡아 둘 값어치가 있다([HistoryWindow]).
     * LiteRT 와 기억의 뒷부분을 못 지우는 모델(LFM3)은 아니다.
     */
    val reusesHistory: Boolean get() = llama?.canDropTail == true

    /** llama.cpp 를 올린 장치("NPU", "GPU", 그 밖은 CPU). 판단을 한 턴에 몇 번 쓸지 정한다([TurnJudge.callsFor]). */
    @Volatile private var llamaDevice = ""

    /** llama.cpp 로 올린 모델의 계열([ModelSpec.family]). 판단을 맡겨도 되는 모델인지 가린다([TurnJudge.qualified]). */
    @Volatile private var llamaFamily = ""

    /**
     * 판단만 맡는 결정 모델([ModelCatalog.decision]). 받아 두었고 쓸 자리가 있을 때만 대화 모델과 다른 장치에 올린다([loadDecider]).
     * 대화 모델을 LiteRT 로 올렸을 때도 이것은 llama.cpp 로 돈다.
     */
    @Volatile private var decider: DecisionSession? = null

    /** 결정 모델을 올린 장치("NPU", "GPU", "CPU")와 충돌 기록에 남기는 그 이름([Prefs.decisionBusy]). */
    @Volatile private var deciderDevice = ""
    @Volatile private var deciderBackend = ""

    /** 대화 모델이 쓰는 장치("NPU", "GPU", "CPU"). LiteRT 로 올렸을 때도 적는다. 결정 모델은 이 장치를 피한다. */
    @Volatile private var chatDevice = ""

    /** 대화 모델이 판단을 맡을 수 있는지: 판단 시퀀스를 두고 올렸고, 판단 문항을 통과한 모델이다([TurnJudge.qualified]). */
    private fun chatJudges(): Boolean = llama?.canDecide == true && TurnJudge.qualified(llamaFamily)

    /** 지금 판단 물음을 누가 읽는지. */
    private fun judgeRoute(): JudgeRoute = JudgeRoute.of(prefs.judgeSource, chatJudges(), decider != null)

    /**
     * 지금 한 턴에 쓸 수 있는 판단 횟수. 0 이면 판단기 없이 낱말 규칙만으로 턴을 조립한다: 절전 중이거나, 판단을 맡을 모델이 없다.
     * 대화 모델은 LiteRT 로 올렸거나, 이 기기에서 판단기가 앱을 죽인 적이 있거나([Prefs.judgeBroken]), 판단 문항을 통과하지 못한
     * 모델이면([TurnJudge.qualified]) 맡지 못한다. 그때 결정 모델이 올라와 있으면 그것이 맡는다([JudgeRoute]).
     * 횟수는 읽는 모델이 올라간 장치의 속도로 정한다. 둘 다 읽을 때는 대화 모델의 장치를 따른다.
     * 결정 엔진을 켰으면 의도를 읽는 한 번을 더 쓴다([DecisionTurn.callsFor]).
     */
    val judgeCalls: Int get() = callsFor(judgeRoute())

    private fun callsFor(route: JudgeRoute): Int {
        if (route == JudgeRoute.NONE) return 0
        val device = if (route == JudgeRoute.MODEL) deciderDevice else llamaDevice
        return if (prefs.decisionEngine) DecisionTurn.callsFor(device, powerSaver()) else TurnJudge.callsFor(device, powerSaver())
    }

    /** 결정 모델이 올라와 있거나 올라오는 중인지. 그 파일을 지우기 전에 내려야 하는지 가린다. */
    val hasDecider: Boolean get() = decider != null || deciderLoading

    /** 결정 모델을 올리는 중인지([loadDecider]). 그 사이에 파일을 지우면 지운 파일을 올려 둔 채 남으므로 [hasDecider]가 함께 본다. */
    @Volatile private var deciderLoading = false

    /**
     * 판단 물음을 [source]가 읽게 바꾸면 모델을 다시 올려야 그대로 되는지. 누가 읽는지는 턴마다 정하므로([judgeRoute]) 둘 다 올라와 있으면
     * 바로 바뀐다. 결정 모델을 새로 올리거나, 쓰이지 않게 된 것을 내리는 일만 다시 올릴 때 한다.
     */
    fun judgeSourceNeedsReload(source: Int): Boolean {
        if (_state.value !is State.Ready) return false
        val wants = prefs.decisionPlaced && JudgeRoute.wantsModel(source, chatJudges())
        if (wants == hasDecider) return false
        // 다시 올려도 결정 모델이 올라오지 않는 기기면([attachDecider]) 알릴 것이 없다.
        return !wants || !(prefs.llamaBroken || prefs.decisionBroken(CrashRecovery.LLAMA))
    }

    /**
     * 모델을 내릴 때마다([closeNow]) 하나씩 는다. 결정 모델은 대화 모델이 '준비됨'이 된 뒤에 올라오므로, 그 사이에 내리라는 요청이
     * 지나갔으면 방금 올린 것을 붙이지 않고 닫는다. [closeLock] 안에서만 읽고 바꾼다.
     */
    private var epoch = 0

    private val _generating = MutableStateFlow(false)
    /** 답을 만드는 중인지. 추론은 앱에서 전력을 가장 많이 쓰는 일이라 앱 최적화 화면에 따로 보여 준다. */
    val generating: StateFlow<Boolean> = _generating

    /** 실제로 올라간 컨텍스트 길이(토큰). 입력을 이 크기에 맞춰 나눈다. 0 이면 아직 모른다. */
    var contextTokens: Int = 0
        private set

    /** 이 모델의 실제 토큰 수가 [TokenEstimate] 어림보다 몇 배 많은지. 답을 하나 만들 때마다 고친다. */
    @Volatile var tokenFactor: Double = 1.0
        private set

    /**
     * 선택된 모델을 올린다. GGUF 면 llama.cpp 로 올리고, 안 되면 받아 둔 같은 모델의 LiteRT 파일로 넘어간다.
     * LiteRT 파일을 골랐으면 설정(MTP·이미지)에 맞춰 LiteRT 로 올린다.
     */
    suspend fun loadModel(models: ModelManager) = lock.withLock {
        // 미뤄 둔 unload 가 아직 닫지 못했으면 생성이 멈출 때까지 기다린다. 아니면 닫힐 엔진을 '이미 올라감'으로 보고 건너뛴다.
        if (unloadPending) _generating.first { !it }
        if ((llama != null || engine?.isInitialized() == true) && _state.value is State.Ready) return@withLock
        _state.value = State.Loading
        val started = synchronized(closeLock) { epoch }
        withContext(Dispatchers.Default) {
            val spec = models.spec
            val failure = if (spec.runtime == ModelSpec.Runtime.LLAMA) {
                // 이 기기에서 llama.cpp 가 앱을 죽였으면 다시 올려 보지 않는다. 받아 둔 LiteRT 파일이 없으면 올리지 못했다고 알린다.
                val llamaFailure = if (prefs.llamaBroken) ctx.localized().getString(R.string.ch_llm_load_failed) else loadLlama(models.fileOf(spec), spec)
                val compat = models.installedCompat(spec)
                when {
                    llamaFailure == null -> null
                    compat == null -> llamaFailure
                    else -> {
                        Log.w(TAG, "llama.cpp failed ($llamaFailure); falling back to ${compat.fileName}")
                        loadLiteRt(models.fileOf(compat), compat, fallback = true)
                    }
                }
            } else {
                loadLiteRt(models.fileOf(spec), spec, fallback = false)
            }
            if (failure != null) {
                _state.value = State.Error(failure)
            } else {
                // 대화 모델은 이미 '준비됨'이다. 그 사이 시작된 llama.cpp 턴이 끝난 뒤에 올리고, 올리는 동안에는 턴이 기다린다.
                // 두 모델의 네이티브 코드가 겹쳐 돌지 않는다(LiteRT 로 올린 대화 모델의 생성은 이 잠금 밖이다).
                llamaTurn.withLock { loadDecider(models, started) }
            }
        }
    }

    /** 결정 모델을 올리고도 [bytes]와 여유분이 남는지. 모자란 채로 올리면 대화 모델이 답을 만들다 메모리 부족으로 죽는다. */
    private fun roomFor(bytes: Long): Boolean {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return mi.availMem - mi.threshold > bytes + DECIDER_HEADROOM
    }

    /**
     * 받아 둔 결정 모델을 올린다. 올리지 못해도 대화 모델은 그대로 돌고, 판단은 남은 쪽이 맡는다([judgeRoute]).
     *
     * 대화 모델이 쓰는 장치를 피해 남은 가속 장치에, 없으면 CPU 에 올린다([JudgeRoute.devices]): 대화가 NPU 면 GPU, GPU 면 NPU.
     * 자동([JudgeRoute.AUTO])에서 대화 모델이 판단을 맡을 수 있으면 쓰이지 않으므로 올리지 않는다.
     * 올리는 동안 장치의 이름을 적어 두어([Prefs.decisionBusy]), 거기서 앱이 죽으면 다음 실행부터 그 장치에는 올리지 않는다.
     * 기기에서 재 보지 못한 경로다. PC(CPU)에서는 llama-server 와 같은 확률을 내는 것까지 확인했다(docs/AI_DECISION.md 12.3).
     */
    private fun loadDecider(models: ModelManager, started: Int) {
        deciderLoading = true
        try {
            attachDecider(models, started)
        } finally {
            deciderLoading = false
        }
    }

    private fun attachDecider(models: ModelManager, started: Int) {
        synchronized(closeLock) {
            // 앞에서 올린 것이 남아 있으면 닫고 새로 올린다. 그것을 쓰는 턴이 돌고 있으면 그대로 둔다.
            if (decider != null) {
                if (activeFlows > 0) return
                runCatching { decider?.close() }
                decider = null
            }
        }
        if (prefs.decisionResident) prefs.decisionResident = false
        val file = models.decisionFile() ?: return
        // 메모리 배치에서 풀 밖으로 빼 둔 결정 모델은 올리지 않는다.
        if (!prefs.decisionPlaced) return
        if (!JudgeRoute.wantsModel(prefs.judgeSource, chatJudges())) return
        // llama.cpp 가 이 기기에서 앱을 죽였거나, 결정 모델이 CPU 에서도 앱을 죽였으면(마지막 자리다) 올리지 않는다.
        if (prefs.llamaBroken || prefs.decisionBroken(CrashRecovery.LLAMA)) return
        val found = LinkedHashMap<String, Pair<LlamaRuntime.Accel, String>>()
        try {
            // 대화 모델을 LiteRT 로 올렸으면 llama.cpp 라이브러리는 여기서 처음 올라온다.
            prefs.decisionBusy = CrashRecovery.decisionLoading(CrashRecovery.LLAMA)
            if (!LlamaRuntime.ensure(ctx)) return
            for (accel in LlamaRuntime.Accel.entries) {
                if (accel.label.equals(chatDevice, ignoreCase = true)) continue
                if (prefs.llamaAccelBroken(accel.backend) || prefs.decisionBroken(accel.backend)) continue
                prefs.decisionBusy = CrashRecovery.decisionLoading(accel.backend)
                LlamaRuntime.device(ctx, accel)?.let { found[accel.label] = accel to it }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "decision model: no runtime", t)
            return
        } finally {
            prefs.decisionBusy = ""
        }
        val threads = LlamaRuntime.threads()
        for (label in JudgeRoute.devices(found.keys.toList(), chatDevice)) {
            val tier = found[label]
            val backend = tier?.first?.backend ?: CrashRecovery.LLAMA
            if (!roomFor(file.length())) {
                Log.i(TAG, "decision model: not enough memory left, skipped")
                return
            }
            var wrongType = false
            prefs.decisionBusy = CrashRecovery.decisionLoading(backend)
            val session = try {
                DecisionSession.open(file.path, threads, tier?.second ?: "", wrongType = { wrongType = true })
            } catch (t: Throwable) {
                Log.w(TAG, "decision model load failed on $backend", t)
                null
            } finally {
                prefs.decisionBusy = ""
            }
            if (session == null) {
                if (wrongType) {
                    // 가져온 파일이 이 틀로 읽는 결정 모델이 아니다. 다른 장치에 올려도 같으므로 그만둔다.
                    Log.w(TAG, "decision model: the file is not a ${DecisionModels.TYPE} model")
                    return
                }
                Log.i(TAG, "decision model: $backend not usable, trying the next device")
                continue
            }
            if (!roomFor(0)) {
                Log.i(TAG, "decision model: memory too low after loading on $backend, dropped")
                session.close()
                return
            }
            val kept = synchronized(closeLock) {
                // 올리는 동안 모델을 내렸으면([unload]) 붙이지 않는다. 붙이면 내려간 엔진에 1GB 가 남고, 다음에 올릴 때 덮여 풀리지 않는다.
                if (epoch != started) return@synchronized false
                deciderDevice = label.ifEmpty { "CPU" }
                deciderBackend = backend
                decider = session
                // 그 사이 '내림'으로 바뀌었으면 바꾸지 않는다. 곧 [closeNow]가 방금 붙인 것까지 닫는다.
                (_state.value as? State.Ready)?.let { _state.compareAndSet(it, State.Ready("${it.backend} + d1 $deciderDevice")) }
                // 답하거나 판단하다 메모리 부족으로 죽으면 덧붙인 이것부터 뺀다(SurvivalApp.recoverFromLlmDeath).
                // 내릴 때 지우는 것([closeNow])과 엇갈리지 않게 같은 잠금 안에서 적는다.
                prefs.decisionResident = true
                true
            }
            if (!kept) {
                Log.i(TAG, "decision model: unloaded while loading, dropped")
                session.close()
                return
            }
            if (prefs.decisionInterrupted.isNotEmpty()) prefs.decisionInterrupted = ""
            Log.i(TAG, "decision model on $backend ctx=${session.contextSize} route=${judgeRoute()}")
            return
        }
    }

    /**
     * 모델을 내렸다가 다시 올린다. 답을 만드는 중이면 생성을 멈추고 닫힌 뒤에 올린다([loadModel] 이 기다린다).
     * 메모리가 모자라 작은 컨텍스트로 올라갔거나 올리다 실패했을 때, 여유가 생긴 뒤 다시 올려 보는 데 쓴다.
     */
    suspend fun reloadModel(models: ModelManager) {
        unload()
        loadModel(models)
    }

    /** [dynamicContext] 면 올리는 순간의 여유 메모리로 크기를 고르고, 아니면 파일 상한인 [maxTokens] 로 올린다. */
    private fun contextSizes(maxTokens: Int, dynamicContext: Boolean, backend: String, llamaFileBytes: Long = 0L): List<Int> {
        if (!dynamicContext) return listOf(maxTokens)
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        // 메모리 배치에서 사용자가 정한 크기와 죽은 뒤 걸린 임시 상한 중 작은 쪽을 넘지 않는다.
        val ceiling = MemoryPool.ceiling(prefs.contextLimit, prefs.contextCeiling)
        val chosen = if (llamaFileBytes > 0L) ContextSizing.choose(mi.availMem, mi.threshold, maxTokens, ceiling, cpu = true, modelBytes = llamaFileBytes)
        else ContextSizing.choose(mi.availMem, mi.threshold, maxTokens, ceiling, cpu = backend == "cpu")
        Log.i(TAG, "backend=$backend avail=${mi.availMem / 1_048_576}MB threshold=${mi.threshold / 1_048_576}MB chosen=$chosen")
        return ContextSizing.attempts(chosen)
    }

    /**
     * 가속 장치에서 해 볼 크기. 모델을 장치에 올린 뒤에 불리므로 지금의 여유 메모리가 곧 컨텍스트에 쓸 수 있는 몫이다.
     * 모델 카탈로그의 상한은 CPU 의 입력 처리 시간에 맞춘 값이라 쓰지 않고, 모델이 학습된 길이와 장치의 상한 중 작은 쪽까지 올린다.
     * 들어갈 크기가 없으면 빈 목록을 줘 다음 장치로 넘긴다.
     */
    private fun accelSizes(spec: ModelSpec, accel: LlamaRuntime.Accel, info: LlamaSession.Companion.ModelInfo): List<Int> {
        if (!spec.dynamicContext) return listOf(spec.maxTokens)
        val max = minOf(if (info.trainContext > 0) info.trainContext else spec.maxTokens, accel.maxTokens)
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val ceiling = MemoryPool.ceiling(prefs.contextLimit, prefs.llamaAccelCeiling(accel.backend))
        // 메모리 배치 화면이 대화 기억 블록의 크기를 잴 때 쓴다.
        if (info.kvBytesPerToken > 0) prefs.setKvPerToken(spec.id, info.kvBytesPerToken)
        val chosen = ContextSizing.chooseAccel(mi.availMem, mi.threshold, max, ceiling, info.kvBytesPerToken)
        Log.i(TAG, "backend=${accel.backend} availAfterLoad=${mi.availMem / 1_048_576}MB threshold=${mi.threshold / 1_048_576}MB kvPerToken=${info.kvBytesPerToken} train=${info.trainContext} ceiling=$ceiling chosen=$chosen")
        return if (chosen == 0) emptyList() else ContextSizing.attempts(chosen)
    }

    /** 가속 장치에 컨텍스트를 만든 뒤에도 메모리가 넉넉히 남았는지. 아니면 그 크기를 버리고 더 작게 만든다. */
    private fun accelFits(backend: String, tokens: Int): Boolean {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val fits = ContextSizing.accelFits(mi.availMem, mi.threshold, tokens)
        Log.i(TAG, "backend=$backend tokens=$tokens availAfterContext=${mi.availMem / 1_048_576}MB fits=$fits")
        return fits
    }

    private class LlamaTier(val backend: String, val device: String, val label: String, val accel: LlamaRuntime.Accel?)

    /** 성공하면 null, 아니면 실패한 까닭. 큰 컨텍스트부터 줄여 가며 올려 본다. */
    private fun loadLlama(file: File, spec: ModelSpec): String? {
        val failed = ctx.localized().getString(R.string.ch_llm_load_failed)
        // 라이브러리를 올리다(맞지 않는 CPU 변형 등) 죽는 것도 다음 실행에서 알아보게 먼저 표시한다.
        prefs.llmInitBackend = CrashRecovery.LLAMA
        prefs.llmInitTokens = 0
        prefs.llmInitPending = true
        val available = try {
            LlamaRuntime.ensure(ctx)
        } finally {
            prefs.llmInitPending = false
        }
        if (!available) return failed
        val threads = LlamaRuntime.threads()
        // NPU → GPU → CPU. 가속 장치는 이 기기에 있고 전에 앱을 죽인 적이 없을 때만 넣는다.
        // 장치를 찾다 죽었을 때 지난번 초안 모델 탓으로 돌리지 않도록 먼저 지운다.
        prefs.llmInitDraft = false
        val tiers = buildList {
            for (accel in LlamaRuntime.Accel.entries) {
                if (prefs.llamaAccelBroken(accel.backend)) continue
                prefs.llmInitBackend = accel.backend
                prefs.llmInitPending = true
                val device = try {
                    LlamaRuntime.device(ctx, accel)
                } finally {
                    prefs.llmInitPending = false
                }
                if (device != null) add(LlamaTier(accel.backend, device, accel.label, accel))
            }
            add(LlamaTier(CrashRecovery.LLAMA, "", "CPU×$threads", null))
        }
        // 받아 둔 초안 모델이 있으면 붙인다. 붙이지 못해도(짝이 안 맞는 파일, 장치가 못 돌림) 본 모델은 그대로 돈다.
        val draft = spec.draft?.takeIf { prefs.useMtp }
            ?.let { d -> File(file.parentFile, d.fileName).takeIf { it.length() == d.bytes } }
            ?.path
        for (tier in tiers) {
            val tierDraft = draft?.let { LlamaSession.Draft(it, tier.accel?.draftTokens ?: DRAFT_TOKENS, DRAFT_MIN_PROBABILITY) }
            prefs.llmInitDraft = tierDraft != null
            // CPU 는 파일을 메모리에 비추므로 올리기 전의 여유 메모리와 파일 크기로 고른다. 가속 장치는 올린 뒤에 고른다([accelSizes]).
            val cpuSizes = if (tier.accel == null) contextSizes(spec.maxTokens, spec.dynamicContext, CrashRecovery.LLAMA, file.length()) else emptyList()
            prefs.llmInitBackend = tier.backend
            // 모델을 올리다 죽은 것과 컨텍스트를 만들다 죽은 것을 가른다. 가속 장치는 모델을 올리는 동안 크기가 아직 없다(0).
            prefs.llmInitTokens = if (spec.dynamicContext) cpuSizes.firstOrNull() ?: 0 else 0
            prefs.llmInitPending = true
            val session = try {
                LlamaSession.open(
                    file.path, threads, tier.device,
                    // 가속 장치에서는 KV 캐시를 양자화하지 않는다. Hexagon NPU 에서 q8_0 으로 돌리면 LFM3 의 답이 깨진다(S25 Ultra 에서 확인).
                    kvType = if (tier.accel == null) LlamaNative.KV_Q8 else LlamaNative.KV_F16,
                    draft = tierDraft,
                    beforeAttempt = { tokens -> prefs.llmInitTokens = if (spec.dynamicContext) tokens else 0 },
                    // 판단 시퀀스가 더 잡는 메모리는 컨텍스트를 만든 뒤에 재는 accelFits 에 함께 잡힌다.
                    decisions = !prefs.judgeBroken,
                    accept = { tokens -> tier.accel == null || !spec.dynamicContext || accelFits(tier.backend, tokens) },
                    // 모델은 한 번만 올리므로 가속 장치에서도 작은 크기로 다시 해 보는 일이 빠르다.
                    sizes = { info -> if (tier.accel == null) cpuSizes else accelSizes(spec, tier.accel, info) },
                )
            } catch (t: Throwable) {
                Log.w(TAG, "llama.cpp load failed on ${tier.backend}", t)
                null
            } finally {
                prefs.llmInitPending = false
                prefs.llmInitTokens = 0
            }
            if (session != null) {
                if (prefs.llmInitInterrupted.isNotEmpty()) prefs.llmInitInterrupted = ""
                llamaDevice = tier.accel?.label ?: "CPU"
                chatDevice = llamaDevice
                llamaFamily = spec.family
                llama = session
                contextTokens = session.contextSize
                val kv = if (session.kvType == LlamaNative.KV_F16) "" else " · KV8"
                if (!session.hasDraft) prefs.llmInitDraft = false
                Log.i(TAG, "backend=${tier.backend} draft=${session.hasDraft} judge=${session.canDecide}")
                _state.value = State.Ready("llama.cpp · ${tier.label}$kv${if (session.hasDraft) " · MTP" else ""} · ${session.contextSize / 1024}K")
                return null
            }
            Log.i(TAG, "llama.cpp: ${tier.backend} not usable, trying the next device")
        }
        return failed
    }

    /**
     * 성공하면 null, 아니면 실패한 까닭.
     * 초기화에 실패하면 같은 장치에서 컨텍스트부터 줄여 본다. 메모리가 모자란 실패라면 장치를 바꾸는 것보다 빠르다.
     */
    private fun loadLiteRt(file: File, spec: ModelSpec, fallback: Boolean): String? {
        val mtp = spec.mtp && prefs.useMtp
        val order = when (prefs.backendMode) {
            "cpu" -> listOf("cpu")
            "gpu" -> listOf("gpu")
            else -> if (prefs.gpuBroken || spec.autoCpu) listOf("cpu") else listOf("gpu", "cpu")
        }
        var last: Throwable? = null
        for (name in order) {
            // 큰 컨텍스트 → 작은 컨텍스트, MTP 있음 → 없음 순으로 같은 장치에서 다 시도한 뒤에야 다음 장치로 넘어간다.
            for (tokens in contextSizes(spec.maxTokens, spec.dynamicContext, name)) for (useMtp in if (mtp) listOf(true, false) else listOf(false)) {
                try {
                    prefs.llmInitBackend = name + if (useMtp) "+mtp" else ""
                    prefs.llmInitTokens = if (spec.dynamicContext) tokens else 0
                    prefs.llmInitPending = true
                    val cfg = EngineConfig(
                        modelPath = file.path,
                        backend = if (name == "gpu") Backend.GPU() else Backend.CPU(),
                        visionBackend = if (spec.vision) (if (name == "gpu") Backend.GPU() else Backend.CPU()) else null,
                        maxNumImages = if (spec.vision) 1 else null,
                        maxNumTokens = tokens,
                        cacheDir = ctx.cacheDir.path,
                        speculativeDecodingConfig = if (useMtp) SpeculativeDecodingConfig(SpeculativeDecodingMode.ADAPTIVE) else null,
                    )
                    val e = Engine(cfg)
                    e.initialize()
                    engine = e
                    chatDevice = name.uppercase()
                    contextTokens = tokens
                    prefs.llmInitPending = false
                    prefs.llmInitTokens = 0
                    _state.value = State.Ready((if (fallback) "LiteRT · " else "") + name.uppercase() + (if (useMtp) " · MTP" else "") + " · ${tokens / 1024}K")
                    return null
                } catch (t: Throwable) {
                    prefs.llmInitPending = false
                    prefs.llmInitTokens = 0
                    last = t
                }
            }
            if (name == "gpu" && prefs.backendMode == "auto") prefs.gpuBroken = true
        }
        return last?.message ?: ctx.localized().getString(R.string.ch_llm_load_failed)
    }

    /**
     * 턴을 조립하는 [block]을 화면 스레드 밖에서 돌리고, 그동안 쓸 판단기를 넘긴다.
     * 판단기는 대화 모델이나 결정 모델에게 보기 가운데 하나를 고르게 한다(자료 고르기, 되물을지). 글을 만들지 않아 입력을 한 번 읽는
     * 시간만 든다. 누가 읽는지는 [judgeRoute]가 정한다.
     * 쓸 수 없으면([judgeCalls] = 0) [TurnJudge.NONE] 을 넘기고, 그때 [block]은 낱말 규칙만으로 정한다.
     *
     * 판단기는 [block]이 끝나면 닫힌다. 닫힌 뒤에는 계산해 둔 답만 돌려주므로, 컨텍스트가 넘쳐 턴을 다시 조립할 때 같은 것을 넘기면 된다.
     * 세션을 쓰는 동안 unload 가 닫지 못하게 답을 만들 때와 같은 방법으로 묶는다.
     */
    suspend fun <T> withJudge(block: (TurnJudge) -> T): T = withContext(Dispatchers.Default) {
        if (judgeCalls == 0) return@withContext block(TurnJudge.NONE)
        llamaTurn.withLock {
            startGenerating()
            try {
                val route = judgeRoute()
                val s = llama?.takeIf { route.usesChat && it.canDecide }
                val d = decider?.takeIf { route.usesModel }
                val calls = callsFor(route)
                if ((s == null && d == null) || calls == 0) return@withLock block(TurnJudge.NONE)
                // 판단 하나가 실패하면(멈춤, 남은 컨텍스트 부족, 물음이 결정 모델에 들어가지 않음) 그 물음만 규칙으로 정한다. 턴은 그대로 간다.
                val chat = s?.let { Judge { ask -> runCatching { it.decide(ask) }.getOrNull() } }
                val model = d?.let { Judge { ask -> runCatching { it.decide(ask) }.getOrNull() } }
                val both = chat != null && model != null
                val judge = TurnJudge(
                    when {
                        chat != null && model != null -> Judge { ask ->
                            // 둘 다 읽을 때는 물음마다 지금 읽는 쪽만 적어 둔다. 앱이 죽으면 그때 읽던 쪽만 끈다.
                            prefs.decisionBusy = deciderBackend
                            val a = try { model.decide(ask) } finally { prefs.decisionBusy = "" }
                            prefs.llmJudging = true
                            val b = try { chat.decide(ask) } finally { prefs.llmJudging = false }
                            DecisionModels.blend(a, b)
                        }
                        else -> model ?: chat!!
                    },
                    calls,
                )
                val finished = AtomicBoolean(false)
                // 판단 도중 앱이 죽으면 다음 실행에서 그 판단기를 끈다(SurvivalApp.recoverFromLlmDeath).
                if (!both && s != null) prefs.llmJudging = true
                if (!both && d != null) prefs.decisionBusy = deciderBackend
                try {
                    s?.beginTurn()
                    d?.beginTurn()
                    coroutineScope {
                        // 멈춤 버튼이나 화면을 떠나 취소되면 돌고 있는 판단도 곧 끝나게 한다. 남은 판단은 null 이 되어 규칙으로 정한다.
                        val guard = launch(start = CoroutineStart.UNDISPATCHED) {
                            try {
                                awaitCancellation()
                            } finally {
                                if (!finished.get()) {
                                    s?.cancel()
                                    d?.cancel()
                                }
                            }
                        }
                        try {
                            block(judge)
                        } finally {
                            finished.set(true)
                            guard.cancel()
                        }
                    }
                } finally {
                    judge.close()
                    if (!both && s != null) prefs.llmJudging = false
                    if (!both && d != null) prefs.decisionBusy = ""
                    // 횟수와 시간만 남긴다. 대화 내용은 남기지 않는다.
                    Log.i(TAG, "judge route=$route chat=${if (s != null) llamaDevice else "-"} model=${if (d != null) deciderDevice else "-"} calls=${judge.calls}/$calls ms=${judge.trace.sumOf { it.millis }}")
                }
            } finally {
                finishGenerating()
            }
        }
    }

    /**
     * 질문 [prompt] 에 대한 답을 토큰 단위로 흘려보낸다.
     * [history] 는 직전 몇 턴(순수 Q/A)만 전달한다. [estimatedInputTokens] 는 끝난 뒤 실제 토큰 수와 견줘 [tokenFactor] 를 고치는 데 쓰고, 0 이면 고치지 않는다.
     * [image] 는 LiteRT 로 올린 이미지 모델에서만 쓰인다.
     * [stable] 은 [system] 의 앞부분 가운데 턴이 바뀌어도 같은 글이다([com.magicconch.survival.agent.AgentOutput.stable]).
     * llama.cpp 는 이것을 대화 맨 앞에, 나머지를 질문 바로 앞에 두어 앞부분과 이전 대화를 KV 캐시에서 다시 쓴다. LiteRT 는 쓰지 않는다.
     */
    fun generate(
        system: String, history: List<Turn>, prompt: String, image: ByteArray? = null, temperature: Double = 0.3, estimatedInputTokens: Int = 0,
        stable: String = "", outputLimit: Int = Int.MAX_VALUE,
    ): Flow<String> = flow {
        // 절전 중에는 답변 길이를 제한하고 생각하기를 끈다. 생성하는 토큰 수가 곧 추론 시간(전력)이다.
        val saver = powerSaver()
        val maxOut = minOf(outputLimit, PowerPolicy.maxOutputTokens(prefs.maxOutputTokens, saver))
        val thinking = PowerPolicy.thinking(prefs.thinking, saver)
        // 대화를 만들 때도 메모리를 잡으므로 그 전에 표시한다. SM-G975N 의 Gemma GPU 12K 에서 질문 직후 죽었을 때 표시가 남지 않아 같은 크기로 다시 올렸다.
        prefs.llmAnsweringTokens = contextTokens
        try {
            val (acc, used) = if (llama != null) llamaAnswer(system, stable, history, prompt, temperature, maxOut, thinking)
            else liteRtAnswer(system, history, prompt, image, temperature, maxOut, thinking)
            // 어림값은 LFM3 에 맞춘 것이라, 토크나이저가 다른 모델은 실제 토큰 수를 보고 다음 턴부터 고친다. 대화 내용은 남기지 않는다.
            val estimated = estimatedInputTokens + TokenEstimate.of(acc)
            if (estimatedInputTokens > 0 && used > 0) tokenFactor = PromptPlanner.measuredFactor(used, estimated)
            Log.i(TAG, "context=$contextTokens tokensUsed=$used estimated=$estimated factor=$tokenFactor")
        } finally {
            prefs.llmAnsweringTokens = 0
        }
    }.onStart { startGenerating() }.onCompletion { finishGenerating() }.flowOn(Dispatchers.Default)

    /** 만든 답과 쓴 토큰 수(입력 + 출력). */
    private suspend fun FlowCollector<String>.llamaAnswer(system: String, stable: String, history: List<Turn>, prompt: String, temperature: Double, maxOut: Int, thinking: Boolean): Pair<String, Int> = llamaTurn.withLock {
        val s = llama ?: error(ctx.localized().getString(R.string.ch_llm_not_loaded))
        val finished = AtomicBoolean(false)
        // 여기부터 온 멈춤 신호는 입력 처리가 시작되기 전이어도 이 턴을 멈춘다.
        s.beginTurn()
        coroutineScope {
            // 네이티브 호출은 코루틴 취소를 모른다. 수집하던 쪽이 취소되면 다른 스레드에서 멈춤 신호를 넣어 긴 입력 처리도 곧 끝나게 한다.
            val guard = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    if (!finished.get()) s.cancel()
                }
            }
            try {
                var started = 0L
                val input = try {
                    started = System.nanoTime()
                    // 늘 같은 지시(인물과 원칙)를 맨 앞에, 이번 턴의 규칙과 자료를 질문 바로 앞에 둔다. 나눌 것이 없으면 예전 배치다.
                    val messages = if (stable.isNotEmpty() && system.startsWith(stable)) {
                        s.messages(stable, system.substring(stable.length).trim(), history, prompt)
                    } else s.messages(system, history, prompt)
                    s.prepare(messages, thinking, temperature.toFloat(), TOP_K, TOP_P.toFloat(), maxOut)
                } catch (e: LlamaSession.PrepareException) {
                    if (e.code == LlamaNative.ERR_ABORTED) throw CancellationException("cancelled")
                    throw e
                }
                val reused = s.reusedTokens
                val promptMs = (System.nanoTime() - started) / 1_000_000
                val genStart = System.nanoTime()
                var acc = ""
                while (true) {
                    ensureActive()
                    val text = s.next() ?: break
                    if (text != acc) {
                        acc = text
                        emit(acc)
                    }
                }
                // 끝나면 해석기가 남은 조각까지 정리한 글을 준다.
                val last = s.content()
                if (last != acc) {
                    acc = last
                    emit(acc)
                }
                // 속도만 남긴다. 대화 내용은 남기지 않는다.
                // 초안이 붙어 있으면 KV 캐시의 토큰 수가 내보낸 수와 조금 다르다. 내보낸 수로 센다.
                val out = s.generatedTokens
                val total = input + out
                val genMs = (System.nanoTime() - genStart) / 1_000_000
                Log.i(TAG, "llama input=$input reused=$reused promptMs=$promptMs output=$out genMs=$genMs tokPerSec=${if (genMs > 0) out * 1000 / genMs else 0} draft=${s.acceptedTokens}/${s.draftedTokens}")
                acc to total
            } finally {
                finished.set(true)
                guard.cancel()
            }
        }
    }

    private suspend fun FlowCollector<String>.liteRtAnswer(system: String, history: List<Turn>, prompt: String, image: ByteArray?, temperature: Double, maxOut: Int, thinking: Boolean): Pair<String, Int> {
        val e = engine ?: error(ctx.localized().getString(R.string.ch_llm_not_loaded))
        current?.runCatching { close() }
        var acc = ""
        val conv = e.createConversation(
            ConversationConfig(
                systemInstruction = Contents.of(system),
                initialMessages = history.flatMap { listOf(Message.user(it.user), Message.model(it.model)) },
                samplerConfig = SamplerConfig(topK = TOP_K, topP = TOP_P, temperature = temperature),
                maxOutputToken = maxOut,
                thinkingConfig = ThinkingConfig(enableThinking = thinking),
            )
        )
        current = conv
        val input = if (image != null) Contents.of(Content.ImageBytes(image), Content.Text(prompt)) else Contents.of(prompt)
        conv.sendMessageAsync(input).collect { msg ->
            val piece = msg.plainText()
            if (piece.isEmpty()) return@collect
            // 델타/누적 어느 쪽으로 오든 안전하게 처리
            acc = if (piece.length > acc.length && piece.startsWith(acc)) piece else acc + piece
            emit(acc)
        }
        return acc to runCatching { conv.getTokenCount() }.getOrDefault(0)
    }

    fun cancel() {
        llama?.cancel()
        decider?.cancel()
        runCatching { current?.cancelProcess() }
    }

    /**
     * 모델을 내린다. 답을 만드는 중이면 네이티브 코드가 아직 다른 스레드에서 돌고 있으므로 바로 닫지 않는다.
     * 그때 엔진을 닫으면 해제된 메모리를 써 앱이 죽는다. 생성을 멈추고 끝난 직후에 닫는다.
     */
    /** 지금 답을 만드는 중인지. 백그라운드 메모리 정리가 답변을 끊지 않도록 호출 쪽이 확인한다. */
    val isGenerating: Boolean get() = synchronized(closeLock) { activeFlows > 0 }

    fun unload() {
        _state.value = State.Unloaded
        synchronized(closeLock) {
            if (activeFlows > 0) {
                unloadPending = true
                cancel()
                return
            }
            closeNow()
        }
    }

    private fun closeNow() {
        epoch++
        unloadPending = false
        runCatching { llama?.close() }
        runCatching { decider?.close() }
        if (decider != null && prefs.decisionResident) prefs.decisionResident = false
        runCatching { current?.close() }
        runCatching { engine?.close() }
        llama = null
        decider = null
        deciderDevice = ""
        deciderBackend = ""
        chatDevice = ""
        current = null
        engine = null
        contextTokens = 0
        tokenFactor = 1.0
    }

    private fun startGenerating() {
        synchronized(closeLock) {
            activeFlows++
            _generating.value = true
        }
    }

    /** 생성 흐름 하나가 끝날 때 불린다. 마지막 흐름이면, 그사이 미뤄 둔 unload 를 이제 닫는다. */
    private fun finishGenerating() {
        synchronized(closeLock) {
            if (--activeFlows > 0) return
            activeFlows = 0
            if (unloadPending) closeNow()
            _generating.value = false
        }
    }

    private fun Message.plainText(): String =
        contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }

    private companion object {
        const val TAG = "LlmContext"
        const val TOP_K = 40
        const val TOP_P = 0.9

        /** 초안 모델이 한 번에 찍는 토큰 수의 상한. 가속 장치는 [LlamaRuntime.Accel.draftTokens] 를 쓴다. */
        const val DRAFT_TOKENS = 4

        /** 초안 모델이 이 확률보다 자신 없으면 거기서 찍기를 멈춘다. 낮추면 버려지는 초안이 늘어 오히려 느려진다. */
        const val DRAFT_MIN_PROBABILITY = 0.5f

        /** 결정 모델을 올린 뒤에도 남겨 두는 여유 메모리(시스템의 부족 문턱 위로). 대화 모델이 답을 만들며 쓰는 몫이다. */
        const val DECIDER_HEADROOM = 400L * 1024L * 1024L
    }
}
