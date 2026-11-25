package com.magicconch.survival.llm

/**
 * llama.cpp(GGUF) JNI 바인딩. 구현은 llama-jni/magic_llama.cpp 다.
 *
 * 글은 UTF-8 바이트 배열로 주고받는다. JNI 문자열은 이모지를 변형 UTF-8 로 바꿔 토크나이저를 깨뜨린다.
 * 라이브러리를 올리는 일(System.loadLibrary / System.load)은 부르는 쪽이 한다. 안드로이드와 PC 의 방법이 다르다.
 */
object LlamaNative {
    /** [prepare]가 돌려주는 오류. magic_llama.cpp 의 상수와 같아야 한다. */
    const val ERR_OVERFLOW = -1
    const val ERR_TEMPLATE = -2
    const val ERR_ABORTED = -3
    const val ERR_DECODE = -4

    /** KV 캐시 자료형. 양자화하면 같은 메모리로 컨텍스트를 더 길게 잡을 수 있다. */
    const val KV_F16 = 0
    const val KV_Q8 = 1
    const val KV_Q4 = 2

    /** [backendDir]은 CPU 변형 라이브러리(libggml-cpu-*.so)가 있는 폴더다. PC 처럼 하나로 묶인 빌드에서는 빈 배열을 준다. */
    @JvmStatic external fun init(backendDir: ByteArray)

    /** 가속 백엔드 라이브러리 하나를 올린다. [init] 뒤에 부른다. 이 기기에서 못 쓰면 false. */
    @JvmStatic external fun loadBackend(path: ByteArray): Boolean

    /** CPU 가 아닌 장치의 이름을 한 줄에 하나씩. 예: GPUOpenCL, HTP0 */
    @JvmStatic external fun devices(): ByteArray

    /**
     * 모델만 올린다. [device]가 비어 있으면 CPU, 아니면 [devices]가 준 이름의 장치에 모델 전체를 올린다. 실패하면 0.
     * 컨텍스트는 [createContext]로 따로 만든다. 가속 장치는 모델을 올린 뒤에야 남은 메모리를 알 수 있다.
     */
    @JvmStatic external fun loadModel(path: ByteArray, device: ByteArray): Long

    /**
     * 초안 모델(다음 토큰 몇 개를 미리 찍는 작은 모델)을 올린다. [loadModel] 뒤, [createContext] 앞에 부른다.
     * [nDraft]는 한 번에 찍는 토큰 수의 상한, [pMin]은 초안 모델이 이 확률보다 자신 없으면 찍기를 멈추는 값이다.
     * 본 모델과 짝이 맞지 않으면 false 이고 초안 없이 돈다.
     */
    @JvmStatic external fun loadDraft(handle: Long, path: ByteArray, nDraft: Int, pMin: Float): Boolean

    /** 초안이 붙었는지. [createContext] 뒤에 안다. */
    @JvmStatic external fun hasDraft(handle: Long): Boolean

    /** 이번 턴에 초안으로 찍은 토큰 수. */
    @JvmStatic external fun draftedTokens(handle: Long): Int

    /** 그중 본 모델이 받아들인 수. */
    @JvmStatic external fun acceptedTokens(handle: Long): Int

    /** 이번 턴에 내보낸 토큰 수. */
    @JvmStatic external fun generatedTokens(handle: Long): Int

    /** 기억의 뒷부분만 지울 수 있는 모델인지. 못 지우면 앞 턴의 입력에 그대로 이어 붙을 때만 KV 캐시를 다시 쓴다. */
    @JvmStatic external fun canDropTail(handle: Long): Boolean

    /** 모델이 학습된 컨텍스트 길이. */
    @JvmStatic external fun trainContext(handle: Long): Int

    /** 토큰 하나가 [kvType]의 KV 캐시에서 차지하는 바이트 수(크게 잡은 어림). */
    @JvmStatic external fun kvBytesPerToken(handle: Long, kvType: Int): Long

    /**
     * 컨텍스트를 만든다. 실패해도 모델은 남아 있어 더 작은 [nCtx]로 다시 부를 수 있다.
     * [decisions]를 켜면 [decide]가 쓸 시퀀스를 하나 더 둔다. 대화와 같은 KV 버퍼를 나눠 쓰지만 메모리가 조금 는다:
     * 슬라이딩 윈도 층(Gemma 4)은 층마다 윈도 하나만큼의 자리가, 순환 상태를 가진 모델은 상태 하나가 더 잡힌다.
     * [kvBytesPerToken]은 이 몫을 세지 않는다. 가속 장치에서 켜기 전에 기기에서 남는 메모리를 다시 재야 한다.
     */
    @JvmStatic external fun createContext(handle: Long, nCtx: Int, nThreads: Int, kvType: Int, decisions: Boolean): Boolean

    /**
     * 판단 프롬프트를 읽고 답의 첫 토큰이 [labels] 각각일 확률을 돌려준다. 글은 만들지 않는다.
     * 돌려주는 배열은 label 마다의 확률(합이 1)과, 맨 끝에 어휘 전체에서 label 들이 차지한 확률이다.
     * 대화의 KV 캐시는 건드리지 않는다. 생성 중이거나, [createContext]에서 decisions 를 켜지 않았거나,
     * label 이 토큰 하나가 아니거나, 남은 컨텍스트에 프롬프트가 들어가지 않으면 null.
     */
    @JvmStatic external fun decide(handle: Long, roles: Array<ByteArray>, contents: Array<ByteArray>, labels: Array<ByteArray>): FloatArray?

    /** 결정 모델의 종류(모델 파일의 `<arch>.decision.type`). 결정 모델이 아니면 빈 글. */
    @JvmStatic external fun decisionType(handle: Long): ByteArray

    /** 결정 모델의 보정 온도. [type]은 물음의 갈래(noul, choice, score), [options]는 보기 수다. 모델 파일에 없으면 0. */
    @JvmStatic external fun decisionTemperature(handle: Long, type: ByteArray, options: Int): Float

    /**
     * 결정 모델을 읽을 컨텍스트를 만든다. 물음 전체를 한 번에 계산하므로 [nCtx]가 곧 물음 하나의 최대 길이다.
     * 결정 모델이 아니면 false. 이 컨텍스트로는 [prepare]와 [decide]를 쓸 수 없고 [readDecision]만 쓴다.
     */
    @JvmStatic external fun createDecisionContext(handle: Long, nCtx: Int, nThreads: Int): Boolean

    /**
     * 결정 모델로 물음 하나를 읽고 보기마다의 로짓을 돌려준다. [prompt]는 틀에 넣은 물음 전체([DecisionModels.prompt])이고,
     * [labels]는 답으로 읽을 토큰의 글을 보기 차례로 늘어놓은 것, [groups]는 보기마다 그 글이 몇 개인지다.
     * 보기의 로짓은 그 글 가운데 토큰 하나로 떨어지는 것들 중 가장 큰 값이다.
     * 물음이 컨텍스트에 들어가지 않거나, 어느 보기에 토큰 하나짜리 글이 없거나, [cancel]됐으면 null.
     */
    @JvmStatic external fun readDecision(handle: Long, prompt: ByteArray, labels: Array<ByteArray>, groups: IntArray): FloatArray?

    @JvmStatic external fun contextSize(handle: Long): Int

    /** 턴을 시작할 때 부른다. 쉬는 동안 들어온 [cancel]을 지운다. 이 뒤에 온 [cancel]은 [prepare]가 시작되기 전이어도 남는다. */
    @JvmStatic external fun beginTurn(handle: Long)

    /** 대화를 넣고 생성할 준비를 한다. 입력 토큰 수 또는 음수 오류를 돌려준다. */
    @JvmStatic external fun prepare(
        handle: Long,
        roles: Array<ByteArray>,
        contents: Array<ByteArray>,
        thinking: Boolean,
        temperature: Float,
        topK: Int,
        topP: Float,
        maxOut: Int,
    ): Int

    /** 토큰 하나를 만들고 지금까지의 답 전체를 돌려준다. 끝났으면 null 이고 마지막 글은 [content]로 받는다. */
    @JvmStatic external fun next(handle: Long): ByteArray?

    @JvmStatic external fun content(handle: Long): ByteArray

    /** 다른 스레드에서 불러도 된다. 돌고 있는 [prepare]·[next]가 곧 멈춘다. */
    @JvmStatic external fun cancel(handle: Long)

    /** KV 캐시에 들어 있는 토큰 수(입력 + 만든 답). */
    @JvmStatic external fun tokenCount(handle: Long): Int

    /** 직전 [prepare]에서 다시 계산하지 않고 넘어간 토큰 수. */
    @JvmStatic external fun reusedTokens(handle: Long): Int

    /** [prepare]·[next]가 돌고 있는 동안에는 부르면 안 된다. */
    @JvmStatic external fun free(handle: Long)

    @JvmStatic external fun systemInfo(): ByteArray

    fun utf8(s: String): ByteArray = s.toByteArray(Charsets.UTF_8)
}
