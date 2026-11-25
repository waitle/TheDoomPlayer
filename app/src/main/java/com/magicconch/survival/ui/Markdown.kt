package com.magicconch.survival.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val NUMBERED_LINE = Regex("^\\d+\\. .*")

/**
 * 지식베이스·AI 답변에 쓰는 최소 마크다운(제목/목록/번호/인용/굵게) 렌더러.
 * AI 답변은 글자가 붙을 때마다 다시 그려지므로, 줄 나누기는 글이 바뀔 때만 하고 줄마다 따로 그려 바뀌지 않은 줄은 건너뛴다.
 */
@Composable
fun MarkdownText(text: String, modifier: Modifier = Modifier, baseSize: Int = 15) {
    val lines = remember(text) { text.lines().map { it.trimEnd() }.filter { it.isNotBlank() } }
    // 굵은 글씨의 연노랑은 어두운 바탕용이다. 밝은 화면에서는 읽을 수 있는 짙은 색으로 바꾼다.
    val bold = if (AppLook.light) Color(0xFF7A4F00) else Color(0xFFFFE08A)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        lines.forEach { MarkdownLine(it, baseSize, bold) }
    }
}

@Composable
private fun MarkdownLine(line: String, baseSize: Int, bold: Color) {
    val indent = line.length - line.trimStart().length
    val t = line.trim()
    when {
        t.startsWith("## ") -> Text(inline(t.removePrefix("## "), bold), fontSize = (baseSize + 3).sp, fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
        t.startsWith("# ") -> Text(inline(t.removePrefix("# "), bold), fontSize = (baseSize + 5).sp, fontWeight = FontWeight.Bold)
        t.startsWith("> ") -> {
            val warn = t.contains("⚠")
            Text(inline(t.removePrefix("> "), bold), fontSize = baseSize.sp,
                modifier = Modifier.fillMaxWidth().background(
                    if (warn) UrgentContainer else MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp)
                ).padding(10.dp))
        }
        t.startsWith("- ") || t.startsWith("* ") -> Row(Modifier.padding(start = (indent * 4).dp)) {
            Text("•", fontSize = baseSize.sp, modifier = Modifier.width(16.dp), color = MaterialTheme.colorScheme.secondary)
            Text(inline(t.drop(2), bold), fontSize = baseSize.sp, lineHeight = (baseSize + 7).sp)
        }
        NUMBERED_LINE.matches(t) -> {
            val num = t.substringBefore('.')
            Row(Modifier.padding(start = (indent * 4).dp)) {
                Text("$num.", fontSize = baseSize.sp, modifier = Modifier.width(24.dp), fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary)
                Text(inline(t.substringAfter(". "), bold), fontSize = baseSize.sp, lineHeight = (baseSize + 7).sp)
            }
        }
        else -> Text(inline(t, bold), fontSize = baseSize.sp, lineHeight = (baseSize + 7).sp)
    }
}

private fun inline(s: String, bold: Color): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < s.length) {
        val start = s.indexOf("**", i)
        if (start < 0) { append(s.substring(i)); break }
        val end = s.indexOf("**", start + 2)
        if (end < 0) { append(s.substring(i)); break }
        append(s.substring(i, start))
        withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = bold)) { append(s.substring(start + 2, end)) }
        i = end + 2
    }
}
