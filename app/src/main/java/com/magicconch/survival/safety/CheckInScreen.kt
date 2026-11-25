package com.magicconch.survival.safety

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import com.magicconch.survival.ui.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import com.magicconch.survival.ui.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.location.Geo
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.Moss
import com.magicconch.survival.ui.Sos
import com.magicconch.survival.ui.rememberBeaconPermissionRunner
import com.magicconch.survival.ui.toast
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

private val PRESET_MINUTES = listOf(30, 60, 120, 180, 360, 720, 1440)

@Composable
private fun durationLabel(minutes: Int): String =
    if (minutes % 60 == 0) stringResource(R.string.ci_hours, minutes / 60) else stringResource(R.string.ci_minutes, minutes)

private fun countdown(ms: Long): String {
    val s = (ms.coerceAtLeast(0L) / 1000).toInt()
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
}

@Composable
fun CheckInScreen(onOpenBeacon: () -> Unit) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val mgr = app.checkIn
    val state by mgr.state.collectAsStateWithLifecycle()
    val btOn by app.beacon.btOn.collectAsStateWithLifecycle()
    val now = com.magicconch.survival.ui.rememberNow(1_000L)
    val runTx = rememberBeaconPermissionRunner(needLocation = true)
    val time = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    val startFailed = stringResource(R.string.ci_start_failed)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        com.magicconch.survival.ui.ToolTitle(stringResource(R.string.tool_checkin))

        when (state.phase) {
            CheckInPhase.OFF -> {
                var minutes by remember { mutableIntStateOf(mgr.lastMinutes.coerceIn(CheckInLogic.MIN_MINUTES, CheckInLogic.MAX_MINUTES)) }
                var custom by remember { mutableStateOf("") }
                var impact by remember { mutableStateOf(false) }
                InfoCard {
                    Text(stringResource(R.string.ci_no_call), fontSize = 13.sp, color = Amber, fontWeight = FontWeight.SemiBold)
                }
                Text(stringResource(R.string.ci_back_in), fontWeight = FontWeight.Bold)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PRESET_MINUTES.forEach { m ->
                        FilterChip(selected = custom.isEmpty() && minutes == m, onClick = { minutes = m; custom = "" }, label = { Text(durationLabel(m)) })
                    }
                }
                OutlinedTextField(
                    custom, { v -> custom = v.filter { it.isDigit() }.take(4); custom.toIntOrNull()?.let { minutes = it.coerceIn(CheckInLogic.MIN_MINUTES, CheckInLogic.MAX_MINUTES) } },
                    label = { Text(stringResource(R.string.ci_custom_minutes)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(R.string.ci_due_preview, time.format(Date(now + minutes * 60_000L))), fontSize = 15.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.ci_impact))
                    }
                    Switch(checked = impact, onCheckedChange = { impact = it })
                }
                if (!btOn) Text(stringResource(R.string.ci_bt_off), color = Sos, fontSize = 13.sp)
                Button(onClick = {
                    runTx {
                        mgr.lastMinutes = minutes
                        mgr.arm(minutes, impact)
                        if (!SafetyService.sync(ctx)) { mgr.confirm(); ctx.toast(startFailed) }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ci_start), fontSize = 17.sp, modifier = Modifier.padding(6.dp)) }
            }

            CheckInPhase.ARMED -> {
                InfoCard {
                    Text(stringResource(R.string.ci_armed_title, time.format(Date(state.dueAt))), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Moss)
                    Text(countdown(state.dueAt - now), fontSize = 44.sp, fontWeight = FontWeight.ExtraBold)
                    Text(stringResource(if (state.impactWatch) R.string.ci_armed_text_impact else R.string.ci_armed_text), fontSize = 14.sp)
                }
                PositionReport(mgr, afterDue = false)
                SafeButton(stringResource(R.string.ci_im_safe_end)) { SafetyService.confirm(app) }
                ExtendRow { mgr.extend(it); SafetyService.sync(ctx) }
                if (!btOn) Text(stringResource(R.string.ci_bt_off), color = Sos, fontSize = 13.sp)
            }

            CheckInPhase.ALERTING -> {
                InfoCard(container = Color(0x33E53935)) {
                    Text(stringResource(if (state.cause == CheckInCause.IMPACT) R.string.ci_notif_alert_impact else R.string.ci_notif_alert_due),
                        fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Sos)
                    Text(countdown(state.graceUntil - now), fontSize = 56.sp, fontWeight = FontWeight.ExtraBold)
                    Text(stringResource(R.string.ci_alert_text), fontSize = 15.sp)
                }
                PositionReport(mgr, afterDue = true)
                SafeButton(stringResource(R.string.ci_im_safe)) { SafetyService.confirm(app) }
                ExtendRow { mgr.extend(it); SafetyService.sync(ctx) }
            }

            CheckInPhase.ESCALATED -> {
                InfoCard(container = Color(0x33E53935)) {
                    Text(stringResource(R.string.ci_notif_escalated), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Sos)
                    Text(stringResource(R.string.ci_escalated_text), fontSize = 15.sp)
                }
                PositionReport(mgr, afterDue = true)
                SafeButton(stringResource(R.string.ci_im_safe_stop_sos)) { SafetyService.confirm(app) }
                OutlinedButton(onClick = onOpenBeacon, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ci_open_beacon)) }
            }
        }
    }
}

@Composable
private fun SafeButton(label: String, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Moss, contentColor = Color.White)) {
        Text(label, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(10.dp))
    }
}

@Composable
private fun ExtendRow(onExtend: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(30, 60, 120).forEach { m ->
            TextButton(onClick = { onExtend(m) }) { Text("+" + durationLabel(m)) }
        }
    }
}

private fun pointText(p: CheckInPoint): String =
    Geo.formatCoord(p.lat, p.lon, false) + if (p.accuracy > 0f) " ±${p.accuracy.toInt()} m" else ""

/**
 * 출발 위치와, 귀환 시각이 지난 뒤 잡은 위치·둘 사이 거리를 보여 준다.
 * 위치는 서비스가 잡아 저장하므로 화면은 읽기만 한다.
 */
@Composable
private fun PositionReport(mgr: CheckInManager, afterDue: Boolean) {
    val start by mgr.startPoint.collectAsStateWithLifecycle()
    val end by mgr.endPoint.collectAsStateWithLifecycle()
    val waiting = stringResource(R.string.ci_point_locating)
    InfoCard {
        Text(stringResource(R.string.ci_start_point, start?.let(::pointText) ?: waiting), fontSize = 14.sp)
        if (start?.stale == true) Text(stringResource(R.string.ci_point_stale), fontSize = 12.sp, color = Amber)
        if (afterDue) {
            Text(stringResource(R.string.ci_now_point, end?.let(::pointText) ?: waiting), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            if (end?.stale == true) Text(stringResource(R.string.ci_point_stale), fontSize = 12.sp, color = Amber)
            CheckInGeo.distanceM(start, end)?.let { d ->
                Text(stringResource(R.string.ci_distance_from_start, Geo.formatDistance(d)), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Sos)
            }
        }
    }
}
