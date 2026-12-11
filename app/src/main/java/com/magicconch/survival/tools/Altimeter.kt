package com.magicconch.survival.tools

import android.hardware.Sensor
import android.hardware.SensorManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.magicconch.survival.ui.Button
import androidx.compose.material3.MaterialTheme
import com.magicconch.survival.ui.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.Moss
import com.magicconch.survival.ui.Sos
import com.magicconch.survival.ui.TrackLocation
import com.magicconch.survival.ui.rememberLocGate
import kotlin.math.abs
import kotlin.math.pow

object Barometer {
    fun available(ctx: android.content.Context): Boolean =
        ctx.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_PRESSURE) != null

    /** 현재 기압 p(hPa)와 알려진 고도 h(m)에서 해면 기압(hPa)을 구한다. */
    fun seaLevel(p: Float, h: Double): Float = (p / (1.0 - h / 44330.0).pow(5.255)).toFloat()

    fun altitude(p0: Float, p: Float): Float = SensorManager.getAltitude(p0, p)

    /** 시간당 이만큼 이하로 떨어지면 급락(폭풍 전조)으로 본다. */
    const val FAST_FALL_PER_HOUR = -2f

    /** 최근 3시간 안에서 20분 이상 지난 가장 오래된 기록과 지금 기압을 비교한다. 기록이 모자라면 null. */
    fun trend(hist: List<Pair<Long, Float>>, now: Long, current: Float): PressureTrend? {
        if (current <= 0f) return null
        val ref = hist.firstOrNull { now - it.first <= 3 * 3600_000L && now - it.first >= 20 * 60_000L } ?: return null
        val hours = (now - ref.first) / 3_600_000f
        return PressureTrend(hours, current - ref.second, (current - ref.second) / hours)
    }
}

private const val KEY_P0 = "baro_p0"

@Composable
fun AltimeterScreen() {
    val ctx = LocalContext.current
    val app = LocalApp.current
    val gate = rememberLocGate()
    val granted by gate.granted
    TrackLocation("altimeter", 5_000L, enabled = granted)
    val fix by app.location.fix.collectAsStateWithLifecycle()

    val monitor = app.altimeter
    val pressure by monitor.pressure.collectAsStateWithLifecycle()
    val hist by monitor.history.collectAsStateWithLifecycle()
    val monitoring by monitor.enabled.collectAsStateWithLifecycle()
    var p0 by remember { mutableFloatStateOf(app.prefs.getString(KEY_P0)?.toFloatOrNull() ?: SensorManager.PRESSURE_STANDARD_ATMOSPHERE) }
    var calibrated by remember { mutableStateOf(app.prefs.getString(KEY_P0) != null) }
    var zeroAlt by remember { mutableStateOf<Float?>(null) }
    var manual by remember { mutableStateOf("") }
    // 화면이 열려 있는 동안 센서를 빠르게 듣는다. 기록은 모니터가 이어서 쌓는다.
    DisposableEffect(Unit) {
        monitor.hold("screen")
        onDispose { monitor.release("screen") }
    }

    fun calibrateTo(h: Double) {
        if (pressure <= 0f) return
        p0 = Barometer.seaLevel(pressure, h)
        calibrated = true
        app.prefs.putString(KEY_P0, p0.toString())
        zeroAlt = null
    }

    val alt = if (pressure > 0f) Barometer.altitude(p0, pressure) else null

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        com.magicconch.survival.ui.ToolTitle(stringResource(R.string.tool_altimeter))
        InfoCard {
            if (alt == null) Text(stringResource(R.string.tl_alt_measuring))
            else {
                Text(stringResource(R.string.rn_pressure_big, pressure), fontSize = 44.sp, fontWeight = FontWeight.ExtraBold)
                Text(stringResource(R.string.rn_altitude, alt), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(if (calibrated) R.string.tl_alt_calibrated else R.string.tl_alt_uncalibrated), fontSize = 12.sp,
                    color = if (calibrated) Moss else Amber)
                zeroAlt?.let { Text(stringResource(R.string.tl_alt_vs_zero, alt - it), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Amber) }
            }
        }

        // 화면이 길어 강우·날씨에 쓰는 것(예측, 기온·습도, 기압 변화, 친구에게 보내기, 백그라운드 모니터링)을 한 묶음으로 모으고 접을 수 있게 한다.
        var rainOpen by rememberSaveable { mutableStateOf(true) }
        SectionHeader(stringResource(R.string.alt_sec_rain), rainOpen) { rainOpen = !rainOpen }
        if (rainOpen) {
        RainForecastCards(monitor)

        // 기압 변화(날씨 경고)
        InfoCard {
            Text(stringResource(R.string.tl_alt_trend_title), fontWeight = FontWeight.Bold)
            val trend = Barometer.trend(hist, System.currentTimeMillis(), pressure)
            if (trend == null) Text(stringResource(R.string.tl_alt_trend_wait), fontSize = 13.sp)
            else {
                val rate = trend.rate // hPa/h
                Text(stringResource(R.string.tl_alt_trend_summary, trend.hours, trend.delta, rate), fontSize = 14.sp)
                val msg = when {
                    rate <= -2f -> stringResource(R.string.tl_alt_w_fast) to Sos
                    rate <= -1f -> stringResource(R.string.tl_alt_w_falling) to Amber
                    rate >= 1f -> stringResource(R.string.tl_alt_w_rising) to Moss
                    else -> stringResource(R.string.tl_alt_w_stable) to MaterialTheme.colorScheme.onSurface
                }
                Text(msg.first, fontSize = 14.sp, color = msg.second, fontWeight = FontWeight.SemiBold)
            }
            if (hist.size >= 2) {
                // 기압 표본마다 다시 그려지므로, 기록이 바뀔 때만 최저·최고를 다시 찾는다.
                val (lo, hi) = remember(hist) { hist.minOf { it.second } to hist.maxOf { it.second } }
                val color = MaterialTheme.colorScheme.primary
                Canvas(Modifier.fillMaxWidth().height(80.dp)) {
                    val span = (hi - lo).coerceAtLeast(0.5f)
                    val t0 = hist.first().first
                    val tn = (hist.last().first - t0).coerceAtLeast(1L)
                    val path = Path()
                    hist.forEachIndexed { i, (t, v) ->
                        val x = size.width * (t - t0) / tn
                        val y = size.height * (1f - (v - lo) / span)
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, color, style = Stroke(width = 4f))
                }
                // 그래프의 어느 쪽이 언제 잰 값인지 알 수 있게 처음·가운데·끝의 시각을 붙인다.
                val t0 = hist.first().first
                val t1 = hist.last().first
                Row(Modifier.fillMaxWidth()) {
                    val fmt = remember { java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()) }
                    val label = { t: Long -> fmt.format(java.util.Date(t)) }
                    Text(label(t0), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(label(t0 + (t1 - t0) / 2), Modifier.weight(1f), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    Text(label(t1), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    stringResource(R.string.alt_graph_span, (t1 - t0) / 3_600_000f, ((System.currentTimeMillis() - t1) / 60_000L).coerceAtLeast(0L).toInt()),
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        InfoCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.tl_alt_mon_title), fontWeight = FontWeight.Bold)
                }
                Switch(checked = monitoring, onCheckedChange = { monitor.setEnabled(it) }, enabled = monitor.available)
            }
        }
        }

        var altOpen by rememberSaveable { mutableStateOf(true) }
        SectionHeader(stringResource(R.string.alt_sec_altitude), altOpen) { altOpen = !altOpen }
        if (altOpen) {

        // 경로 기록과 이어진 오르내림·지면 기준 높이.
        com.magicconch.survival.ui.VerticalCard(canRecord = granted)

        InfoCard {
            Text(stringResource(R.string.tl_alt_calib_title), fontWeight = FontWeight.Bold)
            val gps = fix
            Button(onClick = { gps?.let { calibrateTo(it.alt) } }, enabled = gps != null && pressure > 0f, modifier = Modifier.fillMaxWidth()) {
                Text(if (gps != null) stringResource(R.string.tl_alt_calib_gps, gps.alt) else if (!granted) stringResource(R.string.tl_alt_need_loc) else stringResource(R.string.tl_alt_gps_searching))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = manual, onValueChange = { manual = it.filter { c -> c.isDigit() || c == '.' || c == '-' }.take(7) }, singleLine = true,
                    modifier = Modifier.weight(1f), label = { Text(stringResource(R.string.tl_alt_known)) })
                OutlinedButton(onClick = { manual.toDoubleOrNull()?.let { calibrateTo(it) } }, enabled = manual.toDoubleOrNull() != null && pressure > 0f) { Text(stringResource(R.string.tl_alt_calib_btn)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { alt?.let { zeroAlt = it } }) { Text(stringResource(R.string.tl_alt_set_zero)) }
                OutlinedButton(onClick = { zeroAlt = null }, enabled = zeroAlt != null) { Text(stringResource(R.string.tl_alt_clear_zero)) }
            }
            Text(stringResource(R.string.tl_alt_gps_warn), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        }
        if (abs(p0 - SensorManager.PRESSURE_STANDARD_ATMOSPHERE) > 0.01f) {
            Text(stringResource(R.string.tl_alt_sea_level, p0), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** 접고 펼 수 있는 묶음의 머리글. */
@Composable
private fun SectionHeader(title: String, open: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onToggle).padding(top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, tint = MaterialTheme.colorScheme.primary)
    }
}
