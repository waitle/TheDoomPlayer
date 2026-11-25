package com.magicconch.survival.ui

import androidx.compose.material.icons.filled.Warning
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.magicconch.survival.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState as rss
import androidx.compose.foundation.verticalScroll

private const val BOOKMARKS = "bookmarks"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(onOpen: (String) -> Unit, onNav: (String) -> Unit = onOpen) {
    val app = LocalApp.current
    val kb = app.kb
    var query by remember { mutableStateOf("") }
    var cat by remember { mutableStateOf<String?>(null) }
    var onlyMarks by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    val marks = remember { app.prefs.getSet(BOOKMARKS) }
    val lang = remember { com.magicconch.survival.i18n.AppLocale.effectiveCode(app.prefs.language) }

    val list = remember(query, cat, onlyMarks) {
        kb.searchArticles(query)
            .filter { cat == null || it.category == cat }
            .filter { !onlyMarks || it.id in marks }
    }

    Column(Modifier.fillMaxSize()) {
        Text(stringResource(R.string.hm_lib_title), fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 12.dp, top = 8.dp))
        OutlinedTextField(
            value = query, onValueChange = { query = it },
            placeholder = { Text(stringResource(R.string.hm_lib_search)) }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).onFocusChanged { searching = it.isFocused },
            shape = RoundedCornerShape(20.dp),
        )
        // 검색하려는 순간에만 상황 버튼을 내보여, 평소에는 문서 목록이 화면을 다 쓴다.
        if (searching) Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) { SituationBlock(onNav) }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = onlyMarks, onClick = { onlyMarks = !onlyMarks }, label = { Text(stringResource(R.string.hm_lib_favorites)) })
            FilterChip(selected = cat == null, onClick = { cat = null }, label = { Text(stringResource(R.string.hm_lib_all)) })
            kb.categories.forEach { c -> FilterChip(selected = cat == c, onClick = { cat = if (cat == c) null else c }, label = { Text(c) }) }
        }
        LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (list.isEmpty()) item { Text(stringResource(R.string.hm_lib_empty), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(list, key = { it.id }) { a ->
                InfoCard(
                    Modifier.clickable { onOpen(a.id) },
                    container = if (a.emergency) UrgentContainer else MaterialTheme.colorScheme.surfaceVariant,
                    border = if (a.emergency) UrgentBorder else null,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // 색만으로 가리지 않도록 경고 아이콘과 테두리를 함께 둔다.
                        if (a.emergency) Icon(Icons.Default.Warning, null, tint = Sos, modifier = Modifier.padding(end = 10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(app.guideText.localized(a, lang).title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text(if (a.emergency) stringResource(R.string.hm_lib_cat_emergency, a.category) else a.category, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (a.id in marks) Icon(Icons.Default.Star, null, tint = Amber)
                    }
                }
            }
        }
    }
}

private const val EMERGENCY_AWAKE_MS = 5 * 60_000L

@Composable
fun ArticleScreen(id: String, onBack: () -> Unit, onAsk: (String) -> Unit) {
    val app = LocalApp.current
    // 내장 가이드는 바로 있고, 자료 팩 문서는 파일을 읽어 복원해야 하므로 화면 스레드 밖에서 가져온다.
    val aState = produceState(initialValue = app.kb.article(id), id) {
        if (value == null) value = withContext(Dispatchers.IO) { app.packs.library.article(id) }
    }
    // 한국어가 아닌 화면에서는 영어 번역이 있는 문서의 제목과 본문을 번역으로 바꿔 보여 준다.
    val lang = remember { com.magicconch.survival.i18n.AppLocale.effectiveCode(app.prefs.language) }
    val source = aState.value
    val a = remember(source, lang) { source?.let { app.guideText.localized(it, lang) } }
    val ctx = LocalContext.current
    val em = com.magicconch.survival.tools.rememberEmergency()
    var marked by remember(id) { mutableStateOf(id in app.prefs.getSet(BOOKMARKS)) }

    // 응급 문서는 두 손으로 처치하면서 읽는다. 5분 동안은 화면이 저절로 꺼지지 않게 하고, 그 뒤에는 배터리를 위해 평소대로 돌린다.
    val view = androidx.compose.ui.platform.LocalView.current
    val emergency = a?.emergency == true
    androidx.compose.runtime.LaunchedEffect(id, emergency) {
        if (!emergency) return@LaunchedEffect
        view.keepScreenOn = true
        try { kotlinx.coroutines.delay(EMERGENCY_AWAKE_MS) } finally { view.keepScreenOn = false }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) }
            Text(a?.title ?: stringResource(R.string.hm_lib_not_found), fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (a != null) IconButton(onClick = {
                val s = app.prefs.getSet(BOOKMARKS).toMutableSet()
                if (marked) s.remove(id) else s.add(id)
                app.prefs.putSet(BOOKMARKS, s)
                marked = !marked
            }) { Icon(if (marked) Icons.Default.Star else Icons.Default.StarBorder, stringResource(R.string.hm_lib_fav_cd), tint = Amber) }
        }
        if (a != null) {
            Column(Modifier.fillMaxSize().verticalScroll(rss()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (a.emergency) {
                    Row(Modifier.fillMaxWidth().clickable { ctx.dial(em.primary) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(com.magicconch.survival.tools.dialLabel(stringResource(R.string.hm_lib_dial), em.primary), color = Sos, fontWeight = FontWeight.Bold)
                    }
                }
                SpeakButton(remember(a.id, a.body) { a.title + ".\n" + SpeechText.fromMarkdown(a.body) })
                MarkdownText(a.body, baseSize = 16)
                if (lang != com.magicconch.survival.kb.GuideTranslations.SOURCE_LANG && source != null && app.kb.article(source.id) != null) {
                    Text(
                        stringResource(if (app.guideText.isTranslated(source, lang)) R.string.gt_translated else R.string.gt_untranslated),
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(stringResource(R.string.hm_lib_disclaimer), fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}
