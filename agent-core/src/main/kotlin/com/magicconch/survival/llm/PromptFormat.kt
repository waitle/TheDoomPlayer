package com.magicconch.survival.llm

import com.magicconch.survival.agent.Board
import com.magicconch.survival.kb.Hit

/**
 * 근거 문서·현재 상황·일지·앱 데이터를 모델 입력의 글로 묶는다. 어떤 규칙을 줄지와 상관없는 서식과 자르기만 맡는다.
 * [PromptPlanner] 가 컨텍스트 몫을 따질 때 이것으로 잰다.
 */
object PromptFormat {
    data class Background(val text: String, val used: List<Hit>)

    /** 안내 화면용 마크다운 기호는 모델에게 뜻이 없고 토큰만 쓴다. 문서 원본은 안내 화면이 그대로 쓰므로 여기서만 벗긴다. */
    private fun compactLines(text: String): List<String> = text.lineSequence()
        .map { it.replace("**", "").trim().removePrefix("### ").replace(Regex("^>\\s*"), "") }
        .filter { it.isNotEmpty() }
        .toList()

    /** 내장 가이드는 금지를 "떼지 말고", "풀지 않는다", "넣지 않고"처럼 쓴다. */
    private val SAFETY_LINE = Regex("⚠|금지|주의|위험|지 ?말|지 ?마|지 ?않|안 ?됩|피한다|피하")

    /**
     * 근거 문서를 [budgetTokens] 안에 담는다. 관련도 순서대로 통째로 넣고, 다음 문서가 다 들어가지 않으면 앞줄부터 들어가는 만큼 넣는다.
     * 줄일 때도 경고 줄은 먼저 자리를 잡는다. 하지 말라는 말이 잘리면 남은 절차가 오히려 위험해질 수 있다.
     */
    fun background(hits: List<Hit>, budgetTokens: Int): Background {
        val used = ArrayList<Hit>()
        val blocks = ArrayList<String>()
        var left = budgetTokens - TokenEstimate.of(BACKGROUND_TITLE) - 1
        for (h in hits) {
            val title = "(${used.size + 1}) ${h.chunk.article.title} > ${h.chunk.heading}"
            val lines = compactLines(h.chunk.text)
            val whole = (listOf(title) + lines).joinToString("\n")
            if (TokenEstimate.of(whole) + 1 <= left) {
                left -= TokenEstimate.of(whole) + 1
                blocks += whole
                used += h
                continue
            }
            val kept = fitLines(lines, left - TokenEstimate.of(title) - 1)
            if (kept.isNotEmpty()) {
                blocks += (listOf(title) + kept).joinToString("\n")
                used += h
            }
            break
        }
        if (blocks.isEmpty()) return Background("", emptyList())
        return Background(BACKGROUND_TITLE + "\n" + blocks.joinToString("\n"), used)
    }

    /** 경고 줄을 먼저 담고, 나머지는 앞에서부터 들어가는 데까지 담아 원래 순서로 돌려준다. */
    private fun fitLines(lines: List<String>, budget: Int): List<String> {
        var left = budget
        val keep = BooleanArray(lines.size)
        fun tryKeep(i: Int): Boolean {
            val cost = TokenEstimate.of(lines[i]) + 1
            if (cost > left) return false
            left -= cost
            keep[i] = true
            return true
        }
        lines.indices.filter { SAFETY_LINE.containsMatchIn(lines[it]) }.forEach { tryKeep(it) }
        for (i in lines.indices) if (!keep[i] && !tryKeep(i)) break
        return lines.filterIndexed { i, _ -> keep[i] }
    }

    /** 검색 결과 + 현재 상황 + 질문을 하나의 사용자 메시지로 구성. 덧붙일 내용이 없으면 질문만 보낸다. */
    fun build(question: String, hits: List<Hit>, situation: String, diary: String = "", ragTokens: Int = Int.MAX_VALUE): String =
        assemble(question, background(hits, ragTokens).text, situation, diary)

    /**
     * 질문을 맨 끝에 둔다. 작은 모델은 마지막에 읽은 것에 답하므로, 자료가 길어도 질문이 묻히지 않는다.
     * [board] 의 사실은 [현재 상황] 아래에 한 줄씩 붙고, 앞날에 대한 것과 되물을 말은 제목을 따로 둔다.
     */
    fun assemble(question: String, background: String, situation: String, diary: String, board: Board = Board.EMPTY): String {
        val context = context(background, situation, diary, board)
        return if (context.isEmpty()) question else "$context\n[질문]\n$question"
    }

    /**
     * 질문을 뺀 나머지: 일지, 근거 문서, 현재 상황, 앞날, 되물을 말. 시스템 지시 끝에 붙이면 사용자 차례에는 질문만 남는다.
     */
    fun context(background: String, situation: String, diary: String, board: Board = Board.EMPTY): String = buildString {
        if (diary.isNotBlank()) appendLine(diary)
        if (background.isNotEmpty()) appendLine(background)
        if (situation.isNotBlank() || board.facts.isNotEmpty()) {
            appendLine(SITUATION_TITLE)
            if (situation.isNotBlank()) appendLine(situation)
            board.facts.forEach { appendLine(it) }
        }
        if (board.outlook.isNotEmpty()) {
            appendLine(OUTLOOK_TITLE)
            board.outlook.forEach { appendLine("- $it") }
        }
        board.ask?.let {
            appendLine(ASK_TITLE)
            appendLine(it)
        }
        // 작은 모델은 마지막에 읽은 것을 가장 무겁게 본다. 사용자가 못 한다고 한 것이 자료의 절차보다 뒤에 와야 절차가 그것을 덮지 못한다.
        if (board.known.isNotEmpty()) {
            appendLine(KNOWN_TITLE)
            board.known.forEach { appendLine("- $it") }
        }
    }.trimEnd('\n')

    /** [board] 에서 [budgetTokens] 안에 드는 만큼만 남긴다. 사용자가 말한 사정 → 사실 → 되물을 말 → 앞날 순으로 자리를 준다. */
    fun fitBoard(board: Board, budgetTokens: Int): Board {
        if (board.isEmpty) return board
        var left = budgetTokens
        fun take(lines: List<String>, title: String): List<String> {
            val kept = ArrayList<String>()
            var room = left - TokenEstimate.of(title) - 1
            for (l in lines) {
                val cost = TokenEstimate.of(l) + 2
                // 긴 줄 하나가 안 들어간다고 뒤의 짧은 줄(알레르기 등)까지 버리지 않는다.
                if (cost > room) continue
                room -= cost
                kept += l
            }
            if (kept.isNotEmpty()) left = room
            return kept
        }
        val known = take(board.known, KNOWN_TITLE)
        val facts = take(board.facts, SITUATION_TITLE)
        val ask = board.ask?.let { take(listOf(it), ASK_TITLE).firstOrNull() }
        val outlook = take(board.outlook, OUTLOOK_TITLE)
        return Board(facts, outlook, ask, known)
    }

    private const val SITUATION_TITLE = "[현재 상황]"
    private const val OUTLOOK_TITLE = "[미리 챙길 것]"
    private const val ASK_TITLE = "[되물을 것]"
    const val KNOWN_TITLE = "[사용자가 이미 말한 사정]"
    private const val BACKGROUND_TITLE = "[참고 자료]"
}
