package com.magicconch.survival.tools

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ShoppingCart
import com.magicconch.survival.ui.AlertDialog
import androidx.compose.material3.AssistChip
import com.magicconch.survival.ui.Button
import com.magicconch.survival.ui.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import com.magicconch.survival.ui.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.Moss
import com.magicconch.survival.ui.Sos
import com.magicconch.survival.ui.ToolBarActions
import com.magicconch.survival.ui.shareText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 편집 시트를 여는 이유: 새로 넣기(추천 물품에서 왔으면 [preset]), 또는 [item] 고치기. */
private data class EditTarget(val item: Supply?, val preset: SupplyPreset? = null, val draft: SupplyDraft? = null)

private enum class AmountMode { USE, REFILL, SET }

private fun AmountMode.kind() = when (this) {
    AmountMode.USE -> SupplyEventKind.USE
    AmountMode.REFILL -> SupplyEventKind.REFILL
    AmountMode.SET -> SupplyEventKind.SET
}

private enum class SupplySheet { KIT, RESTOCK, ALERTS, HISTORY }

private enum class BulkAction { LOCATION, CATEGORY, EXPIRY }

/** 목록 한 줄: 위치 머리, 같은 물품 묶음, 물품 하나. */
private sealed interface ListRow { val key: String }
private data class HeaderRow(val location: String, val count: Int, val collapsed: Boolean) : ListRow { override val key = "h:$location" }
private data class GroupRow(val group: SupplyGroup, val section: String, val expanded: Boolean) : ListRow { override val key = "g:$section:${group.key}" }
private data class ItemRow(val item: Supply, val nested: Boolean) : ListRow { override val key = item.id }

/**
 * 생존 물품. 화면에는 요약 한 장(며칠 버티는지·다시 채울 것), 분류 칩, 목록만 둔다.
 * 추천 물품·기록·알림·계산 기준·선택·내보내기는 위쪽 ⋮ 메뉴로, 검색·정렬은 위쪽 아이콘으로 옮겼다.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SuppliesScreen(
    onOpenFormula: () -> Unit = {},
    initialCategory: String? = null,
    initialStatus: SupplyStatus = SupplyStatus.ALL,
    initialQuery: String = "",
) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val res = LocalResources.current
    val items by app.supplies.items.collectAsStateWithLifecycle()
    val formula by app.supplies.formula.collectAsStateWithLifecycle()
    val history by app.supplies.history.collectAsStateWithLifecycle()
    // 홈 위젯의 물품 현황판에서 식수·식량·임박·부족을 눌러 들어오면 그 칩을 고른 채로 연다.
    var cat by rememberSaveable { mutableStateOf(initialCategory) }
    var status by rememberSaveable { mutableStateOf(initialStatus) }
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    var searching by rememberSaveable { mutableStateOf(initialQuery.isNotBlank()) }
    var sort by rememberSaveable { mutableStateOf(SupplySort.ADDED) }
    var byLocation by remember { mutableStateOf(app.prefs.supplyByLocation) }
    var groupSame by remember { mutableStateOf(app.prefs.supplyGroupSame) }
    var expanded by remember { mutableStateOf(setOf<String>()) }
    var collapsedLocs by remember { mutableStateOf(setOf<String>()) }
    var editor by remember { mutableStateOf<EditTarget?>(null) }
    var amount by remember { mutableStateOf<Pair<Supply, AmountMode>?>(null) }
    var sheet by remember { mutableStateOf<SupplySheet?>(null) }
    var historyOf by remember { mutableStateOf<String?>(null) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var bulk by remember { mutableStateOf<BulkAction?>(null) }
    var importing by remember { mutableStateOf<SupplyCsv.Decoded?>(null) }
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showForecast by rememberSaveable { mutableStateOf(false) }
    var showCapture by rememberSaveable { mutableStateOf(false) }

    // 임박으로 보는 날수. 알림 시트에서 바꾸면 목록의 임박 표시도 바로 따라간다.
    var leadDays by remember { mutableIntStateOf(app.prefs.supplyExpiryDays) }
    val soon = leadDays.toLong()
    val askNotify = rememberNotifyRequest()

    val restock = SupplyLogic.restock(items, days = soon)
    val shown = SupplyLogic.sort(SupplyLogic.filter(items, cat, status, query, days = soon), sort, days = soon)
    // 지워졌거나 걸러져 안 보이는 물품은 선택에서 뺀다.
    val chosen = shown.filter { it.id in selected }
    val cats = (SupplyCategories.all + items.map { it.category }).distinct().filter { c -> items.any { it.category == c } }

    fun endSelect() { selecting = false; selected = emptySet() }
    BackHandler(enabled = selecting) { endSelect() }
    BackHandler(enabled = !selecting && searching) { searching = false; query = "" }

    fun say(text: String) = scope.launch { snack.currentSnackbarData?.dismiss(); snack.showSnackbar(text, withDismissAction = true) }

    fun deleteWithUndo(ids: Set<String>) {
        val gone = app.supplies.removeAll(ids)
        if (gone.isEmpty()) return
        scope.launch {
            snack.currentSnackbarData?.dismiss()
            val msg = if (gone.size == 1) res.getString(R.string.tl_sup_deleted, gone[0].first.name) else res.getString(R.string.tl_sup_bulk_deleted, gone.size)
            val r = snack.showSnackbar(msg, res.getString(R.string.tl_sup_undo), withDismissAction = true, duration = SnackbarDuration.Long)
            if (r == SnackbarResult.ActionPerformed) app.supplies.restoreAll(gone)
        }
    }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val list = items
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(SupplyCsv.encode(list).toByteArray()) } }.isSuccess
            }
            say(if (ok) res.getString(R.string.tl_sup_exported, list.size) else res.getString(R.string.tl_sup_export_failed))
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val decoded = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openInputStream(uri)!!.use { input ->
                        SupplyCsv.decode(SupplyCsv.decodeBytes(readLimited(input, MAX_IMPORT_BYTES)))
                    }
                }.getOrNull()
            }
            when {
                decoded == null -> say(res.getString(R.string.tl_sup_import_failed))
                decoded.items.isEmpty() -> say(res.getString(R.string.tl_sup_import_none))
                else -> importing = decoded
            }
        }
    }

    ToolBarActions {
        if (items.isNotEmpty() && !selecting) {
            IconButton(onClick = { searching = !searching; if (!searching) query = "" }) { Icon(Icons.Default.Search, stringResource(R.string.tl_sup_search)) }
            ViewMenu(sort, byLocation, groupSame,
                onSort = { sort = it },
                onByLocation = { byLocation = it; app.prefs.supplyByLocation = it },
                onGroupSame = { groupSame = it; app.prefs.supplyGroupSame = it })
        }
        var menu by remember { mutableStateOf(false) }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.tl_sup_more)) }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.sc_title)) }, onClick = { menu = false; showCapture = true })
                DropdownMenuItem(text = { Text(stringResource(R.string.sf_title)) }, onClick = { menu = false; showForecast = true })
                DropdownMenuItem(text = { Text(stringResource(R.string.tl_sup_kit)) }, onClick = { menu = false; sheet = SupplySheet.KIT })
                DropdownMenuItem(text = { Text(stringResource(R.string.tl_sup_history)) }, onClick = { menu = false; historyOf = null; sheet = SupplySheet.HISTORY })
                DropdownMenuItem(text = { Text(stringResource(R.string.tl_sup_alert_chip)) }, onClick = { menu = false; sheet = SupplySheet.ALERTS })
                DropdownMenuItem(text = { Text(stringResource(R.string.tl_sup_formula)) }, onClick = { menu = false; onOpenFormula() })
                HorizontalDivider()
                if (items.isNotEmpty()) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.tl_sup_select)) }, onClick = { menu = false; selecting = true })
                    DropdownMenuItem(text = { Text(stringResource(R.string.tl_sup_share_text)) }, onClick = { menu = false; ctx.shareText(supplyListText(res, items)) })
                    DropdownMenuItem(text = { Text(stringResource(R.string.tl_sup_export_csv)) }, onClick = {
                        menu = false
                        exporter.launch("supplies-" + SimpleDateFormat("yyyyMMdd", Locale.US).format(Date()) + ".csv")
                    })
                }
                DropdownMenuItem(text = { Text(stringResource(R.string.tl_sup_import_csv)) }, onClick = { menu = false; importer.launch(IMPORT_TYPES) })
            }
        }
    }

    val rows = buildList<ListRow> {
        val sections: List<Pair<String?, List<Supply>>> = if (byLocation) SupplyView.byLocation(shown) else listOf(null to shown)
        sections.forEach { (loc, list) ->
            if (loc != null) {
                val closed = loc in collapsedLocs
                add(HeaderRow(loc, list.size, closed))
                if (closed) return@forEach
            }
            val sec = loc ?: "*"
            if (!groupSame) list.forEach { add(ItemRow(it, false)) }
            else SupplyView.group(list).forEach { g ->
                if (g.items.size == 1) add(ItemRow(g.items[0], false))
                else {
                    val open = "$sec:${g.key}" in expanded
                    add(GroupRow(g, sec, open))
                    if (open) g.items.forEach { add(ItemRow(it, true)) }
                }
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(horizontal = 14.dp).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            com.magicconch.survival.ui.ToolTitle(stringResource(R.string.tool_supplies))
            if (selecting) {
                SelectionBar(chosen.size, onClose = { endSelect() },
                    onAll = { selected = if (shown.all { it.id in selected }) emptySet() else shown.map { it.id }.toSet() },
                    allSelected = shown.isNotEmpty() && shown.all { it.id in selected })
            } else if (items.isNotEmpty()) {
                InfoCard {
                    SurvivalSummary(items, formula, onOpenFormula)
                    TextButton(onClick = { showForecast = true }, contentPadding = PaddingValues(0.dp)) {
                        Text(stringResource(R.string.sf_title))
                    }
                    if (restock.isNotEmpty()) RestockRow(restock.size) { sheet = SupplySheet.RESTOCK }
                }
                if (searching || query.isNotEmpty()) SearchField(query, autoFocus = searching && query.isEmpty(),
                    onChange = { query = it.take(30) }, onClose = { searching = false; query = "" })
            }
            val expiringCount = items.count { SupplyLogic.isExpiring(it, days = soon) }
            val lowCount = items.count { SupplyLogic.isLow(it) }
            if (cats.size > 1 || expiringCount > 0 || lowCount > 0 || status != SupplyStatus.ALL) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = cat == null && status == SupplyStatus.ALL, onClick = { cat = null; status = SupplyStatus.ALL },
                        label = { Text(stringResource(R.string.tl_sup_all)) })
                    if (expiringCount > 0 || status == SupplyStatus.EXPIRING) FilterChip(selected = status == SupplyStatus.EXPIRING,
                        onClick = { status = if (status == SupplyStatus.EXPIRING) SupplyStatus.ALL else SupplyStatus.EXPIRING },
                        label = { Text("${stringResource(R.string.hg_sup_expiring)} $expiringCount") })
                    if (lowCount > 0 || status == SupplyStatus.LOW) FilterChip(selected = status == SupplyStatus.LOW,
                        onClick = { status = if (status == SupplyStatus.LOW) SupplyStatus.ALL else SupplyStatus.LOW },
                        label = { Text("${stringResource(R.string.hg_sup_low)} $lowCount") })
                    cats.forEach { c ->
                        FilterChip(selected = cat == c, onClick = { cat = if (cat == c) null else c },
                            label = { Text("${categoryLabel(c)} ${items.count { it.category == c }}") })
                    }
                }
            }
            if (shown.isEmpty()) {
                Column(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(if (items.isEmpty()) R.string.tl_sup_empty_start else R.string.tl_sup_empty_match),
                        fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    if (items.isEmpty()) Button(onClick = { sheet = SupplySheet.KIT }) {
                        Icon(Icons.Default.Checklist, null, Modifier.size(18.dp)); Spacer(Modifier.size(6.dp)); Text(stringResource(R.string.tl_sup_kit))
                    }
                    if (items.isEmpty()) TextButton(onClick = { showCapture = true }) { Text(stringResource(R.string.sc_title)) }
                }
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 96.dp)) {
                items(rows, key = { it.key }) { row ->
                    when (row) {
                        is HeaderRow -> LocationHeader(row.location, row.count, row.collapsed) {
                            collapsedLocs = if (row.collapsed) collapsedLocs - row.location else collapsedLocs + row.location
                        }
                        is GroupRow -> {
                            val ids = row.group.items.map { it.id }.toSet()
                            val k = "${row.section}:${row.group.key}"
                            GroupCard(row.group, formula, soon, row.expanded,
                                selection = if (selecting) ids.count { it in selected }.let { n -> if (n == 0) false else if (n == ids.size) true else null } else false,
                                selecting = selecting,
                                onClick = {
                                    if (selecting) selected = if (ids.all { it in selected }) selected - ids else selected + ids
                                    else expanded = if (row.expanded) expanded - k else expanded + k
                                },
                                onLongClick = { selecting = true; selected = selected + ids },
                                onUseFirst = { row.group.fifo?.let { app.supplies.adjust(it.id, -SupplyUnits.step(it)) } })
                        }
                        is ItemRow -> {
                            val s = row.item
                            SupplyCard(s, formula, soon, if (selecting) s.id in selected else null, showLocation = !byLocation,
                                modifier = if (row.nested) Modifier.padding(start = 18.dp) else Modifier,
                                onClick = { if (selecting) selected = if (s.id in selected) selected - s.id else selected + s.id else editor = EditTarget(s) },
                                onLongClick = { selecting = true; selected = selected + s.id },
                                onStep = { app.supplies.adjust(s.id, it) },
                                onAmount = { amount = s to AmountMode.USE })
                        }
                    }
                }
            }
        }
        if (selecting) BulkBar(enabled = chosen.isNotEmpty(), modifier = Modifier.align(Alignment.BottomCenter),
            onLocation = { bulk = BulkAction.LOCATION },
            onCategory = { bulk = BulkAction.CATEGORY },
            onExpiry = { bulk = BulkAction.EXPIRY },
            onShare = { ctx.shareText(supplyListText(res, chosen)) },
            onDelete = { deleteWithUndo(chosen.map { it.id }.toSet()); endSelect() })
        else ExtendedFloatingActionButton(onClick = { editor = EditTarget(null) },
            icon = { Icon(Icons.Default.Add, null) }, text = { Text(stringResource(R.string.tl_sup_add)) },
            containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp))
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = 80.dp))
    }

    if (showForecast) ResourceForecastSheet(onDismiss = { showForecast = false }, onFormula = onOpenFormula)
    if (showCapture) SupplyCaptureDialog(onDismiss = { showCapture = false }, onUse = {
        showCapture = false
        editor = EditTarget(null, draft = it)
    }, onBatch = { batch ->
        if (!showCapture) return@SupplyCaptureDialog
        showCapture = false
        val added = app.supplies.addAll(batch, SupplyEventKind.ADD)
        cat = null
        status = SupplyStatus.ALL
        query = ""
        scope.launch {
            snack.currentSnackbarData?.dismiss()
            val action = snack.showSnackbar(
                res.getString(R.string.sc_saved, added.size), res.getString(R.string.tl_sup_undo),
                withDismissAction = true, duration = SnackbarDuration.Long,
            )
            if (action == SnackbarResult.ActionPerformed) {
                val unchanged = added.filter { it in app.supplies.items.value }
                app.supplies.removeAll(unchanged.map { it.id }.toSet())
            }
        }
    })
    editor?.let { t ->
        SupplyEditor(t, items,
            onDismiss = { editor = null },
            onSave = { s, keepOpen ->
                if (t.item == null) app.supplies.add(s) else app.supplies.update(s)
                // 알림은 기본으로 켜져 있지만 Android 13 부터는 권한이 있어야 뜬다. 물품을 적는 때가 그 이유가 가장 분명한 순간이다.
                if (t.item == null && app.prefs.supplyAlerts) askNotify()
                if (!keepOpen) editor = null
            },
            onDelete = t.item?.let { item -> { editor = null; deleteWithUndo(setOf(item.id)) } },
            onHistory = t.item?.let { item -> { editor = null; historyOf = item.id; sheet = SupplySheet.HISTORY } },
            onDuplicate = t.item?.let { item -> { editor = null; app.supplies.add(item.copy(expiry = "")) } })
    }
    amount?.let { (s, mode) ->
        // 목록이 바뀌어도 최신 수량으로 계산한다.
        val cur = items.firstOrNull { it.id == s.id } ?: s
        AmountDialog(cur, mode, onDismiss = { amount = null }) { q, m -> app.supplies.setQty(cur.id, q, m.kind()); amount = null }
    }
    bulk?.let { b ->
        val done: (List<Supply>) -> Unit = { changed ->
            app.supplies.updateAll(changed)
            say(res.getString(R.string.tl_sup_bulk_done, changed.size))
            bulk = null
            endSelect()
        }
        when (b) {
            BulkAction.LOCATION -> BulkLocationDialog(items, onDismiss = { bulk = null }) { loc -> done(chosen.map { it.copy(location = loc) }) }
            BulkAction.CATEGORY -> BulkCategoryDialog(items, onDismiss = { bulk = null }) { c -> done(chosen.map { it.copy(category = c) }) }
            BulkAction.EXPIRY -> BulkExpiryDialog(onDismiss = { bulk = null }) { e -> done(chosen.map { it.copy(expiry = e) }) }
        }
    }
    importing?.let { d ->
        ImportDialog(d, items, onDismiss = { importing = null }) { mode ->
            val plan = SupplyCsv.plan(items, d.items, mode)
            app.supplies.addAll(plan.add, SupplyEventKind.IMPORT)
            app.supplies.updateAll(plan.update, SupplyEventKind.IMPORT)
            importing = null
            say(res.getString(R.string.tl_sup_import_done, plan.add.size, plan.update.size))
        }
    }
    when (sheet) {
        SupplySheet.KIT -> KitSheet(items, formula, onDismiss = { sheet = null },
            onBasis = { sheet = null; onOpenFormula() },
            onAddMissing = { list ->
                app.supplies.addAll(list, SupplyEventKind.ADD)
                sheet = null
                say(res.getString(R.string.tl_sup_kit_added, list.size))
            }) { preset, existing ->
            sheet = null
            editor = if (existing != null) EditTarget(existing) else EditTarget(null, preset)
        }
        SupplySheet.RESTOCK -> RestockSheet(restock, soon, onDismiss = { sheet = null },
            onRefill = { amount = it to AmountMode.REFILL },
            onShare = { text -> ctx.shareText(text) })
        SupplySheet.ALERTS -> AlertsSheet(leadDays, onLead = { leadDays = it; app.prefs.supplyExpiryDays = it }, onDismiss = { sheet = null })
        SupplySheet.HISTORY -> HistorySheet(history, items.firstOrNull { it.id == historyOf }, historyOf, formula,
            onApplyPerDay = { s, perDay -> app.supplies.update(s.copy(perDay = perDay)) },
            onClear = { app.supplies.clearHistory() },
            onDismiss = { sheet = null; historyOf = null })
        null -> {}
    }
}

/** 요약 카드 아래 줄: 부족·임박·만료 물품이 있을 때만. 누르면 보충 목록. */
@Composable
private fun RestockRow(count: Int, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.ShoppingCart, null, Modifier.size(20.dp), tint = Amber)
        Text(stringResource(R.string.tl_sup_restock_n, count), Modifier.weight(1f).padding(start = 8.dp),
            color = Amber, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.tl_sup_restock), tint = Amber)
    }
}

@Composable
private fun SearchField(query: String, autoFocus: Boolean, onChange: (String) -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (autoFocus) runCatching { focus.requestFocus() } }
    OutlinedTextField(query, onChange, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
        placeholder = { Text(stringResource(R.string.tl_sup_search), fontSize = 14.sp) },
        leadingIcon = { Icon(Icons.Default.Search, null) },
        trailingIcon = { IconButton(onClick = onClose) { Icon(Icons.Default.Close, stringResource(R.string.tl_sup_clear)) } },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        shape = RoundedCornerShape(24.dp))
}

/** 가져오기 파일 크기 한도. 물품 수천 개도 1 MB 를 넘지 않는다. */
private const val MAX_IMPORT_BYTES = 2 * 1024 * 1024

/** [limit] 바이트까지만 읽는다. 넘으면 실패시켜 엉뚱한 큰 파일을 통째로 메모리에 올리지 않는다. */
private fun readLimited(input: java.io.InputStream, limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(16 * 1024)
    while (true) {
        val n = input.read(buf)
        if (n < 0) break
        out.write(buf, 0, n)
        require(out.size() <= limit) { "too large" }
    }
    return out.toByteArray()
}

/** CSV 를 내놓는 앱마다 MIME 이 제각각이라 넓게 받는다. */
private val IMPORT_TYPES = arrayOf("text/*", "application/csv", "application/vnd.ms-excel", "application/octet-stream")

@Composable
private fun ViewMenu(sort: SupplySort, byLocation: Boolean, groupSame: Boolean, onSort: (SupplySort) -> Unit,
                     onByLocation: (Boolean) -> Unit, onGroupSame: (Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.AutoMirrored.Filled.Sort, stringResource(R.string.tl_sup_view)) }
        DropdownMenu(open, { open = false }) {
            listOf(SupplySort.ADDED to R.string.tl_sup_sort_added, SupplySort.EXPIRY to R.string.tl_sup_sort_expiry,
                SupplySort.LOW_FIRST to R.string.tl_sup_sort_low, SupplySort.NAME to R.string.tl_sup_sort_name).forEach { (s, r) ->
                DropdownMenuItem(text = { Text(stringResource(r), fontWeight = if (s == sort) FontWeight.Bold else FontWeight.Normal) },
                    leadingIcon = { if (s == sort) Icon(Icons.Default.CheckCircle, null, tint = Moss) },
                    onClick = { onSort(s); open = false })
            }
            HorizontalDivider()
            DropdownMenuItem(text = { Text(stringResource(R.string.tl_sup_view_by_location)) },
                trailingIcon = { Checkbox(byLocation, null) }, onClick = { onByLocation(!byLocation); open = false })
            DropdownMenuItem(text = { Text(stringResource(R.string.tl_sup_view_group_same)) },
                trailingIcon = { Checkbox(groupSame, null) }, onClick = { onGroupSame(!groupSame); open = false })
        }
    }
}

/**
 * 물품 한 줄: 이름, 그 아래 한 줄 요약(유통기한·부족·며칠분·한 병 용량·위치), 오른쪽 [−] 수량 [+].
 * 카드를 누르면 편집(기록·복제·삭제도 거기서), 숫자를 누르면 사용·보충·수량 지정, 길게 누르면 여러 개 선택.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SupplyCard(s: Supply, formula: SupplyFormula, soon: Long, selected: Boolean?, showLocation: Boolean, modifier: Modifier = Modifier,
                       onClick: () -> Unit, onLongClick: () -> Unit, onStep: (Double) -> Unit, onAmount: () -> Unit) {
    val d = daysLeft(s.expiry)
    val low = SupplyLogic.isLow(s)
    val expired = d != null && d < 0
    val days = SupplyMath.daysOfSupply(s, formula)
    val shape = RoundedCornerShape(16.dp)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Card(modifier = modifier.fillMaxWidth().clip(shape).combinedClickable(onClick = onClick, onLongClick = onLongClick), shape = shape,
        colors = CardDefaults.cardColors(containerColor = when {
            selected == true -> MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
            low || expired -> Sos.copy(alpha = 0.18f)
            else -> MaterialTheme.colorScheme.surfaceVariant
        })) {
        Row(Modifier.padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(s.name, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                // 급한 것(만료·임박·부족)을 앞에 색으로, 나머지는 흐리게 한 줄로.
                val parts = buildList {
                    if (d != null && d <= soon) add(expiryText(d) to (if (d < 0) Sos else Amber))
                    if (low) add(stringResource(R.string.tl_sup_low_warn) to Sos)
                    if (days != null) add(stringResource(R.string.tl_sup_days_left, fmtDays(days)) to Moss)
                    packLine(s)?.let { add(it to muted) }
                    if (d != null && d > soon) add(expiryText(d) to muted)
                    if (showLocation && s.location.isNotBlank()) add("📍" + s.location to muted)
                }
                if (parts.isNotEmpty()) Text(buildAnnotatedString {
                    parts.forEachIndexed { i, (t, c) ->
                        if (i > 0) withStyle(SpanStyle(color = muted)) { append(" · ") }
                        withStyle(SpanStyle(color = c, fontWeight = if (c == muted) FontWeight.Normal else FontWeight.SemiBold)) { append(t) }
                    }
                }, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (selected != null) {
                Text(qtyText(s.qty, s.unit), fontWeight = FontWeight.Bold, color = if (low) Sos else MaterialTheme.colorScheme.onSurface)
                Checkbox(selected, { onClick() })
                return@Row
            }
            QtyStepper(s, low, onStep, onTap = onAmount)
        }
    }
}

@Composable
internal fun expiryText(d: Long): String = when {
    d < 0 -> stringResource(R.string.tl_sup_expired, -d)
    d == 0L -> stringResource(R.string.tl_sup_today)
    else -> stringResource(R.string.tl_sup_dday, d)
}

@Composable
internal fun stepColors() = IconButtonDefaults.filledTonalIconButtonColors(
    containerColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.22f), contentColor = MaterialTheme.colorScheme.onSurface)

/** [−] 수량 [+]. 한 병 용량을 적은 물품은 한 병씩 움직인다. 가운데 숫자를 누르면 정확한 양을 넣는 창이 뜬다. */
@Composable
private fun QtyStepper(s: Supply, low: Boolean, onStep: (Double) -> Unit, onTap: () -> Unit) {
    val step = SupplyUnits.step(s)
    val stepText = qtyText(step, s.unit)
    Row(verticalAlignment = Alignment.CenterVertically) {
        FilledTonalIconButton(onClick = { onStep(-step) }, enabled = s.qty > 0, modifier = Modifier.size(40.dp), colors = stepColors()) {
            Icon(Icons.Default.Remove, stringResource(R.string.tl_sup_mode_use) + " " + stepText)
        }
        val (n, u) = qtyParts(s.qty, s.unit)
        Column(Modifier.widthIn(min = 56.dp).clickable(onClick = onTap).padding(horizontal = 4.dp, vertical = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(n, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, color = if (low) Sos else MaterialTheme.colorScheme.onSurface, maxLines = 1)
            Text(u, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        FilledTonalIconButton(onClick = { onStep(step) }, modifier = Modifier.size(40.dp), colors = stepColors()) {
            Icon(Icons.Default.Add, stringResource(R.string.tl_sup_mode_refill) + " " + stepText)
        }
    }
}

/** '500 ml 병', '1 kg 봉지'. */
@Composable
private fun packName(size: Double, unit: String): String {
    val t = qtyText(size, unit)
    return if (SupplyUnits.dim(unit) == SupplyUnits.Dim.MASS) stringResource(R.string.tl_sup_pack_mass, t) else stringResource(R.string.tl_sup_pack_vol, t)
}

/** 사용량을 넣는 단위. [factor] 는 이 단위 1 이 물품 단위로 몇인지. */
private class InputUnit(val label: String, val factor: Double, val quick: List<Double>)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AmountDialog(s: Supply, initial: AmountMode, onDismiss: () -> Unit, onApply: (Double, AmountMode) -> Unit) {
    var mode by remember { mutableStateOf(initial) }
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    // 물은 병 단위로도, L·ml 로도 넣을 수 있게 한다. 반 병 마셨으면 '250 ml' 로.
    val dim = SupplyUnits.dim(s.unit)
    val inputs = buildList {
        if (s.pack > 0) add(InputUnit(packName(s.pack, s.unit), s.pack, listOf(1.0, 2.0, 6.0, 12.0)))
        if (dim != null) {
            add(InputUnit(dim.big, SupplyUnits.convert(1.0, dim.big, s.unit)!!, listOf(0.5, 1.0, 2.0, 5.0)))
            add(InputUnit(dim.small, SupplyUnits.convert(1.0, dim.small, s.unit)!!, listOf(100.0, 250.0, 500.0, 1000.0)))
        } else add(InputUnit(unitLabel(s.unit), 1.0, listOf(1.0, 2.0, 5.0, 10.0)))
    }
    var which by remember { mutableIntStateOf(0) }
    val input = inputs[which.coerceIn(inputs.indices)]
    val v = SupplyLogic.parseNum(text)?.let { it * input.factor }
    val result = v?.let {
        SupplyLogic.round(when (mode) { AmountMode.USE -> s.qty - it; AmountMode.REFILL -> s.qty + it; AmountMode.SET -> it }).coerceAtLeast(0.0)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    val modes = listOf(AmountMode.USE to R.string.tl_sup_mode_use, AmountMode.REFILL to R.string.tl_sup_mode_refill, AmountMode.SET to R.string.tl_sup_mode_set)
                    modes.forEachIndexed { i, (m, r) ->
                        SegmentedButton(selected = mode == m, onClick = { mode = m }, shape = SegmentedButtonDefaults.itemShape(i, modes.size),
                            label = { Text(stringResource(r), fontSize = 13.sp, maxLines = 1) })
                    }
                }
                val (cn, cu) = qtyParts(s.qty, s.unit)
                Text(stringResource(R.string.tl_sup_current, cn, cu) + (packLine(s)?.let { " ($it)" } ?: ""),
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (inputs.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    inputs.forEachIndexed { i, u -> FilterChip(selected = which == i, onClick = { which = i; text = "" }, label = { Text(u.label) }) }
                }
                OutlinedTextField(text, { text = SupplyLogic.numInput(it) }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
                    label = { Text(stringResource(R.string.tl_sup_amount, input.label)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    input.quick.forEach { n -> AssistChip(onClick = { text = editQty(n) }, label = { Text(fmtQty(n)) }) }
                    if (mode == AmountMode.USE && s.qty > 0) AssistChip(onClick = { text = editQty(SupplyLogic.round(s.qty / input.factor)) },
                        label = { Text(stringResource(R.string.tl_sup_all)) })
                }
                if (result != null) {
                    val (rn, ru) = qtyParts(result, s.unit)
                    Text(stringResource(R.string.tl_sup_after, rn, ru), fontWeight = FontWeight.SemiBold,
                        color = if (result <= 0.0 || (s.minQty > 0 && result <= s.minQty)) Sos else Moss)
                }
            }
        },
        confirmButton = { TextButton(enabled = result != null && (v!! > 0 || mode == AmountMode.SET), onClick = { onApply(result!!, mode) }) { Text(stringResource(R.string.common_ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** 편집 시트에서 고르는 단위. 양으로 세는 것을 앞에 둔다. */
private val MEASURE_UNITS = listOf("L", "ml", "kg", "g")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SupplyEditor(target: EditTarget, all: List<Supply>, onDismiss: () -> Unit, onSave: (Supply, Boolean) -> Unit,
                         onDelete: (() -> Unit)?, onHistory: (() -> Unit)?, onDuplicate: (() -> Unit)?) {
    val res = LocalResources.current
    val item = target.item
    val defaultUnit = stringResource(R.string.tl_sup_unit_default)
    // '저장하고 하나 더' 를 누르면 round 가 바뀌어 칸이 모두 처음으로 돌아간다.
    var round by remember { mutableIntStateOf(0) }
    var savedName by remember { mutableStateOf<String?>(null) }
    val p = target.preset.takeIf { round == 0 }
    val draft = target.draft.takeIf { round == 0 }
    var name by remember(round) { mutableStateOf(item?.name ?: draft?.name ?: p?.let { res.getString(it.name) } ?: "") }
    var cat by remember(round) { mutableStateOf(item?.category ?: p?.category ?: draft?.category ?: SupplyCategories.all[0]) }
    var unit by remember(round) { mutableStateOf((item?.unit ?: p?.unit)?.takeIf { it != DEFAULT_UNIT }?.let { SupplyUnits.canonical(it) } ?: defaultUnit) }
    // 한 병 용량은 작은 단위(ml·g)로 들고 있어 단위 칸을 L↔ml 로 바꿔도 그대로다.
    var packSmall by remember(round) { mutableDoubleStateOf(item?.takeIf { it.pack > 0 }?.let { it.pack * (SupplyUnits.factor(it.unit) ?: 0.0) } ?: 0.0) }
    var packDim by remember(round) { mutableStateOf(item?.takeIf { it.pack > 0 }?.let { SupplyUnits.dim(it.unit) }) }
    // 한 병 용량이 있으면 병 수, 없으면 전체 양.
    var qty by remember(round) { mutableStateOf(item?.let { editQty(SupplyUnits.packs(it) ?: it.qty) } ?: draft?.count?.toString().orEmpty()) }
    var min by remember(round) { mutableStateOf(item?.minQty?.takeIf { it > 0 }?.let { editQty(it) } ?: "") }
    var exp by remember(round) { mutableStateOf(item?.expiry ?: draft?.expiry ?: "") }
    var perDay by remember(round) { mutableStateOf((item?.perDay ?: p?.perDay ?: draft?.perDay)?.takeIf { it > 0 }?.let { editQty(it) } ?: "") }
    var loc by remember(round) { mutableStateOf(item?.location ?: "") }
    var note by remember(round) { mutableStateOf(item?.note ?: "") }
    // 사용자가 단위나 용량을 직접 고르기 전에는 이름의 '500ml'·'2L' 을 읽어 채운다.
    var touched by remember(round) { mutableStateOf(item != null) }
    var customPack by remember(round) { mutableStateOf("") }
    var details by remember { mutableStateOf(item != null && (item.minQty > 0 || item.perDay > 0 || item.location.isNotBlank() || item.note.isNotBlank())) }
    var pickDate by remember { mutableStateOf(false) }
    val nameFocus = remember { FocusRequester() }
    LaunchedEffect(round) { if (item == null && p == null && draft?.name.isNullOrBlank()) runCatching { nameFocus.requestFocus() } }

    val dim = SupplyUnits.dim(unit)
    /** 지금 단위로 센 한 병 용량. 없거나 단위 종류가 다르면 0. */
    val pack = if (dim != null && dim == packDim && packSmall > 0) SupplyLogic.round(packSmall / SupplyUnits.factor(unit)!!) else 0.0
    val q = SupplyLogic.parseNum(qty) ?: if (qty.isBlank()) 0.0 else null
    val ok = name.isNotBlank() && q != null && (draft == null || qty.isNotBlank())

    fun setPack(small: Double, d: SupplyUnits.Dim?) {
        val before = pack
        packSmall = small; packDim = d
        val after = if (d != null && d == dim && small > 0) SupplyLogic.round(small / SupplyUnits.factor(unit)!!) else 0.0
        // 병 수 ↔ 전체 양을 바꿔 적어 뜻이 그대로 남게 한다.
        val n = SupplyLogic.parseNum(qty) ?: return
        if (before > 0 && after <= 0) qty = editQty(SupplyLogic.round(n * before))
        else if (before <= 0 && after > 0) qty = editQty(SupplyLogic.round(n / after))
    }

    /** 칩으로 단위를 바꾸면 L↔ml 처럼 바꿀 수 있는 값은 같이 바꾼다. */
    fun changeUnit(to: String) {
        touched = true
        if (to == unit) return
        val f = SupplyUnits.convert(1.0, unit, to)?.takeIf { SupplyUnits.isMeasure(unit) && SupplyUnits.isMeasure(to) }
        fun conv(t: String, k: Double) = SupplyLogic.parseNum(t)?.let { editQty(SupplyLogic.round(it * k)) } ?: t
        if (f != null) {
            if (pack <= 0) qty = conv(qty, f)
            min = conv(min, f); perDay = conv(perDay, f)
        } else if (pack > 0) {
            // 용량이 없는 단위(병·개)로 바꾸면 병 수가 그대로 수량이 되고, 부족 기준·하루 소모량도 병 수로.
            min = conv(min, 1 / pack); perDay = conv(perDay, 1 / pack)
            packSmall = 0.0; packDim = null
        }
        unit = to
    }

    LaunchedEffect(name, touched) {
        if (touched) return@LaunchedEffect
        val (v, u) = SupplyUnits.sizeIn(name) ?: return@LaunchedEffect
        val d = SupplyUnits.dim(u) ?: return@LaunchedEffect
        // 이름에 '생수 500ml' 라고 쓰면 L 로 세고 한 병을 500 ml 로. 적던 수량은 병 수로 본다.
        if (SupplyUnits.dim(unit) != d) unit = d.big
        packSmall = v * SupplyUnits.factor(u)!!; packDim = d
    }

    fun build(): Supply {
        val u = unit.trim().takeIf { it.isNotEmpty() && it != defaultUnit } ?: DEFAULT_UNIT
        val pk = if (SupplyUnits.isMeasure(u)) pack else 0.0
        val total = if (pk > 0) SupplyLogic.round((q ?: 0.0) * pk) else q ?: 0.0
        return Supply(item?.id ?: "", name.trim(), cat, total, u, SupplyLogic.parseNum(min) ?: 0.0, exp, item?.addedAt ?: 0L,
            loc.trim(), SupplyLogic.parseNum(perDay) ?: 0.0, note.trim(), pk)
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        // 시트는 별도 창이라 포커스·키보드도 시트 안에서 가져와야 한다. 칩·버튼을 누르면 키보드를 내려 저장 버튼이 보이게 한다.
        val focusManager = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        val sheetView = LocalView.current
        val fm = object {
            fun clearFocus() {
                focusManager.clearFocus(force = true)
                keyboard?.hide()
                sheetView.context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    ?.hideSoftInputFromWindow(sheetView.windowToken, 0)
            }
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).imePadding().navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(if (item == null) R.string.tl_sup_dialog_add else R.string.tl_sup_dialog_edit), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            savedName?.let { Text(stringResource(R.string.tl_sup_saved, it), color = Moss, fontSize = 13.sp) }
            if (draft != null) Text(stringResource(R.string.sc_check_before_save), style = MaterialTheme.typography.bodySmall)

            OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth().focusRequester(nameFocus), singleLine = true,
                label = { Text(stringResource(R.string.tl_sup_name_label)) },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next))
            if (item == null) {
                // 이름을 치면 추천 물품 중 비슷한 것을 보여 주고, 고르면 분류·단위·하루 소모량까지 채운다.
                val names = SUPPLY_PRESETS.map { it to stringResource(it.name) }
                val sugg = names.filter { (_, n) -> name.isBlank() || (n.contains(name.trim(), true) && !n.equals(name.trim(), true)) }.take(8)
                if (sugg.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    sugg.forEach { (pr, n) ->
                        AssistChip(onClick = {
                            fm.clearFocus(); name = n; cat = pr.category
                            unit = if (pr.unit == DEFAULT_UNIT) defaultUnit else SupplyUnits.canonical(pr.unit)
                            if (pr.perDay > 0) perDay = editQty(pr.perDay)
                        }, label = { Text(n, fontSize = 12.sp) })
                    }
                }
            }

            FieldLabel(stringResource(R.string.tl_sup_category))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (SupplyCategories.all + listOfNotNull(item?.category)).distinct().forEach { c ->
                    FilterChip(selected = cat == c, onClick = { fm.clearFocus(); cat = c }, label = { Text(categoryLabel(c)) })
                }
            }

            FieldLabel(if (pack > 0) stringResource(R.string.tl_sup_pack_count, qtyText(pack, unit)) else stringResource(R.string.tl_sup_qty))
            val step = if (pack > 0) 1.0 else if (SupplyUnits.factor(unit) == 1.0) 100.0 else 1.0
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalIconButton(onClick = { fm.clearFocus(); qty = editQty(SupplyLogic.round((q ?: 0.0) - step).coerceAtLeast(0.0)) }, colors = stepColors()) { Icon(Icons.Default.Remove, null) }
                OutlinedTextField(qty, { qty = SupplyLogic.numInput(it) }, Modifier.weight(1f), singleLine = true, isError = q == null,
                    placeholder = { Text("0") }, textStyle = MaterialTheme.typography.titleLarge.copy(textAlign = TextAlign.Center, fontWeight = FontWeight.Bold),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next))
                FilledTonalIconButton(onClick = { fm.clearFocus(); qty = editQty(SupplyLogic.round((q ?: 0.0) + step)) }, colors = stepColors()) { Icon(Icons.Default.Add, null) }
                OutlinedTextField(unit, { unit = it.take(8); touched = true }, Modifier.weight(0.8f), singleLine = true, label = { Text(stringResource(R.string.tl_sup_unit)) })
            }
            val suggested = stringResource(R.string.tl_sup_unit_suggest).split(',').map { it.trim() }.filter { it.isNotEmpty() }
            // 기본 단위(개) 다음에 양으로 세는 단위, 그다음 병·캔 같은 나머지.
            val units = (suggested.take(1) + MEASURE_UNITS + suggested.drop(1)).distinctBy { SupplyUnits.canonical(it) }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                units.forEach { u -> FilterChip(selected = unit == u, onClick = { fm.clearFocus(); changeUnit(u) }, label = { Text(u, fontSize = 12.sp) }) }
            }

            if (dim != null) {
                // 한 병(봉지)에 든 양. 500 ml 과 2 L 을 가르고, −/+ 가 한 병씩 움직인다.
                FieldLabel(stringResource(R.string.tl_sup_pack_label))
                val fromName = SupplyUnits.sizeIn(name)?.takeIf { SupplyUnits.dim(it.second) == dim }?.let { (v, u) -> v * SupplyUnits.factor(u)!! }
                val choices = (listOfNotNull(fromName) + SupplyUnits.packChoices(dim) + listOfNotNull(packSmall.takeIf { it > 0 && packDim == dim }))
                    .map { SupplyLogic.round(it) }.distinct()
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(selected = pack <= 0, onClick = { fm.clearFocus(); touched = true; customPack = ""; setPack(0.0, null) },
                        label = { Text(stringResource(R.string.tl_sup_pack_none), fontSize = 12.sp) })
                    choices.forEach { c ->
                        FilterChip(selected = pack > 0 && SupplyLogic.round(packSmall) == c, onClick = { fm.clearFocus(); touched = true; customPack = ""; setPack(c, dim) },
                            label = { Text(qtyText(c, dim.small), fontSize = 12.sp) })
                    }
                }
                OutlinedTextField(customPack, { t ->
                    customPack = SupplyLogic.numInput(t); touched = true
                    SupplyLogic.parseNum(customPack)?.takeIf { it > 0 }?.let { setPack(it, dim) }
                }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.tl_sup_pack_custom)) }, suffix = { Text(dim.small, fontSize = 12.sp) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                if (pack > 0 && q != null && q > 0) Text(stringResource(R.string.tl_sup_pack_total, qtyText(SupplyLogic.round(q * pack), unit)),
                    fontWeight = FontWeight.SemiBold, color = Moss, fontSize = 14.sp)
            } else SupplyUnits.sizeIn(name)?.let { (v, u) ->
                // 예전처럼 '병' 으로 세던 물품: 이름의 용량으로 L·kg 세기로 바꾼다. 병 수·부족 기준·하루 소모량은 그대로 병 기준으로 둔 채 용량이 붙는다.
                val d = SupplyUnits.dim(u)!!
                OutlinedButton(onClick = {
                    fm.clearFocus(); touched = true
                    unit = d.big
                    val size = SupplyUnits.convert(v, u, d.big)!!
                    fun conv(t: String) = SupplyLogic.parseNum(t)?.let { editQty(SupplyLogic.round(it * size)) } ?: t
                    min = conv(min); perDay = conv(perDay)
                    packSmall = v * SupplyUnits.factor(u)!!; packDim = d
                }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.tl_sup_to_measure, qtyText(v, u))) }
            }

            FieldLabel(stringResource(R.string.tl_sup_exp_set))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { fm.clearFocus(); pickDate = true }, Modifier.weight(1f)) {
                    Icon(Icons.Default.Event, null, Modifier.size(18.dp)); Spacer(Modifier.size(8.dp))
                    val dl = daysLeft(exp)
                    Text(if (exp.isBlank()) stringResource(R.string.tl_sup_exp_none) else "$exp · ${dl?.let { expiryText(it) } ?: ""}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (exp.isNotBlank()) IconButton(onClick = { exp = "" }) { Icon(Icons.Default.Close, stringResource(R.string.tl_sup_clear)) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1, 6).forEach { m -> AssistChip(onClick = { fm.clearFocus(); exp = SupplyLogic.plusMonths(m) }, label = { Text(stringResource(R.string.tl_sup_exp_plus_m, m)) }) }
                listOf(1, 2, 3, 5).forEach { y -> AssistChip(onClick = { fm.clearFocus(); exp = SupplyLogic.plusMonths(y * 12) }, label = { Text(stringResource(R.string.tl_sup_exp_plus_y, y)) }) }
            }

            TextButton(onClick = { details = !details }, contentPadding = PaddingValues(0.dp)) {
                Icon(if (details) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null); Spacer(Modifier.size(4.dp))
                Text(stringResource(R.string.tl_sup_details))
            }
            if (details) {
                val su = SupplyUnits.canonical(unit)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(min, { min = SupplyLogic.numInput(it) }, Modifier.weight(1f), singleLine = true,
                        label = { Text(stringResource(R.string.tl_sup_min_label)) }, suffix = { Text(su, fontSize = 12.sp) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(perDay, { perDay = SupplyLogic.numInput(it) }, Modifier.weight(1f), singleLine = true,
                        label = { Text(stringResource(R.string.tl_sup_per_day)) }, suffix = { Text(su, fontSize = 12.sp) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                }
                OutlinedTextField(loc, { loc = it.take(20) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.tl_sup_location)) })
                val locs = (stringResource(R.string.tl_sup_location_defaults).split(',').map { it.trim() } + all.map { it.location.trim() })
                    .filter { it.isNotEmpty() }.distinct()
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    locs.forEach { l -> FilterChip(selected = loc == l, onClick = { loc = if (loc == l) "" else l }, label = { Text(l, fontSize = 12.sp) }) }
                }
                OutlinedTextField(note, { note = it.take(80) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.tl_sup_note)) }, maxLines = 3)
            }

            if (item != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                onHistory?.let { TextButton(onClick = it) { Icon(Icons.Default.History, null, Modifier.size(18.dp)); Spacer(Modifier.size(4.dp)); Text(stringResource(R.string.tl_sup_history)) } }
                onDuplicate?.let { TextButton(onClick = it) { Icon(Icons.Default.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.size(4.dp)); Text(stringResource(R.string.tl_sup_duplicate)) } }
                Spacer(Modifier.weight(1f))
                onDelete?.let { TextButton(onClick = it) { Text(stringResource(R.string.common_delete), color = Sos) } }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                if (item == null) OutlinedButton(enabled = ok, onClick = {
                    onSave(build(), true); savedName = name.trim(); round++
                }) { Text(stringResource(R.string.tl_sup_save_next)) }
                Button(enabled = ok, onClick = { onSave(build(), false) }) { Text(stringResource(R.string.tl_sup_save)) }
            }
        }
    }

    if (pickDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = SupplyLogic.ymdToUtcMillis(exp))
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = { TextButton(onClick = { state.selectedDateMillis?.let { exp = SupplyLogic.utcMillisToYmd(it) }; pickDate = false }) { Text(stringResource(R.string.common_ok)) } },
            dismissButton = { TextButton(onClick = { pickDate = false }) { Text(stringResource(R.string.common_cancel)) } },
        ) { DatePicker(state) }
    }
}

@Composable
internal fun FieldLabel(text: String) {
    Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.secondary)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RestockSheet(list: List<Supply>, soon: Long, onDismiss: () -> Unit, onRefill: (Supply) -> Unit, onShare: (String) -> Unit) {
    val res = LocalResources.current
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.tl_sup_restock), fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (list.isNotEmpty()) TextButton(onClick = {
                    val text = buildString {
                        appendLine(res.getString(R.string.tl_sup_restock))
                        list.forEach { s -> appendLine("- " + s.name + " · " + restockReason(res, s, soon)) }
                    }.trim()
                    onShare(text)
                }) { Text(stringResource(R.string.tl_sup_share)) }
            }
            if (list.isEmpty()) Text(stringResource(R.string.tl_sup_restock_empty), color = Moss, modifier = Modifier.padding(vertical = 16.dp))
            Column(Modifier.verticalScroll(rememberScrollState())) {
                list.forEach { s ->
                    Row(Modifier.fillMaxWidth().clickable { onRefill(s) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.name, fontWeight = FontWeight.SemiBold)
                            Text(restockReason(res, s, soon), fontSize = 12.sp, color = if (SupplyLogic.isLow(s) || (daysLeft(s.expiry) ?: 1) < 0) Sos else Amber)
                        }
                        Icon(Icons.Default.Add, stringResource(R.string.tl_sup_mode_refill))
                    }
                    HorizontalDivider()
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

/** 시스템 설정에서 이 앱의 알림을 켜는 화면. 권한 창은 한 번 거절하면 다시 뜨지 않아 설정 화면으로 보낸다. */
private fun openNotificationSettings(ctx: android.content.Context) {
    runCatching {
        ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** 앱 정보 화면. 오래 쓰지 않은 앱을 시스템이 재우는 설정을 여기서 끈다. */
private fun openAppInfo(ctx: android.content.Context) {
    runCatching {
        ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            android.net.Uri.fromParts("package", ctx.packageName, null))
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** 몇 달 쓰지 않으면 시스템이 이 앱을 재워 알람과 알림을 멈추는지. 물품 알림은 바로 그런 때를 위한 것이다. */
private fun sleepsWhenUnused(ctx: android.content.Context): Boolean =
    if (Build.VERSION.SDK_INT >= 30) runCatching { !ctx.packageManager.isAutoRevokeWhitelisted }.getOrDefault(false) else false

/** 알림 권한이 아직 없으면 묻는 동작. 이미 허용했거나 Android 12 이하이면 아무 일도 하지 않는다. */
@Composable
private fun rememberNotifyRequest(): () -> Unit {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    return {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AlertsSheet(lead: Int, onLead: (Int) -> Unit, onDismiss: () -> Unit) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(app.prefs.supplyAlerts) }
    var review by remember { mutableIntStateOf(app.prefs.supplyReviewMonths) }
    // 권한 창이나 시스템 설정에 다녀오면 값이 바뀌어 있을 수 있어 돌아올 때마다 다시 읽는다.
    var allowed by remember { mutableStateOf(true) }
    var sleeps by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        allowed = NotificationManagerCompat.from(ctx).areNotificationsEnabled()
        sleeps = sleepsWhenUnused(ctx)
        onPauseOrDispose {}
    }
    val askNotify = rememberNotifyRequest()
    LaunchedEffect(Unit) { if (on) askNotify() }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.tl_sup_alert_chip), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.tl_sup_alert_on), fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.tl_sup_alert_on_sub), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = on, onCheckedChange = {
                    on = it
                    app.prefs.supplyAlerts = it
                    // 다시 켜면 지금 부족·임박인 물품을 처음부터 알린다.
                    if (it) { app.prefs.supplyAlertSeen = emptySet(); askNotify() }
                    SupplyAlerts.schedule(ctx)
                })
            }
            if (on && !allowed) {
                Text(stringResource(R.string.tl_sup_alert_blocked), fontSize = 13.sp, color = Amber)
                OutlinedButton(onClick = { openNotificationSettings(ctx) }) { Text(stringResource(R.string.tl_sup_alert_allow)) }
            }
            if (on && sleeps) {
                Text(stringResource(R.string.tl_sup_alert_sleep), fontSize = 13.sp, color = Amber)
                OutlinedButton(onClick = { openAppInfo(ctx) }) { Text(stringResource(R.string.tl_sup_alert_sleep_open)) }
            }

            FieldLabel(stringResource(R.string.tl_sup_alert_lead))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (SupplyLogic.EXPIRING_CHOICES + lead).distinct().sorted().forEach { d ->
                    FilterChip(selected = lead == d, onClick = { onLead(d) }, label = { Text(stringResource(R.string.tl_sup_alert_days, d)) })
                }
            }

            FieldLabel(stringResource(R.string.tl_sup_alert_review))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SupplyAlertLogic.REVIEW_CHOICES.forEach { m ->
                    FilterChip(selected = review == m, enabled = on, onClick = {
                        review = m
                        app.prefs.supplyReviewMonths = m
                        // 주기를 바꾸면 지금부터 다시 센다.
                        app.prefs.supplyReviewAt = System.currentTimeMillis()
                    }, label = { Text(if (m == 0) stringResource(R.string.tl_sup_alert_review_off) else stringResource(R.string.tl_sup_alert_review_months, m)) })
                }
            }
        }
    }
}

internal fun restockReason(res: android.content.res.Resources, s: Supply, soon: Long, now: Long = System.currentTimeMillis()): String {
    val (n, unit) = qtyParts(res, s.qty, s.unit)
    return buildList {
        add(res.getString(R.string.tl_sup_current, n, unit))
        if (SupplyLogic.isLow(s)) add(res.getString(R.string.tl_sup_low_warn))
        daysLeft(s.expiry, now)?.takeIf { it <= soon }?.let { d ->
            add(when { d < 0 -> res.getString(R.string.tl_sup_expired, -d); d == 0L -> res.getString(R.string.tl_sup_today); else -> res.getString(R.string.tl_sup_dday, d) })
        }
    }.joinToString(" · ")
}
