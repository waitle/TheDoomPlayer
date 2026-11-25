package com.magicconch.survival.tools

import org.json.JSONObject
import kotlin.random.Random

/** 훈련 문제 하나. [answer] 는 [options] 안 정답의 번호, [article] 은 근거가 되는 내장 가이드 문서 id. */
data class TrainingQuestion(
    val id: String,
    val question: String,
    val options: List<String>,
    val answer: Int,
    val explain: String,
    val article: String?,
)

data class TrainingModule(val id: String, val title: String, val questions: List<TrainingQuestion>)

/** assets/training/<언어>.json 을 읽은 문제 묶음. 없는 언어는 영어를 쓴다. */
object TrainingBank {
    const val ALL = "all"

    fun parse(json: String): List<TrainingModule> {
        val root = JSONObject(json)
        val mods = root.getJSONArray("modules")
        return (0 until mods.length()).map { i ->
            val m = mods.getJSONObject(i)
            val qs = m.getJSONArray("questions")
            TrainingModule(
                m.getString("id"), m.getString("title"),
                (0 until qs.length()).map { j ->
                    val q = qs.getJSONObject(j)
                    val opts = q.getJSONArray("options")
                    TrainingQuestion(
                        q.getString("id"), q.getString("q"),
                        (0 until opts.length()).map { opts.getString(it) },
                        q.getInt("answer"), q.getString("explain"),
                        q.optString("article").takeIf { it.isNotBlank() },
                    )
                },
            )
        }
    }

    fun assetPath(lang: String) = "training/$lang.json"
}

/**
 * 한 번 푸는 동안의 상태. 문제 순서와 보기 순서를 섞어, 정답 자리를 외워서 맞히지 않게 한다.
 * 안드로이드에 의존하지 않는다.
 */
class TrainingSession(questions: List<TrainingQuestion>, count: Int, seed: Long) {
    class Item(val q: TrainingQuestion, val order: List<Int>) {
        /** 섞인 보기 순서에서 정답의 자리. */
        val correctSlot: Int get() = order.indexOf(q.answer)
        fun option(slot: Int) = q.options[order[slot]]
    }

    val items: List<Item>
    private val picked = mutableMapOf<Int, Int>()
    var index = 0
        private set

    init {
        val rnd = Random(seed)
        items = questions.shuffled(rnd).take(count.coerceAtLeast(1)).map { q -> Item(q, q.options.indices.shuffled(rnd)) }
    }

    val current: Item? get() = items.getOrNull(index)
    val finished: Boolean get() = index >= items.size
    fun chosen(): Int? = picked[index]

    /** 지금 문제에 [slot] 을 고른다. 한 번 고르면 바꿀 수 없다. 맞았으면 true. */
    fun choose(slot: Int): Boolean? {
        val item = current ?: return null
        if (index in picked || slot !in item.q.options.indices) return null
        picked[index] = slot
        return slot == item.correctSlot
    }

    fun next() { if (index in picked) index++ }

    val score: Int get() = picked.count { (i, s) -> items[i].correctSlot == s }

    /** 틀린 문제들. 끝난 뒤 다시 보기에 쓴다. */
    fun wrong(): List<TrainingQuestion> = picked.filter { (i, s) -> items[i].correctSlot != s }.keys.sorted().map { items[it].q }
}
