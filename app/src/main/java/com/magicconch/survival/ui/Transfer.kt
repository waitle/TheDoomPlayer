package com.magicconch.survival.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import com.magicconch.survival.ui.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.magicconch.survival.ui.OutlinedButton
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.transfer.TransferCode
import com.magicconch.survival.transfer.TransferFailure
import com.magicconch.survival.transfer.TransferItem
import com.magicconch.survival.transfer.TransferManager
import com.magicconch.survival.transfer.TransferManager.Offer
import com.magicconch.survival.transfer.TransferManager.State
import com.magicconch.survival.transfer.MapSync

/** Android 12 이하의 Wi-Fi Direct 는 위치 권한을, 13 이상은 근처 Wi-Fi 기기 권한을 요구한다. 알림 권한은 없어도 전송된다. */
private fun requiredPermissions(): List<String> =
    if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.NEARBY_WIFI_DEVICES)
    else listOf(Manifest.permission.ACCESS_FINE_LOCATION)

private fun missing(ctx: Context) = requiredPermissions()
    .filter { ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED }

@Composable
fun TransferScreen(onBack: () -> Unit) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val transfer = app.transfer
    val state by transfer.state.collectAsStateWithLifecycle()
    val permissionText = stringResource(R.string.tf_perm_needed)

    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (missing(ctx).isEmpty()) pending?.invoke() else ctx.toast(permissionText)
        pending = null
    }
    fun withPermissions(action: () -> Unit) {
        if (missing(ctx).isEmpty()) { action(); return }
        pending = action
        // Android 12 이상은 정밀 위치만 요청하면 시스템이 창을 띄우지 않고 무시한다.
        val extra = if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else listOf(Manifest.permission.ACCESS_COARSE_LOCATION)
        launcher.launch((requiredPermissions() + extra).toTypedArray())
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) }
            Text(stringResource(R.string.tf_title), fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (val s = state) {
                is State.Idle -> IdleContent(transfer, ::withPermissions)
                is State.Hosting -> HostingContent(s, transfer)
                State.Joining, State.Reconnecting -> InfoCard {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        BusyIndicator(Modifier.padding(4.dp))
                        Text(stringResource(if (s == State.Reconnecting) R.string.tf_resume_reconnecting else R.string.tf_joining), Modifier.weight(1f))
                    }
                    OutlinedButton(onClick = { transfer.stop() }) { Text(stringResource(R.string.tf_stop)) }
                }
                is State.Choosing -> ChoosingContent(s, transfer)
                is State.Receiving -> InfoCard {
                    Text(stringResource(R.string.tf_receiving, s.index + 1, s.count, s.title), fontWeight = FontWeight.SemiBold)
                    if (s.reconnecting) Text(stringResource(R.string.tf_resume_reconnecting), fontSize = 13.sp)
                    LinearProgressIndicator(
                        progress = { if (s.total > 0) (s.done.toFloat() / s.total).coerceIn(0f, 1f) else 0f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(stringResource(R.string.tf_progress, formatBytes(s.done), formatBytes(s.total), formatBytes(s.bytesPerSecond)), fontSize = 13.sp)
                    OutlinedButton(onClick = { transfer.stop() }) { Text(stringResource(R.string.tf_stop)) }
                }
                is State.Done -> InfoCard {
                    Text(stringResource(R.string.tf_done), color = Moss, fontWeight = FontWeight.SemiBold)
                    s.titles.forEach { Text("• $it", fontSize = 14.sp) }
                    Button(onClick = { transfer.dismiss() }) { Text(stringResource(R.string.common_ok)) }
                }
                is State.Failed -> InfoCard {
                    Text(failureText(s.reason), color = Sos)
                    Button(onClick = { transfer.dismiss() }) { Text(stringResource(R.string.common_ok)) }
                }
            }
        }
    }
}

@Composable
private fun IdleContent(transfer: TransferManager, withPermissions: (() -> Unit) -> Unit) {
    var code by remember { mutableStateOf("") }
    var fast by remember { mutableStateOf(true) }
    var mapsOnly by remember { mutableStateOf(false) }
    val shareable = remember { transfer.shareable() }
    val available = shareable.filter {
        it.item.kind == TransferItem.Kind.MAP || !mapsOnly && it.item.kind == TransferItem.Kind.MODEL
    }
    var leftover by remember { mutableStateOf(transfer.leftoverBytes()) }

    SectionTitle(stringResource(R.string.tf_send))
    InfoCard {
        if (shareable.isEmpty()) {
            Text(stringResource(R.string.tf_nothing), fontSize = 13.sp)
        } else {
            Text(
                stringResource(
                    if (mapsOnly) R.string.tf_send_maps_note else R.string.tf_send_note,
                    available.size, formatBytes(available.sumOf { it.item.bytes }),
                ),
                fontSize = 13.sp,
            )
            Row(
                Modifier.fillMaxWidth().toggleable(
                    value = mapsOnly, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = { mapsOnly = it },
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.tf_maps_only), Modifier.weight(1f), fontSize = 15.sp)
                Switch(checked = mapsOnly, onCheckedChange = null)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.tf_fast), fontSize = 15.sp)
                }
                Switch(checked = fast, onCheckedChange = { fast = it })
            }
            Button(enabled = available.isNotEmpty(), onClick = { withPermissions { transfer.startSending(fast, mapsOnly) } }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.tf_send))
            }
        }
    }

    SectionTitle(stringResource(R.string.tf_receive))
    InfoCard {
        OutlinedTextField(
            value = code,
            onValueChange = { code = TransferCode.normalize(it) },
            singleLine = true,
            label = { Text(stringResource(R.string.tf_code_label)) },
            // 한글 키보드로 치면 글자가 필터에 걸려 입력되지 않는 것처럼 보이므로 영문 키보드를 띄운다.
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                autoCorrectEnabled = false,
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Ascii,
            ),
            textStyle = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            enabled = TransferCode.isValid(code),
            onClick = { withPermissions { transfer.startReceiving(code) } },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.tf_receive)) }
        OutlinedButton(
            enabled = TransferCode.isValid(code),
            onClick = { withPermissions { transfer.startReceiving(code, missingMapsOnly = true) } },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.tf_sync_missing)) }
    }

    if (leftover > 0) {
        TextButton(onClick = { transfer.deleteLeftovers(); leftover = transfer.leftoverBytes() }) {
            Text(stringResource(R.string.tf_delete_partial, formatBytes(leftover)))
        }
    }

    TrustedMapSettings(transfer, withPermissions)
    // 받는 휴대폰에 이 앱이 아직 없을 때.
    SwarmTransferScreen()
    com.magicconch.survival.share.ShareAppSection()
}

@Composable
private fun TrustedMapSettings(transfer: TransferManager, withPermissions: (() -> Unit) -> Unit) {
    val mesh = LocalApp.current.mesh
    val rooms by mesh.rooms.collectAsStateWithLifecycle()
    val devices by mesh.deviceRooms.collectAsStateWithLifecycle()
    val trusted by transfer.trustedMaps.collectAsStateWithLifecycle()
    val peers = (rooms.map { it.room } + devices).filter { MapSync.token(it) != null }
    SectionTitle(stringResource(R.string.tf_auto_maps))
    InfoCard {
        Text(stringResource(R.string.tf_auto_maps_hint), fontSize = 13.sp)
        if (peers.isEmpty()) {
            val nav = LocalNav.current
            TextButton(onClick = { nav("tool/mesh") }) { Text(stringResource(R.string.tool_mesh)) }
        }
        peers.forEach { room ->
            val checked = MapSync.token(room)?.let { it in trusted } == true
            Row(
                Modifier.fillMaxWidth().toggleable(checked, role = androidx.compose.ui.semantics.Role.Switch) { enable ->
                    if (enable) withPermissions { transfer.approveMaps(room, true) }
                    else transfer.approveMaps(room, false)
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(room.displayName, Modifier.weight(1f))
                Switch(checked, onCheckedChange = null)
            }
        }
    }
}

@Composable
private fun HostingContent(s: State.Hosting, transfer: TransferManager) {
    InfoCard {
        if (!s.ready) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BusyIndicator(Modifier.padding(4.dp))
                Text(stringResource(R.string.tf_starting), Modifier.weight(1f))
            }
        } else if (s.code.isEmpty()) {
            Text(stringResource(R.string.tf_auto_maps))
            Text(stringResource(R.string.tf_clients, s.connections, formatBytes(s.sent)), fontSize = 13.sp)
        } else {
            Text(stringResource(R.string.tf_show_code), fontSize = 14.sp)
            Text(
                TransferCode.display(s.code), Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                fontSize = 38.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
            )
            Text(stringResource(R.string.tf_clients, s.connections, formatBytes(s.sent)), fontSize = 13.sp)
        }
        OutlinedButton(onClick = { transfer.stop() }) { Text(stringResource(R.string.tf_stop)) }
    }
    SectionTitle(stringResource(R.string.tf_sharing))
    InfoCard { s.items.forEach { Text("• $it", fontSize = 14.sp) } }
}

@Composable
private fun ChoosingContent(s: State.Choosing, transfer: TransferManager) {
    var selected by remember(s.offers, s.missingMapsOnly) {
        mutableStateOf(if (s.missingMapsOnly) s.offers.toSet() else emptySet())
    }
    var withHills by remember { mutableStateOf(true) }
    var withRouting by remember { mutableStateOf(false) }
    // 이웃 지역과 겹치는 데이터는 한 번만 받는다.
    val base = selected.filter { !s.missingMapsOnly || it.status == Offer.Status.NEW }
    val hills = base.flatMap { it.hills }.distinct()
    val routes = selected.flatMap { it.routing }.distinct()
    val hillsBytes = hills.sumOf(transfer::remainingBytes)
    val routingBytes = routes.sumOf(transfer::remainingBytes)
    val need = base.sumOf { it.item.bytes - it.partial } + (if (withHills) hillsBytes else 0L) +
        (if (withRouting) routingBytes else 0L)
    InfoCard {
        Text(stringResource(if (s.missingMapsOnly) R.string.tf_sync_missing else R.string.tf_choose), fontWeight = FontWeight.SemiBold)
        if (s.offers.isEmpty()) {
            Text(stringResource(if (s.missingMapsOnly) R.string.tf_sync_none else R.string.tf_none_offered), fontSize = 13.sp)
        } else if (s.missingMapsOnly) {
            Text(stringResource(R.string.tf_sync_missing_note), fontSize = 13.sp)
        }
        s.offers.forEach { offer ->
            val isBusy = offer.status == Offer.Status.BUSY
            Row(
                Modifier.fillMaxWidth().toggleable(
                    value = offer in selected, enabled = !isBusy, role = androidx.compose.ui.semantics.Role.Checkbox,
                    onValueChange = { on -> selected = if (on) selected + offer else selected - offer },
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = offer in selected, enabled = !isBusy, onCheckedChange = null)
                Column(Modifier.weight(1f)) {
                    Text(offer.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(
                        formatBytes(offer.item.bytes) + when (offer.status) {
                            Offer.Status.NEW -> ""
                            Offer.Status.HAVE -> stringResource(R.string.tf_have)
                            Offer.Status.OTHER_VERSION -> stringResource(R.string.tf_other_version)
                            Offer.Status.BUSY -> stringResource(R.string.tf_busy)
                        } + (if (offer.partial > 0) stringResource(R.string.tf_resume, formatBytes(offer.partial)) else ""),
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (offer.routing.isNotEmpty()) {
                        Text(
                            stringResource(R.string.rt_data, formatBytes(offer.routing.sumOf(transfer::remainingBytes))),
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (offer.lowRam) Text(stringResource(R.string.tf_low_ram), fontSize = 12.sp, color = Amber)
                }
            }
        }
        if (hillsBytes > 0) {
            Row(
                Modifier.fillMaxWidth().toggleable(value = withHills, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = { withHills = it }),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.tf_with_hills, formatBytes(hillsBytes)), Modifier.weight(1f), fontSize = 14.sp)
                Switch(checked = withHills, onCheckedChange = null)
            }
        }
        if (routes.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().toggleable(
                    value = withRouting, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = { withRouting = it },
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.rt_data, formatBytes(routingBytes)), Modifier.weight(1f), fontSize = 14.sp)
                Switch(checked = withRouting, onCheckedChange = null)
            }
        }
        Text(stringResource(R.string.tf_selected, formatBytes(need), formatBytes(s.freeBytes)), fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = base.isNotEmpty() || withRouting && routes.isNotEmpty(),
                onClick = { transfer.choose(s.offers.filter { it in selected }, withHills, withRouting) },
            ) {
                Text(stringResource(R.string.tf_start))
            }
            OutlinedButton(onClick = { transfer.stop() }) { Text(stringResource(R.string.tf_stop)) }
        }
    }
}

@Composable
private fun failureText(reason: TransferFailure.Reason): String = stringResource(
    when (reason) {
        TransferFailure.Reason.WIFI_OFF -> R.string.tf_fail_wifi_off
        TransferFailure.Reason.LOCATION_OFF -> R.string.tf_fail_location
        TransferFailure.Reason.UNSUPPORTED -> R.string.tf_fail_unsupported
        TransferFailure.Reason.GROUP_FAILED -> R.string.tf_fail_group
        TransferFailure.Reason.NOT_FOUND -> R.string.tf_fail_not_found
        TransferFailure.Reason.LOST -> R.string.tf_fail_lost
        TransferFailure.Reason.BAD_DATA -> R.string.tf_fail_data
        TransferFailure.Reason.NO_SPACE -> R.string.tf_fail_no_space
        TransferFailure.Reason.INSTALL -> R.string.tf_fail_install
        TransferFailure.Reason.SOURCE_CHANGED -> R.string.tf_fail_source
    },
)
