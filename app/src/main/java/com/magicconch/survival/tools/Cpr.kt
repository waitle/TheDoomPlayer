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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.Moss
import com.magicconch.survival.ui.Sos
import com.magicconch.survival.ui.dial
import kotlinx.coroutines.delay

private const val BPM = 110

@Composable
fun CprScreen() {
    val ctx = LocalContext.current
    val view = LocalView.current
    var running by remember { mutableStateOf(false) }
    var count by remember { mutableIntStateOf(0) }       // 1..30 주기 내 압박 횟수
    var total by remember { mutableIntStateOf(0) }
    var pulse by remember { mutableStateOf(false) }
    var startedAt by remember { mutableStateOf(0L) }
    var elapsed by remember { mutableIntStateOf(0) }

    val tone = remember { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 90) }.getOrNull() }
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
            elapsed = ((SystemClock.elapsedRealtime() - startedAt) / 1000).toInt()
            next += interval
            delay((next - SystemClock.elapsedRealtime()).toLong().coerceAtLeast(1))
        }
    }

    val twoMinCycles = total / 220
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("가슴압박 메트로놈 (분당 $BPM 회)", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text("먼저 119 신고 · 자동제세동기(AED) 요청. 반응·정상 호흡이 없을 때만 시작하세요.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)

        Box(Modifier.size(220.dp).background(if (running && pulse) Sos else Sos.copy(alpha = 0.55f), CircleShape), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (running) "$count" else "대기", fontSize = 64.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                Text("/ 30", fontSize = 16.sp, color = Color.White)
            }
        }

        Button(
            onClick = { if (running) running = false else { total = 0; count = 0; running = true } },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = if (running) MaterialTheme.colorScheme.surfaceVariant else Sos,
                contentColor = if (running) MaterialTheme.colorScheme.onSurface else Color.White),
        ) { Text(if (running) "■ 정지" else "▶ 시작", fontSize = 20.sp, modifier = Modifier.padding(8.dp)) }

        if (running) {
            Text("경과 ${elapsed / 60}분 ${elapsed % 60}초 · 압박 ${total}회", fontSize = 15.sp)
            if (count == 30) Text("30회 완료 — 훈련받았다면 인공호흡 2회, 아니라면 쉬지 말고 압박을 계속하세요", color = Amber, textAlign = TextAlign.Center)
            if (twoMinCycles > 0 && total % 220 in 0..20) Text("2분이 지났습니다 — 가능하면 교대하세요", color = Moss, fontWeight = FontWeight.Bold)
        }

        InfoCard {
            Text("요령", fontWeight = FontWeight.Bold, color = Amber)
            Text("• 딱딱한 바닥에 눕히고, 가슴뼈 아래쪽 절반에 손바닥 뒤꿈치를 겹쳐 놓습니다.\n• 팔을 곧게 펴고 약 5cm 깊이로 빠르고 강하게 누릅니다(성인).\n• 누른 뒤에는 가슴이 완전히 올라오도록 힘을 뺍니다.\n• 소리·진동에 맞춰 멈추지 말고, AED가 오면 음성 안내를 따릅니다.", fontSize = 14.sp)
        }
        OutlinedButton(onClick = { ctx.dial("119") }, modifier = Modifier.fillMaxWidth()) { Text("📞 119 다이얼 열기") }
    }
}
