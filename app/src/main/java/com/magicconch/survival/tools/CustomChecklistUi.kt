package com.magicconch.survival.tools

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import com.magicconch.survival.ui.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicconch.survival.R
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.Moss
import com.magicconch.survival.ui.Sos

/** 사용자 정의 목록 하나: 이름 바꾸기·지우기, 항목 체크·추가·수정·삭제. */
@Composable
internal fun CustomChecklistBody(list: UserCheckList, all: List<UserCheckList>, save: (List<UserCheckList>) -> Unit, onDeleted: () -> Unit) {
    val app = LocalApp.current
    val key = CustomChecklists.checkKey(list.id)
    val checked = remember(list.id) { mutableStateListOf<String>().also { it.addAll(app.prefs.getSet(key)) } }
    fun saveChecked() = app.prefs.putSet(key, checked.toSet())
    var renaming by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<UserCheckItem?>(null) }
    var draft by remember(list.id) { mutableStateOf("") }
    val done = list.items.count { it.id in checked }
    val total = list.items.size
    val full = total >= CustomChecklists.MAX_ITEMS
    fun addDraft() {
        if (CustomChecklists.clean(draft, CustomChecklists.MAX_ITEM).isEmpty() || full) return
        save(CustomChecklists.addItem(all, list.id, draft))
        draft = ""
    }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(list.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        IconButton(onClick = { renaming = true }) { Icon(Icons.Default.Edit, stringResource(R.string.ck_custom_rename)) }
        IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, stringResource(R.string.ck_custom_delete_list), tint = Sos) }
    }
    if (total == 0) {
        Text(stringResource(R.string.ck_custom_empty), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        Text(stringResource(R.string.tl_chk_progress, done, total), color = if (done == total) Moss else Amber, fontWeight = FontWeight.SemiBold)
    }
    list.items.forEach { item ->
        val on = item.id in checked
        Row(Modifier.fillMaxWidth().clickable {
            if (on) checked.remove(item.id) else checked.add(item.id)
            saveChecked()
        }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = on, onCheckedChange = null)
            Text(item.text, fontSize = 15.sp, modifier = Modifier.weight(1f).padding(start = 10.dp, top = 8.dp, bottom = 8.dp))
            IconButton(onClick = { editing = item }) { Icon(Icons.Default.Edit, stringResource(R.string.ck_custom_edit_item), Modifier.padding(2.dp)) }
            IconButton(onClick = {
                save(CustomChecklists.deleteItem(all, list.id, item.id))
                if (checked.remove(item.id)) saveChecked()
            }) { Icon(Icons.Default.Delete, stringResource(R.string.common_delete), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            draft, { draft = it.take(CustomChecklists.MAX_ITEM) }, Modifier.weight(1f), singleLine = true, enabled = !full,
            label = { Text(stringResource(if (full) R.string.ck_custom_full else R.string.ck_custom_add_item)) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { addDraft() }),
        )
        IconButton(onClick = { addDraft() }, enabled = draft.isNotBlank() && !full) { Icon(Icons.Default.Add, stringResource(R.string.ck_custom_add_item)) }
    }
    if (done > 0) TextButton(onClick = { checked.clear(); saveChecked() }) { Text(stringResource(R.string.tl_chk_clear)) }

    if (renaming) ChecklistTextDialog(R.string.ck_custom_rename, R.string.ck_custom_title, list.title, CustomChecklists.MAX_TITLE,
        onDismiss = { renaming = false }) { save(CustomChecklists.renameList(all, list.id, it)); renaming = false }
    editing?.let { item ->
        ChecklistTextDialog(R.string.ck_custom_edit_item, R.string.ck_custom_item, item.text, CustomChecklists.MAX_ITEM,
            onDismiss = { editing = null }) { save(CustomChecklists.editItem(all, list.id, item.id, it)); editing = null }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(stringResource(R.string.ck_custom_delete_list)) },
        text = { Text(stringResource(R.string.ck_custom_delete_confirm, list.title)) },
        confirmButton = {
            TextButton(onClick = {
                confirmDelete = false
                app.prefs.remove(key)
                save(CustomChecklists.deleteList(all, list.id))
                onDeleted()
            }) { Text(stringResource(R.string.common_delete), color = Sos) }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** 한 줄 글을 받는 창. 공백만 있으면 저장할 수 없다. */
@Composable
internal fun ChecklistTextDialog(@StringRes title: Int, @StringRes label: Int, initial: String, max: Int, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val ok = CustomChecklists.clean(text, max).isNotEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = {
            OutlinedTextField(text, { text = it.take(max) }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
                label = { Text(stringResource(label)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (ok) onSave(text) }))
        },
        confirmButton = { TextButton(enabled = ok, onClick = { onSave(text) }) { Text(stringResource(R.string.ck_custom_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}
