package com.magicconch.survival.tools

import android.content.Context; import android.hardware.*; import android.hardware.camera2.*; import android.media.*; import android.os.*
import androidx.compose.foundation.*; import androidx.compose.foundation.Canvas; import androidx.compose.foundation.layout.*; import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*; import androidx.compose.runtime.*; import androidx.compose.ui.*; import androidx.compose.ui.geometry.Offset; import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*; import androidx.compose.ui.platform.*; import androidx.compose.ui.text.font.FontWeight; import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*; import androidx.lifecycle.compose.collectAsStateWithLifecycle; import com.magicconch.survival.location.Geo; import com.magicconch.survival.ui.*
import kotlinx.coroutines.delay; import kotlin.math.*

@Composable private fun KeepScreenOn(on: Boolean) = LocalView.current.let { v -> DisposableEffect(on) { v.keepScreenOn = on; onDispose { v.keepScreenOn = false } } }

@Composable private fun rememberTone(stream: Int, volume: Int): ToneGenerator? =
    remember { runCatching { ToneGenerator(stream, volume) }.getOrNull() }.also { DisposableEffect(it) { onDispose { it?.release() } } }

private fun Context.buzz(e: VibrationEffect) { runCatching { getSystemService(Vibrator::class.java)?.vibrate(e) } }

/** active 동안 periodMs 간격으로 onTick (누적 오차 보정). */
@Composable private fun Ticker(active: Boolean, periodMs: Double, onTick: () -> Unit) = LaunchedEffect(active) {
    var next = SystemClock.elapsedRealtime().toDouble()
    while (active) { onTick(); next += periodMs; delay((next - SystemClock.elapsedRealtime()).toLong().coerceAtLeast(1)) }
}

@Composable private fun Footer(title: String, body: String) {
    InfoCard { Text(title, fontWeight = FontWeight.Bold, color = Amber); Text(body, fontSize = 14.sp) }
    LocalContext.current.let { ctx -> OutlinedButton({ ctx.dial("119") }, Modifier.fillMaxWidth()) { Text("📞 119 다이얼 열기") } }
}

@Composable private fun BigButton(label: String, muted: Boolean, enabled: Boolean = true, size: Int = 15, onClick: () -> Unit) = Button(onClick, Modifier.fillMaxWidth().padding(vertical = 2.dp), enabled,
    colors = ButtonDefaults.buttonColors(if (muted) MaterialTheme.colorScheme.surfaceVariant else Sos, if (muted) MaterialTheme.colorScheme.onSurface else Color.White),
) { Text(label, fontSize = size.sp, modifier = Modifier.padding(vertical = 10.dp)) }

@Composable private fun Screen(title: String?, gap: Int, mod: Modifier = Modifier, center: Boolean = false, content: @Composable ColumnScope.() -> Unit) = Column(
    mod.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(gap.dp), if (center) Alignment.CenterHorizontally else Alignment.Start,
) { title?.let { Text(it, fontSize = 20.sp, fontWeight = FontWeight.Bold) }; content() }

@Composable private fun Sub(text: String, size: Int = 13) = Text(text, fontSize = size.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

private val HUB = listOf("compass" to "🧭 나침반|진북 보정 · 목표 방향 화살표", "sos" to "🆘 SOS 신호|손전등 · 화면 점멸 · 사이렌",
    "cpr" to "❤️ CPR 메트로놈|분당 110회 소리·진동", "checklist" to "✅ 체크리스트|72시간 비상 배낭 · 산행 필수", "timer" to "⏱ 타이머|끓이기 · 정수제 · 지혈대 시간")

@Composable fun ToolsHub(onNav: (String) -> Unit) = Screen("도구", 10) {
    HUB.forEach { (route, t) -> InfoCard(Modifier.clickable { onNav("tool/$route") }) { Text(t.substringBefore('|'), fontSize = 18.sp, fontWeight = FontWeight.Bold); Sub(t.substringAfter('|')) } }
}

private val Pink = Color(0xFFE91E63)

@Composable fun CompassScreen() {
    val app = LocalApp.current
    TrackLocation("compass", 5_000L, enabled = rememberLocGate().granted.value)
    val f = app.location.fix.collectAsStateWithLifecycle().value
    val waypoints by app.waypoints.items.collectAsStateWithLifecycle()
    val sm = LocalContext.current.let { remember { it.getSystemService(SensorManager::class.java) } }; val rot = remember { sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) }
    var magHeading by remember { mutableFloatStateOf(0f) }; var accuracy by remember { mutableIntStateOf(SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM) }
    var targetId by remember { mutableStateOf<String?>(null) }
    DisposableEffect(rot) {
        val r = FloatArray(9); val o = FloatArray(3); var s = 0f; var c = 0f; var k = 1f // 첫 값은 그대로, 이후 지수 평활
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                SensorManager.getRotationMatrixFromVector(r, e.values); SensorManager.getOrientation(r, o)
                s += k * (sin(o[0]) - s); c += k * (cos(o[0]) - c); k = 0.12f
                magHeading = ((Math.toDegrees(atan2(s, c).toDouble()) + 360.0) % 360.0).toFloat()
            }
            override fun onAccuracyChanged(x: Sensor?, a: Int) { accuracy = a }
        }
        rot?.let { sm.registerListener(l, it, SensorManager.SENSOR_DELAY_GAME) }
        onDispose { sm.unregisterListener(l) }
    }
    val declination = remember(f?.lat?.toInt(), f?.lon?.toInt()) { f?.let { GeomagneticField(it.lat.toFloat(), it.lon.toFloat(), it.alt.toFloat(), System.currentTimeMillis()).declination } ?: 0f }
    val heading = ((magHeading + declination) % 360f + 360f) % 360f
    val tgt = waypoints.firstOrNull { it.id == targetId }
    val tgtBearing = if (tgt != null && f != null) Geo.bearing(f.lat, f.lon, tgt.lat, tgt.lon).toFloat() else null
    val sub = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxSize().padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
        if (rot == null) return@Column Text("이 기기에는 방향 센서가 없습니다. 지도의 방위·해 위치(가이드 '나침반 없이 방향 찾기')를 이용하세요.", color = Sos)
        Text("${heading.toInt()}° ${Geo.cardinal(heading.toDouble())}", fontSize = 40.sp, fontWeight = FontWeight.ExtraBold)
        Sub(if (f != null) "진북 기준 (자기편차 ${"%+.1f".format(declination)}° 보정)" else "자북 기준 — GPS를 잡으면 진북으로 보정됩니다", 12)
        if (accuracy <= SensorManager.SENSOR_STATUS_ACCURACY_LOW) Text("센서 정확도가 낮습니다. 기기를 8자로 크게 돌려 보정하고, 금속·자석에서 떨어지세요.", fontSize = 13.sp, color = Amber)
        Canvas(Modifier.fillMaxWidth().aspectRatio(1f)) {
            val c = center; val rad = size.minDimension / 2 - 8.dp.toPx()
            fun pt(deg: Int, r: Float) = Math.toRadians(deg.toDouble()).let { Offset(c.x + r * sin(it).toFloat(), c.y - r * cos(it).toFloat()) }
            fun tri(top: Dp, bottom: Dp, half: Dp, color: Color) = drawPath(Path().apply {
                moveTo(c.x, c.y - rad + top.toPx()); lineTo(c.x - half.toPx(), c.y - rad + bottom.toPx()); lineTo(c.x + half.toPx(), c.y - rad + bottom.toPx()); close() }, color)
            drawCircle(sub, rad, c, style = Stroke(3.dp.toPx()))
            rotate(-heading, c) {
                for (deg in 0 until 360 step 5) drawLine(if (deg == 0) Sos else sub, pt(deg, rad - (if (deg % 90 == 0) 22 else if (deg % 30 == 0) 14 else 7).dp.toPx()), pt(deg, rad), (if (deg % 90 == 0) 4 else 2).dp.toPx())
                val paint = android.graphics.Paint().apply { textSize = 26.dp.toPx(); textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = true; isAntiAlias = true }
                "NESW".forEachIndexed { i, t -> paint.color = if (i == 0) android.graphics.Color.rgb(229, 57, 53) else android.graphics.Color.WHITE
                    pt(i * 90, rad - 44.dp.toPx()).let { p -> drawContext.canvas.nativeCanvas.drawText(t.toString(), p.x, p.y + paint.textSize / 3, paint) } }
            }
            if (tgtBearing != null) rotate(tgtBearing - heading, c) { tri(30.dp, 70.dp, 16.dp, Pink); drawLine(Pink, Offset(c.x, c.y - rad + 70.dp.toPx()), c, 4.dp.toPx()) }
            tri((-2).dp, 14.dp, 10.dp, Amber)
        }
        if (tgt != null && f != null && tgtBearing != null) Text("${tgt.name}: ${Geo.formatDistance(Geo.distance(f.lat, f.lon, tgt.lat, tgt.lon))} · ${tgtBearing.toInt()}° ${Geo.cardinal(tgtBearing.toDouble())}", color = Pink, fontWeight = FontWeight.Bold)
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) { (listOf<Pair<String?, String>>(null to "목표 없음") + waypoints.map { it.id to it.name }).forEach { (id, name) -> FilterChip(targetId == id, { targetId = id }, { Text(name) }) } }
        Sub("기기를 수평으로 들고 사용하세요.", 12)
    }
}

private val MORSE = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789".toList().zip((".- -... -.-. -.. . ..-. --. .... .. .--- -.- .-.. -- -. --- .--. --.- .-. ... - ..- ...- .-- -..- -.-- --.. " +
    "----- .---- ..--- ...-- ....- ..... -.... --... ---.. ----.").split(' ')).toMap()

/** (켜짐, 단위 길이): 점 1, 선 3, 부호 사이 1, 문자 사이 3, 단어 사이 7. */
private fun morsePattern(text: String): List<Pair<Boolean, Int>> = text.uppercase().split(' ').map { w -> w.mapNotNull { MORSE[it] } }.filter { it.isNotEmpty() }.flatMap { w ->
    w.flatMap { code -> code.toList().flatMap { listOf(true to (if (it == '.') 1 else 3), false to 1) }.dropLast(1) + (false to 3) }.dropLast(1) + (false to 7)
}

private fun buildSiren(sr: Int = 22050): AudioTrack {
    var ph = 0.0
    val buf = ShortArray(sr * 2) { i -> ph += 2 * PI * (700.0 + 800.0 * (0.5 - 0.5 * cos(PI * i / sr))) / sr; (sin(ph) * Short.MAX_VALUE * 0.9).toInt().toShort() }
    return AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
        .setBufferSizeInBytes(buf.size * 2).setTransferMode(AudioTrack.MODE_STATIC).build().apply { write(buf, 0, buf.size); setLoopPoints(0, buf.size, -1) }
}

@Composable fun SosScreen() {
    val ctx = LocalContext.current
    val sig = remember { mutableStateListOf(false, false, false, true, false) } // 손전등, 점멸, 사이렌, 최대 볼륨, 사용자 문구
    val (torch, strobe, siren, maxVol, useCustom) = sig
    var flashOn by remember { mutableStateOf(false) }; var custom by remember { mutableStateOf("") }
    val cm = remember { ctx.getSystemService(CameraManager::class.java) }
    val camId = remember { runCatching { cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true } }.getOrNull() }
    val pattern = remember(useCustom, custom) { morsePattern(if (useCustom) custom else "").ifEmpty { morsePattern("SOS") } }
    KeepScreenOn(torch || strobe || siren)
    LaunchedEffect(torch, strobe, pattern) {
        if (torch || strobe) try {
            while (true) for ((on, u) in pattern) { if (torch && camId != null) runCatching { cm.setTorchMode(camId, on) }; if (strobe) flashOn = on; delay(u * 260L) }
        } finally { if (camId != null) runCatching { cm.setTorchMode(camId, false) }; flashOn = false }
    }
    DisposableEffect(siren, maxVol) {
        val am = ctx.getSystemService(AudioManager::class.java); val alarm = AudioManager.STREAM_ALARM; val prev = am.getStreamVolume(alarm)
        if (siren && maxVol) am.setStreamVolume(alarm, am.getStreamMaxVolume(alarm), 0)
        val track = if (siren) buildSiren().apply { play() } else null
        onDispose { track?.let { runCatching { it.stop(); it.release() }; if (maxVol) runCatching { am.setStreamVolume(alarm, prev, 0) } } }
    }
    val lit = strobe && flashOn; val fg = if (lit) Color.Black else MaterialTheme.colorScheme.onSurface
    Screen(null, 12, Modifier.background(if (lit) Color.White else MaterialTheme.colorScheme.background)) {
        Text("SOS 구조 신호", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = fg)
        Text("먼저 119(해상 122)로 연락해 보세요. 통화가 안 될 땐 이 신호를 보내세요.", fontSize = 13.sp, color = fg)
        listOf(if (camId == null) "손전등 SOS (이 기기엔 플래시 없음)" else "손전등 SOS (모스 · · · — — — · · ·)", "화면 점멸 SOS (밤에 멀리서도 보임)", "사이렌 (경보음)").forEachIndexed { i, title ->
            BigButton((if (sig[i]) "■ 중지 · " else "▶ 시작 · ") + title, !sig[i], i != 0 || camId != null) { sig[i] = !sig[i] } }
        InfoCard {
            listOf("사이렌 시 볼륨 최대로", "직접 입력한 문구를 모스로 송출 (비우면 SOS)").forEachIndexed { i, label ->
                Row(verticalAlignment = Alignment.CenterVertically) { Text(label, Modifier.weight(1f)); Switch(sig[i + 3], { sig[i + 3] = it }) } }
            if (useCustom) OutlinedTextField(custom, { custom = it.filter { c -> c.isLetterOrDigit() || c == ' ' }.take(30) }, label = { Text("영문·숫자 (예: HELP)") }, singleLine = true)
        }
        Footer("국제 조난 신호 요령", "• 호루라기·거울·불빛: 3번 연속(짧게) → 잠시 쉬고 반복\n• 큰 모양(X, SOS, 화살표)을 눈·모래·풀밭에 눈에 띄게\n• 선명한 색 천·불 연기는 낮에, 불빛은 밤에\n• 헬기가 보이면 두 팔을 Y자로 올려 '도움 필요'를 표시\n• 배터리가 아깝다면 저녁·새벽처럼 주변이 조용할 때만 사용")
    }
}

private const val BPM = 110

@Composable fun CprScreen() {
    val ctx = LocalContext.current
    var running by remember { mutableStateOf(false) }; var total by remember { mutableIntStateOf(0) }
    val count = if (total == 0) 0 else (total - 1) % 30 + 1; val elapsed = (total - 1).coerceAtLeast(0) * 60 / BPM
    val tone = rememberTone(AudioManager.STREAM_MUSIC, 90)
    KeepScreenOn(running)
    Ticker(running, 60_000.0 / BPM) {
        total++; tone?.startTone(if (total % 30 == 0) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_BEEP, 60)
        ctx.buzz(VibrationEffect.createOneShot(35, VibrationEffect.DEFAULT_AMPLITUDE))
    }
    Screen(null, 12, center = true) {
        Text("가슴압박 메트로놈 (분당 $BPM 회)", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text("먼저 119 신고 · 자동제세동기(AED) 요청. 반응·정상 호흡이 없을 때만 시작하세요.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Column(Modifier.size(220.dp).background(if (running && total % 2 == 1) Sos else Sos.copy(alpha = 0.55f), CircleShape), Arrangement.Center, Alignment.CenterHorizontally) {
            Text(if (running) "$count" else "대기", fontSize = 64.sp, fontWeight = FontWeight.ExtraBold, color = Color.White); Text("/ 30", fontSize = 16.sp, color = Color.White) }
        BigButton(if (running) "■ 정지" else "▶ 시작", running, size = 20) { if (!running) total = 0; running = !running }
        if (running) {
            Text("경과 ${elapsed / 60}분 ${elapsed % 60}초 · 압박 ${total}회", fontSize = 15.sp)
            if (count == 30) Text("30회 완료 — 훈련받았다면 인공호흡 2회, 아니라면 쉬지 말고 압박을 계속하세요", color = Amber, textAlign = TextAlign.Center)
            if (total >= 220 && total % 220 <= 20) Text("2분이 지났습니다 — 가능하면 교대하세요", color = Moss, fontWeight = FontWeight.Bold)
        }
        Footer("요령", "• 딱딱한 바닥에 눕히고, 가슴뼈 아래쪽 절반에 손바닥 뒤꿈치를 겹쳐 놓습니다.\n• 팔을 곧게 펴고 약 5cm 깊이로 빠르고 강하게 누릅니다(성인).\n• 누른 뒤에는 가슴이 완전히 올라오도록 힘을 뺍니다.\n• 소리·진동에 맞춰 멈추지 말고, AED가 오면 음성 안내를 따릅니다.")
    }
}

private val LISTS = linkedMapOf(
    "72시간 비상 배낭" to "식수 (1인 하루 3L 기준, 최소 1L 이상 휴대)|비상식량 (에너지바·통조림·즉석밥 등)|휴대용 정수기/정수 알약|구급상자 (소독약·거즈·붕대·밴드·압박붕대·삼각건)|상비약·처방약 3일치 이상|손전등 + 여분 건전지|보조배터리 + 케이블|휴대용 라디오 (수동/건전지)|호루라기|라이터·방수 성냥|칼/멀티툴|우의·비닐 판초, 은박 보온담요|여벌 양말·속옷·방한 장갑|마스크·물티슈·개인위생용품|현금(소액권)·신분증 사본·가족 연락처 종이|지도(종이)와 나침반|충전 완료 + 오프라인 지도·AI 모델 설치 확인|반려동물·영유아·노약자용 물품",
    "당일 산행 필수" to "등산 계획을 가족·지인에게 알림 (경로·귀가 예정 시각)|일몰 시각 확인 + 하산 완료 시각 정하기|헤드랜턴 + 여분 건전지|방풍·방수 겉옷, 보온 중간층|물 1L 이상 + 행동식|구급약·소독·테이프·지혈 거즈|보조배터리 + 오프라인 지도 다운로드|호루라기·구조용 은박 담요|등산용 장갑·모자|충분히 충전된 휴대폰 (비행기 모드로 배터리 절약)",
).mapValues { it.value.split('|') }

@Composable fun ChecklistScreen() = Screen("체크리스트", 6) {
    val app = LocalApp.current
    var current by remember { mutableStateOf(LISTS.keys.first()) }
    var checked by remember(current) { mutableStateOf(app.prefs.getSet("chk_$current")) }
    fun save(s: Set<String>) { checked = s; app.prefs.putSet("chk_$current", s) }
    val items = LISTS.getValue(current)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { LISTS.keys.forEach { k -> FilterChip(current == k, { current = k }, { Text(k) }) } }
    Text("${checked.size}/${items.size} 준비됨", color = if (checked.size == items.size) Moss else Amber, fontWeight = FontWeight.SemiBold)
    items.forEach { item -> Row(Modifier.fillMaxWidth().clickable { save(if (item in checked) checked - item else checked + item) }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(item in checked, null); Text(item, Modifier.padding(start = 10.dp, top = 8.dp, bottom = 8.dp), fontSize = 15.sp) } }
    TextButton({ save(emptySet()) }) { Text("모두 해제") }
}

class TimerItem(val label: String, val endAt: Long, val countUp: Boolean = false, val startAt: Long = 0L) { var done by mutableStateOf(false) }

object Timers { val list = mutableStateListOf<TimerItem>() }

private val PRESETS = listOf("물 끓이기 1분 (끓기 시작한 뒤)" to 1.0, "물 끓이기 3분 (해발 2,000m 이상)" to 3.0, "정수 알약/염소 처리 30분" to 30.0,
    "2분 교대 알림 (CPR)" to 2.0, "구조 신호 10분 간격" to 10.0, "체온 다시 확인 15분" to 15.0)

private fun startTimer(label: String, minutes: Double) = Timers.list.add(TimerItem(label, SystemClock.elapsedRealtime() + (minutes * 60_000).toLong()))

@Composable fun TimerScreen() = Screen("타이머", 8) {
    val ctx = LocalContext.current
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }; var customMin by remember { mutableStateOf("") }
    val tone = rememberTone(AudioManager.STREAM_ALARM, 100)
    Ticker(true, 500.0) {
        now = SystemClock.elapsedRealtime()
        Timers.list.filter { !it.countUp && !it.done && now >= it.endAt }.forEach {
            it.done = true; tone?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 1500); ctx.buzz(VibrationEffect.createWaveform(longArrayOf(0, 400, 200, 400, 200, 400), -1))
        }
    }
    if (Timers.list.isNotEmpty()) SectionTitle("진행 중")
    Timers.list.toList().forEach { t ->
        InfoCard(container = if (t.done) Sos.copy(alpha = 0.3f) else MaterialTheme.colorScheme.surfaceVariant) {
            val sec = if (t.countUp) (now - t.startAt) / 1000 else ((t.endAt - now) / 1000).coerceAtLeast(0)
            Text(t.label, fontWeight = FontWeight.Bold)
            Text(if (t.done) "완료!" else "%02d:%02d:%02d".format(sec / 3600, sec / 60 % 60, sec % 60), fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, color = if (t.done) Sos else MaterialTheme.colorScheme.onSurface)
            OutlinedButton({ Timers.list.remove(t) }) { Text(if (t.done) "확인" else "삭제") }
        }
    }
    SectionTitle("빠른 시작")
    PRESETS.forEach { (label, m) -> OutlinedButton({ startTimer(label, m) }, Modifier.fillMaxWidth()) { Text(label) } }
    Button({ Timers.list.add(TimerItem("지혈대 착용 경과 시간", 0L, countUp = true, startAt = SystemClock.elapsedRealtime())) }, Modifier.fillMaxWidth()) { Text("🩸 지혈대 착용 시간 기록 시작") }
    Sub("지혈대를 감은 시각을 구조대·병원에 반드시 전달하세요. 임의로 풀지 마세요.", 12)
    SectionTitle("직접 설정 (분)")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(customMin, { customMin = it.filter { c -> c.isDigit() || c == '.' }.take(6) }, Modifier.weight(1f), singleLine = true, placeholder = { Text("예: 45") })
        Button({ customMin.toDoubleOrNull()?.takeIf { it > 0 }?.let { startTimer("${customMin}분 타이머", it); customMin = "" } }) { Text("시작") }
    }
    Spacer(Modifier.height(24.dp))
}
