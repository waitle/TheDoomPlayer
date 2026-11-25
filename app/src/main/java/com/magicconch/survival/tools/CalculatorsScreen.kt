package com.magicconch.survival.tools

import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LabelValue
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.Moss
import com.magicconch.survival.ui.SectionTitle
import com.magicconch.survival.ui.Sos
import com.magicconch.survival.ui.ToolTitle
import java.util.Locale

private enum class CalcTab(@StringRes val label: Int) {
    WATER(R.string.calc_tab_water), STOCK(R.string.calc_tab_stock), FALLOUT(R.string.calc_tab_fallout), FEEL(R.string.calc_tab_feel)
}

/** 물 소독·준비량·낙진·체감온도 계산기. 숫자는 정해진 식으로만 낸다. */
@Composable
fun CalculatorsScreen() {
    var tab by rememberSaveable { mutableStateOf(CalcTab.WATER) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ToolTitle(stringResource(R.string.tool_calc))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CalcTab.entries.forEach { t -> FilterChip(selected = tab == t, onClick = { tab = t }, label = { Text(stringResource(t.label)) }) }
        }
        when (tab) {
            CalcTab.WATER -> WaterCalc()
            CalcTab.STOCK -> StockCalc()
            CalcTab.FALLOUT -> FalloutCalc()
            CalcTab.FEEL -> FeelCalc()
        }
        Box(Modifier.padding(bottom = 24.dp))
    }
}

@Composable
private fun NumField(value: String, onChange: (String) -> Unit, @StringRes label: Int, modifier: Modifier = Modifier, signed: Boolean = false) {
    OutlinedTextField(
        value = value,
        onValueChange = { v -> onChange(v.filter { it.isDigit() || it == '.' || it == ',' || (signed && it == '-') }.take(8)) },
        label = { Text(stringResource(label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = if (signed) KeyboardType.Text else KeyboardType.Decimal),
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
private fun ToggleRow(@StringRes label: Int, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f), fontSize = 14.sp)
        Switch(on, onChange)
    }
}

@Composable
private fun BigResult(text: String, color: Color = MaterialTheme.colorScheme.onSurface) {
    Text(text, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, color = color)
}

private fun fmt(v: Double, digits: Int = 1) = String.format(Locale.US, "%.${digits}f", v)

@Composable
private fun WaterCalc() {
    val app = LocalApp.current
    val fix by app.location.fix.collectAsStateWithLifecycle()
    var liters by rememberSaveable { mutableStateOf("1") }
    var percent by rememberSaveable { mutableStateOf("5") }
    var cloudy by rememberSaveable { mutableStateOf(false) }
    SectionTitle(stringResource(R.string.calc_water_bleach))
    NumField(liters, { liters = it }, R.string.calc_water_liters)
    NumField(percent, { percent = it }, R.string.calc_water_percent)
    ToggleRow(R.string.calc_water_cloudy, cloudy) { cloudy = it }
    val drops = SurvivalCalc.parse(liters)?.let { l -> SurvivalCalc.parse(percent)?.let { p -> SurvivalCalc.bleachDrops(l, p, cloudy) } }
    InfoCard {
        if (drops == null) Text(stringResource(R.string.calc_invalid), color = Amber)
        else {
            BigResult(stringResource(R.string.calc_water_drops, drops))
            Text(stringResource(R.string.calc_water_ml, fmt(SurvivalCalc.dropsToMl(drops), 2)), fontSize = 13.sp)
            Text(stringResource(if (cloudy) R.string.calc_water_wait_cloudy else R.string.calc_water_wait), fontSize = 14.sp)
        }
    }
    SectionTitle(stringResource(R.string.calc_water_boil))
    val alt = fix?.alt?.takeIf { it != 0.0 }
    InfoCard {
        BigResult(stringResource(R.string.calc_water_boil_min, SurvivalCalc.boilMinutes(alt)))
        Text(
            if (alt != null) stringResource(R.string.calc_water_boil_alt, alt.toInt()) else stringResource(R.string.calc_water_boil_noalt),
            fontSize = 13.sp,
        )
    }
}

@Composable
private fun StockCalc() {
    var people by rememberSaveable { mutableStateOf("2") }
    var days by rememberSaveable { mutableStateOf("3") }
    var hot by rememberSaveable { mutableStateOf(false) }
    SectionTitle(stringResource(R.string.calc_tab_stock))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumField(people, { people = it }, R.string.calc_stock_people, Modifier.weight(1f))
        NumField(days, { days = it }, R.string.calc_stock_days, Modifier.weight(1f))
    }
    ToggleRow(R.string.calc_stock_hot, hot) { hot = it }
    val s = people.toIntOrNull()?.let { p -> days.toIntOrNull()?.let { d -> SurvivalCalc.stock(p, d, hot) } }
    InfoCard {
        if (s == null) Text(stringResource(R.string.calc_invalid), color = Amber)
        else {
            LabelValue(stringResource(R.string.calc_stock_water), stringResource(R.string.calc_stock_water_v, fmt(s.waterL), Math.ceil(s.waterL / 2).toInt()))
            LabelValue(stringResource(R.string.calc_stock_food), stringResource(R.string.calc_stock_food_v, s.kcal, Math.ceil(s.kcal / 250.0).toInt()))
        }
    }
}

@Composable
private fun FalloutCalc() {
    var rate by rememberSaveable { mutableStateOf("") }
    var hours by rememberSaveable { mutableStateOf("1") }
    var target by rememberSaveable { mutableStateOf("") }
    SectionTitle(stringResource(R.string.calc_tab_fallout))
    NumField(rate, { rate = it }, R.string.calc_fallout_rate)
    NumField(hours, { hours = it }, R.string.calc_fallout_hours)
    val r = SurvivalCalc.parse(rate)
    val h = SurvivalCalc.parse(hours)
    InfoCard {
        if (r == null || h == null || h <= 0) Text(stringResource(R.string.calc_fallout_need), color = Amber)
        else {
            listOf(7.0, 49.0, 24.0 * 14).forEach { at ->
                if (at > h) {
                    val v = SurvivalCalc.falloutRate(r, h, at)!!
                    LabelValue(stringResource(R.string.calc_fallout_at, fmtHours(at)), fmt(v, 3))
                }
            }
            SurvivalCalc.falloutDose(r, h, h, h + 24)?.let {
                LabelValue(stringResource(R.string.calc_fallout_dose24), fmt(it, 2))
            }
        }
    }
    NumField(target, { target = it }, R.string.calc_fallout_target)
    val t = SurvivalCalc.parse(target)
    if (r != null && h != null && h > 0 && t != null && t > 0) {
        val until = SurvivalCalc.falloutHoursUntil(r, h, t)!!
        InfoCard {
            BigResult(stringResource(R.string.calc_fallout_until, fmtHours(until)))
            Text(stringResource(R.string.calc_fallout_until_wait, fmtHours((until - h).coerceAtLeast(0.0))), fontSize = 13.sp)
        }
    }
}

@Composable
private fun fmtHours(h: Double): String =
    if (h >= 48) stringResource(R.string.calc_days_fmt, fmt(h / 24)) else stringResource(R.string.calc_hours_fmt, fmt(h))

@Composable
private fun FeelCalc() {
    var temp by rememberSaveable { mutableStateOf("") }
    var wind by rememberSaveable { mutableStateOf("") }
    var rh by rememberSaveable { mutableStateOf("") }
    SectionTitle(stringResource(R.string.calc_tab_feel))
    NumField(temp, { temp = it }, R.string.calc_feel_temp, signed = true)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumField(wind, { wind = it }, R.string.calc_feel_wind, Modifier.weight(1f))
        NumField(rh, { rh = it }, R.string.calc_feel_rh, Modifier.weight(1f))
    }
    val t = SurvivalCalc.parse(temp)
    val w = SurvivalCalc.parse(wind)
    val h = SurvivalCalc.parse(rh)
    if (t == null) {
        Text(stringResource(R.string.calc_feel_need), fontSize = 13.sp, color = Amber)
        return
    }
    val chill = w?.let { SurvivalCalc.windChill(t, it) }
    if (chill != null) {
        val risk = SurvivalCalc.coldRisk(chill)
        InfoCard {
            Text(stringResource(R.string.calc_feel_chill), fontWeight = FontWeight.Bold)
            BigResult("${fmt(chill)} °C", if (risk == SurvivalCalc.ColdRisk.LOW) MaterialTheme.colorScheme.onSurface else Sos)
            Text(stringResource(coldText(risk)), fontSize = 14.sp, color = if (risk == SurvivalCalc.ColdRisk.LOW) Moss else Sos)
        }
    } else if (t <= 10 && w == null) {
        Text(stringResource(R.string.calc_feel_need_wind), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    val heat = if (t >= 20 && h != null) SurvivalCalc.heatIndex(t, h) else null
    if (heat != null) {
        val risk = SurvivalCalc.heatRisk(heat)
        InfoCard {
            Text(stringResource(R.string.calc_feel_heat), fontWeight = FontWeight.Bold)
            BigResult("${fmt(heat)} °C", if (risk.ordinal >= SurvivalCalc.HeatRisk.DANGER.ordinal) Sos else MaterialTheme.colorScheme.onSurface)
            Text(stringResource(heatText(risk)), fontSize = 14.sp, color = if (risk == SurvivalCalc.HeatRisk.LOW) Moss else if (risk.ordinal >= 3) Sos else Amber)
        }
    } else if (t >= 20 && h == null) {
        Text(stringResource(R.string.calc_feel_need_rh), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (chill == null && heat == null && t > 10 && t < 20) {
        Text(stringResource(R.string.calc_feel_mild), fontSize = 13.sp)
    }
}

private fun coldText(r: SurvivalCalc.ColdRisk) = when (r) {
    SurvivalCalc.ColdRisk.LOW -> R.string.calc_cold_low
    SurvivalCalc.ColdRisk.FROSTBITE_30 -> R.string.calc_cold_30
    SurvivalCalc.ColdRisk.FROSTBITE_10 -> R.string.calc_cold_10
    SurvivalCalc.ColdRisk.FROSTBITE_5 -> R.string.calc_cold_5
    SurvivalCalc.ColdRisk.FROSTBITE_2 -> R.string.calc_cold_2
}

private fun heatText(r: SurvivalCalc.HeatRisk) = when (r) {
    SurvivalCalc.HeatRisk.LOW -> R.string.calc_heat_low
    SurvivalCalc.HeatRisk.CAUTION -> R.string.calc_heat_caution
    SurvivalCalc.HeatRisk.EXTREME_CAUTION -> R.string.calc_heat_xcaution
    SurvivalCalc.HeatRisk.DANGER -> R.string.calc_heat_danger
    SurvivalCalc.HeatRisk.EXTREME_DANGER -> R.string.calc_heat_xdanger
}
