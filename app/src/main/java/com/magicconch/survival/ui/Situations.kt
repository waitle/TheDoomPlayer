package com.magicconch.survival.ui

import com.magicconch.survival.tools.localize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.magicconch.survival.ui.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.annotation.StringRes
import androidx.compose.ui.res.stringResource
import com.magicconch.survival.R
import com.magicconch.survival.kb.DisasterGuides

data class SituationEntry(@StringRes val labelRes: Int, val route: String, val urgent: Boolean = false, val emoji: String? = null)
data class SituationSection(@StringRes val titleRes: Int, val entries: List<SituationEntry>)
data class Situation(val id: String, @StringRes val titleRes: Int, val sections: List<SituationSection>)

private fun article(@StringRes label: Int, id: String, urgent: Boolean = false) = SituationEntry(label, "article/$id", urgent)
private fun tool(@StringRes label: Int, route: String, urgent: Boolean = false) = SituationEntry(label, route, urgent)

/** 홈의 상황 버튼 4개가 여는 목록. 증상과 상황을 사용자의 말로 적어 기존 가이드와 도구로 잇는다. */
object Situations {
    val all: List<Situation> = listOf(
        Situation(
            "injury", R.string.hm_sit_injury_title,
            listOf(
                SituationSection(R.string.hm_sit_sec_first, listOf(article(R.string.hm_sit_e_scene, "first-aid-scene"))),
                SituationSection(
                    R.string.hm_sit_sec_breath,
                    listOf(
                        article(R.string.hm_sit_e_cpr, "cpr", urgent = true),
                        tool(R.string.hm_sit_e_cpr_tool, "tool/cpr", urgent = true),
                        article(R.string.hm_sit_e_recovery, "recovery-position", urgent = true),
                        article(R.string.hm_sit_e_choking, "choking", urgent = true),
                        article(R.string.hm_sit_e_anaphylaxis, "anaphylaxis", urgent = true),
                        article(R.string.hm_sit_e_seizure, "seizure", urgent = true),
                        article(R.string.hm_sit_e_drowning, "drowning", urgent = true),
                    ),
                ),
                SituationSection(
                    R.string.hm_sit_sec_bleed,
                    listOf(
                        article(R.string.hm_sit_e_bleeding, "bleeding", urgent = true),
                        tool(R.string.hm_sit_e_tourniquet_timer, "tool/timer"),
                        article(R.string.hm_sit_e_shock, "shock"),
                        article(R.string.hm_sit_e_head_spine, "head-spine"),
                        article(R.string.hm_sit_e_fracture, "fracture"),
                        article(R.string.hm_sit_e_burns, "burns"),
                        article(R.string.hm_sit_e_electric, "electric"),
                    ),
                ),
                SituationSection(
                    R.string.hm_sit_sec_sudden,
                    listOf(
                        article(R.string.hm_sit_e_stroke_heart, "stroke-heart", urgent = true),
                        article(R.string.hm_sit_e_hypoglycemia, "hypoglycemia"),
                        article(R.string.hm_sit_e_co_smoke, "co-smoke"),
                        article(R.string.hm_sit_e_poison, "poison"),
                    ),
                ),
                SituationSection(
                    R.string.hm_sit_sec_env,
                    listOf(
                        article(R.string.hm_sit_e_hypothermia, "hypothermia"),
                        article(R.string.hm_sit_e_frostbite, "frostbite"),
                        article(R.string.hm_sit_e_heat_illness, "heat-illness"),
                        article(R.string.hm_sit_e_snakebite, "snakebite"),
                        article(R.string.hm_sit_e_bee_sting, "bee-sting"),
                    ),
                ),
            ),
        ),
        Situation(
            "disaster", R.string.hm_sit_disaster_title,
            listOf(
                SituationSection(
                    R.string.hm_sit_sec_which,
                    DisasterGuides.all.map { SituationEntry(it.titleRes, "guide/${it.id}", emoji = it.emoji) },
                ),
                SituationSection(
                    R.string.hm_sit_sec_evac,
                    listOf(
                        tool(R.string.hm_sit_e_mesh_contact, "tool/mesh"),
                        tool(R.string.hm_sit_e_radio_listen, "tool/radio"),
                        tool(R.string.hm_sit_e_map, "map"),
                        tool(R.string.sx_medical, "tool/medical"),
                        tool(R.string.hm_sit_e_supplies, "tool/supplies"),
                    ),
                ),
                SituationSection(
                    R.string.sx_sec_long,
                    listOf(
                        article(R.string.sx_outage, "outage-sanitation"),
                        article(R.string.sx_vulnerable, "vulnerable-people"),
                        article(R.string.sx_psych, "psych-first-aid"),
                    ),
                ),
            ),
        ),
        Situation(
            "lost", R.string.hm_sit_lost_title,
            listOf(
                SituationSection(
                    R.string.hm_sit_sec_now,
                    listOf(
                        article(R.string.hm_sit_e_lost_hiker, "lost-hiker", urgent = true),
                        tool(R.string.hm_sit_e_map_position, "map"),
                        tool(R.string.hm_sit_e_compass, "tool/compass"),
                    ),
                ),
                SituationSection(
                    R.string.hm_sit_sec_direction,
                    listOf(
                        article(R.string.hm_sit_e_compass_sun, "compass-sun"),
                        article(R.string.hm_sit_e_map_reading, "map-reading"),
                        article(R.string.hm_sit_e_night_travel, "night-travel"),
                    ),
                ),
                SituationSection(
                    R.string.hm_sit_sec_help,
                    listOf(
                        article(R.string.hm_sit_e_contact_119, "contact-119"),
                        article(R.string.hm_sit_e_signals, "signals"),
                    ),
                ),
            ),
        ),
        Situation(
            "isolated", R.string.hm_sit_isolated_title,
            listOf(
                SituationSection(
                    R.string.hm_sit_sec_request,
                    listOf(
                        article(R.string.hm_sit_e_contact_119, "contact-119", urgent = true),
                        article(R.string.hm_sit_e_signals, "signals"),
                        tool(R.string.sx_medical, "tool/medical"),
                    ),
                ),
                SituationSection(
                    R.string.sx_sec_where,
                    listOf(
                        article(R.string.sx_car_winter, "car-stranded-winter"),
                        article(R.string.sx_sea, "sea-coast"),
                        article(R.string.sx_avalanche, "avalanche"),
                    ),
                ),
                SituationSection(
                    R.string.hm_sit_sec_contact,
                    listOf(
                        tool(R.string.hm_sit_e_messenger, "tool/mesh"),
                        tool(R.string.hm_sit_e_walkie, "tool/walkie"),
                        tool(R.string.hm_sit_e_radio, "tool/radio"),
                    ),
                ),
                SituationSection(
                    R.string.hm_sit_sec_endure,
                    listOf(
                        article(R.string.hm_sit_e_priorities, "survival-priorities"),
                        article(R.string.hm_sit_e_battery, "battery"),
                        article(R.string.hm_sit_e_water_sources, "water-sources"),
                        article(R.string.hm_sit_e_water_purify, "water-purify"),
                        article(R.string.hm_sit_e_fire, "fire"),
                        article(R.string.hm_sit_e_shelter_site, "shelter-site"),
                        article(R.string.hm_sit_e_shelter_build, "shelter-build"),
                        article(R.string.hm_sit_e_food, "food"),
                        article(R.string.sx_psych, "psych-first-aid"),
                        tool(R.string.hm_sit_e_supplies, "tool/supplies"),
                    ),
                ),
            ),
        ),
    )

    fun byId(id: String): Situation? = all.firstOrNull { it.id == id }
}

@Composable
fun SituationScreen(id: String, onNav: (String) -> Unit, onBack: () -> Unit) {
    val s = Situations.byId(id)
    Column(Modifier.fillMaxSize()) {
        BackHeader(stringResource(s?.titleRes ?: R.string.hm_sit_not_found), onBack)
        if (s == null) return@Column
        // 급한 항목은 구역 순서와 상관없이 맨 위에 큰 버튼으로 모은다. 떨리는 손으로 목록을 내려 찾지 않게 한다.
        val urgent = remember(s) { s.sections.flatMap { it.entries }.filter { it.urgent }.distinctBy { it.route } }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (urgent.isNotEmpty()) {
                SectionTitle(stringResource(R.string.ux_sit_urgent))
                urgent.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { e -> UrgentTile(e, Modifier.weight(1f)) { onNav(e.route) } }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
            s.sections.forEach { section ->
                val rest = section.entries.filterNot { it.urgent }
                if (rest.isEmpty()) return@forEach
                SectionTitle(stringResource(section.titleRes))
                rest.forEach { e -> EntryRow(e) { onNav(e.route) } }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** 급한 항목의 큰 버튼. 색을 구별하기 어려운 사람이나 적색 야간 화면에서도 보이도록 테두리와 경고 아이콘을 함께 쓴다. */
@Composable
private fun UrgentTile(e: SituationEntry, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val em = com.magicconch.survival.tools.rememberEmergency()
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = UrgentContainer,
        border = UrgentBorder,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.heightIn(min = 88.dp),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Default.Warning, null, tint = Sos, modifier = Modifier.size(22.dp))
            Text(listOfNotNull(e.emoji, em.localize(stringResource(e.labelRes))).joinToString(" "), fontSize = 17.sp, fontWeight = FontWeight.Bold, lineHeight = 21.sp)
        }
    }
}

@Composable
private fun EntryRow(e: SituationEntry, onClick: () -> Unit) {
    val em = com.magicconch.survival.tools.rememberEmergency()
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (e.urgent) UrgentContainer else MaterialTheme.colorScheme.surfaceVariant,
        border = if (e.urgent) UrgentBorder else null,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (e.urgent) Icon(Icons.Default.Warning, null, tint = Sos, modifier = Modifier.padding(end = 8.dp).size(20.dp))
            Text(listOfNotNull(e.emoji, em.localize(stringResource(e.labelRes))).joinToString(" "), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** 재난별 기본 대처 요령. AI 없이 바로 보여 주며 자세한 내용은 가이드 문서로 잇는다. */
@Composable
fun DisasterGuideScreen(id: String, onOpenArticle: (String) -> Unit, onBack: () -> Unit) {
    val g = DisasterGuides.all.firstOrNull { it.id == id }
    Column(Modifier.fillMaxSize()) {
        BackHeader(g?.let { "${it.emoji} ${stringResource(it.titleRes)}" } ?: stringResource(R.string.hm_lib_not_found), onBack)
        if (g == null) return@Column
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val dctx = androidx.compose.ui.platform.LocalContext.current
            MarkdownText(androidx.compose.runtime.remember(g.id) { DisasterGuides.markdown(dctx, g.id) }, baseSize = 16)
            g.articleId?.let { OutlinedButton(onClick = { onOpenArticle(it) }) { Text(stringResource(R.string.hm_dg_more)) } }
            Text(stringResource(R.string.hm_dg_disclaimer), fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            Spacer(Modifier.height(24.dp))
        }
    }
}

/**
 * 홈의 GPS 칸이 여는 "내 위치 알리기" 화면. 구조 요청에 필요한 위치 문장과 전화 연결을 한곳에 모은다.
 */
@Composable
fun LocateScreen(onOpenArticle: (String) -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        BackHeader(stringResource(R.string.hm_locate_action), onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LocateContent(onOpenArticle)
            Spacer(Modifier.height(16.dp))
        }
    }
}
