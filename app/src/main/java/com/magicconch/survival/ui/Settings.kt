package com.magicconch.survival.ui

import com.magicconch.survival.tools.ToolGroup

import androidx.compose.material.icons.filled.KeyboardArrowDown

import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Memory

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WarningAmber
import com.magicconch.survival.ui.AlertDialog
import com.magicconch.survival.ui.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.magicconch.survival.ui.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.i18n.AppLocale
import com.magicconch.survival.i18n.findActivity
import com.magicconch.survival.llm.JudgeRoute
import com.magicconch.survival.llm.LlmEngine
import com.magicconch.survival.llm.ModelCatalog
import com.magicconch.survival.llm.ModelManager
import com.magicconch.survival.llm.ModelSpec
import com.magicconch.survival.map.LegendItem
import com.magicconch.survival.map.MapDisplay
import com.magicconch.survival.kb.PackManager
import com.magicconch.survival.kb.PlaceBundle
import com.magicconch.survival.kb.UserDocsPack
import com.magicconch.survival.kb.pack.PackInfo
import com.magicconch.survival.map.MapGroup
import com.magicconch.survival.map.MapLayerKey
import com.magicconch.survival.map.MapManager
import com.magicconch.survival.map.MapFormat
import com.magicconch.survival.power.PowerPolicy
import com.magicconch.survival.tools.EmergencyNumbers
import com.magicconch.survival.tools.ToolMenu
import com.magicconch.survival.tools.toolTiles
import kotlinx.coroutines.launch
import com.magicconch.survival.map.LatLong

/**
 * 설정의 화면들. 다른 화면에서 "settings/이름" 경로로 바로 열 수 있고, 외부 데이터는 "settings/data/항목"으로 그 항목을 짚어 연다.
 * 같은 화면(오프라인 지도 등)을 여러 곳에서 들어오므로 뒤로 가기는 들어온 순서를 되짚는다.
 */
enum class SettingsPage {
    ROOT,
    GENERAL,
    DATA,
    AI,
    MODEL,
    POOL,
    PACKS,
    MAP,
    MAPS,
    HILLS,
    LEGEND,
    HOME,
    TOOLS,
    POWER,
    MESHTASTIC,
    ABOUT;

    companion object {
        fun from(name: String?): SettingsPage = entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: ROOT
    }
}

/** 설정 안에서 들어온 화면들. "/" 로 이어 저장하고, 맨 앞이 처음 연 화면이다. */
internal object SettingsTrail {
    fun pages(trail: String): List<SettingsPage> = trail.split('/').map { SettingsPage.from(it) }
    fun push(trail: String, p: SettingsPage): String = "$trail/${p.name}"
    /** 한 화면 뒤로. 처음 연 화면이면 null(설정을 떠난다). */
    fun pop(trail: String): String? = if ('/' in trail) trail.substringBeforeLast('/') else null
}

@Composable
fun SettingsScreen(onBack: () -> Unit, onOpenTransfer: () -> Unit, startPage: String? = null, startFocus: String? = null) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    var trail by rememberSaveable { mutableStateOf(SettingsPage.from(startPage).name) }
    val stack = SettingsTrail.pages(trail)
    val page = stack.last()
    // 외부 데이터나 AI 설정에서 짚어 보여 줄 항목. 한 번 보여 주면 지운다.
    var focus by rememberSaveable { mutableStateOf(startFocus) }
    fun open(p: SettingsPage, key: String? = null) { focus = key; trail = SettingsTrail.push(trail, p) }

    // 바로 열어 들어온 화면에서는 뒤로 가기로 원래 있던 곳으로 돌아간다.
    fun up() { SettingsTrail.pop(trail)?.let { trail = it } ?: onBack() }
    BackHandler(enabled = stack.size > 1) { up() }

    val mapMsg by app.maps.message.collectAsStateWithLifecycle()
    LaunchedEffect(mapMsg) { mapMsg?.let { ctx.toast(it); app.maps.consumeMessage() } }

    when (page) {
        SettingsPage.ROOT -> RootPage(onBack = ::up, onOpen = { open(it) }, onOpenTransfer = onOpenTransfer)
        SettingsPage.GENERAL -> GeneralPage(::up)
        SettingsPage.DATA -> DataPage(::up, focus, onFocusShown = { focus = null }) { open(it) }
        SettingsPage.AI -> AiPage(::up, focus, onFocusShown = { focus = null }) { open(it) }
        SettingsPage.MODEL -> ModelPage(::up)
        SettingsPage.POOL -> MemoryPoolPage(::up)
        SettingsPage.PACKS -> PacksPage(::up)
        SettingsPage.MAP -> MapPage(::up) { open(it) }
        SettingsPage.MAPS -> MapsPage(::up)
        SettingsPage.HILLS -> HillsPage(::up)
        SettingsPage.LEGEND -> LegendPage(::up)
        SettingsPage.HOME -> HomeLayoutPage(::up)
        SettingsPage.TOOLS -> ToolsPage(::up)
        SettingsPage.POWER -> PowerPage(::up)
        SettingsPage.MESHTASTIC -> MeshtasticPage(::up)
        SettingsPage.ABOUT -> AboutPage(::up)
    }
}

@Composable
internal fun PageHeader(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) }
        Text(title, Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        actions()
    }
}

@Composable
internal fun ScrollPage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        PageHeader(title, onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            content()
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 대메뉴. 각 줄에 지금 상태를 보여 주고, 손봐야 할 것이 있으면 점으로 알린다. */
@Composable
private fun RootPage(onBack: () -> Unit, onOpen: (SettingsPage) -> Unit, onOpenTransfer: () -> Unit) {
    val app = LocalApp.current
    val prefs = app.prefs
    // 대메뉴는 설치 여부만 보이므로 내려받기 진행률마다 다시 그리지 않는다.
    val modelState = app.models.state.collectAsStateWithLifecycle()
    val modelMissing by remember { derivedStateOf { modelState.value !is ModelManager.State.Installed } }
    val selected by app.models.selected.collectAsStateWithLifecycle()
    val installed by app.maps.installed.collectAsStateWithLifecycle()
    val updates by app.maps.updates.collectAsStateWithLifecycle()
    val saver by app.power.active.collectAsStateWithLifecycle()
    val toolCount = remember { toolTiles(app).size }
    val homeWidgetCount = HomeLayouts.get(prefs, rememberHomeColumns(), isWideScreen()).size

    ScrollPage(stringResource(R.string.ui_settings), onBack) {
        SettingGroup {
            SettingNavRow(stringResource(R.string.set_sec_general), languageName(prefs.language), Icons.Default.Tune) { onOpen(SettingsPage.GENERAL) }
            SettingNavRow(stringResource(R.string.xd_title), dataSummary(), Icons.Default.CloudDownload) { onOpen(SettingsPage.DATA) }
            SettingNavRow(stringResource(R.string.xd_ai_title), selected.name, Icons.Default.Psychology, badge = modelMissing) { onOpen(SettingsPage.AI) }
            SettingNavRow(
                stringResource(R.string.ui_map),
                stringResource(R.string.ui_installed_n, installed.size),
                Icons.Default.Map,
                badge = installed.isEmpty() || updates.values.any { it.available == true },
            ) { onOpen(SettingsPage.MAP) }
            SettingNavRow(stringResource(R.string.hg_set_title), stringResource(R.string.hg_set_count, homeWidgetCount), Icons.Default.Dashboard) { onOpen(SettingsPage.HOME) }
            SettingNavRow(stringResource(R.string.set_sec_tools), "${toolCount - prefs.toolHidden.size} / $toolCount", Icons.Default.Apps) { onOpen(SettingsPage.TOOLS) }
            SettingNavRow(stringResource(R.string.set_sec_saver), stringResource(if (saver) R.string.ui_on else R.string.ui_off), Icons.Default.BatterySaver) { onOpen(SettingsPage.POWER) }
            SettingNavRow(
                stringResource(R.string.mt_title),
                stringResource(if (prefs.meshtasticEnabled) R.string.ui_on else R.string.ui_off),
                Icons.Default.CellTower,
                tag = stringResource(R.string.mt_beta),
            ) { onOpen(SettingsPage.MESHTASTIC) }
        }
        SettingGroup {
            SettingNavRow(stringResource(R.string.tf_title), icon = Icons.Default.SwapHoriz, onClick = onOpenTransfer)
            BackupRows()
            val ctx = LocalContext.current
            val version = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() }
            // 첫 실행 안내를 홈 화면에서 처음부터 다시 보여 준다.
            SettingNavRow(stringResource(R.string.tour_replay), icon = Icons.AutoMirrored.Filled.HelpOutline, chevron = false) { Tour.replay() }
            SettingNavRow(stringResource(R.string.ui_about), value = version?.let { "v$it" }, icon = Icons.Default.Info) { onOpen(SettingsPage.ABOUT) }
        }
    }
}

@Composable
private fun languageName(code: String): String =
    if (code == AppLocale.SYSTEM) stringResource(R.string.ui_language_system)
    else AppLocale.supported.firstOrNull { it.code == code }?.nativeName ?: code

@Composable
private fun GeneralPage(onBack: () -> Unit) {
    val prefs = LocalApp.current.prefs
    val ctx = LocalContext.current
    var langDialog by remember { mutableStateOf(false) }
    var emDialog by remember { mutableStateOf(false) }
    var emCountry by remember { mutableStateOf(EmergencyNumbers.chosen(prefs)) }
    var wifi by remember { mutableStateOf(prefs.wifiOnly) }
    var dms by remember { mutableStateOf(prefs.coordDms) }

    ScrollPage(stringResource(R.string.set_sec_general), onBack) {
        SettingGroup {
            SettingNavRow(stringResource(R.string.set_language), languageName(prefs.language)) { langDialog = true }
            SettingNavRow(stringResource(R.string.em_country_title), emCountryLabel(emCountry)) { emDialog = true }
            DisasterModeRow()
            AlertPromptRow()
        }
        SettingGroup(stringResource(R.string.lock_group)) { LockSettingRows() }
        SettingGroup(stringResource(R.string.ux_set_display)) {
            SettingSegments(
                title = stringResource(R.string.ux_set_theme),
                options = listOf(
                    ThemeMode.DARK to stringResource(R.string.ux_set_theme_dark),
                    ThemeMode.LIGHT to stringResource(R.string.ux_set_theme_light),
                ),
                selected = AppLook.mode,
                onSelect = { AppLook.mode = it; prefs.themeMode = it.key },
            )
            SettingSegments(
                title = stringResource(R.string.ux_set_text_size),
                options = listOf(
                    TEXT_SCALES[0] to stringResource(R.string.ux_set_text_normal),
                    TEXT_SCALES[1] to stringResource(R.string.ux_set_text_large),
                    TEXT_SCALES[2] to stringResource(R.string.ux_set_text_xlarge),
                ),
                selected = AppLook.textScale,
                onSelect = { AppLook.textScale = it; prefs.textScale = it },
            )
        }
        SettingGroup(stringResource(R.string.ui_units)) {
            SettingSegments(
                title = stringResource(R.string.ui_coord_format),
                options = listOf(false to "37.5665°", true to "37°33'59\""),
                selected = dms,
                onSelect = { dms = it; prefs.coordDms = it },
            )
        }
        SettingGroup(stringResource(R.string.ui_downloads)) {
            SettingSwitchRow(stringResource(R.string.set_wifi), wifi) {
                wifi = it; prefs.wifiOnly = it
                // 끄면 와이파이를 기다리던 내려받기를 바로 모바일 데이터로 다시 건다.
                if (!it) com.magicconch.survival.data.Downloads.requeueForAnyNetwork(ctx)
            }
        }
    }

    if (emDialog) EmergencyCountryDialog(emCountry, onPick = { emCountry = it; EmergencyNumbers.choose(prefs, it); emDialog = false }, onDismiss = { emDialog = false })

    if (langDialog) {
        val options = listOf(AppLocale.SYSTEM to stringResource(R.string.ui_language_system)) + AppLocale.supported.map { it.code to it.nativeName }
        AlertDialog(
            onDismissRequest = { langDialog = false },
            title = { Text(stringResource(R.string.set_language)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    options.forEach { (code, label) ->
                        Row(
                            Modifier.fillMaxWidth().selectable(prefs.language == code, role = Role.RadioButton) {
                                langDialog = false
                                if (prefs.language != code) {
                                    prefs.language = code
                                    com.magicconch.survival.widget.QuickToolsWidget.refresh(ctx)
                                    ctx.findActivity()?.recreate()
                                }
                            }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = prefs.language == code, onClick = null)
                            Text(label, Modifier.padding(start = 12.dp))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { langDialog = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

@Composable
private fun emCountryLabel(code: String): String {
    val ctx = LocalContext.current
    val set = if (code == EmergencyNumbers.AUTO) EmergencyNumbers.forCountry(EmergencyNumbers.detectCountry(ctx)) else EmergencyNumbers.forCountry(code)
    val name = if (set.known) EmergencyNumbers.countryName(set.country) else stringResource(R.string.em_unknown_country)
    val numbers = set.lines.joinToString(" · ") { it.number }
    return if (code == EmergencyNumbers.AUTO) stringResource(R.string.em_country_auto, name, numbers) else "$name ($numbers)"
}

@Composable
private fun EmergencyCountryDialog(current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val options = listOf(EmergencyNumbers.AUTO) + EmergencyNumbers.countries.sortedBy { EmergencyNumbers.countryName(it) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.em_country_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                options.forEach { code ->
                    Row(
                        Modifier.fillMaxWidth().selectable(current == code, role = Role.RadioButton) { onPick(code) }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = current == code, onClick = null)
                        Text(emCountryLabel(code), Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

@Composable
private fun AiPage(onBack: () -> Unit, focus: String?, onFocusShown: () -> Unit, onOpen: (SettingsPage) -> Unit) {
    val app = LocalApp.current
    val prefs = app.prefs
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val model by app.models.state.collectAsStateWithLifecycle()
    val selected by app.models.selected.collectAsStateWithLifecycle()
    val states by app.models.states.collectAsStateWithLifecycle()
    val llm by app.llm.state.collectAsStateWithLifecycle()
    var source by remember { mutableStateOf(prefs.judgeSource) }
    var backend by remember { mutableStateOf(prefs.backendMode) }
    var thinking by remember { mutableStateOf(prefs.thinking) }
    var memo by remember { mutableStateOf(prefs.judgmentMemo) }
    var decide by remember { mutableStateOf(prefs.decisionEngine) }
    var rag by remember { mutableStateOf(prefs.useRag) }
    var diaryAi by remember { mutableStateOf(prefs.aiReadsDiary) }
    var mtp by remember { mutableStateOf(prefs.useMtp) }
    var maxTok by remember { mutableStateOf(prefs.maxOutputTokens.toFloat()) }
    val applyLater = stringResource(R.string.ui_apply_on_reload)
    // 이미 올라간 모델에는 바로 적용되지 않는 설정이므로, 그런 경우에만 알린다.
    fun noteReload() { if (llm is LlmEngine.State.Ready) ctx.toast(applyLater) }

    ScrollPage(stringResource(R.string.xd_ai_title), onBack) {
        // AI 모델은 외부 데이터가 아니라 여기서 받고 고른다. 줄 모양은 외부 데이터와 같다.
        SettingGroup(stringResource(R.string.xd_chat_model)) {
            DataNavRow(
                selected.name, modelStateLabel(model),
                missing = model !is ModelManager.State.Installed, focused = focus == DataKey.MODEL, onFocusShown = onFocusShown,
            ) { onOpen(SettingsPage.MODEL) }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SettingNavRow(stringResource(R.string.pool_title), icon = Icons.Default.Memory) { onOpen(SettingsPage.POOL) }
            if (model is ModelManager.State.Installed) {
                val s = llm
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingSwitchRow(
                    title = stringResource(R.string.ui_in_memory),
                    checked = s is LlmEngine.State.Ready || s is LlmEngine.State.Loading,
                    enabled = s !is LlmEngine.State.Loading,
                    value = when (s) {
                        is LlmEngine.State.Ready -> s.backend
                        is LlmEngine.State.Loading -> stringResource(R.string.set_llm_loading)
                        is LlmEngine.State.Error -> stringResource(R.string.set_llm_error, s.message)
                        is LlmEngine.State.Unloaded -> null
                    },
                ) { on -> if (on) scope.launch { app.llm.loadModel(app.models) } else app.llm.unload() }
                if (s is LlmEngine.State.Ready || s is LlmEngine.State.Error) {
                    SettingNavRow(stringResource(R.string.set_llm_reload), icon = Icons.Default.Refresh, chevron = false) { scope.launch { app.llm.reloadModel(app.models) } }
                }
            }
        }
        // 판단만 맡는 결정 모델. 받아 두었으면 판단을 누가 읽을지 고른다([JudgeRoute]).
        SettingGroup(stringResource(R.string.set_judge_model)) {
            DecisionModelItem(focus == DataKey.DECISION, onFocusShown)
            if (states[ModelCatalog.decision.id] is ModelManager.State.Installed) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingSegments(
                    title = stringResource(R.string.set_judge_source),
                    options = listOf(
                        JudgeRoute.AUTO to stringResource(R.string.set_auto),
                        JudgeRoute.DECISION to stringResource(R.string.set_judge_model),
                        JudgeRoute.BLEND to stringResource(R.string.set_judge_both),
                    ),
                    selected = source,
                    // 누가 읽는지는 턴마다 정한다. 결정 모델을 새로 올리거나 내려야 하는 바꿈만 모델을 다시 올릴 때 된다.
                    onSelect = { k -> source = k; prefs.judgeSource = k; if (app.llm.judgeSourceNeedsReload(k)) ctx.toast(applyLater) },
                )
                Text(
                    stringResource(R.string.set_judge_source_note), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        SettingGroup(stringResource(R.string.ui_answers)) {
            SettingSwitchRow(stringResource(R.string.set_rag), rag) { rag = it; prefs.useRag = it }
            SettingSwitchRow(stringResource(R.string.dy_ai_set), diaryAi) { diaryAi = it; prefs.aiReadsDiary = it }
            SettingSwitchRow(stringResource(R.string.set_think), thinking) { thinking = it; prefs.thinking = it }
            SettingSwitchRow(stringResource(R.string.set_decide), decide, stringResource(R.string.set_decide_note)) { decide = it; prefs.decisionEngine = it }
            // 메모의 꼴이 한국어라 한국어로 답할 때만 쓰인다. 쓰이지 않는 언어에서는 스위치를 보이지 않는다.
            if (com.magicconch.survival.i18n.AppLocale.effectiveCode(prefs.language) == "ko") {
                SettingSwitchRow(stringResource(R.string.set_memo), memo) { memo = it; prefs.judgmentMemo = it }
            }
            SettingSlider(
                title = stringResource(R.string.ui_max_tokens),
                valueText = maxTok.toInt().toString(),
                value = maxTok,
                range = 200f..3000f,
                onChange = { maxTok = it },
                onFinished = { prefs.maxOutputTokens = maxTok.toInt() },
            )
        }
        // 둘 다 해당하지 않는 모델(예: MTP 없는 llama.cpp 모델)이면 제목만 남은 빈 묶음이 되므로 그리지 않는다.
        val showCompute = selected.runtime == ModelSpec.Runtime.LITERT
        val showMtp = selected.mtp || selected.draft != null
        if (showCompute || showMtp) SettingGroup(stringResource(R.string.ui_performance)) {
            // llama.cpp 는 연산 장치를 스스로 고른다(NPU → GPU → CPU). 직접 고르는 것은 LiteRT 파일에서만 된다.
            if (showCompute) SettingSegments(
                title = stringResource(R.string.set_compute),
                options = listOf("auto" to stringResource(R.string.set_auto), "gpu" to "GPU", "cpu" to "CPU"),
                selected = backend,
                onSelect = { k -> backend = k; prefs.backendMode = k; if (k != "cpu") prefs.gpuBroken = false; noteReload() },
            )
            // 지원하는 모델에서만 의미가 있는 설정이다.
            if (showMtp) SettingSwitchRow(stringResource(R.string.set_mtp), mtp) {
                mtp = it
                prefs.useMtp = it
                // llama.cpp 의 초안 모델은 따로 받는 파일이다. 본 모델을 받아 둔 기기에서 켜면 그때 받는다.
                if (it && model is ModelManager.State.Installed) app.models.fetchDraft(prefs.wifiOnly, selected)
                noteReload()
            }
        }
    }
}

@Composable
internal fun modelStateLabel(m: ModelManager.State): String = when (m) {
    is ModelManager.State.Installed -> stringResource(R.string.set_installed_size, formatBytes(m.bytes))
    is ModelManager.State.Downloading -> stringResource(R.string.set_dl_progress, formatBytes(m.done), formatBytes(m.total))
    is ModelManager.State.Importing -> stringResource(R.string.set_import_progress, formatBytes(m.done), if (m.total > 0) formatBytes(m.total) else "?")
    is ModelManager.State.Failed -> stringResource(R.string.map_failed)
    is ModelManager.State.NotInstalled -> stringResource(R.string.ui_not_installed)
}

@Composable
private fun ModelPage(onBack: () -> Unit) {
    val app = LocalApp.current
    val prefs = app.prefs
    val scope = rememberCoroutineScope()
    val model by app.models.state.collectAsStateWithLifecycle()
    val allModels by app.models.states.collectAsStateWithLifecycle()
    val selected by app.models.selected.collectAsStateWithLifecycle()
    var heavyWarn by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch { app.models.importFrom(uri) }
    }
    val recommended = app.models.recommended()
    val ram = app.models.totalRamGb()

    ScrollPage(stringResource(R.string.ui_model), onBack) {
        SettingGroup {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LabelValue(stringResource(R.string.set_ram), "%.1f GB".format(ram))
                LabelValue(stringResource(R.string.set_free), formatBytes(app.models.freeStorageBytes()))
            }
        }
        SettingGroup(stringResource(R.string.ui_choose_model)) {
            ModelCatalog.all.forEach { m ->
                val st = allModels[m.id] ?: ModelManager.State.NotInstalled
                val isSel = m.id == selected.id
                Row(
                    Modifier.fillMaxWidth().selectable(isSel, role = Role.RadioButton) {
                        if (!isSel) {
                            app.llm.unload(); app.models.select(m)
                            if (ram < m.minRamGb) heavyWarn = true
                        }
                    }.padding(horizontal = 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = isSel, onClick = null)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(m.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            if (m.id == recommended.id) Text(
                                stringResource(R.string.ui_recommended),
                                Modifier.padding(start = 6.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
                                fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary, maxLines = 1,
                            )
                        }
                        Text(
                            "${tierLabel(m.tier)} · ${m.sizeLabel}" + if (m.vision) " · ${stringResource(R.string.ui_image)}" else "",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    when {
                        st is ModelManager.State.Downloading || st is ModelManager.State.Importing -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        st is ModelManager.State.Installed -> Icon(Icons.Default.CheckCircle, stringResource(R.string.map_f_installed), tint = Moss, modifier = Modifier.size(20.dp))
                        ram < m.minRamGb -> Icon(Icons.Default.WarningAmber, stringResource(R.string.set_ram_warn), tint = Amber, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
        // 고른 모델 하나를 외부 데이터의 다른 항목과 같은 꼴로 받고 지운다.
        SettingGroup {
            val m = model
            DataItem(
                title = selected.name,
                status = when (m) {
                    is ModelManager.State.Installed -> formatBytes(m.bytes)
                    else -> "${stringResource(R.string.ui_not_installed)} · ${selected.sizeLabel}"
                },
                state = when (m) {
                    is ModelManager.State.Installed -> DataState.Installed
                    is ModelManager.State.Downloading -> DataState.Busy(m.done, m.total) { app.models.cancelDownload() }
                    is ModelManager.State.Importing -> DataState.Busy(m.done, m.total)
                    else -> DataState.Missing
                },
                error = (m as? ModelManager.State.Failed)?.reason,
                getLabel = stringResource(if (m is ModelManager.State.Failed) R.string.set_redownload else R.string.xd_get),
                onGet = { app.models.startDownload(prefs.wifiOnly) },
                onImport = { picker.launch(arrayOf("*/*")) },
                onDelete = { app.llm.unload(); app.models.delete() },
                deleteText = stringResource(R.string.set_del_text, selected.name, selected.sizeLabel),
            )
        }
    }

    if (heavyWarn) {
        AlertDialog(
            onDismissRequest = { heavyWarn = false },
            icon = { Icon(Icons.Default.WarningAmber, null, tint = Amber) },
            text = { Text(stringResource(R.string.set_ram_warn)) },
            confirmButton = { TextButton(onClick = { heavyWarn = false }) { Text(stringResource(R.string.common_ok)) } },
        )
    }
}

@Composable
internal fun packsLabel(packs: List<PackInfo>): String {
    val n = packs.distinctBy { it.id }.size
    return if (n == 0) stringResource(R.string.ui_not_installed) else pluralStringResource(R.plurals.pk_count, n, n, formatBytes(packs.sumOf { it.bytes }))
}

/** 자료 팩 목록과 가져오기·내려받기·삭제. 한 팩이 여러 파일(샤드)로 나뉘어 있어도 한 줄로 보인다. */
@Composable
private fun PacksPage(onBack: () -> Unit) {
    val app = LocalApp.current
    val packs by app.packs.packs.collectAsStateWithLifecycle()
    val tasks by app.packs.tasks.collectAsStateWithLifecycle()
    var urlDialog by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf<List<PackInfo>?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) app.packs.importPack(uri)
    }
    // 내 자료 폴더로 만든 팩은 외부 데이터의 내 자료 폴더 항목이 따로 보여 준다.
    val groups = remember(packs) { packs.filter { it.id != UserDocsPack.PACK_ID }.groupBy { it.id }.values.toList() }

    ScrollPage(stringResource(R.string.pk_title), onBack) {
        SettingGroup {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LabelValue(stringResource(R.string.set_free), formatBytes(app.packs.freeStorageBytes()))
            }
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { picker.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.FileOpen, null, Modifier.size(18.dp).padding(end = 2.dp))
                    Text(stringResource(R.string.pk_import), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp))
                }
                OutlinedButton(onClick = { urlDialog = true }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Download, null, Modifier.size(18.dp))
                    Text(stringResource(R.string.pk_download), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
        PackTierGroup(packs, busy = tasks.any { it !is PackManager.Task.Failed })
        if (tasks.isNotEmpty()) SettingGroup(stringResource(R.string.pk_tasks)) {
            tasks.forEach { t ->
                when (t) {
                    is PackManager.Task.Downloading -> ProgressRow(
                        stringResource(R.string.pk_downloading, t.name, formatBytes(t.done), if (t.total > 0) formatBytes(t.total) else "?"), t.done, t.total,
                    ) { app.packs.cancel(t) }
                    is PackManager.Task.Importing -> ProgressRow(
                        stringResource(R.string.pk_importing, t.name, formatBytes(t.done), if (t.total > 0) formatBytes(t.total) else "?"), t.done, t.total, null,
                    )
                    is PackManager.Task.Failed -> Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${t.name}: ${t.reason}", Modifier.weight(1f), color = Sos, fontSize = 13.sp)
                        IconButton(onClick = { app.packs.dismiss(t) }) { Icon(Icons.Default.Close, stringResource(R.string.common_ok)) }
                    }
                }
            }
        }
        SettingGroup(stringResource(R.string.pk_installed)) {
            if (groups.isEmpty()) Text(
                stringResource(R.string.pk_none), Modifier.padding(16.dp),
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            groups.forEach { g ->
                val first = g.first()
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(first.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            stringResource(R.string.pk_stats, g.sumOf { it.docCount }, g.sumOf { it.chunkCount }, formatBytes(g.sumOf { it.bytes })) +
                                (if (g.size > 1) " · " + stringResource(R.string.pk_shards, g.size) else "") +
                                (if (first.lang.isNotEmpty()) " · ${first.lang}" else ""),
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (first.description.isNotEmpty()) Text(first.description, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { confirmDelete = g }) { Icon(Icons.Default.DeleteOutline, stringResource(R.string.common_delete), tint = Sos) }
                }
            }
        }
    }

    if (urlDialog) {
        AlertDialog(
            onDismissRequest = { urlDialog = false },
            title = { Text(stringResource(R.string.pk_download)) },
            text = {
                OutlinedTextField(
                    value = url, onValueChange = { url = it }, singleLine = true,
                    placeholder = { Text(stringResource(R.string.pk_url_hint), fontSize = 13.sp) },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(enabled = url.isNotBlank(), onClick = { app.packs.download(url); url = ""; urlDialog = false }) { Text(stringResource(R.string.set_download)) }
            },
            dismissButton = { TextButton(onClick = { urlDialog = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    confirmDelete?.let { g ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(stringResource(R.string.pk_delete_title)) },
            text = { Text(stringResource(R.string.pk_delete_text, g.first().title, formatBytes(g.sumOf { it.bytes }))) },
            confirmButton = { TextButton(onClick = { app.packs.delete(g.first().id); confirmDelete = null }) { Text(stringResource(R.string.common_delete)) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

@Composable
private fun ProgressRow(label: String, done: Long, total: Long, onCancel: (() -> Unit)?) {
    val p = if (total > 0) done.toFloat() / total else 0f
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, fontSize = 13.sp)
            LinearProgressIndicator(progress = { p.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
        }
        if (onCancel != null) IconButton(onClick = onCancel) { Icon(Icons.Default.Close, stringResource(R.string.common_cancel)) }
    }
}

@Composable
private fun MapPage(onBack: () -> Unit, onOpen: (SettingsPage) -> Unit) {
    val app = LocalApp.current
    val prefs = app.prefs
    val ctx = LocalContext.current
    val installed by app.maps.installed.collectAsStateWithLifecycle()
    val updates by app.maps.updates.collectAsStateWithLifecycle()
    var display by remember { mutableStateOf(MapDisplay.load(prefs)) }
    val total = LegendItem.entries.size

    ScrollPage(stringResource(R.string.ui_map), onBack) {
        SettingGroup(stringResource(R.string.ui_map_data)) {
            SettingNavRow(
                stringResource(R.string.ui_offline_maps), stringResource(R.string.ui_installed_n, installed.size),
                badge = installed.isEmpty() || updates.values.any { it.available == true },
            ) { onOpen(SettingsPage.MAPS) }
            val hillsVersion by app.maps.hillsVersion.collectAsStateWithLifecycle()
            val hillsBytes = remember(hillsVersion) { app.maps.hills.totalBytes() }
            SettingNavRow(
                stringResource(R.string.ux3_hills_data),
                if (hillsBytes > 0) formatBytes(hillsBytes) else stringResource(R.string.ux3_not_installed),
            ) { onOpen(SettingsPage.HILLS) }
        }
        Column {
            Text(stringResource(R.string.md_title), Modifier.padding(start = 6.dp, top = 10.dp, bottom = 6.dp), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
            MapDisplayControls(
                display = display,
                onChange = { display = it; it.save(prefs) },
            )
        }
        SettingGroup(stringResource(R.string.ui_on_map)) {
            SettingNavRow(
                stringResource(R.string.lg_symbols),
                "${total - LegendItem.entries.count { it.name in prefs.mapHidden }} / $total",
            ) { onOpen(SettingsPage.LEGEND) }
        }
    }
}

@Composable
private fun LegendPage(onBack: () -> Unit) {
    val app = LocalApp.current
    val prefs = app.prefs
    var hidden by remember { mutableStateOf(prefs.mapHidden) }
    val runBeaconPerm = rememberBeaconPermissionRunner()

    ScrollPage(stringResource(R.string.ui_on_map), onBack) {
        LegendFilterList(
            hidden = hidden,
            onToggle = { key, shown ->
                hidden = if (shown) hidden - key else hidden + key
                prefs.mapHidden = hidden
                if (shown && key == MapLayerKey.BEACON) runBeaconPerm { app.beacon.refreshScan() }
            },
            onAll = { shown -> hidden = legendAll(hidden, shown); prefs.mapHidden = hidden },
        )
    }
}

/**
 * 지도 음영(고도) 데이터. 받은 지도마다 그 지역의 고도 묶음을 따로 받거나 지운다.
 * 지도를 받을 때 같이 받으므로 보통은 이미 들어 있고, 지웠거나 받다 실패한 지역만 여기서 다시 받는다.
 */
@Composable
private fun HillsPage(onBack: () -> Unit) {
    val app = LocalApp.current
    val prefs = app.prefs
    val installed by app.maps.installed.collectAsStateWithLifecycle()
    val demDl by app.maps.demDownloads.collectAsStateWithLifecycle()
    val version by app.maps.hillsVersion.collectAsStateWithLifecycle()
    val extracting by app.maps.hillsExtracting.collectAsStateWithLifecycle()
    val locale = remember(prefs.language) { AppLocale.effectiveLocale(prefs.language) }
    val regions = remember(installed) { MapManager.catalog.filter { r -> installed.any { it.name == r.fileName } } }
    val hills = app.maps.hills
    var confirmClear by remember { mutableStateOf(false) }
    var delRegion by remember { mutableStateOf<com.magicconch.survival.map.MapRegion?>(null) }
    val total = remember(version) { hills.totalBytes() }

    ScrollPage(stringResource(R.string.ux3_hills_data), onBack) {
        SettingGroup {
            Text(stringResource(R.string.ux3_hills_hint), Modifier.padding(16.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SettingGroup(stringResource(R.string.ux3_hills_regions)) {
            if (regions.isEmpty()) Text(stringResource(R.string.ux3_hills_no_maps), Modifier.padding(16.dp), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            regions.forEach { r ->
                val d = demDl[r.id]
                val have = remember(version, r.id) { hills.has(r.stem) }
                val bytes = remember(version, r.id) { if (have) hills.regionBytes(r.stem) else 0L }
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.label(locale), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            when {
                                d != null -> stringResource(R.string.map_downloading, formatBytes(d.done), formatBytes(d.total))
                                have -> stringResource(R.string.map_installed, formatBytes(bytes))
                                extracting -> stringResource(R.string.md_hills_extracting)
                                else -> stringResource(R.string.ux3_not_installed)
                            },
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (d != null && d.total > 0) LinearProgressIndicator(progress = { (d.done.toFloat() / d.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                    }
                    when {
                        d != null -> IconButton(onClick = { app.maps.cancelDem(r) }) { Icon(Icons.Default.Close, stringResource(R.string.common_cancel)) }
                        have -> IconButton(onClick = { delRegion = r }) { Icon(Icons.Default.DeleteOutline, stringResource(R.string.common_delete), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                        else -> IconButton(onClick = { app.maps.downloadDem(r, prefs.wifiOnly) }) { Icon(Icons.Default.Download, stringResource(R.string.map_get), tint = MaterialTheme.colorScheme.primary) }
                    }
                }
            }
        }
        if (total > 0) SettingGroup {
            SettingNavRow(stringResource(R.string.md_hills_clear), formatBytes(total), chevron = false) { confirmClear = true }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.md_hills_clear)) },
            text = { Text(stringResource(R.string.md_hills_status, hills.files().size, formatBytes(hills.totalBytes()))) },
            confirmButton = { TextButton(onClick = { app.maps.clearHills(); confirmClear = false }) { Text(stringResource(R.string.common_delete)) } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    delRegion?.let { r ->
        AlertDialog(
            onDismissRequest = { delRegion = null },
            title = { Text(stringResource(R.string.common_delete)) },
            text = { Text(stringResource(R.string.mp_del_confirm, stringResource(R.string.ux3_hills_of, r.label(locale)))) },
            confirmButton = { TextButton(onClick = { app.maps.removeDem(r); delRegion = null }) { Text(stringResource(R.string.common_delete)) } },
            dismissButton = { TextButton(onClick = { delRegion = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

/** 지도 한 줄 아래에 붙는 길찾기 데이터 상태. 실패하면 그 자리에서 다시 받는다. */
@Composable
private fun RouteDataLine(c: com.magicconch.survival.map.RouteCoverage) {
    val app = LocalApp.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    when {
        c.downloading -> {
            Text("🧭 " + stringResource(R.string.rt_data_downloading, formatBytes(c.done), formatBytes(c.total)), fontSize = 12.sp, color = muted)
            LinearProgressIndicator(progress = { (c.done.toFloat() / c.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(top = 2.dp))
        }
        c.failed -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text("🧭 " + stringResource(R.string.rt_data_failed), fontSize = 12.sp, color = Sos, modifier = Modifier.weight(1f, fill = false))
            TextButton(onClick = { app.routes.retry() }) { Text(stringResource(R.string.rt_retry), fontSize = 12.sp) }
        }
        c.complete -> Text("🧭 " + stringResource(R.string.rt_data, formatBytes(c.bytes)), fontSize = 12.sp, color = Moss)
        else -> Text("🧭 " + stringResource(R.string.rt_data_partial, c.have, c.tiles.size), fontSize = 12.sp, color = muted)
    }
}

/** 오프라인 지도 내려받기. 항목이 많아 이 화면만 지연 목록을 쓴다. */
@Composable
private fun MapsPage(onBack: () -> Unit) {
    val app = LocalApp.current
    val prefs = app.prefs
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val installed by app.maps.installed.collectAsStateWithLifecycle()
    val dl by app.maps.downloads.collectAsStateWithLifecycle()
    val updates by app.maps.updates.collectAsStateWithLifecycle()
    val checking by app.maps.checking.collectAsStateWithLifecycle()
    val onServer by app.maps.onServer.collectAsStateWithLifecycle()
    val mapFormat by app.routes.format.collectAsStateWithLifecycle()
    val routeCoverage by app.routes.coverage.collectAsStateWithLifecycle()
    var confirmBasic by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(Unit) { app.maps.loadAvailability() }
    var filterKey by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var delFile by remember { mutableStateOf<java.io.File?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val name = ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0 && c.moveToFirst()) c.getString(i) else null
            } ?: "imported.pmtiles"
            scope.launch { app.maps.import(uri, name) }
        }
    }
    val locale = remember(prefs.language) { AppLocale.effectiveLocale(prefs.language) }
    val country = remember { AppLocale.deviceCountry(ctx) }
    val catalog = MapManager.catalog
    val labels = remember(locale) { catalog.associate { it.id to it.label(locale) } }
    val mine = remember(country) { if (country.isEmpty()) emptyList() else catalog.filter { country in it.isos } }
    val custom = installed.filter { f -> catalog.none { it.fileName == f.name } }
    val filter = filterKey ?: if (mine.isNotEmpty() || custom.isNotEmpty()) "mine" else "all"
    val q = query.trim().lowercase(locale)
    val shown = catalog.filter { r ->
        val inFilter = when (filter) {
            "mine" -> r in mine
            "installed" -> installed.any { it.name == r.fileName }
            "unstable" -> r.unstable
            "all" -> true
            else -> r.group.name == filter
        }
        inFilter && (q.isEmpty() || labels[r.id].orEmpty().lowercase(locale).contains(q) || r.fallback.lowercase().contains(q) || r.fileName.contains(q))
    }.sortedWith(compareBy({ it.group.ordinal }, { labels[it.id] }))
    // 직접 가져온 지도는 카탈로그에 없으므로 내 지역·설치됨·전체에서 따로 보여 준다.
    val shownCustom = if (filter == "mine" || filter == "installed" || filter == "all") {
        custom.filter { q.isEmpty() || it.name.lowercase(locale).contains(q) }
    } else emptyList()
    val updatable = catalog.filter { r -> updates[r.id]?.available == true && installed.any { it.name == r.fileName } && dl[r.id] == null }
    // 지형 자료는 MapManager 가 지도와 함께 받는다. 대피소·AED 위치 자료는 한국 것뿐이라 한국 지도를 받거나 고칠 때 같이 받는다.
    // 따로 받는 메뉴는 없다. 지도 한 줄에서 함께 받고, 함께 지운다.
    val withPlaces = { r: com.magicconch.survival.map.MapRegion -> if (PlaceBundle.covers(r.isos)) app.places.download(prefs.wifiOnly, quiet = true) }
    val placeInfo by app.places.info.collectAsStateWithLifecycle()
    val placePhase by app.places.phase.collectAsStateWithLifecycle()
    val placeProgress by app.places.progress.collectAsStateWithLifecycle()
    // 예전 버전에서 지도만 받았거나 위치 자료를 따로 지운 사람도, 이 화면을 열면 빠진 자료를 채운다.
    LaunchedEffect(installed) {
        val hasKr = catalog.any { r -> PlaceBundle.covers(r.isos) && installed.any { it.name == r.fileName } }
        if (hasKr && app.places.info.value == null && app.places.phase.value == com.magicconch.survival.kb.DrugDownloadPack.Phase.IDLE) {
            app.places.download(prefs.wifiOnly, quiet = true)
        }
    }

    Column(Modifier.fillMaxSize()) {
        PageHeader(stringResource(R.string.ui_offline_maps), onBack) {
            IconButton(onClick = { picker.launch(arrayOf("*/*")) }) { Icon(Icons.Default.FileOpen, stringResource(R.string.map_import)) }
            IconButton(enabled = !checking, onClick = { scope.launch { app.maps.checkUpdates(); app.routes.checkUpdates() } }) {
                if (checking) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Icon(Icons.Default.Refresh, stringResource(R.string.map_check))
            }
        }
        // 지도 형식: 기본 지도(보기·검색)와 길찾기 지도(받은 지도마다 길찾기 데이터를 더 받는다).
        SettingSegments(
            stringResource(R.string.rt_format),
            listOf(MapFormat.BASIC to stringResource(R.string.rt_format_basic), MapFormat.ROUTABLE to stringResource(R.string.rt_format_routable)),
            mapFormat,
        ) { f ->
            val have = app.routes.totalBytes()
            if (f == MapFormat.BASIC && have > 0) confirmBasic = have else app.routes.setFormat(f)
        }
        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true,
            placeholder = { Text(stringResource(R.string.map_search)) },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
        )
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val chips = buildList {
                if (mine.isNotEmpty() || custom.isNotEmpty()) add("mine" to stringResource(R.string.map_f_mine))
                add("installed" to stringResource(R.string.map_f_installed))
                add("all" to stringResource(R.string.map_f_all))
                add("unstable" to stringResource(R.string.map_f_unstable))
                // 받을 지도가 없는 대륙(남미·오세아니아 등)은 칩을 두지 않는다.
                MapGroup.values().filter { g -> catalog.any { it.group == g } }.forEach { add(it.name to groupLabel(it)) }
            }
            chips.forEach { (k, label) -> FilterChip(selected = filter == k, onClick = { filterKey = k }, label = { Text(label) }) }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (updatable.isNotEmpty()) item {
                Button(onClick = { updatable.forEach { app.maps.update(it, prefs.wifiOnly); withPlaces(it) } }, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
                    Text(stringResource(R.string.map_update_all, updatable.size))
                }
            }
            if (shown.isEmpty() && shownCustom.isEmpty()) item { Text(stringResource(R.string.map_none), Modifier.fillMaxWidth().padding(24.dp), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            var lastGroup: MapGroup? = null
            shown.forEach { r ->
                if (filter != "mine" && r.group != lastGroup) {
                    lastGroup = r.group
                    item(key = "g" + r.group.name) { Text(groupLabel(r.group), Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary) }
                }
                item(key = r.id) {
                    val d = dl[r.id]
                    val have = installed.firstOrNull { it.name == r.fileName }
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 6.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(labels[r.id].orEmpty(), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                when {
                                    d != null && !d.failed -> stringResource(R.string.map_downloading, formatBytes(d.done), formatBytes(d.total))
                                    d != null && d.failed -> stringResource(R.string.map_failed)
                                    have != null -> stringResource(R.string.map_installed, formatBytes(have.length())) + when (updates[r.id]?.available) {
                                        true -> stringResource(R.string.map_new)
                                        false -> stringResource(R.string.map_latest)
                                        null -> ""
                                    }
                                    onServer?.contains(r.id) == false -> stringResource(R.string.map_not_on_server)
                                    else -> r.sizeLabel
                                }, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (d != null && !d.failed && d.total > 0) LinearProgressIndicator(progress = { (d.done.toFloat() / d.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                            if (have != null && mapFormat == MapFormat.ROUTABLE) routeCoverage[r.fileName]?.let { RouteDataLine(it) }
                            // 한국 지도에는 대피소·AED 위치가 함께 들어 있다. 받았는지, 받는 중인지를 지도 줄 아래에 적는다.
                            if (PlaceBundle.covers(r.isos)) {
                                val placeLine = when {
                                    placePhase == com.magicconch.survival.kb.DrugDownloadPack.Phase.DOWNLOADING && placeProgress.total > 0 ->
                                        stringResource(R.string.hg_places_downloading, (placeProgress.done * 100 / placeProgress.total).toInt())
                                    placePhase != com.magicconch.survival.kb.DrugDownloadPack.Phase.IDLE -> stringResource(R.string.hg_places_checking)
                                    placeInfo != null -> stringResource(R.string.hg_places_included, placeInfo!!.count.toInt(), placeInfo!!.dataDate)
                                    else -> stringResource(R.string.hg_places_with_map)
                                }
                                Text("🏠💓 $placeLine", fontSize = 12.sp, color = if (placeInfo != null) Moss else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        when {
                            d != null && !d.failed -> IconButton(onClick = { app.maps.cancel(r) }) { Icon(Icons.Default.Close, stringResource(R.string.common_cancel)) }
                            have != null -> {
                                if (updates[r.id]?.available == true) TextButton(onClick = { app.maps.update(r, prefs.wifiOnly); withPlaces(r) }) { Text(stringResource(R.string.map_update)) }
                                IconButton(onClick = { delFile = have }) { Icon(Icons.Default.DeleteOutline, stringResource(R.string.common_delete), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                            onServer?.contains(r.id) == false -> Unit
                            else -> IconButton(onClick = { app.maps.download(r, prefs.wifiOnly); withPlaces(r) }) { Icon(Icons.Default.Download, stringResource(R.string.map_get), tint = MaterialTheme.colorScheme.primary) }
                        }
                    }
                }
            }
            if (shownCustom.isNotEmpty()) {
                item { Text(stringResource(R.string.ui_imported), Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary) }
                items(shownCustom, key = { "c" + it.name }) { f ->
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${f.name} (${formatBytes(f.length())})", Modifier.weight(1f), fontSize = 14.sp)
                        IconButton(onClick = { delFile = f }) { Icon(Icons.Default.DeleteOutline, stringResource(R.string.common_delete), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
        }
    }

    confirmBasic?.let { bytes ->
        AlertDialog(
            onDismissRequest = { confirmBasic = null },
            title = { Text(stringResource(R.string.rt_clear_confirm, formatBytes(bytes))) },
            confirmButton = { TextButton(onClick = { app.routes.setFormat(MapFormat.BASIC); confirmBasic = null }) { Text(stringResource(R.string.common_delete)) } },
            dismissButton = { TextButton(onClick = { confirmBasic = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    delFile?.let { f ->
        AlertDialog(
            onDismissRequest = { delFile = null },
            title = { Text(stringResource(R.string.common_delete)) },
            text = { Text(stringResource(R.string.mp_del_confirm, f.nameWithoutExtension)) },
            confirmButton = {
                TextButton(onClick = {
                    app.maps.delete(f)
                    // 위치 자료를 함께 쓰는 지도가 더 남아 있지 않으면 같이 지운다.
                    val stillKr = catalog.any { r -> PlaceBundle.covers(r.isos) && r.fileName != f.name && installed.any { it.name == r.fileName } }
                    if (catalog.any { it.fileName == f.name && PlaceBundle.covers(it.isos) } && !stillKr) app.places.delete()
                    delFile = null
                }) { Text(stringResource(R.string.common_delete)) }
            },
            dismissButton = { TextButton(onClick = { delFile = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

/**
 * 도구 탭에 보일 것과 순서. 도구 탭처럼 종류별로 묶어 보이고, 손잡이를 끌어 종류 안에서 순서를 바꾼다
 * (화면 낭독기에는 위/아래 이동 동작을 준다). 종류 제목 옆의 화살표로 종류의 순서도 바꾼다.
 */
@Composable
private fun ToolsPage(onBack: () -> Unit) {
    val prefs = LocalApp.current.prefs
    val ctx = LocalContext.current
    val tiles = remember { toolTiles(ctx).associateBy { it.route } }
    var groups by remember { mutableStateOf(ToolGroup.ordered(prefs.toolGroupOrder)) }
    var order by remember { mutableStateOf(ToolGroup.arrange(ToolMenu.ordered(prefs.toolOrder, tiles.keys.toList()), groups)) }
    var hidden by remember { mutableStateOf(prefs.toolHidden) }
    var dragging by remember { mutableStateOf<String?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var rowHeight by remember { mutableIntStateOf(1) }
    val upLabel = stringResource(R.string.set_tool_move_up)
    val downLabel = stringResource(R.string.set_tool_move_down)

    fun move(route: String, delta: Int) { order = ToolMenu.moveInGroup(order, route, delta, ToolGroup::of) }
    // 도구가 하나도 없는 종류는 보이지 않으므로 화살표는 보이는 종류끼리만 자리를 바꾼다.
    val shownGroups = groups.filter { g -> order.any { ToolGroup.of(it) == g } }
    fun moveGroup(g: ToolGroup, delta: Int) {
        val i = shownGroups.indexOf(g)
        val other = shownGroups.getOrNull(i + delta) ?: return
        val names = groups.map { it.name }.toMutableList()
        val a = names.indexOf(g.name); val b = names.indexOf(other.name)
        names[a] = other.name; names[b] = g.name
        groups = names.map { ToolGroup.valueOf(it) }
        prefs.toolGroupOrder = names
        order = ToolGroup.arrange(order, groups)
        prefs.toolOrder = order
    }
    var recentShown by remember { mutableStateOf(prefs.toolRecentShown) }

    ScrollPage(stringResource(R.string.set_sec_tools), onBack) {
        SettingGroup {
            SettingSwitchRow(stringResource(R.string.set_tool_recent), recentShown) { recentShown = it; prefs.toolRecentShown = it }
        }
        groups.forEachIndexed { gi, g ->
            val inGroup = order.filter { ToolGroup.of(it) == g }
            if (inGroup.isEmpty()) return@forEachIndexed
            key("g:" + g.name) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(g.title), Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
                    IconButton(onClick = { moveGroup(g, -1) }, enabled = shownGroups.firstOrNull() != g) {
                        Icon(Icons.Default.KeyboardArrowUp, stringResource(R.string.set_tool_group_up, stringResource(g.title)))
                    }
                    IconButton(onClick = { moveGroup(g, 1) }, enabled = shownGroups.lastOrNull() != g) {
                        Icon(Icons.Default.KeyboardArrowDown, stringResource(R.string.set_tool_group_down, stringResource(g.title)))
                    }
                }
            }
            SettingGroup {
                inGroup.forEach { route ->
                    key(route) {
                        val tile = tiles.getValue(route)
                        val active = dragging == route
                        Row(
                            Modifier.fillMaxWidth()
                                .onSizeChanged { rowHeight = it.height }
                                .zIndex(if (active) 1f else 0f)
                                .graphicsLayer { translationY = if (active) dragY else 0f }
                                .background(if (active) MaterialTheme.colorScheme.surface else androidx.compose.ui.graphics.Color.Transparent)
                                .padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // 화면 낭독기가 머무를 수 있도록 이동 동작은 이름이 있는 손잡이에 둔다.
                            Icon(
                                Icons.Default.DragHandle, stringResource(tile.title),
                                Modifier.padding(4.dp).size(36.dp).padding(6.dp).semantics {
                                    customActions = listOf(
                                        CustomAccessibilityAction(upLabel) { move(route, -1); prefs.toolOrder = order; true },
                                        CustomAccessibilityAction(downLabel) { move(route, 1); prefs.toolOrder = order; true },
                                    )
                                }.pointerInput(route) {
                                    detectDragGestures(
                                        onDragStart = { dragging = route; dragY = 0f },
                                        onDrag = { change, amount ->
                                            change.consume()
                                            dragY += amount.y
                                            val before = order
                                            if (dragY > rowHeight / 2f) { move(route, 1); if (order != before) dragY -= rowHeight }
                                            else if (dragY < -rowHeight / 2f) { move(route, -1); if (order != before) dragY += rowHeight }
                                        },
                                        onDragEnd = { dragging = null; dragY = 0f; prefs.toolOrder = order },
                                        onDragCancel = { dragging = null; dragY = 0f; prefs.toolOrder = order },
                                    )
                                },
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Icon(tile.icon, null, tint = tile.tint, modifier = Modifier.padding(start = 4.dp))
                            Text(stringResource(tile.title), Modifier.weight(1f).padding(start = 12.dp), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Switch(checked = route !in hidden, onCheckedChange = { on ->
                                hidden = if (on) hidden - route else hidden + route
                                prefs.toolHidden = hidden
                            })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PowerPage(onBack: () -> Unit) {
    val app = LocalApp.current
    val manual by app.power.manual.collectAsStateWithLifecycle()
    val auto by app.power.auto.collectAsStateWithLifecycle()
    val blackTheme by app.power.blackTheme.collectAsStateWithLifecycle()
    val active by app.power.active.collectAsStateWithLifecycle()
    val battery by app.battery.state.collectAsStateWithLifecycle()

    ScrollPage(stringResource(R.string.set_sec_saver), onBack) {
        com.magicconch.survival.tools.BatteryTargetCard()
        SettingGroup {
            SettingSwitchRow(
                stringResource(R.string.set_saver), manual,
                value = stringResource(R.string.saver_warn_short),
            ) { app.power.setManual(it) }
            SettingSwitchRow(
                stringResource(R.string.ui_saver_auto, PowerPolicy.AUTO_THRESHOLD_PERCENT), auto,
                value = if (!manual && PowerPolicy.isActive(false, auto, battery.percent, battery.charging)) {
                    stringResource(R.string.set_saver_auto_now)
                } else null,
            ) { app.power.setAuto(it) }
            SettingSwitchRow(
                stringResource(R.string.set_black_theme), blackTheme || active,
                enabled = !active,
            ) { app.power.setBlackTheme(it) }
            // 세부 설정은 완전 검정 화면에서만 적용되므로 그때만 보인다. 극한 효율은 초록, 암실은 빨강 한 가지 색으로 모든 화면을 그린다.
            if (AppLook.black) SettingSegments(
                title = stringResource(R.string.ux_set_dark_detail),
                options = listOf(
                    DarkVariant.OFF to stringResource(R.string.ui_off),
                    DarkVariant.GREEN to stringResource(R.string.ux_set_dark_green),
                    DarkVariant.RED to stringResource(R.string.ux_set_dark_red),
                ),
                selected = AppLook.variant,
                onSelect = { AppLook.variant = it; app.prefs.darkVariant = it.key },
            )
        }
    }
}

@Composable
private fun AboutPage(onBack: () -> Unit) {
    var showMorseLicense by remember { mutableStateOf(false) }
    var showGuideCredits by remember { mutableStateOf(false) }
    val drugPack by LocalApp.current.drugs.info.collectAsStateWithLifecycle()
    val guidePack by LocalApp.current.fieldGuide.info.collectAsStateWithLifecycle()
    ScrollPage(stringResource(R.string.ui_about), onBack) {
        SettingGroup {
            Text(stringResource(R.string.about_disclaimer), Modifier.padding(16.dp), fontSize = 13.sp)
        }
        SettingGroup(stringResource(R.string.set_about_title)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.about_models), fontSize = 13.sp)
                Text(stringResource(R.string.about_maps), fontSize = 13.sp)
                Text(stringResource(R.string.about_guides), fontSize = 13.sp)
                Text(stringResource(R.string.about_sun), fontSize = 13.sp)
                drugPack?.let { Text(stringResource(R.string.tool_drugs) + ": " + stringResource(R.string.dg_data_basis, it.dataDate, it.count, it.source), fontSize = 13.sp) }
                // 도감 사진의 저작자·라이선스(CC BY·BY-SA 표시 의무)는 도감 화면 대신 여기서 모아 보인다.
                if (guidePack != null) Text(stringResource(R.string.about_guide_photos), fontSize = 13.sp, modifier = Modifier.clickable { showGuideCredits = true })
                // 모스 수신기는 도구 탭에 있고, 여기에는 그 라이선스만 둔다.
                Text(stringResource(R.string.mr_credit), fontSize = 13.sp, modifier = Modifier.clickable { showMorseLicense = true })
            }
        }
    }
    if (showGuideCredits) GuidePhotoCreditsDialog { showGuideCredits = false }
    if (showMorseLicense) {
        AlertDialog(
            onDismissRequest = { showMorseLicense = false },
            confirmButton = { TextButton(onClick = { showMorseLicense = false }) { Text(stringResource(android.R.string.ok)) } },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        stringResource(R.string.mr_license_text),
                        fontSize = 11.sp,
                        style = androidx.compose.ui.text.TextStyle(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
        )
    }
}

/** 도감 사진 출처 전체. 종 이름 아래에 사진마다 저작자·라이선스·원본 주소. */
@Composable
private fun GuidePhotoCreditsDialog(onClose: () -> Unit) {
    val guide = LocalApp.current.fieldGuide
    val credits by produceState<List<com.magicconch.survival.kb.guide.SpeciesPhotoCredit>?>(null) { value = guide.allCredits() }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.fgs_credits)) },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(android.R.string.ok)) } },
        text = {
            val list = credits
            if (list == null) CircularProgressIndicator()
            else LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(list.size) { i ->
                    val c = list[i]
                    Column {
                        if (i == 0 || list[i - 1].speciesKey != c.speciesKey) {
                            Text(c.ko.ifBlank { c.sci }, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                        }
                        Text(
                            stringResource(R.string.fgs_credit, c.credit.idx + 1, c.credit.attribution, c.credit.license),
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (c.credit.url.isNotBlank()) Text(c.credit.url, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                }
            }
        },
    )
}

@Composable
private fun tierLabel(t: ModelSpec.Tier): String = stringResource(
    when (t) {
        ModelSpec.Tier.LOW -> R.string.tier_low
        ModelSpec.Tier.HIGH -> R.string.tier_high
    },
)

@Composable
private fun groupLabel(g: MapGroup): String = stringResource(
    when (g) {
        MapGroup.ASIA -> R.string.grp_asia
        MapGroup.EUROPE -> R.string.grp_europe
        MapGroup.AFRICA -> R.string.grp_africa
        MapGroup.NA -> R.string.grp_na
        MapGroup.CA -> R.string.grp_ca
        MapGroup.SA -> R.string.grp_sa
        MapGroup.OCEANIA -> R.string.grp_oceania
    },
)

/** 홈 구성: 홈 화면 위젯의 순서·크기·표시를 고친다. 홈에서 직접 끌어 고치는 편집과 같은 배치를 쓴다. */
@Composable
private fun HomeLayoutPage(onBack: () -> Unit) {
    val prefs = LocalApp.current.prefs
    val cols = rememberHomeColumns()
    val wide = isWideScreen()
    val slots = HomeLayouts.get(prefs, cols, wide)
    var adding by remember { mutableStateOf(false) }
    var resetAsk by remember { mutableStateOf(false) }
    fun save(n: List<WidgetSlot>) = HomeLayouts.set(prefs, cols, wide, n)

    ScrollPage(stringResource(R.string.hg_set_title), onBack) {
        SettingGroup {
            SettingNavRow(stringResource(R.string.hg_set_edit_home), icon = Icons.Default.Dashboard) { HomeEdit.openOnHome() }
            Text(
                stringResource(R.string.hg_set_cols, cols),
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        SettingGroup(stringResource(R.string.hg_set_widgets)) {
            if (slots.isEmpty()) Text(stringResource(R.string.hg_empty), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            slots.forEachIndexed { i, s ->
                val w = s.widget
                val width = if (s.w >= cols) stringResource(R.string.hg_set_full) else s.w.toString()
                Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(widgetIcon(w), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(stringResource(w.title), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(stringResource(w.desc), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = { save(HomeLayout.move(slots, i, i - 1)) }, enabled = i > 0) {
                            Icon(Icons.Default.KeyboardArrowUp, stringResource(R.string.hg_move_earlier))
                        }
                        IconButton(onClick = { save(HomeLayout.move(slots, i, i + 1)) }, enabled = i < slots.lastIndex) {
                            Icon(Icons.Default.KeyboardArrowDown, stringResource(R.string.hg_move_later))
                        }
                        IconButton(onClick = { save(HomeLayout.remove(slots, w)) }) {
                            Icon(Icons.Default.Close, stringResource(R.string.hg_remove, stringResource(w.title)))
                        }
                    }
                    Row(Modifier.padding(start = 34.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        SizeStepper(stringResource(R.string.hg_set_width), width,
                            canDown = s.w > HomeLayout.clamp(s.copy(w = 1), cols).w, canUp = s.w < cols,
                            onDown = { save(HomeLayout.resize(slots, w, s.w - 1, s.h, cols)) },
                            onUp = { save(HomeLayout.resize(slots, w, s.w + 1, s.h, cols)) })
                        SizeStepper(stringResource(R.string.hg_set_height), s.h.toString(),
                            canDown = s.h > w.minH, canUp = s.h < w.maxH,
                            onDown = { save(HomeLayout.resize(slots, w, s.w, s.h - 1, cols)) },
                            onUp = { save(HomeLayout.resize(slots, w, s.w, s.h + 1, cols)) })
                    }
                }
            }
            SettingNavRow(stringResource(R.string.hg_add), icon = Icons.Default.Apps, chevron = false) { adding = true }
            SettingNavRow(stringResource(R.string.hg_reset), icon = Icons.Default.Refresh, chevron = false) { resetAsk = true }
        }
    }
    if (adding) AddWidgetDialog(slots.map { it.widget }.toSet(), onPick = { save(HomeLayout.add(slots, it, cols, wide)); adding = false }, onDismiss = { adding = false })
    if (resetAsk) AlertDialog(
        onDismissRequest = { resetAsk = false },
        title = { Text(stringResource(R.string.hg_reset)) },
        text = { Text(stringResource(R.string.hg_reset_confirm)) },
        confirmButton = { TextButton(onClick = { HomeLayouts.reset(prefs, cols, wide); resetAsk = false }) { Text(stringResource(R.string.hg_reset)) } },
        dismissButton = { TextButton(onClick = { resetAsk = false }) { Text(stringResource(R.string.common_cancel)) } },
    )
}

@Composable
private fun SizeStepper(label: String, value: String, canDown: Boolean, canUp: Boolean, onDown: () -> Unit, onUp: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = onDown, enabled = canDown) { Text("−", fontSize = 18.sp, fontWeight = FontWeight.Bold) }
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        TextButton(onClick = onUp, enabled = canUp) { Text("+", fontSize = 18.sp, fontWeight = FontWeight.Bold) }
    }
}
