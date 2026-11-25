package com.magicconch.survival.tools

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicconch.survival.R
import com.magicconch.survival.ui.AlertDialog
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.Button
import com.magicconch.survival.ui.Card
import com.magicconch.survival.ui.Moss
import com.magicconch.survival.ui.OutlinedButton
import com.magicconch.survival.ui.Sos
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 남은 일수 표시: 소수 첫째 자리에서 내림. 반올림하면 실제보다 오래 버티는 것처럼 보인다. */
internal fun fmtDays(d: Double): String = fmtQty(Math.floor(d * 10) / 10)

/** '성인 2 · 어린이 1' 처럼 0 명이 아닌 사람만. */
@Composable
internal fun peopleText(f: SupplyFormula): String = buildList {
    if (f.adults > 0) add(stringResource(R.string.tl_sup_f_adults_n, f.adults))
    if (f.children > 0) add(stringResource(R.string.tl_sup_f_children_n, f.children))
    if (f.infants > 0) add(stringResource(R.string.tl_sup_f_infants_n, f.infants))
    if (f.elderly > 0) add(stringResource(R.string.tl_sup_f_elderly_n, f.elderly))
}.joinToString(" · ")

/** 맨 위 요약: 분류별로 며칠 버티는지와 계산 기준. 기준 줄을 누르면 계산 기준 화면으로 간다. */
@Composable
internal fun SurvivalSummary(items: List<Supply>, f: SupplyFormula, onOpenFormula: () -> Unit) {
    val days = SupplyMath.categoryDays(items, f)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.tl_sup_survival_title), fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.tl_sup_survival_goal, f.targetDays), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (days.isEmpty()) Text(stringResource(R.string.tl_sup_survival_none), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        else Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            days.forEach { (c, d) ->
                val short = d < f.targetDays
                Surface(shape = RoundedCornerShape(10.dp), color = (if (short) Sos else Moss).copy(alpha = 0.16f)) {
                    Text(stringResource(R.string.tl_sup_survival_days, categoryLabel(c), fmtDays(d)),
                        Modifier.padding(horizontal = 10.dp, vertical = 6.dp), fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        color = if (short) Sos else Moss)
                }
            }
        }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onOpenFormula).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Groups, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            val extra = if (f.factor != 1.0) " · ×" + fmtQty(f.factor) else ""
            Text(stringResource(R.string.tl_sup_basis, peopleText(f), fmtQty(SupplyLogic.round(f.effectivePeople))) + extra,
                Modifier.weight(1f).padding(start = 8.dp), fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.tl_sup_formula), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun SelectionBar(count: Int, allSelected: Boolean, onClose: () -> Unit, onAll: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onClose) { Icon(Icons.Default.Close, stringResource(R.string.common_cancel)) }
        Text(stringResource(R.string.tl_sup_selected_n, count), fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
        TextButton(onClick = onAll) { Text(stringResource(if (allSelected) R.string.tl_sup_select_none else R.string.tl_sup_select_all)) }
    }
}

/** 선택 모드의 아래쪽 버튼 줄. */
@Composable
internal fun BulkBar(enabled: Boolean, modifier: Modifier, onLocation: () -> Unit, onCategory: () -> Unit, onExpiry: () -> Unit,
                     onShare: () -> Unit, onDelete: () -> Unit) {
    Surface(modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp), shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant, tonalElevation = 6.dp, shadowElevation = 6.dp) {
        Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            BulkButton(Icons.Default.Place, R.string.tl_sup_bulk_location, enabled, onLocation, Modifier.weight(1f))
            BulkButton(Icons.Default.Category, R.string.tl_sup_bulk_category, enabled, onCategory, Modifier.weight(1f))
            BulkButton(Icons.Default.Event, R.string.tl_sup_bulk_expiry, enabled, onExpiry, Modifier.weight(1f))
            BulkButton(Icons.Default.Share, R.string.tl_sup_share, enabled, onShare, Modifier.weight(1f))
            BulkButton(Icons.Default.Delete, R.string.common_delete, enabled, onDelete, Modifier.weight(1f), Sos)
        }
    }
}

@Composable
private fun BulkButton(icon: ImageVector, label: Int, enabled: Boolean, onClick: () -> Unit, modifier: Modifier,
                       tint: androidx.compose.ui.graphics.Color? = null) {
    val c = if (!enabled) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f) else tint ?: MaterialTheme.colorScheme.onSurface
    Column(modifier.clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = c)
        Text(stringResource(label), fontSize = 11.sp, color = c, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun LocationHeader(location: String, count: Int, collapsed: Boolean, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onToggle).padding(top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.Place, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.secondary)
        Text((location.ifEmpty { stringResource(R.string.tl_sup_location_none) }) + " · $count",
            Modifier.weight(1f).padding(start = 6.dp), fontWeight = FontWeight.Bold, fontSize = 15.sp, color = MaterialTheme.colorScheme.secondary)
        Icon(if (collapsed) Icons.Default.ExpandMore else Icons.Default.ExpandLess, null, tint = MaterialTheme.colorScheme.secondary)
    }
}

/**
 * 같은 물품 여러 묶음을 한 줄로. [−] 는 유통기한이 가장 이른 묶음에서 하나를 쓴다.
 * [selection] 은 선택 모드에서 묶음 전체가 골라졌는지(true), 일부만(null), 하나도 아닌지(false).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun GroupCard(g: SupplyGroup, f: SupplyFormula, soon: Long, expanded: Boolean, selection: Boolean?, selecting: Boolean,
                       onClick: () -> Unit, onLongClick: () -> Unit, onUseFirst: () -> Unit) {
    val first = g.fifo
    val firstDays = first?.let { daysLeft(it.expiry) }
    // 묶음 전체로 본다: 한 묶음이 바닥나도 다른 묶음이 남아 있으면 부족이 아니다.
    val anyLow = g.total <= g.items.maxOf { it.minQty }
    val expired = firstDays != null && firstDays < 0
    val days = g.items.mapNotNull { SupplyMath.daysOfSupply(it, f) }.takeIf { it.isNotEmpty() }?.sum()
    val shape = RoundedCornerShape(16.dp)
    Card(Modifier.fillMaxWidth().clip(shape).combinedClickable(onClick = onClick, onLongClick = onLongClick), shape = shape,
        colors = CardDefaults.cardColors(containerColor = when {
            selection != false && selecting -> MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
            anyLow || expired -> Sos.copy(alpha = 0.18f)
            else -> MaterialTheme.colorScheme.surfaceVariant
        })) {
        Row(Modifier.padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(g.name, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val locs = g.items.map { it.location.trim() }.filter { it.isNotEmpty() }.distinct()
                val meta = buildList {
                    add(stringResource(R.string.tl_sup_lots, g.items.size))
                    add(categoryLabel(g.items.first().category))
                    if (locs.isNotEmpty()) add("📍" + locs.joinToString(", "))
                }.joinToString(" · ")
                Text(meta, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (first != null && firstDays != null) Text(
                    stringResource(R.string.tl_sup_use_first, expiryText(firstDays) + " · " + (packLine(first) ?: qtyText(first.qty, first.unit))),
                    fontSize = 12.sp, fontWeight = if (firstDays <= soon) FontWeight.SemiBold else FontWeight.Normal,
                    color = when { firstDays < 0 -> Sos; firstDays <= soon -> Amber; else -> MaterialTheme.colorScheme.onSurfaceVariant })
                if (days != null) Text(stringResource(R.string.tl_sup_days_left, fmtDays(days)), fontSize = 12.sp, color = Moss)
            }
            if (selecting) {
                Text(qtyText(g.total, g.unit), fontWeight = FontWeight.Bold)
                TriStateCheckbox(when (selection) { true -> ToggleableState.On; false -> ToggleableState.Off; null -> ToggleableState.Indeterminate }, onClick)
                return@Row
            }
            FilledTonalIconButton(onClick = onUseFirst, enabled = first != null, modifier = Modifier.size(40.dp), colors = stepColors()) {
                Icon(Icons.Default.Remove, stringResource(R.string.tl_sup_use_one_fifo))
            }
            val (tn, tu) = qtyParts(g.total, g.unit)
            Column(Modifier.widthIn(min = 56.dp).padding(horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(tn, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, color = if (anyLow) Sos else MaterialTheme.colorScheme.onSurface, maxLines = 1)
                Text(tu, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, Modifier.padding(horizontal = 8.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BulkLocationDialog(all: List<Supply>, onDismiss: () -> Unit, onApply: (String) -> Unit) {
    var loc by remember { mutableStateOf("") }
    val locs = (stringResource(R.string.tl_sup_location_defaults).split(',').map { it.trim() } + all.map { it.location.trim() })
        .filter { it.isNotEmpty() }.distinct()
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tl_sup_bulk_location)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(loc, { loc = it.take(20) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.tl_sup_location)) })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    locs.forEach { l -> FilterChip(selected = loc == l, onClick = { loc = l }, label = { Text(l, fontSize = 12.sp) }) }
                }
            }
        },
        // 빈 칸으로 적용하면 위치를 지운다.
        confirmButton = { TextButton(onClick = { onApply(loc.trim()) }) { Text(stringResource(R.string.common_ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BulkCategoryDialog(all: List<Supply>, onDismiss: () -> Unit, onApply: (String) -> Unit) {
    var cat by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tl_sup_bulk_category)) },
        text = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (SupplyCategories.all + all.map { it.category }).distinct().forEach { c ->
                    FilterChip(selected = cat == c, onClick = { cat = c }, label = { Text(categoryLabel(c)) })
                }
            }
        },
        confirmButton = { TextButton(enabled = cat != null, onClick = { onApply(cat!!) }) { Text(stringResource(R.string.common_ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } })
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun BulkExpiryDialog(onDismiss: () -> Unit, onApply: (String) -> Unit) {
    var exp by remember { mutableStateOf("") }
    var pick by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tl_sup_bulk_expiry)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { pick = true }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Event, null, Modifier.size(18.dp)); Spacer(Modifier.size(8.dp))
                    Text(if (exp.isBlank()) stringResource(R.string.tl_sup_exp_none) else "$exp · ${daysLeft(exp)?.let { expiryText(it) } ?: ""}")
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1, 6).forEach { m -> AssistChip(onClick = { exp = SupplyLogic.plusMonths(m) }, label = { Text(stringResource(R.string.tl_sup_exp_plus_m, m)) }) }
                    listOf(1, 2, 3, 5).forEach { y -> AssistChip(onClick = { exp = SupplyLogic.plusMonths(y * 12) }, label = { Text(stringResource(R.string.tl_sup_exp_plus_y, y)) }) }
                    AssistChip(onClick = { exp = "" }, label = { Text(stringResource(R.string.tl_sup_exp_none)) })
                }
            }
        },
        confirmButton = { TextButton(onClick = { onApply(exp) }) { Text(stringResource(R.string.common_ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } })
    if (pick) {
        val state = rememberDatePickerState(initialSelectedDateMillis = SupplyLogic.ymdToUtcMillis(exp))
        DatePickerDialog(
            onDismissRequest = { pick = false },
            confirmButton = { TextButton(onClick = { state.selectedDateMillis?.let { exp = SupplyLogic.utcMillisToYmd(it) }; pick = false }) { Text(stringResource(R.string.common_ok)) } },
            dismissButton = { TextButton(onClick = { pick = false }) { Text(stringResource(R.string.common_cancel)) } },
        ) { DatePicker(state) }
    }
}

@Composable
internal fun ImportDialog(d: SupplyCsv.Decoded, existing: List<Supply>, onDismiss: () -> Unit, onApply: (SupplyCsv.Mode) -> Unit) {
    var mode by remember { mutableStateOf(SupplyCsv.Mode.OVERWRITE) }
    val plan = remember(d, existing, mode) { SupplyCsv.plan(existing, d.items, mode) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tl_sup_import_title, d.items.size)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.tl_sup_import_summary, plan.add.size, plan.update.size), fontWeight = FontWeight.SemiBold)
                if (d.skipped > 0) Text(stringResource(R.string.tl_sup_import_skipped, d.skipped), fontSize = 13.sp, color = Amber)
                if (plan.update.isNotEmpty()) {
                    listOf(
                        Triple(SupplyCsv.Mode.OVERWRITE, R.string.tl_sup_import_overwrite, R.string.tl_sup_import_overwrite_sub),
                        Triple(SupplyCsv.Mode.ADD_QTY, R.string.tl_sup_import_add, R.string.tl_sup_import_add_sub),
                    ).forEach { (m, t, sub) ->
                        Row(Modifier.fillMaxWidth().selectable(selected = mode == m, role = Role.RadioButton, onClick = { mode = m }),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(mode == m, null)
                            Column(Modifier.padding(start = 8.dp)) {
                                Text(stringResource(t))
                                Text(stringResource(sub), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onApply(mode) }) { Text(stringResource(R.string.tl_sup_import)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } })
}

@Composable
private fun eventLabel(k: SupplyEventKind): String = stringResource(when (k) {
    SupplyEventKind.ADD -> R.string.tl_sup_ev_add
    SupplyEventKind.USE -> R.string.tl_sup_ev_use
    SupplyEventKind.REFILL -> R.string.tl_sup_ev_refill
    SupplyEventKind.SET -> R.string.tl_sup_ev_set
    SupplyEventKind.REMOVE -> R.string.tl_sup_ev_remove
    SupplyEventKind.IMPORT -> R.string.tl_sup_ev_import
})

/**
 * 사용 기록. [itemId] 가 있으면 그 물품만 보이고, 최근 실제로 쓴 양으로 1인 하루 소모량을 맞출 수 있다.
 * [item] 은 지워진 물품이면 null.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HistorySheet(all: List<SupplyEvent>, item: Supply?, itemId: String?, f: SupplyFormula,
                          onApplyPerDay: (Supply, Double) -> Unit, onClear: () -> Unit, onDismiss: () -> Unit) {
    val list = remember(all, itemId) { all.filter { itemId == null || it.itemId == itemId }.asReversed().take(300) }
    var askClear by remember { mutableStateOf(false) }
    val dayFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()) }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        LazyColumn(Modifier.fillMaxWidth().navigationBarsPadding(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val title = if (itemId == null) stringResource(R.string.tl_sup_history)
                    else stringResource(R.string.tl_sup_history_of, item?.name ?: list.firstOrNull()?.name.orEmpty())
                    Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (itemId == null && all.isNotEmpty()) TextButton(onClick = { askClear = true }) {
                        Text(stringResource(R.string.tl_sup_history_clear), color = Sos)
                    }
                }
                if (item != null) {
                    val perDay = SupplyMath.observedPerDay(all, item.id)
                    if (perDay != null) {
                        Text(qtyParts(perDay, item.unit).let { (n, u) -> stringResource(R.string.tl_sup_observed, n, u) }, fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold, color = Moss, modifier = Modifier.padding(top = 4.dp))
                        // 기록은 집 전체가 쓴 양이라 물품에 적는 '성인 1인' 몫으로 바꿔 넣는다.
                        val perAdult = SupplyLogic.round(perDay / f.dailyMultiplier(item.category))
                        if (perAdult > 0 && perAdult != item.perDay) TextButton(onClick = { onApplyPerDay(item, perAdult) }, contentPadding = PaddingValues(0.dp)) {
                            Text(qtyParts(perAdult, item.unit).let { (n, u) -> stringResource(R.string.tl_sup_observed_apply, n, u) })
                        }
                    }
                }
                if (list.isEmpty()) Text(stringResource(R.string.tl_sup_history_empty), color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 16.dp))
            }
            var lastDay = ""
            list.forEach { e ->
                val day = dayFmt.format(Date(e.at))
                if (day != lastDay) {
                    lastDay = day
                    item(key = "d:$day:${e.at}") {
                        Text(day, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.padding(top = 12.dp, bottom = 2.dp))
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(timeFmt.format(Date(e.at)), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.widthIn(min = 44.dp))
                        Column(Modifier.weight(1f)) {
                            if (itemId == null) Text(e.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(eventLabel(e.kind), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        val sign = if (e.delta > 0) "+" else if (e.delta < 0) "−" else ""
                        Text("$sign${qtyText(Math.abs(e.delta), e.unit)} → ${qtyText(e.after, e.unit)}", fontWeight = FontWeight.Bold, fontSize = 14.sp,
                            color = when { e.delta < 0 -> Amber; e.delta > 0 -> Moss; else -> MaterialTheme.colorScheme.onSurface })
                    }
                    HorizontalDivider()
                }
            }
        }
    }
    if (askClear) AlertDialog(onDismissRequest = { askClear = false },
        text = { Text(stringResource(R.string.tl_sup_history_clear_ask)) },
        confirmButton = { TextButton(onClick = { askClear = false; onClear() }) { Text(stringResource(R.string.common_delete), color = Sos) } },
        dismissButton = { TextButton(onClick = { askClear = false }) { Text(stringResource(R.string.common_cancel)) } })
}

/** 추천 물품. 권장량은 계산 기준의 인원·목표 일수에 맞춰 늘어난다. 없는 것은 한 번에 목록에 넣을 수 있다. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun KitSheet(items: List<Supply>, f: SupplyFormula, onDismiss: () -> Unit, onBasis: () -> Unit,
                      onAddMissing: (List<Supply>) -> Unit, onPick: (SupplyPreset, Supply?) -> Unit) {
    val res = LocalResources.current
    ModalBottomSheet(onDismissRequest = onDismiss) {
        val rows = SUPPLY_PRESETS.map { it to stringResource(it.name) }.map { (p, n) -> Triple(p, n, SupplyLogic.findByName(items, n)) }
        val amounts = rows.associate { (p, n, _) -> p.name to SupplyMath.kitHave(p, n, items) }
        fun enough(p: SupplyPreset): Boolean = SupplyMath.kitEnough(p, amounts[p.name], f)
        val have = rows.count { (p, _, _) -> enough(p) }
        val missing = rows.filter { (p, _, s) -> s == null && amounts[p.name] == null }
        LazyColumn(Modifier.fillMaxWidth().navigationBarsPadding(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item {
                Text(stringResource(R.string.tl_sup_kit_title), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.tl_sup_kit_progress, have, rows.size), color = if (have == rows.size) Moss else Amber, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.tl_sup_kit_basis, f.heads, f.targetDays), fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    TextButton(onClick = onBasis) { Text(stringResource(R.string.tl_sup_kit_change_basis)) }
                }
                if (missing.isNotEmpty()) Button(onClick = {
                    onAddMissing(missing.map { (p, n, _) ->
                        Supply("", n, p.category, 0.0, p.unit, 0.0, "", 0L, "", p.perDay, "")
                    })
                }, Modifier.fillMaxWidth()) {
                    Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null, Modifier.size(18.dp)); Spacer(Modifier.size(6.dp))
                    Text(stringResource(R.string.tl_sup_kit_add_missing, missing.size))
                }
            }
            items(rows, key = { it.first.name }) { (p, n, s) ->
                val unit = unitLabel(p.unit)
                val target = SupplyMath.kitTarget(p, f)
                Row(Modifier.fillMaxWidth().clickable { onPick(p, s) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    val ok = enough(p)
                    val amt = amounts[p.name]
                    Icon(if (ok) Icons.Default.CheckCircle else Icons.Default.Add, null,
                        tint = when { ok -> Moss; s != null -> Amber; else -> MaterialTheme.colorScheme.onSurfaceVariant })
                    Spacer(Modifier.size(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(n, fontWeight = FontWeight.SemiBold)
                        Text(categoryLabel(p.category) + if (target > 0) " · " + res.getString(R.string.tl_sup_kit_rec, fmtQty(target), unit) else "",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val shown = when {
                        amt != null && !amt.isNaN() -> qtyText(amt, p.unit)
                        s != null -> qtyText(s.qty, s.unit)
                        else -> null
                    }
                    if (shown != null) Text(shown, fontWeight = FontWeight.Bold,
                        color = if (!ok) Amber else MaterialTheme.colorScheme.onSurface)
                }
                HorizontalDivider()
            }
        }
    }
}

/** 공유용 글. 분류별로 묶고, 수량·유통기한·위치를 한 줄에. */
internal fun supplyListText(res: android.content.res.Resources, list: List<Supply>): String = buildString {
    val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    appendLine(res.getString(R.string.tl_sup_list_title, today))
    fun cat(c: String) = when (c) {
        "식수" -> res.getString(R.string.tl_sup_cat_water)
        "식량" -> res.getString(R.string.tl_sup_cat_food)
        "의약품" -> res.getString(R.string.tl_sup_cat_medicine)
        "장비" -> res.getString(R.string.tl_sup_cat_gear)
        "위생" -> res.getString(R.string.tl_sup_cat_hygiene)
        "기타" -> res.getString(R.string.tl_sup_cat_other)
        else -> c
    }
    list.groupBy { it.category }.forEach { (c, v) ->
        appendLine()
        appendLine("[" + cat(c) + "]")
        v.forEach { s ->
            val parts = buildList {
                add(qtyText(res, s.qty, s.unit))
                packLine(s)?.let(::add)
                if (s.expiry.isNotBlank()) add(s.expiry)
                if (s.location.isNotBlank()) add(s.location)
            }
            appendLine("- " + s.name + " · " + parts.joinToString(" · "))
        }
    }
}.trim()
