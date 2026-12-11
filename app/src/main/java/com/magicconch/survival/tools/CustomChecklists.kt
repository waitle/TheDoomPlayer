package com.magicconch.survival.tools

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** 사용자가 직접 만든 항목. [id] 는 체크 상태 저장에 쓰여 글을 고쳐도 바뀌지 않는다. */
internal data class UserCheckItem(val id: String, val text: String)

/** 사용자가 직접 만든 체크리스트. */
internal data class UserCheckList(val id: String, val title: String, val items: List<UserCheckItem>)

/**
 * 사용자 정의 체크리스트의 저장 형식과 편집 규칙.
 * 키가 모두 `chk_` 로 시작해 백업에 함께 들어간다.
 */
internal object CustomChecklists {
    const val PREF = "chk_custom_lists"
    const val MAX_LISTS = 30
    const val MAX_ITEMS = 100
    const val MAX_TITLE = 40
    const val MAX_ITEM = 200

    /** 목록 [id] 의 체크 상태를 담는 설정 키. 기본 목록 키(`chk_<한글 이름>`)와 겹치지 않는다. */
    fun checkKey(id: String) = "chk_u_$id"

    fun newId(): String = UUID.randomUUID().toString().replace("-", "").take(12)

    private val SPACES = Regex("\\s+")

    /** 앞뒤 공백을 없애고 줄바꿈·연속 공백을 한 칸으로 줄인 뒤 [max] 자로 자른다. */
    fun clean(text: String, max: Int): String = text.trim().replace(SPACES, " ").take(max).trim()

    fun encode(lists: List<UserCheckList>): String = JSONArray().apply {
        lists.forEach { l ->
            put(JSONObject().put("id", l.id).put("t", l.title).put("i", JSONArray().apply {
                l.items.forEach { put(JSONObject().put("id", it.id).put("t", it.text)) }
            }))
        }
    }.toString()

    /** 깨졌거나 비어 있으면 빈 목록. 이름이 빈 목록·글이 빈 항목·겹친 id 는 버린다. */
    fun decode(s: String?): List<UserCheckList> {
        if (s.isNullOrBlank()) return emptyList()
        val arr = runCatching { JSONArray(s) }.getOrNull() ?: return emptyList()
        val seen = HashSet<String>()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id")
            val title = clean(o.optString("t"), MAX_TITLE)
            if (id.isBlank() || title.isEmpty() || !seen.add(id)) return@mapNotNull null
            val ia = o.optJSONArray("i") ?: JSONArray()
            val ids = HashSet<String>()
            val items = (0 until ia.length()).mapNotNull { j ->
                val io = ia.optJSONObject(j) ?: return@mapNotNull null
                val iid = io.optString("id")
                val text = clean(io.optString("t"), MAX_ITEM)
                if (iid.isBlank() || text.isEmpty() || !ids.add(iid)) null else UserCheckItem(iid, text)
            }.take(MAX_ITEMS)
            UserCheckList(id, title, items)
        }.take(MAX_LISTS)
    }

    fun addList(lists: List<UserCheckList>, title: String, id: String = newId()): List<UserCheckList> {
        val t = clean(title, MAX_TITLE)
        if (t.isEmpty() || lists.size >= MAX_LISTS) return lists
        return lists + UserCheckList(id, t, emptyList())
    }

    fun renameList(lists: List<UserCheckList>, id: String, title: String): List<UserCheckList> {
        val t = clean(title, MAX_TITLE)
        if (t.isEmpty()) return lists
        return lists.map { if (it.id == id) it.copy(title = t) else it }
    }

    fun deleteList(lists: List<UserCheckList>, id: String): List<UserCheckList> = lists.filterNot { it.id == id }

    fun addItem(lists: List<UserCheckList>, listId: String, text: String, id: String = newId()): List<UserCheckList> {
        val t = clean(text, MAX_ITEM)
        if (t.isEmpty()) return lists
        return lists.map { if (it.id == listId && it.items.size < MAX_ITEMS) it.copy(items = it.items + UserCheckItem(id, t)) else it }
    }

    fun editItem(lists: List<UserCheckList>, listId: String, itemId: String, text: String): List<UserCheckList> {
        val t = clean(text, MAX_ITEM)
        if (t.isEmpty()) return lists
        return lists.map { l ->
            if (l.id != listId) l else l.copy(items = l.items.map { if (it.id == itemId) it.copy(text = t) else it })
        }
    }

    fun deleteItem(lists: List<UserCheckList>, listId: String, itemId: String): List<UserCheckList> =
        lists.map { if (it.id == listId) it.copy(items = it.items.filterNot { i -> i.id == itemId }) else it }
}
