package com.magicconch.survival.ui

import androidx.compose.foundation.background; import androidx.compose.foundation.layout.*; import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*; import androidx.compose.runtime.Composable; import androidx.compose.ui.Modifier; import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.*; import androidx.compose.ui.text.font.FontWeight; import androidx.compose.ui.unit.*

private val numbered = Regex("""^\d+\. .*""")

@Composable // 최소 마크다운: 제목/목록/번호/인용/굵게
fun MarkdownText(text: String, modifier: Modifier = Modifier, baseSize: Int = 15) {
    val size = baseSize.sp
    val cs = MaterialTheme.colorScheme
    val body: @Composable (String) -> Unit = { Text(inline(it), fontSize = size, lineHeight = (baseSize + 7).sp) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        text.lines().forEach { raw ->
            val t = raw.trim()
            val pad = Modifier.padding(start = ((raw.length - raw.trimStart().length) * 4).dp)
            when {
                t.isEmpty() -> {}
                t.startsWith("## ") -> Text(inline(t.drop(3)), Modifier.padding(top = 8.dp), cs.primary, fontSize = (baseSize + 3).sp, fontWeight = FontWeight.Bold)
                t.startsWith("# ") -> Text(inline(t.drop(2)), fontSize = (baseSize + 5).sp, fontWeight = FontWeight.Bold)
                t.startsWith("> ") -> Text(inline(t.drop(2)), Modifier.fillMaxWidth()
                    .background(if ('⚠' in t) SosBg else cs.surfaceVariant, RoundedCornerShape(10.dp)).padding(10.dp), fontSize = size)
                t.startsWith("- ") || t.startsWith("* ") -> Row(pad) { Text("•", Modifier.width(16.dp), cs.secondary, fontSize = size); body(t.drop(2)) }
                numbered.matches(t) -> Row(pad) {
                    Text(t.substringBefore('.') + ".", Modifier.width(24.dp), cs.primary, fontSize = size, fontWeight = FontWeight.Bold)
                    body(t.substringAfter(". "))
                }
                else -> body(t)
            }
        }
    }
}

private fun inline(s: String) = buildAnnotatedString {
    var i = 0
    while (true) {
        val a = s.indexOf("**", i)
        val b = if (a < 0) -1 else s.indexOf("**", a + 2)
        if (b < 0) { append(s.substring(i)); break }
        append(s.substring(i, a))
        withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = Color(0xFFFFE08A))) { append(s.substring(a + 2, b)) }
        i = b + 2
    }
}
