package com.magicconch.survival.ui

import android.content.res.Resources
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.i18n.AppLocale
import com.magicconch.survival.kb.Article
import com.magicconch.survival.kb.drug.DrugFilter
import com.magicconch.survival.kb.drug.DrugMatch
import com.magicconch.survival.kb.pack.PackFormat
import com.magicconch.survival.kb.pack.PackInfo
import com.magicconch.survival.kb.pack.PackSummary
import com.magicconch.survival.tools.localizeKnot
import com.magicconch.survival.tools.qtyText
import com.magicconch.survival.tools.toolTiles

private const val RESULT_LIMIT = 40
private const val SOURCE_LIMIT = 12

internal sealed interface GuideSearchAction {
    data class Article(val target: GuideTarget) : GuideSearchAction
    data class Pack(val id: String) : GuideSearchAction
    data class Navigate(val route: String) : GuideSearchAction
    data class Place(val id: String) : GuideSearchAction
    data class Track(val fileName: String) : GuideSearchAction
}

internal data class GuideSearchMatch(
    val key: String,
    val title: String,
    val subtitle: String,
    val action: GuideSearchAction,
    val priority: Int,
    val preview: String = "",
)

/** 정확한 이름과 제목을 본문 일치보다 위에 둔다. 같은 등급에서는 원래 색인 순서를 보존한다. */
internal fun guideNamePriority(query: String, vararg names: String): Int? {
    if (query.isBlank()) return null
    if (names.any { it.equals(query, ignoreCase = true) }) return 0
    if (names.any { it.startsWith(query, ignoreCase = true) }) return 1
    if (names.any { it.contains(query, ignoreCase = true) }) return 2
    return null
}

internal fun rankGuideMatches(matches: List<GuideSearchMatch>): List<GuideSearchMatch> =
    matches.sortedBy { it.priority }.distinctBy { it.key }

/** 약 이름의 중간에서 우연히 붙은 음절을 찾지 않는다(예: 지진과 집먼지진드기). */
internal fun guideDrugPriority(query: String, vararg names: String): Int? {
    val priority = guideNamePriority(query, *names) ?: return null
    if (priority < 2) return priority
    val startsWord = names.any { name ->
        name.indices.any { i ->
            i > 0 && !name[i - 1].isLetterOrDigit() && name.regionMatches(i, query, 0, query.length, ignoreCase = true)
        }
    }
    return priority.takeIf { startsWord }
}

internal enum class SearchScenario(val tools: Set<String>, val stockNames: List<Int>) {
    OUTAGE(setOf("tool/optimize", "tool/radio"), listOf(R.string.tl_sup_p_powerbank, R.string.tl_sup_p_batteries, R.string.tl_sup_p_flashlight)),
    WATER(setOf("tool/supplies", "tool/calc"), listOf(R.string.tl_sup_p_water, R.string.tl_sup_p_wipes)),
    QUAKE(setOf("tool/family", "tool/board", "tool/readiness"), listOf(R.string.tl_sup_p_whistle, R.string.tl_sup_p_firstaid)),
    FLOOD(setOf("tool/family", "tool/board", "tool/readiness"), listOf(R.string.tl_sup_p_water, R.string.tl_sup_p_blanket)),
    HIKE(setOf("tool/checkin", "tool/compass", "tool/readiness"), listOf(R.string.tl_sup_p_water, R.string.tl_sup_p_bar, R.string.tl_sup_p_whistle));

    fun relatedItem(name: String, translated: List<String>): Boolean {
        val normalized = name.replace(" ", "")
        return translated.any { it.isNotBlank() && normalized.contains(it.replace(" ", ""), ignoreCase = true) } ||
            (this == OUTAGE && lightItems.containsMatchIn(normalized))
    }

    companion object {
        private val lightItems = Regex("조명|랜턴|렌턴|헤드램프|전등|건전지|배터리팩|flashlight|torch|lantern|powerbank|headlamp", RegexOption.IGNORE_CASE)

        fun match(term: String, translated: List<String>): SearchScenario? {
            val q = term.trim().lowercase()
            return when (q) {
                "정전", "정전 대비", "전기가 나갔어", "blackout", "power outage" -> OUTAGE
                "단수", "물 부족", "water outage" -> WATER
                "지진", "earthquake" -> QUAKE
                "홍수", "침수", "flood" -> FLOOD
                "산행", "등산", "hiking" -> HIKE
                else -> entries.firstOrNull { translated.getOrNull(it.ordinal)?.equals(q, ignoreCase = true) == true }
            }
        }
    }
}

@Composable
internal fun UnifiedGuideSearch(
    term: String,
    packs: List<PackSummary>,
    installed: List<PackInfo>,
    choosePack: (String) -> Unit,
    openGuide: (GuideTarget) -> Unit,
    navigate: (String) -> Unit,
) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val res = LocalResources.current
    val lang = AppLocale.effectiveCode(app.prefs.language)
    val supplies by app.supplies.items.collectAsStateWithLifecycle()
    val places by app.waypoints.items.collectAsStateWithLifecycle()
    val recording by app.tracks.recording.collectAsStateWithLifecycle()
    val guidePack by app.fieldGuide.info.collectAsStateWithLifecycle()
    val drugPack by app.drugs.info.collectAsStateWithLifecycle()
    val battery by app.battery.state.collectAsStateWithLifecycle()
    val scenario = SearchScenario.match(term, listOf(
        stringResource(R.string.fs_outage), stringResource(R.string.fs_water), stringResource(R.string.ch_guide_earthquake),
        stringResource(R.string.fs_flood), stringResource(R.string.fs_hike),
    ))
    val hidden = app.prefs.toolHidden
    val tools = remember(ctx, hidden) { toolTiles(ctx).filterNot { it.route in hidden } }
    val pct = battery.percent.takeIf { scenario == SearchScenario.OUTAGE && it in 0..100 }
    val results = readGuides(term, installed, supplies, places, recording, guidePack, drugPack, tools, lang, pct, debounce = true) {
        val matches = mutableListOf<GuideSearchMatch>()
        fun named(
            key: String,
            title: String,
            source: String,
            action: GuideSearchAction,
            vararg alternates: String,
        ) {
            val priority = guideNamePriority(term, title, *alternates) ?: return
            matches += GuideSearchMatch(key, title, source, action, priority)
        }

        val indexed = app.kb.retrieve(term, k = SOURCE_LIMIT, perArticle = 1).map { it.chunk.article }
        matches += builtInMatches(term, app.kb.articles, indexed, res) {
            app.guideText.localized(it, lang)
        }
        named(BUILT_IN, res.getString(R.string.gl_builtin), "",
            GuideSearchAction.Pack(BUILT_IN))
        val library = app.packs.library
        val packNames = packs.associate { it.id to it.title }
        packs.forEach { pack ->
            named("pack:${pack.id}", pack.title, res.getString(R.string.pk_installed),
                GuideSearchAction.Pack(pack.id), pack.id)
        }
        library.searchDocumentNames(term, SOURCE_LIMIT + 1).forEach { hit ->
            val doc = hit.doc
            val source = PackFormat.parseArticleId(doc.articleId)?.first?.let(packNames::get).orEmpty()
            named("article:${doc.articleId}", doc.title, source,
                GuideSearchAction.Article(GuideTarget(doc.articleId)), doc.key, doc.source)
        }
        library.retrieve(term, k = SOURCE_LIMIT, perDoc = 1).forEach { hit ->
            val article = hit.chunk.article
            val source = PackFormat.parseArticleId(article.id)?.first?.let(packNames::get).orEmpty()
            matches += GuideSearchMatch("article:${article.id}", article.title, source,
                GuideSearchAction.Article(GuideTarget(article.id, chunk = library.locate(hit)?.chunkId)),
                BODY_PRIORITY, preview = hit.chunk.heading)
        }
        if (scenario == SearchScenario.OUTAGE) {
            val charge = pct?.let { res.getString(R.string.wk_sighting_battery, it) } ?: res.getString(R.string.sf_battery_unknown)
            matches += GuideSearchMatch("power", charge, res.getString(R.string.set_sec_saver),
                GuideSearchAction.Navigate("settings/power"), TAG_PRIORITY)
        }
        val related = scenario?.stockNames.orEmpty().map { res.getString(it) }
        tools.forEach { tool ->
            if (scenario != null && tool.route in scenario.tools) {
                matches += GuideSearchMatch("tool:${tool.route}", res.getString(tool.title), res.getString(R.string.tab_tools),
                    GuideSearchAction.Navigate(tool.route), TAG_PRIORITY)
            }
            named("tool:${tool.route}", res.getString(tool.title), res.getString(R.string.tab_tools),
                GuideSearchAction.Navigate(tool.route), res.getString(tool.sub))
        }
        supplies.forEach { item ->
            val detail = listOf(res.getString(R.string.tool_supplies), qtyText(res, item.qty, item.unit), item.location)
                .filter { it.isNotBlank() }.joinToString(" · ")
            val priority = guideNamePriority(term, item.name)
                ?: TAG_PRIORITY.takeIf { item.qty > 0 && scenario?.relatedItem(item.name, related) == true }
                ?: guideNamePriority(term, item.location, item.note)?.let { BODY_PRIORITY }
                ?: return@forEach
            matches += GuideSearchMatch("supply:${item.id}", item.name, detail,
                GuideSearchAction.Navigate("tool/supplies?query=${Uri.encode(item.name)}"), priority)
        }
        places.forEach { place ->
            named("place:${place.id}", place.name, res.getString(R.string.ux3_my_places),
                GuideSearchAction.Place(place.id))
        }
        app.tracks.saved().filterNot { recording && it == app.tracks.activeFile() }.forEach { file ->
            named("track:${file.name}", file.nameWithoutExtension, res.getString(R.string.ux3_route),
                GuideSearchAction.Track(file.name))
        }
        if (guidePack != null) {
            app.fieldGuide.species().asSequence().map { localizeKnot(res, it) }
                .mapNotNull { species ->
                    val priority = guideNamePriority(term, species.ko, species.sci)
                        ?: guideNamePriority(term, species.note, species.group)?.let { BODY_PRIORITY }
                        ?: return@mapNotNull null
                    GuideSearchMatch(
                        "species:${species.key}", species.ko.ifBlank { species.sci },
                        res.getString(R.string.tool_fieldguide),
                        GuideSearchAction.Navigate("tool/fieldguide?id=${Uri.encode(species.key)}"), priority,
                    )
                }.sortedBy { it.priority }.take(SOURCE_LIMIT).forEach(matches::add)
        }
        if (drugPack != null && term.length >= 2) {
            app.drugs.search(term, DrugFilter(), SOURCE_LIMIT).forEach { hit ->
                val drug = hit.drug
                val priority = guideDrugPriority(term, drug.name, drug.engName)
                    ?: guideDrugPriority(term, drug.ingredient)?.let { BODY_PRIORITY }
                    ?: BODY_PRIORITY.takeIf { hit.match == DrugMatch.IMPRINT_EXACT }
                    ?: return@forEach
                matches += GuideSearchMatch(
                    "drug:${drug.itemSeq}", drug.name, res.getString(R.string.tool_drugs),
                    GuideSearchAction.Navigate("tool/drugs?id=${Uri.encode(drug.itemSeq)}"),
                    priority,
                    preview = drug.maker,
                )
            }
        }
        rankGuideMatches(matches).take(RESULT_LIMIT + 1)
    }
    when (results) {
        GuideRead.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
        GuideRead.Failed -> GuideMessage(stringResource(R.string.gl_pack_unavailable))
        is GuideRead.Ready -> key(term) {
            LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (results.data.isEmpty()) item { GuideMessage(stringResource(R.string.hm_lib_empty)) }
                items(results.data.take(RESULT_LIMIT), key = { it.key }) { hit ->
                    GuideRow(hit.title, hit.subtitle, hit.preview) {
                        when (val action = hit.action) {
                            is GuideSearchAction.Article -> openGuide(action.target)
                            is GuideSearchAction.Pack -> choosePack(action.id)
                            is GuideSearchAction.Navigate -> navigate(action.route)
                            is GuideSearchAction.Place -> {
                                MapFocus.pending.value = MapFocus.Place(action.id)
                                navigate("map")
                            }
                            is GuideSearchAction.Track -> {
                                MapFocus.pending.value = MapFocus.Track(action.fileName)
                                navigate("map")
                            }
                        }
                    }
                }
                if (results.data.size > RESULT_LIMIT) {
                    item { GuideMessage(stringResource(R.string.gl_refine_results, RESULT_LIMIT)) }
                }
            }
        }
    }
}

private const val TAG_PRIORITY = 3
private const val BODY_PRIORITY = 4
private const val INDEX_PRIORITY = 5

private fun builtInMatches(
    query: String,
    articles: List<Article>,
    indexed: List<Article>,
    res: Resources,
    localize: (Article) -> Article,
): List<GuideSearchMatch> {
    fun hit(article: Article, title: String, priority: Int): GuideSearchMatch =
        GuideSearchMatch("article:${article.id}", title, res.getString(R.string.gl_builtin),
            GuideSearchAction.Article(GuideTarget(article.id)), priority)

    val literal = articles.mapNotNull { article ->
        val shown = localize(article)
        val priority = guideNamePriority(query, shown.title, article.title)
            ?: TAG_PRIORITY.takeIf { article.tags.any { it.equals(query, ignoreCase = true) } }
            ?: BODY_PRIORITY.takeIf {
                query.length >= 2 && (shown.body.contains(query, ignoreCase = true) || article.body.contains(query, ignoreCase = true))
            }
            ?: return@mapNotNull null
        hit(article, shown.title, priority)
    }
    return literal + indexed.map { article -> hit(article, localize(article).title, INDEX_PRIORITY) }
}
