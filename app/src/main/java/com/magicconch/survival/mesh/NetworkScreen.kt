package com.magicconch.survival.mesh

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.MeshOffPrompt
import com.magicconch.survival.ui.MeshUiActive
import com.magicconch.survival.ui.ToolTitle
import com.magicconch.survival.ui.rememberNow

internal data class NetworkPeer(
    val roomId: String?,
    val name: String?,
    val dbm: Int?,
    val fast: Boolean,
    val heardAt: Long,
)

/** Counts are hops queued by this phone, never inferred links between two other phones. */
internal data class NetworkSnapshot(
    val peers: List<NetworkPeer> = emptyList(),
    val relay: List<List<Long>> = emptyList(),
)

internal data class ReceiptSummary(val delivered: Int, val total: Int)

internal fun directReceipts(rooms: List<Room>, logs: Map<String, List<ChatMessage>>): ReceiptSummary {
    var delivered = 0
    var total = 0
    for (room in rooms) {
        if (room.kind != RoomKind.DM || room.device || room.closed) continue
        for (message in logs[room.id].orEmpty()) {
            if (!message.mine) continue
            total++
            if (message.status == MsgStatus.DELIVERED) delivered++
        }
    }
    return ReceiptSummary(delivered, total)
}

@Composable
fun NetworkScreen() {
    val mesh = LocalApp.current.mesh
    val status by mesh.status.collectAsStateWithLifecycle()
    val network by mesh.network.collectAsStateWithLifecycle()
    val rooms by mesh.rooms.collectAsStateWithLifecycle()
    val logs by mesh.messages.collectAsStateWithLifecycle()
    val receipts = remember(rooms, logs) { directReceipts(rooms.map { it.room }, logs) }
    val now = rememberNow(5_000L)
    MeshUiActive()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ToolTitle(stringResource(R.string.network_title))
        MeshOffPrompt(stringResource(R.string.ms_turn_on_first))
        InfoCard {
            Text(stringResource(R.string.ms_status_counts, status.links, status.relaying), fontWeight = FontWeight.SemiBold)
            status.problem?.let { Text(it) }
            if (network.peers.isNotEmpty()) {
                val me = stringResource(R.string.network_me)
                PeerDiagram(network.peers, me)
                network.peers.forEachIndexed { i, peer ->
                    val name = peer.name ?: stringResource(R.string.network_unknown)
                    val signal = peer.dbm?.let { "$it dBm" } ?: "—"
                    val mode = if (peer.fast) "1M+" else "Coded"
                    val age = ((now - peer.heardAt) / 1000).coerceAtLeast(0)
                    Text("${i + 1} · $name", fontWeight = FontWeight.Medium)
                    Text("$signal · $mode · " + stringResource(R.string.network_seen, age),
                        style = MaterialTheme.typography.bodySmall)
                }
                if (network.relay.any { row -> row.any { it > 0 } }) {
                    Text(stringResource(R.string.network_relay), fontWeight = FontWeight.SemiBold)
                    network.relay.forEachIndexed { from, row ->
                        row.forEachIndexed { to, packets ->
                            if (packets > 0) Text("${from + 1} → $me → ${to + 1}  ·  $packets")
                        }
                    }
                }
            }
        }
        InfoCard {
            Text(stringResource(R.string.network_receipts), fontWeight = FontWeight.SemiBold)
            val rate = if (receipts.total == 0) "—" else "${receipts.delivered * 100L / receipts.total}%"
            Text("$rate  ·  ${receipts.delivered} / ${receipts.total}")
        }
    }
}

@Composable
private fun PeerDiagram(peers: List<NetworkPeer>, me: String) {
    val colors = MaterialTheme.colorScheme
    val branches = peers.map { if (it.roomId != null) colors.primary else colors.outline }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(me, Modifier.padding(6.dp), style = MaterialTheme.typography.labelLarge)
        Canvas(Modifier.fillMaxWidth().height(40.dp)) {
            val origin = Offset(center.x, 0f)
            branches.forEachIndexed { i, color ->
                drawLine(color, origin, Offset(size.width * (i + 0.5f) / peers.size, size.height), 2.dp.toPx())
            }
        }
        Row(Modifier.fillMaxWidth()) {
            peers.forEachIndexed { i, peer ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    val verified = peer.roomId != null
                    Text((i + 1).toString(),
                        Modifier.background(if (verified) colors.primaryContainer else colors.surfaceVariant, CircleShape).padding(9.dp),
                        color = if (verified) colors.onPrimaryContainer else colors.onSurfaceVariant)
                }
            }
        }
    }
}
