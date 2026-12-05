package com.magicconch.survival.ui

import androidx.compose.foundation.layout.*; import androidx.compose.foundation.shape.RoundedCornerShape; import androidx.compose.material3.*
import androidx.compose.runtime.Composable; import androidx.compose.ui.Modifier; import androidx.compose.ui.graphics.Color; import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

val Sos = Color(0xFFE53935)
val SosBg = Color(0x33E53935)
val Amber = Color(0xFFF2C14E)
val Moss = Color(0xFF7BC47F)

private val scheme = darkColorScheme(
    primary = Amber, onPrimary = Color(0xFF241A00), secondary = Moss, error = Sos,
    background = Color(0xFF0B0F0C), surface = Color(0xFF111713), surfaceVariant = Color(0xFF1B241E),
    onSurface = Color(0xFFE8EEE9), onSurfaceVariant = Color(0xFFB8C4BB),
)

@Composable
fun MagicTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme, content = content)

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) = Text(text, modifier.padding(vertical = 6.dp), MaterialTheme.colorScheme.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)

@Composable
fun InfoCard(modifier: Modifier = Modifier, container: Color = MaterialTheme.colorScheme.surfaceVariant, content: @Composable () -> Unit) =
    Card(modifier.fillMaxWidth(), RoundedCornerShape(16.dp), CardDefaults.cardColors(containerColor = container)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    }

@Composable
fun LabelValue(label: String, value: String) = Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
    Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
    Text(value, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
}
