package com.magicconch.survival.journey

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.beacon.BatteryUse
import com.magicconch.survival.mesh.supportsBoard
import com.magicconch.survival.tools.*
import com.magicconch.survival.ui.AlertDialog
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.SectionTitle
import com.magicconch.survival.ui.rememberNow
import java.time.Instant
import java.time.ZoneId

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, text: Boolean = false) {
    OutlinedTextField(value, { onChange(if (text) it.take(40) else SupplyLogic.numInput(it)) },
        modifier = modifier, singleLine = true, label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = if (text) KeyboardType.Text else KeyboardType.Decimal))
}

private fun String.number(min: Double = 0.0, max: Double = 1000.0) = SupplyLogic.parseNum(this)?.takeIf { it in min..max }

@Composable
fun PartyDialog(input: JourneyInput, onDismiss: () -> Unit, onApply: (JourneyInput, String) -> Unit) {
    val app = LocalApp.current
    val res = LocalResources.current
    val privateItems by app.supplies.items.collectAsStateWithLifecycle()
    val formula by app.supplies.formula.collectAsStateWithLifecycle()
    val battery by app.battery.state.collectAsStateWithLifecycle()
    val rates by app.battery.usage.collectAsStateWithLifecycle()
    val rooms by app.mesh.rooms.collectAsStateWithLifecycle()
    val user by app.mesh.status.collectAsStateWithLifecycle()
    val records by app.mesh.boardRecords.collectAsStateWithLifecycle()
    val now = rememberNow(30_000L)
    val departure = Instant.ofEpochMilli(input.startMillis).atZone(ZoneId.systemDefault()).toLocalDate()
    val choices = rooms.map { it.room }.filter { it.supportsBoard }
    val initial = remember { PartyProfile.initial(input, app.prefs.getString(PartyProfile.KEY)) }
    var member by rememberSaveable { mutableIntStateOf(0) }
    var names by rememberSaveable { mutableStateOf(initial.walkers.map { it.name }.toTypedArray()) }
    var paces by rememberSaveable { mutableStateOf(initial.walkers.map { editQty(it.speed) }.toTypedArray()) }
    var limits by rememberSaveable { mutableStateOf(initial.walkers.map { editQty(it.limit) }.toTypedArray()) }
    var bases by rememberSaveable { mutableStateOf(initial.walkers.map { editQty(it.base) }.toTypedArray()) }
    var roomId by rememberSaveable { mutableStateOf(initial.room) }
    var counts by rememberSaveable { mutableStateOf(HashMap(initial.counts)) }
    var weights by rememberSaveable { mutableStateOf(HashMap(initial.weights)) }
    var bank by rememberSaveable { mutableStateOf(initial.bankWh) }
    var phone by rememberSaveable { mutableStateOf(initial.phoneWh) }
    var capacity by rememberSaveable { mutableStateOf(editQty(input.capacityL)) }
    var mapHours by rememberSaveable { mutableStateOf(initial.mapHours) }
    var commHours by rememberSaveable { mutableStateOf(initial.commHours) }
    var powerOpen by rememberSaveable { mutableStateOf(false) }

    val room = choices.firstOrNull { it.id == roomId }
    val inventory = remember(room, roomId, records, user.userPub, now, privateItems) {
        if (roomId.isEmpty()) privateItems else if (room == null) emptyList() else
            TeamStock.latest(TeamStock.timeline(room, user.userPub, records, emptyList(), now)).flatMap { it.stock.orEmpty() }
    }
    val eligible = remember(inventory, departure) { inventory.filter { PackItem.eligible(it, departure) } }
    val walkers = names.indices.mapNotNull { i ->
        Walker(names[i], paces[i].number(0.5, 12.0) ?: return@mapNotNull null,
            limits[i].number(0.1, 100.0) ?: return@mapNotNull null, bases[i].number(0.0, 100.0) ?: return@mapNotNull null)
    }
    fun weight(item: Supply) = weights[item.id] ?: PackItem.defaultMass(item)?.let(::editQty).orEmpty()
    val cargo = eligible.mapNotNull { item ->
        val quantity = counts[item.id]?.number(0.000001, item.qty) ?: return@mapNotNull null
        val mass = weight(item).number(0.000001, 1000.0) ?: return@mapNotNull null
        PackItem(item.copy(qty = quantity), mass)
    }
    val standby = rates[BatteryUse.SCREEN_OFF]?.drainPctPerHour ?: 2.0
    val active = rates[BatteryUse.SCREEN_ON]?.drainPctPerHour ?: 8.0
    val bankWh = bank.number()
    val phoneWh = phone.number(0.1, 100.0)
    val mapTime = mapHours.number(0.0, 24.0)
    val commTime = commHours.number(0.0, 24.0)
    val validEnergy = mapTime != null && commTime != null && mapTime + commTime <= 24 &&
        bankWh != null && (bankWh == 0.0 || phoneWh != null)
    val power = if (validEnergy) ResourceForecast.power(
        battery.percent, standby, active, 0.0, phoneWh, bankWh ?: 0.0, 0.7, mapTime ?: 0.0, active, commTime ?: 0.0, active,
    ) else null
    val valid = validEnergy && cargo.size == counts.size && walkers.size == names.size
    val packed = remember(input, walkers, cargo, formula, departure, power, valid) {
        if (valid) packJourney(input, walkers, cargo, formula, departure, power?.remainingHours ?: input.batteryHours) else null
    }
    val summary = packed?.loads?.mapIndexed { i, load ->
        val subject = names[i].ifBlank { "#${i + 1}" }
        val lines = load.items.joinToString(" · ") { it.name + " " + qtyText(res, it.qty, it.unit) }
        "$subject · ${fmtQty(load.kg)} / ${fmtQty(walkers[i].limit)} kg" + if (lines.isEmpty()) "" else "\n$lines"
    }?.joinToString("\n").orEmpty()
    val stale = counts.keys - eligible.map { it.id }.toSet()
    val water = cargo.mapNotNull { it.liters }.sum()
    val liters = capacity.number(0.1, 1000.0)
    val overflow = liters != null && maxOf(water, packed?.input?.waterL ?: 0.0) > liters + 0.000001
    val canApply = packed != null && !overflow && liters != null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.jp_title)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 540.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        names.forEachIndexed { i, name ->
                            FilterChip(member == i, { member = i }, { Text(name.ifBlank { "#${i + 1}" }) })
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(enabled = names.size < PartyProfile.MAX_MEMBERS, onClick = {
                            names += ""
                            paces += editQty(input.speedKmh)
                            limits += "12"
                            bases += "0"
                            member = names.lastIndex
                        }) { Text(stringResource(R.string.jp_add)) }
                        if (names.size > 1) TextButton(onClick = {
                            fun Array<String>.omit() = filterIndexed { i, _ -> i != member }.toTypedArray()
                            names = names.omit()
                            paces = paces.omit()
                            limits = limits.omit()
                            bases = bases.omit()
                            member = member.coerceAtMost(names.lastIndex)
                        }) { Text(stringResource(R.string.common_delete)) }
                    }
                    Field(stringResource(R.string.tl_sup_sort_name), names[member], { names = names.copyOf().also { a -> a[member] = it } }, text = true)
                }
                item {
                    Field(stringResource(R.string.jp_pace), paces[member], { paces = paces.copyOf().also { a -> a[member] = it } })
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Field(stringResource(R.string.jp_base), bases[member], { bases = bases.copyOf().also { a -> a[member] = it } }, Modifier.weight(1f))
                        Field(stringResource(R.string.jp_limit), limits[member], { limits = limits.copyOf().also { a -> a[member] = it } }, Modifier.weight(1f))
                    }
                }
                item {
                    SectionTitle(stringResource(R.string.tool_supplies))
                    Text(stringResource(R.string.jp_pick), style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(R.string.tl_sup_f_reserve) + " · ${formula.reservePct}%")
                    Field(stringResource(R.string.jy_cap), capacity, { capacity = it })
                    fun chooseRoom(id: String) {
                        counts = hashMapOf()
                        weights = hashMapOf()
                        roomId = id
                    }
                    if (choices.isNotEmpty() || roomId.isNotEmpty()) Row(
                        Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChip(roomId.isEmpty(), { chooseRoom("") }, { Text(stringResource(R.string.tool_supplies)) })
                        choices.forEach { r ->
                            FilterChip(r.id == roomId, { chooseRoom(r.id) }, { Text(r.displayName) })
                        }
                    }
                    if (eligible.isEmpty()) Text(stringResource(R.string.sit_empty))
                    if (stale.isNotEmpty()) TextButton(onClick = {
                        counts = HashMap(counts.filterKeys { it !in stale })
                    }) { Text(stringResource(R.string.jp_clear, stale.size)) }
                }
                items(eligible, key = { it.id }) { item ->
                    val selected = counts.containsKey(item.id)
                    FilterChip(selected, {
                        counts = HashMap(counts).apply {
                            if (selected) remove(item.id) else put(item.id, editQty(item.qty))
                        }
                    }, {
                        Text(item.name + " · " + qtyText(res, item.qty, item.unit) +
                            if (item.expiry.isBlank()) "" else " · " + item.expiry)
                    })
                    if (selected) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val unit = unitLabel(item.unit)
                            Field(stringResource(R.string.tl_sup_qty) + " ($unit)", counts[item.id].orEmpty(), {
                                counts = HashMap(counts).apply { put(item.id, it) }
                            }, Modifier.weight(1f))
                            Field("kg / $unit", weight(item), {
                                weights = HashMap(weights).apply { put(item.id, it) }
                            }, Modifier.weight(1f))
                        }
                    }
                }
                item {
                    TextButton(onClick = { powerOpen = !powerOpen }) { Text(stringResource(R.string.sf_power_inputs)) }
                    if (powerOpen) {
                        Text(stringResource(R.string.jp_power, fmtQty(standby), fmtQty(active)), style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Field(stringResource(R.string.tab_map) + " (h)", mapHours, { mapHours = it }, Modifier.weight(1f))
                            Field(stringResource(R.string.tg_comms) + " (h)", commHours, { commHours = it }, Modifier.weight(1f))
                        }
                        Field(stringResource(R.string.sf_bank_wh), bank, { bank = it })
                        if (bankWh != 0.0) Field(stringResource(R.string.sf_phone_wh), phone, { phone = it })
                    }
                    if (power != null) Text(stringResource(R.string.sf_power_result, battery.percent,
                        stringResource(R.string.sf_hours, fmtQty(power.remainingHours))))
                    val unknownFood = cargo.count { it.item.category == "식량" && it.item.perDay <= 0 }
                    if (unknownFood > 0) Text(stringResource(R.string.sf_missing_rates, unknownFood))
                    if (cargo.any { it.item.category == "식수" && it.liters == null }) {
                        Text(stringResource(R.string.sf_stock_result, categoryLabel("식수"), stringResource(R.string.sf_unknown)))
                    }
                    if (summary.isNotBlank()) Text(summary)
                }
            }
        },
        confirmButton = {
            Column {
                if (!canApply) Text(when {
                    liters == null -> stringResource(R.string.jy_cap) + " · 0.1–1000"
                    overflow -> stringResource(R.string.jp_cap, fmtQty(liters))
                    !validEnergy -> stringResource(R.string.sf_power_inputs) + " · " + stringResource(R.string.fs_time_limit)
                    else -> stringResource(R.string.jp_check)
                }, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                TextButton(enabled = canApply, onClick = {
                    val result = packed ?: return@TextButton
                    val draft = PartyProfile(walkers, counts, weights.filterKeys { it in counts }, roomId, bank, phone, mapHours, commHours)
                    app.prefs.putString(PartyProfile.KEY, draft.encode())
                    onApply(result.input.copy(capacityL = liters ?: return@TextButton), summary)
                }) { Text(stringResource(R.string.mp_save)) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

@Composable
fun PartySummary(journey: Journey, packing: String) {
    val plan = journey.plan
    val input = journey.input
    val duration = plan.days.size
    val totalWater = plan.days.sumOf { it.waterL }
    val hours = ((plan.days.lastOrNull()?.arrival ?: input.startMillis) - input.startMillis).coerceAtLeast(0L) / 3_600_000.0
    InfoCard {
        SectionTitle(stringResource(R.string.jp_checklist))
        Text(stringResource(R.string.jp_water, fmtQty(totalWater), fmtQty(plan.requiredWaterL)))
        val shortCapacity = plan.requiredWaterL - input.capacityL
        val beforeRefill = plan.days.takeWhile { it.water.isEmpty() }.sumOf { it.waterL }
        val shortWater = input.waterL?.let { beforeRefill - it }
        if (shortCapacity > 0) {
            Text(stringResource(R.string.jp_cap, fmtQty(input.capacityL)) + " · " +
                stringResource(R.string.jp_extra, fmtQty(shortCapacity) + " L"),
                color = MaterialTheme.colorScheme.error)
        } else if (shortWater != null && shortWater > 0) {
            Text(categoryLabel("식수") + " · " + stringResource(R.string.jp_extra, fmtQty(shortWater) + " L"),
                color = MaterialTheme.colorScheme.error)
        }
        val food = input.foodDays
        Text(stringResource(R.string.tl_sup_cat_food) + " · " + (food?.let { stringResource(R.string.sf_days, fmtDays(it)) }
            ?: stringResource(R.string.sf_unknown)))
        if (food != null && food < duration) Text(
            stringResource(R.string.jp_extra, stringResource(R.string.sf_days, fmtQty(duration - food))),
            color = MaterialTheme.colorScheme.error,
        )
        Text(stringResource(R.string.jp_energy, fmtQty(hours), input.batteryHours?.let { fmtQty(it) + " h" }
            ?: stringResource(R.string.sf_unknown)),
            color = if ((input.batteryHours ?: Double.POSITIVE_INFINITY) < hours) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurface,
        )
        if (packing.isNotBlank()) Text(packing)
    }
}
