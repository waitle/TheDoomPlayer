package com.magicconch.survival.llm

import androidx.annotation.StringRes
import com.magicconch.survival.R

/**
 * 선택 가능한 온디바이스 모델 목록. 같은 모델을 두 가지 파일로 싣는다.
 *  - GGUF: 우선 백엔드인 llama.cpp 가 읽는다. 새로 설치하면 이쪽을 권한다.
 *  - .litertlm: 호환 백엔드인 LiteRT-LM 이 읽는다. 이전 버전에서 받아 둔 파일이 그대로 쓰이고,
 *    llama.cpp 가 기기에서 돌지 않을 때 같은 [family] 의 이 파일로 넘어간다. GPU 와 사진 입력은 아직 이쪽에만 있다.
 *
 * [sourceRepo] 는 원본 모델 저장소(라이선스·설명 확인용).
 */
data class ModelSpec(
    val id: String,
    val tier: Tier,
    val name: String,
    val fileName: String,
    val url: String,
    val bytes: Long,
    /**
     * 컨텍스트 상한(입력+출력 토큰). LiteRT-LM 은 파일의 KV 캐시보다 큰 값을 요청받으면 로그만 남기고 줄여 버려,
     * 더 크게 적으면 앱만 실제보다 크다고 믿고 입력을 넘치게 보낸다. 그래서 파일의 값을 그대로 적는다.
     */
    val maxTokens: Int,
    /** 파일의 KV 캐시 크기가 실행할 때 정해진다. [maxTokens] 안에서 여유 메모리에 맞춰 [ContextSizing] 으로 고른다. */
    val dynamicContext: Boolean = false,
    /** 시스템이 보고하는 총 RAM(GB) 기준 권장 하한. 이보다 작으면 경고를 띄운다. */
    val minRamGb: Double,
    val sourceRepo: String,
    @StringRes val noteRes: Int,
    /** 이미지 입력(비전 인코더) 포함 여부. litert-community 변환본 중 Gemma 4 E4B 만 해당. */
    val vision: Boolean = false,
    /** 추측 디코딩용 드래프트 모델이 파일에 포함되어 있는지. 확인된 것은 Gemma 4 E4B 뿐이다. */
    val mtp: Boolean = false,
    /** 이전 버전(단일 모델)에서 쓰던 SharedPreferences 키를 그대로 쓰기 위한 접미사. */
    val legacyKeys: Boolean = false,
    /**
     * 자동 모드에서 GPU 를 쓰지 않는다. 추론이 GPU 를 차지하는 동안 화면을 그리지 못해 앱이 멈추기 때문이다.
     * SM-G975N 측정: 전송 후 GPU 8초 멈춤, CPU 멈춤 없음. 다른 모델은 CPU 로 쓸 만한지 측정하지 못했다.
     */
    val autoCpu: Boolean = false,
    /** 이 파일을 읽는 추론 엔진. */
    val runtime: Runtime = Runtime.LITERT,
    /** 같은 모델의 다른 형식 파일을 잇는 이름. llama.cpp 가 실패하면 같은 [family] 의 LiteRT 파일로 넘어간다. */
    val family: String = id,
    /** llama.cpp 가 추측 디코딩에 쓰는 초안 모델. 본 모델과 따로 받는 작은 파일이다. */
    val draft: DraftSpec? = null,
) {
    enum class Tier { LOW, HIGH }

    enum class Runtime { LLAMA, LITERT }

    val sizeLabel: String get() = "~%.1fGB".format(bytes / 1_000_000_000.0)
}

/**
 * 본 모델 옆에 붙어 다음 토큰 몇 개를 미리 찍는 작은 모델(Gemma 4 의 assistant). 본 모델의 속 상태와 KV 캐시를 빌려 쓰므로
 * 그 본 모델, 그 양자화에 맞춘 파일이어야 한다. 없어도 본 모델은 그대로 돈다.
 */
data class DraftSpec(val fileName: String, val url: String, val bytes: Long, val sourceRepo: String)

object ModelCatalog {
    private const val HF = "https://huggingface.co"

    private const val LFM3 = "lfm3-1.7b"
    private const val GEMMA = "gemma-4-e4b"

    val lowGguf = ModelSpec(
        id = "lfm3-1.7b-gguf", tier = ModelSpec.Tier.LOW,
        name = "LFM3 1.7B (Liquid AI)",
        fileName = "LFM3-1.7B-Q4_K_M.gguf",
        url = "$HF/LiquidAI/LFM3-1.7B-GGUF/resolve/main/LFM3-1.7B-Q4_K_M.gguf",
        // GGUF 는 컨텍스트 길이를 실행할 때 정한다. 이 상한은 CPU 로 돌 때의 값이다(긴 입력을 처리하는 시간 때문에 8K 를 넘기지 않는다).
        // NPU·GPU 에 올리면 모델이 학습된 길이와 장치의 상한(LlamaRuntime.Accel.maxTokens)까지 쓴다.
        bytes = 1_099_627_808L, maxTokens = 8192, dynamicContext = true, minRamGb = 0.0,
        sourceRepo = "LiquidAI/LFM3-1.7B-GGUF",
        noteRes = R.string.ch_model_note_low,
        runtime = ModelSpec.Runtime.LLAMA, family = LFM3,
    )
    /** 양자화를 감안해 학습한(QAT) 4비트 파일이라 같은 크기의 일반 4비트보다 답이 덜 무너진다. 사진 입력(mmproj)은 아직 붙이지 않았다. */
    val gemmaGguf = ModelSpec(
        id = "gemma-4-e4b-gguf", tier = ModelSpec.Tier.HIGH,
        name = "Gemma 4 E4B (Google)",
        fileName = "gemma-4-E4B_q4_0-it.gguf",
        url = "$HF/google/gemma-4-E4B-it-qat-q4_0-gguf/resolve/main/gemma-4-E4B_q4_0-it.gguf",
        bytes = 5_154_941_280L, maxTokens = 32000, dynamicContext = true, minRamGb = 7.0,
        sourceRepo = "google/gemma-4-E4B-it-qat-q4_0-gguf",
        noteRes = R.string.ch_model_note_high,
        runtime = ModelSpec.Runtime.LLAMA, family = GEMMA,
        // 구글은 초안 모델을 safetensors 로만 낸다(google/gemma-4-E4B-it-qat-q4_0-unquantized-assistant). 이것은 그 파일을 GGUF 로 바꾼 것이다.
        draft = DraftSpec(
            fileName = "gemma-4-E4B-it-qat-MTP-Q4_0.gguf",
            url = "$HF/magnitudedev/gemma-4-E4B-it-qat-MTP-GGUF/resolve/main/gemma-4-E4B-it-qat-MTP-Q4_0.gguf",
            bytes = 59_678_016L,
            sourceRepo = "magnitudedev/gemma-4-E4B-it-qat-MTP-GGUF",
        ),
    )

    val low = ModelSpec(
        id = "lfm3-1.7b", tier = ModelSpec.Tier.LOW,
        name = "LFM3 1.7B · LiteRT",
        fileName = "LFM3-1.7B_mixed_int4_ekv4096.litertlm",
        url = "$HF/litert-community/LFM3-1.7B-LiteRT/resolve/main/LFM3-1.7B_mixed_int4_ekv4096.litertlm",
        bytes = 1_441_629_120L, maxTokens = 4096, minRamGb = 0.0, // 파일 이름의 ekv4096 이 상한이다.
        sourceRepo = "LiquidAI/LFM3-1.7B",
        noteRes = R.string.ch_model_note_low,
        autoCpu = true,
        family = LFM3,
    )
    /** 이전 버전의 단일 모델이라 그때의 저장 키를 이어 쓴다. 이미 받아 둔 파일이 그대로 고성능 모델이 된다. */
    val gemma = ModelSpec(
        id = "gemma-4-e4b", tier = ModelSpec.Tier.HIGH,
        name = "Gemma 4 E4B · LiteRT",
        fileName = "gemma-4-E4B-it.litertlm",
        url = "$HF/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it.litertlm",
        // KV 캐시 텐서의 길이가 소수(32003)로 적혀 있어 런타임이 요청한 크기로 바꿔 넣는다.
        bytes = 3_654_000_000L, maxTokens = 32000, dynamicContext = true, minRamGb = 7.0,
        sourceRepo = "litert-community/gemma-4-E4B-it-litert-lm",
        noteRes = R.string.ch_model_note_high,
        legacyKeys = true,
        vision = true,
        mtp = true,
        family = GEMMA,
    )

    /**
     * 판단만 맡는 결정 모델(Liquid AI d1-2B). 글을 만들지 않고, 상황과 물음을 한 번 읽어 보기마다의 확률만 낸다([DecisionSession]).
     * 대화 모델이 아니라서 고르는 목록([all])에 넣지 않는다. 받아 두면 대화 모델과 다른 장치에 따로 올라간다([JudgeRoute]).
     * 4비트 파일(Q4_0)과 8비트 파일의 판단 정답 수는 PC 에서 잰 645 문항에서 434 와 441 로 비슷했다. 작은 쪽을 싣는다.
     * 라이선스는 LFM Open License v1.0 이다.
     */
    val decision = ModelSpec(
        id = "d1-2b-gguf", tier = ModelSpec.Tier.LOW,
        name = "d1-2B (Liquid AI)",
        fileName = "d1-2B-Q4_0.gguf",
        url = "$HF/LiquidAI/d1-2B-GGUF/resolve/main/d1-2B-Q4_0.gguf",
        bytes = 1_049_617_728L, maxTokens = DecisionSession.CONTEXT, minRamGb = 0.0,
        sourceRepo = "LiquidAI/d1-2B-GGUF",
        noteRes = R.string.set_judge_model_note,
        runtime = ModelSpec.Runtime.LLAMA, family = "d1-2b",
    )

    /** 화면에 보이는 순서. 같은 등급에서는 우선 백엔드(llama.cpp) 파일이 먼저다. */
    val all: List<ModelSpec> = listOf(lowGguf, low, gemmaGguf, gemma)

    /** llama.cpp 가 돌지 않을 때 대신 쓸 같은 모델의 LiteRT 파일. */
    fun compat(spec: ModelSpec): ModelSpec? =
        if (spec.runtime != ModelSpec.Runtime.LLAMA) null
        else all.firstOrNull { it.family == spec.family && it.runtime == ModelSpec.Runtime.LITERT }

    /** 받아 둔 모델 가운데 처음 쓸 것. 등급이 높은 쪽, 같은 등급이면 llama.cpp 파일이 먼저다. */
    fun best(installed: Collection<ModelSpec>): ModelSpec? =
        installed.maxWithOrNull(compareBy<ModelSpec>({ it.tier }, { it.runtime == ModelSpec.Runtime.LLAMA }))

    /** 목록에서 뺀 모델의 (id, 파일 이름). 업데이트한 기기에 남은 수 GB 를 치우는 데 쓴다. */
    val removed: List<Pair<String, String>> = listOf(
        "nemotron-3.5-bolt-e4b" to "NVIDIA-Nemotron-3.5-Bolt-E4B_int4.litertlm",
        // GPU 로 올리면 여유 메모리가 5GB 넘어도 메모리 부족으로 죽고, 컨텍스트가 4096 고정이라 낮춰 피할 길도 없었다.
        "spark-x2.6-4b" to "Spark-X2.6-4B_int4.litertlm",
    )

    fun byId(id: String?): ModelSpec? = all.firstOrNull { it.id == id }

    /**
     * 기기 총 RAM(GB, 시스템이 보고하는 값) 기준 추천 모델.
     * 12GB 기기는 약 11GB, 8GB 기기는 약 7.5GB 로 보고되는 점을 감안한 경계값이다.
     */
    fun recommended(totalRamGb: Double): ModelSpec = when {
        totalRamGb >= 9.5 -> gemmaGguf
        else -> lowGguf
    }
}
