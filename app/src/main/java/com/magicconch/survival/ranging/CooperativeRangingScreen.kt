package com.magicconch.survival.ranging

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.ui.Button
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.LocalNav
import com.magicconch.survival.ui.OutlinedButton
import com.magicconch.survival.ui.ToolTitle

@Composable
internal fun elapsedTick(): State<Long> = produceState(SystemClock.elapsedRealtime()) {
    while (true) {
        value = SystemClock.elapsedRealtime()
        kotlinx.coroutines.delay(1_000L)
    }
}

@Composable
fun CooperativeRangingScreen() {
    val radar = LocalApp.current.radar
    val session by radar.session.collectAsStateWithLifecycle()
    val nav = LocalNav.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ToolTitle(stringResource(R.string.acdist_title))
        val active = session
        val peers = active?.peers.orEmpty().filter { it.status == RadarPeerStatus.ACTIVE }
        if (active == null || peers.isEmpty()) {
            Text(stringResource(R.string.acdist_setup))
            Button(onClick = { nav("tool/radar") }) { Text(stringResource(R.string.rg_radar_title)) }
        } else {
            var selected by remember(active.sessionId) { mutableStateOf(peers.first().roomId) }
            val peer = peers.find { it.roomId == selected } ?: peers.first()
            if (peers.size > 1) peers.forEach { other ->
                OutlinedButton(onClick = { selected = other.roomId }) { Text(other.name) }
            }
            val ranges = remember(active.sessionId) { mutableStateMapOf<String, Pair<Double, Long>>() }
            key(active.sessionId) { RelativeWalkCard(radar, active, ranges) }
            key(active.sessionId, peer.roomId) {
                InfoCard {
                    Text(peer.name)
                    val guidance = peer.guidance
                    guidance.uwb?.let { reading ->
                        Text(stringResource(R.string.acdist_uwb, reading.distanceM.toDouble()))
                        reading.azimuthDeg?.takeIf { it.isFinite() && it in -180f..180f }?.let { angle ->
                            Text(stringResource(R.string.walk_uwb_angle, angle))
                        }
                    }
                    guidance.gpsDistanceM?.let {
                        Text(stringResource(
                            R.string.acdist_gps, it, guidance.errorRadiusM?.toDouble() ?: 0.0, guidance.fixAgeMin ?: 0,
                        ))
                    }
                }
                if (android.os.Build.VERSION.SDK_INT >= 36) {
                    RadioRangingCard(radar, active, peer.roomId) { ranges[peer.roomId] = it to SystemClock.elapsedRealtime() }
                }
            }
        }
    }
}
