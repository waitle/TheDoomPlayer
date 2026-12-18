package com.magicconch.survival.tools

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.beacon.BatteryUse
import com.magicconch.survival.power.BatteryTarget
import com.magicconch.survival.power.PowerCost
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.Moss
import com.magicconch.survival.ui.Sos
import java.text.DateFormat
import java.util.Date

/**
 * 기능이 켜져 있는 동안 더 드는 전력(화면 자체는 빼고)의 대략적인 단계.
 * 공개된 부품별 전력(power_profile·측정 자료)으로 나눈 것으로, 0.1 W 와 0.5 W 를 경계로 한다.
 */
private enum class Level(val dots: Int, val color: Color, @StringRes val label: Int, @StringRes val range: Int) {
    LOW(1, Moss, R.string.opt_level_low, R.string.opt_legend_low),
    MID(2, Amber, R.string.opt_level_mid, R.string.opt_legend_mid),
    HIGH(3, Sos, R.string.opt_level_high, R.string.opt_legend_high),
}

/** 한 기능이 쓰는 센서와 모드, 켜져 있는 동안 더 드는 전력([PowerCost] 의 고정 어림값). [detail] 은 한 줄에 부품 하나씩 적는다. 괄호 안은 절전 모드일 때다. */
private class SensorRow(@StringRes val name: Int, @StringRes val detail: Int, val mw: Int) {
    val level = when {
        mw < 100 -> Level.LOW
        mw < 500 -> Level.MID
        else -> Level.HIGH
    }
}

/**
 * 코드의 실제 설정에서 옮긴 표. 바꾸는 곳: 위치 주기는 각 화면의 TrackLocation 과 [com.magicconch.survival.power.PowerPolicy],
 * 블루투스 모드는 BeaconManager·BleTransport·RadarManager·WalkieBleTransport·WalkieEngine, 센서 속도는 각 도구 화면과
 * AltimeterMonitor·SafetyService. 마지막으로 코드와 대조한 날: 2026-11-13.
 */
private val ROWS = listOf(
    SensorRow(R.string.opt_f_map, R.string.opt_d_map, PowerCost.MAP),
    SensorRow(R.string.opt_f_locate, R.string.opt_d_locate, PowerCost.LOCATE),
    SensorRow(R.string.opt_f_compass, R.string.opt_d_compass, PowerCost.COMPASS),
    SensorRow(R.string.opt_f_altimeter, R.string.opt_d_altimeter, PowerCost.ALTIMETER),
    SensorRow(R.string.opt_f_track, R.string.opt_d_track, PowerCost.TRACK),
    SensorRow(R.string.opt_f_diary, R.string.opt_d_diary, PowerCost.DIARY),
    SensorRow(R.string.opt_f_beacon_tx, R.string.opt_d_beacon_tx, PowerCost.BEACON_TX_SOS),
    SensorRow(R.string.opt_f_beacon_rx, R.string.opt_d_beacon_rx, PowerCost.BEACON_RX),
    SensorRow(R.string.opt_f_finder, R.string.opt_d_finder, PowerCost.FINDER),
    SensorRow(R.string.opt_f_radar, R.string.opt_d_radar, PowerCost.RADAR),
    SensorRow(R.string.opt_f_mesh, R.string.opt_d_mesh, PowerCost.MESH),
    SensorRow(R.string.opt_f_walkie, R.string.opt_d_walkie, PowerCost.WALKIE),
    SensorRow(R.string.opt_f_radio, R.string.opt_d_radio, PowerCost.RADIO),
    SensorRow(R.string.opt_f_transfer, R.string.opt_d_transfer, PowerCost.TRANSFER),
    SensorRow(R.string.opt_f_ai, R.string.opt_d_ai, PowerCost.AI),
    SensorRow(R.string.tool_games, R.string.opt_d_games, PowerCost.GAMES),
    SensorRow(R.string.opt_f_sos_torch, R.string.opt_d_sos_torch, PowerCost.SOS_TORCH),
    SensorRow(R.string.opt_f_sos_screen, R.string.opt_d_sos_screen, PowerCost.SOS_SCREEN),
    SensorRow(R.string.opt_f_sos_siren, R.string.opt_d_sos_siren, PowerCost.SOS_SIREN),
    SensorRow(R.string.opt_f_morse_rx, R.string.opt_d_morse_rx, PowerCost.MORSE_RX),
    SensorRow(R.string.opt_f_cpr, R.string.opt_d_cpr, PowerCost.CPR),
    SensorRow(R.string.tool_pulse, R.string.opt_d_pulse, PowerCost.PULSE),
    SensorRow(R.string.tool_checkin, R.string.opt_d_checkin, PowerCost.CHECKIN),
    SensorRow(R.string.tool_readiness, R.string.opt_d_readiness, PowerCost.READINESS),
)

/** 기능마다 어떤 센서를 어떤 모드로 쓰는지와 전력 단계를 한 표로 보여 주는 도구. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppOptimizeScreen() {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        com.magicconch.survival.ui.ToolTitle(stringResource(R.string.tool_optimize))
        BatteryTargetCard()
        BatteryUsageCard()
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Level.entries.forEach { l ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Dots(l)
                    Column {
                        Text(stringResource(l.label), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(l.range), fontSize = 11.sp, color = muted)
                    }
                }
            }
        }
        Text(
            stringResource(R.string.opt_baseline_note, PowerCost.amount(PowerCost.BASELINE_MW)),
            fontSize = 12.sp, lineHeight = 16.sp, color = muted,
        )
        InfoCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.opt_col_feature), Modifier.weight(0.3f), fontSize = 12.sp, color = muted, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.opt_col_sensor), Modifier.weight(0.7f).padding(start = 8.dp), fontSize = 12.sp, color = muted, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.opt_col_power), Modifier.width(POWER_COL).padding(start = 8.dp), fontSize = 12.sp, color = muted, fontWeight = FontWeight.Bold)
            }
            ROWS.forEach { r ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                Row(Modifier.fillMaxWidth()) {
                    Text(stringResource(r.name), Modifier.weight(0.3f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(r.detail), Modifier.weight(0.7f).padding(start = 8.dp), fontSize = 12.sp, lineHeight = 16.sp)
                    val amount = "+" + PowerCost.amount(r.mw)
                    val pct = "+" + PowerCost.percent(r.mw) + "%"
                    val label = stringResource(r.level.label) + ", " + amount + ", " + pct
                    Column(Modifier.width(POWER_COL).padding(start = 8.dp, top = 3.dp).clearAndSetSemantics { contentDescription = label }) {
                        Dots(r.level)
                        Text(amount, Modifier.padding(top = 3.dp), fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(pct, fontSize = 11.sp, lineHeight = 14.sp, color = muted, maxLines = 1)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BatteryTargetCard() {
    val app = LocalApp.current
    val power = app.power
    val budget by power.budget.collectAsStateWithLifecycle()
    val state by app.battery.state.collectAsStateWithLifecycle()
    val current = budget
    InfoCard {
        Text(stringResource(R.string.power_target), fontWeight = FontWeight.SemiBold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (hours in listOf(null) + BatteryTarget.choices) {
                FilterChip(
                    selected = current?.target?.hours == hours,
                    onClick = { power.setTarget(hours) },
                    label = { Text(if (hours == null) stringResource(R.string.ui_off) else stringResource(R.string.ci_hours, hours)) },
                )
            }
        }
        Text(stringResource(R.string.power_target_hint), style = MaterialTheme.typography.bodySmall)
        if (current != null) {
            val until = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(current.target.until))
            val allowance = current.percentPerHour
            if (allowance != null) {
                Text(stringResource(R.string.power_target_budget, until, minOf(100.0, allowance)))
            }
            val status = when {
                state.charging -> R.string.power_target_charging
                state.normalMinutes == null -> R.string.power_target_learning
                current.save -> R.string.power_target_saving
                else -> R.string.power_target_on_track
            }
            Text(stringResource(status), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun BatteryUsageCard() {
    val battery = LocalApp.current.battery
    val state by battery.state.collectAsStateWithLifecycle()
    val estimates by battery.usage.collectAsStateWithLifecycle()
    InfoCard {
        Text(stringResource(R.string.battery_profile_title), fontWeight = FontWeight.SemiBold)
        if (state.charging) Text(stringResource(R.string.battery_profile_charging), style = MaterialTheme.typography.bodySmall)
        BatteryUse.entries.forEach { mode ->
            val label = stringResource(when (mode) {
                BatteryUse.SCREEN_ON -> R.string.battery_profile_screen_on
                BatteryUse.SCREEN_OFF -> R.string.battery_profile_screen_off
                BatteryUse.SAVER -> R.string.battery_profile_saver
            })
            val estimate = estimates[mode]
            Text(
                when {
                    estimate == null -> stringResource(R.string.battery_profile_learning, label)
                    else -> stringResource(R.string.battery_profile_estimate, label, estimate.minutes / 60, estimate.minutes % 60, estimate.samples)
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

private val POWER_COL = 68.dp

/** 채운 점 개수로 단계를 보인다. 색만으로 구분하지 않도록 개수도 다르다. */
@Composable
private fun Dots(level: Level) {
    val off = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(3) { i -> Box(Modifier.size(8.dp).background(if (i < level.dots) level.color else off, CircleShape)) }
    }
}
