package com.magicconch.survival.tools

import com.magicconch.survival.ui.tile
import android.content.Context
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Hiking
import androidx.compose.material.icons.filled.DeviceHub
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.AssistChip
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Eco
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Medication
import androidx.compose.material.icons.filled.MedicalInformation
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.material.icons.filled.Sos
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import com.magicconch.survival.ui.toast
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import com.magicconch.survival.ui.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import com.magicconch.survival.ui.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.magicconch.survival.R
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
import androidx.compose.ui.platform.LocalResources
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

data class ToolTile(val route: String, val title: Int, val sub: Int, val icon: ImageVector, val tint: Color)

/** 이 기기에서 쓸 수 있는 도구 전부. 기본 순서다. */
fun toolTiles(ctx: Context): List<ToolTile> = buildList {
    add(ToolTile("tool/radio", R.string.tool_radio, R.string.tool_radio_sub, Icons.Default.Radio, Color(0xFFAB47BC)))
    add(ToolTile("tool/mesh", R.string.tool_mesh, R.string.tool_mesh_sub, Icons.Default.Forum, Color(0xFF5C6BC0)))
    add(ToolTile("tool/satellite", R.string.tool_satellite, R.string.tool_satellite_sub, Icons.Default.Hub, Color(0xFF26A69A)))
    add(ToolTile("tool/walkie", R.string.tool_walkie, R.string.tool_walkie_sub, ToolIcons.Walkie, Color(0xFF26A69A)))
    add(ToolTile("tool/compass", R.string.tool_compass, R.string.tool_compass_sub, Icons.Default.Explore, Color(0xFF42A5F5)))
    add(ToolTile("tool/journey", R.string.jy_title, R.string.jy_sub, Icons.Default.Hiking, Color(0xFF26A69A)))
    add(ToolTile("tool/landnav", R.string.tool_landnav, R.string.tool_landnav_sub, Icons.Default.TravelExplore, Color(0xFF5C9CE6)))
    add(ToolTile("tool/sos", R.string.tool_sos, R.string.tool_sos_sub, Icons.Default.Sos, Color(0xFFE53935)))
    if (ctx.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY)) {
        add(ToolTile("tool/morse", R.string.tool_morse, R.string.tool_morse_sub, ToolIcons.Morse, Color(0xFFFFCA28)))
    }
    add(ToolTile("tool/beacon", R.string.tool_beacon, R.string.tool_beacon_sub, Icons.Default.SettingsInputAntenna, Color(0xFF43A047)))
    add(ToolTile("tool/radar", R.string.tool_radar, R.string.tool_radar_sub, Icons.Default.Radar, Color(0xFF00ACC1)))
    if (Barometer.available(ctx)) add(ToolTile("tool/altimeter", R.string.tool_altimeter, R.string.tool_altimeter_sub, Icons.Default.Terrain, Color(0xFF8D6E63)))
    add(ToolTile("tool/timer", R.string.tool_timer, R.string.tool_timer_sub, Icons.Default.Timer, Color(0xFFFFA726)))
    add(ToolTile("tool/checklist", R.string.tool_checklist, R.string.tool_checklist_sub, Icons.Default.Checklist, Color(0xFF66BB6A)))
    add(ToolTile("tool/cpr", R.string.tool_cpr, R.string.tool_cpr_sub, Icons.Default.Favorite, Color(0xFFEC407A)))
    // 손끝을 비출 플래시가 있어야 잰다.
    if (ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)) {
        add(ToolTile("tool/pulse", R.string.tool_pulse, R.string.tool_pulse_sub, Icons.Default.MonitorHeart, Color(0xFFE57373)))
    }
    add(ToolTile("tool/supplies", R.string.tool_supplies, R.string.tool_supplies_sub, Icons.Default.Inventory2, Color(0xFF29B6F6)))
    add(ToolTile("tool/drugs", R.string.tool_drugs, R.string.tool_drugs_sub, Icons.Default.Medication, Color(0xFF26A69A)))
    add(ToolTile("tool/medical", R.string.tool_medical, R.string.tool_medical_sub, Icons.Default.MedicalInformation, Color(0xFFEF5350)))
    add(ToolTile("tool/fieldguide", R.string.tool_fieldguide, R.string.tool_fieldguide_sub, Icons.Default.Eco, Color(0xFF8BC34A)))
    add(ToolTile("tool/checkin", R.string.tool_checkin, R.string.tool_checkin_sub, Icons.Default.Alarm, Color(0xFFFF7043)))
    add(ToolTile("tool/readiness", R.string.tool_readiness, R.string.tool_readiness_sub, Icons.Default.FactCheck, Color(0xFF26C6DA)))
    add(ToolTile("tool/family", R.string.tool_family, R.string.tool_family_sub, Icons.Default.Group, Color(0xFF66BB6A)))
    add(ToolTile("tool/drill", R.string.tool_drill, R.string.tool_drill_sub, Icons.Default.School, Color(0xFFBA68C8)))
    add(ToolTile("tool/diary", R.string.tool_diary, R.string.tool_diary_sub, Icons.Default.EditNote, Color(0xFFFF8A65)))
    add(ToolTile("tool/games", R.string.tool_games, R.string.tool_games_sub, Icons.Default.SportsEsports, Color(0xFF9CCC65)))
    add(ToolTile("tool/optimize", R.string.tool_optimize, R.string.tool_optimize_sub, Icons.Default.BatteryChargingFull, Color(0xFF7BC47F)))
    add(ToolTile("tool/sky", R.string.tool_sky, R.string.tool_sky_sub, Icons.Default.NightsStay, Color(0xFF7986CB)))
    add(ToolTile("tool/calc", R.string.tool_calc, R.string.tool_calc_sub, Icons.Default.Calculate, Color(0xFF4DB6AC)))
    add(ToolTile("tool/phrases", R.string.tool_phrases, R.string.tool_phrases_sub, Icons.Default.Translate, Color(0xFFFFB74D)))
    add(ToolTile("tool/team", R.string.team_title, R.string.team_sub, Icons.Default.Groups, Color(0xFF26A69A)))
    add(ToolTile("tool/network", R.string.network_title, R.string.network_sub, Icons.Default.DeviceHub, Color(0xFF42A5F5)))
    add(ToolTile("tool/diagnostics", R.string.diag_title, R.string.diag_sub, Icons.Default.HealthAndSafety, Color(0xFF66BB6A)))
    add(ToolTile("tool/board", R.string.sit_title, R.string.ft_board_sub, Icons.Default.Forum, Color(0xFF5C6BC0)))
    add(ToolTile("tool/ranging", R.string.acdist_title, R.string.ft_ranging_sub, Icons.Default.Radar, Color(0xFF00ACC1)))
    add(ToolTile("tool/acoustic", R.string.acoustic_title, R.string.ft_acoustic_sub, Icons.Default.Radio, Color(0xFF26A69A)))
    add(ToolTile("tool/terrain", R.string.terrain_title, R.string.ft_terrain_sub, Icons.Default.Terrain, Color(0xFF8D6E63)))
    add(ToolTile("tool/gnss", R.string.ft_gnss, R.string.ft_gnss_sub, Icons.Default.Explore, Color(0xFF42A5F5)))
    add(ToolTile("tool/training", R.string.tool_training, R.string.tool_training_sub, Icons.Default.School, Color(0xFFBA68C8)))
}

/** 도구 탭에서 도구를 묶는 종류. 순서대로 보인다. */
enum class ToolGroup(@StringRes val title: Int, val routes: Set<String>) {
    SIGNAL(R.string.tg_signal, setOf("tool/sos", "tool/morse", "tool/beacon", "tool/radar", "tool/checkin")),
    COMMS(R.string.tg_comms, setOf("tool/radio", "tool/mesh", "tool/satellite", "tool/walkie", "tool/phrases", "tool/board", "tool/team", "tool/network", "tool/acoustic")),
    NAV(R.string.tg_nav, setOf("tool/compass", "tool/journey", "tool/landnav", "tool/altimeter", "tool/sky", "tool/gnss", "tool/terrain", "tool/ranging")),
    AID(R.string.tg_aid, setOf("tool/cpr", "tool/pulse", "tool/drugs", "tool/medical", "tool/fieldguide")),
    PREP(R.string.tg_prep, setOf("tool/supplies", "tool/checklist", "tool/readiness", "tool/diagnostics", "tool/family", "tool/drill", "tool/timer", "tool/optimize", "tool/calc", "tool/training")),
    MORE(R.string.tg_more, emptySet());

    companion object {
        /** 어느 종류에도 없는 도구(새로 생긴 것 포함)는 마지막 종류에 둔다. */
        fun of(route: String): ToolGroup = entries.firstOrNull { route in it.routes } ?: MORE

        /** 설정에서 정한 종류 순서. 저장 순서에 없는 종류는 기본 순서대로 뒤에 붙인다. */
        fun ordered(saved: List<String>): List<ToolGroup> =
            ToolMenu.ordered(saved, entries.map { it.name }).map { valueOf(it) }

        /** 종류 순서대로 묶은 도구 순서. */
        fun arrange(order: List<String>, groups: List<ToolGroup>): List<String> = ToolMenu.grouped(order, groups, ::of)
    }
}

@Composable
fun ToolsHub(onNav: (String) -> Unit) {
    val ctx = LocalContext.current
    val prefs = LocalApp.current.prefs
    val tiles = remember {
        val all = toolTiles(ctx).associateBy { it.route }
        ToolMenu.ordered(prefs.toolOrder, all.keys.toList()).filter { it !in prefs.toolHidden }.map { all.getValue(it) }
    }
    // 들어올 때 한 번만 읽는다. 누르는 순간 줄이 바뀌어 다른 버튼이 손가락 밑으로 오는 일이 없게 한다.
    // 설정에서 최근 사용 줄을 꺼 두면 아예 비워 둔다.
    val recent = remember { if (!prefs.toolRecentShown) emptyList() else prefs.toolRecent.mapNotNull { r -> tiles.firstOrNull { it.route == r } }.take(TOOL_RECENT_MAX) }
    fun open(route: String) {
        prefs.toolRecent = (listOf(route) + prefs.toolRecent.filter { it != route }).take(TOOL_RECENT_MAX)
        onNav(route)
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        Text(stringResource(R.string.tools_title), fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 14.dp))
        if (tiles.isEmpty()) {
            Text(stringResource(R.string.tools_all_hidden), fontSize = 15.sp)
            TextButton(onClick = { onNav("settings") }) { Text(stringResource(R.string.ui_settings)) }
        }
        // 세 칸으로 두어 도구 대부분이 스크롤 없이 한 화면에 들어오게 한다. 버튼 하나는 여전히 엄지보다 넓다.
        LazyVerticalGrid(
            // 태블릿에서는 칸을 키우지 않고 칸 수를 늘려 더 많은 도구가 한 화면에 들어오게 한다.
            columns = if (com.magicconch.survival.ui.isWideScreen()) GridCells.Adaptive(132.dp) else GridCells.Fixed(3),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 16.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (recent.isNotEmpty()) {
                item(key = "h:recent", span = { GridItemSpan(maxLineSpan) }) { SectionTitle(stringResource(R.string.ux_tools_recent)) }
                items(recent, key = { "r:" + it.route }) { t -> ToolTileCell(t) { open(t.route) } }
            }
            // 종류별로 묶어 보이고, 종류의 순서와 종류 안의 순서는 설정에서 정한 대로 따른다.
            ToolGroup.ordered(prefs.toolGroupOrder).forEach { g ->
                val inGroup = tiles.filter { ToolGroup.of(it.route) == g }
                if (inGroup.isEmpty()) return@forEach
                item(key = "g:" + g.name, span = { GridItemSpan(maxLineSpan) }) { SectionTitle(stringResource(g.title)) }
                items(inGroup, key = { it.route }) { t -> ToolTileCell(t) { open(t.route) } }
            }
        }
    }
}

private const val TOOL_RECENT_MAX = 3

@Composable
private fun ToolTileCell(t: ToolTile, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().aspectRatio(1f)
            .tile(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick).padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(52.dp).background(t.tint.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(t.icon, contentDescription = null, tint = t.tint, modifier = Modifier.size(32.dp))
        }
        Text(
            stringResource(t.title), fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
            lineHeight = 17.sp, maxLines = 2, modifier = Modifier.padding(top = 6.dp),
        )
    }
}

// ---------- 체크리스트 ----------

// CheckItem·CheckList 와 추가 목록은 ChecklistsMore.kt 에 있다.
private val LISTS: List<CheckList> by lazy { BASE_LISTS + MORE_CHECKLISTS }

private val BASE_LISTS: List<CheckList> = listOf(
    CheckList("72시간 비상 배낭", R.string.tl_chk_list_bag, listOf(
        CheckItem("식수 (1인 하루 3L 기준, 최소 1L 이상 휴대)", R.string.tl_chk_bag_1, R.string.tl_sup_p_water),
        CheckItem("비상식량 (에너지바·통조림·즉석밥 등)", R.string.tl_chk_bag_2),
        CheckItem("휴대용 정수기/정수 알약", R.string.tl_chk_bag_3),
        CheckItem("구급상자 (소독약·거즈·붕대·밴드·압박붕대·삼각건)", R.string.tl_chk_bag_4, R.string.tl_sup_p_firstaid),
        CheckItem("상비약·처방약 3일치 이상", R.string.tl_chk_bag_5, R.string.tl_sup_p_meds),
        CheckItem("손전등 + 여분 건전지", R.string.tl_chk_bag_6, R.string.tl_sup_p_flashlight),
        CheckItem("보조배터리 + 케이블", R.string.tl_chk_bag_7, R.string.tl_sup_p_powerbank),
        CheckItem("휴대용 라디오 (수동/건전지)", R.string.tl_chk_bag_8, R.string.tl_sup_p_radio),
        CheckItem("호루라기", R.string.tl_chk_bag_9, R.string.tl_sup_p_whistle),
        CheckItem("라이터·방수 성냥", R.string.tl_chk_bag_10, R.string.tl_sup_p_lighter),
        CheckItem("칼/멀티툴", R.string.tl_chk_bag_11),
        CheckItem("우의·비닐 판초, 은박 보온담요", R.string.tl_chk_bag_12),
        CheckItem("여벌 양말·속옷·방한 장갑", R.string.tl_chk_bag_13),
        CheckItem("마스크·물티슈·개인위생용품", R.string.tl_chk_bag_14, R.string.tl_sup_p_mask),
        CheckItem("현금(소액권)·신분증 사본·가족 연락처 종이", R.string.tl_chk_bag_15),
        CheckItem("지도(종이)와 나침반", R.string.tl_chk_bag_16),
        CheckItem("충전 완료 + 오프라인 지도·AI 모델 설치 확인", R.string.tl_chk_bag_17),
        CheckItem("반려동물·영유아·노약자용 물품", R.string.tl_chk_bag_18),
    )),
    CheckList("당일 산행 필수", R.string.tl_chk_list_hike, listOf(
        CheckItem("등산 계획을 가족·지인에게 알림 (경로·귀가 예정 시각)", R.string.tl_chk_hike_1),
        CheckItem("일몰 시각 확인 + 하산 완료 시각 정하기", R.string.tl_chk_hike_2),
        CheckItem("헤드랜턴 + 여분 건전지", R.string.tl_chk_hike_3, R.string.tl_sup_p_flashlight),
        CheckItem("방풍·방수 겉옷, 보온 중간층", R.string.tl_chk_hike_4),
        CheckItem("물 1L 이상 + 행동식", R.string.tl_chk_hike_5),
        CheckItem("구급약·소독·테이프·지혈 거즈", R.string.tl_chk_hike_6),
        CheckItem("보조배터리 + 오프라인 지도 다운로드", R.string.tl_chk_hike_7, R.string.tl_sup_p_powerbank),
        CheckItem("호루라기·구조용 은박 담요", R.string.tl_chk_hike_8, R.string.tl_sup_p_whistle),
        CheckItem("등산용 장갑·모자", R.string.tl_chk_hike_9),
        CheckItem("충분히 충전된 휴대폰 (비행기 모드로 배터리 절약)", R.string.tl_chk_hike_10),
    )),
)

@Composable
fun ChecklistScreen(onOpenFamily: (() -> Unit)? = null) {
    val app = LocalApp.current
    var custom by remember { mutableStateOf(CustomChecklists.decode(app.prefs.getString(CustomChecklists.PREF))) }
    fun saveCustom(next: List<UserCheckList>) {
        custom = next
        app.prefs.putString(CustomChecklists.PREF, CustomChecklists.encode(next))
    }
    // 기본 목록은 그 키, 사용자 목록은 "u:<id>".
    var currentKey by remember { mutableStateOf(LISTS.first().key) }
    var creating by remember { mutableStateOf(false) }
    val userList = custom.firstOrNull { "u:${it.id}" == currentKey }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        com.magicconch.survival.ui.ToolTitle(stringResource(R.string.tool_checklist))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            LISTS.forEach { l -> FilterChip(selected = currentKey == l.key, onClick = { currentKey = l.key }, label = { Text(stringResource(l.titleRes)) }) }
            custom.forEach { l -> FilterChip(selected = userList?.id == l.id, onClick = { currentKey = "u:${l.id}" }, label = { Text(l.title) }) }
            if (custom.size < CustomChecklists.MAX_LISTS) AssistChip(onClick = { creating = true }, label = { Text(stringResource(R.string.ck_custom_new)) },
                leadingIcon = { Icon(Icons.Default.Add, null, Modifier.size(18.dp)) })
        }
        if (userList != null) {
            CustomChecklistBody(userList, custom, ::saveCustom, onDeleted = { currentKey = LISTS.first().key })
        } else {
            val list = LISTS.firstOrNull { it.key == currentKey } ?: LISTS.first()
            if (list.titleRes == R.string.ck_list_family && onOpenFamily != null) {
                OutlinedButton(onClick = onOpenFamily) { Text(stringResource(R.string.tool_family)) }
            }
            BuiltInChecklist(list)
        }
    }
    if (creating) ChecklistTextDialog(R.string.ck_custom_new, R.string.ck_custom_title, "", CustomChecklists.MAX_TITLE, onDismiss = { creating = false }) { title ->
        val id = CustomChecklists.newId()
        saveCustom(CustomChecklists.addList(custom, title, id))
        currentKey = "u:$id"
        creating = false
    }
}

@Composable
private fun BuiltInChecklist(list: CheckList) {
    val app = LocalApp.current
    val checked = remember(list.key) { mutableStateListOf<String>().also { it.addAll(app.prefs.getSet("chk_${list.key}")) } }
    val items = list.items
    val ctx = LocalContext.current
    val supplies by app.supplies.items.collectAsStateWithLifecycle()
    // 물품 프리셋 이름은 화면 언어로 저장되므로 지금 언어의 이름으로 찾는다.
    val presetNames = items.associate { it.key to it.supply?.let { r -> stringResource(r) } }
    val stockedMsg = stringResource(R.string.ck_checked_n)

    Text(stringResource(R.string.tl_chk_progress, checked.size, items.size), color = if (checked.size == items.size) Moss else Amber, fontWeight = FontWeight.SemiBold)
    items.forEach { item ->
        val on = item.key in checked
        Row(Modifier.fillMaxWidth().clickable {
            if (on) checked.remove(item.key) else checked.add(item.key)
            app.prefs.putSet("chk_${list.key}", checked.toSet())
        }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = on, onCheckedChange = null)
            Column(Modifier.padding(start = 10.dp, top = 8.dp, bottom = 8.dp)) {
                Text(stringResource(item.res), fontSize = 15.sp)
                presetNames[item.key]?.let { name ->
                    val s = ChecklistLogic.stock(supplies, name)
                    when (ChecklistLogic.state(s, days = app.prefs.supplyExpiryDays.toLong())) {
                        StockState.IN_STOCK -> Text(stringResource(R.string.ck_stock, fmtQty(s!!.qty), s.unit), fontSize = 12.sp, color = Moss)
                        StockState.LOW -> Text(stringResource(R.string.ck_stock_low, fmtQty(s!!.qty), s.unit), fontSize = 12.sp, color = Amber)
                        StockState.NONE -> Text(stringResource(R.string.ck_stock_none), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    if (presetNames.values.any { it != null }) {
        TextButton(onClick = {
            val add = ChecklistLogic.stockedKeys(items.map { it.key to presetNames[it.key] }, supplies) - checked.toSet()
            checked.addAll(add)
            app.prefs.putSet("chk_${list.key}", checked.toSet())
            ctx.toast(stockedMsg.format(add.size))
        }) { Text(stringResource(R.string.ck_check_stock)) }
    }
    TextButton(onClick = { checked.clear(); app.prefs.putSet("chk_${list.key}", emptySet()) }) { Text(stringResource(R.string.tl_chk_clear)) }
}

// ---------- 타이머 ----------

class TimerItem(val label: String, val endAt: Long, val countUp: Boolean = false, val startAt: Long = 0L) {
    /** 시스템 알람과 알림을 이 타이머와 잇는 번호. */
    val id: Int = Timers.nextId()
    var done by mutableStateOf(false)
}

/** 화면을 벗어나도 유지되도록 앱 수명 동안 보관. */
object Timers {
    val list = mutableStateListOf<TimerItem>()
    // 프로세스가 다시 시작돼도 번호가 1부터 다시 나오지 않게 부팅 후 경과 시간(0.1초)에서 시작한다.
    // 같은 번호를 쓰면 PendingIntent 가 같아져, 앱이 죽기 전에 걸어 둔 알람이 새 타이머에 덮여 울리지 않는다.
    // 10,000 을 더해 알림 번호(4000 + id)가 다른 알림 번호와 겹치지 않게 한다.
    private var seq = (android.os.SystemClock.elapsedRealtime() / 100).toInt().coerceAtLeast(0) + 10_000
    internal fun nextId(): Int = ++seq

    /** 목록에 넣고, 끝나는 시각이 있으면 타이머 화면 밖에서도 울리도록 시스템 알람을 건다. */
    fun add(ctx: Context, item: TimerItem) {
        list.add(item)
        if (!item.countUp) TimerAlarm.schedule(ctx, item)
    }

    fun remove(ctx: Context, item: TimerItem) {
        list.remove(item)
        if (!item.countUp) TimerAlarm.cancel(ctx, item)
    }
}

private data class Preset(@StringRes val label: Int, val minutes: Double)

private val PRESETS = listOf(
    Preset(R.string.tl_timer_p1, 1.0),
    Preset(R.string.tl_timer_p2, 3.0),
    Preset(R.string.tl_timer_p3, 30.0),
    Preset(R.string.tl_timer_p4, 2.0),
    Preset(R.string.tl_timer_p5, 10.0),
    Preset(R.string.tl_timer_p6, 15.0),
)

@Composable
fun TimerScreen() {
    val ctx = LocalContext.current
    val res = LocalResources.current
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var customMin by remember { mutableStateOf("") }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var exact by remember { mutableStateOf(TimerAlarm.exactAllowed(ctx)) }
    LifecycleResumeEffect(Unit) {
        exact = TimerAlarm.exactAllowed(ctx)
        onPauseOrDispose { }
    }
    // 다른 화면이나 잠금 화면에서 무엇이 끝났는지 보이려면 알림 권한이 필요하다. 없어도 소리와 진동은 난다.
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun start(item: TimerItem) {
        Timers.add(ctx, item)
        if (!item.countUp && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    // 정확한 알람을 쓸 수 있으면 화면이 안 보이는 동안은 시스템 알람에 맡기고 쉰다. 정확한 알람이 막혀 있으면 늦게 울릴 수 있어 계속 지켜본다.
    LaunchedEffect(exact) {
        suspend fun watch() {
            while (true) {
                now = SystemClock.elapsedRealtime()
                Timers.list.forEach { t ->
                    if (!t.countUp && !t.done && now >= t.endAt) {
                        // 시스템 알람보다 먼저 알아챘다. 표시해 두어 알람이 다시 울리지 않게 한다. 화면을 보고 있지 않으면 알림도 띄운다.
                        t.done = true
                        TimerAlarm.ring(ctx, t.id, t.label, notify = !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
                    }
                }
                delay(500)
            }
        }
        if (exact) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { watch() } else watch()
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        com.magicconch.survival.ui.ToolTitle(stringResource(R.string.tool_timer))

        if (!exact) {
            InfoCard {
                Text(stringResource(R.string.ux_timer_exact_hint), fontSize = 13.sp)
                TextButton(onClick = {
                    runCatching {
                        ctx.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }) { Text(stringResource(R.string.ux_timer_exact_allow)) }
            }
        }

        if (Timers.list.isNotEmpty()) SectionTitle(stringResource(R.string.tl_timer_active))
        Timers.list.toList().forEach { t ->
            InfoCard(container = if (t.done) Sos.copy(alpha = 0.3f) else MaterialTheme.colorScheme.surfaceVariant) {
                Text(t.label, fontWeight = FontWeight.Bold)
                val sec = if (t.countUp) (now - t.startAt) / 1000 else ((t.endAt - now) / 1000).coerceAtLeast(0)
                Text(
                    if (t.done) stringResource(R.string.tl_timer_done) else "%02d:%02d:%02d".format(sec / 3600, sec / 60 % 60, sec % 60),
                    fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, color = if (t.done) Sos else MaterialTheme.colorScheme.onSurface,
                )
                OutlinedButton(onClick = { Timers.remove(ctx, t) }) { Text(stringResource(if (t.done) R.string.common_ok else R.string.common_delete)) }
            }
        }

        SectionTitle(stringResource(R.string.tl_timer_quick))
        PRESETS.forEach { p ->
            OutlinedButton(onClick = { start(TimerItem(res.getString(p.label), SystemClock.elapsedRealtime() + (p.minutes * 60_000).toLong())) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(p.label))
            }
        }
        Button(onClick = { start(TimerItem(res.getString(R.string.tl_timer_tq_label), 0L, countUp = true, startAt = SystemClock.elapsedRealtime())) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.tl_timer_tq_start))
        }
        Text(stringResource(R.string.tl_timer_tq_note), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

        SectionTitle(stringResource(R.string.tl_timer_custom_section))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = customMin, onValueChange = { customMin = it.filter { c -> c.isDigit() || c == '.' }.take(6) }, singleLine = true,
                modifier = Modifier.weight(1f), placeholder = { Text(stringResource(R.string.tl_timer_custom_hint)) })
            Button(onClick = {
                val m = customMin.toDoubleOrNull()
                if (m != null && m > 0) { start(TimerItem(res.getString(R.string.tl_timer_custom_label, customMin), SystemClock.elapsedRealtime() + (m * 60_000).toLong())); customMin = "" }
            }) { Text(stringResource(R.string.tl_timer_start)) }
        }
        Box(Modifier.padding(bottom = 24.dp))
    }
}
