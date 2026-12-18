package com.magicconch.survival.tools

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import com.magicconch.survival.ui.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import com.magicconch.survival.ui.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.magicconch.survival.R
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.Sos
import com.magicconch.survival.ui.dial
import com.magicconch.survival.ui.tick
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** (켜짐 여부, 단위 길이 수) 목록 */
internal typealias Pattern = List<Pair<Boolean, Int>>

internal val MORSE = mapOf(
    'A' to ".-", 'B' to "-...", 'C' to "-.-.", 'D' to "-..", 'E' to ".", 'F' to "..-.", 'G' to "--.", 'H' to "....",
    'I' to "..", 'J' to ".---", 'K' to "-.-", 'L' to ".-..", 'M' to "--", 'N' to "-.", 'O' to "---", 'P' to ".--.",
    'Q' to "--.-", 'R' to ".-.", 'S' to "...", 'T' to "-", 'U' to "..-", 'V' to "...-", 'W' to ".--", 'X' to "-..-",
    'Y' to "-.--", 'Z' to "--..", '0' to "-----", '1' to ".----", '2' to "..---", '3' to "...--", '4' to "....-",
    '5' to ".....", '6' to "-....", '7' to "--...", '8' to "---..", '9' to "----.",
)

/** 모스로 보낼 수 없는 글자를 입력 단계에서 걸러, 입력한 글자 일부만 몰래 빠지는 일이 없게 한다. */
internal fun keepMorseChars(text: String): String =
    text.filter { it == ' ' || it.uppercaseChar() in MORSE }.take(30)

internal fun morsePattern(text: String): Pattern {
    val out = ArrayList<Pair<Boolean, Int>>()
    val words = text.uppercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    words.forEachIndexed { wi, w ->
        val letters = w.mapNotNull { MORSE[it] }
        letters.forEachIndexed { li, code ->
            code.forEachIndexed { ci, ch ->
                out += true to (if (ch == '.') 1 else 3)
                if (ci < code.length - 1) out += false to 1
            }
            if (li < letters.size - 1) out += false to 3
        }
        if (wi < words.size - 1) out += false to 7
    }
    out += false to 7
    return out
}

internal val SOS_PATTERN: Pattern = morsePattern("SOS")

internal fun torchCameraId(ctx: Context): String? = runCatching {
    val cm = ctx.getSystemService(CameraManager::class.java)
    cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
}.getOrNull()

/** 손전등 밝기 단계 수. Android 13 미만이거나 기기가 지원하지 않으면 1(조절 불가)이다. */
internal fun torchMaxLevel(ctx: Context, camId: String?): Int {
    if (camId == null || Build.VERSION.SDK_INT < 33) return 1
    return runCatching {
        ctx.getSystemService(CameraManager::class.java).getCameraCharacteristics(camId)
            .get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL)
    }.getOrNull() ?: 1
}

internal fun CameraManager.setTorch(camId: String, on: Boolean, level: Int, maxLevel: Int) {
    if (on && maxLevel > 1 && Build.VERSION.SDK_INT >= 33) turnOnTorchWithStrengthLevel(camId, level.coerceIn(1, maxLevel))
    else setTorchMode(camId, on)
}

internal const val KEY_TORCH_LEVEL = "sos_torch_level"
internal const val KEY_MORSE_WPM = "sos_morse_wpm"
internal const val MORSE_WPM_MIN = 3
internal const val MORSE_WPM_MAX = 15
internal const val MORSE_WPM_DEFAULT = 5

/** 표준 단어 PARIS를 기준으로 분당 단어 수를 점 하나의 길이로 바꾼다. */
internal fun morseUnitMs(wpm: Int): Long = 1200L / wpm.coerceIn(MORSE_WPM_MIN, MORSE_WPM_MAX)

/** [pattern]을 끝없이 되풀이한다. 취소될 때 [emit]으로 끈다. [unitMs]를 칸마다 읽어 보내는 중에도 속도를 바꿀 수 있다. */
internal suspend fun playPattern(pattern: Pattern, unitMs: () -> Long, emit: (Boolean) -> Unit) {
    try {
        while (true) {
            for ((on, u) in pattern) {
                emit(on)
                delay(u * unitMs())
            }
        }
    } finally {
        emit(false)
    }
}

/**
 * 구조 신호 화면. 신호 자체는 [SosSignal] 이 돌리므로 이 화면을 떠나거나 화면을 꺼도 손전등과 사이렌은 이어진다.
 * 화면 점멸만 이 화면이 보이는 동안 돈다.
 */
/** 깜박이는 점만 따로 두어, 신호가 켜지고 꺼질 때마다 SOS 화면 전체가 다시 그려지지 않게 한다. */
@Composable
private fun SosBlinkDot(idle: Boolean) {
    val lit = SosSignal.torchLit || SosSignal.screenLit || idle
    Box(Modifier.size(14.dp).background(if (lit) Sos else Sos.copy(alpha = 0.25f), CircleShape))
}

@Composable
fun SosScreen() {
    val ctx = LocalContext.current
    val prefs = LocalApp.current.prefs
    remember { SosSignal.load(ctx); true }
    var custom by remember { mutableStateOf("") }

    val camId = SosSignal.camId
    val maxLevel = SosSignal.maxLevel
    val torch = SosSignal.torch
    val screen = SosSignal.screen
    val siren = SosSignal.siren
    val active = SosSignal.active
    val customPattern = remember(custom) { morsePattern(custom).takeIf { p -> p.any { it.first } } }

    fun toggleAll() {
        if (SosSignal.active) SosSignal.stopAll(ctx) else SosSignal.startAll(ctx)
        ctx.tick(60)
    }

    // 화면 점멸은 보고 있을 때만 뜻이 있다. 떠나면 끄고, 손전등과 사이렌은 그대로 둔다.
    DisposableEffect(Unit) { onDispose { SosSignal.updateScreen(null) } }

    if (screen != null) StrobeDialog(onStop = { SosSignal.updateScreen(null); ctx.tick() })

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        com.magicconch.survival.ui.ToolTitle(stringResource(R.string.tl_sos_title))
        Text(rememberEmergency().localize(stringResource(R.string.tl_sos_call_first)), fontSize = 13.sp)

        Button(
            onClick = { toggleAll() }, modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (active) MaterialTheme.colorScheme.surfaceVariant else Sos,
                contentColor = if (active) MaterialTheme.colorScheme.onSurface else Color.White,
            ),
        ) {
            Text(
                stringResource(if (active) R.string.ux_sos_all_off else R.string.ux_sos_all_on),
                fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, modifier = Modifier.padding(vertical = 14.dp),
            )
        }
        if (active) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // 실제 신호와 같은 박자로 깜박여, 보내는 중인지와 무엇을 보내는지를 눈으로 확인하게 한다.
                SosBlinkDot(idle = torch == null && screen == null)
                Text(stringResource(R.string.ux_sos_sending), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Sos)
            }
        }

        BigToggle(
            title = stringResource(if (camId == null) R.string.tl_sos_torch_noflash else R.string.tl_sos_torch),
            on = torch === SOS_PATTERN, enabled = camId != null,
        ) { SosSignal.setTorch(ctx, if (it) SOS_PATTERN else null) }
        BigToggle(stringResource(R.string.tl_sos_strobe), on = screen === SOS_PATTERN) { SosSignal.updateScreen(if (it) SOS_PATTERN else null) }
        BigToggle(stringResource(R.string.tl_sos_siren), on = siren) { SosSignal.setSiren(ctx, it) }
        if (SosSignal.sirenFailed) Text(stringResource(R.string.tl_sos_siren_failed), color = MaterialTheme.colorScheme.error)
        if (SosSignal.sirenThermalLimited) Text(stringResource(R.string.tl_sos_siren_hot), color = Amber)

        InfoCard {
            Text(stringResource(R.string.tl_sos_custom_morse), fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = custom, onValueChange = { custom = keepMorseChars(it) },
                label = { Text(stringResource(R.string.tl_sos_custom_hint)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
            )
            // 누른 순간의 문구를 보낸다. 보내는 중에 글자를 고쳐도 신호가 끊겨 다시 시작되지 않는다.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val torchCustom = torch != null && torch !== SOS_PATTERN
                val screenCustom = screen != null && screen !== SOS_PATTERN
                BigToggle(
                    stringResource(R.string.tl_sos_custom_torch), on = torchCustom,
                    enabled = camId != null && (torchCustom || customPattern != null), modifier = Modifier.weight(1f),
                ) { SosSignal.setTorch(ctx, if (it) customPattern else null) }
                BigToggle(
                    stringResource(R.string.tl_sos_custom_screen), on = screenCustom,
                    enabled = screenCustom || customPattern != null, modifier = Modifier.weight(1f),
                ) { SosSignal.updateScreen(if (it) customPattern else null) }
            }
        }

        InfoCard {
            val wpm = SosSignal.wpm
            Text(stringResource(R.string.mr_send_speed, wpm, morseUnitMs(wpm).toInt()))
            Slider(
                value = wpm.toFloat(),
                onValueChange = { SosSignal.wpm = it.roundToInt().coerceIn(MORSE_WPM_MIN, MORSE_WPM_MAX) },
                onValueChangeFinished = { prefs.putLong(KEY_MORSE_WPM, SosSignal.wpm.toLong()) },
                valueRange = MORSE_WPM_MIN.toFloat()..MORSE_WPM_MAX.toFloat(),
                steps = MORSE_WPM_MAX - MORSE_WPM_MIN - 1,
            )
        }

        InfoCard {
            if (maxLevel > 1) {
                val level = SosSignal.level
                Text(stringResource(R.string.tl_sos_brightness, level, maxLevel))
                Slider(
                    value = level.toFloat(),
                    onValueChange = { SosSignal.level = it.roundToInt().coerceIn(1, maxLevel) },
                    onValueChangeFinished = { prefs.putLong(KEY_TORCH_LEVEL, SosSignal.level.toLong()) },
                    valueRange = 1f..maxLevel.toFloat(),
                    steps = (maxLevel - 2).coerceAtLeast(0),
                )
            } else if (camId != null) {
                Text(stringResource(R.string.tl_sos_brightness_unsupported), fontSize = 13.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.tl_sos_maxvol), Modifier.weight(1f))
                Switch(checked = SosSignal.maxVol, onCheckedChange = { SosSignal.setMaxVol(ctx, it) })
            }
        }

        rememberEmergency().let { em ->
            OutlinedButton(onClick = { ctx.dial(em.primary) }, modifier = Modifier.fillMaxWidth()) { Text(dialLabel(stringResource(R.string.tl_dial_119), em.primary)) }
        }
    }
}

/**
 * 화면 점멸. 화면 전체를 흰색과 검정으로 번갈아 채우고 밝기를 최대로 올린다.
 * 앱의 밝기·적색 야간 설정과 상관없이 가장 밝게 보여야 하므로 별도 창으로 띄운다. 아무 데나 누르면 멈춘다.
 */
@Composable
private fun StrobeDialog(onStop: () -> Unit) {
    Dialog(onDismissRequest = onStop, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        DisposableEffect(view) {
            (view.parent as? DialogWindowProvider)?.window?.let { w ->
                w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                w.setDimAmount(0f)
                w.attributes = w.attributes.apply { screenBrightness = 1f }
            }
            onDispose { }
        }
        val lit = SosSignal.screenLit
        Box(
            Modifier.fillMaxSize().background(if (lit) Color.White else Color.Black)
                .clickable(interactionSource = null, indication = null, onClick = onStop),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Text(
                stringResource(R.string.ux_sos_tap_stop), fontSize = 18.sp, fontWeight = FontWeight.Bold,
                color = if (lit) Color.Black else Color.White, modifier = Modifier.safeDrawingPadding().padding(40.dp),
            )
        }
    }
}

@Composable
private fun BigToggle(title: String, on: Boolean, enabled: Boolean = true, modifier: Modifier = Modifier.fillMaxWidth(), onChange: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    Button(
        onClick = { ctx.tick(); onChange(!on) }, enabled = enabled,
        modifier = modifier.padding(vertical = 2.dp),
        colors = ButtonDefaults.buttonColors(containerColor = if (on) Sos else MaterialTheme.colorScheme.surfaceVariant,
            contentColor = if (on) Color.White else MaterialTheme.colorScheme.onSurface),
    ) { Text(stringResource(if (on) R.string.tl_sos_stop else R.string.tl_sos_start, title), fontSize = 15.sp, modifier = Modifier.padding(vertical = 10.dp)) }
}

// 파형은 늘 같아서 한 번만 만든다. 켜고 끌 때마다 메인 스레드에서 다시 계산하지 않는다. AudioTrack 은 복사해 가므로 배열은 바뀌지 않는다.
private val sirenPcm: ShortArray by lazy { SirenPcm.generate() }

internal fun buildSiren(): AudioTrack {
    val buf = sirenPcm
    val track = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(SirenPcm.SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
        .setBufferSizeInBytes(buf.size * 2)
        .setTransferMode(AudioTrack.MODE_STATIC)
        .build()
    try {
        check(track.write(buf, 0, buf.size) == buf.size) { "Incomplete siren PCM write" }
        // Loop points count frames, not interleaved channel samples.
        check(track.setLoopPoints(0, SirenPcm.FRAMES, -1) == AudioTrack.SUCCESS)
        return track
    } catch (e: Exception) {
        track.release()
        throw e
    }
}
