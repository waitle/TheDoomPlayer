package com.magicconch.survival.tools

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.Sos
import com.magicconch.survival.ui.dial
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** (켜짐 여부, 단위 길이 수) 목록 */
private typealias Pattern = List<Pair<Boolean, Int>>

private val MORSE = mapOf(
    'A' to ".-", 'B' to "-...", 'C' to "-.-.", 'D' to "-..", 'E' to ".", 'F' to "..-.", 'G' to "--.", 'H' to "....",
    'I' to "..", 'J' to ".---", 'K' to "-.-", 'L' to ".-..", 'M' to "--", 'N' to "-.", 'O' to "---", 'P' to ".--.",
    'Q' to "--.-", 'R' to ".-.", 'S' to "...", 'T' to "-", 'U' to "..-", 'V' to "...-", 'W' to ".--", 'X' to "-..-",
    'Y' to "-.--", 'Z' to "--..", '0' to "-----", '1' to ".----", '2' to "..---", '3' to "...--", '4' to "....-",
    '5' to ".....", '6' to "-....", '7' to "--...", '8' to "---..", '9' to "----.",
)

private fun morsePattern(text: String): Pattern {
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

private val SOS_PATTERN: Pattern = morsePattern("SOS")

private fun torchCameraId(ctx: Context): String? = runCatching {
    val cm = ctx.getSystemService(CameraManager::class.java)
    cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
}.getOrNull()

@Composable
fun SosScreen() {
    val ctx = LocalContext.current
    val view = LocalView.current
    var torch by remember { mutableStateOf(false) }
    var strobe by remember { mutableStateOf(false) }
    var siren by remember { mutableStateOf(false) }
    var maxVol by remember { mutableStateOf(true) }
    var flashOn by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf("") }
    var useCustom by remember { mutableStateOf(false) }

    val camId = remember { torchCameraId(ctx) }
    val pattern = remember(useCustom, custom) { if (useCustom && custom.isNotBlank()) morsePattern(custom).ifEmpty { SOS_PATTERN } else SOS_PATTERN }
    val unitMs = 260L

    DisposableEffect(torch, strobe, siren) {
        view.keepScreenOn = torch || strobe || siren
        onDispose { view.keepScreenOn = false }
    }

    LaunchedEffect(torch, strobe, pattern) {
        if (!torch && !strobe) return@LaunchedEffect
        val cm = ctx.getSystemService(CameraManager::class.java)
        try {
            while (true) {
                for ((on, u) in pattern) {
                    if (torch && camId != null) runCatching { cm.setTorchMode(camId, on) }
                    if (strobe) flashOn = on
                    delay(u * unitMs)
                }
            }
        } finally {
            if (camId != null) runCatching { cm.setTorchMode(camId, false) }
            flashOn = false
        }
    }

    DisposableEffect(siren, maxVol) {
        var track: AudioTrack? = null
        var am: AudioManager? = null
        var prevVol = -1
        if (siren) {
            am = ctx.getSystemService(AudioManager::class.java)
            if (maxVol) {
                prevVol = am.getStreamVolume(AudioManager.STREAM_ALARM)
                am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
            }
            track = buildSiren()
            track.play()
        }
        onDispose {
            runCatching { track?.stop(); track?.release() }
            if (prevVol >= 0) runCatching { am?.setStreamVolume(AudioManager.STREAM_ALARM, prevVol, 0) }
        }
    }

    Column(
        Modifier.fillMaxSize().background(if (strobe && flashOn) Color.White else MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val fg = if (strobe && flashOn) Color.Black else MaterialTheme.colorScheme.onSurface
        Text("SOS 구조 신호", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = fg)
        Text("먼저 119(해상 122)로 연락해 보세요. 통화가 안 될 땐 이 신호를 보내세요.", fontSize = 13.sp, color = fg)

        BigToggle(
            title = if (camId == null) "손전등 SOS (이 기기엔 플래시 없음)" else "손전등 SOS (모스 · · · — — — · · ·)",
            on = torch, enabled = camId != null,
        ) { torch = it }
        BigToggle("화면 점멸 SOS (밤에 멀리서도 보임)", on = strobe) { strobe = it }
        BigToggle("사이렌 (경보음)", on = siren) { siren = it }

        InfoCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("사이렌 시 볼륨 최대로", Modifier.weight(1f))
                Switch(checked = maxVol, onCheckedChange = { maxVol = it })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("직접 입력한 문구를 모스로 송출", Modifier.weight(1f))
                Switch(checked = useCustom, onCheckedChange = { useCustom = it })
            }
            if (useCustom) OutlinedTextField(
                value = custom, onValueChange = { custom = it.filter { c -> c.isLetterOrDigit() || c == ' ' }.take(30) },
                label = { Text("영문·숫자 (예: HELP)") }, singleLine = true,
            )
        }

        OutlinedButton(onClick = { ctx.dial("119") }, modifier = Modifier.fillMaxWidth()) { Text("📞 119 다이얼 열기") }

        InfoCard {
            Text("국제 조난 신호 요령", fontWeight = FontWeight.Bold, color = Amber)
            Text("• 호루라기·거울·불빛: 3번 연속(짧게) → 잠시 쉬고 반복\n• 큰 모양(X, SOS, 화살표)을 눈·모래·풀밭에 눈에 띄게\n• 선명한 색 천·불 연기는 낮에, 불빛은 밤에\n• 헬기가 보이면 두 팔을 Y자로 올려 '도움 필요'를 표시\n• 배터리가 아깝다면 저녁·새벽처럼 주변이 조용할 때만 사용", fontSize = 14.sp)
        }
    }
}

@Composable
private fun BigToggle(title: String, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Button(
        onClick = { onChange(!on) }, enabled = enabled,
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        colors = ButtonDefaults.buttonColors(containerColor = if (on) Sos else MaterialTheme.colorScheme.surfaceVariant,
            contentColor = if (on) Color.White else MaterialTheme.colorScheme.onSurface),
    ) { Text((if (on) "■ 중지 · " else "▶ 시작 · ") + title, fontSize = 15.sp, modifier = Modifier.padding(vertical = 10.dp)) }
}

private fun buildSiren(): AudioTrack {
    val sr = 22050
    val n = sr * 2
    val buf = ShortArray(n)
    var phase = 0.0
    for (i in 0 until n) {
        val t = i.toDouble() / n
        val f = 700.0 + 800.0 * (0.5 - 0.5 * cos(2 * PI * t))
        phase += 2 * PI * f / sr
        buf[i] = (sin(phase) * Short.MAX_VALUE * 0.9).toInt().toShort()
    }
    val track = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
        .setBufferSizeInBytes(n * 2)
        .setTransferMode(AudioTrack.MODE_STATIC)
        .build()
    track.write(buf, 0, n)
    track.setLoopPoints(0, n, -1)
    return track
}
