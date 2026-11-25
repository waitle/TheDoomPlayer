package com.magicconch.survival.llm

/**
 * 턴의 판단 물음을 누가 읽는지. 대화 모델(답의 첫 토큰의 로짓, [LlamaSession.decide])과 결정 모델([DecisionSession]) 가운데 고른다.
 *
 * 같은 물음을 두 모델에 물어 PC 에서 잰 것(2026-11-20, docs/AI_DECISION.md):
 *  - 답을 적어 둔 재난 판단 645 문항: Gemma 4 E4B 482, d1-2B 434, 둘의 확률을 평균한 것 492.
 *  - 결정 엔진이 의도·급함·행동을 모두 맞힌 사례(세 묶음 95 / 52 / 43): 판단기 없음 67 / 33 / 29, d1-2B 77 / 36 / 33,
 *    둘의 평균 88 / 46 / 40, Gemma 95 / 52 / 41. 앞의 두 묶음은 문턱을 Gemma 에 맞춰 고른 묶음이다.
 * 한국어 재난 판단은 Gemma 쪽이 높고, d1-2B 는 판단기가 없는 것보다 낫다. 그래서 기본([AUTO])은 대화 모델이 판단을 맡을 수 있으면
 * 그것을 쓰고, 맡지 못하는 구성(LiteRT, 판단 문항을 통과하지 못한 대화 모델, 판단기가 앱을 죽인 기기)에서 결정 모델을 쓴다.
 */
enum class JudgeRoute {
    /** 판단기 없음. 낱말 규칙만으로 턴을 조립한다. */
    NONE,

    /** 대화 모델이 읽는다. */
    CHAT,

    /** 결정 모델이 읽는다. */
    MODEL,

    /** 둘 다 읽고 섞는다([DecisionModels.blend]). */
    BOTH;

    val usesChat: Boolean get() = this == CHAT || this == BOTH
    val usesModel: Boolean get() = this == MODEL || this == BOTH

    companion object {
        /** 설정값([source]). 맡을 수 있는 쪽이 하나뿐이면 어느 값이든 그쪽이 읽는다. */
        const val AUTO = 0
        const val DECISION = 1
        const val BLEND = 2

        /**
         * [chat]은 대화 모델이 판단을 맡을 수 있는지(판단 시퀀스가 있고 [TurnJudge.qualified]), [model]은 결정 모델이 올라와 있는지다.
         */
        fun of(source: Int, chat: Boolean, model: Boolean): JudgeRoute = when {
            !chat && !model -> NONE
            !model -> CHAT
            !chat -> MODEL
            source == DECISION -> MODEL
            source == BLEND -> BOTH
            else -> CHAT
        }

        /** 결정 모델을 올려 둘 값어치가 있는지. [AUTO]에서 대화 모델이 판단을 맡으면 쓰이지 않으므로 올리지 않는다(메모리 1GB). */
        fun wantsModel(source: Int, chat: Boolean): Boolean = source == DECISION || source == BLEND || !chat

        /**
         * 결정 모델을 올릴 장치의 차례. [devices]는 이 기기에서 쓸 수 있는 가속 장치의 이름("NPU", "GPU")이고 빠른 것이 앞이다.
         * 대화 모델이 쓰는 장치([chatDevice])는 피한다: 한 장치에 둘을 올리면 그 장치가 따로 가진 한도(NPU 의 주소 공간, GPU 의 버퍼)를
         * 대화 모델과 나눠 쓴다. 기기의 메모리는 하나라서 어느 장치에 올리든 전체에서는 파일 크기만큼 더 든다.
         * 가속 장치가 남지 않으면 CPU("")에 올린다. 대화 모델도 CPU 면 둘 다 CPU 에 있게 된다.
         */
        fun devices(devices: List<String>, chatDevice: String): List<String> =
            devices.filter { !it.equals(chatDevice, ignoreCase = true) } + ""
    }
}
