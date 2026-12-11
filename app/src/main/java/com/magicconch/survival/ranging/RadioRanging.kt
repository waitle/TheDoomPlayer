package com.magicconch.survival.ranging

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.ranging.*
import android.ranging.oob.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.ui.Button
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.OutlinedButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.Executor

private data class RadioReading(val metres: Double, val technology: Int, val confidence: Int)

@RequiresApi(36)
private class RadarTransport(private val ctx: Context, val send: (ByteArray) -> Unit) : TransportHandle {
    private var listener: Pair<Executor, TransportHandle.ReceiveCallback>? = null
    @Volatile private var closed = false

    @Synchronized override fun registerReceiveCallback(executor: Executor, callback: TransportHandle.ReceiveCallback) {
        if (closed) executor.execute { callback.onClose() } else listener = executor to callback
    }

    override fun sendData(data: ByteArray) {
        if (closed) return
        if (data.isEmpty() || data.size > 1024) {
            dispatch { it.onSendFailed() }
        } else {
            val frame = data.copyOf()
            ctx.mainExecutor.execute { if (!closed) send(frame) }
        }
    }

    fun receive(frame: ByteArray) = dispatch { it.onReceiveData(frame) }

    @Synchronized private fun dispatch(block: (TransportHandle.ReceiveCallback) -> Unit) {
        listener?.let { (executor, callback) -> executor.execute { if (!closed) block(callback) } }
    }

    @Synchronized override fun close() {
        if (closed) return
        closed = true
        listener?.let { (executor, callback) -> executor.execute { callback.onClose() } }
        listener = null
    }
}

@RequiresApi(36)
@SuppressLint("MissingPermission")
private suspend fun measureRadio(ctx: Context, radar: RadarManager, session: RadarUi, room: String, round: Int): RadioReading? {
    val manager = ctx.getSystemService(RangingManager::class.java) ?: return null
    val transport = RadarTransport(ctx) { radar.sendRadio(session.sessionId, room, round, it) }
    val device = RangingDevice.Builder().setUuid(UUID.randomUUID()).build()
    val handle = DeviceHandle.Builder(device, transport).build()
    val config = if (session.initiator) OobInitiatorRangingConfig.Builder().addDeviceHandle(handle)
        .setSecurityLevel(OobInitiatorRangingConfig.SECURITY_LEVEL_SECURE)
        .setRangingMode(OobInitiatorRangingConfig.RANGING_MODE_HIGH_ACCURACY_PREFERRED).build()
        else OobResponderRangingConfig.Builder(handle).build()
    val role = if (session.initiator) RangingPreference.DEVICE_ROLE_INITIATOR else RangingPreference.DEVICE_ROLE_RESPONDER
    val result = CompletableDeferred<RadioReading?>()
    val radio = manager.createRangingSession(ctx.mainExecutor, object : RangingSession.Callback {
        override fun onOpened() {}
        override fun onOpenFailed(reason: Int) { result.complete(null) }
        override fun onStarted(peer: RangingDevice, technology: Int) {}
        override fun onStopped(peer: RangingDevice, technology: Int) {}
        override fun onClosed(reason: Int) { result.complete(null) }
        override fun onResults(peer: RangingDevice, data: RangingData) {
            val d = data.distance ?: return
            if (peer.uuid == device.uuid && d.measurement.isFinite() && d.measurement >= 0) {
                result.complete(RadioReading(d.measurement, data.rangingTechnology, d.confidence))
            }
        }
    }) ?: return null
    val receiver = { from: String, signal: RadarSignal.Radio ->
        if (from == room && signal.sessionId == session.sessionId && signal.round == round) transport.receive(signal.frame)
    }
    radar.radioReceiver = receiver
    try {
        radio.start(RangingPreference.Builder(role, config).build())
        if (!session.initiator) radar.sendRadio(session.sessionId, room, round, ByteArray(0))
        return withTimeoutOrNull(25_000L) { result.await() }
    } finally {
        if (radar.radioReceiver === receiver) radar.radioReceiver = null
        try { radio.close() } finally { transport.close() }
    }
}

@RequiresApi(36)
@Composable
internal fun RadioRangingCard(radar: RadarManager, session: RadarUi, room: String, onRange: (Double) -> Unit) {
    val ctx = LocalContext.current
    if (ctx.getSystemService(RangingManager::class.java) == null) return
    val scope = rememberCoroutineScope()
    fun hasPermission() = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RANGING) == PackageManager.PERMISSION_GRANTED
    var permission by remember { mutableStateOf(hasPermission()) }
    var job by remember { mutableStateOf<Job?>(null) }
    var reading by remember { mutableStateOf<RadioReading?>(null) }
    var failed by remember { mutableStateOf(false) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permission = it }
    val invites by radar.radioReady.collectAsStateWithLifecycle()
    val now by elapsedTick()
    val ready = invites[room]?.takeIf { now - it.second < 15_000 }
    LifecycleStartEffect(Unit) {
        permission = hasPermission()
        onStopOrDispose { job?.cancel() }
    }
    InfoCard {
        Text(stringResource(R.string.acdist_radio))
        reading?.let {
            val source = when (it.technology) {
                RangingManager.BLE_CS -> "Bluetooth CS"
                RangingManager.WIFI_NAN_RTT -> "Wi-Fi RTT"
                RangingManager.UWB -> "UWB"
                RangingManager.BLE_RSSI -> "Bluetooth RSSI"
                else -> "Radio"
            }
            val confidence = stringResource(when (it.confidence) {
                RangingMeasurement.CONFIDENCE_HIGH -> R.string.acdist_high
                RangingMeasurement.CONFIDENCE_MEDIUM -> R.string.acdist_medium
                else -> R.string.acdist_low
            })
            Text(stringResource(R.string.acdist_radio_reading, source, it.metres, confidence))
        }
        if (failed) Text(stringResource(R.string.acdist_radio_failed))
        if (job != null) {
            OutlinedButton(onClick = { job?.cancel() }) { Text(stringResource(R.string.acdist_cancel)) }
        } else if (!permission) {
            Button(onClick = { permissions.launch(Manifest.permission.RANGING) }) { Text(stringResource(R.string.acdist_radio_permission)) }
        } else {
            Button(enabled = !session.initiator || ready != null, onClick = {
                val round = if (session.initiator) ready?.first ?: return@Button else UwbParams.newSessionId()
                failed = false
                reading = null
                job = scope.launch {
                    try {
                        reading = measureRadio(ctx, radar, session, room, round)
                        reading?.takeIf { it.technology != RangingManager.BLE_RSSI &&
                            it.confidence != RangingMeasurement.CONFIDENCE_LOW }?.let { onRange(it.metres) }
                        failed = reading == null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        failed = true
                    } finally {
                        job = null
                    }
                }
            }) { Text(stringResource(if (session.initiator) R.string.acdist_emit else R.string.acdist_radio_arm)) }
        }
    }
}
