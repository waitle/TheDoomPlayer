package com.magicconch.survival.ranging

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.tools.CompassQuality
import com.magicconch.survival.tools.DeadReckoning
import com.magicconch.survival.tools.rememberHeading
import com.magicconch.survival.ui.Button
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.OutlinedButton
import kotlinx.coroutines.delay
import kotlin.math.*

internal data class WalkOffset(val east: Double, val north: Double, val up: Double?) {
    /** A recent slant range constrains radius. A heading remains indeterminate at the origin. */
    fun constrained(distance: Double?): WalkOffset {
        val old = hypot(east, north)
        val h = up ?: return this
        if (distance == null || !distance.isFinite() || distance <= abs(h) || old < 1) return this
        val scale = sqrt(distance * distance - h * h) / old
        return copy(east = east * scale, north = north * scale)
    }
}

@Composable
internal fun RelativeWalkCard(radar: RadarManager, session: RadarUi, ranges: Map<String, Pair<Double, Long>>) {
    val reports by radar.walks.collectAsStateWithLifecycle()
    var origin by remember { mutableStateOf<Int?>(null) }
    val peer = session.peers.firstOrNull { it.status == RadarPeerStatus.ACTIVE }
    val now by elapsedTick()
    val invitation = peer?.let { reports[it.roomId] }?.takeIf { now - it.receivedAt < 12_000 }
    InfoCard {
        Text(stringResource(R.string.acdist_plot))
        val current = origin
        if (current == null) {
            Text(stringResource(R.string.acdist_origin_tip))
            Button(enabled = session.initiator || invitation != null, onClick = {
                origin = if (session.initiator) UwbParams.newSessionId() else invitation?.signal?.origin
            }) { Text(stringResource(R.string.acdist_origin)) }
        } else {
            key(current) { TrackWalk(radar, session, current, ranges) { origin = null } }
        }
    }
}

@Composable
private fun TrackWalk(radar: RadarManager, session: RadarUi, origin: Int,
                      ranges: Map<String, Pair<Double, Long>>, stop: () -> Unit) {
    val ctx = LocalContext.current
    val app = LocalApp.current
    val heading = rememberHeading()
    val dr = remember { DeadReckoning(null, null) }
    val sm = remember { ctx.getSystemService(SensorManager::class.java) }
    val sensor = remember { sm.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR) }
    var motion by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx,
        Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { motion = it }
    var steps by remember { mutableIntStateOf(0) }
    val step = {
        if (heading.hasReading && heading.quality == CompassQuality.GOOD) {
            dr.add(heading.magnetic.toDouble(), app.prefs.paceStrideM.toDouble(), 1)
            steps = dr.steps
        }
    }
    LifecycleStartEffect(Unit) {
        app.altimeter.hold("relativeWalk")
        onStopOrDispose { app.altimeter.release("relativeWalk"); stop() }
    }
    DisposableEffect(sensor, motion) {
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}
            override fun onSensorChanged(e: SensorEvent) { step() }
        }
        if (motion && sensor != null) sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        onDispose { sm.unregisterListener(listener) }
    }
    val now by elapsedTick()
    val pressure = app.altimeter.median(now)
    var baseline by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(pressure != null) { if (baseline == null) baseline = pressure }
    val up = if (pressure == null) null else baseline?.let { SensorManager.getAltitude(it, pressure).toDouble() }
    val latestUp by rememberUpdatedState(up)
    LaunchedEffect(origin) {
        var tick = 0
        while (true) {
            radar.shareWalk(RadarSignal.Walk(session.sessionId, origin, tick++, (dr.east * 100).roundToInt(),
                (dr.north * 100).roundToInt(), latestUp?.let { (it * 100).roundToInt() }))
            delay(4_000L)
        }
    }
    val reports by radar.walks.collectAsStateWithLifecycle()
    val points = session.peers.filter { it.status == RadarPeerStatus.ACTIVE }.mapNotNull { p ->
        val report = reports[p.roomId] ?: return@mapNotNull null
        if (report.signal.origin != origin || now - report.receivedAt > 12_000) return@mapNotNull null
        val v = report.signal
        val dz = if (v.up != null && up != null) v.up / 100.0 - up else null
        val offset = WalkOffset(v.east / 100.0 - dr.east, v.north / 100.0 - dr.north, dz)
        val fresh = ranges[p.roomId]?.takeIf { now - it.second <= 6_000 }?.first
        p.name to offset.constrained(p.guidance.uwb?.distanceM?.toDouble() ?: fresh)
    }
    Text(stringResource(R.string.acdist_walk_tip, steps))
    if (points.isNotEmpty()) {
        val ink = MaterialTheme.colorScheme.onSurface
        val accent = MaterialTheme.colorScheme.primary
        Canvas(Modifier.fillMaxWidth().height(148.dp)) {
            val extent = maxOf(3.0, points.maxOf { hypot(it.second.east, it.second.north) })
            val scale = size.minDimension * 0.43 / extent
            drawLine(ink.copy(alpha = 0.3f), Offset(0f, center.y), Offset(size.width, center.y))
            drawLine(ink.copy(alpha = 0.3f), Offset(center.x, 0f), Offset(center.x, size.height))
            drawCircle(ink, 4.dp.toPx(), center)
            points.forEach { (_, p) ->
                drawCircle(accent, 5.dp.toPx(), Offset(center.x + (p.east * scale).toFloat(), center.y - (p.north * scale).toFloat()))
            }
        }
        points.forEach { (name, offset) ->
            Text(stringResource(R.string.acdist_offset, name, offset.east, offset.north))
            offset.up?.let { Text(stringResource(R.string.acdist_height, it)) }
        }
    } else Text(stringResource(R.string.acdist_wait_origin))
    if (sensor == null || !motion) {
        if (sensor != null) OutlinedButton(onClick = { request.launch(Manifest.permission.ACTIVITY_RECOGNITION) }) {
            Text(stringResource(R.string.ln_step_allow))
        }
        OutlinedButton(enabled = heading.hasReading && heading.quality == CompassQuality.GOOD, onClick = step) {
            Text(stringResource(R.string.acdist_step))
        }
    }
    OutlinedButton(onClick = stop) { Text(stringResource(R.string.acdist_end_plot)) }
}
