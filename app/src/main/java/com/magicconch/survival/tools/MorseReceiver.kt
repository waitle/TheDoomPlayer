package com.magicconch.survival.tools

import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.copyText
import com.magicconch.survival.ui.toast
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.roundToInt

private const val MAX_RECEIVED = 20
private const val OVERLAY_TEXT_CHARS = 24
private const val LIVE_CAPTION_CHARS = 120
private const val KEY_RX_WPM = "morse_rx_wpm"
private const val KEY_RX_MIRROR = "morse_rx_mirror"

/** 1이면 소리로 받는다. 마지막에 쓴 방식으로 다시 연다. */
private const val KEY_RX_MODE = "morse_rx_mode"
private val RECEIVED_HEIGHT = 132.dp

/** 그래프의 세로 폭을 이보다 좁히지 않는다. 센서 잡음이 신호처럼 크게 그려지지 않게 한다. */
private const val MIN_GRAPH_SPAN = 24f
private val DecodedColor = Color(0xFF66FF99)
private val LtrMono = TextStyle(textDirection = TextDirection.Ltr, fontFamily = FontFamily.Monospace)

/** 답하러 SOS 화면에 다녀와도 남도록 화면 밖에 둔다. 앱을 닫으면 사라진다. */
private val receivedMessages = mutableStateListOf<String>()

@Composable
fun MorseReceiverScreen() {
    val prefs = LocalApp.current.prefs
    var sound by remember { mutableStateOf(prefs.getLong(KEY_RX_MODE, 0L) == 1L) }
    Column(Modifier.fillMaxSize()) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            listOf(false to R.string.mr_mode_light, true to R.string.mr_mode_sound).forEachIndexed { i, (isSound, label) ->
                SegmentedButton(
                    selected = sound == isSound,
                    onClick = {
                        sound = isSound
                        prefs.putLong(KEY_RX_MODE, if (isSound) 1L else 0L)
                    },
                    shape = SegmentedButtonDefaults.itemShape(i, 2),
                    label = { Text(stringResource(label), maxLines = 1) },
                )
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            // 방식을 바꾸면 앞 방식의 화면이 사라지며 카메라나 마이크를 닫는다.
            if (sound) {
                PermissionGate(Manifest.permission.RECORD_AUDIO, R.string.mr_mic_permission, R.string.mr_mic_permission_btn) { SoundReceiverContent() }
            } else {
                PermissionGate(Manifest.permission.CAMERA, R.string.mr_permission, R.string.mr_permission_btn) { ReceiverContent() }
            }
        }
    }
}

/** [permission]이 있으면 [content]를 그리고, 없으면 묻는다. 다시 묻지 않기 상태면 설정으로 보낸다. */
@Composable
private fun PermissionGate(permission: String, why: Int, allow: Int, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    fun check() = ContextCompat.checkSelfPermission(ctx, permission) == PackageManager.PERMISSION_GRANTED
    val activity = LocalActivity.current
    var granted by remember(permission) { mutableStateOf(check()) }
    // 다시 묻지 않기 상태에서는 요청해도 창이 뜨지 않으므로 설정으로 보낸다.
    var blocked by remember(permission) { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        blocked = !ok && activity != null && !ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)
    }
    LaunchedEffect(permission) { if (!granted) launcher.launch(permission) }
    // 설정 앱에서 권한을 켜고 돌아온 경우
    LifecycleResumeEffect(permission) {
        granted = check()
        onPauseOrDispose {}
    }
    if (granted) {
        content()
    } else {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.tool_morse), fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
            Text(stringResource(why))
            Button(onClick = { launcher.launch(permission) }) { Text(stringResource(allow)) }
            if (blocked) {
                TextButton(onClick = {
                    runCatching {
                        ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)))
                    }
                }) { Text(stringResource(R.string.mr_open_settings)) }
            }
        }
    }
}

@Composable
private fun ReceiverContent() {
    val ctx = LocalContext.current
    val view = LocalView.current
    val activity = LocalActivity.current
    val prefs = LocalApp.current.prefs
    val lenses = remember { loadLensHardware(ctx) }
    if (lenses.isEmpty()) {
        Text(stringResource(R.string.mr_no_camera), Modifier.padding(16.dp))
        return
    }
    val mainIndex = remember { lenses.indexOfFirst { it.option.kind == LensKind.MAIN && it.option.zoom in 0.99f..1.01f }.coerceAtLeast(0) }
    var selected by rememberSaveable { mutableIntStateOf(mainIndex) }
    val lens = lenses[selected.coerceIn(lenses.indices)]
    var zoom by remember(lens) { mutableFloatStateOf(1f.coerceIn(lens.zoomMin, lens.zoomMax)) }
    var attempt by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var expectedWpm by remember {
        mutableIntStateOf(prefs.getLong(KEY_RX_WPM, MORSE_WPM_DEFAULT.toLong()).toInt().coerceIn(MORSE_WPM_MIN, MORSE_WPM_MAX))
    }
    // 미러: 읽은 불빛을 플래시로 그대로 따라 한다. 플래시가 없는 렌즈에서는 숨긴다.
    var mirror by remember { mutableStateOf(prefs.getLong(KEY_RX_MIRROR, 0L) == 1L) }
    val canMirror = lens.hasFlash
    val camera = remember { MorseCamera(ctx) }
    // 수신 상태는 프레임마다 바뀌므로 그것을 그리는 작은 화면 조각에서만 읽는다. 여기서 읽으면 화면 전체가 초당 30번 다시 그려진다.
    val calibrating by camera.calibrating.collectAsStateWithLifecycle()
    val listening by camera.listening.collectAsStateWithLifecycle()
    val lensFailed = stringResource(R.string.mr_lens_failed)

    DisposableEffect(camera, selected) {
        camera.onFinished = { addReceived(it) }
        camera.onFailed = {
            if (selected != mainIndex) {
                ctx.toast(lensFailed)
                selected = mainIndex
            } else {
                failed = true
            }
        }
        onDispose {}
    }
    DisposableEffect(camera) { onDispose { camera.release() } }
    LaunchedEffect(camera, lens, mirror, canMirror) {
        if (!mirror || !canMirror) {
            camera.setMirrorTorch(false)
            return@LaunchedEffect
        }
        // 듣는 중에 불빛을 켜짐으로 보는 동안만 켠다.
        combine(camera.state, camera.listening) { s, l -> l && s.isOn }.distinctUntilChanged().collect { camera.setMirrorTorch(it) }
    }
    LaunchedEffect(camera, expectedWpm) { camera.setExpectedUnitMs(morseUnitMs(expectedWpm).toDouble()) }

    // 화면이 돌면 카메라를 다시 열고 노출을 새로 맞춰야 해 읽던 문구가 끊긴다. 신호를 보는 동안에는 화면도 켜 둔다.
    DisposableEffect(activity) {
        val before = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        view.keepScreenOn = true
        onDispose {
            before?.let { activity?.requestedOrientation = it }
            view.keepScreenOn = false
        }
    }
    val orientation = LocalConfiguration.current.orientation
    val displayDegrees = remember(orientation) {
        when (view.display?.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
    }
    val rotation = (lens.sensorOrientation - displayDegrees + 360) % 360
    val sizes = lens.sizes
    val aspect = if (rotation % 180 == 0) sizes.preview.width.toFloat() / sizes.preview.height
    else sizes.preview.height.toFloat() / sizes.preview.width

    var surface by remember { mutableStateOf<Surface?>(null) }
    var surfaceSize by remember { mutableStateOf<FrameSize?>(null) }
    val ready = surface != null && surfaceSize == sizes.preview
    LifecycleResumeEffect(lens, ready, attempt) {
        val target = surface
        if (ready && target != null) {
            failed = false
            camera.setZoom(zoom)
            camera.start(lens, target)
        }
        onPauseOrDispose { camera.stop() }
    }

    // 스크롤 없이 한 화면에 둔다. 미리보기가 남는 높이를 모두 쓰고, 렌즈 단추는 미리보기 위에 겹치며, 조작부는 그 아래에 붙인다.
    Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).background(Color.Black), contentAlignment = Alignment.Center) {
            val height = min(maxWidth / aspect, maxHeight)
            val width = height * aspect
            Box(Modifier.size(width, height)) {
                AndroidView(
                    factory = { c ->
                        SurfaceView(c).also { sv ->
                            sv.holder.addCallback(object : SurfaceHolder.Callback {
                                override fun surfaceCreated(holder: SurfaceHolder) = Unit
                                override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
                                    surface = holder.surface
                                    surfaceSize = FrameSize(w, h)
                                }
                                override fun surfaceDestroyed(holder: SurfaceHolder) {
                                    surface = null
                                    surfaceSize = null
                                }
                            })
                        }
                    },
                    update = { it.holder.setFixedSize(sizes.preview.width, sizes.preview.height) },
                    modifier = Modifier.fillMaxSize(),
                )
                PreviewOverlay(camera.state, listening)
                LensSwitcher(lenses, lens.option.zoom * zoom, Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp)) { i ->
                    // 지금 렌즈의 단추를 누르면 줌을 그 렌즈의 1배로 되돌린다. 줌으로 다른 단추가 켜져 있어도 눌린 단추가 다시 켜진다.
                    if (i == selected) {
                        zoom = 1f.coerceIn(lens.zoomMin, lens.zoomMax)
                        camera.setZoom(zoom)
                    } else selected = i
                }
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (failed) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.mr_error), color = Amber, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { failed = false; attempt++ }) { Text(stringResource(R.string.mr_retry)) }
                }
            } else {
                // 카메라가 닫히거나 열지 못한 동안에도 노출을 맞추는 중으로 남으므로, 오류가 보일 때는 상태를 적지 않는다.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { StatusLine(camera, listening, calibrating) }
                    if (canMirror) {
                        Text(stringResource(R.string.mr_mirror), fontSize = 13.sp, maxLines = 1)
                        Switch(
                            checked = mirror,
                            onCheckedChange = {
                                mirror = it
                                prefs.putLong(KEY_RX_MIRROR, if (it) 1L else 0L)
                            },
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = { if (listening) camera.stopListening() else camera.startListening() },
                    // 카메라가 노출을 다 맞추기 전에 누르면 카메라가 열리면서 바로 정지된다.
                    enabled = listening || (!calibrating && !failed),
                    colors = if (listening) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error) else ButtonDefaults.buttonColors(),
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(if (listening) R.string.mr_stop else R.string.mr_start), maxLines = 1) }
                OutlinedButton(onClick = { camera.recalibrate() }, enabled = !calibrating && !failed, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.mr_recalibrate), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            SignalGraph(camera.state, listening, Modifier.fillMaxWidth().height(40.dp))
            // 렌즈가 줌을 받지 않으면 막아 두되 숨기지 않는다. 배율은 일반 렌즈를 1로 잡은 값이다.
            val canZoom = lens.zoomMax > lens.zoomMin * 1.05f
            SliderRow(stringResource(R.string.mr_zoom, zoomLabel(lens.option.zoom * zoom))) {
                Slider(
                    value = zoom,
                    onValueChange = {
                        zoom = it
                        camera.setZoom(it)
                    },
                    valueRange = lens.zoomMin..(if (canZoom) lens.zoomMax else lens.zoomMin + 1f),
                    enabled = canZoom,
                )
            }
            SliderRow(stringResource(R.string.mr_speed_short, expectedWpm)) {
                Slider(
                    value = expectedWpm.toFloat(),
                    onValueChange = { expectedWpm = it.roundToInt().coerceIn(MORSE_WPM_MIN, MORSE_WPM_MAX) },
                    onValueChangeFinished = { prefs.putLong(KEY_RX_WPM, expectedWpm.toLong()) },
                    valueRange = MORSE_WPM_MIN.toFloat()..MORSE_WPM_MAX.toFloat(),
                    steps = MORSE_WPM_MAX - MORSE_WPM_MIN - 1,
                )
            }
            ReceivedBox(receivedMessages, listening, camera.state) { camera.clearText() }
        }
    }
}

/** 받은 문구들. 듣는 중이면 지금 읽는 문구를 맨 위에 둔다. */
@Composable
private fun ReceivedBox(received: MutableList<String>, listening: Boolean, state: StateFlow<ReceiveState>, onClear: () -> Unit) {
    // 받은 문구가 늘어도 배치가 밀리지 않게 높이를 정해 두고 그 안에서만 스크롤한다.
    Column(
        Modifier
            .fillMaxWidth()
            .height(RECEIVED_HEIGHT)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
            .padding(start = 14.dp, end = 4.dp, bottom = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(40.dp)) {
            Text(stringResource(R.string.mr_received), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (received.isNotEmpty() || listening) {
                TextButton(onClick = {
                    received.clear()
                    onClear()
                }) { Text(stringResource(R.string.mr_clear)) }
            }
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(end = 10.dp)) {
            if (listening) LiveRow(state, showEmpty = received.isEmpty())
            else if (received.isEmpty()) Text(stringResource(R.string.mr_received_empty), fontSize = 14.sp)
            received.forEach { ReceivedRow(it, null) }
        }
    }
}

/** 받은 문구를 목록 맨 앞에 넣는다. 오래된 것은 [MAX_RECEIVED]개를 넘으면 지운다. */
private fun addReceived(text: String) {
    receivedMessages.add(0, text)
    if (receivedMessages.size > MAX_RECEIVED) receivedMessages.removeAt(receivedMessages.lastIndex)
}

/**
 * 마이크로 삐 소리 모스를 받는다. 불빛 수신과 같은 해독기를 쓰고, 받은 문구도 같은 목록에 쌓는다.
 * 마이크는 화면이 보이는 동안만 연다.
 */
@Composable
private fun SoundReceiverContent() {
    val ctx = LocalContext.current
    val view = LocalView.current
    val prefs = LocalApp.current.prefs
    val mic = remember { MorseMic(ctx) }
    val listening by mic.listening.collectAsStateWithLifecycle()
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var expectedWpm by remember {
        mutableIntStateOf(prefs.getLong(KEY_RX_WPM, MORSE_WPM_DEFAULT.toLong()).toInt().coerceIn(MORSE_WPM_MIN, MORSE_WPM_MAX))
    }

    DisposableEffect(mic) {
        mic.onFinished = { addReceived(it) }
        mic.onFailed = { failed = true }
        onDispose { mic.release() }
    }
    LaunchedEffect(mic, expectedWpm) { mic.setExpectedUnitMs(morseUnitMs(expectedWpm).toDouble()) }
    // 화면이 꺼지면 마이크도 닫혀 읽던 문구가 끊긴다.
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    LifecycleResumeEffect(mic, attempt) {
        failed = false
        mic.start()
        onPauseOrDispose { mic.stop() }
    }

    Column(
        Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SoundPanel(mic, listening, Modifier.fillMaxWidth().weight(1f))
        if (failed) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.mr_sound_error), color = Amber, fontSize = 13.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.mr_retry)) }
            }
        } else {
            SoundStatusLine(mic, listening)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = { if (listening) mic.stopListening() else mic.startListening() },
                enabled = listening || !failed,
                colors = if (listening) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error) else ButtonDefaults.buttonColors(),
                modifier = Modifier.weight(1f),
            ) { Text(stringResource(if (listening) R.string.mr_stop else R.string.mr_start), maxLines = 1) }
            OutlinedButton(onClick = { mic.relearn() }, enabled = !failed, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.mr_sound_relearn), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        SignalGraph(mic.state, listening, Modifier.fillMaxWidth().height(40.dp))
        SliderRow(stringResource(R.string.mr_speed_short, expectedWpm)) {
            Slider(
                value = expectedWpm.toFloat(),
                onValueChange = { expectedWpm = it.roundToInt().coerceIn(MORSE_WPM_MIN, MORSE_WPM_MAX) },
                onValueChangeFinished = { prefs.putLong(KEY_RX_WPM, expectedWpm.toLong()) },
                valueRange = MORSE_WPM_MIN.toFloat()..MORSE_WPM_MAX.toFloat(),
                steps = MORSE_WPM_MAX - MORSE_WPM_MIN - 1,
            )
        }
        ReceivedBox(receivedMessages, listening, mic.state) { mic.clearText() }
    }
}

/** 미리보기 대신 보이는 판. 소리를 켜짐으로 듣는 동안 큰 등을 밝히고, 귀를 맞춘 주파수와 읽은 줄을 띄운다. */
@Composable
private fun SoundPanel(mic: MorseMic, listening: Boolean, modifier: Modifier) {
    val state by mic.state.collectAsStateWithLifecycle()
    val hz by mic.toneHz.collectAsStateWithLifecycle()
    val lit = listening && state.isOn
    Column(
        modifier.background(Color.Black, RoundedCornerShape(16.dp)).padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
    ) {
        Canvas(Modifier.size(72.dp)) {
            val radius = size.minDimension / 2
            if (lit) drawCircle(DecodedColor, radius)
            drawCircle(Color.White, radius - 1.5.dp.toPx(), style = Stroke(3.dp.toPx()))
        }
        Text(hz?.let { "$it Hz" } ?: "– Hz", color = Color.White, fontSize = 15.sp, style = LtrMono)
        val line = lastLine(state.decoded)
        if (listening && line.isNotEmpty()) {
            Text(
                line,
                color = DecodedColor,
                fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold,
                style = LtrMono,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.StartEllipsis,
            )
        } else if (!listening) {
            Text(stringResource(R.string.mr_sound_hint), color = Color.White.copy(alpha = 0.75f), fontSize = 13.sp, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun SoundStatusLine(mic: MorseMic, listening: Boolean) {
    val state by mic.state.collectAsStateWithLifecycle()
    val hz by mic.toneHz.collectAsStateWithLifecycle()
    val wpm = state.decoded.wpm
    val status = when {
        !listening -> stringResource(R.string.mr_sound_paused)
        !state.hasSignal -> stringResource(R.string.mr_sound_listen)
        wpm != null -> stringResource(R.string.mr_live, wpm)
        else -> hz?.let { stringResource(R.string.mr_sound_found, it) } ?: stringResource(R.string.mr_sound_listen)
    }
    Text(status, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = if (listening && state.hasSignal) DecodedColor else Color.Unspecified)
}

/** 이름표와 슬라이더를 한 줄에 둔다. 이름표 폭을 고정해 두 슬라이더가 나란히 선다. */
@Composable
private fun SliderRow(label: String, slider: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(112.dp))
        Box(Modifier.weight(1f)) { slider() }
    }
}

/** 카메라 앱처럼 미리보기 아래쪽에 배율만 적은 동그란 단추를 늘어놓는다. */
@Composable
private fun LensSwitcher(lenses: List<LensHardware>, magnification: Float, modifier: Modifier, onSelect: (Int) -> Unit) {
    // 고른 렌즈가 아니라 지금 배율을 따라 켠다. 줌으로 기기가 렌즈를 바꾸면 단추도 함께 옮겨 간다.
    val active = remember(lenses, magnification) { activeLensIndex(lenses.map { it.option.zoom }, magnification) }
    Row(
        modifier
            .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(50))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        lenses.forEachIndexed { i, hardware ->
            val on = i == active
            val name = stringResource(lensTitle(hardware.option.kind), zoomLabel(hardware.option.zoom))
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(if (on) Amber else Color.Transparent)
                    .selectable(selected = on, role = Role.RadioButton) { onSelect(i) }
                    .semantics { contentDescription = name },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    zoomLabel(hardware.option.zoom),
                    color = if (on) Color.Black else Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

private fun lensTitle(kind: LensKind): Int = when (kind) {
    LensKind.ULTRA_WIDE -> R.string.mr_lens_ultra
    LensKind.MAIN -> R.string.mr_lens_main
    LensKind.TELE -> R.string.mr_lens_tele
}

@Composable
private fun ReceivedRow(text: String, caption: String?) {
    val ctx = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            if (text.isNotEmpty()) Text(text, fontSize = 17.sp, fontWeight = FontWeight.Bold, style = LtrMono)
            if (caption != null) Text(caption, fontSize = 12.sp, color = DecodedColor, style = LtrMono)
        }
        if (text.isNotEmpty()) {
            IconButton(onClick = { ctx.copyText(text, text) }) {
                Icon(Icons.Default.ContentCopy, stringResource(R.string.mr_copy))
            }
        }
    }
}

/** 미리보기 위에 그리는 것들. 프레임마다 바뀌는 수신 상태를 이 조각에서만 읽는다. */
@Composable
private fun BoxScope.PreviewOverlay(flow: StateFlow<ReceiveState>, listening: Boolean) {
    val state by flow.collectAsStateWithLifecycle()
    val lit = listening && state.isOn
    ScanSquare(lit)
    Lamp(lit, Modifier.align(Alignment.TopEnd).padding(10.dp))
    if (listening && (state.moving || state.shaky)) {
        val moving = state.moving
        Text(
            stringResource(if (moving) R.string.mr_banner_moving else R.string.mr_banner_shaky),
            color = if (moving) Color.White else Color.Black,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 10.dp)
                .background(if (moving) MaterialTheme.colorScheme.error else Amber, RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
    val line = lastLine(state.decoded)
    if (listening && line.isNotEmpty()) {
        Text(
            line,
            color = DecodedColor,
            fontSize = 22.sp,
            fontWeight = FontWeight.ExtraBold,
            style = LtrMono,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.StartEllipsis,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 10.dp, end = 10.dp, bottom = 70.dp)
                .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

/**
 * 긴 쉼은 줄을 바꾸므로 마지막 줄만 띄운다. 넘치면 앞쪽을 줄여 방금 읽은 글자가 늘 보이게 한다.
 * 줄을 막 바꿨으면 새 줄은 비어 있다. 앞 줄에 새 점·선을 붙여 보이지 않는다.
 */
private fun lastLine(decoded: MorseDecoded): String =
    (decoded.text.substringAfterLast('\n').trimEnd().takeLast(OVERLAY_TEXT_CHARS) +
        decoded.pending.let { if (it.isEmpty()) "" else " $it" }).trim()

@Composable
private fun StatusLine(camera: MorseCamera, listening: Boolean, calibrating: Boolean) {
    val state by camera.state.collectAsStateWithLifecycle()
    val wpm = state.decoded.wpm
    val status = when {
        calibrating -> stringResource(R.string.mr_calibrating)
        !listening -> stringResource(R.string.mr_paused)
        state.moving -> stringResource(R.string.mr_moving)
        !state.hasSignal -> stringResource(R.string.mr_aim)
        wpm != null -> stringResource(R.string.mr_live, wpm)
        else -> stringResource(R.string.mr_light_found)
    }
    Text(status, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = if (listening && state.hasSignal) DecodedColor else Color.Unspecified)
}

/** 지금 읽고 있는 문구. 아래 점·선은 길어지면 앞을 잘라 최근 것만 둔다. */
@Composable
private fun LiveRow(flow: StateFlow<ReceiveState>, showEmpty: Boolean) {
    val state by flow.collectAsStateWithLifecycle()
    val decoded = state.decoded
    val morse = (decoded.morse + " " + decoded.pending).trim()
    val caption = if (morse.length > LIVE_CAPTION_CHARS) "…" + morse.takeLast(LIVE_CAPTION_CHARS) else morse
    if (decoded.text.isNotEmpty() || caption.isNotEmpty()) ReceivedRow(decoded.text, caption)
    else if (showEmpty) Text(stringResource(R.string.mr_received_empty), fontSize = 14.sp)
}

/**
 * [LightMeter]가 재는 가운데 네모. 미리보기와 분석 프레임은 비율이 같고 네모는 돌려도 그대로이므로,
 * 미리보기 짧은 변의 [ROI_FRACTION]이 곧 재는 범위다. 밖은 어둡게 덮는다.
 */
@Composable
private fun ScanSquare(lit: Boolean) {
    Canvas(Modifier.fillMaxSize()) {
        val side = minOf(size.width, size.height) * ROI_FRACTION
        val left = (size.width - side) / 2
        val top = (size.height - side) / 2
        clipRect(left, top, left + side, top + side, ClipOp.Difference) { drawRect(Color.Black.copy(alpha = 0.35f)) }
        drawRect(if (lit) DecodedColor else Color.White, Offset(left, top), Size(side, side), style = Stroke(2.dp.toPx()))
    }
}

/** 불빛을 켜짐으로 보는 동안 밝힌다. 보내는 쪽의 깜빡임과 맞는지 눈으로 견줄 수 있다. */
@Composable
private fun Lamp(lit: Boolean, modifier: Modifier) {
    Canvas(modifier.size(18.dp)) {
        val radius = size.minDimension / 2
        if (lit) drawCircle(DecodedColor, radius)
        drawCircle(Color.White, radius, style = Stroke(2.dp.toPx()))
    }
}

/** 최근 밝기와 켜짐 문턱. 오른쪽이 지금이다. */
@Composable
private fun SignalGraph(flow: StateFlow<ReceiveState>, listening: Boolean, modifier: Modifier) {
    val state by flow.collectAsStateWithLifecycle()
    val line = MaterialTheme.colorScheme.onSurface
    val frame = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier) {
        drawRect(frame, style = Stroke(1.dp.toPx()))
        val levels = state.levels
        if (!listening || levels.size < 2) return@Canvas
        var lo = levels.min()
        var hi = levels.max()
        if (state.hasSignal) {
            lo = minOf(lo, state.low)
            hi = maxOf(hi, state.high)
        }
        if (hi - lo < MIN_GRAPH_SPAN) {
            val mid = (hi + lo) / 2
            lo = mid - MIN_GRAPH_SPAN / 2
            hi = mid + MIN_GRAPH_SPAN / 2
        }
        val pad = 4.dp.toPx()
        fun y(v: Float) = pad + (size.height - 2 * pad) * (1 - (v - lo) / (hi - lo))
        val step = size.width / (LEVEL_HISTORY - 1)
        val path = Path()
        levels.forEachIndexed { i, v ->
            val x = size.width - (levels.size - 1 - i) * step
            if (i == 0) path.moveTo(x, y(v)) else path.lineTo(x, y(v))
        }
        drawPath(path, line, style = Stroke(1.5.dp.toPx()))
        if (state.hasSignal) {
            val ty = y(state.threshold)
            drawLine(
                Amber,
                Offset(0f, ty),
                Offset(size.width, ty),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
            )
        }
    }
}
