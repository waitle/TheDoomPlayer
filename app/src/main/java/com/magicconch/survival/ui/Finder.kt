package com.magicconch.survival.ui

import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Surface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Navigation
import com.magicconch.survival.ui.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.magicconch.survival.ui.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.beacon.BeaconType
import com.magicconch.survival.location.Fix
import com.magicconch.survival.location.Geo
import com.magicconch.survival.mesh.RoomKind
import com.magicconch.survival.ranging.Guidance
import com.magicconch.survival.ranging.GuidanceMode
import com.magicconch.survival.ranging.PeerGuidance
import com.magicconch.survival.ranging.RadarPeerStatus
import com.magicconch.survival.ranging.SignalLevel
import com.magicconch.survival.ranging.SignalTrend
import com.magicconch.survival.ranging.UwbLinkState
import com.magicconch.survival.ranging.UwbSupport
import com.magicconch.survival.tools.CompassMath
import kotlinx.coroutines.delay

/** 받은 비콘 하나를 찾아가는 화면. 멀면 GPS, 오차 범위 안이면 신호 세기, UWB가 재지면 UWB로 안내한다. */
@Composable
fun FindScreen(idHex: String) {
    val target = remember(idHex) { idHex.toLongOrNull(16)?.toInt() }
    if (target == null) {
        Text(stringResource(R.string.rg_bad_target), Modifier.padding(14.dp))
        return
    }
    val app = LocalApp.current
    val ctx = LocalContext.current
    val gate = rememberLocGate()
    val granted by gate.granted
    TrackLocation("find", 3_000L, enabled = granted)
    BeaconListenWhileVisible()
    KeepScreenOn()
    LifecycleStartEffect(target) {
        app.finder.start(target)
        onStopOrDispose { app.finder.stop() }
    }

    val state by app.finder.state.collectAsStateWithLifecycle()
    val sighting = state?.sighting
    val now = rememberNow(15_000L)
    val fix by app.location.fix.collectAsStateWithLifecycle()
    // 센서 이벤트마다 화면 전체가 다시 그려지지 않게 State 그대로 화살표까지 넘긴다.
    val heading = rememberDeviceHeading()

    val uwbLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val wantsUwb = sighting?.type == BeaconType.SOS && sighting.uwb != null
    LaunchedEffect(wantsUwb) {
        if (wantsUwb) UwbSupport.missingPermission(ctx)?.let { uwbLauncher.launch(it) }
    }

    var vibrate by remember { mutableStateOf(true) }
    var sound by remember { mutableStateOf(false) }
    state?.guidance?.let { GuidanceCue(it, vibrate, sound) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        com.magicconch.survival.ui.ToolTitle(stringResource(R.string.rg_find_title))
        if (sighting == null) Text(stringResource(R.string.rg_not_seen), fontSize = 13.sp)
        else {
            Text(sightingTitle(sighting), fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(sightingDetail(sighting, now, fix?.let { it.lat to it.lon }), fontSize = 13.sp)
            if (sighting.relayed) Text(stringResource(R.string.rg_relayed_warning), fontSize = 13.sp, color = Amber, fontWeight = FontWeight.SemiBold)
        }
        if (!granted) OutlinedButton(onClick = gate.request) { Text(stringResource(R.string.wk_beacon_allow_loc)) }
        state?.let { s ->
            InfoCard { GuidancePanel(s.guidance, heading) }
            if (s.uwbLink == UwbLinkState.CONNECTING) Text(stringResource(R.string.rg_uwb_connecting), fontSize = 13.sp, color = Amber)
        }
        CueSwitch(stringResource(R.string.rg_cue_vibrate), vibrate) { vibrate = it }
        CueSwitch(stringResource(R.string.rg_cue_sound), sound) { sound = it }
    }
}

/** 일행 레이더. 메신저 친구에게 요청을 보내고, 수락한 사람을 같은 방식으로 찾아간다. */
@Composable
fun RadarScreen(onOpenMesh: () -> Unit) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val res = LocalResources.current
    val session by app.radar.session.collectAsStateWithLifecycle()
    val invite by app.radar.invite.collectAsStateWithLifecycle()
    val status by app.mesh.status.collectAsStateWithLifecycle()
    val rooms by app.mesh.rooms.collectAsStateWithLifecycle()
    val heading = rememberDeviceHeading()
    var selected by remember { mutableStateOf(setOf<String>()) }
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val action = pending
        pending = null
        if (app.beacon.hasBlePermission() && requiredMeshGranted(ctx)) {
            app.location.reapply()
            action?.invoke()
        } else ctx.toast(res.getString(R.string.rg_perm_needed))
    }
    fun withPermissions(action: () -> Unit) {
        val uwb = UwbSupport.missingPermission(ctx)
        if (app.beacon.hasBlePermission() && requiredMeshGranted(ctx) && app.location.hasPermission() && uwb == null) action()
        else {
            pending = action
            launcher.launch((meshPermissions() + beaconPermissions() + listOfNotNull(uwb)).distinct().toTypedArray())
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        com.magicconch.survival.ui.ToolTitle(stringResource(R.string.rg_radar_title))

        invite?.let { i ->
            InfoCard(container = Amber.copy(alpha = 0.22f)) {
                Text(stringResource(R.string.rg_invite_title, i.name), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(stringResource(R.string.rg_invite_note), fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { withPermissions { app.radar.accept() } }) { Text(stringResource(R.string.rg_accept)) }
                    OutlinedButton(onClick = { app.radar.decline() }) { Text(stringResource(R.string.rg_decline)) }
                }
            }
        }

        val running = session
        if (running != null) {
            KeepScreenOn()
            val now = rememberNow(15_000L)
            val minutes = (((running.endsAt - now) / 60_000L).toInt() + 1).coerceAtLeast(1)
            Text(res.getQuantityString(R.plurals.rg_time_left, minutes, minutes), fontSize = 13.sp)
            running.peers.forEach { peer ->
                InfoCard {
                    Text(peer.name, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    when (peer.status) {
                        RadarPeerStatus.INVITED -> Text(stringResource(R.string.rg_status_invited), fontSize = 13.sp, color = Amber)
                        RadarPeerStatus.ENDED -> Text(stringResource(R.string.rg_status_ended), fontSize = 13.sp)
                        RadarPeerStatus.ACTIVE -> GuidancePanel(peer.guidance, heading)
                    }
                }
            }
            Button(onClick = { app.radar.stop() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.rg_stop_btn)) }
            return@Column
        }

        MeshOffPrompt(stringResource(R.string.rg_mesh_off))
        val friends = rooms.map { it.room }.filter { it.kind == RoomKind.DM && it.canPost }
        if (friends.isEmpty()) {
            Text(stringResource(R.string.rg_no_friends), fontSize = 13.sp)
            if (status.enabled) OutlinedButton(onClick = onOpenMesh) { Text(stringResource(R.string.rg_open_mesh)) }
            return@Column
        }
        SectionTitle(stringResource(R.string.rg_pick_friends))
        friends.forEach { room ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(room.id in selected, onCheckedChange = { on -> selected = if (on) selected + room.id else selected - room.id })
                Text(room.displayName)
            }
        }
        val chosen = friends.filter { it.id in selected }
        Button(
            onClick = { withPermissions { app.radar.start(chosen.map { it.id to it.displayName }) } },
            enabled = status.enabled && chosen.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.rg_start_btn)) }
    }
}

@Composable
private fun GuidancePanel(g: PeerGuidance, heading: State<Float?>) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            stringResource(when (g.mode) {
                GuidanceMode.UWB -> R.string.rg_mode_uwb
                GuidanceMode.SIGNAL -> R.string.rg_mode_signal
                GuidanceMode.GPS -> R.string.rg_mode_gps
                GuidanceMode.NONE -> R.string.rg_mode_none
            }),
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        when (g.mode) {
            GuidanceMode.UWB -> UwbGuidance(g)
            GuidanceMode.SIGNAL -> {
                SignalGuidance(g)
                g.gpsDistanceM?.let { Text(gpsLine(it, g.errorRadiusM), fontSize = 12.sp) }
            }
            GuidanceMode.GPS -> GpsGuidance(g, heading)
            GuidanceMode.NONE -> Unit
        }
    }
}

@Composable
private fun UwbGuidance(g: PeerGuidance) {
    val reading = g.uwb ?: return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        reading.azimuthDeg?.let { az -> DirectionArrow { az } }
        Text("%.1f m".format(reading.distanceM), fontSize = 36.sp, fontWeight = FontWeight.ExtraBold)
    }
    if (reading.azimuthDeg == null) Text(stringResource(R.string.rg_uwb_no_direction), fontSize = 13.sp)
}

@Composable
private fun SignalGuidance(g: PeerGuidance) {
    val rssi = g.rssi ?: return
    Text(
        stringResource(when (Guidance.level(rssi)) {
            SignalLevel.VERY_NEAR -> R.string.rg_level_very_near
            SignalLevel.NEAR -> R.string.rg_level_near
            SignalLevel.MEDIUM -> R.string.rg_level_medium
            SignalLevel.FAR -> R.string.rg_level_far
        }),
        fontSize = 24.sp, fontWeight = FontWeight.ExtraBold,
    )
    LinearProgressIndicator(progress = { Guidance.strength(rssi) }, modifier = Modifier.fillMaxWidth())
    Text(
        stringResource(when (g.trend) {
            SignalTrend.CLOSER -> R.string.rg_trend_closer
            SignalTrend.FARTHER -> R.string.rg_trend_farther
            SignalTrend.STEADY -> R.string.rg_trend_steady
            SignalTrend.UNKNOWN -> R.string.rg_trend_unknown
        }),
        fontSize = 14.sp, fontWeight = FontWeight.Bold,
    )
}

@Composable
private fun GpsGuidance(g: PeerGuidance, heading: State<Float?>) {
    val distance = g.gpsDistanceM ?: return
    val bearing = g.gpsBearingDeg ?: return
    // 화살표 유무만 구성 단계에서 보고, 각도는 그리기 단계에서 읽는다.
    val hasHeading by remember(heading) { derivedStateOf { heading.value != null } }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (hasHeading) DirectionArrow { heading.value?.let { bearing.toFloat() - it } ?: 0f }
        Text(Geo.formatDistance(distance), fontSize = 32.sp, fontWeight = FontWeight.ExtraBold)
    }
    Text(stringResource(R.string.rg_gps_bearing, Geo.cardinal(bearing)), fontSize = 13.sp)
    g.fixAgeMin?.takeIf { it >= 1 }?.let { age ->
        Text(stringResource(R.string.wk_age_min, age), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Amber)
    }
    g.errorRadiusM?.let { radius ->
        Text(stringResource(R.string.rg_gps_error, Geo.formatDistance(radius.toDouble())), fontSize = 13.sp)
        if (distance <= radius) Text(stringResource(R.string.rg_gps_inside), fontSize = 13.sp, color = Amber)
    }
}

@Composable
private fun gpsLine(distance: Double, radius: Float?): String =
    Geo.formatDistance(distance) + (radius?.let { " · " + stringResource(R.string.rg_gps_error, Geo.formatDistance(it.toDouble())) } ?: "")

@Composable
private fun DirectionArrow(deg: () -> Float) {
    Icon(Icons.Default.Navigation, null, Modifier.size(56.dp).graphicsLayer { rotationZ = deg() }, tint = MaterialTheme.colorScheme.primary)
}

@Composable
private fun CueSwitch(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 14.sp)
        Switch(on, onChange)
    }
}

/**
 * 가까울수록 빠르게 진동하거나 삐 소리를 낸다. 화면을 보지 못하고 찾을 때 쓴다.
 * 찾기도 화면을 벗어나면 멈추므로, 낡은 값으로 계속 울리지 않게 함께 멈춘다.
 */
@Composable
private fun GuidanceCue(g: PeerGuidance, vibrate: Boolean, sound: Boolean) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latest by rememberUpdatedState(g)
    LaunchedEffect(vibrate, sound, lifecycle) {
        if (!vibrate && !sound) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val vibrator = ctx.getSystemService(Vibrator::class.java)
            val tone = if (sound) runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 80) }.getOrNull() else null
            try {
                while (true) {
                    val current = latest
                    val interval = Guidance.cueIntervalMs(current.mode, current.uwb?.distanceM, current.rssi)
                    if (interval == null) {
                        delay(1_000)
                        continue
                    }
                    if (vibrate) vibrator?.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))
                    tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 60)
                    delay(interval)
                }
            } finally {
                tone?.release()
            }
        }
    }
}

@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

/** 기기 윗부분이 가리키는 진북 기준 방위. 센서가 없거나 기기를 거의 세워 들면 null. */
@Composable
internal fun rememberDeviceHeading(enabled: Boolean = true): State<Float?> {
    val ctx = LocalContext.current
    val view = LocalView.current
    val app = LocalApp.current
    val state = remember { mutableStateOf<Float?>(null) }
    LifecycleStartEffect(enabled) {
        if (!enabled) return@LifecycleStartEffect onStopOrDispose { }
        val sm = ctx.getSystemService(SensorManager::class.java)
        val sensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: return@LifecycleStartEffect onStopOrDispose { }
        val r = FloatArray(9)
        // 편각은 위치가 바뀔 때만 다시 계산한다. 센서 이벤트마다 GeomagneticField를 만들 필요가 없다.
        var declinationFix: Fix? = null
        var declination = 0f
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                SensorManager.getRotationMatrixFromVector(r, event.values)
                val magnetic = CompassMath.heading(r)
                if (magnetic == null) {
                    state.value = null
                    return
                }
                val fix = app.location.fix.value
                if (fix !== declinationFix) {
                    declinationFix = fix
                    declination = fix?.let {
                        GeomagneticField(it.lat.toFloat(), it.lon.toFloat(), it.alt.toFloat(), it.time).declination
                    } ?: 0f
                }
                val screen = when (view.display?.rotation) {
                    Surface.ROTATION_90 -> 90f
                    Surface.ROTATION_180 -> 180f
                    Surface.ROTATION_270 -> 270f
                    else -> 0f
                }
                state.value = CompassMath.normalize(magnetic + declination + screen)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onStopOrDispose { sm.unregisterListener(listener) }
    }
    return state
}
