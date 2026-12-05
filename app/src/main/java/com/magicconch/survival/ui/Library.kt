package com.magicconch.survival.ui

import androidx.compose.foundation.*; import androidx.compose.foundation.layout.*; import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape; import androidx.compose.material.icons.Icons; import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*; import androidx.compose.material3.*; import androidx.compose.runtime.*; import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext; import androidx.compose.ui.text.font.FontWeight; import androidx.compose.ui.unit.*

private const val BOOKMARKS = "bookmarks"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(onOpen: (String) -> Unit) {
    val app = LocalApp.current
    val kb = app.kb
    var query by remember { mutableStateOf("") }
    var cat by remember { mutableStateOf<String?>(null) }
    var onlyMarks by remember { mutableStateOf(false) }
    val marks = remember { app.prefs.getSet(BOOKMARKS) }
    val list = remember(query, cat, onlyMarks) { kb.searchArticles(query).filter { (cat == null || it.category == cat) && (!onlyMarks || it.id in marks) } }
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize()) {
        Text("가이드", Modifier.padding(start = 12.dp, top = 8.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            placeholder = { Text("검색 (예: 저체온, 정수, 뱀)") }, singleLine = true, shape = RoundedCornerShape(20.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(onlyMarks, { onlyMarks = !onlyMarks }, { Text("★ 즐겨찾기") })
            (listOf(null) + kb.categories).forEach { c -> FilterChip(cat == c, { cat = if (cat == c) null else c }, { Text(c ?: "전체") }) }
        }
        LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (list.isEmpty()) item { Text("결과가 없습니다", color = cs.onSurfaceVariant) }
            items(list, key = { it.id }) { a ->
                InfoCard(Modifier.clickable { onOpen(a.id) }, container = if (a.emergency) SosBg else cs.surfaceVariant) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(a.title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text(a.category + if (a.emergency) " · 응급" else "", color = cs.onSurfaceVariant, fontSize = 12.sp)
                        }
                        if (a.id in marks) Icon(Icons.Default.Star, null, tint = Amber)
                    }
                }
            }
        }
    }
}

@Composable
fun ArticleScreen(id: String, onBack: () -> Unit) {
    val app = LocalApp.current
    val a = app.kb.article(id)
    val ctx = LocalContext.current
    var marked by remember(id) { mutableStateOf(id in app.prefs.getSet(BOOKMARKS)) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로") }
            Text(a?.title ?: "문서를 찾을 수 없음", Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.Bold)
            if (a != null) IconButton(onClick = {
                app.prefs.putSet(BOOKMARKS, app.prefs.getSet(BOOKMARKS).toMutableSet().apply { if (marked) remove(id) else add(id) })
                marked = !marked
            }) { Icon(if (marked) Icons.Default.Star else Icons.Default.StarBorder, "즐겨찾기", tint = Amber) }
        }
        if (a != null) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (a.emergency) Text("📞 119 다이얼 열기", Modifier.fillMaxWidth().clickable { ctx.dial("119") }.padding(vertical = 4.dp), Sos, fontWeight = FontWeight.Bold)
            MarkdownText(a.body, baseSize = 16)
            Text("※ AI가 작성한 일반 참고 자료로, 공식 지침과의 대조·전문가 검수가 끝나지 않았습니다. 전문 의료·구조 활동을 대체하지 않습니다.",
                Modifier.padding(top = 12.dp), MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            Spacer(Modifier.height(24.dp))
        }
    }
}
