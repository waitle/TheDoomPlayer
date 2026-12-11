package com.magicconch.survival.ui

import androidx.compose.ui.graphics.luminance

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SettingsInputAntenna
import com.magicconch.survival.ui.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.magicconch.survival.ui.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.beacon.BeaconCodec
import com.magicconch.survival.beacon.BeaconManager
import com.magicconch.survival.beacon.BeaconService
import com.magicconch.survival.beacon.BeaconType
import com.magicconch.survival.beacon.Sighting
import com.magicconch.survival.tools.MedicalCard
import com.magicconch.survival.tools.MedicalLogic
import com.magicconch.survival.tools.medicalLabels
import com.magicconch.survival.location.Geo
import com.magicconch.survival.ranging.UwbSupport
import kotlinx.coroutines.delay

val SafeGreen = Color(0xFF43A047)
val LocationBlue = Color(0xFF1E88E5)

fun beaconPermissions(): Array<String> = buildList {
    addAll(BeaconManager.permissions())
    add(Manifest.permission.ACCESS_FINE_LOCATION) // 비콘에 내 위치를 싣는다.
    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
}.distinct().toTypedArray()

/** 화면이 보이는 동안 주변 비콘을 받는다(권한이 있을 때). */
@Composable
fun BeaconListenWhileVisible() {
    val app = LocalApp.current
    LifecycleResumeEffect(Unit) {
        app.beacon.setUiActive(true)
        onPauseOrDispose { app.beacon.setUiActive(false) }
    }
}

/**
 * 권한을 받은 뒤 [action]을 실행하는 함수를 돌려준다. 필수 권한이 거절되면 실행하지 않는다.
 * [needLocation]이면 블루투스 권한이 있어도 위치 권한을 먼저 묻는다. 서비스가 위치를 쓸 수 있는지는 시작할 때 정해지기 때문이다.
 * 위치 권한만 거절되면 위치 없이 실행한다.
 */
@Composable
fun rememberBeaconPermissionRunner(needLocation: Boolean = false): (() -> Unit) -> Unit {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val res = LocalResources.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val ok = app.beacon.hasBlePermission()
        val act = pending
        pending = null
        if (ok) {
            app.location.reapply()
            act?.invoke()
        } else ctx.toast(res.getString(R.string.wk_beacon_perm_needed))
    }
    return { action ->
        // 지원 기기의 SOS는 찾는 사람의 정밀 측정에 응하므로 SOS를 켤 수 있는 길에서 함께 묻는다.
        val uwb = if (needLocation) UwbSupport.missingPermission(ctx) else null
        if (app.beacon.hasBlePermission() && (!needLocation || app.location.hasPermission()) && uwb == null) action() else {
            pending = action
            launcher.launch(beaconPermissions() + listOfNotNull(uwb))
        }
    }
}

@Composable
fun BeaconScreen(onFind: (String) -> Unit = {}) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val gate = rememberLocGate()
    val granted by gate.granted
    val tx by app.beacon.tx.collectAsStateWithLifecycle()
    // 보내는 동안의 GPS는 BeaconManager가 주기적으로만 켠다. 이 화면이 그 절약을 깨지 않게 한다.
    TrackLocation("beacon_ui", 5_000L, enabled = granted && tx == null)
    BeaconListenWhileVisible()
    // 보내는 중에 위치를 허용하면 서비스를 다시 올려야 화면을 꺼도 GPS를 쓸 수 있다.
    var hadLocation by remember { mutableStateOf(granted) }
    LaunchedEffect(granted) {
        if (granted && !hadLocation) tx?.let { BeaconService.start(ctx, it) }
        hadLocation = granted
    }

    val problem by app.beacon.problem.collectAsStateWithLifecycle()
    val sightings by app.beacon.sightings.collectAsStateWithLifecycle()
    val fix by app.location.fix.collectAsStateWithLifecycle()
    val battery by app.battery.state.collectAsStateWithLifecycle()
    val run = rememberBeaconPermissionRunner()
    val runTx = rememberBeaconPermissionRunner(needLocation = true)
    val now = rememberNow(15_000L)

    fun toggle(type: BeaconType) {
        if (tx == type) { BeaconService.stop(ctx); return }
        runTx { BeaconService.start(ctx, type) }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        com.magicconch.survival.ui.ToolTitle(stringResource(R.string.wk_beacon_title))

        BeaconButton(stringResource(R.string.wk_beacon_safe_title), tx == BeaconType.SAFE, SafeGreen) { toggle(BeaconType.SAFE) }
        BeaconButton(stringResource(R.string.wk_beacon_sos_title), tx == BeaconType.SOS, Sos) { toggle(BeaconType.SOS) }
        BeaconButton(stringResource(R.string.wk_beacon_location_title), tx == BeaconType.LOCATION, LocationBlue) { toggle(BeaconType.LOCATION) }

        // SOS 를 보낼 때 의료 정보 카드도 함께 보낼지. 카드가 비어 있으면 보낼 것이 없다는 것을 알려 준다.
        val medOn by app.beacon.medicalOnSos.collectAsStateWithLifecycle()
        val myCard by app.medical.card.collectAsStateWithLifecycle()
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.wk_beacon_med_title), fontWeight = FontWeight.Bold)
                Text(
                    stringResource(if (myCard.isEmpty) R.string.wk_beacon_med_empty else R.string.wk_beacon_med_note),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = medOn, onCheckedChange = { app.beacon.setMedicalOnSos(it) })
        }

        val btOn by app.beacon.btOn.collectAsStateWithLifecycle()
        // 블루투스가 꺼져 있으면 아무것도 나가지 않으므로 보내는 중이라고 하지 않고 그 원인을 제목으로 보인다. 켜면 저절로 이어 보낸다.
        val paused = tx != null && !btOn
        // 블루투스가 꺼진 것은 아래 안내가 알리고 바로 켜게 한다.
        BluetoothOffPrompt(stringResource(R.string.ci_bt_off))
        problem?.takeUnless { !btOn && it.res == R.string.wk_beacon_err_bt_off }?.let { Text(it.text(), fontSize = 13.sp, color = Sos) }
        if (tx != null) {
            InfoCard {
                val f = fix
                if (paused) Text(stringResource(R.string.wk_beacon_err_bt_off), fontWeight = FontWeight.Bold, color = Sos)
                else Text(stringResource(when (tx) {
                    BeaconType.SOS -> R.string.wk_beacon_sending_sos
                    BeaconType.LOCATION -> R.string.wk_beacon_sending_location
                    else -> R.string.wk_beacon_sending_safe
                }), fontWeight = FontWeight.Bold)
                if (!granted) {
                    Text(stringResource(R.string.wk_beacon_no_loc_perm), fontSize = 13.sp, color = Amber)
                    OutlinedButton(onClick = gate.request) { Text(stringResource(R.string.wk_beacon_allow_loc)) }
                } else if (f == null) Text(stringResource(R.string.wk_beacon_gps_wait), fontSize = 13.sp, color = Amber)
                else Text(stringResource(R.string.wk_beacon_sent_pos, Geo.formatCoord(f.lat, f.lon, app.prefs.coordDms)) + " · " + ageText(ctx, f.ageMs()), fontSize = 13.sp)
                val bt = battery.remainingText?.resolve(ctx)
                Text((if (battery.percent >= 0) stringResource(R.string.wk_beacon_battery_pct, battery.percent) else stringResource(R.string.wk_beacon_battery_unknown)) + (bt?.let { " · $it" } ?: ""), fontSize = 13.sp)
            }
        }

        SectionTitle(stringResource(R.string.wk_beacon_received_title))
        val listen by app.beacon.listen.collectAsStateWithLifecycle()
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { val on = !listen; app.beacon.listenEnabled = on; if (on) run { app.beacon.refreshScan() } }) {
                Text(stringResource(if (listen) R.string.wk_beacon_listen_on else R.string.wk_beacon_listen_off))
            }
        }
        if (!listen) Text(stringResource(R.string.wk_beacon_listen_off_note), fontSize = 13.sp)
        else if (!app.beacon.hasBlePermission()) {
            Text(stringResource(R.string.wk_beacon_no_bt_perm), fontSize = 13.sp, color = Amber)
            OutlinedButton(onClick = { run { app.beacon.refreshScan() } }) { Text(stringResource(R.string.wk_beacon_allow_perm)) }
        } else if (sightings.isEmpty()) Text(stringResource(R.string.wk_beacon_none), fontSize = 13.sp)
        val medicals by app.beacon.medicals.collectAsStateWithLifecycle()
        sightings.forEach { s -> key(s.id) { SightingCard(s, now, fix?.let { f -> f.lat to f.lon }, medicals[s.id]) { onFind(BeaconCodec.idHex(s.id)) } } }
    }
}

/**
 * 홈에서 비콘을 바로 바꾸는 한 줄. 왼쪽 이름을 누르면 비콘 화면으로 간다.
 * 켜 두었는데 실제로는 나가지 않는 경우(블루투스 꺼짐 등)를 놓치지 않게 원인을 줄 아래에 보여 준다.
 */
@Composable
fun BeaconQuickRow(onOpen: () -> Unit) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val tx by app.beacon.tx.collectAsStateWithLifecycle()
    val listen by app.beacon.listen.collectAsStateWithLifecycle()
    val problem by app.beacon.problem.collectAsStateWithLifecycle()
    val runTx = rememberBeaconPermissionRunner(needLocation = true)
    val runListen = rememberBeaconPermissionRunner()
    // 권한이 없으면 받지 못하므로 수신 설정이 켜져 있어도 스위치는 꺼짐으로 보여 준다.
    var bleOk by remember { mutableStateOf(app.beacon.hasBlePermission()) }
    var locOk by remember { mutableStateOf(app.location.hasPermission()) }
    LifecycleResumeEffect(Unit) {
        bleOk = app.beacon.hasBlePermission()
        locOk = app.location.hasPermission()
        onPauseOrDispose { }
    }

    fun select(type: BeaconType?) {
        when {
            type == tx -> Unit
            type == null -> { ctx.tick(); BeaconService.stop(ctx) }
            else -> runTx { ctx.tick(); BeaconService.start(ctx, type) }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(onClick = onOpen, shape = RoundedCornerShape(10.dp), color = Color.Transparent) {
                    Column(Modifier.widthIn(min = 40.dp).heightIn(min = 48.dp).padding(horizontal = 2.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Icon(Icons.Default.SettingsInputAntenna, null, Modifier.size(18.dp))
                        Text(stringResource(R.string.hm_beacon_quick_label), fontSize = 10.sp, maxLines = 1)
                    }
                }
                val offColor = MaterialTheme.colorScheme.onSurfaceVariant
                val offContent = MaterialTheme.colorScheme.surface
                BeaconChip(stringResource(R.string.hm_beacon_quick_off), tx == null, offColor, offContent, Modifier.weight(1f)) { select(null) }
                BeaconChip(stringResource(R.string.wk_beacon_type_location), tx == BeaconType.LOCATION, LocationBlue, Color.White, Modifier.weight(1f)) { select(BeaconType.LOCATION) }
                BeaconChip(stringResource(R.string.wk_beacon_type_sos), tx == BeaconType.SOS, Sos, Color.White, Modifier.weight(1f)) { select(BeaconType.SOS) }
                BeaconChip(stringResource(R.string.hm_beacon_quick_safe), tx == BeaconType.SAFE, SafeGreen, Color.White, Modifier.weight(1f)) { select(BeaconType.SAFE) }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val label = stringResource(R.string.hm_beacon_quick_receive)
                    Text(label, fontSize = 10.sp, maxLines = 1)
                    Switch(
                        checked = listen && bleOk,
                        onCheckedChange = { on -> if (on) runListen { app.beacon.listenEnabled = true; bleOk = true } else app.beacon.listenEnabled = false },
                        modifier = Modifier.semantics { contentDescription = label },
                    )
                }
            }
        }
        val note = when {
            tx == null -> null
            problem != null -> problem?.text()
            !locOk -> stringResource(R.string.wk_beacon_no_loc_perm)
            else -> null
        }
        note?.let { Text(it, fontSize = 12.sp, color = Sos) }
    }
}

@Composable
private fun BeaconChip(label: String, selected: Boolean, color: Color, content: Color, modifier: Modifier, onClick: () -> Unit) {
    // 완전 검정 화면에서는 고른 칸도 안쪽을 검정으로 두고 테두리·글자색으로 드러낸다.
    val outlined = AppLook.outlined
    val edge = if (color.luminance() < 0.05f || color == MaterialTheme.colorScheme.onSurfaceVariant) MaterialTheme.colorScheme.onSurface else color
    Surface(
        selected = selected, onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (selected && !outlined) color else if (selected) Color.Black else Color.Transparent,
        contentColor = if (selected && !outlined) content else if (selected) edge else MaterialTheme.colorScheme.onSurface,
        border = if (selected && outlined) androidx.compose.foundation.BorderStroke(2.dp, edge) else null,
        modifier = modifier.heightIn(min = 48.dp),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 2.dp)) {
            // 언어마다 낱말 길이가 달라 칸에 맞게 글자를 줄인다.
            Text(
                label, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, textAlign = TextAlign.Center,
                autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 14.sp, stepSize = 1.sp),
            )
        }
    }
}

@Composable
private fun BeaconButton(title: String, on: Boolean, color: Color, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 84.dp),
        shape = RoundedCornerShape(18.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (on) color else MaterialTheme.colorScheme.surfaceVariant,
            contentColor = if (on) Color.White else MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Text(if (on) stringResource(R.string.wk_beacon_off_hint, title) else title, Modifier.fillMaxWidth(), fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
    }
}

fun ageText(ctx: Context, ms: Long): String {
    val m = (ms / 60_000L).coerceAtLeast(0)
    return when {
        m < 1 -> ctx.getString(R.string.wk_age_now)
        m < 60 -> ctx.getString(R.string.wk_age_min, m)
        else -> ctx.getString(R.string.wk_age_hour_min, m / 60, m % 60)
    }
}

@Composable
fun sightingTitle(s: Sighting): String {
    val name = stringResource(R.string.wk_device_name, s.shortId)
    return stringResource(when (s.type) {
        BeaconType.SOS -> R.string.wk_sighting_sos
        BeaconType.SAFE -> R.string.wk_sighting_safe
        BeaconType.LOCATION -> R.string.wk_sighting_location
    }, name)
}

@Composable
fun sightingDetail(s: Sighting, now: Long, me: Pair<Double, Double>?): String {
    val ctx = LocalContext.current
    val res = LocalResources.current
    return buildList {
        add(res.getString(R.string.wk_sighting_received, ageText(ctx, now - s.lastSeen)))
        if (s.lat != null && s.lon != null) {
            if (me != null) add(res.getString(R.string.wk_sighting_direction, Geo.formatDistance(Geo.distance(me.first, me.second, s.lat, s.lon)), Geo.cardinal(ctx, Geo.bearing(me.first, me.second, s.lat, s.lon))))
            s.fixTime?.let { add(res.getString(R.string.wk_sighting_fix, ageText(ctx, now - it))) }
            s.accuracyM?.let { add("±${it}m") }
        } else add(res.getString(R.string.wk_sighting_no_pos))
        s.batteryPercent?.let { p ->
            add(s.batteryMinutes?.let { res.getString(R.string.wk_sighting_battery_est, p, it / 60, it % 60) } ?: res.getString(R.string.wk_sighting_battery, p))
        }
    }.joinToString(" · ")
}

@Composable
private fun SightingCard(s: Sighting, now: Long, me: Pair<Double, Double>?, medical: MedicalCard?, onFind: () -> Unit) {
    InfoCard(container = if (s.type == BeaconType.SOS) Sos.copy(alpha = 0.22f) else MaterialTheme.colorScheme.surfaceVariant) {
        Text(sightingTitle(s), fontWeight = FontWeight.Bold, fontSize = 15.sp)
        Text(sightingDetail(s, now, me), fontSize = 13.sp)
        if (medical != null) {
            Text(stringResource(R.string.wk_beacon_med_received), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Sos)
            MedicalLogic.rows(medical, medicalLabels()).forEach { (label, value) ->
                Text("$label: $value", fontSize = 14.sp)
            }
        }
        OutlinedButton(onClick = onFind) { Text(stringResource(R.string.rg_find_btn)) }
    }
}
