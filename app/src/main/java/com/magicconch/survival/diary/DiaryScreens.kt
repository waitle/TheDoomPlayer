package com.magicconch.survival.diary

import android.content.res.Resources
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Search
import com.magicconch.survival.ui.AlertDialog
import com.magicconch.survival.ui.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.magicconch.survival.ui.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.location.Geo
import com.magicconch.survival.tools.DEFAULT_UNIT
import com.magicconch.survival.tools.categoryLabel
import com.magicconch.survival.tools.fmtQty
import com.magicconch.survival.tools.unitLabel
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.SectionTitle
import com.magicconch.survival.ui.Sos
import com.magicconch.survival.ui.TrackLocation
import com.magicconch.survival.ui.rememberLocGate
import com.magicconch.survival.ui.shareText
import com.magicconch.survival.ui.toast
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Date
import java.util.Locale
import java.util.UUID

@StringRes
internal fun Mood.labelRes(): Int = when (this) {
    Mood.GREAT -> R.string.dy_mood_great
    Mood.GOOD -> R.string.dy_mood_good
    Mood.OKAY -> R.string.dy_mood_okay
    Mood.TIRED -> R.string.dy_mood_tired
    Mood.SICK -> R.string.dy_mood_sick
    Mood.ANXIOUS -> R.string.dy_mood_anxious
}

/** 휴대폰의 현재 언어에 맞는 날짜 서식. 언어마다 쓰는 순서와 단어가 달라 직접 조립하지 않는다. */
private fun dateFormatter(locale: Locale, skeleton: String, fallback: String): DateTimeFormatter =
    runCatching { DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale) }
        .getOrElse { DateTimeFormatter.ofPattern(fallback, locale) }

/** 일지를 쓴 시각. 지난 날을 나중에 쓴 일지는 그 날의 시각이 아니므로 보이지 않는다. */
private fun writtenTime(ctx: android.content.Context, e: DiaryEntry): String? =
    if (DiaryLogic.dateOf(e.createdAt).toString() == e.date) DateFormat.getTimeFormat(ctx).format(Date(e.createdAt)) else null

private fun shareBody(res: Resources, e: DiaryEntry, dateText: String, coord: String?): String = buildString {
    appendLine(e.mood.emoji + " " + e.title.ifBlank { res.getString(R.string.dy_untitled) })
    appendLine(dateText + " · " + res.getString(e.mood.labelRes()))
    if (e.body.isNotBlank()) {
        appendLine()
        appendLine(e.body)
    }
    if (e.supplies.isNotEmpty()) {
        appendLine()
        appendLine(res.getString(R.string.dy_supplies_section))
        e.supplies.forEach { s ->
            val unit = if (s.unit == DEFAULT_UNIT) res.getString(R.string.tl_sup_unit_default) else s.unit
            appendLine("- ${s.name} ${fmtQty(s.qty)} $unit")
        }
    }
    if (coord != null) {
        appendLine()
        appendLine("📍 $coord")
    }
}.trim()

// ---------- 달력 ----------

@Composable
fun DiaryScreen(onWrite: (String) -> Unit, onEdit: (String) -> Unit) {
    val app = LocalApp.current
    val locale = LocalResources.current.configuration.locales[0]
    val entries by app.diary.entries.collectAsStateWithLifecycle()
    val today = LocalDate.now()
    var monthDay by rememberSaveable { mutableStateOf(today.withDayOfMonth(1).toEpochDay()) }
    var selDay by rememberSaveable { mutableStateOf(today.toEpochDay()) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var deleting by remember { mutableStateOf<DiaryEntry?>(null) }

    val month = YearMonth.from(LocalDate.ofEpochDay(monthDay))
    val selected = LocalDate.ofEpochDay(selDay)
    val byDate = remember(entries) { entries.groupBy { it.date } }
    val monthFmt = remember(locale) { dateFormatter(locale, "yMMMM", "yyyy-MM") }
    val dayFmt = remember(locale) { dateFormatter(locale, "yMMMMdEEEE", "yyyy-MM-dd") }
    val shortFmt = remember(locale) { dateFormatter(locale, "yMMMd", "yyyy-MM-dd") }
    val firstDay = remember(locale) { WeekFields.of(locale).firstDayOfWeek }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        com.magicconch.survival.ui.ToolTitle(stringResource(R.string.tool_diary))
        com.magicconch.survival.ui.ToolBarActions {
            IconButton(onClick = { searching = !searching; if (!searching) query = "" }) {
                Icon(Icons.Default.Search, stringResource(R.string.dy_search_cd))
            }
            Button(onClick = { onWrite(today.toString()) }) { Text(stringResource(R.string.dy_new)) }
        }

        if (searching) {
            OutlinedTextField(
                value = query, onValueChange = { query = it.take(60) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.dy_search_hint)) },
            )
            val found = remember(entries, query) { DiaryLogic.search(entries, query) }
            if (query.isNotBlank()) {
                Text(
                    stringResource(if (found.isEmpty()) R.string.dy_search_empty else R.string.dy_search_count, found.size),
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            found.forEach { e ->
                EntryCard(e, dateText = shortFmt.format(LocalDate.parse(e.date)), longDateText = dayFmt.format(LocalDate.parse(e.date)),
                    onEdit = { onEdit(e.id) }, onDelete = { deleting = e })
            }
        } else {
            InfoCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { monthDay = month.minusMonths(1).atDay(1).toEpochDay() }) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.dy_prev_month_cd))
                    }
                    Text(monthFmt.format(month.atDay(1)), Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    IconButton(onClick = { monthDay = month.plusMonths(1).atDay(1).toEpochDay() }) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.dy_next_month_cd))
                    }
                }
                MonthGrid(month, firstDay, locale, byDate, today, selected) { selDay = it.toEpochDay() }
                val logged = DiaryLogic.daysLogged(entries, month)
                val counts = DiaryLogic.moodCounts(entries, month)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(if (logged == 0) R.string.dy_month_none else R.string.dy_month_days, logged),
                            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (counts.isNotEmpty()) {
                            Text(counts.joinToString("  ") { (m, n) -> "${m.emoji} $n" }, fontSize = 15.sp)
                        }
                    }
                    if (selected != today || month != YearMonth.from(today)) {
                        TextButton(onClick = { monthDay = today.withDayOfMonth(1).toEpochDay(); selDay = today.toEpochDay() }) {
                            Text(stringResource(R.string.dy_today))
                        }
                    }
                }
            }

            SectionTitle(dayFmt.format(selected))
            val dayEntries = byDate[selected.toString()].orEmpty().sortedBy { it.createdAt }
            if (dayEntries.isEmpty()) {
                Text(stringResource(R.string.dy_day_empty), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            dayEntries.forEach { e ->
                EntryCard(e, dateText = null, longDateText = dayFmt.format(selected), onEdit = { onEdit(e.id) }, onDelete = { deleting = e })
            }
            if (selected != today && !selected.isAfter(today)) {
                OutlinedButton(onClick = { onWrite(selected.toString()) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.dy_write_for_day))
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    deleting?.let { e ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.dy_delete_title)) },
            text = { Text(stringResource(R.string.dy_delete_msg, e.title.ifBlank { stringResource(R.string.dy_untitled) })) },
            confirmButton = { TextButton(onClick = { app.diary.remove(e.id); deleting = null }) { Text(stringResource(R.string.common_delete), color = Sos) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

@Composable
private fun MonthGrid(
    month: YearMonth,
    firstDay: java.time.DayOfWeek,
    locale: Locale,
    byDate: Map<String, List<DiaryEntry>>,
    today: LocalDate,
    selected: LocalDate,
    onSelect: (LocalDate) -> Unit,
) {
    val cells = remember(month, firstDay) { DiaryLogic.monthCells(month, firstDay) }
    Row(Modifier.fillMaxWidth()) {
        DiaryLogic.weekdays(firstDay).forEach { d ->
            val short = d.getDisplayName(TextStyle.SHORT, locale)
            Text(
                if (short.length > 3) d.getDisplayName(TextStyle.NARROW, locale) else short,
                Modifier.weight(1f), fontSize = 11.sp, textAlign = TextAlign.Center, maxLines = 1,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    cells.chunked(7).forEach { week ->
        Row(Modifier.fillMaxWidth()) {
            week.forEach { d ->
                val mood = d?.let { DiaryLogic.dayMood(byDate[it.toString()].orEmpty()) }
                DayCell(d, mood, isToday = d == today, isSelected = d == selected, Modifier.weight(1f)) { if (d != null) onSelect(d) }
            }
        }
    }
}

@Composable
private fun DayCell(date: LocalDate?, mood: Mood?, isToday: Boolean, isSelected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    var m = modifier.padding(2.dp).height(50.dp).clip(shape)
    if (isSelected) m = m.background(Amber.copy(alpha = 0.25f))
    if (isToday) m = m.border(1.dp, Amber, shape)
    Box(if (date != null) m.clickable(onClick = onClick) else m, contentAlignment = Alignment.Center) {
        if (date != null) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    date.dayOfMonth.toString(), fontSize = 13.sp,
                    fontWeight = if (mood != null || isToday) FontWeight.Bold else FontWeight.Normal,
                    color = if (date.isAfter(LocalDate.now())) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f) else MaterialTheme.colorScheme.onSurface,
                )
                Text(mood?.emoji ?: " ", fontSize = 16.sp)
            }
        }
    }
}

@Composable
private fun EntryCard(e: DiaryEntry, dateText: String?, longDateText: String, onEdit: () -> Unit, onDelete: () -> Unit) {
    val ctx = LocalContext.current
    val app = LocalApp.current
    val res = LocalResources.current
    var open by rememberSaveable(e.id) { mutableStateOf(false) }
    val time = remember(e.id, e.createdAt) { writtenTime(ctx, e) }
    val coord = if (e.lat != null && e.lon != null) Geo.formatCoord(e.lat, e.lon, app.prefs.coordDms) else null
    val meta = buildList {
        dateText?.let { add(it) }
        time?.let { add(it) }
        add(stringResource(e.mood.labelRes()))
        if (e.supplies.isNotEmpty()) add(stringResource(R.string.dy_meta_supplies, e.supplies.size))
        if (coord != null) add("📍")
    }.joinToString(" · ")

    InfoCard {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(e.mood.emoji, fontSize = 28.sp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    e.title.ifBlank { stringResource(R.string.dy_untitled) }, fontWeight = FontWeight.Bold, fontSize = 16.sp,
                    maxLines = if (open) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis,
                )
                Text(meta, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!open && e.body.isNotBlank()) Text(e.body, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (open) {
            if (e.body.isNotBlank()) Text(e.body, fontSize = 15.sp)
            if (e.supplies.isNotEmpty()) {
                SectionTitle(stringResource(R.string.dy_supplies_section))
                e.supplies.forEach { s ->
                    Text("• ${s.name} · ${fmtQty(s.qty)} ${unitLabel(s.unit)} (${categoryLabel(s.category)})", fontSize = 13.sp)
                }
            }
            if (coord != null) Text("📍 $coord", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onEdit) { Text(stringResource(R.string.dy_edit)) }
                TextButton(onClick = { ctx.shareText(shareBody(res, e, longDateText, coord)) }) { Text(stringResource(R.string.dy_share)) }
                TextButton(onClick = onDelete) { Text(stringResource(R.string.common_delete), color = Sos) }
            }
        }
    }
}

// ---------- 쓰기 ----------

@Composable
fun DiaryWriteScreen(entryId: String, dateArg: String, onDone: () -> Unit) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val res = LocalResources.current
    val locale = res.configuration.locales[0]
    val entries by app.diary.entries.collectAsStateWithLifecycle()
    val supplies by app.supplies.items.collectAsStateWithLifecycle()
    val fix by app.location.fix.collectAsStateWithLifecycle()

    // 고치려던 일지가 그 사이 지워졌으면 새 일지로 쓴다.
    val existing = remember(entryId) { app.diary.entries.value.firstOrNull { it.id == entryId } }
    val today = LocalDate.now()
    val date = existing?.date?.let(DiaryLogic::parseDate)
        ?: DiaryLogic.parseDate(dateArg)?.takeIf { !it.isAfter(today) }
        ?: today
    val dayFmt = remember(locale) { dateFormatter(locale, "yMMMMdEEEE", "yyyy-MM-dd") }

    var title by rememberSaveable { mutableStateOf(existing?.title ?: "") }
    var body by rememberSaveable { mutableStateOf(existing?.body ?: "") }
    var moodKey by rememberSaveable { mutableStateOf((existing?.mood ?: Mood.OKAY).key) }
    var withLoc by rememberSaveable { mutableStateOf(existing?.lat != null) }
    // 체크를 푼 물품 id. 기본은 모두 포함이라 나중에 새로 생긴 후보도 켜진 채로 보인다.
    var unchecked by rememberSaveable { mutableStateOf("") }
    var askDiscard by remember { mutableStateOf(false) }

    val dirty = title != (existing?.title ?: "") || body != (existing?.body ?: "")
    val canSave = title.isNotBlank() || body.isNotBlank()
    BackHandler(enabled = dirty) { askDiscard = true }
    fun close() { if (dirty) askDiscard = true else onDone() }

    val candidates = remember(supplies, entries, existing?.id, date) {
        val own = existing?.supplies.orEmpty()
        own + DiaryLogic.pendingSupplies(supplies, entries, date, existing?.id).filter { p -> own.none { it.id == p.id } }
    }
    val uncheckedIds = remember(unchecked) { unchecked.split(',').filter { it.isNotEmpty() }.toSet() }

    val gate = rememberLocGate()
    val granted by gate.granted
    val keepOldLoc = existing?.lat != null
    TrackLocation("diary", 10_000L, enabled = withLoc && granted && !keepOldLoc)
    // 오래전에 잡힌 마지막 위치는 지금 있는 곳이 아닐 수 있어 쓰지 않는다.
    val freshFix = fix?.takeIf { it.ageMs() < 30 * 60_000L }

    fun save() {
        val now = System.currentTimeMillis()
        val (lat, lon) = when {
            !withLoc -> null to null
            existing?.lat != null && existing.lon != null -> existing.lat to existing.lon
            freshFix != null -> freshFix.lat to freshFix.lon
            else -> null to null
        }
        app.diary.upsert(
            DiaryEntry(
                id = existing?.id ?: UUID.randomUUID().toString(),
                date = date.toString(),
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
                title = title.trim(),
                body = body.trim(),
                mood = Mood.fromKey(moodKey),
                supplies = candidates.filter { it.id !in uncheckedIds },
                lat = lat,
                lon = lon,
            ),
        )
        ctx.toast(res.getString(R.string.dy_saved))
        onDone()
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.padding(top = 14.dp)) {
                Text(stringResource(if (existing == null) R.string.dy_write_title else R.string.dy_edit_title), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(dayFmt.format(date), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedTextField(
                value = title, onValueChange = { title = it.take(60) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.dy_field_title)) },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            OutlinedTextField(
                value = body, onValueChange = { body = it.take(5000) }, modifier = Modifier.fillMaxWidth(), minLines = 6,
                label = { Text(stringResource(R.string.dy_field_body)) },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )

            SectionTitle(stringResource(R.string.dy_condition))
            MoodPicker(Mood.fromKey(moodKey)) { moodKey = it.key }

            SectionTitle(stringResource(R.string.dy_supplies_section))
            InfoCard {
                if (candidates.isEmpty()) {
                    Text(stringResource(R.string.dy_supplies_none), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    candidates.forEach { s ->
                        val on = s.id !in uncheckedIds
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                unchecked = (if (on) uncheckedIds + s.id else uncheckedIds - s.id).joinToString(",")
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = on, onCheckedChange = null)
                            Column(Modifier.padding(start = 10.dp, top = 4.dp, bottom = 4.dp)) {
                                Text(s.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                Text("${fmtQty(s.qty)} ${unitLabel(s.unit)} · ${categoryLabel(s.category)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            InfoCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.dy_loc_switch), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        val status = when {
                            !withLoc -> stringResource(R.string.dy_loc_off)
                            existing?.lat != null && existing.lon != null -> Geo.formatCoord(existing.lat, existing.lon, app.prefs.coordDms)
                            freshFix != null -> Geo.formatCoord(freshFix.lat, freshFix.lon, app.prefs.coordDms)
                            !granted -> stringResource(R.string.dy_loc_need_perm)
                            else -> stringResource(R.string.dy_loc_waiting)
                        }
                        Text(status, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = withLoc, onCheckedChange = {
                        withLoc = it
                        if (it && !granted && !keepOldLoc) gate.request()
                    })
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { close() }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.common_cancel)) }
            Button(onClick = { save() }, enabled = canSave, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.dy_save)) }
        }
    }

    if (askDiscard) {
        AlertDialog(
            onDismissRequest = { askDiscard = false },
            title = { Text(stringResource(R.string.dy_discard_title)) },
            text = { Text(stringResource(R.string.dy_discard_msg)) },
            confirmButton = { TextButton(onClick = { askDiscard = false; onDone() }) { Text(stringResource(R.string.dy_discard), color = Sos) } },
            dismissButton = { TextButton(onClick = { askDiscard = false }) { Text(stringResource(R.string.dy_keep_writing)) } },
        )
    }
}

@Composable
private fun MoodPicker(selected: Mood, onSelect: (Mood) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Mood.entries.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { m ->
                    val on = m == selected
                    Surface(
                        onClick = { onSelect(m) },
                        shape = RoundedCornerShape(14.dp),
                        color = if (on) Amber.copy(alpha = 0.22f) else MaterialTheme.colorScheme.surfaceVariant,
                        border = if (on) BorderStroke(2.dp, Amber) else null,
                        modifier = Modifier.weight(1f),
                    ) {
                        Column(Modifier.padding(vertical = 8.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(m.emoji, fontSize = 30.sp)
                            Text(stringResource(m.labelRes()), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                }
            }
        }
    }
}
