package com.magicconch.survival.bench

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.agent.AgentInput
import com.magicconch.survival.agent.AgentOutput
import com.magicconch.survival.agent.AgentTurn
import com.magicconch.survival.agent.AppSnapshot
import com.magicconch.survival.agent.DecisionTrace
import com.magicconch.survival.agent.Medical
import com.magicconch.survival.agent.NearbyDevice
import com.magicconch.survival.agent.NearbyPlace
import com.magicconch.survival.agent.SupplyItem
import com.magicconch.survival.agent.Topics
import com.magicconch.survival.decide.DecisionTurn
import com.magicconch.survival.kb.ChatRetriever
import com.magicconch.survival.kb.Triage
import com.magicconch.survival.llm.Decisions
import com.magicconch.survival.llm.HistoryWindow
import com.magicconch.survival.llm.LlmEngine
import com.magicconch.survival.llm.ModelCatalog
import com.magicconch.survival.llm.ModelSpec
import com.magicconch.survival.llm.PromptPlanner
import com.magicconch.survival.llm.Turn
import com.magicconch.survival.llm.TurnJudge
import com.magicconch.survival.power.PowerPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 디버그 빌드에만 들어가는 기기 측정 도구. 앱이 쓰는 것과 같은 [LlmEngine]으로 모델을 올리고, 판단과 턴을 재어 파일로 남긴다.
 * PC 실험실(:llmlab)의 문항·시나리오 파일을 그대로 읽는다. 화면을 거치지 않으므로 자료 팩과 일지는 쓰지 않는다(내장 가이드만 찾는다).
 *
 * 부르는 법(앱을 먼저 화면에 띄워 둔다. 뒤에 있으면 시스템이 느리게 돌리거나 멈춘다):
 * ```
 * adb shell am broadcast -n cc.notepads.magicconch/com.magicconch.survival.bench.BenchReceiver \
 *     --es out run1 --es model gemma-4-e4b-gguf --es judge 0 --es decider on --es task judge --es file evalset.json
 * ```
 *  - model: 대화 모델의 id([ModelCatalog]). 주면 그 모델로 다시 올린다. judge: 판단을 누가 읽는지(0 자동, 1 결정 모델, 2 둘 다).
 *    decider: on 이면 넣어 둔 결정 모델 파일을 쓰고, off 면 없는 것으로 본다. engine: on/off 결정 엔진.
 *  - task: judge(판단 문항), intent(결정 엔진이 읽은 의도), turns(답까지 만드는 턴). file 은 `files/bench/` 아래의 파일 이름.
 *    only: 사례 id 를 쉼표로. maxout: 답의 최대 토큰 수.
 *  - 결과는 `files/bench/<out>.json`, 진행은 `<out>.log`, 끝나면 `<out>.done` 이 생긴다.
 *
 * 모델 파일은 `files/models/` 에 adb 로 넣어 둔다. 크기가 카탈로그와 맞으면 받은 것으로 친다.
 */
class BenchReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        DeviceBench.start(context.applicationContext as SurvivalApp, intent.extras ?: Bundle())
    }
}

object DeviceBench {
    private const val TAG = "DeviceBench"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val busy = AtomicBoolean(false)

    fun start(app: SurvivalApp, args: Bundle) {
        if (!busy.compareAndSet(false, true)) {
            Log.w(TAG, "busy: the previous run has not finished")
            return
        }
        scope.launch {
            val dir = File(app.getExternalFilesDir(null), "bench").apply { mkdirs() }
            val out = args.getString("out") ?: "run"
            val log = File(dir, "$out.log").apply { delete() }
            File(dir, "$out.done").delete()
            File(dir, "$out.json").delete()
            val say = { line: String ->
                Log.i(TAG, line)
                log.appendText(line + "\n")
            }
            try {
                val result = JSONObject()
                args.getString("model")?.let { load(app, it, args, result, say) }
                result.put("state", app.llm.state.value.toString())
                result.put("contextTokens", app.llm.contextTokens)
                result.put("hasDecider", app.llm.hasDecider)
                result.put("judgeCalls", app.llm.judgeCalls)
                result.put("judgeSource", app.prefs.judgeSource)
                result.put("decisionEngine", app.prefs.decisionEngine)
                val file = args.getString("file")?.let { File(dir, it) }
                when (args.getString("task")) {
                    "judge" -> judge(app, file!!, result, say)
                    "intent" -> intent(app, file!!, args, result, say)
                    "turns" -> turns(app, file!!, args, result, say)
                }
                result.put("memoryAfter", memory(app))
                File(dir, "$out.json").writeText(result.toString(1))
            } catch (t: Throwable) {
                say("ERROR $t")
                Log.e(TAG, "failed", t)
            } finally {
                File(dir, "$out.done").writeText("done")
                busy.set(false)
            }
        }
    }

    // ---------- 모델 올리기 ----------

    /** adb 로 넣어 둔 파일을 받은 것으로 친다. [use] 가 거짓이면 없는 것으로 본다. */
    private fun adopt(app: SurvivalApp, spec: ModelSpec, use: Boolean = true) {
        val file = app.models.fileOf(spec)
        val key = if (spec.legacyKeys) "model_ok_len" else "model_ok_${spec.id}"
        val fits = use && file.exists() && kotlin.math.abs(file.length() - spec.bytes) <= spec.bytes / 50
        app.prefs.putLong(key, if (fits) file.length() else -1L)
        app.models.refresh(spec)
    }

    private suspend fun load(app: SurvivalApp, id: String, args: Bundle, result: JSONObject, say: (String) -> Unit) {
        val spec = ModelCatalog.byId(id) ?: error("unknown model $id")
        // 화면이 먼저 올리기 시작했으면 끝날 때까지 기다린다. 올리는 도중에 내리면 앞의 모델이 남는다.
        app.llm.state.first { it !is LlmEngine.State.Loading }
        adopt(app, spec)
        adopt(app, ModelCatalog.decision, use = args.getString("decider") != "off")
        args.getString("judge")?.let { app.prefs.judgeSource = it.toInt() }
        args.getString("engine")?.let { app.prefs.decisionEngine = it == "on" }
        app.models.select(spec)
        app.llm.unload()
        withTimeoutOrNull(60_000) { while (app.llm.isGenerating) delay(100) }
        delay(1500) // 내린 메모리가 돌아올 틈
        val before = memory(app)
        say("load ${spec.id} judge=${app.prefs.judgeSource} decider=${app.models.decisionFile() != null} engine=${app.prefs.decisionEngine} avail=${before.getLong("availMb")}MB")
        val t0 = SystemClock.elapsedRealtime()
        app.llm.loadModel(app.models)
        val ms = SystemClock.elapsedRealtime() - t0
        val after = memory(app)
        say("loaded in $ms ms: ${app.llm.state.value} ctx=${app.llm.contextTokens} decider=${app.llm.hasDecider} judgeCalls=${app.llm.judgeCalls} avail=${after.getLong("availMb")}MB pss=${after.getLong("pssMb")}MB")
        result.put("model", spec.id)
        result.put("loadMs", ms)
        result.put("memoryBeforeLoad", before)
        result.put("memoryAfterLoad", after)
        result.put("decisionBroken", JSONObject().apply {
            for (b in listOf("llama", "llama-gpu", "llama-npu")) put(b, app.prefs.decisionBroken(b))
        })
    }

    private fun memory(app: SurvivalApp): JSONObject {
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val status = runCatching { File("/proc/self/status").readLines() }.getOrDefault(emptyList())
        fun kb(name: String) = status.firstOrNull { it.startsWith("$name:") }?.filter { it.isDigit() }?.toLongOrNull() ?: -1L
        return JSONObject()
            .put("availMb", mi.availMem / 1_048_576)
            .put("totalMb", mi.totalMem / 1_048_576)
            .put("thresholdMb", mi.threshold / 1_048_576)
            .put("lowMemory", mi.lowMemory)
            .put("pssMb", Debug.getPss() / 1024)
            .put("rssMb", kb("VmRSS") / 1024)
            .put("rssAnonMb", kb("RssAnon") / 1024)
            .put("rssFileMb", kb("RssFile") / 1024)
            .put("swapMb", kb("VmSwap") / 1024)
    }

    // ---------- 판단 문항 ----------

    private fun ask(item: JSONObject): Pair<Decisions.Ask, Int> {
        val state = item.getString("state")
        val q = item.getString("q")
        fun strings(key: String) = item.getJSONArray(key).let { a -> (0 until a.length()).map(a::getString) }
        return when (item.getString("type")) {
            "noul" -> Decisions.yesNo(state, q) to (if (item.getBoolean("gold")) 0 else 1)
            "score" -> Decisions.scale(state, q, strings("levels")) to item.getInt("gold")
            else -> Decisions.choice(state, q, strings("options")) to item.getInt("gold")
        }
    }

    /** 문항마다 앱이 판단하는 길([LlmEngine.withJudge]) 그대로 묻는다. 걸린 시간에는 충돌 표시를 적는 시간도 들어 있다. */
    private suspend fun judge(app: SurvivalApp, file: File, result: JSONObject, say: (String) -> Unit) {
        val items = JSONArray(file.readText(Charsets.UTF_8))
        val rows = JSONArray()
        val right = HashMap<String, Int>()
        val total = HashMap<String, Int>()
        var wall = 0L
        var inner = 0L
        var failed = 0
        for (i in 0 until items.length()) {
            val item = items.getJSONObject(i)
            val type = item.getString("type")
            if (type !in setOf("choice", "noul", "score")) continue
            val (ask, gold) = ask(item)
            val t0 = SystemClock.elapsedRealtime()
            val (d, ms) = app.llm.withJudge { j -> j.decide(ask) to j.trace.sumOf { it.millis } }
            val took = SystemClock.elapsedRealtime() - t0
            wall += took
            inner += ms
            total.merge(type, 1, Int::plus)
            val row = JSONObject().put("id", item.getString("id")).put("type", type).put("gold", gold).put("ms", took).put("judgeMs", ms)
            if (d == null) {
                failed++
                row.put("failed", true)
            } else {
                if (d.choice == gold) right.merge(type, 1, Int::plus)
                row.put("choice", d.choice).put("p", JSONArray(d.probabilities))
            }
            rows.put(row)
            if ((i + 1) % 10 == 0) say("judge ${i + 1}/${items.length()} right=${right.values.sum()} failed=$failed avg=${wall / (i + 1)}ms")
        }
        val n = total.values.sum()
        say("judge done: ${right.values.sum()}/$n (${total.keys.sorted().joinToString { "$it ${right[it] ?: 0}/${total[it]}" }}) failed=$failed wall=${if (n > 0) wall / n else 0}ms judge=${if (n > 0) inner / n else 0}ms")
        result.put("judge", JSONObject().put("right", right.values.sum()).put("total", n).put("failed", failed)
            .put("wallMsPerItem", if (n > 0) wall / n else 0).put("judgeMsPerItem", if (n > 0) inner / n else 0).put("items", rows))
    }

    // ---------- 시나리오 ----------

    private class Case(val id: String, val note: String, val snapshot: AppSnapshot, val diary: String, val turns: List<String>, val expect: JSONObject?)

    private fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }
    private fun JSONObject.intOrNull(k: String): Int? = if (has(k) && !isNull(k)) getInt(k) else null
    private fun JSONObject.doubleOrNull(k: String): Double? = if (has(k) && !isNull(k)) getDouble(k) else null
    private fun JSONObject.stringOrNull(k: String): String? = if (has(k) && !isNull(k)) getString(k) else null
    private fun <T> JSONObject.list(k: String, f: (JSONObject) -> T): List<T> =
        optJSONArray(k)?.let { a -> (0 until a.length()).map { f(a.getJSONObject(it)) } } ?: emptyList()

    /** PC 실험실의 Scenarios.load 와 같은 꼴을 읽는다. */
    private fun cases(file: File, only: Set<String>?): List<Case> {
        val root = JSONObject(file.readText(Charsets.UTF_8))
        val base = root.optJSONObject("base") ?: JSONObject()
        val cases = root.getJSONArray("cases")
        return (0 until cases.length()).map { i ->
            val c = cases.getJSONObject(i)
            val merged = JSONObject(base.toString())
            c.optJSONObject("snapshot")?.let { s -> s.keys().forEach { k -> merged.put(k, s.get(k)) } }
            Case(c.getString("id"), c.optString("note"), snapshot(merged), c.optString("diary"), c.getJSONArray("turns").strings(), c.optJSONObject("expect"))
        }.filter { only == null || it.id in only }
    }

    private fun snapshot(o: JSONObject) = AppSnapshot(
        time = o.optString("time", "11월 11일 14:00"),
        batteryPercent = o.intOrNull("batteryPercent"),
        charging = o.optBoolean("charging", false),
        batteryMinutes = o.intOrNull("batteryMinutes"),
        coord = o.stringOrNull("coord"),
        altitudeM = o.intOrNull("altitudeM"),
        fixAgeMinutes = o.intOrNull("fixAgeMinutes"),
        minutesToSunset = o.intOrNull("minutesToSunset"),
        minutesToSunrise = o.intOrNull("minutesToSunrise"),
        dark = o.optBoolean("dark", false),
        pressureDelta3h = o.doubleOrNull("pressureDelta3h"),
        temperatureC = o.doubleOrNull("temperatureC"),
        disasterId = o.stringOrNull("disasterId"),
        supplies = o.list("supplies") {
            SupplyItem(
                it.getString("name"), it.getString("category"), it.getDouble("qty"), it.optString("unit", "개"),
                it.doubleOrNull("days"), it.optBoolean("low", false), it.intOrNull("daysToExpiry"), it.optString("location"),
            )
        },
        medical = o.optJSONObject("medical")?.let {
            Medical(it.optString("blood"), it.optString("allergies"), it.optString("conditions"), it.optJSONArray("meds")?.strings() ?: emptyList(), it.optString("notes"))
        },
        places = o.list("places") { NearbyPlace(it.getString("kind"), it.getString("name"), it.getInt("distanceM"), it.optString("direction")) },
        devices = o.list("devices") { NearbyDevice(it.optBoolean("sos", false), it.intOrNull("distanceM"), it.optInt("minutesAgo", 0)) },
        backtrack = o.stringOrNull("backtrack"),
    )

    /** 한 대화가 턴 사이에 이어 가는 것. 대화 화면([com.magicconch.survival.ui.ChatViewModel])이 들고 있는 것과 같다. */
    private class Talk(app: SurvivalApp) {
        val retriever = ChatRetriever(app.kb)
        val history = ArrayList<Turn>()
        val window = HistoryWindow()
        val said = ArrayList<String>()
        val plights = HashSet<String>()
        var lastAnswer: String? = null
    }

    private class Built(val turn: AgentOutput, val input: AgentInput, val judge: TurnJudge, val calls: Int, val judgeMs: Long, val wallMs: Long)

    /** 한 턴을 앱과 같은 길로 조립한다: 낱말 검색 → 판단기([LlmEngine.withJudge]) → 엔진. */
    private suspend fun build(app: SurvivalApp, case: Case, talk: Talk, question: String, maxOut: Int, engine: Boolean): Built {
        val alert = Triage.detect(question)
        val hits = talk.retriever.retrieve(question, alert, 3, AgentTurn.link(question, talk.said, listOfNotNull(talk.lastAnswer)))
        val ongoing = if (alert == null) talk.retriever.ongoing else null
        val ctx = app.llm.contextTokens
        val spec = app.models.spec
        val input = AgentInput(
            question = question,
            contextTokens = ctx,
            maxOutputTokens = maxOut,
            thinking = PowerPolicy.thinking(app.prefs.thinking, false),
            emergency = alert != null || ongoing != null,
            ongoing = ongoing != null,
            card = (alert ?: ongoing)?.articleId,
            standing = talk.retriever.standing?.articleId,
            hits = hits,
            snapshot = case.snapshot,
            topics = Topics.detect(question),
            diary = { chars -> case.diary.take(chars) },
            history = (ctx / 1024).coerceIn(4, 32).let { turns ->
                if (app.llm.reusesHistory) talk.window.select(talk.history, turns, HistoryWindow.capTokens(ctx, app.llm.tokenFactor)) else talk.history.takeLast(turns)
            },
            tokenFactor = app.llm.tokenFactor,
            compact = spec.tier == ModelSpec.Tier.LOW,
            said = talk.said.toList(),
            lastAnswer = talk.lastAnswer,
            candidates = if (app.llm.judgeCalls > 0) talk.retriever.candidates() else emptyList(),
            anchor = talk.retriever.anchored,
            inUse = talk.retriever.inUse,
            plights = talk.plights.toSet(),
            sections = talk.retriever::sections,
            memo = app.prefs.judgmentMemo && TurnJudge.qualified(spec.family),
        )
        val make: (AgentInput) -> AgentOutput = if (engine) DecisionTurn::build else AgentTurn::build
        val t0 = SystemClock.elapsedRealtime()
        val (turn, judge) = app.llm.withJudge { j -> make(input.copy(judge = j)) to j }
        val wall = SystemClock.elapsedRealtime() - t0
        talk.retriever.used(turn.plan.hits.map { it.chunk.article.id }, turn.dismissed)
        if (turn.plight) talk.plights += question
        talk.said += question
        return Built(turn, input, judge, judge.calls, judge.trace.sumOf { it.millis }, wall)
    }

    // ---------- 결정 엔진이 읽은 의도 ----------

    private val KEYS = listOf("intent", "trouble", "urgency", "escalation", "action", "lead")
    private val PROTOCOL_SKIPS = setOf("trouble", "urgency", "escalation")

    /** PC 실험실의 IntentLab 과 같은 채점. */
    private fun matches(key: String, expect: JSONObject, trace: DecisionTrace?): Boolean = when (key) {
        in PROTOCOL_SKIPS.takeIf { trace?.intent == "EMERGENCY" }.orEmpty() -> true
        "intent" -> (trace?.intent ?: "RULES") in expect.getString(key).split('|')
        "trouble" -> trace?.trouble in expect.getString(key).split('|')
        "escalation" -> trace?.escalation in expect.getString(key).split('|')
        "urgency" -> expect.getJSONArray(key).let { r -> (trace?.urgency ?: 0.0).let { it >= r.getDouble(0) && it <= r.getDouble(1) } }
        "action" -> trace?.action?.split('+').orEmpty().let { got -> expect.getString(key).split('|').any { want -> got.containsAll(want.split('+')) } }
        "lead" -> expect.getString(key).let { want -> if (want == "-") trace?.lead == null else trace?.lead?.contains(want) == true }
        else -> true
    }

    private suspend fun intent(app: SurvivalApp, file: File, args: Bundle, result: JSONObject, say: (String) -> Unit) {
        val cases = cases(file, args.getString("only")?.split(',')?.toSet()).filter { it.expect != null }
        val maxOut = args.getString("maxout")?.toInt() ?: PowerPolicy.maxOutputTokens(app.prefs.maxOutputTokens, false)
        val right = HashMap<String, Int>()
        val asked = HashMap<String, Int>()
        val rows = JSONArray()
        var allRight = 0
        var calls = 0
        var millis = 0L
        var wall = 0L
        for ((n, case) in cases.withIndex()) {
            val talk = Talk(app)
            var last: Built? = null
            for (question in case.turns) {
                val b = build(app, case, talk, question, maxOut, engine = true)
                calls += b.calls
                millis += b.judgeMs
                wall += b.wallMs
                last = b
            }
            val trace = last?.turn?.decision
            val expect = case.expect!!
            val wrong = KEYS.filter { expect.has(it) }.filterNot { key ->
                asked.merge(key, 1, Int::plus)
                matches(key, expect, trace).also { if (it) right.merge(key, 1, Int::plus) }
            }
            if (wrong.isEmpty()) allRight++
            rows.put(JSONObject().put("id", case.id).put("ok", wrong.isEmpty()).put("wrong", JSONArray(wrong)).put("trace", trace?.line() ?: "RULES"))
            if ((n + 1) % 10 == 0) say("intent ${n + 1}/${cases.size} allRight=$allRight calls=$calls avg=${if (calls == 0) 0 else millis / calls}ms")
        }
        say("intent done: ${cases.size} cases, all right $allRight · " + KEYS.filter { it in asked }.joinToString(" · ") { "$it ${right[it] ?: 0}/${asked[it]}" } +
            " · judge calls $calls avg ${if (calls == 0) 0 else millis / calls} ms · turn build ${if (cases.isEmpty()) 0 else wall / cases.size} ms/case")
        result.put("intent", JSONObject().put("cases", cases.size).put("allRight", allRight).put("calls", calls)
            .put("judgeMsPerCall", if (calls == 0) 0 else millis / calls).put("buildMsPerCase", if (cases.isEmpty()) 0 else wall / cases.size)
            .put("keys", JSONObject().apply { for (k in KEYS) if (k in asked) put(k, "${right[k] ?: 0}/${asked[k]}") }).put("rows", rows))
    }

    // ---------- 답까지 만드는 턴 ----------

    private suspend fun turns(app: SurvivalApp, file: File, args: Bundle, result: JSONObject, say: (String) -> Unit) {
        val cases = cases(file, args.getString("only")?.split(',')?.toSet())
        val maxOut = args.getString("maxout")?.toInt() ?: PowerPolicy.maxOutputTokens(app.prefs.maxOutputTokens, false)
        val engine = app.prefs.decisionEngine
        val thinking = PowerPolicy.thinking(app.prefs.thinking, false)
        val rows = JSONArray()
        for (case in cases) {
            val talk = Talk(app)
            for ((i, question) in case.turns.withIndex()) {
                // 엔진이 속도를 적는 줄(LlmEngine: llama input=…)과 짝을 맞추려고 턴마다 표시를 남긴다.
                say("turn ${case.id}#$i start")
                val b = build(app, case, talk, question, maxOut, engine)
                var turn = b.turn
                var first = -1L
                var last = ""
                var error: String? = null
                val g0 = SystemClock.elapsedRealtime()
                suspend fun answer(t: AgentOutput) {
                    app.llm.generate(t.system, t.plan.history, t.user, null, t.temperature, if (!thinking) t.plan.estimatedInputTokens else 0, t.stable).collect { acc ->
                        if (first < 0 && t.shown(acc).isNotBlank()) first = SystemClock.elapsedRealtime() - g0
                        last = acc
                    }
                }
                try {
                    try {
                        answer(turn)
                    } catch (t: Throwable) {
                        if (!PromptPlanner.isOverflow(t)) throw t
                        turn = (if (engine) DecisionTurn.build(b.input.copy(judge = b.judge, freeScale = PromptPlanner.RETRY_SCALE)) else AgentTurn.build(b.input.copy(judge = b.judge, freeScale = PromptPlanner.RETRY_SCALE)))
                        answer(turn)
                    }
                } catch (t: Throwable) {
                    error = t.toString()
                }
                val genMs = SystemClock.elapsedRealtime() - g0
                val text = turn.finish(last)
                talk.history += Turn(question, PromptPlanner.shortenAnswer(text, 500))
                talk.lastAnswer = text
                say("turn ${case.id}#$i done build=${b.wallMs}ms judge=${b.calls}x${b.judgeMs}ms first=${first}ms gen=${genMs}ms chars=${text.length}${error?.let { " ERROR $it" } ?: ""}")
                rows.put(
                    JSONObject().put("case", case.id).put("turn", i).put("note", case.note).put("question", question)
                        .put("kind", if (turn.everyday) "everyday" else "survival")
                        .put("docs", JSONArray(turn.plan.hits.map { it.chunk.article.id }))
                        .put("notes", JSONArray(turn.notes))
                        .put("decision", turn.decision?.line() ?: "")
                        .put("judgeCalls", b.calls).put("judgeMs", b.judgeMs).put("buildMs", b.wallMs)
                        .put("firstMs", first).put("genMs", genMs).put("estimatedInput", turn.plan.estimatedInputTokens)
                        .put("answer", text).put("error", error ?: ""),
                )
            }
        }
        result.put("turns", rows)
    }
}
