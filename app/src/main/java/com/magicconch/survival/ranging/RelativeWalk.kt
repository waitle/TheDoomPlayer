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

    fun estimate(uwb: Double?, radio: Double?): WalkEstimate {
        val uwbRange = uwb?.takeIf { it.isFinite() && it > 0 }
        val radioRange = radio?.takeIf { it.isFinite() && it > 0 }
        val range = uwbRange ?: radioRange ?: return WalkEstimate(this, null, false)
        val source = if (uwbRange != null) WalkRange.UWB else WalkRange.RADIO
        val current = hypot(east, north)
        if (uwbRange != null && radioRange != null && abs(uwbRange - radioRange) > maxOf(3.0, range * 0.35)) {
            return WalkEstimate(this, null, true)
        }
        if (current < 1.0) return WalkEstimate(this, null, false)
        // Without a height difference the radio measurement only bounds the horizontal radius.
        if (up == null) {
            val bound = range + if (source == WalkRange.UWB) 1.0 else 3.0
            return if (current > bound) WalkEstimate(copy(east = east * bound / current, north = north * bound / current), source, false)
            else WalkEstimate(this, null, false)
        }
        if (range <= abs(up)) return WalkEstimate(this, null, true)
        val measured = constrained(range)
        val weight = if (source == WalkRange.UWB) 0.80 else 0.50
        return WalkEstimate(copy(
            east = east + (measured.east - east) * weight,
            north = north + (measured.north - north) * weight,
        ), source, false)
    }
}

internal enum class WalkRange { UWB, RADIO }
internal data class WalkEstimate(val offset: WalkOffset, val source: WalkRange?, val conflict: Boolean)

internal data class WalkAnchor(val offset: WalkOffset, val range: Double)

/** Fit a common horizontal correction to three or more non-collinear peer measurements. */
internal fun walkCorrection(anchors: List<WalkAnchor>): WalkOffset? {
    if (anchors.size < 3) return null
    val first = anchors.first()
    fun squaredResidual(a: WalkAnchor): Double {
        val p = a.offset
        val height = p.up ?: return Double.NaN
        if (!a.range.isFinite() || a.range <= abs(height)) return Double.NaN
        return p.east * p.east + p.north * p.north + height * height - a.range * a.range
    }
    val baseline = squaredResidual(first)
    var xx = 0.0
    var xy = 0.0
    var yy = 0.0
    var xb = 0.0
    var yb = 0.0
    for (a in anchors.drop(1)) {
        val x = a.offset.east - first.offset.east
        val y = a.offset.north - first.offset.north
        val b = (squaredResidual(a) - baseline) / 2
        xx += x * x
        xy += x * y
        yy += y * y
        xb += x * b
        yb += y * b
    }
    val det = xx * yy - xy * xy
    if (det < 1.0 || det < 0.01 * (xx + yy).pow(2)) return null
    val dx = (xb * yy - yb * xy) / det
    val dy = (yb * xx - xb * xy) / det
    if (!dx.isFinite() || !dy.isFinite() || hypot(dx, dy) > 15) return null
    for ((p, range) in anchors) {
        val predicted = hypot(hypot(p.east - dx, p.north - dy), p.up ?: return null)
        if (abs(predicted - range) > maxOf(1.5, range * 0.15)) return null
    }
    return WalkOffset(dx, dy, null)
}

@Composable
internal fun RelativeWalkCard(radar: RadarManager, session: RadarUi, ranges: Map<String, Pair<Double, Long>>) {
    val reports by radar.walks.collectAsStateWithLifecycle()
    var origin by remember { mutableStateOf<Int?>(null) }
    val now by elapsedTick()
    val invitation = session.peers.asSequence().filter { it.status == RadarPeerStatus.ACTIVE }
        .mapNotNull { reports[it.roomId] }.filter { now - it.receivedAt in 0..12_000 }.maxByOrNull { it.receivedAt }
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
    LifecycleStartEffect(sensor, motion) {
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}
            override fun onSensorChanged(e: SensorEvent) { step() }
        }
        if (motion && sensor != null) sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        onStopOrDispose { sm.unregisterListener(listener) }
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
    val anchors = mutableListOf<WalkAnchor>()
    val estimates = session.peers.filter { it.status == RadarPeerStatus.ACTIVE }.mapNotNull { p ->
        val report = reports[p.roomId] ?: return@mapNotNull null
        if (report.signal.origin != origin || now - report.receivedAt !in 0..12_000) return@mapNotNull null
        val v = report.signal
        val dz = if (v.up != null && up != null) v.up / 100.0 - up else null
        val offset = WalkOffset(v.east / 100.0 - dr.east, v.north / 100.0 - dr.north, dz)
        val fresh = ranges[p.roomId]?.takeIf { now - it.second in 0..6_000 }?.first
        val uwb = p.guidance.uwb?.distanceM?.toDouble()
        val estimate = offset.estimate(uwb, fresh)
        val range = uwb ?: fresh
        if (!estimate.conflict && dz != null && range != null && now - report.receivedAt <= 5_000) {
            anchors.add(WalkAnchor(offset, range))
        }
        Triple(p.name, offset, estimate)
    }
    val correction = walkCorrection(anchors)
    val points = estimates.map { (name, raw, estimate) ->
        val corrected = if (correction == null) estimate else estimate.copy(offset = raw.copy(
            east = raw.east - correction.east, north = raw.north - correction.north,
        ))
        name to corrected
    }
    Text(stringResource(R.string.acdist_walk_tip, steps))
    if (correction != null) Text(stringResource(R.string.walk_corrected, anchors.size))
    if (points.isNotEmpty()) {
        val ink = MaterialTheme.colorScheme.onSurface
        val accent = MaterialTheme.colorScheme.primary
        Canvas(Modifier.fillMaxWidth().height(148.dp)) {
            val extent = maxOf(3.0, points.maxOf { hypot(it.second.offset.east, it.second.offset.north) })
            val scale = size.minDimension * 0.43 / extent
            drawLine(ink.copy(alpha = 0.3f), Offset(0f, center.y), Offset(size.width, center.y))
            drawLine(ink.copy(alpha = 0.3f), Offset(center.x, 0f), Offset(center.x, size.height))
            drawCircle(ink, 4.dp.toPx(), center)
            points.forEach { (_, estimate) ->
                val p = estimate.offset
                drawCircle(accent, 5.dp.toPx(), Offset(center.x + (p.east * scale).toFloat(), center.y - (p.north * scale).toFloat()))
            }
        }
        points.forEach { (name, estimate) ->
            val offset = estimate.offset
            Text(stringResource(R.string.acdist_offset, name, offset.east, offset.north))
            offset.up?.let { Text(stringResource(R.string.acdist_height, it)) }
            val method = when {
                estimate.conflict -> R.string.walk_estimate_conflict
                estimate.source == WalkRange.UWB -> R.string.walk_estimate_uwb
                estimate.source == WalkRange.RADIO -> R.string.walk_estimate_radio
                else -> R.string.walk_estimate_steps
            }
            Text(stringResource(method), style = MaterialTheme.typography.bodySmall)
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
