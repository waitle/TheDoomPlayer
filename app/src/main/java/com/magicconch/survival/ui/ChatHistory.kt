package com.magicconch.survival.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.data.SafeFile
import com.magicconch.survival.kb.Triage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.DateFormat
import java.util.Date

/** 기록에 남기는 말 하나. 사진은 크기가 커서 남기지 않고 있었다는 것만 적는다. */
data class SavedMsg(
    val fromUser: Boolean,
    val text: String,
    val sources: List<Source> = emptyList(),
    val note: String? = null,
    val alert: Triage.Alert? = null,
    val diaryRefs: Int = 0,
    val hadImage: Boolean = false,
    val fromInventory: Boolean = false,
)

/** 기록에 남긴 대화 하나. [id] 는 처음 저장한 시각이다. */
data class SavedChat(val id: Long, val title: String, val updatedAt: Long, val msgs: List<SavedMsg>)

object ChatHistoryJson {
    fun encode(list: List<SavedChat>): String = JSONArray().apply {
        list.forEach { c ->
            put(JSONObject().apply {
                put("id", c.id)
                put("title", c.title)
                put("updatedAt", c.updatedAt)
                put("msgs", JSONArray().apply {
                    c.msgs.forEach { m ->
                        put(JSONObject().apply {
                            put("user", m.fromUser)
                            put("text", m.text)
                            if (m.sources.isNotEmpty()) put("sources", JSONArray().apply {
                                m.sources.forEach { s -> put(JSONObject().put("id", s.articleId).put("label", s.label)) }
                            })
                            m.note?.let { put("note", it) }
                            m.alert?.let { put("alertId", it.articleId); put("alertHeadline", it.headline) }
                            if (m.diaryRefs > 0) put("diaryRefs", m.diaryRefs)
                            if (m.hadImage) put("image", true)
                            if (m.fromInventory) put("inventory", true)
                        })
                    }
                })
            })
        }
    }.toString()

    fun decode(text: String): List<SavedChat> {
        val arr = JSONArray(text)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val msgs = o.getJSONArray("msgs")
            SavedChat(
                id = o.getLong("id"),
                title = o.optString("title"),
                updatedAt = o.optLong("updatedAt"),
                msgs = (0 until msgs.length()).map { j ->
                    val m = msgs.getJSONObject(j)
                    val src = m.optJSONArray("sources")
                    SavedMsg(
                        fromUser = m.getBoolean("user"),
                        text = m.optString("text"),
                        sources = if (src == null) emptyList() else (0 until src.length()).map { k ->
                            src.getJSONObject(k).let { Source(it.getString("id"), it.optString("label")) }
                        },
                        note = if (m.has("note")) m.getString("note") else null,
                        alert = if (m.has("alertId")) Triage.Alert(m.getString("alertId"), m.optString("alertHeadline")) else null,
                        diaryRefs = m.optInt("diaryRefs"),
                        hadImage = m.optBoolean("image"),
                        fromInventory = m.optBoolean("inventory"),
                    )
                },
            )
        }
    }
}

/** AI 대화 기록을 앱 내부 JSON 파일로 저장한다. 최근에 이어 말한 대화가 앞이다. */
class ChatHistoryStore(ctx: Context) {
    private val file = File(ctx.filesDir, FILE)
    private val _chats = MutableStateFlow(sorted(SafeFile.loadList(file) { ChatHistoryJson.decode(it) }))
    val chats: StateFlow<List<SavedChat>> = _chats

    fun get(id: Long): SavedChat? = _chats.value.firstOrNull { it.id == id }

    /** 같은 id 가 있으면 바꾸고, 없으면 새로 넣는다. 너무 오래된 대화는 [MAX_CHATS] 개를 넘으면 지운다. */
    @Synchronized
    fun save(chat: SavedChat) {
        _chats.value = sorted(_chats.value.filterNot { it.id == chat.id } + chat).take(MAX_CHATS)
        write()
    }

    @Synchronized
    fun remove(id: Long) {
        _chats.value = _chats.value.filterNot { it.id == id }
        write()
    }

    @Synchronized
    fun clear() {
        _chats.value = emptyList()
        write()
    }

    private fun write() = runCatching { SafeFile.writeAtomic(file, ChatHistoryJson.encode(_chats.value)) }

    private fun sorted(list: List<SavedChat>) = list.sortedByDescending { it.updatedAt }

    companion object {
        const val FILE = "chat_history.json"
        const val MAX_CHATS = 100
        const val TITLE_CHARS = 60
    }
}

/**
 * 저장된 AI 대화 목록. 누르면 그 대화를 불러와 이어 말하고, 하나씩 또는 모두 지울 수 있다.
 * 대화 화면 안에 겹쳐 그린다. 같은 [ChatViewModel] 을 써야 불러온 대화가 대화 화면에 그대로 이어진다.
 */
@Composable
internal fun ChatHistoryPane(vm: ChatViewModel, onClose: () -> Unit) {
    val chats by vm.history.collectAsStateWithLifecycle()
    val current = vm.currentChatId
    var deleting by remember { mutableStateOf<SavedChat?>(null) }
    var deletingAll by remember { mutableStateOf(false) }
    BackHandler(onBack = onClose)

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) }
            Text(stringResource(R.string.ch_history), fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (chats.isNotEmpty()) TextButton(onClick = { deletingAll = true }) { Text(stringResource(R.string.ch_history_delete_all)) }
        }
        if (chats.isEmpty()) {
            Text(
                stringResource(R.string.ch_history_empty), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
            return@Column
        }
        val format = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
        LazyColumn(
            Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(chats, key = { it.id }) { c ->
                val isCurrent = c.id == current
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .tile(if (isCurrent) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
                        .clickable { vm.resume(c.id); onClose() }
                        .padding(start = 14.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(c.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        c.msgs.lastOrNull { !it.fromUser && it.text.isNotBlank() }?.let { a ->
                            Text(
                                a.text.replace(Regex("[#*_>`]+"), "").replace(Regex("\\s+"), " ").trim(),
                                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val meta = listOfNotNull(
                            stringResource(R.string.ch_history_current).takeIf { isCurrent },
                            format.format(Date(c.updatedAt)),
                            stringResource(R.string.ch_history_count, c.msgs.size),
                        ).joinToString(" · ")
                        Text(meta, fontSize = 12.sp, color = if (isCurrent) Moss else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { deleting = c }) { Icon(Icons.Default.Delete, stringResource(R.string.common_delete)) }
                }
            }
        }
    }

    deleting?.let { c ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.ch_history_delete_q)) },
            text = { Text(c.title, maxLines = 3, overflow = TextOverflow.Ellipsis) },
            confirmButton = { TextButton(onClick = { vm.deleteChat(c.id); deleting = null }) { Text(stringResource(R.string.common_delete), color = Sos) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    if (deletingAll) {
        AlertDialog(
            onDismissRequest = { deletingAll = false },
            text = { Text(stringResource(R.string.ch_history_delete_all_q)) },
            confirmButton = { TextButton(onClick = { vm.deleteAllChats(); deletingAll = false }) { Text(stringResource(R.string.ch_history_delete_all), color = Sos) } },
            dismissButton = { TextButton(onClick = { deletingAll = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}
