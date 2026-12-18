package com.magicconch.survival.tools

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.location.LocationManager
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.beacon.ScanStartLimiter
import com.magicconch.survival.location.BaroAlt
import com.magicconch.survival.ui.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

@Composable
fun DeviceChecks(onNav: (String) -> Unit) {
    val app = LocalApp.current
    val location = rememberLocGate()
    val camera = rememberCameraGate()
    val fix by app.location.fix.collectAsStateWithLifecycle()
    val gps by app.location.enabled.collectAsStateWithLifecycle()
    val heading = rememberHeading()
    val bluetooth by app.beacon.btOn.collectAsStateWithLifecycle()
    val scanPermission = if (Build.VERSION.SDK_INT >= 31) Manifest.permission.BLUETOOTH_SCAN
        else Manifest.permission.ACCESS_FINE_LOCATION
    var scanAllowed by remember { mutableStateOf(app.checkSelfPermission(scanPermission) == PackageManager.PERMISSION_GRANTED) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { scanAllowed = it }
    var scanning by remember { mutableStateOf(true) }
    var checkingCamera by remember { mutableStateOf(false) }
    var cameraResult by remember { mutableIntStateOf(0) }
    rememberNow(1_000L) // Re-evaluate GPS age and the rolling pressure sample once per second.
    var started by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LifecycleStartEffect(Unit) {
        started = SystemClock.elapsedRealtime()
        app.altimeter.hold("diagnostics")
        onStopOrDispose {
            app.altimeter.release("diagnostics")
            checkingCamera = false
            scanning = false
        }
    }
    TrackLocation("diagnostics", 2000, location.granted.value && gps)
    var scanResult by remember { mutableIntStateOf(R.string.diag_no_signal) }
    LaunchedEffect(scanning, scanAllowed, bluetooth) {
        if (scanning && scanAllowed && bluetooth) {
            scanResult = checkBluetooth(app)
            scanning = false
        }
    }
    LaunchedEffect(checkingCamera) {
        if (checkingCamera) {
            cameraResult = checkCamera(app)
            checkingCamera = false
        }
    }
    val elapsed = SystemClock.elapsedRealtime() - started
    val unavailable = stringResource(R.string.diag_missing)
    val waiting = stringResource(R.string.hg_baro_wait)
    val noReading = if (elapsed > 12_000L) stringResource(R.string.diag_no_signal) else waiting
    val current = fix
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ToolTitle(stringResource(R.string.diag_title))
        InfoCard {
            SectionTitle("GPS")
            Text(when {
                !location.granted.value -> stringResource(R.string.rd_location_perm)
                !gps || !app.location.gpsEnabled() -> stringResource(R.string.rd_location_off)
                current == null || current.provider != LocationManager.GPS_PROVIDER ||
                    !current.accuracy.isFinite() || current.accuracy < 0 || current.elapsedMs < started || current.ageMs() > 15_000L -> noReading
                else -> stringResource(R.string.diag_gps, current.accuracy.roundToInt(), current.ageMs() / 1000L)
            })
            if (!location.granted.value) TextButton(onClick = location.request) { Text(stringResource(R.string.rd_location)) }
        }
        InfoCard {
            SectionTitle(stringResource(R.string.hg_act_baro))
            val pressure = app.altimeter.median(SystemClock.elapsedRealtime())
            Text(when {
                !app.altimeter.available -> unavailable
                pressure == null -> noReading
                !BaroAlt.valid(pressure) -> stringResource(R.string.diag_failed)
                else -> "${pressure.roundToInt()} hPa"
            })
        }
        InfoCard {
            SectionTitle(stringResource(R.string.tool_compass))
            Text(when {
                !heading.hasSensor -> unavailable
                !heading.hasReading -> noReading
                heading.quality == CompassQuality.DISTURBED -> stringResource(R.string.tl_cmp_disturbed)
                heading.quality == CompassQuality.LOW -> stringResource(R.string.tl_cmp_lowacc)
                heading.quality == CompassQuality.CORRECTING -> stringResource(R.string.tl_cmp_correcting)
                else -> "${heading.magnetic.roundToInt() % 360}°"
            })
        }
        InfoCard {
            SectionTitle("Bluetooth LE")
            Text(stringResource(when {
                !scanAllowed -> R.string.rd_bluetooth_perm
                !bluetooth -> R.string.rd_bluetooth_off
                scanning -> R.string.hg_baro_wait
                else -> scanResult
            }))
            Row {
                TextButton(onClick = {
                    scanning = true
                    if (!scanAllowed) request.launch(scanPermission)
                }, enabled = !scanning || !scanAllowed) { Text(stringResource(R.string.ch_retry)) }
                TextButton(onClick = { onNav("tool/network") }) { Text(stringResource(R.string.network_title)) }
            }
        }
        InfoCard {
            SectionTitle(stringResource(R.string.diag_camera))
            Text(stringResource(when {
                checkingCamera -> R.string.hg_baro_wait
                cameraResult == 0 -> R.string.diag_camera_hint
                else -> cameraResult
            }))
            TextButton(enabled = !checkingCamera, onClick = { camera { checkingCamera = true } }) {
                Text(stringResource(R.string.diag_test))
            }
        }
    }
}

@SuppressLint("MissingPermission")
private suspend fun checkBluetooth(context: Context): Int {
    val scanner = runCatching { context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner }.getOrNull()
        ?: return R.string.diag_missing
    val limiter = ScanStartLimiter.shared
    val wait = limiter.waitMs(SystemClock.elapsedRealtime(), reserve = 1)
    if (wait > 0) delay(wait)
    val result = CompletableDeferred<Int>()
    val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, item: ScanResult) { result.complete(R.string.diag_received) }
        override fun onScanFailed(errorCode: Int) { result.complete(R.string.diag_failed) }
    }
    return try {
        limiter.record(SystemClock.elapsedRealtime())
        scanner.startScan(callback)
        withTimeoutOrNull(10_000) { result.await() } ?: R.string.diag_no_signal
    } catch (_: SecurityException) {
        R.string.rd_bluetooth_perm
    } catch (_: IllegalStateException) {
        R.string.diag_failed
    } finally {
        runCatching { scanner.stopScan(callback) }
    }
}

/** One YUV frame, released immediately. The app never reads or persists its pixels. */
@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
private suspend fun checkCamera(context: Context): Int {
    val manager = context.getSystemService(CameraManager::class.java) ?: return R.string.diag_missing
    val result = CompletableDeferred<Int>()
    var device: CameraDevice? = null
    var reader: ImageReader? = null
    val handler = Handler(Looper.getMainLooper())
    try {
        val id = manager.cameraIdList.firstOrNull {
            manager.getCameraCharacteristics(it)[CameraCharacteristics.LENS_FACING] == CameraCharacteristics.LENS_FACING_BACK
        } ?: return R.string.mr_no_camera
        val formats = manager.getCameraCharacteristics(id)[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]
        val size = formats?.getOutputSizes(ImageFormat.YUV_420_888)?.minByOrNull { it.width * it.height }
            ?: return R.string.diag_missing
        val output = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
        reader = output
        output.setOnImageAvailableListener({ source ->
            if (result.isActive) runCatching { source.acquireLatestImage()?.use { result.complete(R.string.diag_received) } }
                .onFailure { result.complete(R.string.diag_failed) }
        }, handler)
        manager.openCamera(id, object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                if (!result.isActive) { camera.close(); return }
                device = camera
                runCatching {
                    camera.createCaptureSession(listOf(output.surface), object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(session: CameraCaptureSession) {
                            if (!result.isActive) { session.close(); return }
                            runCatching {
                                val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                                request.addTarget(output.surface)
                                session.capture(request.build(), null, handler)
                            }.onFailure { result.complete(R.string.diag_failed) }
                        }
                        override fun onConfigureFailed(session: CameraCaptureSession) { result.complete(R.string.diag_failed) }
                    }, handler)
                }.onFailure { result.complete(R.string.diag_failed) }
            }
            override fun onDisconnected(camera: CameraDevice) { camera.close(); result.complete(R.string.diag_failed) }
            override fun onError(camera: CameraDevice, error: Int) = onDisconnected(camera)
        }, handler)
        return withTimeoutOrNull(8000) { result.await() } ?: R.string.diag_no_signal
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        return R.string.diag_failed
    } finally {
        result.cancel()
        device?.close()
        reader?.close()
    }
}
