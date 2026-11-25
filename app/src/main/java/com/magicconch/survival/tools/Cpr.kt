package com.magicconch.survival.tools

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import com.magicconch.survival.ui.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import com.magicconch.survival.ui.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicconch.survival.R
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Switch
import com.magicconch.survival.i18n.AppLocale
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.rememberSpeaker
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.Moss
import com.magicconch.survival.ui.Sos
import com.magicconch.survival.ui.dial
import kotlinx.coroutines.delay

private const val BPM = 110
private const val CPR_VOICE = "cpr_voice"

@Composable
fun CprScreen(autoStart: Boolean = false) {
    val ctx = LocalContext.current
    val res = LocalResources.current
    val view = LocalView.current
    val em = rememberEmergency()
    // 긴급 진입(상황 화면·위젯·바로가기)에서는 누르는 단계를 하나 줄여 들어오자마자 박자를 시작한다.
    var running by remember { mutableStateOf(autoStart) }
    var count by remember { mutableIntStateOf(0) }       // 1..30 주기 내 압박 횟수
    var total by remember { mutableIntStateOf(0) }
    var pulse by remember { mutableStateOf(false) }
    var startedAt by remember { mutableStateOf(0L) }
    var elapsed by remember { mutableIntStateOf(0) }

    // 미디어 음량이 0이어도 들리도록 알람 음량으로 낸다.
    val prefs = LocalApp.current.prefs
    var voice by remember { mutableStateOf(prefs.getString(CPR_VOICE, "1") == "1") }
    val speaker = rememberSpeaker()
    val lang = AppLocale.effectiveCode(prefs.language)
    val tone = remember { runCatching { ToneGenerator(AudioManager.STREAM_ALARM, 100) }.getOrNull() }
    val vib = remember { runCatching { ctx.getSystemService(Vibrator::class.java) }.getOrNull() }
    DisposableEffect(Unit) { onDispose { tone?.release(); view.keepScreenOn = false } }
    DisposableEffect(running) { view.keepScreenOn = running; onDispose { } }

    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        startedAt = SystemClock.elapsedRealtime()
        val interval = 60_000.0 / BPM
        var next = SystemClock.elapsedRealtime().toDouble()
        while (true) {
            total++
            count = (total - 1) % 30 + 1
            pulse = !pulse
            // 30회째는 높은 음으로 한 사이클 끝을 알림
            tone?.startTone(if (count == 30) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_BEEP, 60)
            runCatching { vib?.vibrate(VibrationEffect.createOneShot(35, VibrationEffect.DEFAULT_AMPLITUDE)) }
            if (voice) {
                // 화면을 볼 수 없으니 주기 끝과 교대 시점을 말로 알린다. 음성 데이터가 없으면 소리만 난다.
                if (total % 220 == 0) speaker.speak(res.getString(R.string.tl_cpr_swap), lang)
                else if (count == 30) speaker.speak(res.getString(R.string.tl_cpr_30done), lang)
            }
            elapsed = ((SystemClock.elapsedRealtime() - startedAt) / 1000).toInt()
            next += interval
            delay((next - SystemClock.elapsedRealtime()).toLong().coerceAtLeast(1))
        }
    }

    val twoMinCycles = total / 220
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        com.magicconch.survival.ui.ToolTitle(stringResource(R.string.tl_cpr_title, BPM))
        Text(em.localize(stringResource(R.string.tl_cpr_warn)), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)

        Box(Modifier.size(220.dp).background(if (running && pulse) Sos else Sos.copy(alpha = 0.55f), CircleShape), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (running) "$count" else stringResource(R.string.tl_cpr_idle), fontSize = 64.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                Text("/ 30", fontSize = 16.sp, color = Color.White)
            }
        }

        Button(
            onClick = { if (running) running = false else { total = 0; count = 0; running = true } },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = if (running) MaterialTheme.colorScheme.surfaceVariant else Sos,
                contentColor = if (running) MaterialTheme.colorScheme.onSurface else Color.White),
        ) { Text(stringResource(if (running) R.string.tl_cpr_stop else R.string.tl_cpr_start), fontSize = 20.sp, modifier = Modifier.padding(8.dp)) }

        if (running) {
            Text(stringResource(R.string.tl_cpr_elapsed, elapsed / 60, elapsed % 60, total), fontSize = 15.sp)
            if (count == 30) Text(stringResource(R.string.tl_cpr_30done), color = Amber, textAlign = TextAlign.Center)
            if (twoMinCycles > 0 && total % 220 in 0..20) Text(stringResource(R.string.tl_cpr_swap), color = Moss, fontWeight = FontWeight.Bold)
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.sp_cpr_voice), Modifier.weight(1f))
            Switch(checked = voice, onCheckedChange = { voice = it; prefs.putString(CPR_VOICE, if (it) "1" else "0"); if (!it) speaker.stop() })
        }
        OutlinedButton(onClick = { ctx.dial(em.primary) }, modifier = Modifier.fillMaxWidth()) { Text(dialLabel(stringResource(R.string.tl_dial_119), em.primary)) }
    }
}
