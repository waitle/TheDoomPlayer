package com.magicconch.survival.ui

import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.kb.DrugDownloadPack
import com.magicconch.survival.kb.UserDocsPack
import com.magicconch.survival.llm.LlmEngine
import com.magicconch.survival.llm.ModelCatalog
import com.magicconch.survival.llm.ModelManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * 외부 데이터: 앱 밖에서 받아 오는 모든 것(모델, 자료 팩, 도감, 지도)을 한 화면에 모은다.
 * 항목마다 같은 꼴을 쓴다: 제목과 상태 한 줄, 오른쪽에 받기(+파일에서 가져오기) / 받는 중이면 취소 / 받았으면 갱신·지우기.
 * 여러 파일을 고르는 항목(대화 모델, 자료 팩, 오프라인 지도, 지형 음영)은 같은 꼴의 줄에 화살표를 달아 관리 화면으로 들어간다.
 * 다른 화면에서 자료가 없을 때는 [dataRoute] 로 이 화면의 그 항목을 짚어 연다.
 */

/** 외부 데이터 화면에서 짚을 수 있는 항목. 길 이름("settings/data/<key>")에 쓴다. */
object DataKey {
    const val MODEL = "model"
    const val DECISION = "decision"
    const val PACKS = "packs"
    const val USER_DOCS = "userdocs"
    const val DRUGS = "drugs"
    const val FIELD_GUIDE = "fieldguide"
    const val VISION = "vision"
    const val MAPS = "maps"
    const val HILLS = "hills"
    const val PLACES = "places"
}

/** [key] 항목을 짚어 여는 길. 대화 모델과 결정 모델은 AI 설정에, 나머지는 외부 데이터에 있다. */
fun dataRoute(key: String): String =
    if (key == DataKey.MODEL || key == DataKey.DECISION) "settings/ai/$key" else "settings/data/$key"

/** 항목의 지금 상태. 오른쪽에 무엇을 둘지 정한다. */
sealed interface DataState {
    data object Missing : DataState
    data object Installed : DataState
    /** 받거나 가져오거나 확인하는 중. [total] 이 0 이면 얼마나 남았는지 모른다. [onCancel] 이 없으면 멈출 수 없다. */
    data class Busy(val done: Long = 0, val total: Long = 0, val onCancel: (() -> Unit)? = null) : DataState
}

/** 짚어 연 항목을 화면에 들이고 몇 번 깜빡여 눈에 띄게 한다. 다 보여 주면 [onShown]. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.focusPulse(active: Boolean, onShown: () -> Unit): Modifier {
    val requester = remember { BringIntoViewRequester() }
    val glow = remember { Animatable(0f) }
    val reduce = LocalReduceMotion.current
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        // 화면이 처음 그려지고 자리가 잡힌 뒤에 들인다.
        delay(200)
        requester.bringIntoView()
        if (reduce) { glow.snapTo(1f); delay(1800) }
        else repeat(3) { glow.animateTo(1f, tween(300)); glow.animateTo(0.25f, tween(380)) }
        glow.animateTo(0f, tween(400))
        onShown()
    }
    val tint = MaterialTheme.colorScheme.primary
    return this.bringIntoViewRequester(requester).drawBehind { if (glow.value > 0f) drawRect(tint.copy(alpha = 0.28f * glow.value)) }
}

/** 받는 항목 한 줄. 지우기 전에 [deleteText] 로 한 번 묻는다. */
@Composable
fun DataItem(
    title: String,
    status: String,
    state: DataState,
    focused: Boolean = false,
    onFocusShown: () -> Unit = {},
    desc: String? = null,
    error: String? = null,
    getLabel: String = stringResource(R.string.xd_get),
    onGet: (() -> Unit)? = null,
    onImport: (() -> Unit)? = null,
    onUpdate: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    deleteText: String? = null,
    extraActions: (@Composable RowScope.() -> Unit)? = null,
) {
    var confirmDelete by remember { mutableStateOf(false) }
    val note = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().focusPulse(focused, onFocusShown).padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(status, fontSize = 12.sp, color = note, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            when (state) {
                DataState.Missing -> {
                    if (onImport != null) IconButton(onClick = onImport) { Icon(Icons.Default.FileOpen, stringResource(R.string.set_import_file)) }
                    if (onGet != null) FilledTonalButton(onClick = onGet) { Text(getLabel, maxLines = 1) }
                }
                DataState.Installed -> {
                    extraActions?.invoke(this)
                    if (onUpdate != null) TextButton(onClick = onUpdate) { Text(stringResource(R.string.xd_update), maxLines = 1) }
                    if (onDelete != null) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.DeleteOutline, stringResource(R.string.common_delete), tint = Sos) }
                }
                is DataState.Busy -> {
                    val cancel = state.onCancel
                    if (cancel != null) IconButton(onClick = cancel) { Icon(Icons.Default.Close, stringResource(R.string.common_cancel)) }
                    else CircularProgressIndicator(Modifier.padding(end = 12.dp).size(20.dp), strokeWidth = 2.dp)
                }
            }
        }
        if (state is DataState.Busy) Column(Modifier.padding(top = 6.dp, end = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (state.total > 0) {
                LinearProgressIndicator(progress = { (state.done.toFloat() / state.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                Text("${formatBytes(state.done)} / ${formatBytes(state.total)}", fontSize = 12.sp, color = note)
            } else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (error != null) Text(error, Modifier.padding(top = 4.dp, end = 8.dp), fontSize = 12.sp, color = Sos)
        if (desc != null && state == DataState.Missing) Text(desc, Modifier.padding(top = 4.dp, end = 8.dp), fontSize = 12.sp, color = note)
    }

    if (confirmDelete && onDelete != null) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(title) },
        text = { Text(deleteText ?: stringResource(R.string.fg_delete_confirm, title, status)) },
        confirmButton = { TextButton(onClick = { onDelete(); confirmDelete = false }) { Text(stringResource(R.string.common_delete)) } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** 관리 화면으로 들어가는 항목 한 줄. [DataItem] 과 같은 꼴에 오른쪽 화살표를 단다. [missing] 이면 넛지 점을 띄운다. */
@Composable
fun DataNavRow(title: String, status: String, missing: Boolean = false, focused: Boolean = false, onFocusShown: () -> Unit = {}, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().focusPulse(focused, onFocusShown).clickable(onClick = onClick).padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (missing) Box(Modifier.padding(start = 8.dp).size(8.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
            }
            Text(status, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Divider() = HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

/** 외부 데이터 화면. [focus] 는 짚어 보여 줄 항목([DataKey])이다. */
@Composable
internal fun DataPage(onBack: () -> Unit, focus: String?, onFocusShown: () -> Unit, onOpen: (SettingsPage) -> Unit) {
    val app = LocalApp.current
    val packs by app.packs.packs.collectAsStateWithLifecycle()
    val installedMaps by app.maps.installed.collectAsStateWithLifecycle()
    val updates by app.maps.updates.collectAsStateWithLifecycle()
    val hillsVersion by app.maps.hillsVersion.collectAsStateWithLifecycle()
    val hillsBytes = remember(hillsVersion) { app.maps.hills.totalBytes() }
    fun f(key: String) = focus == key

    ScrollPage(stringResource(R.string.xd_title), onBack) {
        SettingGroup {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                LabelValue(stringResource(R.string.set_free), formatBytes(app.packs.freeStorageBytes()))
            }
        }
        SettingGroup(stringResource(R.string.xd_grp_kb)) {
            DataNavRow(
                stringResource(R.string.pk_title), packsLabel(packs.filter { it.id != UserDocsPack.PACK_ID }),
                focused = f(DataKey.PACKS), onFocusShown = onFocusShown,
            ) { onOpen(SettingsPage.PACKS) }
            Divider()
            UserDocsItem(f(DataKey.USER_DOCS), onFocusShown)
            Divider()
            DrugDataItem(f(DataKey.DRUGS), onFocusShown)
        }
        SettingGroup(stringResource(R.string.xd_grp_guide)) {
            PackItem(
                app.fieldGuide, stringResource(R.string.fg_data_title), stringResource(R.string.fg_desc), f(DataKey.FIELD_GUIDE), onFocusShown,
            ) { i, bytes -> stringResource(R.string.fg_installed, i.dataDate, i.count.toInt(), formatBytes(bytes)) }
            Divider()
            PackItem(
                app.fieldGuideVision, stringResource(R.string.fgv_title), stringResource(R.string.fgv_desc), f(DataKey.VISION), onFocusShown,
            ) { i, bytes -> stringResource(R.string.fgv_installed, i.dataDate, formatBytes(bytes)) }
        }
        SettingGroup(stringResource(R.string.xd_grp_map)) {
            DataNavRow(
                stringResource(R.string.ui_offline_maps),
                if (installedMaps.isEmpty()) stringResource(R.string.ui_not_installed) else stringResource(R.string.ui_installed_n, installedMaps.size),
                missing = installedMaps.isEmpty() || updates.values.any { it.available == true }, focused = f(DataKey.MAPS), onFocusShown = onFocusShown,
            ) { onOpen(SettingsPage.MAPS) }
            Divider()
            DataNavRow(
                stringResource(R.string.ux3_hills_data),
                if (hillsBytes > 0) formatBytes(hillsBytes) else stringResource(R.string.ui_not_installed),
                focused = f(DataKey.HILLS), onFocusShown = onFocusShown,
            ) { onOpen(SettingsPage.HILLS) }
            Divider()
            PackItem(
                app.places, stringResource(R.string.pl_data_title), stringResource(R.string.fg_places_desc), f(DataKey.PLACES), onFocusShown,
            ) { i, bytes -> stringResource(R.string.pl_installed, i.dataDate, i.count.toInt()) + " · " + formatBytes(bytes) }
        }
    }
}

/** 설정 대메뉴의 외부 데이터 줄에 붙는 요약: 받아 둔 항목 수. */
@Composable
internal fun dataSummary(): String {
    val app = LocalApp.current
    val packs by app.packs.packs.collectAsStateWithLifecycle()
    val maps by app.maps.installed.collectAsStateWithLifecycle()
    val hillsVersion by app.maps.hillsVersion.collectAsStateWithLifecycle()
    val single = listOf(app.drugImages, app.drugDocs, app.fieldGuide, app.fieldGuideVision, app.places).map { it.info.collectAsStateWithLifecycle().value != null }
    val hills = remember(hillsVersion) { app.maps.hills.totalBytes() > 0 }
    val n = listOf(
        packs.any { it.id != UserDocsPack.PACK_ID },
        single[0] || single[1], single[2], single[3], single[4],
        maps.isNotEmpty(), hills,
    ).count { it }
    return stringResource(R.string.ui_installed_n, n)
}

/** 서버에서 받는 팩 하나(도감, 사진 검색 모델, 대피소·AED 위치). */
@Composable
private fun PackItem(
    pack: DrugDownloadPack<*>,
    title: String,
    desc: String,
    focused: Boolean,
    onFocusShown: () -> Unit,
    installedText: @Composable (DrugDownloadPack.Installed, Long) -> String,
) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val info by pack.info.collectAsStateWithLifecycle()
    val phase by pack.phase.collectAsStateWithLifecycle()
    val progress by pack.progress.collectAsStateWithLifecycle()
    val message by pack.message.collectAsStateWithLifecycle()
    LaunchedEffect(message) { message?.let { ctx.toast(it); pack.consumeMessage() } }
    val installed = info
    val get = { pack.download(wifiOnly = app.prefs.wifiOnly) }
    DataItem(
        title = title,
        status = if (installed != null) installedText(installed, pack.installedBytes()) else stringResource(R.string.ui_not_installed),
        state = when {
            phase == DrugDownloadPack.Phase.DOWNLOADING -> DataState.Busy(progress.done, progress.total) { pack.cancel() }
            phase != DrugDownloadPack.Phase.IDLE -> DataState.Busy()
            installed != null -> DataState.Installed
            else -> DataState.Missing
        },
        focused = focused, onFocusShown = onFocusShown,
        desc = desc,
        onGet = get, onUpdate = get, onDelete = { pack.delete() },
        deleteText = stringResource(R.string.fg_delete_confirm, title, formatBytes(pack.installedBytes())),
    )
}

/** 의약품 데이터: 낱알 사진 팩과 허가 문서 설명서 팩을 한 항목으로 함께 받고 지운다. */
@Composable
private fun DrugDataItem(focused: Boolean, onFocusShown: () -> Unit) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val packs = listOf(app.drugImages, app.drugDocs)
    val images by app.drugImages.info.collectAsStateWithLifecycle()
    val docs by app.drugDocs.info.collectAsStateWithLifecycle()
    val phases = packs.map { it.phase.collectAsStateWithLifecycle().value }
    val progress = packs.map { it.progress.collectAsStateWithLifecycle().value }
    for (pack in packs) {
        val message by pack.message.collectAsStateWithLifecycle()
        LaunchedEffect(message) { message?.let { ctx.toast(it); pack.consumeMessage() } }
    }
    val installed = images != null || docs != null
    val bytes = packs.sumOf { it.installedBytes() }
    val title = stringResource(R.string.dg_data_title)
    val status = if (!installed) stringResource(R.string.ui_not_installed) else listOfNotNull(
        images?.let { stringResource(R.string.dg_img_installed, it.dataDate, it.count.toInt()) },
        docs?.let { stringResource(R.string.dg_doc_installed, it.dataDate, it.count.toInt()) },
        formatBytes(bytes),
    ).joinToString(" · ")
    val get = { packs.forEach { it.download(wifiOnly = app.prefs.wifiOnly) } }
    // 받는 중인 팩들의 바이트를 합쳐 하나의 진행률로 보여 준다.
    val active = progress.filterIndexed { i, _ -> phases[i] == DrugDownloadPack.Phase.DOWNLOADING }
    DataItem(
        title = title,
        status = status,
        state = when {
            active.isNotEmpty() -> DataState.Busy(active.sumOf { it.done }, active.sumOf { it.total }) {
                packs.forEach { if (it.phase.value == DrugDownloadPack.Phase.DOWNLOADING) it.cancel() }
            }
            phases.any { it != DrugDownloadPack.Phase.IDLE } -> DataState.Busy()
            installed -> DataState.Installed
            else -> DataState.Missing
        },
        focused = focused, onFocusShown = onFocusShown,
        desc = stringResource(R.string.xd_drugs_desc),
        onGet = get, onUpdate = get, onDelete = { packs.forEach { it.delete() } },
        deleteText = stringResource(R.string.fg_delete_confirm, title, formatBytes(bytes)),
    )
}

/** 판단만 맡는 결정 모델([ModelCatalog.decision]). AI 설정에서 받고, 받아 두면 그 아래에서 누가 판단할지 고른다. */
@Composable
internal fun DecisionModelItem(focused: Boolean, onFocusShown: () -> Unit) {
    val app = LocalApp.current
    val prefs = app.prefs
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val spec = ModelCatalog.decision
    val states by app.models.states.collectAsStateWithLifecycle()
    val llm by app.llm.state.collectAsStateWithLifecycle()
    val applyLater = stringResource(R.string.ui_apply_on_reload)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch { app.models.importFrom(uri, spec) }
    }
    val m = states[spec.id] ?: ModelManager.State.NotInstalled
    // 결정 모델은 대화 모델을 올릴 때 함께 올린다. 받기가 끝났는데 대화 모델이 이미 올라와 있으면 그렇다고 알린다.
    val installed = m is ModelManager.State.Installed
    var wasInstalled by remember { mutableStateOf(installed) }
    LaunchedEffect(installed) {
        if (installed && !wasInstalled && llm is LlmEngine.State.Ready && !app.llm.hasDecider) ctx.toast(applyLater)
        wasInstalled = installed
    }
    DataItem(
        title = stringResource(R.string.set_judge_model),
        status = when (m) {
            is ModelManager.State.Installed -> formatBytes(m.bytes)
            else -> "${stringResource(R.string.ui_not_installed)} · ${spec.sizeLabel}"
        },
        state = when (m) {
            is ModelManager.State.Installed -> DataState.Installed
            is ModelManager.State.Downloading -> DataState.Busy(m.done, m.total) { app.models.cancelDownload(spec) }
            is ModelManager.State.Importing -> DataState.Busy(m.done, m.total)
            else -> DataState.Missing
        },
        focused = focused, onFocusShown = onFocusShown,
        desc = stringResource(spec.noteRes),
        error = (m as? ModelManager.State.Failed)?.reason,
        getLabel = stringResource(if (m is ModelManager.State.Failed) R.string.set_redownload else R.string.xd_get),
        onGet = { app.models.startDownload(prefs.wifiOnly, spec) },
        onImport = { picker.launch(arrayOf("*/*")) },
        // 올라와 있으면 그 파일을 지우지 않도록 먼저 내린다. 대화 모델도 함께 내려가고, 다음에 쓸 때 다시 올라온다.
        onDelete = { if (app.llm.hasDecider) app.llm.unload(); app.models.delete(spec) },
        deleteText = stringResource(R.string.set_del_text, spec.name, spec.sizeLabel),
    )
}

/** 내 자료 폴더. 받는 것이 아니라 고른 폴더를 휴대폰 안에서 색인하지만, AI가 찾아 읽는 자료라 함께 둔다. */
@Composable
private fun UserDocsItem(focused: Boolean, onFocusShown: () -> Unit) {
    val app = LocalApp.current
    val s by app.userDocs.status.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) app.userDocs.setFolder(uri)
    }
    val p = s.progress
    val folder = s.folder
    val status = when {
        folder == null -> stringResource(R.string.xd_no_folder)
        p != null -> folder + " · " + if (p.second > 0) stringResource(R.string.ud_reading, p.first, p.second) else stringResource(R.string.ud_scanning)
        s.builtAt > 0 -> folder + " · " + stringResource(R.string.ud_stats, s.docs, s.skipped) + " · " +
            DateUtils.getRelativeTimeSpanString(s.builtAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
        else -> folder
    }
    val error = s.error ?: if (p == null && s.builtAt > 0 && s.docs == 0) stringResource(R.string.ud_empty) else null
    DataItem(
        title = stringResource(R.string.ud_title),
        status = status,
        state = when {
            p != null -> DataState.Busy(p.first.toLong(), p.second.toLong())
            folder != null -> DataState.Installed
            else -> DataState.Missing
        },
        focused = focused, onFocusShown = onFocusShown,
        desc = stringResource(R.string.ud_desc) + "\n" + stringResource(R.string.ud_formats),
        error = error,
        getLabel = stringResource(R.string.ud_pick),
        onGet = { picker.launch(null) },
        onUpdate = { app.userDocs.rebuild() },
        onDelete = { app.userDocs.clear() },
        deleteText = stringResource(R.string.ud_clear_text),
        extraActions = { IconButton(onClick = { picker.launch(null) }) { Icon(Icons.Default.FolderOpen, stringResource(R.string.ud_change)) } },
    )
}

/** 자료가 없는 화면에 두는 안내와 버튼. 누르면 외부 데이터의 그 항목을 짚어 연다. */
@Composable
fun DataMissingCard(message: String, key: String, modifier: Modifier = Modifier) {
    val nav = LocalNav.current
    InfoCard(modifier) {
        Text(message, fontSize = 14.sp)
        FilledTonalButton(onClick = { nav(dataRoute(key)) }) { Text(stringResource(R.string.xd_go)) }
    }
}
