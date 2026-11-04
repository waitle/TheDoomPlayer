package com.magicconch.survival.tools

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.Moss
import com.magicconch.survival.ui.SectionTitle
import com.magicconch.survival.ui.Sos
import kotlinx.coroutines.delay

@Composable
fun ToolsHub(onNav: (String) -> Unit) {
    val items = listOf(
        Triple("tool/compass", "🧭 나침반", "진북 보정 · 목표 방향 화살표"),
        Triple("tool/sos", "🆘 SOS 신호", "손전등 · 화면 점멸 · 사이렌"),
        Triple("tool/cpr", "❤️ CPR 메트로놈", "분당 110회 소리·진동"),
        Triple("tool/checklist", "✅ 체크리스트", "72시간 비상 배낭 · 산행 필수"),
        Triple("tool/timer", "⏱ 타이머", "끓이기 · 정수제 · 지혈대 시간"),
    )
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("도구", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        items.forEach { (route, title, sub) ->
            InfoCard(Modifier.clickable { onNav(route) }) {
                Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(sub, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ---------- 체크리스트 ----------

private val LISTS: Map<String, List<String>> = linkedMapOf(
    "72시간 비상 배낭" to listOf(
        "식수 (1인 하루 3L 기준, 최소 1L 이상 휴대)", "비상식량 (에너지바·통조림·즉석밥 등)", "휴대용 정수기/정수 알약",
        "구급상자 (소독약·거즈·붕대·밴드·압박붕대·삼각건)", "상비약·처방약 3일치 이상", "손전등 + 여분 건전지", "보조배터리 + 케이블",
        "휴대용 라디오 (수동/건전지)", "호루라기", "라이터·방수 성냥", "칼/멀티툴", "우의·비닐 판초, 은박 보온담요",
        "여벌 양말·속옷·방한 장갑", "마스크·물티슈·개인위생용품", "현금(소액권)·신분증 사본·가족 연락처 종이", "지도(종이)와 나침반",
        "충전 완료 + 오프라인 지도·AI 모델 설치 확인", "반려동물·영유아·노약자용 물품",
    ),
    "당일 산행 필수" to listOf(
        "등산 계획을 가족·지인에게 알림 (경로·귀가 예정 시각)", "일몰 시각 확인 + 하산 완료 시각 정하기", "헤드랜턴 + 여분 건전지",
        "방풍·방수 겉옷, 보온 중간층", "물 1L 이상 + 행동식", "구급약·소독·테이프·지혈 거즈", "보조배터리 + 오프라인 지도 다운로드",
        "호루라기·구조용 은박 담요", "등산용 장갑·모자", "충분히 충전된 휴대폰 (비행기 모드로 배터리 절약)",
    ),
)

@Composable
fun ChecklistScreen() {
    val app = LocalApp.current
    var current by remember { mutableStateOf(LISTS.keys.first()) }
    val checked = remember(current) { mutableStateListOf<String>().also { it.addAll(app.prefs.getSet("chk_$current")) } }
    val items = LISTS.getValue(current)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("체크리스트", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            LISTS.keys.forEach { k -> FilterChip(selected = current == k, onClick = { current = k }, label = { Text(k) }) }
        }
        Text("${checked.size}/${items.size} 준비됨", color = if (checked.size == items.size) Moss else Amber, fontWeight = FontWeight.SemiBold)
        items.forEach { it0 ->
            val on = it0 in checked
            Row(Modifier.fillMaxWidth().clickable {
                if (on) checked.remove(it0) else checked.add(it0)
                app.prefs.putSet("chk_$current", checked.toSet())
            }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = on, onCheckedChange = null)
                Text(it0, Modifier.padding(start = 10.dp, top = 8.dp, bottom = 8.dp), fontSize = 15.sp)
            }
        }
        TextButton(onClick = { checked.clear(); app.prefs.putSet("chk_$current", emptySet()) }) { Text("모두 해제") }
    }
}

// ---------- 타이머 ----------

class TimerItem(val label: String, val endAt: Long, val countUp: Boolean = false, val startAt: Long = 0L) {
    var done by mutableStateOf(false)
}

/** 화면을 벗어나도 유지되도록 앱 수명 동안 보관. */
object Timers {
    val list = mutableStateListOf<TimerItem>()
}

private data class Preset(val label: String, val minutes: Double)

private val PRESETS = listOf(
    Preset("물 끓이기 1분 (끓기 시작한 뒤)", 1.0),
    Preset("물 끓이기 3분 (해발 2,000m 이상)", 3.0),
    Preset("정수 알약/염소 처리 30분", 30.0),
    Preset("2분 교대 알림 (CPR)", 2.0),
    Preset("구조 신호 10분 간격", 10.0),
    Preset("체온 다시 확인 15분", 15.0),
)

@Composable
fun TimerScreen() {
    val ctx = LocalContext.current
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var customMin by remember { mutableStateOf("") }
    val tone = remember { runCatching { ToneGenerator(AudioManager.STREAM_ALARM, 100) }.getOrNull() }
    val vib = remember { runCatching { ctx.getSystemService(Vibrator::class.java) }.getOrNull() }

    LaunchedEffect(Unit) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            Timers.list.forEach { t ->
                if (!t.countUp && !t.done && now >= t.endAt) {
                    t.done = true
                    tone?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 1500)
                    runCatching { vib?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 400, 200, 400, 200, 400), -1)) }
                }
            }
            delay(500)
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("타이머", fontSize = 20.sp, fontWeight = FontWeight.Bold)

        if (Timers.list.isNotEmpty()) SectionTitle("진행 중")
        Timers.list.toList().forEach { t ->
            InfoCard(container = if (t.done) Sos.copy(alpha = 0.3f) else MaterialTheme.colorScheme.surfaceVariant) {
                Text(t.label, fontWeight = FontWeight.Bold)
                val sec = if (t.countUp) (now - t.startAt) / 1000 else ((t.endAt - now) / 1000).coerceAtLeast(0)
                Text(
                    if (t.done) "완료!" else "%02d:%02d:%02d".format(sec / 3600, sec / 60 % 60, sec % 60),
                    fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, color = if (t.done) Sos else MaterialTheme.colorScheme.onSurface,
                )
                OutlinedButton(onClick = { Timers.list.remove(t) }) { Text(if (t.done) "확인" else "삭제") }
            }
        }

        SectionTitle("빠른 시작")
        PRESETS.forEach { p ->
            OutlinedButton(onClick = { Timers.list.add(TimerItem(p.label, SystemClock.elapsedRealtime() + (p.minutes * 60_000).toLong())) }, modifier = Modifier.fillMaxWidth()) {
                Text(p.label)
            }
        }
        Button(onClick = { Timers.list.add(TimerItem("지혈대 착용 경과 시간", 0L, countUp = true, startAt = SystemClock.elapsedRealtime())) }, modifier = Modifier.fillMaxWidth()) {
            Text("🩸 지혈대 착용 시간 기록 시작")
        }
        Text("지혈대를 감은 시각을 구조대·병원에 반드시 전달하세요. 임의로 풀지 마세요.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

        SectionTitle("직접 설정 (분)")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = customMin, onValueChange = { customMin = it.filter { c -> c.isDigit() || c == '.' }.take(6) }, singleLine = true,
                modifier = Modifier.weight(1f), placeholder = { Text("예: 45") })
            Button(onClick = {
                val m = customMin.toDoubleOrNull()
                if (m != null && m > 0) { Timers.list.add(TimerItem("${customMin}분 타이머", SystemClock.elapsedRealtime() + (m * 60_000).toLong())); customMin = "" }
            }) { Text("시작") }
        }
        Box(Modifier.padding(bottom = 24.dp))
    }
}
