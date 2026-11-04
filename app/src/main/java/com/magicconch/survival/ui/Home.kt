package com.magicconch.survival.ui

import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.llm.ModelManager
import com.magicconch.survival.location.Geo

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
    val battery = remember {
        val bi: Intent? = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val l = bi?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val s = bi?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        if (l >= 0) l * 100 / s else -1
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("매직 소라 · 생존", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
            IconButton(onClick = { onNav("settings") }) { Icon(Icons.Default.Settings, "설정") }
        }

        // SOS
        Box(
            Modifier.fillMaxWidth().height(86.dp).background(Sos, RoundedCornerShape(20.dp)).clickable { onNav("tool/sos") },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("SOS 구조 신호", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                Text("손전등 · 사이렌 · 화면 점멸", fontSize = 13.sp, color = Color.White.copy(alpha = 0.9f))
            }
        }

        // 긴급 전화
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("119" to "소방·구급", "112" to "경찰", "122" to "해양").forEach { (n, label) ->
                OutlinedButton(onClick = { ctx.dial(n) }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(n, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text(label, fontSize = 11.sp)
                    }
                }
            }
        }

        // 응급 프로토콜
        SectionTitle("응급 프로토콜")
        val homeIds = listOf("cpr", "choking", "bleeding", "anaphylaxis", "drowning", "stroke-heart", "hypothermia", "heat-illness", "burns", "fracture", "snakebite", "lost-hiker")
        val emergencies = homeIds.mapNotNull { app.kb.article(it) }
        emergencies.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { a ->
                    Box(
                        Modifier.weight(1f).background(Color(0x33E53935), RoundedCornerShape(14.dp)).clickable { onOpenArticle(a.id) }.padding(14.dp),
                    ) { Text(a.title, fontWeight = FontWeight.Bold, fontSize = 15.sp) }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        // 위치
        SectionTitle("내 위치")
        InfoCard {
            val f = fix
            if (!granted) {
                Text("위치 권한이 필요합니다. 구조 요청 시 좌표를 읽어줄 수 있어요.", fontSize = 14.sp)
                Button(onClick = gate.request) { Text("위치 권한 허용") }
            } else if (f == null) {
                Text(if (app.location.gpsEnabled()) "GPS 신호를 찾는 중… 하늘이 트인 곳으로 이동하세요" else "GPS가 꺼져 있습니다. 설정에서 위치를 켜세요", fontSize = 14.sp)
            } else {
                val coord = Geo.formatCoord(f.lat, f.lon, app.prefs.coordDms)
                Text(coord, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                LabelValue("정확도", if (f.accuracy >= 0) "±${f.accuracy.toInt()} m" else "알 수 없음")
                LabelValue("고도", "${f.alt.toInt()} m")
                LabelValue("위성", "${sats.first}/${sats.second}")
                val sentence = Geo.rescueSentence(f.lat, f.lon, f.accuracy.takeIf { it >= 0 }, f.alt)
                Text("119에 읽어줄 문장", fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(top = 6.dp))
                Text(sentence, fontSize = 15.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { ctx.copyText("위치", sentence) }) { Text("복사") }
                    OutlinedButton(onClick = { ctx.composeSms("$sentence https://maps.google.com/?q=${f.lat},${f.lon}") }) { Text("문자 작성") }
                    OutlinedButton(onClick = { ctx.shareText("$sentence https://maps.google.com/?q=${f.lat},${f.lon}") }) { Text("공유") }
                }
            }
        }

        // 일출/일몰
        fix?.let { f ->
            val st = remember(f.lat.toInt(), f.lon.toInt()) { Geo.sunTimes(f.lat, f.lon) }
            val left = Geo.minutesUntilSunset(f.lat, f.lon)
            InfoCard {
                if (st.polar != null) Text(st.polar!!)
                else {
                    LabelValue("일출", st.sunrise ?: "-")
                    LabelValue("일몰", st.sunset ?: "-")
                    if (left != null) Text(if (left >= 0) "일몰까지 약 ${left / 60}시간 ${left % 60}분 — 어두워지기 전에 쉘터·불을 준비하세요" else "해가 졌습니다. 이동을 줄이고 보온하세요",
                        fontSize = 13.sp, color = Amber)
                }
            }
        }

        // 상태
        SectionTitle("준비 상태")
        InfoCard {
            LabelValue("배터리", if (battery >= 0) "$battery%" else "-")
            LabelValue("AI 모델", if (model is ModelManager.State.Installed) "설치됨" else "미설치 (설정에서 설치)")
            LabelValue("오프라인 지도", if (maps.isNotEmpty()) "${maps.size}개 설치됨" else "미설치 (설정에서 설치)")
            if (battery in 0..20) Text("배터리가 부족합니다. 설정에서 절전 모드를 켜고 화면 밝기를 낮추세요.", fontSize = 13.sp, color = Amber)
        }

        Text(
            "이 앱의 정보는 일반적인 참고용이며 전문 의료·구조를 대체하지 않습니다. 위급하면 먼저 119.",
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
    }
}
