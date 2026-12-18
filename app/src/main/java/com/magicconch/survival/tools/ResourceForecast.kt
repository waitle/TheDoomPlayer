package com.magicconch.survival.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.beacon.BatteryUse
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LocalApp
import java.time.LocalDate
import com.magicconch.survival.agent.SupplyBatch
import com.magicconch.survival.ui.LocalNav
import java.util.Locale

internal object ResourceForecast {
    val categories = listOf("식수", "식량")

    data class Stock(val days: Double?, val missingRates: Int, val excluded: Int, val limited: Int = 0)

    fun stock(
        items: List<Supply>, formula: SupplyFormula, people: Double?, activity: Double?, today: LocalDate,
    ): Map<String, Stock> = categories.associateWith { category ->
        val matching = items.filter { it.category == category }
        val batches = matching.map { SupplyMath.batch(it, formula, today, people ?: 0.0, activity ?: 0.0) }
        val total = SupplyBatch.total(batches)
        val unknown = matching.indices.count { i ->
            (batches[i].daysToExpiry ?: 0) >= 0 && matching[i].qty > 0 && matching[i].perDay <= 0
        }
        Stock(total.days, unknown, total.expired, total.limited)
    }

    data class Power(val remainingHours: Double, val extraFullCharges: Double?)

    fun power(
        percent: Int, idleDrain: Double, activeDrain: Double, activeHours: Double,
        phoneWh: Double?, bankWh: Double, efficiency: Double,
        mapHours: Double = 0.0, mapDrain: Double = activeDrain,
        commHours: Double = 0.0, commDrain: Double = activeDrain,
    ): Power? {
        val hours = activeHours + mapHours + commHours
        if (hours > 24 || listOf(activeHours, mapHours, commHours, idleDrain, activeDrain, mapDrain, commDrain).any { it < 0 || !it.isFinite() }) return null
        val rate = (idleDrain * (24 - hours) + activeDrain * activeHours + mapDrain * mapHours + commDrain * commHours) / 24
        if (percent !in 0..100 || rate <= 0 || !rate.isFinite()) return null
        val extra = phoneWh?.takeIf { it > 0 }?.let { bankWh * efficiency / it }
        return Power((percent + (extra ?: 0.0) * 100) / rate, extra)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ResourceForecastSheet(onDismiss: () -> Unit, onFormula: () -> Unit) {
    val app = LocalApp.current
    val items by app.supplies.items.collectAsStateWithLifecycle()
    val formula by app.supplies.formula.collectAsStateWithLifecycle()
    val battery by app.battery.state.collectAsStateWithLifecycle()
    val measurements by app.battery.usage.collectAsStateWithLifecycle()
    var people by rememberSaveable { mutableStateOf(numberInput(formula.effectivePeople)) }
    var activity by rememberSaveable { mutableStateOf(numberInput(formula.factor)) }
    var idle by rememberSaveable { mutableStateOf("2") }
    var active by rememberSaveable { mutableStateOf("8") }
    var activeHours by rememberSaveable { mutableStateOf("2") }
    val nav = LocalNav.current
    var mapHours by rememberSaveable { mutableStateOf("0") }
    var mapDrain by rememberSaveable { mutableStateOf("12") }
    var commHours by rememberSaveable { mutableStateOf("0") }
    var commDrain by rememberSaveable { mutableStateOf("6") }
    var phoneWh by rememberSaveable { mutableStateOf("") }
    var bankWh by rememberSaveable { mutableStateOf("0") }
    var efficiency by rememberSaveable { mutableStateOf("70") }

    val howMany = scenarioNumber(people, 0.1..3960.0)
    val howActive = scenarioNumber(activity, 0.01..100.0)
    val stocks = ResourceForecast.stock(items, formula.copy(factor = 1.0), howMany, howActive, LocalDate.now())
    val idleRate = scenarioNumber(idle, 0.0..100.0)
    val activeRate = scenarioNumber(active, 0.0..100.0)
    val hours = scenarioNumber(activeHours, 0.0..24.0)
    val mapTime = scenarioNumber(mapHours, 0.0..24.0)
    val mapRate = scenarioNumber(mapDrain, 0.0..100.0)
    val commTime = scenarioNumber(commHours, 0.0..24.0)
    val commRate = scenarioNumber(commDrain, 0.0..100.0)
    val overDay = (mapTime ?: 0.0) + (commTime ?: 0.0) + (hours ?: 0.0) > 24.0
    val bank = scenarioNumber(bankWh, 0.0..1000.0)
    val phone = scenarioNumber(phoneWh, 0.1..100.0)
    val delivery = scenarioNumber(efficiency, 1.0..100.0)
    fun measuredRate(mode: BatteryUse): Double? = measurements[mode]?.drainPctPerHour?.takeIf { it in 0.01..100.0 }
    val measuredIdle = measuredRate(BatteryUse.SCREEN_OFF)
    val measuredActive = measuredRate(BatteryUse.SCREEN_ON)
    val power = if (idleRate != null && activeRate != null && hours != null && bank != null &&
        mapTime != null && commTime != null && mapRate != null && commRate != null &&
        (bank == 0.0 || (phone != null && delivery != null))) {
        ResourceForecast.power(battery.percent, idleRate, activeRate, hours, phone, bank, (delivery ?: 0.0) / 100,
            mapTime, mapRate, commTime, commRate)
    } else null

    val stockLines = stocks.map { (category, stock) ->
        val duration = stock.days?.let { stringResource(R.string.sf_days, fmtDays(it)) } ?: stringResource(R.string.sf_unknown)
        listOfNotNull(
            stringResource(R.string.sf_stock_result, categoryLabel(category), duration),
            if (stock.missingRates > 0) stringResource(R.string.sf_missing_rates, stock.missingRates) else null,
            if (stock.excluded > 0) stringResource(R.string.sf_expired, stock.excluded) else null,
            if (stock.limited > 0) stringResource(R.string.fs_date_limit, stock.limited) else null,
        )
    }
    val phoneLine = if (battery.percent in 0..100) stringResource(R.string.sf_power_result, battery.percent,
        power?.let { stringResource(R.string.sf_hours, fmtQty(it.remainingHours)) } ?: stringResource(R.string.sf_unknown))
        else stringResource(R.string.sf_battery_unknown)
    val summary = listOfNotNull(
        stockLines.flatten().joinToString("\n"), phoneLine,
        stringResource(R.string.sf_people) + " " + people,
        stringResource(R.string.sf_activity) + " ×" + activity,
        stringResource(R.string.sf_idle) + " " + idle,
        stringResource(R.string.fs_other) + " " + activeHours + " h × " + active + "%/h",
        stringResource(R.string.tab_map) + " " + mapHours + " h × " + mapDrain + "%/h",
        stringResource(R.string.tg_comms) + " " + commHours + " h × " + commDrain + "%/h",
        if (bank != null && bank > 0) stringResource(R.string.sf_bank_wh) + " " + bankWh + " × " + efficiency + "%" else null,
        if (bank != null && bank > 0) stringResource(R.string.sf_phone_wh) + " " + phoneWh else null,
    ).joinToString("\n")
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)
                .navigationBarsPadding().imePadding().padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(R.string.sf_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.sf_assumptions), style = MaterialTheme.typography.bodySmall)
            InfoCard {
                stockLines.forEach { lines ->
                    Text(lines.first(), fontWeight = FontWeight.SemiBold)
                    lines.drop(1).forEach { Text(it) }
                }
                Text(phoneLine, fontWeight = FontWeight.SemiBold)
                power?.extraFullCharges?.takeIf { bank != null && bank > 0 }?.let {
                    Text(stringResource(R.string.sf_bank_result, fmtQty(it)))
                }
            }
            TextButton(enabled = power != null && howMany != null && howActive != null, onClick = {
                if (app.pendingForecast.compareAndSet(null, summary)) {
                    onDismiss()
                    nav("chat")
                }
            }) { Text(stringResource(R.string.fs_send)) }
            ScenarioField(people, { people = it }, R.string.sf_people, howMany == null)
            ScenarioField(activity, { activity = it }, R.string.sf_activity, howActive == null)
            TextButton(onClick = { onDismiss(); onFormula() }) { Text(stringResource(R.string.tl_sup_formula)) }
            HorizontalDivider()
            Text(stringResource(R.string.sf_power_inputs), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.sf_power_assumptions), style = MaterialTheme.typography.bodySmall)
            if (measuredIdle != null && measuredActive != null) {
                TextButton(onClick = {
                    idle = numberInput(measuredIdle)
                    active = numberInput(measuredActive)
                }) { Text(stringResource(R.string.sf_measured)) }
            }
            ScenarioField(idle, { idle = it }, R.string.sf_idle, idleRate == null)
            ScenarioField(active, { active = it }, R.string.sf_active, activeRate == null)
            ScenarioField(activeHours, { activeHours = it }, R.string.fs_other, hours == null)
            Text(stringResource(R.string.tab_map), fontWeight = FontWeight.SemiBold)
            ScenarioField(mapHours, { mapHours = it }, R.string.sf_active_hours, mapTime == null)
            ScenarioField(mapDrain, { mapDrain = it }, R.string.sf_active, mapRate == null)
            Text(stringResource(R.string.tg_comms), fontWeight = FontWeight.SemiBold)
            ScenarioField(commHours, { commHours = it }, R.string.sf_active_hours, commTime == null)
            ScenarioField(commDrain, { commDrain = it }, R.string.sf_active, commRate == null)
            if (overDay) Text(stringResource(R.string.fs_time_limit), color = MaterialTheme.colorScheme.error)
            ScenarioField(bankWh, { bankWh = it }, R.string.sf_bank_wh, bank == null)
            if (bank != null && bank > 0) {
                ScenarioField(phoneWh, { phoneWh = it }, R.string.sf_phone_wh, phoneWh.isNotBlank() && phone == null)
                ScenarioField(efficiency, { efficiency = it }, R.string.sf_efficiency, delivery == null)
            }
        }
    }
}

@Composable
private fun ScenarioField(value: String, onChange: (String) -> Unit, label: Int, invalid: Boolean) {
    OutlinedTextField(
        value, { onChange(SupplyLogic.numInput(it)) }, Modifier.fillMaxWidth(), singleLine = true, isError = invalid,
        label = { Text(stringResource(label)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )
}

private fun scenarioNumber(input: String, range: ClosedFloatingPointRange<Double>) =
    SupplyLogic.parseNum(input)?.takeIf { it in range }

private fun numberInput(value: Double) = String.format(Locale.ROOT, "%.2f", value).trimEnd('0').trimEnd('.')
