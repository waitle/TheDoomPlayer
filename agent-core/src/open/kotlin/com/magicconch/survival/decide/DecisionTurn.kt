package com.magicconch.survival.decide

import com.magicconch.survival.agent.AgentInput
import com.magicconch.survival.agent.AgentOutput
import com.magicconch.survival.agent.AgentTurn
import com.magicconch.survival.llm.TurnJudge

/*
 * 공개 저장소용 기본 구현. 결정 엔진은 비공개 소스(src/private)에 있고, 여기서는 기본 구현([AgentTurn])으로 넘긴다.
 * 공개 API(이름·시그니처)는 비공개 구현과 같아야 한다.
 */
object DecisionTurn {
    fun callsFor(backend: String, powerSaver: Boolean, qualified: Boolean = true): Int =
        TurnJudge.callsFor(backend, powerSaver, qualified)

    fun build(i: AgentInput): AgentOutput = AgentTurn.build(i)
}
