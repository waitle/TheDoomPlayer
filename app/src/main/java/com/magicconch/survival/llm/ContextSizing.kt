package com.magicconch.survival.llm

/**
 * 파일의 KV 캐시 크기를 실행할 때 정하는 모델(Gemma 4 E4B)이 쓸 컨텍스트 크기를 여유 메모리로 고른다.
 * 안드로이드에 기대지 않는 순수 함수라 단위 테스트로 규칙을 고정한다.
 *
 * [MODEL_BYTES] 와 [BYTES_PER_TOKEN] 은 기기에서 잰 값이 아니라 공개 자료로 잡은 보수적인 어림값이다.
 *  - 모델 본체: 모델 카드의 S26 Ultra CPU 측정이 컨텍스트 2048 에서 약 3.3GB 이고, KV 캐시를 빼면 약 2.85GiB 다. 드래프트 모델 몫을 더해 잡았다.
 *  - KV 캐시: 파일의 텐서 모양(1, 2, N, 256) 40개와 (1, 2, N, 512) 8개를 합치면 토큰당 28,672 원소이고, 원소당 4바이트면 약 115KB 다.
 *
 * GPU 는 [GPU_MODEL_BYTES] 를 쓴다. SM-G975N(RAM 7.2GB)에서 잰 값이다.
 *  - 올린 뒤 앱 PSS 가 6K 4.69GB, 8K 4.84GB, 12K 5.22GB 였다. KV 캐시를 빼면 본체만 약 3.93GB 다.
 *  - 질문을 받아 입력을 처리하는 순간 0.52GB 를 더 쓴다.
 *  - 여유 메모리 5267MB 에서 8K 로, 4936MB 에서 12K 로 올리면 첫 답을 만들다 메모리 부족으로 죽었고, 5042MB 에서 6K 는 버텼다.
 *  - 그래서 8K 를 고르려면 여유가 약 5360MB 있어야 하도록 잡았다. 6K 가 버틴 5042MB 에서도 4K 를 고르는, 한 단계 보수적인 값이다.
 */
object ContextSizing {
    const val MIN_TOKENS = 4096
    private val STEPS = listOf(MIN_TOKENS, 6144, 8192, 12288, 16384, 24576, 32000)

    /** 고를 수 있는 컨텍스트 크기들. 메모리 배치 화면([MemoryPool])이 같은 단계를 쓴다. */
    val steps: List<Int> get() = STEPS
    private const val MODEL_BYTES = 3_221_225_472L // 3GiB
    private const val GPU_MODEL_BYTES = 4_200_000_000L
    const val BYTES_PER_TOKEN = 120L * 1024L

    /**
     * CPU 는 매 턴 입력 전체를 다시 처리하는 속도가 느려(S26 Ultra 도 초당 약 195토큰) 메모리가 남아도 더 키우지 않는다.
     * 8192 토큰을 다 채우면 그 기기에서도 첫 글자까지 40초쯤 걸린다.
     */
    private const val CPU_MAX_TOKENS = 8192

    /**
     * 메모리에 맞는 가장 큰 단계. 메모리가 모자라도 [MIN_TOKENS] 아래로는 내리지 않는다. 그보다 작으면 시스템 프롬프트와 근거 문서가 들어가지 못한다.
     *
     * [modelBytes] 는 모델 본체가 차지할 메모리다. llama.cpp 는 파일을 통째로 메모리에 비추므로 파일 크기를 넘긴다.
     * 그 KV 캐시는 8비트로 줄여 쓰지만 기기에서 재지 못해, 토큰당 크기는 LiteRT 의 값을 그대로 쓴다(더 보수적인 쪽).
     */
    fun choose(availBytes: Long, thresholdBytes: Long, modelMax: Int, ceiling: Int, cpu: Boolean, modelBytes: Long = if (cpu) MODEL_BYTES else GPU_MODEL_BYTES): Int {
        val fit = (availBytes - thresholdBytes - modelBytes) / BYTES_PER_TOKEN
        return STEPS.lastOrNull { it <= modelMax && (ceiling <= 0 || it <= ceiling) && (!cpu || it <= CPU_MAX_TOKENS) && it <= fit }
            ?: minOf(MIN_TOKENS, modelMax)
    }

    /**
     * 가속 장치(NPU·GPU)가 쓸 크기. 모델을 장치에 올린 **뒤의** 여유 메모리 [availBytes] 로 고르므로 모델 본체는 빼지 않는다.
     * 장치가 가중치를 어떻게 들고 있는지(복사, 공유 버퍼)를 어림하지 않아도 된다.
     * [bytesPerToken] 은 올린 모델에서 읽은 KV 캐시의 토큰당 크기이고, 모르면(0) LiteRT 의 값을 쓴다.
     * [ACCEL_RESERVE_BYTES] 는 컨텍스트를 만든 뒤에도 남겨 둘 몫이다. 다른 앱과 시스템이 쓴다.
     * 그만큼 남기면 가장 작은 크기도 안 들어갈 때는 [ACCEL_TIGHT_RESERVE_BYTES] 만 남기고 가장 작은 크기로 올린다.
     * CPU 로 내려가도 메모리는 비슷하게 쓰고 입력 처리만 10배 넘게 느려지기 때문이다.
     * 가장 작은 크기도 들어가지 않으면 0 을 준다. 그때는 이 장치를 건너뛴다. 억지로 올리면 답하다 죽고, 죽으면 이 장치를 7일 동안 못 쓴다.
     * CPU 와 달리 입력 처리 시간으로 크기를 묶지 않는다. 묶는 값은 장치마다 [modelMax] 로 받는다.
     */
    fun chooseAccel(availBytes: Long, thresholdBytes: Long, modelMax: Int, ceiling: Int, bytesPerToken: Long): Int {
        val per = if (bytesPerToken > 0) bytesPerToken else BYTES_PER_TOKEN
        val fit = (availBytes - thresholdBytes - ACCEL_RESERVE_BYTES) / per
        val roomy = STEPS.lastOrNull { it <= modelMax && (ceiling <= 0 || it <= ceiling) && it <= fit }
        if (roomy != null) return roomy
        val tight = (availBytes - thresholdBytes - ACCEL_TIGHT_RESERVE_BYTES) / per
        return if (MIN_TOKENS <= modelMax && MIN_TOKENS <= tight) MIN_TOKENS else 0
    }

    // 12GB 인 Galaxy S25 Ultra 에서 Gemma 4 E4B 를 NPU 에 올리면 3GB 쯤 남는다. 1.5GB 를 남기면 컨텍스트는 24576 이 된다.
    // 32000 까지 채우면 남는 것이 1GB 아래로 내려가 다른 앱이 밀려난다.
    private const val ACCEL_RESERVE_BYTES = 1536L * 1024L * 1024L
    private const val ACCEL_TIGHT_RESERVE_BYTES = 320L * 1024L * 1024L

    /**
     * 가속 장치에 컨텍스트를 만든 **뒤에** 잰 여유 메모리로, 이 크기를 그대로 써도 되는지.
     * [chooseAccel] 의 어림에는 계산 버퍼가 빠져 있고 KV 캐시의 크기도 모델 구조에 따라 틀릴 수 있어, 만든 뒤에 한 번 더 잰다.
     * 여유가 모자라면 한 단계 작은 크기로 다시 만든다. 가장 작은 크기는 [ACCEL_MARGIN_BYTES] 만 남아도 쓰고(그 아래면 답하다 죽을 수 있다),
     * 더 큰 크기는 [ACCEL_ROOMY_MARGIN_BYTES] 가 남아야 쓴다.
     */
    fun accelFits(availBytes: Long, thresholdBytes: Long, tokens: Int): Boolean =
        availBytes - thresholdBytes >= if (tokens > MIN_TOKENS) ACCEL_ROOMY_MARGIN_BYTES else ACCEL_MARGIN_BYTES

    private const val ACCEL_MARGIN_BYTES = 256L * 1024L * 1024L
    private const val ACCEL_ROOMY_MARGIN_BYTES = 1024L * 1024L * 1024L

    /** 초기화가 실패하면 차례로 줄여 볼 크기. 단계를 다 돌면 수십 초가 걸리므로 두 단계 아래와 바닥까지만 시도한다. */
    fun attempts(chosen: Int): List<Int> =
        (STEPS.filter { it <= chosen }.reversed().take(3) + minOf(MIN_TOKENS, chosen)).distinct()

    fun stepBelow(tokens: Int): Int = STEPS.lastOrNull { it < tokens } ?: MIN_TOKENS

    fun halfOf(tokens: Int): Int = STEPS.lastOrNull { it <= tokens / 2 } ?: MIN_TOKENS
}

/**
 * 모델을 올리거나 답하는 도중 앱이 죽었을 때, 다음 실행에서 무엇을 낮출지 정한다.
 * 크기 탓이 아닌 충돌(GPU 드라이버, MTP)을 크기 탓으로 보고 한 단계씩 내리면 복구까지 앱이 여러 번 죽으므로, 죽은 이유로 가른다.
 */
object CrashRecovery {
    enum class Death {
        LOW_MEMORY,
        NATIVE_CRASH,

        /** 사용자가 지웠거나 업데이트된 경우처럼 모델과 무관한 종료. */
        NOT_A_CRASH,

        /** Android 10 은 이유를 알 수 없다. */
        UNKNOWN,
    }

    /** [ceiling] 이 0 이면 상한을 건드리지 않는다. */
    /**
     * [disableAccel] 은 그만 쓸 llama.cpp 가속 장치의 이름([LLAMA_NPU], [LLAMA_GPU])이고, 비어 있으면 그대로 둔다.
     * [accelCeiling] 은 죽은 가속 장치에만 거는 상한이다. CPU 가 쓰는 [ceiling] 과는 따로 둔다.
     */
    data class Action(
        val ceiling: Int = 0, val disableMtp: Boolean = false, val disableGpu: Boolean = false, val disableLlama: Boolean = false,
        val disableAccel: String = "", val accelCeiling: Int = 0,
    )

    /**
     * 초기화 중 죽었을 때. 메모리 부족이면 크기를 절반으로 내리고, 이유가 다르면 바닥까지 한 번에 내린다.
     * 이후에도 죽으면 MTP, GPU 순으로 끈다. CPU 까지 내려가는 데 메모리 부족은 최대 다섯 번, 그 밖의 충돌은 세 번 죽는다.
     */
    fun afterInit(death: Death, tokens: Int, backend: String): Action = when {
        death == Death.NOT_A_CRASH -> Action()
        // 가속 장치에서 큰 컨텍스트를 만들다 메모리가 모자라 죽었으면 그 장치의 크기만 절반으로 내린다. CPU 가 쓸 상한은 건드리지 않는다.
        isAccel(backend) && death == Death.LOW_MEMORY && tokens > ContextSizing.MIN_TOKENS -> Action(accelCeiling = ContextSizing.halfOf(tokens))
        // 그 밖의 충돌(드라이버)이나 모델을 올리다 죽은 것([tokens] = 0)은 크기 탓이 아니다. 바로 다음 장치로 넘긴다.
        isAccel(backend) -> Action(disableAccel = backend)
        tokens > ContextSizing.MIN_TOKENS && death == Death.LOW_MEMORY -> Action(ceiling = ContextSizing.halfOf(tokens))
        tokens > ContextSizing.MIN_TOKENS -> Action(ceiling = ContextSizing.MIN_TOKENS)
        backend.endsWith("+mtp") -> Action(disableMtp = true)
        backend == "gpu" -> Action(disableGpu = true)
        // 가장 작은 크기에서 네이티브 코드가 죽었다면 이 기기의 CPU 나 빌드 문제다. 메모리 부족은 백엔드를 바꿔도 낫지 않는다.
        backend == LLAMA && death == Death.NATIVE_CRASH -> Action(disableLlama = true)
        else -> Action()
    }

    /** [com.magicconch.survival.data.Prefs.llmInitBackend] 에 적는 llama.cpp 의 이름. */
    const val LLAMA = "llama"

    /** llama.cpp 를 Hexagon NPU / Adreno GPU 에 올렸을 때의 이름. */
    const val LLAMA_NPU = "llama-npu"
    const val LLAMA_GPU = "llama-gpu"

    fun isAccel(backend: String) = backend == LLAMA_NPU || backend == LLAMA_GPU

    /**
     * llama.cpp 에 초안 모델(MTP)을 붙인 채로 네이티브 코드가 죽었는지. 그때는 장치나 컨텍스트 크기를 탓하기 전에 초안부터 끈다.
     * 초안은 본 모델보다 덜 다듬어진 경로라 먼저 의심하고, 끄면 잃는 것이 속도뿐이다. 장치를 끄면 7일 동안 입력 처리가 10배 넘게 느려진다.
     * 초안을 끈 뒤에도 죽으면 그때 원래 규칙([afterInit], [accelBrokenAfterAnswering])이 장치를 내린다. 메모리 부족은 초안(60MB) 탓으로 보지 않는다.
     */
    fun draftSuspect(death: Death, backend: String, draft: Boolean): Boolean =
        draft && death == Death.NATIVE_CRASH && (backend == LLAMA || isAccel(backend))

    /**
     * 판단기를 돌리는 도중([judging]) 앱이 죽었는지. 그때는 장치나 컨텍스트 크기를 탓하기 전에 판단기부터 끈다.
     * 판단은 대화와 다른 시퀀스를 쓰는 새 경로이고, 끄면 잃는 것이 자료 고르기의 정확도뿐이다(낱말 규칙으로 돌아간다).
     * 사용자가 앱을 닫은 것([Death.NOT_A_CRASH])은 탓하지 않는다.
     */
    fun judgeSuspect(death: Death, judging: Boolean): Boolean = judging && death != Death.NOT_A_CRASH

    /**
     * 결정 모델을 올리거나 그것으로 판단하던 장치([busy], 쉬고 있었으면 빈 글) 가운데 다음 실행에서 결정 모델을 올리지 않을 장치.
     * 빈 글이면 그대로 둔다. 결정 모델은 대화 모델과 다른 장치에 따로 올리는 덧붙인 경로라서, 끄면 잃는 것이 그 판단뿐이다.
     * 그래서 대화 모델이나 그 장치를 탓하기 전에 결정 모델부터 그 장치에서 뺀다. 사용자가 앱을 닫은 것은 탓하지 않는다.
     */
    fun decisionSuspect(death: Death, busy: String): String =
        if (busy.isNotEmpty() && death != Death.NOT_A_CRASH) busy.removeSuffix(DECISION_LOADING) else ""

    /** 결정 모델을 [backend]에 올리는 동안 적어 두는 글([Prefs.decisionBusy]). 판단하는 동안에는 장치의 이름만 적는다. */
    fun decisionLoading(backend: String): String = backend + DECISION_LOADING

    private const val DECISION_LOADING = "/load"

    /**
     * 결정 모델을 올리다 충돌 없이 끊긴 장치([busy]가 올리던 중일 때만). 드라이버가 멈춰 사용자가 앱을 닫은 것일 수 있다.
     * 한 번은 넘기고, 같은 장치에서 잇따라 끊기면 그 장치를 뺀다([interruptedAccel]과 같은 방법).
     */
    fun decisionInterrupted(death: Death, busy: String): String =
        if (busy.endsWith(DECISION_LOADING) && death == Death.NOT_A_CRASH) busy.removeSuffix(DECISION_LOADING) else ""

    /**
     * 결정 모델을 올려 둔 채([resident]) 대화 모델이 답하거나 판단하다([working]) 메모리 부족으로 죽었는지. 그때는 대화 모델의
     * 컨텍스트나 장치를 낮추거나 그 판단기를 끄기 전에 덧붙인 결정 모델부터 뺀다. 기기의 메모리는 하나라서 어느 장치에 올렸든 1GB 를 함께 쓴다.
     */
    fun deciderCrowded(death: Death, working: Boolean, resident: Boolean): Boolean =
        resident && working && death == Death.LOW_MEMORY

    /**
     * 결정 모델이 얽힌 죽음에서 할 일.
     *
     * @property broken 7일 동안 결정 모델을 올리지 않을 장치들([LLAMA]는 모든 장치)
     * @property interrupted 올리다 충돌 없이 끊긴 장치로 기억해 둘 값(빈 글이면 지운다)
     * @property crowded 올려 둔 결정 모델이 메모리를 밀어낸 것으로 보았는지
     * @property done 여기서 끝내는지. 참이면 대화 모델의 설정(컨텍스트, 장치, 판단기)은 이번에는 건드리지 않는다.
     */
    data class DecisionRecovery(
        val broken: List<String> = emptyList(),
        val interrupted: String = "",
        val crowded: Boolean = false,
        val done: Boolean = false,
    )

    /**
     * 직전 실행의 죽음을 결정 모델 쪽에서 먼저 가린다. 차례가 뜻을 가진다: 결정 모델이 일하던 중이었으면 그 장치를,
     * 아니면 올려 둔 결정 모델이 메모리를 밀어냈는지를 보고, 둘 다 아닐 때만 대화 모델을 탓하러 넘어간다([done]이 거짓).
     * 덧붙인 것부터 빼는 까닭은 잃는 것이 가장 적어서다. 그것 때문이 아니었다면 다음에는 결정 모델 없이 죽어 그때 가려진다.
     *
     * @param deciding 결정 모델이 일하던 장치([Prefs.decisionBusy]). 쉬고 있었으면 빈 글
     * @param lastInterrupted 앞서 기억해 둔, 올리다 끊긴 장치
     * @param initializing 대화 모델을 올리던 중이었는지. 그때는 결정 모델을 탓했더라도 대화 모델의 복구를 이어서 한다.
     */
    fun afterDecision(
        death: Death,
        deciding: String,
        lastInterrupted: String,
        initializing: Boolean,
        answering: Int,
        judging: Boolean,
        resident: Boolean,
    ): DecisionRecovery {
        val broken = ArrayList<String>()
        var remembered = lastInterrupted
        if (deciding.isNotEmpty()) {
            val suspect = decisionSuspect(death, deciding)
            if (suspect.isNotEmpty()) broken += suspect
            // 올리다 충돌 없이 끊긴 것은 한 번 넘기고, 같은 장치에서 또 끊기면 뺀다.
            val interrupted = decisionInterrupted(death, deciding)
            if (interrupted.isNotEmpty() && interrupted == lastInterrupted) {
                broken += interrupted
                remembered = ""
            } else {
                remembered = interrupted
            }
            if (!initializing && (suspect.isNotEmpty() || (answering == 0 && !judging))) {
                return DecisionRecovery(broken, remembered, done = true)
            }
        }
        if (!initializing && deciderCrowded(death, answering > 0 || judging, resident)) {
            return DecisionRecovery(broken + LLAMA, remembered, crowded = true, done = true)
        }
        return DecisionRecovery(broken, remembered)
    }

    /**
     * 가속 장치에서 답하다 메모리 부족으로 죽었을 때 그 장치에 걸 새 상한. 0 이면 그대로 둔다.
     * 한 단계씩 내리면 32K 에서 장치를 끄기까지 일곱 번 죽는다. 죽을 때마다 사용자는 답을 잃으므로 절반씩 내려 네 번째에는 장치를 끈다.
     */
    fun accelCeilingAfterAnswering(death: Death, tokens: Int, backend: String): Int =
        if (isAccel(backend) && death == Death.LOW_MEMORY && tokens > ContextSizing.MIN_TOKENS) ContextSizing.halfOf(tokens) else 0

    /**
     * 답하는 도중 가속 장치에서 죽었으면 그 장치를 그만 쓴다. 크기를 내려 다시 써 볼 수 있는 경우([accelCeilingAfterAnswering])는 뺀다.
     * 어느 쪽이든 CPU 의 상한은 내리지 않는다([afterAnswering]).
     */
    fun accelBrokenAfterAnswering(death: Death, tokens: Int, backend: String): Boolean =
        isAccel(backend) && death != Death.NOT_A_CRASH && accelCeilingAfterAnswering(death, tokens, backend) == 0

    /**
     * 가속 장치를 올리는 도중 충돌 없이 끝났다면 그 장치의 이름, 아니면 빈 문자열.
     * 드라이버가 멈춰 사용자가 앱을 닫은 경우가 여기에 든다. 한 번은 우연일 수 있으니, 같은 장치에서 연달아 두 번이면 호출하는 쪽이 그 장치를 끈다.
     */
    fun interruptedAccel(death: Death, backend: String): String = if (isAccel(backend) && death == Death.NOT_A_CRASH) backend else ""

    /**
     * 답하는 도중 죽었을 때 llama.cpp 를 그만 쓸지. 가장 작은 컨텍스트에서도 네이티브 코드가 죽으면 더 낮출 것이 없다.
     * [backend] 는 마지막으로 모델을 올린 백엔드다.
     */
    fun llamaBrokenAfterAnswering(death: Death, tokens: Int, backend: String): Boolean =
        backend == LLAMA && death == Death.NATIVE_CRASH && tokens in 1..ContextSizing.MIN_TOKENS

    /** 답하는 도중 죽었을 때의 새 상한. 0 이면 그대로 둔다. 가속 장치에서 죽었다면 장치를 끄는 것으로 끝내고 CPU 의 상한은 그대로 둔다. */
    fun afterAnswering(death: Death, tokens: Int, backend: String = ""): Int =
        if (!isAccel(backend) && tokens > ContextSizing.MIN_TOKENS && (death == Death.LOW_MEMORY || death == Death.NATIVE_CRASH)) ContextSizing.stepBelow(tokens) else 0
}
