package com.magicconch.survival.tools

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.i18n.localized
import com.magicconch.survival.mesh.RoomKind
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.Moss
import com.magicconch.survival.ui.OutlinedButton
import com.magicconch.survival.ui.Sos
import java.util.Calendar
import kotlin.math.roundToInt

/** 강우 예측을 글로 옮긴다. 알림과 친구에게 보내는 메시지가 함께 쓴다. */
object RainText {
    fun levelRes(level: RainLevel): Int = when (level) {
        RainLevel.LOW -> R.string.rn_level_low
        RainLevel.POSSIBLE -> R.string.rn_level_possible
        RainLevel.LIKELY -> R.string.rn_level_likely
    }

    fun window(loc: Context, w: RainWindow): String =
        if (w.fromH == 0) loc.getString(R.string.rn_window_first, w.toH) else loc.getString(R.string.rn_window, w.fromH, w.toH)

    /** "1시간 안 12% · 1–3시간 뒤 25% · …" */
    fun summary(ctx: Context, o: RainOutlook): String {
        val loc = ctx.localized()
        return o.windows.joinToString(" · ") { "${window(loc, it)} ${(it.p * 100).roundToInt()}%" }
    }

    fun message(ctx: Context, o: RainOutlook): String {
        val loc = ctx.localized()
        val cal = Calendar.getInstance().apply { timeInMillis = o.at }
        val time = "%02d:%02d".format(cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
        return loc.getString(R.string.rn_share_head, time) + "\n" + loc.getString(levelRes(o.level)) + "\n" + summary(ctx, o)
    }
}

/** 끊기지 않고 이어진 최근 기록의 길이(분). 40분 넘게 빈 곳에서 끊는다. */
private fun continuousMinutes(hist: List<Pair<Long, Float>>, now: Long): Int {
    var start = now
    for (i in hist.indices.reversed()) {
        if (start - hist[i].first > 40 * 60_000L) break
        start = hist[i].first
    }
    return ((now - start) / 60_000L).toInt()
}

@Composable
fun RainForecastCards(monitor: AltimeterMonitor) {
    val on by monitor.rainMode.collectAsStateWithLifecycle()
    val outlook by monitor.outlook.collectAsStateWithLifecycle()
    val hist by monitor.history.collectAsStateWithLifecycle()

    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.rn_title), fontWeight = FontWeight.Bold)
            }
            Switch(checked = on, onCheckedChange = { monitor.setRainMode(it) }, enabled = monitor.available)
        }
        if (on) {
            val o = outlook
            if (o == null) {
                Text(stringResource(R.string.rn_collecting, continuousMinutes(hist, System.currentTimeMillis()).coerceAtMost(59)), fontSize = 13.sp)
            } else {
                val level = o.level
                Text(stringResource(RainText.levelRes(level)), fontSize = 18.sp, fontWeight = FontWeight.Bold,
                    color = when (level) { RainLevel.LIKELY -> Sos; RainLevel.POSSIBLE -> Amber; RainLevel.LOW -> Moss })
                val loc = androidx.compose.ui.platform.LocalContext.current
                o.windows.forEach { w ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(RainText.window(loc, w), fontSize = 13.sp, modifier = Modifier.width(92.dp))
                        LinearProgressIndicator(
                            progress = { w.p },
                            modifier = Modifier.weight(1f).height(8.dp),
                            color = if (w.p >= RainForecast.LIKELY_P) Sos else if (w.p >= RainForecast.POSSIBLE_P) Amber else MaterialTheme.colorScheme.primary,
                        )
                        Column(horizontalAlignment = Alignment.End, modifier = Modifier.width(72.dp)) {
                            Text("${(w.p * 100).roundToInt()}%", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Text(stringResource(R.string.rn_row_usual, (w.base * 100).roundToInt()), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Text(stringResource(if (o.humid) R.string.rn_basis_ph else R.string.rn_basis_p, o.historyHours), fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!o.humid) Text(stringResource(R.string.rn_weak), fontSize = 12.sp, color = Amber)
                if (o.historyHours < 6) Text(stringResource(R.string.rn_more_hist), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (o.moved) Text(stringResource(R.string.rn_moved), fontSize = 12.sp, color = Amber)
            }
            Text(stringResource(R.string.rn_disclaimer), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (on) {
        AmbientCard(monitor)
        RainShareCard(monitor, ready = outlook != null)
    }
}

@Composable
private fun AmbientCard(monitor: AltimeterMonitor) {
    val ambient by monitor.ambient.collectAsStateWithLifecycle()
    val autoPref by monitor.ambientAuto.collectAsStateWithLifecycle()
    val auto = monitor.hasAmbientSensor && autoPref
    // 예측이 새로 나올 때마다 다시 그려져 "몇 분 전"과 만료가 따라온다.
    val tick by monitor.outlook.collectAsStateWithLifecycle()
    val now = tick?.at?.coerceAtLeast(System.currentTimeMillis()) ?: System.currentTimeMillis()
    var temp by remember { mutableStateOf("") }
    var hum by remember { mutableStateOf("") }
    // 자동 기입 중에는 칸에 센서 값을 채워 둔다. 사용자가 고치기 시작하면 더는 덮어쓰지 않는다.
    var edited by remember { mutableStateOf(false) }
    val used = RainForecast.usable(ambient, now)
    LaunchedEffect(auto, used?.at) {
        if (auto && !edited && used != null) {
            temp = "%.1f".format(java.util.Locale.US, used.tempC)
            hum = "%.0f".format(java.util.Locale.US, used.rh)
        }
    }
    InfoCard {
        Text(stringResource(R.string.rn_ambient_title), fontWeight = FontWeight.Bold)
        if (monitor.hasAmbientSensor) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.rn_ambient_auto), Modifier.weight(1f), fontSize = 14.sp)
                Switch(checked = auto, onCheckedChange = { on -> edited = false; monitor.setAmbientAuto(on) })
            }
            if (auto && used == null) Text(stringResource(R.string.tl_alt_measuring), fontSize = 13.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = temp, onValueChange = { edited = true; temp = it.filter { c -> c.isDigit() || c == '.' || c == '-' }.take(5) }, singleLine = true,
                modifier = Modifier.weight(1f), label = { Text(stringResource(R.string.rn_temp)) })
            OutlinedTextField(value = hum, onValueChange = { edited = true; hum = it.filter { c -> c.isDigit() || c == '.' }.take(4) }, singleLine = true,
                modifier = Modifier.weight(1f), label = { Text(stringResource(R.string.rn_hum)) })
            val t = temp.toFloatOrNull()?.takeIf { it in -40f..55f }
            val h = hum.toFloatOrNull()?.takeIf { it in 1f..100f }
            OutlinedButton(onClick = { if (t != null && h != null) { monitor.setManualAmbient(t, h); edited = false } }, enabled = t != null && h != null && (edited || !auto)) {
                Text(stringResource(R.string.rn_apply))
            }
        }
        if (used != null) {
            Text(
                if (used.manual) stringResource(R.string.rn_ambient_used, used.tempC, used.rh, ((now - used.at) / 60_000L).toInt())
                else stringResource(R.string.rn_ambient_sensor, used.tempC, used.rh),
                fontSize = 12.sp, color = Moss,
            )
        } else if (ambient != null && !auto) Text(stringResource(R.string.rn_ambient_expired), fontSize = 12.sp, color = Amber)
    }
}

@Composable
private fun RainShareCard(monitor: AltimeterMonitor, ready: Boolean) {
    val app = LocalApp.current
    val rooms by app.mesh.rooms.collectAsStateWithLifecycle()
    val selected by monitor.shareRooms.collectAsStateWithLifecycle()
    var sent by remember { mutableStateOf<Int?>(null) }
    val friends = rooms.map { it.room }.filter { (it.kind == RoomKind.DM || it.kind == RoomKind.GROUP) && it.canPost }
    InfoCard {
        Text(stringResource(R.string.rn_share_title), fontWeight = FontWeight.Bold)
        if (friends.isEmpty()) {
            Text(stringResource(R.string.rn_share_none), fontSize = 13.sp)
            return@InfoCard
        }
        friends.forEach { room ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(room.id in selected, onCheckedChange = { on -> monitor.setShareRooms(if (on) selected + room.id else selected - room.id) })
                Text(room.displayName)
            }
        }
        val chosen = friends.count { it.id in selected }
        OutlinedButton(onClick = { sent = monitor.shareNow() }, enabled = ready && chosen > 0, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.rn_share_now))
        }
        sent?.let { Text(stringResource(R.string.rn_share_sent, it), fontSize = 12.sp, color = Moss) }
    }
}
