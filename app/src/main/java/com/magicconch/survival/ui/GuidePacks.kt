package com.magicconch.survival.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.i18n.AppLocale
import com.magicconch.survival.kb.pack.DocSearchResult
import com.magicconch.survival.kb.pack.DocSummary
import com.magicconch.survival.kb.pack.PackFormat
import com.magicconch.survival.kb.pack.PackInfo
import com.magicconch.survival.kb.pack.PackSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val BUILT_IN = ":builtin"
private const val BOOKMARKED = ":bookmarks"
private const val FIELD_GUIDE = ":fieldguide"
private const val PAGE_SIZE = 20
private const val NAME_LIMIT = 30
internal const val GUIDE_SEARCH_LIMIT = 40
internal data class GuideTarget(val id: String, val section: Int? = null, val chunk: Long? = null)

internal sealed interface GuideRead<out T> {
    data object Loading : GuideRead<Nothing>
    data object Failed : GuideRead<Nothing>
    data class Ready<T>(val data: T) : GuideRead<T>
}

/** Replaced packs and previous queries must never contribute an old clickable result. */
@Composable
internal fun <T> readGuides(vararg inputs: Any?, debounce: Boolean = false, read: () -> T): GuideRead<T> =
    key(inputs.asList()) {
        val result by produceState<GuideRead<T>>(GuideRead.Loading) {
            if (debounce) delay(250)
            value = try {
                GuideRead.Ready(withContext(Dispatchers.IO) { read() })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                GuideRead.Failed
            }
        }
        result
    }

@Composable
internal fun GuideBar(title: String, back: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        if (back != null) IconButton(onClick = back) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back))
        }
        Text(title, Modifier.weight(1f).padding(horizontal = if (back == null) 12.dp else 4.dp),
            fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        actions()
    }
}

@Composable
internal fun GuideQuery(query: String, label: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = query, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        trailingIcon = if (query.isEmpty()) null else { {
            IconButton(onClick = { onChange("") }) { Icon(Icons.Default.Close, stringResource(R.string.tl_sup_clear)) }
        } },
    )
}

@Composable
internal fun GuideRow(title: String, subtitle: String = "", preview: String = "", onOpen: () -> Unit) {
    InfoCard(Modifier.clickable(onClick = onOpen)) {
        Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        if (subtitle.isNotBlank()) Text(subtitle, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (preview.isNotBlank()) Text(preview, fontSize = 14.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun GuideMessage(text: String) {
    Text(text, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun DocSummary.fileLabel(): String = source.ifBlank { key }.takeUnless { it == title }.orEmpty()

@Composable
private fun FileMatch(hit: DocSearchResult, packName: String = "", open: (GuideTarget) -> Unit) {
    val description = listOf(packName, hit.doc.fileLabel(), hit.heading.orEmpty())
        .filter { it.isNotBlank() && it != hit.doc.title }.distinct().joinToString(" · ")
    GuideRow(hit.doc.title, description, hit.preview) { open(GuideTarget(hit.doc.articleId, hit.sectionIndex, hit.chunkId)) }
}

@Composable
internal fun LibraryScreen(
    onOpen: (GuideTarget) -> Unit,
    onNav: (String) -> Unit,
    listHandlesBack: Boolean = true,
    onScopeChanged: () -> Unit = {},
    onFieldGuide: (() -> Unit)? = null,
) {
    val app = LocalApp.current
    val installed by app.packs.packs.collectAsStateWithLifecycle()
    val packs = remember(installed) { app.packs.library.packs() }
    val focus = LocalFocusManager.current
    var scope by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    fun changeScope(next: String?) {
        focus.clearFocus()
        // 태블릿에서는 도감을 좁은 목록 칸이 아니라 화면 전체에 연다(도감 안에 목록·상세가 따로 있다).
        if (next == FIELD_GUIDE && onFieldGuide != null) { onFieldGuide(); return }
        onScopeChanged()
        scope = next
    }
    val open: (GuideTarget) -> Unit = { target -> focus.clearFocus(); onOpen(target) }
    BackHandler(enabled = listHandlesBack && scope != null) { changeScope(null) }
    when (val selected = scope) {
        null -> Column(Modifier.fillMaxSize()) {
            GuideBar(stringResource(R.string.hm_lib_title)) {
                IconButton(onClick = { changeScope(BOOKMARKED) }) {
                    Icon(Icons.Default.StarBorder, stringResource(R.string.hm_lib_favorites))
                }
            }
            GuideQuery(query, stringResource(R.string.gl_search_packs)) { query = it }
            PackShelf(packs, installed, query.trim(), ::changeScope, open)
        }
        BUILT_IN -> BuiltInGuides(onOpen = { open(GuideTarget(it)) }, onNav = onNav, onBack = { changeScope(null) })
        // 도감(버섯·식물·뱀·위험 동물·매듭)을 가이드 탭 안에서 연다. 도구 › 도감과 같은 화면이다.
        FIELD_GUIDE -> ToolFrame({ changeScope(null) }) { com.magicconch.survival.tools.FieldGuideScreen() }
        BOOKMARKED -> BookmarkedGuides(installed, packs, { changeScope(null) }, open)
        else -> {
            val pack = packs.find { it.id == selected }
            if (pack == null) {
                Column {
                    GuideBar(stringResource(R.string.pk_installed), { changeScope(null) })
                    GuideMessage(stringResource(R.string.gl_pack_unavailable))
                }
            } else key(pack.id, pack.version) {
                PackFiles(pack, installed, { changeScope(null) }, open, listHandlesBack)
            }
        }
    }
}

@Composable
private fun PackShelf(
    packs: List<PackSummary>, installed: List<PackInfo>, query: String,
    choose: (String) -> Unit, open: (GuideTarget) -> Unit,
) {
    val app = LocalApp.current
    val builtin = stringResource(R.string.gl_builtin)
    val fieldGuide = stringResource(R.string.tool_fieldguide)
    val fieldGuideSub = stringResource(R.string.tool_fieldguide_sub)
    val matching = remember(query, packs) {
        packs.filter { it.title.contains(query, ignoreCase = true) || it.id.contains(query, ignoreCase = true) }
    }
    val lang = AppLocale.effectiveCode(app.prefs.language)
    val names = if (query.isBlank()) null else readGuides(installed, query, lang, debounce = true) {
        val files = app.packs.library.searchDocumentNames(query, NAME_LIMIT + 1)
        val remaining = (NAME_LIMIT - files.size).coerceAtLeast(0)
        val guides = app.kb.articles.asSequence().map { article -> article to app.guideText.localized(article, lang).title }
            .filter { (article, title) -> title.contains(query, true) || article.title.contains(query, true) }
            .take(remaining + 1).toList()
        files to guides
    }
    key(query) {
        LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (query.isBlank() || builtin.contains(query, true)) item("builtin") { GuideRow(builtin) { choose(BUILT_IN) } }
            if (query.isBlank() || fieldGuide.contains(query, true) || fieldGuideSub.contains(query, true)) {
                item("fieldguide") { GuideRow(fieldGuide, fieldGuideSub) { choose(FIELD_GUIDE) } }
            }
            if (matching.isNotEmpty() || query.isBlank()) item("installed") { Text(stringResource(R.string.pk_installed), fontWeight = FontWeight.SemiBold) }
            items(matching, key = { "pack:${it.id}" }) { pack ->
                GuideRow(pack.title, pack.description) { choose(pack.id) }
            }
            if (query.isBlank() && packs.isEmpty()) item { GuideMessage(stringResource(R.string.gl_no_packs)) }
            when (names) {
                GuideRead.Loading -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                GuideRead.Failed -> item { GuideMessage(stringResource(R.string.gl_pack_unavailable)) }
                is GuideRead.Ready -> {
                    val (files, guides) = names.data
                    items(files.take(NAME_LIMIT), key = { it.doc.articleId }) { hit ->
                        val packId = PackFormat.parseArticleId(hit.doc.articleId)?.first
                        FileMatch(hit, packs.firstOrNull { it.id == packId }?.title.orEmpty(), open)
                    }
                    items(guides.take((NAME_LIMIT - files.size).coerceAtLeast(0)), key = { "guide:${it.first.id}" }) { (article, title) ->
                        GuideRow(title, builtin) { open(GuideTarget(article.id)) }
                    }
                    if (files.size + guides.size > NAME_LIMIT) item { GuideMessage(stringResource(R.string.gl_refine_results, NAME_LIMIT)) }
                    if (matching.isEmpty() && files.isEmpty() && guides.isEmpty() && !builtin.contains(query, true) && !fieldGuide.contains(query, true) && !fieldGuideSub.contains(query, true)) {
                        item { GuideMessage(stringResource(R.string.hm_lib_empty)) }
                    }
                }
                null -> Unit
            }
        }
    }
}

private data class MarkedGuide(val id: String, val title: String, val source: String)

@Composable
private fun BookmarkedGuides(
    installed: List<PackInfo>, packs: List<PackSummary>, back: () -> Unit, open: (GuideTarget) -> Unit,
) {
    val app = LocalApp.current
    val marks = guideBookmarks()
    val lang = AppLocale.effectiveCode(app.prefs.language)
    val builtin = stringResource(R.string.gl_builtin)
    val result = readGuides(marks, installed, lang) {
        marks.mapNotNull { id ->
            val original = app.kb.article(id)
            if (original != null) MarkedGuide(id, app.guideText.localized(original, lang).title, builtin)
            else app.packs.library.summary(id)?.let { doc ->
                val packId = PackFormat.parseArticleId(id)?.first
                MarkedGuide(id, doc.title, packs.firstOrNull { it.id == packId }?.title.orEmpty())
            }
        }.sortedBy { it.title }
    }
    Column {
        GuideBar(stringResource(R.string.hm_lib_favorites), back)
        when (result) {
            GuideRead.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
            GuideRead.Failed -> GuideMessage(stringResource(R.string.gl_pack_unavailable))
            is GuideRead.Ready -> LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (result.data.isEmpty()) item { GuideMessage(stringResource(R.string.hm_lib_empty)) }
                items(result.data, key = { it.id }) { doc -> GuideRow(doc.title, doc.source) { open(GuideTarget(doc.id)) } }
            }
        }
    }
}

@Composable
private fun PackFiles(pack: PackSummary, installed: List<PackInfo>, back: () -> Unit, open: (GuideTarget) -> Unit, handlesBack: Boolean) {
    val lib = LocalApp.current.packs.library
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("") }
    var categoriesOpen by rememberSaveable { mutableStateOf(false) }
    var offset by rememberSaveable { mutableIntStateOf(0) }
    val term = query.trim()
    BackHandler(enabled = handlesBack && categoriesOpen) { categoriesOpen = false }
    Column(Modifier.fillMaxSize()) {
        GuideBar(pack.title, if (categoriesOpen) ({ categoriesOpen = false }) else back)
        GuideQuery(query, stringResource(R.string.gl_search_pack_docs)) {
            query = it
            offset = 0
            categoriesOpen = false
        }
        if (term.isNotEmpty()) {
            val results = readGuides(installed, pack.id, term, debounce = true) { lib.searchDocuments(pack.id, term, GUIDE_SEARCH_LIMIT + 1) }
            when (results) {
                GuideRead.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                GuideRead.Failed -> GuideMessage(stringResource(R.string.gl_pack_unavailable))
                is GuideRead.Ready -> LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (results.data.isEmpty()) item { GuideMessage(stringResource(R.string.hm_lib_empty)) }
                    items(results.data.take(GUIDE_SEARCH_LIMIT), key = { it.doc.articleId }) { hit -> FileMatch(hit, open = open) }
                    if (results.data.size > GUIDE_SEARCH_LIMIT) item { GuideMessage(stringResource(R.string.gl_refine_results, GUIDE_SEARCH_LIMIT)) }
                }
            }
        } else if (categoriesOpen) {
            val all = stringResource(R.string.hm_lib_all)
            val result = readGuides(installed, pack.id) { lib.categories(pack.id) }
            when (result) {
                GuideRead.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                GuideRead.Failed -> GuideMessage(stringResource(R.string.gl_pack_unavailable))
                is GuideRead.Ready -> LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { GuideRow(all) { category = ""; offset = 0; categoriesOpen = false } }
                    items(result.data.filter { it.path.isNotEmpty() }, key = { it.path }) { cat ->
                        GuideRow(cat.path) { category = cat.path; offset = 0; categoriesOpen = false }
                    }
                }
            }
        } else {
            FilterChip(selected = category.isNotEmpty(), onClick = { categoriesOpen = true },
                label = { Text(category.ifBlank { stringResource(R.string.tl_sup_category) }) },
                leadingIcon = { Icon(Icons.Default.Folder, null) }, modifier = Modifier.padding(horizontal = 12.dp))
            val page = readGuides(installed, pack.id, category, offset) { lib.documents(pack.id, category, offset, PAGE_SIZE, recursive = true) }
            when (page) {
                GuideRead.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                GuideRead.Failed -> GuideMessage(stringResource(R.string.gl_pack_unavailable))
                is GuideRead.Ready -> {
                    val data = page.data
                    LaunchedEffect(data.total, offset) {
                        if (offset > 0 && offset >= data.total) offset = (((data.total - 1).coerceAtLeast(0) / PAGE_SIZE) * PAGE_SIZE).toInt()
                    }
                    if (data.total > PAGE_SIZE) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        TextButton(enabled = offset > 0, onClick = { offset = (offset - PAGE_SIZE).coerceAtLeast(0) }) { Text(stringResource(R.string.rd_prev)) }
                        Text(stringResource(R.string.gl_files_range, offset + 1, offset + data.docs.size, data.total), fontSize = 13.sp)
                        TextButton(enabled = offset + data.docs.size < data.total, onClick = { offset += PAGE_SIZE }) { Text(stringResource(R.string.rd_next)) }
                    }
                    key(category, offset) {
                        LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (data.docs.isEmpty()) item { GuideMessage(stringResource(R.string.hm_lib_empty)) }
                            items(data.docs, key = { it.articleId }) { doc -> GuideRow(doc.title, doc.fileLabel()) { open(GuideTarget(doc.articleId)) } }
                        }
                    }
                }
            }
        }
    }
}
