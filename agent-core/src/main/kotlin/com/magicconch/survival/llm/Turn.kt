package com.magicconch.survival.llm

/** 한 번의 대화 턴 이전 기록(질문/답변 텍스트). RAG 컨텍스트는 포함하지 않는다. */
data class Turn(val user: String, val model: String)
