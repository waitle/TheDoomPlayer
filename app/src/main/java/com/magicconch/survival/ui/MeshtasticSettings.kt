package com.magicconch.survival.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.mesh.MeshtasticNodes

/**
 * Meshtastic(LoRa) 연동 설정(베타). 켜면 노드 페어링과 노드·앱 쪽 설정을 보여 준다.
 * 지금은 노드를 찾고 페어링하고 연결을 확인하는 데까지만 동작하고, 메시지 송수신은 아직 없다.
 */
@Composable
internal fun MeshtasticPage(onBack: () -> Unit) {
    val app = LocalApp.current
    val prefs = app.prefs
    val ctx = LocalContext.current
    val res = LocalResources.current
    val nodes = app.meshtastic
    var enabled by remember { mutableStateOf(prefs.meshtasticEnabled) }
    var address by remember { mutableStateOf(prefs.meshtasticAddress) }

    LaunchedEffect(Unit) { nodes.refresh() }
    DisposableEffect(Unit) { onDispose { nodes.stopScan() } }

    // 찾기를 누르면 권한부터 받고, 받았으면 바로 찾는다.
    val startScan: () -> Unit = { nodes.startScan()?.let { ctx.toast(res.getString(it)) } }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (requiredMeshGranted(ctx)) startScan() else ctx.toast(res.getString(R.string.mt_err_permission))
    }
    val scan: () -> Unit = { if (requiredMeshGranted(ctx)) startScan() else permLauncher.launch(meshPermissions()) }

    ScrollPage(stringResource(R.string.mt_title), onBack) {
        SettingGroup {
            Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.mt_title), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                SettingTag(stringResource(R.string.mt_beta))
            }
            Text(stringResource(R.string.mt_intro), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SettingSwitchRow(stringResource(R.string.mt_enable), enabled) {
                enabled = it
                prefs.meshtasticEnabled = it
                if (!it) nodes.stopScan()
            }
        }
        if (enabled) {
            if (address.isEmpty()) NodeFinder(nodes, scan) { node -> nodes.pair(node); address = node.address }
            else PairedNode(nodes, prefs.meshtasticName, address, onForget = { nodes.forget(); address = "" }, onRescan = { nodes.forget(); address = ""; scan() })
            NodeSetupGuide()
            AppSideSettings()
        }
    }
}

@Composable
private fun NodeFinder(nodes: MeshtasticNodes, onScan: () -> Unit, onPick: (MeshtasticNodes.Found) -> Unit) {
    val found by nodes.found.collectAsStateWithLifecycle()
    val scanning by nodes.scanning.collectAsStateWithLifecycle()
    SettingGroup(stringResource(R.string.mt_sec_node)) {
        Text(stringResource(R.string.mt_pair_hint), Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onScan, enabled = !scanning, modifier = Modifier.weight(1f)) {
                if (scanning) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Icon(Icons.Default.Search, null, Modifier.size(18.dp))
                Text(stringResource(if (scanning) R.string.mt_scanning else R.string.mt_scan), Modifier.padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        found.forEach { node ->
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().clickable { onPick(node) }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Bluetooth, null, Modifier.padding(end = 14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.weight(1f)) {
                    Text(node.name, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        node.address + " · " + stringResource(R.string.mt_rssi, node.rssi) + if (node.bonded) " · " + stringResource(R.string.mt_bonded) else "",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(stringResource(R.string.mt_pair), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
            }
        }
        if (scanning && found.isEmpty()) Text(stringResource(R.string.mt_scan_empty), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PairedNode(nodes: MeshtasticNodes, name: String, address: String, onForget: () -> Unit, onRescan: () -> Unit) {
    val bond by nodes.bond.collectAsStateWithLifecycle()
    val check by nodes.check.collectAsStateWithLifecycle()
    SettingGroup(stringResource(R.string.mt_sec_node)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Bluetooth, null, Modifier.padding(end = 14.dp), tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(name.ifBlank { address }, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    address + " · " + stringResource(
                        when (bond) {
                            MeshtasticNodes.Bond.BONDED -> R.string.mt_bonded
                            MeshtasticNodes.Bond.BONDING -> R.string.mt_bonding
                            MeshtasticNodes.Bond.NONE -> R.string.mt_not_bonded
                        },
                    ),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val c = check
        if (c !is MeshtasticNodes.Check.Idle) Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            when (c) {
                MeshtasticNodes.Check.Running -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                is MeshtasticNodes.Check.Ok -> Icon(Icons.Default.CheckCircle, null, Modifier.size(16.dp), tint = Moss)
                is MeshtasticNodes.Check.Failed -> Icon(Icons.Default.WarningAmber, null, Modifier.size(16.dp), tint = Amber)
                MeshtasticNodes.Check.Idle -> Unit
            }
            Text(
                when (c) {
                    MeshtasticNodes.Check.Running -> stringResource(R.string.mt_checking)
                    is MeshtasticNodes.Check.Ok -> stringResource(R.string.mt_check_ok, c.mtu)
                    is MeshtasticNodes.Check.Failed -> stringResource(c.reason)
                    MeshtasticNodes.Check.Idle -> ""
                },
                Modifier.padding(start = 8.dp), fontSize = 13.sp,
            )
        }
        if (bond == MeshtasticNodes.Bond.NONE) Text(stringResource(R.string.mt_bond_hint), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp), fontSize = 12.sp, color = Amber)
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { nodes.test() }, enabled = check != MeshtasticNodes.Check.Running, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.mt_check), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(onClick = onRescan, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.mt_change), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        SettingNavRow(stringResource(R.string.mt_forget), chevron = false, onClick = onForget)
    }
}

/** 노드 쪽에서 맞춰 둬야 하는 값. 지금은 앱이 노드 설정을 바꾸지 못하므로 안내만 한다. */
@Composable
private fun NodeSetupGuide() {
    SettingGroup(stringResource(R.string.mt_sec_node_setup)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(R.string.mt_guide_region, R.string.mt_guide_channel, R.string.mt_guide_single, R.string.mt_guide_pin).forEach {
                Text("• " + stringResource(it), fontSize = 13.sp)
            }
        }
    }
}

/** 앱 쪽 설정. LoRa 송수신이 들어오면 이 값을 따른다. */
@Composable
private fun AppSideSettings() {
    val prefs = LocalApp.current.prefs
    var channel by remember { mutableFloatStateOf(prefs.meshtasticChannel.toFloat()) }
    var dm by remember { mutableStateOf(prefs.meshtasticDm) }
    var group by remember { mutableStateOf(prefs.meshtasticGroup) }
    var public by remember { mutableStateOf(prefs.meshtasticPublic) }
    var sos by remember { mutableStateOf(prefs.meshtasticSos) }
    SettingGroup(stringResource(R.string.mt_sec_app)) {
        SettingSlider(
            title = stringResource(R.string.mt_channel),
            valueText = channel.toInt().toString(),
            value = channel,
            range = 0f..7f,
            steps = 6,
            onChange = { channel = it },
            onFinished = { prefs.meshtasticChannel = channel.toInt() },
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text(stringResource(R.string.mt_send_kinds), Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        SettingSwitchRow(stringResource(R.string.mt_kind_dm), dm) { dm = it; prefs.meshtasticDm = it }
        SettingSwitchRow(stringResource(R.string.mt_kind_group), group) { group = it; prefs.meshtasticGroup = it }
        SettingSwitchRow(stringResource(R.string.mt_kind_public), public, value = stringResource(R.string.mt_kind_public_hint)) { public = it; prefs.meshtasticPublic = it }
        SettingSwitchRow(stringResource(R.string.mt_kind_sos), sos) { sos = it; prefs.meshtasticSos = it }
        Text(stringResource(R.string.mt_pending_note), Modifier.padding(16.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
