package com.magicconch.survival.agent

import com.magicconch.survival.kb.Hit
import com.magicconch.survival.llm.TurnJudge
import com.magicconch.survival.llm.PromptPlanner
import com.magicconch.survival.llm.Turn

/*
 * 대화 한 턴의 입력과 출력. 조립은 [AgentTurn.build] 가 한다.
 * AgentTurn 은 빌드에 따라 구현이 다르다: 비공개 소스(src/private)가 있으면 그것을, 없으면 기본 구현(src/open)을 쓴다.
 */

data class AgentInput(
    val question: String,
    val langCode: String = "ko",
    /** [langCode] 의 영어 이름. 한국어가 아닐 때 답변 언어를 지정하는 데 쓴다. */
    val langName: String = "Korean",
    val contextTokens: Int,
    val maxOutputTokens: Int,
    val thinking: Boolean = false,
    /** 절전 중. 답을 짧게 끝내게 한다. */
    val concise: Boolean = false,
    /** 위급한 턴: 응급 카드가 떴거나, 앞 턴의 응급 상황을 이어 말하는 중이다([ongoing]). */
    val emergency: Boolean = false,
    /**
     * 앞 턴의 응급 상황을 이어 말하는 턴(이번 말에는 응급 카드가 뜨지 않았다). [emergency]와 함께 켠다.
     * 신고하라는 말과 이미 한 조치를 되풀이하지 않고 다음 조치로 넘어가게 한다.
     */
    val ongoing: Boolean = false,
    /**
     * 위급한 턴의 응급 카드가 가리킨 문서 id: 이번 말에 뜬 카드, 없으면 이어지는 응급의 카드([com.magicconch.survival.kb.ChatRetriever.ongoing]).
     * 이어지는 턴에는 카드 문서가 [hits]의 뒤쪽에 붙거나 빠지기도 해서, 어느 응급인지는 [hits]로 알 수 없다.
     */
    val card: String? = null,
    /**
     * 아직 떠나지 않은 응급 상황의 카드가 가리킨 문서 id([com.magicconch.survival.kb.ChatRetriever.standing]). 이번 턴이 그 응급을
     * 이어 말하지 않았어도(대꾸, 마음만 말한 것) 값이 있다. 그런 턴은 일상 대화 규칙으로 답하는데, 그 규칙은 앞에 응급이 있었다는 것을 모른다.
     */
    val standing: String? = null,
    /** 검색을 켜 둔 상태인지. 꺼 두면 근거 문서가 없어도 일상 대화로 보지 않는다(기존 동작). */
    val ragEnabled: Boolean = true,
    val hits: List<Hit> = emptyList(),
    val hasImage: Boolean = false,
    val snapshot: AppSnapshot,
    val topics: Set<Topic>,
    val diaryExplicit: Boolean = false,
    val diary: (maxChars: Int) -> String = { "" },
    val history: List<Turn> = emptyList(),
    val tokenFactor: Double = 1.0,
    val freeScale: Double = 1.0,
    /**
     * 자료와 앱 데이터를 시스템 지시 끝에 붙이고 사용자 차례에는 질문만 보낸다.
     * 끄면 예전처럼 사용자 차례 하나에 자료와 "[질문]" 을 함께 넣는다(실험실에서 견주어 볼 때 쓴다).
     */
    val contextInSystem: Boolean = true,
    /** 작은 모델(앱의 낮은 사양 등급). 짧은 규칙을 쓰고 되물을 말을 그대로 읽을 문장으로 준다. */
    val compact: Boolean = false,
    /**
     * 이 대화에서 사용자가 앞서 한 말 전부(오래된 것부터, 이번 [question] 은 빼고).
     * [history] 는 컨텍스트에 맞춰 잘리지만 "전화가 안 터져", "랜턴이 없어" 같은 사정은 대화가 길어져도 잊으면 안 된다.
     */
    val said: List<String> = emptyList(),
    /**
     * 직전 답의 원문. [history]의 답은 길면 앞부분만 남아서, 답 끝에 붙은 되물음이 잘려 나간다.
     * 이번 말이 그 되물음에 대한 답인지 알아보는 데 쓴다. 없으면 [history]의 마지막 답을 본다.
     */
    val lastAnswer: String? = null,
    /** 이번 턴에 쓸 판단기. 없으면 낱말 규칙만으로 정한다. 컨텍스트가 넘쳐 턴을 다시 조립할 때는 같은 것을 넘겨 다시 묻지 않게 한다. */
    val judge: TurnJudge = TurnJudge.NONE,
    /**
     * 낱말 규칙으로 거르지 않고 넓게 찾은 문서. 판단기가 [hits]와 합쳐 제목을 읽고 고른다. 판단기가 없으면 쓰지 않는다.
     */
    val candidates: List<Hit> = emptyList(),
    /**
     * 이번 턴이 이어 말한 상황의 기준 문서 id([com.magicconch.survival.kb.ChatRetriever.anchored]).
     * 판단기가 이번 말에 맞는 문서를 골라도 이 문서는 근거에서 빼지 않는다.
     */
    val anchor: String? = null,
    /**
     * 직전 턴에 실제로 근거로 붙은 문서의 id([com.magicconch.survival.kb.ChatRetriever.inUse]). 이 대화가 이미 읽고 있는 문서다.
     * 판단기가 이번 말만 보고 "맞는 자료 없음"이라고 해도 이 문서는 빼지 않고("나무도 다 젖었어"의 불 피우기 문서),
     * 새로 붙는 문서에만 하는 확인도 거치지 않는다.
     */
    val inUse: Set<String> = emptySet(),
    /**
     * 이 대화에서 판단기가 곤란한 사정이라고 본 말([AgentOutput.plight]가 켜진 턴의 [question]).
     * 낱말 규칙은 [said]만 보고도 다시 읽을 수 있지만 판단기의 답은 그 턴에만 있어서, 부르는 쪽이 대화가 끝날 때까지 모아 두었다가 넘긴다.
     * 없으면 "강아지가 초콜릿을 먹었어" 다음의 "얼마나 먹으면 위험해?"를 곤란한 대화 가운데 한 말로 보지 못한다.
     */
    val plights: Set<String> = emptySet(),
    /** 붙일 근거 문서 수의 상한([hits]를 찾을 때 준 값). 절전이면 줄고 컨텍스트가 크면 는다. */
    val hitLimit: Int = 3,
    /**
     * 문서 id 와 개수를 받아 그 문서의 절을 이번 검색에 맞는 순서로 돌려준다([com.magicconch.survival.kb.ChatRetriever.sections]).
     * 근거가 한 문서로 모였을 때 그 문서의 나머지 절(절차, 하지 말 것)을 채우는 데 쓴다. 없으면 채우지 않는다.
     */
    val sections: (articleId: String, limit: Int) -> List<Hit> = { _, _ -> emptyList() },
    /**
     * 답보다 먼저 짧은 판단 메모를 쓰게 한다([AgentOutput.memo]). 메모도 만들어야 하는 토큰이라 일상 대화, 절전 중([concise]),
     * 모델이 스스로 생각하는 턴([thinking])에는 켜 두어도 쓰지 않는다.
     */
    val memo: Boolean = false,
)

data class AgentOutput(
    /** 엔진에 넘길 시스템 지시. [AgentInput.contextInSystem] 이면 이번 턴의 자료가 뒤에 붙어 있다. */
    val system: String,
    /** 엔진에 넘길 사용자 차례의 글. */
    val user: String,
    val plan: PromptPlanner.Plan,
    /** 근거 문서도 위급도 앱 데이터 질문도 아닌 평범한 대화. */
    val everyday: Boolean,
    val temperature: Double,
    /**
     * [system] 의 앞부분 가운데 턴이 바뀌어도 그대로인 글(인물과 원칙). 비어 있으면 나눌 것이 없다.
     * llama.cpp 는 이것을 대화 맨 앞에, 나머지(이번 턴의 규칙과 자료)를 질문 바로 앞에 두어 앞부분과 이전 대화를 KV 캐시에서 다시 쓴다.
     */
    val stable: String = "",
    /** 이번 턴에 코드가 정한 것(답의 꼴, 되물을지, 고른 자료). 실험실 기록용이고 모델에게 가지 않는다. */
    val notes: List<String> = emptyList(),
    /**
     * 모델의 답이 끝난 뒤 한 줄 띄우고 그대로 붙일 말. 없으면 null.
     * 되물을 문장을 모델에게 쓰게 하면 빼먹거나 고쳐 쓰고, 그러면 다음 말이 그 물음에 대한 답인지 알 수 없다. 그래서 코드가 붙인다.
     */
    val closing: String? = null,
    /**
     * 모델이 답 끝에 스스로 붙인 물음을 지운다. 되물을지는 코드가 정하고([closing]) 그 밖의 턴은 묻지 않고 끝내게 했는데,
     * Gemma 는 "질문으로 답을 끝내지 않습니다"를 받고도 열 번에 서너 번은 "지금 주변에 물이 흐르는 곳이 있나요?"로 끝냈다.
     */
    val dropTrailingAsk: Boolean = false,
    /**
     * [AHEAD_MARK]로 시작하는 줄을 지운다. 이번 턴에 미리 알릴 것을 주지 않았는데도 작은 모델은 이전 대화의 제 답을 흉내 내
     * 같은 "미리:" 줄을 다시 쓴다.
     */
    val dropAhead: Boolean = false,
    /**
     * 낱말 규칙으로는 잡담이었는데 판단기가 곤란한 사정이라고 본 턴. 부르는 쪽은 이 턴의 질문을 모아 두었다가
     * 다음 턴부터 [AgentInput.plights]로 넘긴다.
     */
    val plight: Boolean = false,
    /**
     * 낱말 규칙은 통과했지만([AgentInput.hits]) 판단기가 이번 말에 맞지 않는다고 뺀 문서의 id.
     * 부르는 쪽이 검색기에 알려, 뺀 문서가 다음 턴에 이어 말하는 상황의 문서로 되돌아오지 않게 한다
     * ([com.magicconch.survival.kb.ChatRetriever.used]).
     */
    val dismissed: Set<String> = emptySet(),
    /**
     * 이 턴의 답에 꼭 있어야 하는 말. 모델의 답에 없으면 코드가 답 뒤에 붙인다([finish]).
     * 쓸 문장을 따옴표에 넣어 주어도 작은 모델은 번호 사이에 넣으라고 한 문장을 자주 빼먹는다. 빠지면 안 되는 말만 여기에 둔다.
     */
    val ensure: List<Ensure> = emptyList(),
    /**
     * 이 턴의 답이 해서는 안 되는 말로 끝나면 그 끝줄을 바꾼다([finish]). 하지 말라고 규칙에 적어 주어도 작은 모델은 답의 끝줄
     * ("상황이 나빠지면 …")을 늘 쓰던 말로 채운다. 끝줄만 본다. 번호 사이의 줄은 지우면 번호가 어긋나므로 건드리지 않는다.
     */
    val endSwap: EndSwap? = null,
    /**
     * 이 턴의 답에서 번호로 쓴 단계를 떼고 끝줄을 정해 둔 문장으로 한다([finish]). 자료에 할 일이 없어 번호를 쓰지 말라고 한 턴에 쓴다.
     * 쓰지 말라고 해도 작은 모델은 번호를 쓰고, 자료에 없으니 그 단계는 지어낸 것이다.
     */
    val leadOnly: LeadOnly? = null,
    /**
     * 이 턴의 규칙이 답보다 먼저 판단 메모([MEMO_OPEN] … [MEMO_CLOSE])를 쓰게 했다. 메모는 모델이 답을 쓰기 전에 벌어진 일,
     * 못 쓰는 것, 쓸 자료, 결정을 제 손으로 적어 보게 하는 자리이고 사용자에게는 보이지 않는다([shown], [finish]).
     */
    val memo: Boolean = false,
    /**
     * 이 턴의 답이 시작해야 하는 문장. 결정 엔진이 결정을 문장까지 정한 턴에 쓴다([DecisionTrace]).
     * 규칙에 따옴표로 넣어 주어도 모델이 다른 말로 시작하면 코드가 답 앞에 붙인다([finish]).
     */
    val lead: Lead? = null,
    /** 결정 엔진이 이 턴에 읽은 것과 정한 것. 낱말 규칙 엔진([AgentTurn])의 턴에는 없다. 모델에게는 가지 않는다. */
    val decision: DecisionTrace? = null,
    val outputLimit: Int = Int.MAX_VALUE,
) {
    /**
     * 답의 앞머리([HEAD_CHARS]자)에 [said]가 없으면 [line]을 첫 문장으로 붙인다. [said]는 모델이 제 말로 쓴 것도 알아보도록 넓게 잡는다.
     * 답의 첫 문장이 [wrong]에 맞으면(결정이 "아니요"인데 "네"로 시작했다) 그 문장을 [line]으로 바꾼다. 앞에 붙이기만 하면 두 문장이 맞선다.
     */
    class Lead(val said: Regex, val line: String, val wrong: Regex? = null)

    /** 만드는 중인 답 [partial]에서 화면에 보일 부분. 메모를 쓰는 동안은 빈 글이다. */
    fun shown(partial: String): String = clean(if (memo) withoutMemo(partial, done = false) else partial)

    private fun clean(text: String): String {
        if ("</think>" !in text) return text
        val before = text.substringBefore("</think>").trim()
        val after = text.substringAfter("</think>").trim().replace("</think>", "")
        return if (before == after || after.isEmpty()) before else (before + " " + after).trim()
    }

    /**
     * 번호(또는 글머리표)로 쓴 첫 줄부터 뒤를 모두 떼고 [end]를 끝줄로 붙인다. 번호가 없는 답은 그대로 두고,
     * 끝줄 노릇을 하는 말([said])이 없을 때만 [end]를 붙인다.
     */
    class LeadOnly(val said: Regex, val end: String)

    /** 답에 [said]가 없으면 [line]을 붙인다. [said]는 모델이 제 말로 쓴 것도 알아보도록 넓게 잡는다(두 번 말하지 않게). */
    /**
     * [twice]는 [line]을 겹쳐 쓴 것을 지울 때, 앞의 말이 이미 같은 말을 시켰는지 알아보는 식이다. [said]보다 좁게 잡는다.
     * "신고 준비를 하세요" 다음의 신고 줄을 겹친 것으로 보고 지우면 신고하라는 말이 답에서 사라진다.
     */
    class Ensure(val said: Regex, val line: String, val twice: Regex = said)

    /** 답의 끝줄이 [wrong]에 맞으면 [line]으로 바꾼다. [line]이 답에 이미 있으면 그 끝줄만 뗀다. */
    class EndSwap(val wrong: Regex, val line: String)

    /**
     * 화면에 보이고 다음 턴의 이전 대화로 남는 답: 모델이 쓴 [answer]에서 시키지 않은 꼬리를 떼고([dropTrailingAsk], [dropAhead]),
     * 앞에서 한 문장을 되풀이한 줄을 지우고([withoutRepeats]), 쓰지 말라고 한 번호를 떼고([leadOnly]),
     * 해서는 안 되는 말로 끝난 끝줄을 바꾸고([endSwap]), 뒤에 빠진 [ensure]의 말과 [closing]을 붙인다.
     * 고칠 것이 없으면 [answer] 그대로다. 물음([closing])은 맨 끝에 둔다. 다음 말이 그 물음의 답으로 읽혀야 한다.
     */
    fun finish(answer: String): String {
        var body = clean(if (memo) withoutMemo(answer, done = true) else answer).trimEnd()
        // 결정 엔진은 첫 문장을 따옴표에 넣어 준다([이번 답]). 모델이 따옴표째 옮겨 쓴 첫 줄은 따옴표를 뗀다.
        if (decision != null) {
            body = QUOTED_HEAD.replaceFirst(body, "\$1")
            // [이번 답]의 줄을 답에 옮겨 쓴 것은 지운다("지금 주변에 닥친 위험을 겪고 있고, 앱이 본 급한 정도는 …입니다.").
            if (RULE_ECHO.containsMatchIn(body)) body = body.lines().filterNot { RULE_ECHO.containsMatchIn(it) }.joinToString("\n").trim()
        }
        // 붙이라고 한 줄([ensure])을 모델이 그대로 썼는데 바로 앞줄이 이미 같은 말이면 그 줄은 지운다.
        if (ensure.isNotEmpty()) {
            val lines = body.lines()
            val kept = lines.filterIndexed { n, line ->
                val before = lines.take(n).lastOrNull { it.isNotBlank() }
                before == null || ensure.none { e -> line.trim() == e.line && e.twice.containsMatchIn(before) }
            }
            if (kept.size != lines.size) body = kept.joinToString("\n")
            // 같은 줄에 이어 쓴 것도 지운다.
            for (e in ensure) {
                val at = body.indexOf(" " + e.line)
                if (at < 0) continue
                val before = body.substring(body.lastIndexOf('\n', at) + 1, at)
                if (e.twice.containsMatchIn(before)) body = body.removeRange(at, at + 1 + e.line.length)
            }
        }
        if (!everyday) body = withoutRepeats(body)
        if (dropAhead) body = body.lines().filterNot { it.trimStart().startsWith(AHEAD_MARK) }.joinToString("\n").trimEnd()
        if (dropTrailingAsk) body = withoutTrailingAsk(body)
        leadOnly?.let { cut ->
            val lines = body.lines()
            val step = lines.indexOfFirst { LIST_ITEM.containsMatchIn(it) }
            val lead = (if (step >= 0) lines.take(step) else lines).filter { it.isNotBlank() }
            if (step >= 0 || !cut.said.containsMatchIn(body)) {
                body = (if (lead.any { cut.said.containsMatchIn(it) }) lead else lead + cut.end).joinToString("\n")
            }
        }
        endSwap?.let { swap ->
            val lines = body.lines()
            val last = lines.indexOfLast { it.isNotBlank() }
            if (last >= 0 && swap.wrong.containsMatchIn(lines[last])) {
                val kept = lines.take(last).joinToString("\n").trimEnd()
                body = if (swap.line in kept) kept else listOf(kept, swap.line).filter { it.isNotEmpty() }.joinToString("\n")
            }
        }
        lead?.let { l ->
            val first = FIRST_SENTENCE.find(body)?.value.orEmpty()
            body = when {
                l.wrong != null && first.isNotEmpty() && l.wrong.containsMatchIn(first) ->
                    listOf(l.line, body.substring(first.length).trim()).filter { it.isNotEmpty() }.joinToString("\n\n")
                !l.said.containsMatchIn(body.take(HEAD_CHARS)) -> listOf(l.line, body).filter { it.isNotEmpty() }.joinToString("\n\n")
                else -> body
            }
        }
        val added = ensure.filterNot { it.said.containsMatchIn(body) }.map { it.line } +
            listOfNotNull(closing?.takeIf { it.isNotBlank() && it !in body })
        return when {
            added.isNotEmpty() -> (listOf(body).filter { it.isNotEmpty() } + added).joinToString("\n\n")
            body == answer.trimEnd() -> answer
            else -> body
        }
    }

    /** [system] 에서 [stable] 을 뺀 나머지. */
    val turnSystem: String get() = if (stable.isNotEmpty() && system.startsWith(stable)) system.substring(stable.length).trim() else system

    companion object {
        /** 답의 첫머리로 보는 글자 수([lead]). 결론 한 문장과 이유 한 줄이 들어가는 길이다. */
        const val HEAD_CHARS = 120

        /** 결정 엔진이 [이번 답]에 적는 말 가운데 답에 나올 리 없는 것. 모델이 규칙의 줄을 답에 옮겨 쓴 것을 알아본다. */
        val RULE_ECHO = Regex("앱이 본 급한 정도|이번 답의 결정은|\\[이번 답\\]")

        /** 줄 전체를 따옴표로 감싼 첫 줄. "SOS"라는 신호처럼 줄 안의 낱말을 감싼 따옴표는 건드리지 않는다. */
        private val QUOTED_HEAD = Regex("^\\s*[\"“]([^\"“”\\n]{2,})[\"”](?=[ \\t]*(?:\\n|$))")

        /** 답의 첫 문장: 첫 마침표·느낌표·물음표나 줄 끝까지. */
        private val FIRST_SENTENCE = Regex("^[^\\n]*?(?:[.!?。](?=\\s|$)|(?=\\n)|$)")

        /** 답에서 미리 챙길 것을 알리는 줄의 머리말. 규칙이 이 말로 시작하게 시킨다. */
        const val AHEAD_MARK = "미리:"

        /** 판단 메모를 여는 표시와 닫는 표시. 규칙이 이 표시 사이에 메모를 쓰게 시킨다. */
        const val MEMO_OPEN = "<판단>"
        const val MEMO_CLOSE = "</판단>"

        /** 메모의 줄 머리말. 규칙에 적는 꼴과 같아야 한다. */
        val MEMO_SLOTS = listOf("일", "못 쓰는 것", "묻는 것", "자료", "결정")
        // 머리말 앞뒤에 꾸밈("**일:**", "- 일:", "일：")을 붙이는 모델이 있다.
        private const val MEMO_DRESS = "[\\s*\\-#>]*"
        private val MEMO_LINE = Regex("^$MEMO_DRESS(?:" + MEMO_SLOTS.joinToString("|") { Regex.escape(it) } + ")\\s*\\**\\s*[:：]")
        private val MEMO_MARKS = listOf(MEMO_OPEN, MEMO_CLOSE) + MEMO_SLOTS.map { "$it:" }
        private val MEMO_DECISION = Regex("^${MEMO_DRESS}결정\\s*\\**\\s*[:：]\\s*(.*)$")

        /**
         * 모델이 쓴 글 [text]에서 판단 메모를 뗀 나머지. 닫는 표시가 있으면 거기까지, 없으면 글 맨 앞의 메모 줄들(여는 표시와
         * 머리말([MEMO_SLOTS])로 시작하는 줄)이 메모다([splitMemo]). 메모가 없는 글은 그대로다(메모를 건너뛰고 바로 답한 것).
         * [done]이 아니면 아직 쓰는 중이다: 메모의 줄만 나온 동안은 빈 글을 돌려주어 화면에 메모가 비치지 않게 한다.
         * 다 쓴 글에 메모뿐이면 메모의 "결정"을 답으로 쓴다. 빈 답을 내느니 모델이 정한 한 줄을 보여 주는 쪽이 낫다.
         */
        fun withoutMemo(text: String, done: Boolean): String {
            val (memo, rest) = splitMemo(text, done) ?: return text
            if (rest.isNotEmpty() || !done) return rest
            return memo.firstNotNullOfOrNull { MEMO_DECISION.find(it)?.groupValues?.get(1)?.trim(' ', '*')?.takeIf { d -> d.isNotEmpty() } }.orEmpty()
        }

        /** [text]에 든 판단 메모를 한 줄로(실험실 기록용). 없으면 빈 글이다. */
        fun memoOf(text: String): String =
            splitMemo(text, done = true)?.first.orEmpty().map { it.trim() }.filter { MEMO_LINE.containsMatchIn(it) }.joinToString(" / ")

        /**
         * 메모의 줄들과 그 뒤의 글. 메모가 없으면 null.
         * 닫는 표시가 있으면 마지막 닫는 표시까지가 메모다. 그 앞의 줄이 메모처럼 생기지 않았어도(굵은 글씨, 줄이 넘어간 값, 앞에 붙인 말) 보이지 않게 한다.
         * 닫는 표시가 없으면 맨 앞의 메모 줄들만 뗀다([leadingMemo]). 여는 표시로 시작해 아직 쓰는 중이면 닫을 때까지 모두 가린다.
         */
        private fun splitMemo(text: String, done: Boolean): Pair<List<String>, String>? {
            val close = text.lastIndexOf(MEMO_CLOSE)
            if (close >= 0) return text.substring(0, close).split("\n") to text.substring(close + MEMO_CLOSE.length).trim()
            // 여는 표시 앞에 말을 붙였다("네.\n<판단>…"). 그 말은 남기고 표시부터 본다.
            val open = text.indexOf(MEMO_OPEN)
            val head = if (open > 0 && leadingMemo(text, done) == null) text.substring(0, open) else ""
            val body = text.substring(head.length)
            val lead = leadingMemo(body, done) ?: return null
            if (!done && body.trimStart().startsWith(MEMO_OPEN)) return body.split("\n") to head.trim()
            return lead.first to listOf(head.trim(), lead.second).filter { it.isNotEmpty() }.joinToString("\n")
        }

        /** 맨 앞의 메모 줄들(여닫는 표시와 머리말로 시작하는 줄)과 그 뒤의 글. 메모로 시작하지 않으면 null. */
        private fun leadingMemo(text: String, done: Boolean): Pair<List<String>, String>? {
            val lines = text.replace(MEMO_OPEN, "\n$MEMO_OPEN\n").split("\n")
            var end = 0
            var seen = false
            for ((at, line) in lines.withIndex()) {
                val word = line.trim()
                val typing = !done && at == lines.lastIndex
                val memo = word == MEMO_OPEN || MEMO_LINE.containsMatchIn(word) ||
                    // 쓰는 중인 마지막 줄이 표시나 머리말의 앞머리("<판", "</판", "못 쓰")면 메모를 쓰는 중이다.
                    (typing && word.isNotEmpty() && MEMO_MARKS.any { it.startsWith(word) })
                if (word.isNotEmpty() && !memo) break
                seen = seen || memo
                end = at + 1
            }
            if (!seen) return null
            return lines.take(end) to lines.drop(end).joinToString("\n").trim()
        }

        /** 물음표로 끝난다. 굵은 글씨로 싼 물음(**주변에 물이 있나요?**)도 그렇다. */
        private val ASK_END = Regex("[?？][\"'”’)」』*_\\s]*$")

        /**
         * 줄이 따옴표로 끝난다. 같은 문장 안에서 따옴표 앞에 다른 말이 있으면 남에게 할 말을 일러 준 단계다:
         * 3. 어깨를 두드리며 묻습니다: "괜찮으세요? 제 말 들리세요?"
         * 이 줄을 문장으로 쪼개어 보면 뒤쪽 반(제 말 들리세요?")이 물음으로 읽혀, 떼고 나면 따옴표가 열린 채 남는다. 그래서 줄에서 먼저 본다.
         * 따옴표가 제 문장이고 그 속이 물음이면("지금 어디에 계세요?") 사용자에게 던진 물음이다.
         */
        private val QUOTE_TAIL = Regex("[\"“'‘「『]([^\"“”'‘’「」『』]*)[\"”'’」』][.!]?\\s*$")
        private val BULLET = Regex("^\\s*(?:\\d+[.)]|[-*•])\\s*")

        /** "~을 알려 주세요"로 끝나는 부탁. */
        private val TELL_ME = Regex("(?:알려|말씀해|말해) ?주(?:세요|십시오|시겠어요)[.!]?\\s*$")

        /** 알려 주면 더 돕겠다는 말도 물음이다: "어떤 상황인지 알려 주시면 더 정확히 안내해 드릴게요." */
        private val OFFER = Regex(
            "(?:알려|말씀해|말해) ?주시면[^.!?\\n]{0,40}(?:드릴게요|드리겠습니다|드릴 ?수 ?있(?:습니다|어요)|도와 ?드리)[^.!?\\n]{0,6}[.!]?\\s*$",
        )

        /** 사용자의 사정을 묻는 부탁에 드는 말: "어디를 다쳤는지 알려 주세요", "증상을 자세히 말씀해 주세요". */
        private val ABOUT_YOU = Regex(
            "[가-힣]지[를은는도]? ?(?:좀 |먼저 |다시 |꼭 )?(?:알려|말씀해|말해)|" +
                "어디|무엇|무슨|뭐|어떤|어떻게|언제|몇|얼마|누가|누구|상태|상황|증상|자세|정보",
        )

        /**
         * 알릴 곳이 이 앱이 아니다: "119에 정확한 위치를 알려 주세요", "구조대원에게 먹은 약을 말해 주세요", "큰 소리로 위치를 알려 주세요".
         * 이런 말은 답의 마지막 할 일이라 떼면 안 된다. "나빠지면 알려 주세요"도 물음이 아니다.
         *
         * 알릴 곳이 적혀 있어야 한다. 병원·가족·사람·전화라는 낱말이 있다는 것만으로는 아니다:
         * "병원이 가까운지 알려 주세요", "가족이 함께 있는지 알려 주세요", "전화가 되는지 알려 주세요"는 사용자에게 묻는 말이다.
         * 그래서 사람은 "에게·한테"로, 곳은 "관리사무소에"처럼 "에"가 붙은 꼴로, 수단은 "문자로·전화를 걸어"처럼 쓰는 꼴로만 읽는다.
         */
        private val NOT_TO_ME = Regex(
            // "께 "는 "선생님께 알려 주세요"의 께다. "함께 있는지"의 께가 아니다.
            "(?<!저)(?:에게|한테)|(?<!함)께 |119|112|122|신고|구조대|구급|해경|경찰|소방|구조 ?요청|" +
                "(?:병원|응급실|의사|의료진|약국|약사|보건소|관리사무소|관리소|관리실|경비실|방재실|상황실|안내소|역무실|파출소|지구대|주민센터|대피소|센터|데스크)" +
                "에(?:도|는|다|다가)? |" +
                // "주변에 상황을 알려 주세요"는 둘레 사람들에게 알리라는 말이고, "주변에 누가 있는지(를) 알려 주세요"는 묻는 말이다.
                "(?:주변|주위|이웃|바깥|밖)에 (?:[가-힣]+ ){0,2}[가-힣]+(?<!지)[을를] |" +
                "소리|외치|외쳐|호루라기|문자로|전화(?:해서|로|를|하여|하면서|할 ?때)|통화(?:가 ?연결|할 ?때|하면서|하며|로|에서|중)|" +
                "무전|비상벨|인터폰|(?:면|거든|때는?) ",
        )
        private val SENTENCE_BREAK = Regex("(?<=[.!?？。])\\s+")
        private val BULLET_ONLY = Regex("^(?:\\d+[.)]|[-*•])$")
        private val BOLD = Regex("\\*\\*")

        private val SENTENCE_END = Regex("[.!。\\s]+$")
        private val SPACES = Regex("\\s+")

        /** 번호나 글머리표로 시작하는 줄. 굵은 글씨로 시작하는 줄(**지금 …**)은 아니다. */
        private val LIST_ITEM = Regex("^\\s*(?:\\d+[.)]|[-*•])\\s+")

        /**
         * 앞에서 이미 한 문장만으로 된 줄을 지운다. Gemma 는 결론을 쓰고 한 줄 띄운 뒤 같은 결론을 다시 쓰거나
         * ("차에 머무르세요. 차는 바람을 막아 주기 때문입니다." 아래에 "차에 머무르세요."와 "차는 바람을…"), 마지막 번호에 쓴 말을 끝 줄에 또 썼다.
         * 낱말을 보고 고르는 것이 아니라 글자가 같은 문장만 본다. 번호 단계는 지우지 않고(번호가 비면 안 된다), 새 말이 섞인 줄은 그대로 둔다.
         */
        fun withoutRepeats(body: String): String {
            val seen = HashSet<String>()
            val out = ArrayList<String>()
            var dropped = false
            var changed = false
            for (line in body.lines()) {
                if (line.isBlank()) {
                    // 지운 줄의 앞뒤 빈 줄이 겹쳐 남지 않게 한다.
                    if (!(dropped && (out.isEmpty() || out.last().isBlank()))) out += line
                    continue
                }
                val item = LIST_ITEM.containsMatchIn(line)
                // 글자가 없는 줄(구분선 ---, 코드 울타리 ```)은 문장이 아니다. 닫는 울타리를 되풀이로 읽으면 안 된다.
                val said = BOLD.replace(LIST_ITEM.replace(line, ""), "").split(SENTENCE_BREAK)
                    .map { SPACES.replace(SENTENCE_END.replace(it, ""), " ").trim() }.filter { s -> s.any { it.isLetterOrDigit() } }
                if (said.isNotEmpty() && !item && said.all { it in seen }) {
                    dropped = true
                    changed = true
                    continue
                }
                seen += said
                out += line
                dropped = false
            }
            return if (changed) out.joinToString("\n").trimEnd() else body
        }

        /** 모델이 사용자에게 던진 물음이나 사정을 알려 달라는 부탁인가. 확실할 때만 그렇다고 본다: 할 일을 지우는 쪽이 더 나쁘다. */
        private fun asksTheUser(sentence: String): Boolean {
            if (ASK_END.containsMatchIn(sentence) || OFFER.containsMatchIn(sentence)) return true
            return TELL_ME.containsMatchIn(sentence) && ABOUT_YOU.containsMatchIn(sentence) && !NOT_TO_ME.containsMatchIn(sentence)
        }

        /**
         * 마지막 줄의 마지막 문장이 사용자에게 던진 물음이면 그 문장을 뗀다. 남는 것이 없으면(답 전체가 물음 하나) 그대로 둔다.
         * 번호 단계 안의 말("괜찮으세요?" 하고 묻습니다)과 남에게 알리라는 마지막 할 일("119에 위치를 알려 주세요")은 건드리지 않는다.
         */
        fun withoutTrailingAsk(body: String): String {
            val lines = body.lines()
            val at = lines.indexOfLast { it.isNotBlank() }
            if (at < 0) return body
            val line = lines[at].trim()
            val quote = QUOTE_TAIL.find(line)
            val rest = if (quote != null) {
                val head = line.substring(0, quote.range.first)
                val sameSentence = BULLET.replace(head.split(SENTENCE_BREAK).last(), "")
                if (sameSentence.any { it.isLetterOrDigit() } || !ASK_END.containsMatchIn(quote.groupValues[1])) return body
                head
            } else {
                val sentences = line.split(SENTENCE_BREAK)
                if (!asksTheUser(sentences.last())) return body
                sentences.dropLast(1).joinToString(" ")
            }
            // "4. 주변에 물이 있나요?"에서 물음을 떼면 번호만 남는다. 그 줄은 통째로 뺀다.
            // 굵은 글씨 안에서 뒤 문장만 뗐으면 닫는 표시가 함께 떨어져 나갔다. 다시 닫는다.
            val left = rest.trim().takeIf { it.isNotEmpty() && !BULLET_ONLY.matches(it) }
                ?.let { if (BOLD.findAll(it).count() % 2 == 1) "$it**" else it }
            val kept = (lines.take(at) + listOfNotNull(left)).joinToString("\n").trimEnd()
            return kept.ifBlank { body }
        }
    }
}

/**
 * 결정 엔진이 한 턴에 읽은 것과 정한 것(비공개 소스의 `decide` 묶음이 채운다). 실험실 기록과 문항 재기에 쓰고, 화면에 "어떻게 정했는지"를 보일 때도 쓴다.
 * 이름은 엔진의 열거형 이름 그대로다([intent]는 CHAT·SUPPORT·INFO·STATUS·ADVICE·SITUATION·EMERGENCY·CRISIS).
 */
class DecisionTrace(
    val intent: String,
    /** 곤란한 일의 갈래(BODY·HAZARD·STRANDED·SHORTAGE). 지금 겪는 일이 아니면 null. */
    val trouble: String? = null,
    /** 급한 정도 0(평소)~1(생명 위급). 재지 않은 턴은 null. */
    val urgency: Double? = null,
    /** 누구의 도움을 부를지(CALL·REACH·CARE·SELF·CALLED). 따지지 않은 턴은 null. */
    val escalation: String? = null,
    /** 고른 행동(PROTOCOL·GUIDE·STAY·MOVE·ESCAPE·ANSWER·ASK·REPLY …). */
    val action: String,
    /** 견준 후보와 점수, 높은 것부터. 점수는 기대 손실에 음수를 붙인 값이거나 효용이다. */
    val options: List<Scored> = emptyList(),
    /** 코드가 정한 답의 첫 문장. 모델에게 맡긴 턴은 null. */
    val lead: String? = null,
    /** 판단기에 물어 정했는지. 아니면 낱말 규칙과 기본값만으로 정한 것이다. */
    val judged: Boolean = false,
) {
    class Scored(val name: String, val score: Double, val feasible: Boolean = true)

    /** 한 줄 기록. */
    fun line(): String = listOfNotNull(
        "의도 $intent", trouble?.let { "갈래 $it" }, urgency?.let { "급함 ${"%.2f".format(it)}" }, escalation?.let { "도움 $it" }, "행동 $action",
        options.takeIf { it.isNotEmpty() }?.joinToString(" ", "후보 ") { "${it.name}${if (it.feasible) "" else "(불가)"} ${"%.0f".format(it.score)}" },
        if (judged) null else "판단기 없이",
    ).joinToString(" · ")
}
