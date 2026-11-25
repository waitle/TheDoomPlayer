package com.magicconch.survival.tools

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.Button
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.Sos

/** 그래프의 세로 폭을 이보다 좁히지 않는다. 맥이 없을 때 센서 잡음이 맥처럼 크게 그려지지 않게 한다. */
private const val MIN_WAVE_SPAN = 0.6f

@Composable
fun PulseScreen() {
    val ctx = LocalContext.current
    fun check() = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    val activity = LocalActivity.current
    var granted by remember { mutableStateOf(check()) }
    // 다시 묻지 않기 상태에서는 요청해도 창이 뜨지 않으므로 설정으로 보낸다.
    var blocked by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        blocked = !ok && activity != null && !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA)
    }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }
    // 설정 앱에서 권한을 켜고 돌아온 경우
    LifecycleResumeEffect(Unit) {
        granted = check()
        onPauseOrDispose {}
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        com.magicconch.survival.ui.ToolTitle(stringResource(R.string.tool_pulse))
        if (granted) {
            PulseContent()
        } else {
            Text(stringResource(R.string.hr_permission))
            Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }) { Text(stringResource(R.string.mr_permission_btn)) }
            if (blocked) {
                TextButton(onClick = {
                    runCatching {
                        ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)))
                    }
                }) { Text(stringResource(R.string.mr_open_settings)) }
            }
        }
        InfoCard {
            Text(stringResource(R.string.hr_disclaimer), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PulseContent() {
    val ctx = LocalContext.current
    val view = LocalView.current
    val hardware = remember { loadPulseHardware(ctx) }
    if (hardware == null) {
        Text(stringResource(R.string.hr_no_flash))
        return
    }
    val camera = remember { PulseCamera(ctx) }
    val running by camera.running.collectAsStateWithLifecycle()
    var failed by remember { mutableStateOf(false) }
    // 구조 신호 손전등과 플래시를 함께 쓸 수 없다. 카메라를 열면 구조 신호가 꺼지므로 그동안은 재지 않는다.
    val sosTorch = SosSignal.torch != null

    DisposableEffect(camera) {
        camera.onFailed = { failed = true }
        onDispose { camera.release() }
    }
    // 화면을 떠나면 플래시를 끈다.
    LifecycleResumeEffect(camera) { onPauseOrDispose { camera.stop() } }
    DisposableEffect(running) {
        view.keepScreenOn = running
        onDispose { view.keepScreenOn = false }
    }

    PulseDial(camera, running)
    Button(
        onClick = {
            if (running) {
                camera.stop()
            } else {
                failed = false
                camera.start(hardware)
            }
        },
        enabled = running || !sosTorch,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (running) MaterialTheme.colorScheme.surfaceVariant else Sos,
            contentColor = if (running) MaterialTheme.colorScheme.onSurface else Color.White,
        ),
    ) {
        val state by camera.state.collectAsStateWithLifecycle()
        val label = when {
            running -> R.string.mr_stop
            state.phase == PulsePhase.DONE || state.phase == PulsePhase.FAILED -> R.string.hr_again
            else -> R.string.hr_start
        }
        Text(stringResource(label), fontSize = 20.sp, modifier = Modifier.padding(8.dp))
    }
    if (failed) Text(stringResource(R.string.mr_error), color = Amber, textAlign = TextAlign.Center)
    if (sosTorch && !running) Text(stringResource(R.string.hr_sos_busy), color = Amber, textAlign = TextAlign.Center)
}

/** 측정 상태는 프레임마다 바뀌므로 그것을 그리는 이 조각에서만 읽는다. */
@Composable
private fun PulseDial(camera: PulseCamera, running: Boolean) {
    val state by camera.state.collectAsStateWithLifecycle()
    val track = MaterialTheme.colorScheme.surfaceVariant
    val accent = Sos
    Box(Modifier.size(220.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 10.dp.toPx()
            val inset = Offset(stroke / 2, stroke / 2)
            val arc = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke)
            drawArc(track, 0f, 360f, useCenter = false, topLeft = inset, size = arc, style = Stroke(stroke))
            drawArc(accent, -90f, 360f * state.progress, useCenter = false, topLeft = inset, size = arc, style = Stroke(stroke, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(state.bpm?.toString() ?: "--", fontSize = 64.sp, fontWeight = FontWeight.ExtraBold)
            Text("BPM", fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    val status = when {
        state.phase == PulsePhase.DONE -> stringResource(R.string.hr_done, state.bpm ?: 0)
        state.phase == PulsePhase.FAILED -> stringResource(R.string.hr_timeout)
        !running -> ""
        state.phase == PulsePhase.NO_FINGER -> stringResource(R.string.hr_no_finger)
        state.phase == PulsePhase.SETTLING -> stringResource(R.string.hr_settling)
        state.weak -> stringResource(R.string.hr_weak)
        else -> stringResource(R.string.hr_measuring)
    }
    Text(
        status,
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        color = when {
            state.phase == PulsePhase.FAILED || (running && state.weak) -> Amber
            else -> MaterialTheme.colorScheme.onSurface
        },
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    )
    if (running) PulseWave(state.wave, accent)
}

@Composable
private fun PulseWave(wave: FloatArray, color: Color) {
    Canvas(Modifier.fillMaxWidth().height(72.dp)) {
        if (wave.size < 2) return@Canvas
        val lo = wave.min()
        val hi = wave.max()
        val span = (hi - lo).coerceAtLeast(MIN_WAVE_SPAN)
        val mid = (hi + lo) / 2
        val dx = size.width / (PulseEngine.WAVE_SAMPLES - 1)
        val path = Path()
        wave.forEachIndexed { i, v ->
            val x = size.width - (wave.size - 1 - i) * dx
            // 피가 몰리면 빛이 더 막혀 어두워진다. 뒤집어 그려야 맥이 뛰는 순간이 위로 솟는다.
            val y = size.height / 2 + (v - mid) / span * size.height * 0.9f
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
