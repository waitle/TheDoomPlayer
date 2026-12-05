package com.magicconch.survival.ui

import android.provider.OpenableColumns; import androidx.activity.compose.rememberLauncherForActivityResult; import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*; import androidx.compose.foundation.layout.*; import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack; import androidx.compose.material3.*; import androidx.compose.runtime.*; import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color; import androidx.compose.ui.platform.LocalContext; import androidx.compose.ui.text.font.FontWeight; import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle; import com.magicconch.survival.llm.LlmEngine; import com.magicconch.survival.llm.ModelManager.State as M
import com.magicconch.survival.map.MapManager; import kotlinx.coroutines.launch

@Composable
private fun SettingRow(title: String, sub: String?, progress: Float? = null, trailing: @Composable () -> Unit) =
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp)
            if (sub != null) Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (progress != null) LinearProgressIndicator({ progress.coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(top = 4.dp))
        }
        trailing()
    }

/** 모델·지도 공용: 진행 중이면 진행률+취소, 설치됐으면 삭제, 아니면 받기. */
@Composable
private fun DownloadRow(title: String, sub: String?, done: Long? = null, total: Long = 0, onCancel: (() -> Unit)? = null,
                        onDelete: (() -> Unit)? = null, onDownload: (() -> Unit)? = null) =
    SettingRow(title, done?.let { "${formatBytes(it)} / ${if (total > 0) formatBytes(total) else "?"}" } ?: sub, done?.let { if (total > 0) it.toFloat() / total else 0f }) {
        when {
            done != null -> onCancel?.let { TextButton(it) { Text("취소") } }
            onDelete != null -> TextButton(onDelete) { Text("삭제") }
            onDownload != null -> OutlinedButton(onDownload) { Text("받기") }
        }
    }

@Composable
private fun PrefSwitch(title: String, sub: String?, initial: Boolean, save: (Boolean) -> Unit) {
    var on by remember { mutableStateOf(initial) }
    SettingRow(title, sub) { Switch(on, { on = it; save(it) }) }
}

private val ABOUT = listOf(
    "면책: 이 앱의 내용은 일반적인 참고 정보이며 의사·구조대의 판단을 대체하지 않습니다. 위급하면 119(해상 122)에 먼저 연락하세요. AI 답변은 틀릴 수 있으며, 약 용량 같은 수치는 반드시 확인하세요.",
    "AI 모델: Google Gemma 4 E4B (LiteRT-LM 형식). Gemma 이용 약관 및 금지 사용 정책이 적용됩니다.",
    "지도: © OpenStreetMap contributors, ODbL. Mapsforge 벡터 지도(download.mapsforge.org) 및 Mapsforge 라이브러리(LGPL).",
    "가이드: AI가 일반 지식으로 작성한 참고 문서입니다. 일부 항목(영아 CPR·기도폐쇄·익수: 2025 한국 심폐소생술 가이드라인, 물 끓이기·소독·햇빛 소독: CDC)만 공식 자료와 대조했고, 나머지 수치는 아직 공식 지침과 대조·전문가 검수 전입니다. 자세한 출처와 검증 상태는 docs/SOURCES.md 에 있습니다.",
    "GPS 일출/일몰은 NOAA 간이식으로 ±수 분 오차가 있습니다.",
)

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
    var maxTok by remember { mutableFloatStateOf(prefs.maxOutputTokens.toFloat()) }
    var dialog by remember { mutableStateOf("") } // "" | "delete" | "about"
    LaunchedEffect(mapMsg) { mapMsg?.let { ctx.toast(it); app.maps.consumeMessage() } }
    val pickModel = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> scope.launch { app.models.importFrom(u) } } }
    val pickMap = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> scope.launch {
        app.maps.import(u, ctx.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "imported.map")
    } } }
    val hint = MaterialTheme.colorScheme.onSurfaceVariant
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
                    is M.Downloading -> DownloadRow("다운로드 중", null, m.done, m.total, onCancel = { app.models.cancelDownload() })
                    is M.Importing -> DownloadRow("가져오는 중", null, m.done, m.total)
                    is M.Installed -> {
                        Text("설치됨 · ${formatBytes(m.bytes)}", color = Moss, fontWeight = FontWeight.SemiBold)
                        Text(when (val s = llm) { is LlmEngine.State.Ready -> "메모리에 로드됨 (${s.backend})"; is LlmEngine.State.Loading -> "불러오는 중…"
                            is LlmEngine.State.Error -> "오류: ${s.message}"; is LlmEngine.State.Unloaded -> "메모리에서 내려 둠 (AI 탭에 들어가면 자동 로드)" }, fontSize = 13.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton({ scope.launch { app.llm.load(app.models.file.path) } }) { Text("지금 로드") }
                            OutlinedButton({ app.llm.unload() }) { Text("메모리 해제") }
                            TextButton({ dialog = "delete" }) { Text("삭제") }
                        }
                    }
                    else -> {
                        val failed = (m as? M.Failed)?.reason
                        Text(failed ?: "모델은 약 3.7GB이며 한 번만 받으면 이후 인터넷 없이 동작합니다. Wi-Fi 연결을 권장합니다. (Gemma 라이선스/이용 정책 적용)",
                            color = if (failed != null) Sos else Color.Unspecified, fontSize = 13.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button({ app.models.startDownload(prefs.wifiOnly) }) { Text(if (failed != null) "다시 받기" else "다운로드") }
                            OutlinedButton({ pickModel.launch(arrayOf("*/*")) }) { Text("파일에서 가져오기") }
                        }
                    }
                }
            }
            SectionTitle("AI 동작")
            InfoCard {
                Text("연산 장치", fontSize = 13.sp, color = hint)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("auto" to "자동", "gpu" to "GPU", "cpu" to "CPU").forEach { (k, label) ->
                        FilterChip(backend == k, { backend = k; prefs.backendMode = k; if (k != "cpu") prefs.gpuBroken = false }, { Text(label) })
                    }
                }
                Text("변경 후 '메모리 해제 → 지금 로드'로 적용됩니다. 자동 모드는 GPU가 실패하면 CPU로 전환합니다.", fontSize = 12.sp, color = hint)
                PrefSwitch("가이드 근거 사용(RAG)", "답변 전에 내장 가이드를 검색해 근거로 제공합니다. 켜 두는 것을 권장합니다.", prefs.useRag) { prefs.useRag = it }
                PrefSwitch("깊이 생각하기", "더 정확할 수 있지만 느리고 배터리를 더 씁니다.", prefs.thinking) { prefs.thinking = it }
                Text("최대 답변 길이: ${maxTok.toInt()} 토큰", fontSize = 13.sp)
                Slider(maxTok, { maxTok = it }, valueRange = 200f..1500f, onValueChangeFinished = { prefs.maxOutputTokens = maxTok.toInt() })
            }
            SectionTitle("오프라인 지도 (OpenStreetMap · Mapsforge 벡터)")
            InfoCard {
                Text("벡터 지도라 확대해도 선명하고 인터넷 없이 이동·확대됩니다. 앱이 직접 만든 지도가 아니라 OpenStreetMap 기여자의 데이터입니다.", fontSize = 12.sp, color = hint)
                MapManager.catalog.forEach { r ->
                    val dl = mapDl[r.id]
                    val run = dl?.takeIf { !it.failed }
                    val have = installedMaps.firstOrNull { it.name == r.fileName }
                    DownloadRow(r.name, when { dl != null -> "다운로드 실패 — 다시 시도"; have != null -> "설치됨 · ${formatBytes(have.length())}"; else -> r.sizeLabel },
                        run?.done, run?.total ?: 0, { app.maps.cancel(r) }, have?.let { { app.maps.delete(it) } }, { app.maps.download(r, prefs.wifiOnly) })
                }
                installedMaps.filter { f -> MapManager.catalog.none { it.fileName == f.name } }.forEach { f ->
                    DownloadRow(f.name, formatBytes(f.length()), onDelete = { app.maps.delete(f) })
                }
                OutlinedButton({ pickMap.launch(arrayOf("*/*")) }) { Text("지도 파일(.map) 가져오기") }
                Text("다른 지역은 download.mapsforge.org 에서 .map 파일을 받아 가져올 수 있습니다.", fontSize = 12.sp, color = hint)
            }
            SectionTitle("일반")
            InfoCard {
                PrefSwitch("Wi-Fi에서만 다운로드", null, prefs.wifiOnly) { prefs.wifiOnly = it }
                PrefSwitch("도·분·초 좌표 표기", "예: 37°33'59.9\" N", prefs.coordDms) { prefs.coordDms = it }
                PrefSwitch("절전 모드", "GPS 갱신 주기를 늘려 배터리를 아낍니다.", prefs.powerSaver) { prefs.powerSaver = it }
            }
            OutlinedButton({ dialog = "about" }, Modifier.fillMaxWidth()) { Text("출처 · 라이선스 · 면책") }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (dialog.isEmpty()) return
    val del = dialog == "delete"
    val close = { dialog = "" }
    AlertDialog(close, { TextButton({ if (del) { app.llm.unload(); app.models.delete() }; close() }) { Text(if (del) "삭제" else "확인") } },
        dismissButton = { if (del) TextButton(close) { Text("취소") } }, title = { Text(if (del) "모델 삭제" else "출처 · 라이선스") }, text = {
            if (del) Text("모델 파일(약 3.7GB)을 삭제합니다. 다시 쓰려면 다시 받아야 합니다.")
            else Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) { ABOUT.forEach { Text(it, fontSize = 13.sp) } }
        })
}
