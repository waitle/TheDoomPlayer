package com.magicconch.survival.tools

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import android.location.GnssMeasurementsEvent
import android.location.GnssStatus
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.location.Fix
import com.magicconch.survival.location.Geo
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LabelValue
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.OutlinedButton
import com.magicconch.survival.ui.SectionTitle
import com.magicconch.survival.ui.ToolTitle
import com.magicconch.survival.ui.TrackLocation
import com.magicconch.survival.ui.rememberLocGate

@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
@Composable
fun GnssIntegrityScreen(onOpenCompass: () -> Unit) {
    val ctx = LocalContext.current
    val app = LocalApp.current
    val gate = rememberLocGate()
    val gps by app.location.enabled.collectAsStateWithLifecycle()
    val fix by app.location.fix.collectAsStateWithLifecycle()
    val active = gps && gate.granted.value
    TrackLocation("gnssIntegrity", 1000, active)
    var state by remember { mutableStateOf(GnssSignalWindow.State.WARMING) }
    var latest by remember { mutableStateOf<GnssSignalWindow.Epoch?>(null) }
    var sampled by remember { mutableLongStateOf(0) }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var registered by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf<Fix?>(null) }
    var walking by remember { mutableStateOf(false) }
    LifecycleStartEffect(active) {
        val lm = ctx.getSystemService(LocationManager::class.java)
        val window = GnssSignalWindow()
        latest = null
        sampled = 0
        state = GnssSignalWindow.State.WARMING
        val clock = Handler(Looper.getMainLooper())
        val ticker = object : Runnable {
            override fun run() {
                now = SystemClock.elapsedRealtime()
                clock.postDelayed(this, 1000)
            }
        }
        ticker.run()
        var listening = active
        val cb = object : GnssMeasurementsEvent.Callback() {
            override fun onGnssMeasurementsReceived(event: GnssMeasurementsEvent) {
                if (!listening) return
                val band = event.measurements.filter {
                    it.constellationType == GnssStatus.CONSTELLATION_GPS && it.hasCarrierFrequencyHz() &&
                        it.carrierFrequencyHz in 1.57e9f..1.58e9f && it.cn0DbHz.isFinite()
                }.sortedByDescending { it.cn0DbHz }.take(3)
                if (band.size < 3) return
                val gain = if (android.os.Build.VERSION.SDK_INT >= 33) {
                    event.gnssAutomaticGainControls.firstOrNull {
                        it.constellationType == GnssStatus.CONSTELLATION_GPS &&
                            it.carrierFrequencyHz in 1570000000L..1580000000L && it.levelDb.isFinite()
                    }?.levelDb
                } else null
                val epoch = GnssSignalWindow.Epoch(band.map { it.cn0DbHz }.average(), gain ?:
                    band.filter { it.hasAutomaticGainControlLevelDb() }.map { it.automaticGainControlLevelDb }
                        .filter { it.isFinite() }.average().takeIf { it.isFinite() })
                val time = SystemClock.elapsedRealtime()
                if (time - sampled > 5000) window.afterGap()
                sampled = time
                latest = epoch
                state = window.add(epoch)
            }
        }
        registered = active && runCatching { lm.registerGnssMeasurementsCallback(cb, clock) }.getOrDefault(false)
        onStopOrDispose {
            listening = false
            walking = false
            anchor = null
            clock.removeCallbacks(ticker)
            if (registered) lm.unregisterGnssMeasurementsCallback(cb)
            registered = false
        }
    }
    val fresh = registered && sampled > 0 && now - sampled < 5000
    val stable = fresh && state == GnssSignalWindow.State.STEADY
    LaunchedEffect(stable, fix, walking) {
        if (stable) fix?.takeIf {
            it.provider == LocationManager.GPS_PROVIDER && it.accuracy in 0f..30f && it.ageMs() <= 5000
        }?.let { anchor = it }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ToolTitle(stringResource(R.string.ft_gnss))
        InfoCard {
            Text(stringResource(when {
                !active -> R.string.gnss_off
                !registered -> R.string.gnss_unavailable
                !fresh -> R.string.gnss_wait
                state == GnssSignalWindow.State.WARMING -> R.string.gnss_warm
                state == GnssSignalWindow.State.SIGNAL_DROP -> R.string.gnss_drop
                state == GnssSignalWindow.State.GAIN_SIGNAL_DIVERGENCE -> R.string.gnss_divergent
                else -> R.string.gnss_steady
            }))
            if (!gate.granted.value) TextButton(onClick = gate.request) { Text(stringResource(R.string.gnss_allow)) }
            if (fresh) latest?.let {
                LabelValue("GPS L1 · C/N₀", "%.1f dB-Hz".format(it.cn0))
                it.gain?.let { db -> LabelValue("AGC", "%.1f dB".format(db)) }
            }
        }
        anchor?.let { f ->
            SectionTitle(stringResource(R.string.gnss_anchor))
            InfoCard {
                Text(Geo.formatCoord(f.lat, f.lon, false))
                Text(stringResource(R.string.gnss_age, f.ageMs() / 1000))
                if (!walking) OutlinedButton(onClick = { walking = true }) {
                    Text(stringResource(R.string.ln_tab_pace))
                }
            }
            if (walking) WalkingEstimate(f, stable && f.ageMs() < 5000, onOpenCompass)
        }
    }
}

@Composable
private fun WalkingEstimate(anchor: Fix, usingGps: Boolean, onOpenCompass: () -> Unit) {
    val ctx = LocalContext.current
    val app = LocalApp.current
    val heading = rememberHeading()
    val tracker = remember(anchor) { DeadReckoning(anchor.lat, anchor.lon) }
    var position by remember(anchor) { mutableStateOf(anchor.lat to anchor.lon) }
    val declination = remember(anchor) {
        GeomagneticField(anchor.lat.toFloat(), anchor.lon.toFloat(), anchor.alt.toFloat(), anchor.time).declination
    }
    var motion by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { motion = it }
    val step = {
        if (heading.hasReading && heading.quality == CompassQuality.GOOD) {
            tracker.add(heading.magnetic.toDouble() + declination, app.prefs.paceStrideM.toDouble(), 1)
            tracker.position()?.let { position = it }
        }
        Unit
    }
    val onStep by rememberUpdatedState(step)
    val sm = remember(ctx) { ctx.getSystemService(SensorManager::class.java) }
    val detector = remember(sm) { sm.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR) }
    val monitor = app.altimeter
    val pressure by monitor.pressure.collectAsStateWithLifecycle()
    var basePressure by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(anchor, pressure > 0f) { basePressure = monitor.median(SystemClock.elapsedRealtime()) }
    LifecycleStartEffect(motion, usingGps) {
        monitor.hold("gnssWalk")
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}
            override fun onSensorChanged(e: SensorEvent) { onStep() }
        }
        if (motion && !usingGps && detector != null) sm.registerListener(listener, detector, SensorManager.SENSOR_DELAY_NORMAL)
        onStopOrDispose { sm.unregisterListener(listener); monitor.release("gnssWalk") }
    }
    InfoCard {
        LabelValue(stringResource(if (usingGps) R.string.ln_my_position else R.string.ln_estimated),
            Geo.formatCoord(position.first, position.second, false))
        LabelValue(stringResource(R.string.ln_steps), tracker.steps.toString())
        basePressure?.takeIf { it > 0f && pressure > 0f }?.let {
            LabelValue("Δh", "%.0f m".format(SensorManager.getAltitude(it, pressure)))
        }
        if (!motion && detector != null) TextButton(onClick = { ask.launch(Manifest.permission.ACTIVITY_RECOGNITION) }) {
            Text(stringResource(R.string.ln_step_allow))
        }
        if (!usingGps) {
            Text(stringResource(R.string.gnss_walk_tip))
            if (detector == null || !motion) OutlinedButton(
                enabled = heading.hasReading && heading.quality == CompassQuality.GOOD, onClick = step
            ) { Text(stringResource(R.string.gnss_one_step)) }
            TextButton(onClick = onOpenCompass) { Text(stringResource(R.string.tool_compass)) }
        }
    }
}
