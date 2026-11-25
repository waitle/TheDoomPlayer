package com.magicconch.survival.game

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.game.nest.NestRunner
import com.magicconch.survival.power.PowerPolicy
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.tile
import com.magicconch.survival.ui.LocalApp

@Composable
fun GamesHub(onOpen: (String) -> Unit) {
    val app = LocalApp.current
    val saver by app.power.active.collectAsStateWithLifecycle()
    val battery by app.battery.state.collectAsStateWithLifecycle()
    val low = !saver && !battery.charging && battery.percent in 0..PowerPolicy.AUTO_THRESHOLD_PERCENT
    var modeKey by rememberSaveable { mutableStateOf(PlayMode.SOLO.key) }
    val mode = PlayMode.of(modeKey)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        com.magicconch.survival.ui.ToolTitle(stringResource(R.string.tool_games))
        if (saver) Text(stringResource(R.string.gm_saver_on), fontSize = 13.sp, color = MaterialTheme.colorScheme.secondary)
        else if (low) Text(stringResource(R.string.gm_battery_low), fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PlayMode.entries.forEach { m ->
                FilterChip(
                    selected = m == mode, onClick = { modeKey = m.key },
                    label = { Text(stringResource(m.label), maxLines = 1, fontSize = 14.sp) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        GameCatalog.inMode(mode).forEach { (category, games) ->
            Text(stringResource(category.label), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp))
            games.forEach { e -> GameCard(e, mode) { onOpen(GameCatalog.route(e.id, mode)) } }
        }
    }
}

@Composable
private fun GameCard(e: GameEntry, mode: PlayMode, onClick: () -> Unit) {
    InfoCard(Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(48.dp).clip(CircleShape).tile(e.tint.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
                Text(e.badge, color = e.tint, fontWeight = FontWeight.Bold, fontSize = if (e.badge.length > 2) 14.sp else 22.sp)
            }
            Column(Modifier.weight(1f)) {
                Text(stringResource(e.title), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text(stringResource(e.sub(mode)), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun GameRoute(id: String, mode: PlayMode, onBack: () -> Unit) {
    val e = GameCatalog.entry(id)
    if (e == null || !e.has(mode)) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val screen = when (mode) {
        PlayMode.SOLO -> e.soloScreen
        PlayMode.BOT -> e.botScreen
        PlayMode.MULTI -> null
    }
    when (screen) {
        "2048" -> Game2048Screen(onBack)
        "solitaire" -> SolitaireScreen(onBack)
        "sudoku" -> SudokuScreen(onBack)
        "chess" -> ChessScreen(onBack)
        "gomoku" -> GomokuScreen(onBack)
        "mines" -> MinesScreen(onBack)
        else -> NestRunner(e, mode, onBack)
    }
}
