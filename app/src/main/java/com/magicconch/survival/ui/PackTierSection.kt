package com.magicconch.survival.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.kb.PackManager
import com.magicconch.survival.kb.PackTiers
import com.magicconch.survival.kb.pack.PackInfo

/**
 * 생존 데이터 팩 레벨 1~5(저장 공간 8·16·32·64·128GB 순). 기기 저장 공간에 맞는 레벨을 고르면 그 레벨의 팩을 한 번에 받는다.
 * 서버에 목록이 아직 없으면 다섯 레벨을 준비 중으로 보여 준다. [busy] 는 받거나 가져오는 작업이 있는 동안이다.
 */
@Composable
fun PackTierGroup(packs: List<PackInfo>, busy: Boolean) {
    val app = LocalApp.current
    val state by app.packs.tiers.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { app.packs.loadTiers() }
    var confirm by remember { mutableStateOf<PackTiers.Tier?>(null) }
    val installed = remember(packs) { packs.associate { it.id to it.version } }
    val tiers = (state as? PackManager.TierState.Ready)?.catalog?.tiers.orEmpty()
    // 서버가 아직 내지 않은 레벨도 자리를 보여 준다.
    val sizes = (PackTiers.LEVELS_GB + tiers.map { it.gigabytes }).distinct().sorted()

    SettingGroup(stringResource(R.string.tr_title)) {
        Text(
            stringResource(R.string.tr_desc), Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        sizes.forEachIndexed { index, gb ->
            val tier = tiers.firstOrNull { it.gigabytes == gb }?.takeIf { it.packs.isNotEmpty() }
            val todo = tier?.let { PackTiers.pending(it, installed) }
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.tr_level, index + 1), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        when {
                            tier != null -> stringResource(R.string.tr_stats, tier.packs.size, formatBytes(tier.bytes))
                            state == PackManager.TierState.Loading -> "…"
                            else -> stringResource(R.string.tr_soon)
                        },
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                when {
                    tier == null || todo == null -> Unit
                    todo.isEmpty() -> Text(stringResource(R.string.tr_installed), Modifier.padding(end = 8.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
                    else -> OutlinedButton(enabled = !busy, onClick = { confirm = tier }) { Text(stringResource(R.string.tr_get)) }
                }
            }
        }
    }

    confirm?.let { tier ->
        val todo = PackTiers.pending(tier, installed)
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(R.string.tr_level, sizes.indexOf(tier.gigabytes) + 1)) },
            text = { Text(stringResource(R.string.tr_confirm, todo.size, formatBytes(todo.sumOf { it.bytes }), formatBytes(app.packs.freeStorageBytes()))) },
            confirmButton = { TextButton(onClick = { app.packs.downloadTier(tier); confirm = null }) { Text(stringResource(R.string.tr_get)) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}
