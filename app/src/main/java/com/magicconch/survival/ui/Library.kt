package com.magicconch.survival.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
fun LibraryScreen(onOpen: (String) -> Unit) {
    val app = LocalApp.current
    val kb = app.kb
    var query by remember { mutableStateOf("") }
    var cat by remember { mutableStateOf<String?>(null) }
    var onlyMarks by remember { mutableStateOf(false) }
    val marks = remember { app.prefs.getSet(BOOKMARKS) }

    val list = remember(query, cat, onlyMarks) {
        kb.searchArticles(query)
            .filter { cat == null || it.category == cat }
            .filter { !onlyMarks || it.id in marks }
    }

    Column(Modifier.fillMaxSize()) {
        Text("가이드", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 12.dp, top = 8.dp))
        OutlinedTextField(
            value = query, onValueChange = { query = it },
            placeholder = { Text("검색 (예: 저체온, 정수, 뱀)") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), shape = RoundedCornerShape(20.dp),
        )
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = onlyMarks, onClick = { onlyMarks = !onlyMarks }, label = { Text("★ 즐겨찾기") })
            FilterChip(selected = cat == null, onClick = { cat = null }, label = { Text("전체") })
            kb.categories.forEach { c -> FilterChip(selected = cat == c, onClick = { cat = if (cat == c) null else c }, label = { Text(c) }) }
        }
        LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (list.isEmpty()) item { Text("결과가 없습니다", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(list, key = { it.id }) { a ->
                InfoCard(Modifier.clickable { onOpen(a.id) }, container = if (a.emergency) androidx.compose.ui.graphics.Color(0x33E53935) else MaterialTheme.colorScheme.surfaceVariant) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(a.title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text(a.category + if (a.emergency) " · 응급" else "", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (a.id in marks) Icon(Icons.Default.Star, null, tint = Amber)
                    }
                }
            }
        }
    }
}

@Composable
fun ArticleScreen(id: String, onBack: () -> Unit, onAsk: (String) -> Unit) {
    val app = LocalApp.current
    val a = app.kb.article(id)
    val ctx = LocalContext.current
    var marked by remember(id) { mutableStateOf(id in app.prefs.getSet(BOOKMARKS)) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로") }
            Text(a?.title ?: "문서를 찾을 수 없음", fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (a != null) IconButton(onClick = {
                val s = app.prefs.getSet(BOOKMARKS).toMutableSet()
                if (marked) s.remove(id) else s.add(id)
                app.prefs.putSet(BOOKMARKS, s)
                marked = !marked
            }) { Icon(if (marked) Icons.Default.Star else Icons.Default.StarBorder, "즐겨찾기", tint = Amber) }
        }
        if (a != null) {
            Column(Modifier.fillMaxSize().verticalScroll(rss()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (a.emergency) {
                    Row(Modifier.fillMaxWidth().clickable { ctx.dial("119") }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("📞 119 다이얼 열기", color = Sos, fontWeight = FontWeight.Bold)
                    }
                }
                MarkdownText(a.body, baseSize = 16)
                Text("※ AI가 작성한 일반 참고 자료로, 공식 지침과의 대조·전문가 검수가 끝나지 않았습니다. 전문 의료·구조 활동을 대체하지 않습니다.", fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}
