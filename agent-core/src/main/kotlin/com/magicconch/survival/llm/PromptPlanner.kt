package com.magicconch.survival.llm

import com.magicconch.survival.agent.Board
import com.magicconch.survival.kb.Hit

/**
 * 토크나이저를 불러오지 않고 문자 종류로 토큰 수를 어림한다. 입력을 조립하기 전에 매번 불러야 해서 가벼워야 한다.
 * 비율은 LFM3 토크나이저로 시스템 프롬프트·내장 가이드를 잰 값에 맞췄고, 모자라게 세는 쪽이 위험하므로 살짝 크게 잡았다.
 * 다른 모델의 토크나이저는 달라서 어림이 빗나갈 수 있다. 그때는 넘친 입력을 줄여 다시 보낸다([PromptPlanner.RETRY_SCALE]).
 */
object TokenEstimate {
    /** 한글·한자·가나 한 글자의 몫. 글자 수 상한을 토큰에서 거꾸로 구할 때도 쓴다. */
    const val CJK_RATE = 0.85

    fun of(text: String): Int {
        var total = 0.0
        for (c in text) total += when {
            c == '\n' -> 0.5
            c == ' ' -> 0.1
            c in 'a'..'z' || c in 'A'..'Z' -> 0.3
            c in '0'..'9' -> 0.8
            c.code < 128 -> 1.0
            c in '가'..'힣' || c in '぀'..'ヿ' || c in '㐀'..'鿿' -> CJK_RATE
            c.isLetter() -> 0.45
            else -> 1.0
        }
        return kotlin.math.ceil(total).toInt()
    }

    /** 어림값이 [tokens] 안에 드는 앞부분. */
    fun take(text: String, tokens: Int): String {
        if (of(text) <= tokens) return text
        var lo = 0
        var hi = text.length
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (of(text.substring(0, mid)) <= tokens) lo = mid else hi = mid - 1
        }
        return prefix(text, lo)
    }

    /** 앞에서 [length] 글자. 이모지를 반으로 쪼개면 네이티브 쪽에서 UTF-8 로 바꿀 수 없으므로 그 앞에서 멈춘다. */
    fun prefix(text: String, length: Int): String {
        val end = if (length in 1 until text.length && text[length - 1].isHighSurrogate()) length - 1 else length
        return text.substring(0, end)
    }
}

/**
 * 컨텍스트 안에 들어갈 입력을 고른다. 안드로이드에 기대지 않는 순수 함수라 단위 테스트로 규칙을 고정한다.
 *
 * LiteRT-LM 은 입력이 컨텍스트를 넘으면 잘라 주지 않고 오류를 내고, 답변 자리를 따로 비워 주지도 않는다.
 * 그래서 답변 몫을 먼저 떼고, 남은 자리를 현재 상황 → 앱 데이터 → 근거 문서 → 일지 → 이전 대화 순으로 나눈다.
 */
object PromptPlanner {
    /** 어림이 빗나간 만큼을 받아 줄 여유와, 대화 템플릿이 메시지마다 덧붙이는 토큰. */
    private const val MARGIN_TOKENS = 48
    private const val PER_TURN_TOKENS = 8

    /** 이미지 하나가 차지하는 자리. Gemma 비전 인코더의 가장 큰 해상도 기준이다. */
    private const val IMAGE_TOKENS = 1120

    private const val MIN_OUTPUT_TOKENS = 256
    private const val MIN_QUESTION_TOKENS = 64

    /** "[내 일지]" 머리말의 몫. 본문 글자 수 상한에 들어가지 않으므로 먼저 뗀다. */
    private const val DIARY_HEADER_TOKENS = 100
    private const val MIN_DIARY_BODY_TOKENS = 80

    /** 앱 데이터([Board])가 남은 자리에서 쓸 수 있는 몫(%). */
    private const val BOARD_SHARE = 35

    /** 어림이 모자라 입력이 넘쳤을 때 질문·근거 문서·일지·이전 대화에 줄 몫. 넘친 만큼을 정확히 알 수 없어 크게 줄인다. */
    const val RETRY_SCALE = 0.5

    data class Request(
        val contextTokens: Int,
        val maxOutputTokens: Int,
        val thinking: Boolean,
        val system: String,
        val question: String,
        val hits: List<Hit>,
        val situation: String,
        /** 응급 카드가 뜬 턴. 근거 문서를 이전 대화보다 무조건 앞세운다. */
        val emergency: Boolean,
        /** 질문이 일지를 직접 가리키면 일지 몫을 더 준다. */
        val diaryExplicit: Boolean,
        /** 주어진 글자 수로 일지를 만든다. 붙일 것이 없으면 빈 문자열이다. */
        val diary: (maxChars: Int) -> String,
        /** 오래된 것부터 최신 순. */
        val history: List<Turn>,
        val hasImage: Boolean = false,
        /** 질문 상한과 시스템 프롬프트·이미지를 뺀 나머지 자리에 곱한다. 고정 몫까지 줄이면 사진 턴은 근거 문서가 전부 빠진다. */
        val freeScale: Double = 1.0,
        /** 이 모델의 실제 토큰 수가 어림보다 몇 배 많은지. 답을 하나 만들 때마다 엔진이 고친다. */
        val tokenFactor: Double = 1.0,
        /** 물자·의료 정보·주변 시설처럼 이번 질문에 고른 앱 데이터와 앞날에 대한 것. */
        val board: Board = Board.EMPTY,
    )

    data class Plan(
        val prompt: String,
        val history: List<Turn>,
        /** 실제로 프롬프트에 들어간 근거 문서. 출처 표시는 이것만 보여 준다. */
        val hits: List<Hit>,
        val diaryUsed: Boolean,
        /** 일지에 준 글자 수. 일지를 쓰지 않았으면 0 이다. */
        val diaryChars: Int,
        val estimatedInputTokens: Int,
        /** 실제로 프롬프트에 들어간 앱 데이터. */
        val board: Board = Board.EMPTY,
        /** [prompt] 에서 질문을 뺀 부분과 잘라 낸 질문. 자료를 시스템 지시에 붙여 보낼 때 쓴다. */
        val context: String = "",
        val question: String = prompt,
    )

    /** 답변이 쓸 자리. 입력이 많아도 이만큼은 남긴다. 생각하기를 켜면 생각도 이 자리를 쓰므로 더 남긴다. */
    fun outputReserve(contextTokens: Int, maxOutputTokens: Int, thinking: Boolean): Int {
        val share = contextTokens * (if (thinking) 40 else 20) / 100
        return minOf(maxOutputTokens, share).coerceAtLeast(MIN_OUTPUT_TOKENS)
    }

    fun plan(r: Request): Plan {
        val context = r.contextTokens
        // 실제 토큰 수 = 어림 × 배수이므로, 어림으로 쓸 수 있는 자리를 그만큼 줄인다.
        val budget = ((context - outputReserve(context, r.maxOutputTokens, r.thinking) - MARGIN_TOKENS) / r.tokenFactor).toInt()
        val systemCost = TokenEstimate.of(r.system)
        val fixedCost = systemCost + PER_TURN_TOKENS + if (r.hasImage) IMAGE_TOKENS else 0
        // 지나치게 긴 질문 하나가 근거 문서와 답변 자리까지 밀어내지 않게 한다.
        val questionLimit = (minOf(context / 3, budget - fixedCost) * r.freeScale).toInt().coerceAtLeast(MIN_QUESTION_TOKENS)
        val question = TokenEstimate.take(r.question, questionLimit)
        var free = ((budget - fixedCost - TokenEstimate.of(question)).coerceAtLeast(0) * r.freeScale).toInt()

        // 상황은 조언을 바꿀 값만 짧게 오므로 먼저 자리를 잡는다. 응급 때 근거 문서가 자리를 다 쓰면 위치와 배터리 경고가 빠진다.
        val situation = r.situation.takeIf { TokenEstimate.of(it) <= free }.orEmpty()
        free -= TokenEstimate.of(situation)

        // 앱 데이터는 계산이 끝난 몇 줄이라 근거 문서보다 먼저 자리를 잡되, 문서를 밀어내지 않게 몫을 묶는다.
        val board = PromptFormat.fitBoard(r.board, free * BOARD_SHARE / 100)
        if (!board.isEmpty) free -= TokenEstimate.of(PromptFormat.assemble("", "", "", "", board))

        val background = PromptFormat.background(r.hits, if (r.emergency) free else free * 6 / 10)
        free -= TokenEstimate.of(background.text)

        val diaryTokens = if (r.diaryExplicit) free * 2 / 3 else free / 3
        val diaryBodyTokens = diaryTokens - DIARY_HEADER_TOKENS
        // 한글 기준으로 글자 수로 바꾼다. 어림값으로 다시 확인하므로 넘치면 뺀다.
        val diaryChars = (diaryBodyTokens / TokenEstimate.CJK_RATE).toInt()
        val diary = if (diaryBodyTokens < MIN_DIARY_BODY_TOKENS) "" else
            r.diary(diaryChars).takeIf { TokenEstimate.of(it) <= diaryTokens }.orEmpty()
        free -= TokenEstimate.of(diary)

        // 대화의 흐름이 끊기지 않게 최신 턴부터 통째로 담고, 안 들어가는 턴에서 멈춘다.
        val kept = ArrayList<Turn>()
        for (t in r.history.asReversed()) {
            val cost = TokenEstimate.of(t.user) + TokenEstimate.of(t.model) + PER_TURN_TOKENS * 2
            if (cost > free) break
            free -= cost
            kept += t
        }
        kept.reverse()

        val contextText = PromptFormat.context(background.text, situation, diary, board)
        val prompt = PromptFormat.assemble(question, background.text, situation, diary, board)
        val input = fixedCost + TokenEstimate.of(prompt) +
            kept.sumOf { TokenEstimate.of(it.user) + TokenEstimate.of(it.model) + PER_TURN_TOKENS * 2 }
        return Plan(prompt, kept, background.used, diary.isNotEmpty(), if (diary.isEmpty()) 0 else diaryChars, input, board, contextText, question)
    }

    /** 어림을 줄일 일은 없으므로 1 아래로 내리지 않는다. 2 를 넘는 값은 측정이 잘못된 것으로 보고 막는다. */
    fun measuredFactor(usedTokens: Int, estimatedTokens: Int): Double =
        (usedTokens.toDouble() / estimatedTokens).coerceIn(1.0, 2.0)

    /** LiteRT-LM 이 입력이 컨텍스트보다 길 때 내는 오류인지. */
    fun isOverflow(t: Throwable): Boolean {
        val m = t.message ?: return false
        return m.contains("too long", ignoreCase = true) || m.contains("Exceeding the maximum", ignoreCase = true)
    }

    /** 이전 답변을 [maxChars] 안에서 문장이나 줄이 끝나는 곳까지만 남긴다. 낱말 중간에서 끊긴 글은 모델이 그대로 이어 쓰기 쉽다. */
    fun shortenAnswer(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        val head = TokenEstimate.prefix(text, maxChars)
        // 끝낼 자리가 너무 앞이면 내용이 거의 사라지므로 그대로 자른다.
        for (i in head.indices.reversed()) {
            if (i < maxChars / 2) break
            val c = head[i]
            val sentenceEnd = (c == '.' || c == '?' || c == '!') && !head[(i - 1).coerceAtLeast(0)].isDigit()
            if (c == '\n' || sentenceEnd) return head.substring(0, if (c == '\n') i else i + 1).trimEnd()
        }
        return head.trimEnd()
    }
}
