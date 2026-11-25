package com.magicconch.survival.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import com.magicconch.survival.ui.AlertDialog
import com.magicconch.survival.ui.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.magicconch.survival.ui.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.mesh.MeshEngine
import com.magicconch.survival.mesh.Room
import com.magicconch.survival.mesh.RoomKind
import com.magicconch.survival.mesh.RoomSummary
import com.magicconch.survival.mesh.fingerprintOf
import com.magicconch.survival.mesh.unhex
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 친구 목록 이름·별명·메모·지문으로 찾는다. 즐겨찾기가 먼저, 그다음 이름순. */
internal fun filterFriends(rooms: List<RoomSummary>, query: String): List<RoomSummary> {
    val q = query.trim().lowercase()
    return rooms.filter { it.room.kind == RoomKind.DM }
        .filter { s ->
            if (q.isEmpty()) return@filter true
            val r = s.room
            val fp = r.peerPub?.let { fingerprintOf(it.unhex()) }.orEmpty()
            listOf(r.displayName, r.name, r.memo, fp).any { it.lowercase().contains(q) }
        }
        .sortedWith(compareByDescending<RoomSummary> { it.room.favorite }.thenBy { it.room.displayName.lowercase() })
}

// ---------- 친구 관리 ----------

@Composable
fun MeshFriendsScreen(onOpenRoom: (String) -> Unit, onOpenPair: () -> Unit, onBack: () -> Unit) {
    val app = LocalApp.current
    val rooms by app.mesh.rooms.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<String?>(null) }
    MeshUiActive()

    val all = rooms.count { it.room.kind == RoomKind.DM }
    val friends = remember(rooms, query) { filterFriends(rooms, query) }

    Column(Modifier.fillMaxSize()) {
        MeshTopBar(stringResource(R.string.ms_friends_title), onBack) {
            TextButton(onClick = onOpenPair) { Text(stringResource(R.string.ms_add_friend)) }
        }
        LazyColumn(
            Modifier.weight(1f).padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (all > 0) {
                item {
                    OutlinedTextField(
                        query, { query = it }, singleLine = true,
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        placeholder = { Text(stringResource(R.string.ms_friends_search_hint)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item { SectionTitle(stringResource(R.string.ms_friends_count, all)) }
            }
            items(friends, key = { it.room.id }) { summary ->
                FriendRow(
                    summary,
                    onClick = { selected = summary.room.id },
                    onToggleFavorite = {
                        val r = summary.room
                        app.mesh.updateFriend(r.id, r.alias, r.memo, !r.favorite)
                    },
                )
            }
            item {
                when {
                    all == 0 -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.ms_friends_empty), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = onOpenPair, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ms_add_friend)) }
                    }
                    friends.isEmpty() -> Text(stringResource(R.string.ms_search_none), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> {}
                }
            }
        }
    }

    val room = selected?.let { id -> rooms.firstOrNull { it.room.id == id }?.room }
    if (room != null) {
        FriendDetailDialog(
            room,
            onChat = { selected = null; onOpenRoom(room.id) },
            onDismiss = { selected = null },
        )
    }
}

@Composable
private fun FriendRow(summary: RoomSummary, onClick: () -> Unit, onToggleFavorite: () -> Unit) {
    val room = summary.room
    val fp = remember(room.peerPub) { room.peerPub?.let { fingerprintOf(it.unhex()).take(9) }.orEmpty() }
    Row(
        Modifier.fillMaxWidth().tile(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick).padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(room.displayName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (room.displayName != room.name) {
                    Text(" (${room.name})", fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val sub = room.memo.lineSequence().firstOrNull()?.takeIf { it.isNotBlank() } ?: fp
            Text(sub, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = if (sub == fp) FontFamily.Monospace else null)
        }
        IconButton(onClick = onToggleFavorite) {
            Icon(
                if (room.favorite) Icons.Default.Star else Icons.Default.StarBorder,
                stringResource(if (room.favorite) R.string.ms_friend_unfavorite else R.string.ms_friend_favorite),
                tint = if (room.favorite) Amber else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun FriendDetailDialog(room: Room, onChat: () -> Unit, onDismiss: () -> Unit) {
    val app = LocalApp.current
    val messages by app.mesh.messages.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    if (editing) {
        FriendEditDialog(room, onDismiss = { editing = false })
        return
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.ms_friend_delete_title, room.displayName)) },
            text = { Text(stringResource(R.string.ms_delete_dm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    app.mesh.deleteRoom(room.id)
                    onDismiss()
                }) { Text(stringResource(R.string.common_delete), color = Sos) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
        return
    }
    val list = messages[room.id].orEmpty()
    val lastHeard = list.lastOrNull { !it.mine }?.timestamp
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(room.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (room.displayName != room.name) Text(stringResource(R.string.ms_friend_their_name, room.name), fontSize = 13.sp)
                room.peerPub?.let { Text(stringResource(R.string.ms_peer_id, fingerprintOf(it.unhex())), fontFamily = FontFamily.Monospace, fontSize = 13.sp) }
                if (room.addedAt > 0) Text(stringResource(R.string.ms_friend_added, formatDay(room.addedAt)), fontSize = 13.sp)
                Text(
                    if (lastHeard != null) stringResource(R.string.ms_friend_last_heard, formatDay(lastHeard)) else stringResource(R.string.ms_friend_never_heard),
                    fontSize = 13.sp,
                )
                Text(stringResource(R.string.ms_friend_message_count, list.size), fontSize = 13.sp)
                if (room.memo.isNotBlank()) {
                    Text(stringResource(R.string.ms_friend_memo), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text(room.memo, fontSize = 14.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                    OutlinedButton(onClick = { editing = true }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.ms_friend_edit)) }
                    Button(onClick = onChat, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.ms_start_chat)) }
                }
                TextButton(onClick = { confirmDelete = true }) { Text(stringResource(R.string.ms_friend_delete), color = Sos) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ms_close)) } },
    )
}

/** 별명·메모·즐겨찾기를 고친다. 상대에게는 보내지 않는다. */
@Composable
internal fun FriendEditDialog(room: Room, onDismiss: () -> Unit) {
    val app = LocalApp.current
    var alias by remember(room.id) { mutableStateOf(room.alias.orEmpty()) }
    var memo by remember(room.id) { mutableStateOf(room.memo) }
    var favorite by remember(room.id) { mutableStateOf(room.favorite) }
    val memoTooLong = memo.toByteArray(Charsets.UTF_8).size > MeshEngine.MAX_MEMO_BYTES
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ms_friend_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.ms_friend_their_name, room.name), fontSize = 13.sp)
                OutlinedTextField(
                    alias, { if (it.length <= 20) alias = it }, singleLine = true,
                    label = { Text(stringResource(R.string.ms_friend_alias)) },
                    placeholder = { Text(room.name) },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    memo, { memo = it }, minLines = 2, maxLines = 5,
                    label = { Text(stringResource(R.string.ms_friend_memo)) },
                    placeholder = { Text(stringResource(R.string.ms_friend_memo_hint)) },
                    isError = memoTooLong,
                    supportingText = if (memoTooLong) {
                        { Text(stringResource(R.string.ms_too_long)) }
                    } else null,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    Modifier.fillMaxWidth().clickable { favorite = !favorite }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(if (favorite) Icons.Default.Star else Icons.Default.StarBorder, null, tint = if (favorite) Amber else MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(R.string.ms_friend_favorite), modifier = Modifier.padding(start = 8.dp))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    app.mesh.updateFriend(room.id, alias, memo, favorite)
                    onDismiss()
                },
                enabled = !memoTooLong,
            ) { Text(stringResource(R.string.common_ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

private fun formatDay(ms: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(ms))
