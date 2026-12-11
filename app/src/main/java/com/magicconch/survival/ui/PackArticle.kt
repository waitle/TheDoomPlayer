package com.magicconch.survival.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.kb.pack.DocOutline
import com.magicconch.survival.kb.pack.PackFormat
import com.magicconch.survival.kb.pack.PackInfo
import com.magicconch.survival.kb.pack.PackLibrary
import com.magicconch.survival.kb.pack.SectionText

private enum class ReaderPanel { TEXT, CONTENTS, MATCHES }

@Composable
internal fun PackArticle(id: String, initialSection: Int?, initialChunk: Long?, back: () -> Unit) {
    val app = LocalApp.current
    val installed by app.packs.packs.collectAsStateWithLifecycle()
    val ref = PackFormat.parseArticleId(id)
    val shard = ref?.let { part -> installed.firstOrNull { it.id == part.first && it.shard == part.second } }
    val revision = shard?.let { "${it.id}:${it.shard}:${it.version}:${it.bytes}" }
    var openedRevision by rememberSaveable(id, initialSection, initialChunk) { mutableStateOf(revision) }
    LaunchedEffect(revision) { if (openedRevision == null) openedRevision = revision }
    val outline = readGuides(id, installed) { app.packs.library.outline(id) }
    if (outline !is GuideRead.Ready || outline.data == null) {
        Column {
            GuideBar(stringResource(R.string.hm_lib_title), back)
            if (outline is GuideRead.Loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            else GuideMessage(stringResource(R.string.gl_pack_unavailable))
        }
        return
    }
    val data = outline.data
    KeepGuideAwake(id, data.doc.emergency)
    val sameRevision = openedRevision == null || openedRevision == revision
    key(id, revision, initialSection, initialChunk) {
        PackReader(app.packs.library, data, installed, initialSection.takeIf { sameRevision }, initialChunk.takeIf { sameRevision }, back)
    }
}

@Composable
private fun PackReader(lib: PackLibrary, outline: DocOutline, installed: List<PackInfo>, initial: Int?, initialChunk: Long?, back: () -> Unit) {
    val id = outline.doc.articleId
    val focus = LocalFocusManager.current
    var target by rememberSaveable { mutableStateOf(initial ?: outline.sections.firstOrNull()?.index) }
    var targetChunk by rememberSaveable { mutableStateOf(initialChunk) }
    var panel by rememberSaveable { mutableStateOf(ReaderPanel.TEXT) }
    var returnTo by rememberSaveable { mutableStateOf<ReaderPanel?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    val term = query.trim()
    val selected = outline.sections.firstOrNull { it.index == target }
    fun readSection(index: Int, chunk: Long? = null) {
        returnTo = panel.takeUnless { it == ReaderPanel.TEXT }
        target = index
        targetChunk = chunk
        panel = ReaderPanel.TEXT
        focus.clearFocus()
    }
    fun goBack() {
        when {
            panel == ReaderPanel.TEXT && returnTo != null -> { panel = returnTo!!; returnTo = null }
            panel != ReaderPanel.TEXT -> { panel = ReaderPanel.TEXT; returnTo = null; query = ""; focus.clearFocus() }
            else -> back()
        }
    }
    BackHandler(enabled = panel != ReaderPanel.TEXT || returnTo != null) { goBack() }
    Column(Modifier.fillMaxSize()) {
        GuideBar(outline.doc.title, ::goBack) { GuideBookmarkButton(id) }
        GuideQuery(query, stringResource(R.string.gl_search_in_doc)) {
            query = it
            returnTo = null
            panel = if (it.isBlank()) ReaderPanel.TEXT else ReaderPanel.MATCHES
        }
        if (panel != ReaderPanel.MATCHES) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = {
                    panel = if (panel == ReaderPanel.CONTENTS) ReaderPanel.TEXT else ReaderPanel.CONTENTS
                    returnTo = null
                    focus.clearFocus()
                }) { Text(stringResource(R.string.gl_contents)) }
                if (panel == ReaderPanel.TEXT && selected != null && outline.sections.size > 1) {
                    val position = outline.sections.indexOf(selected)
                    TextButton(enabled = position > 0, onClick = { readSection(outline.sections[position - 1].index) }) {
                        Text(stringResource(R.string.rd_prev))
                    }
                    TextButton(enabled = position < outline.sections.lastIndex, onClick = { readSection(outline.sections[position + 1].index) }) {
                        Text(stringResource(R.string.rd_next))
                    }
                }
            }
        }
        when (panel) {
            ReaderPanel.CONTENTS -> LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (outline.sections.isEmpty()) item { GuideMessage(stringResource(R.string.gl_section_unavailable)) }
                items(outline.sections, key = { it.index }) { section ->
                    GuideRow(section.heading) { readSection(section.index) }
                }
            }
            ReaderPanel.MATCHES -> {
                val found = readGuides(id, installed, term, debounce = true) { lib.findInDocument(id, term, GUIDE_SEARCH_LIMIT + 1) }
                when (found) {
                    GuideRead.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    GuideRead.Failed -> GuideMessage(stringResource(R.string.gl_section_unavailable))
                    is GuideRead.Ready -> LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (found.data.isEmpty()) item { GuideMessage(stringResource(R.string.hm_lib_empty)) }
                        items(found.data.take(GUIDE_SEARCH_LIMIT), key = { it.chunkId }) { match ->
                            val section = outline.sections.firstOrNull { match.chunkId in it.firstChunk..it.lastChunk }
                            if (section != null) GuideRow(section.heading, preview = match.text) { readSection(section.index, match.chunkId) }
                        }
                        if (found.data.size > GUIDE_SEARCH_LIMIT) item { GuideMessage(stringResource(R.string.gl_refine_results, GUIDE_SEARCH_LIMIT)) }
                    }
                }
            }
            ReaderPanel.TEXT -> {
                val body = readGuides(id, installed, target) { selected?.let { lib.section(id, it.index) } }
                if (body is GuideRead.Ready && body.data != null) key(target, targetChunk) {
                    SectionBody(body.data, targetChunk, outline.doc.emergency)
                }
                else if (body is GuideRead.Loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                else GuideMessage(stringResource(R.string.gl_section_unavailable))
            }
        }
    }
}

@Composable
private fun SectionBody(section: SectionText, targetChunk: Long?, emergency: Boolean) {
    val match = section.chunks.indexOfFirst { it.chunkId == targetChunk }
    val scroll = rememberLazyListState(initialFirstVisibleItemIndex = if (match > 0) match + 1 else 0)
    LazyColumn(state = scroll, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Column {
                Text(section.heading, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                if (emergency) GuideEmergencyCall()
                SpeakButton(androidx.compose.runtime.remember(section) { section.heading + ".\n" + SpeechText.fromMarkdown(section.text) })
            }
        }
        items(section.chunks, key = { it.chunkId }) { MarkdownText(it.text, baseSize = 16) }
    }
}
