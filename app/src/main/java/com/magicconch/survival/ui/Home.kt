package com.magicconch.survival.ui

import androidx.compose.foundation.*; import androidx.compose.foundation.layout.*; import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons; import androidx.compose.material.icons.filled.Settings; import androidx.compose.material3.*; import androidx.compose.runtime.*
import androidx.compose.ui.*; import androidx.compose.ui.graphics.Color; import androidx.compose.ui.platform.LocalContext; import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign; import androidx.compose.ui.unit.*; import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.llm.ModelManager; import com.magicconch.survival.location.Geo

private val homeIds = listOf("cpr", "choking", "bleeding", "anaphylaxis", "drowning", "stroke-heart", "hypothermia", "heat-illness", "burns", "fracture", "snakebite", "lost-hiker")

@Composable
fun HomeScreen(onOpenArticle: (String) -> Unit, onNav: (String) -> Unit) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val gate = rememberLocGate()
    val granted by gate.granted
    TrackLocation("home", 5_000L, enabled = granted)
    val fix by app.location.fix.collectAsStateWithLifecycle()
    val sats by app.location.satellites.collectAsStateWithLifecycle()
    val model by app.models.state.collectAsStateWithLifecycle()
    val maps by app.maps.installed.collectAsStateWithLifecycle()
    val battery = remember { ctx.batteryPercent() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("매직 소라 · 생존", Modifier.weight(1f), fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
            IconButton(onClick = { onNav("settings") }) { Icon(Icons.Default.Settings, "설정") }
        }
        Box(Modifier.fillMaxWidth().height(86.dp).background(Sos, RoundedCornerShape(20.dp)).clickable { onNav("tool/sos") }, Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("SOS 구조 신호", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                Text("손전등 · 사이렌 · 화면 점멸", color = Color.White.copy(alpha = 0.9f), fontSize = 13.sp)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("119" to "소방·구급", "112" to "경찰", "122" to "해양").forEach { (n, label) ->
                OutlinedButton(onClick = { ctx.dial(n) }, Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(n, fontWeight = FontWeight.Bold, fontSize = 18.sp); Text(label, fontSize = 11.sp) }
                }
            }
        }
        SectionTitle("응급 프로토콜")
        homeIds.mapNotNull { app.kb.article(it) }.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { a ->
                    Text(a.title, Modifier.weight(1f).background(SosBg, RoundedCornerShape(14.dp)).clickable { onOpenArticle(a.id) }.padding(14.dp), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        SectionTitle("내 위치")
        InfoCard {
            val f = fix
            if (!granted) {
                Text("위치 권한이 필요합니다. 구조 요청 시 좌표를 읽어줄 수 있어요.", fontSize = 14.sp)
                Button(onClick = gate.request) { Text("위치 권한 허용") }
            } else if (f == null) Text(if (app.location.gpsEnabled()) "GPS 신호를 찾는 중… 하늘이 트인 곳으로 이동하세요" else "GPS가 꺼져 있습니다. 설정에서 위치를 켜세요", fontSize = 14.sp)
            else {
                Text(Geo.formatCoord(f.lat, f.lon, app.prefs.coordDms), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                listOf("정확도" to if (f.accuracy >= 0) "±${f.accuracy.toInt()} m" else "알 수 없음", "고도" to "${f.alt.toInt()} m", "위성" to "${sats.first}/${sats.second}")
                    .forEach { (l, v) -> LabelValue(l, v) }
                val sentence = Geo.rescueSentence(f.lat, f.lon, f.accuracy.takeIf { it >= 0 }, f.alt)
                // geo: URI와 OSM 링크는 오프라인 지도 앱(OsmAnd, Organic Maps)에서도 바로 열린다
                val msg = "$sentence geo:${f.lat},${f.lon} https://www.openstreetmap.org/?mlat=${f.lat}&mlon=${f.lon}#map=16/${f.lat}/${f.lon}"
                Text("119에 읽어줄 문장", Modifier.padding(top = 6.dp), MaterialTheme.colorScheme.secondary, fontSize = 12.sp)
                Text(sentence, fontSize = 15.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("복사" to { ctx.copyText("위치", sentence) }, "문자 작성" to { ctx.composeSms(msg) }, "공유" to { ctx.shareText(msg) }).forEach { (l, f) -> OutlinedButton(f) { Text(l) } }
                }
            }
        }
        fix?.let { f ->
            val st = remember(f.lat.toInt(), f.lon.toInt()) { Geo.sunTimes(f.lat, f.lon) }
            InfoCard {
                st.polar?.let { Text(it) } ?: run {
                    LabelValue("일출", st.sunrise ?: "-")
                    LabelValue("일몰", st.sunset ?: "-")
                    Geo.minutesUntilSunset(f.lat, f.lon)?.let { left -> Text(if (left >= 0) "일몰까지 약 ${left / 60}시간 ${left % 60}분 — 어두워지기 전에 쉘터·불을 준비하세요" else "해가 졌습니다. 이동을 줄이고 보온하세요", color = Amber, fontSize = 13.sp) }
                }
            }
        }
        SectionTitle("준비 상태")
        InfoCard {
            LabelValue("배터리", if (battery >= 0) "$battery%" else "-")
            LabelValue("AI 모델", if (model is ModelManager.State.Installed) "설치됨" else "미설치 (설정에서 설치)")
            LabelValue("오프라인 지도", if (maps.isNotEmpty()) "${maps.size}개 설치됨" else "미설치 (설정에서 설치)")
            if (battery in 0..20) Text("배터리가 부족합니다. 설정에서 절전 모드를 켜고 화면 밝기를 낮추세요.", color = Amber, fontSize = 13.sp)
        }
        Text("이 앱의 정보는 일반적인 참고용이며 전문 의료·구조를 대체하지 않습니다. 위급하면 먼저 119.", Modifier.fillMaxWidth(),
            MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
    }
}
