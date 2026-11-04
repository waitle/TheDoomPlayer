package com.magicconch.survival.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.llm.LlmEngine
import com.magicconch.survival.llm.ModelManager
import com.magicconch.survival.map.MapManager
import kotlinx.coroutines.launch

@Composable
private fun ToggleRow(title: String, sub: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp)
            if (sub != null) Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = app.prefs

    val model by app.models.state.collectAsStateWithLifecycle()
    val llm by app.llm.state.collectAsStateWithLifecycle()
    val installedMaps by app.maps.installed.collectAsStateWithLifecycle()
    val mapDl by app.maps.downloads.collectAsStateWithLifecycle()
    val mapMsg by app.maps.message.collectAsStateWithLifecycle()

    var backend by remember { mutableStateOf(prefs.backendMode) }
    var thinking by remember { mutableStateOf(prefs.thinking) }
    var rag by remember { mutableStateOf(prefs.useRag) }
    var maxTok by remember { mutableStateOf(prefs.maxOutputTokens.toFloat()) }
    var wifi by remember { mutableStateOf(prefs.wifiOnly) }
    var dms by remember { mutableStateOf(prefs.coordDms) }
    var saver by remember { mutableStateOf(prefs.powerSaver) }
    var confirmDeleteModel by remember { mutableStateOf(false) }
    var about by remember { mutableStateOf(false) }

    LaunchedEffect(mapMsg) { mapMsg?.let { ctx.toast(it); app.maps.consumeMessage() } }

    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch { app.models.importFrom(uri) }
    }
    val mapPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val name = ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0 && c.moveToFirst()) c.getString(i) else null
            } ?: "imported.map"
            scope.launch { app.maps.import(uri, name) }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로") }
            Text("설정 · 오프라인 데이터", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {

            SectionTitle("AI 모델 (Gemma 4 E4B)")
            InfoCard {
                LabelValue("기기 RAM", "%.1f GB".format(app.models.totalRamGb()))
                LabelValue("남은 저장공간", formatBytes(app.models.freeStorageBytes()))
                when (val m = model) {
                    is ModelManager.State.NotInstalled -> {
                        Text("모델은 약 3.7GB이며 한 번만 받으면 이후 인터넷 없이 동작합니다. Wi-Fi 연결을 권장합니다. (Gemma 라이선스/이용 정책 적용)", fontSize = 13.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { app.models.startDownload(wifi) }) { Text("다운로드") }
                            OutlinedButton(onClick = { modelPicker.launch(arrayOf("*/*")) }) { Text("파일에서 가져오기") }
                        }
                    }
                    is ModelManager.State.Downloading -> {
                        val p = if (m.total > 0) m.done.toFloat() / m.total else 0f
                        Text("다운로드 중 ${formatBytes(m.done)} / ${formatBytes(m.total)}")
                        LinearProgressIndicator(progress = { p.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        OutlinedButton(onClick = { app.models.cancelDownload() }) { Text("취소") }
                    }
                    is ModelManager.State.Importing -> {
                        val p = if (m.total > 0) m.done.toFloat() / m.total else 0f
                        Text("가져오는 중 ${formatBytes(m.done)} / ${if (m.total > 0) formatBytes(m.total) else "?"}")
                        LinearProgressIndicator(progress = { p.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    }
                    is ModelManager.State.Installed -> {
                        Text("설치됨 · ${formatBytes(m.bytes)}", color = Moss, fontWeight = FontWeight.SemiBold)
                        Text(
                            when (val s = llm) {
                                is LlmEngine.State.Ready -> "메모리에 로드됨 (${s.backend})"
                                is LlmEngine.State.Loading -> "불러오는 중…"
                                is LlmEngine.State.Error -> "오류: ${s.message}"
                                is LlmEngine.State.Unloaded -> "메모리에서 내려 둠 (AI 탭에 들어가면 자동 로드)"
                            }, fontSize = 13.sp,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { scope.launch { app.llm.load(app.models.file.path) } }) { Text("지금 로드") }
                            OutlinedButton(onClick = { app.llm.unload() }) { Text("메모리 해제") }
                            TextButton(onClick = { confirmDeleteModel = true }) { Text("삭제") }
                        }
                    }
                    is ModelManager.State.Failed -> {
                        Text(m.reason, color = Sos, fontSize = 13.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { app.models.startDownload(wifi) }) { Text("다시 받기") }
                            OutlinedButton(onClick = { modelPicker.launch(arrayOf("*/*")) }) { Text("파일에서 가져오기") }
                        }
                    }
                }
            }

            SectionTitle("AI 동작")
            InfoCard {
                Text("연산 장치", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("auto" to "자동", "gpu" to "GPU", "cpu" to "CPU").forEach { (k, label) ->
                        FilterChip(selected = backend == k, onClick = { backend = k; prefs.backendMode = k; if (k != "cpu") prefs.gpuBroken = false },
                            label = { Text(label) })
                    }
                }
                Text("변경 후 '메모리 해제 → 지금 로드'로 적용됩니다. 자동 모드는 GPU가 실패하면 CPU로 전환합니다.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ToggleRow("가이드 근거 사용(RAG)", "답변 전에 내장 가이드를 검색해 근거로 제공합니다. 켜 두는 것을 권장합니다.", rag) { rag = it; prefs.useRag = it }
                ToggleRow("깊이 생각하기", "더 정확할 수 있지만 느리고 배터리를 더 씁니다.", thinking) { thinking = it; prefs.thinking = it }
                Text("최대 답변 길이: ${maxTok.toInt()} 토큰", fontSize = 13.sp)
                Slider(value = maxTok, onValueChange = { maxTok = it }, valueRange = 200f..1500f, onValueChangeFinished = { prefs.maxOutputTokens = maxTok.toInt() })
            }

            SectionTitle("오프라인 지도 (OpenStreetMap · Mapsforge 벡터)")
            InfoCard {
                Text("벡터 지도라 확대해도 선명하고 인터넷 없이 이동·확대됩니다. 앱이 직접 만든 지도가 아니라 OpenStreetMap 기여자의 데이터입니다.", fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                MapManager.catalog.forEach { r ->
                    val dl = mapDl[r.id]
                    val have = installedMaps.firstOrNull { it.name == r.fileName }
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(r.name, fontWeight = FontWeight.SemiBold)
                            Text(
                                when {
                                    dl != null && !dl.failed -> "받는 중 ${formatBytes(dl.done)} / ${formatBytes(dl.total)}"
                                    dl != null && dl.failed -> "다운로드 실패 — 다시 시도"
                                    have != null -> "설치됨 · ${formatBytes(have.length())}"
                                    else -> r.sizeLabel
                                }, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (dl != null && !dl.failed && dl.total > 0) LinearProgressIndicator(progress = { (dl.done.toFloat() / dl.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                        }
                        when {
                            dl != null && !dl.failed -> TextButton(onClick = { app.maps.cancel(r) }) { Text("취소") }
                            have != null -> TextButton(onClick = { app.maps.delete(have) }) { Text("삭제") }
                            else -> OutlinedButton(onClick = { app.maps.download(r, wifi) }) { Text("받기") }
                        }
                    }
                }
                val custom = installedMaps.filter { f -> MapManager.catalog.none { it.fileName == f.name } }
                custom.forEach { f ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("${f.name} (${formatBytes(f.length())})", Modifier.weight(1f), fontSize = 13.sp)
                        TextButton(onClick = { app.maps.delete(f) }) { Text("삭제") }
                    }
                }
                OutlinedButton(onClick = { mapPicker.launch(arrayOf("*/*")) }) { Text("지도 파일(.map) 가져오기") }
                Text("다른 지역은 download.mapsforge.org 에서 .map 파일을 받아 가져올 수 있습니다.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            SectionTitle("일반")
            InfoCard {
                ToggleRow("Wi-Fi에서만 다운로드", null, wifi) { wifi = it; prefs.wifiOnly = it }
                ToggleRow("도·분·초 좌표 표기", "예: 37°33'59.9\" N", dms) { dms = it; prefs.coordDms = it }
                ToggleRow("절전 모드", "GPS 갱신 주기를 늘려 배터리를 아낍니다.", saver) { saver = it; prefs.powerSaver = it }
            }

            OutlinedButton(onClick = { about = true }, modifier = Modifier.fillMaxWidth()) { Text("출처 · 라이선스 · 면책") }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmDeleteModel) {
        AlertDialog(
            onDismissRequest = { confirmDeleteModel = false },
            title = { Text("모델 삭제") }, text = { Text("모델 파일(약 3.7GB)을 삭제합니다. 다시 쓰려면 다시 받아야 합니다.") },
            confirmButton = { TextButton(onClick = { app.llm.unload(); app.models.delete(); confirmDeleteModel = false }) { Text("삭제") } },
            dismissButton = { TextButton(onClick = { confirmDeleteModel = false }) { Text("취소") } },
        )
    }
    if (about) {
        AlertDialog(
            onDismissRequest = { about = false },
            title = { Text("출처 · 라이선스") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("면책: 이 앱의 내용은 일반적인 참고 정보이며 의사·구조대의 판단을 대체하지 않습니다. 위급하면 119(해상 122)에 먼저 연락하세요. AI 답변은 틀릴 수 있으며, 약 용량 같은 수치는 반드시 확인하세요.", fontSize = 13.sp)
                    Text("AI 모델: Google Gemma 4 E4B (LiteRT-LM 형식). Gemma 이용 약관 및 금지 사용 정책이 적용됩니다.", fontSize = 13.sp)
                    Text("지도: © OpenStreetMap contributors, ODbL. Mapsforge 벡터 지도(download.mapsforge.org) 및 Mapsforge 라이브러리(LGPL).", fontSize = 13.sp)
                    Text("가이드: AI가 일반 지식으로 작성한 참고 문서입니다. 일부 항목(영아 CPR·기도폐쇄·익수: 2025 한국 심폐소생술 가이드라인, 물 끓이기·소독·햇빛 소독: CDC)만 공식 자료와 대조했고, 나머지 수치는 아직 공식 지침과 대조·전문가 검수 전입니다. 자세한 출처와 검증 상태는 docs/SOURCES.md 에 있습니다.", fontSize = 13.sp)
                    Text("GPS 일출/일몰은 NOAA 간이식으로 ±수 분 오차가 있습니다.", fontSize = 13.sp)
                }
            },
            confirmButton = { TextButton(onClick = { about = false }) { Text("확인") } },
        )
    }
}
