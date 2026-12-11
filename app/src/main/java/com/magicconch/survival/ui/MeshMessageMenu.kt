package com.magicconch.survival.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import com.magicconch.survival.ui.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.location.Geo
import com.magicconch.survival.location.WaypointTypes
import com.magicconch.survival.mesh.ChatMessage
import com.magicconch.survival.mesh.MeshEngine
import com.magicconch.survival.mesh.MessageKind
import com.magicconch.survival.mesh.Room
import com.magicconch.survival.mesh.RoomKind
import com.magicconch.survival.mesh.fingerprintOf
import com.magicconch.survival.mesh.unhex
import java.text.DateFormat
import java.util.Date

private enum class MenuStage { MENU, FORWARD, DELETE, INFO }

/** 메시지로 복사할 글. 위치는 좌표, 장소는 이름과 좌표, 사진은 설명. 복사할 것이 없으면 null. */
private fun copyableText(m: ChatMessage, coordDms: Boolean): String? {
    val coords = if (m.lat != null && m.lon != null) Geo.formatCoord(m.lat, m.lon, coordDms) else null
    val text = when (m.kind) {
        MessageKind.PLACE -> listOfNotNull(m.text.substringAfter('\n', m.text).ifBlank { null }, coords).joinToString("\n")
        MessageKind.ROUTE, MessageKind.IMAGE -> m.text
        MessageKind.VOICE -> "" // 길이 표시뿐이라 복사할 글이 없다.
        else -> listOfNotNull(com.magicconch.survival.game.nest.Invite.strip(m.text).ifBlank { null }, coords).joinToString("\n")
    }
    return text.ifBlank { null }
}

private fun forwardable(m: ChatMessage) = when (m.kind) {
    MessageKind.TEXT -> m.text.isNotBlank()
    MessageKind.LOCATION, MessageKind.PLACE -> m.lat != null && m.lon != null
    MessageKind.ROUTE -> m.data != null
    else -> false // 사진은 1M 링크 상태를 확인하는 전용 흐름이 있어 여기서 다시 보내지 않는다. SOS 는 SOS 방에서만 간다.
}

/**
 * 메시지를 꾹 눌렀을 때 뜨는 팝업과 그 하위 대화상자(전달 · 삭제 확인 · 정보).
 * 복사 · 공유 · 지도에 저장 · 사진 저장 · 전달 · 이 기기에서 삭제 · 정보를 담는다.
 */
@Composable
fun MessageActionHost(room: Room, message: ChatMessage, onDismiss: () -> Unit) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    var stage by remember { mutableStateOf(MenuStage.MENU) }
    val rooms by app.mesh.rooms.collectAsStateWithLifecycle()
    val status by app.mesh.status.collectAsStateWithLifecycle()
    val coordDms = app.prefs.coordDms
    val copyText = remember(message.id) { copyableText(message, coordDms) }
    // 사진인지 보려고 다시 그릴 때마다 전체 비트맵을 풀지 않는다.
    val isPhoto = remember(message.id, message.kind, message.data) { message.kind == MessageKind.IMAGE && decodeReceivedImage(message.data) != null }
    val canSavePoint = message.lat != null && message.lon != null && message.kind != MessageKind.ROUTE && message.kind != MessageKind.IMAGE
    val savedToast = stringResource(R.string.ms_toast_waypoint_saved)
    val photoSavedToast = stringResource(R.string.ms_viewer_saved)
    val photoFailedToast = stringResource(R.string.ms_viewer_save_failed)
    val forwardedToast = stringResource(R.string.ms_forward_sent)
    val copyLabel = stringResource(R.string.ms_channel_message)
    val placeDefaultName = stringResource(R.string.ms_place_default_name)

    when (stage) {
        MenuStage.MENU -> Dialog(onDismissRequest = onDismiss) {
            Surface(shape = RoundedCornerShape(18.dp), tonalElevation = 6.dp, color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    val preview = copyText ?: stringResource(R.string.ms_preview_photo)
                    Text(
                        preview, Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    if (copyText != null) {
                        MenuRow(stringResource(R.string.ms_menu_copy)) {
                            ctx.copyText(copyLabel, copyText)
                            onDismiss()
                        }
                        MenuRow(stringResource(R.string.hm_share)) {
                            ctx.shareText(copyText)
                            onDismiss()
                        }
                    }
                    if (isPhoto) {
                        MenuRow(stringResource(R.string.ms_viewer_save)) {
                            ctx.toast(if (saveImageToGallery(ctx, message)) photoSavedToast else photoFailedToast)
                            onDismiss()
                        }
                        MenuRow(stringResource(R.string.hm_share)) {
                            shareImage(ctx, message)
                            onDismiss()
                        }
                    }
                    if (canSavePoint) {
                        MenuRow(stringResource(R.string.ms_save_to_map)) {
                            val lat = message.lat!!
                            val lon = message.lon!!
                            if (message.kind == MessageKind.PLACE) {
                                val type = message.text.substringBefore('\n')
                                val name = message.text.substringAfter('\n', "").ifBlank { placeDefaultName }
                                app.waypoints.add(name, lat, lon, 0.0, if (type in WaypointTypes.all) type else "기본")
                            } else {
                                app.waypoints.add(message.senderNick, lat, lon, 0.0, if (message.kind == MessageKind.SOS) "구조·도움" else "기본")
                            }
                            ctx.toast(savedToast)
                            onDismiss()
                        }
                    }
                    if (forwardable(message)) MenuRow(stringResource(R.string.ms_menu_forward)) { stage = MenuStage.FORWARD }
                    MenuRow(stringResource(R.string.ms_menu_info)) { stage = MenuStage.INFO }
                    MenuRow(stringResource(R.string.ms_menu_delete), danger = true) { stage = MenuStage.DELETE }
                }
            }
        }

        MenuStage.FORWARD -> {
            val targets = rooms.map { it.room }.filter { it.id != room.id && it.kind != RoomKind.SOS && !it.closed && !it.isInternal }
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text(stringResource(R.string.ms_forward_title)) },
                text = {
                    if (targets.isEmpty()) Text(stringResource(R.string.ms_forward_empty))
                    else LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(targets, key = { it.id }) { target ->
                            Text(
                                target.name,
                                Modifier.fillMaxWidth()
                                    .tile(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
                                    .clickable {
                                        forward(app, message, target.id)
                                        ctx.toast(forwardedToast)
                                        onDismiss()
                                    }
                                    .padding(12.dp),
                                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                confirmButton = {},
                dismissButton = { TextButton(onClick = { stage = MenuStage.MENU }) { Text(stringResource(R.string.common_back)) } },
            )
        }

        MenuStage.DELETE -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.ms_delete_msg_title)) },
            text = { Text(stringResource(R.string.ms_delete_msg_body)) },
            confirmButton = {
                TextButton(onClick = {
                    app.mesh.deleteMessage(room.id, message.id)
                    onDismiss()
                }) { Text(stringResource(R.string.common_delete), color = Sos) }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
        )

        MenuStage.INFO -> {
            val time = remember(message.timestamp) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM).format(Date(message.timestamp)) }
            val fingerprint = remember(message.senderPub) { fingerprintOf(message.senderPub.unhex()) }
            val state = if (message.mine) statusLabel(message.status, room) else stringResource(R.string.ms_status_received)
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text(stringResource(R.string.ms_menu_info)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.ms_info_sender, if (message.mine) status.nick.ifBlank { message.senderNick } else message.senderNick))
                        Text(stringResource(R.string.ms_info_id, fingerprint), fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                        Text(stringResource(R.string.ms_info_time, time))
                        if (state.isNotBlank()) Text(stringResource(R.string.ms_info_status, state))
                    }
                },
                confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ms_close)) } },
            )
        }
    }
}

@Composable
private fun MenuRow(label: String, danger: Boolean = false, onClick: () -> Unit) {
    Text(
        label,
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
        fontSize = 16.sp, color = if (danger) Sos else MaterialTheme.colorScheme.onSurface,
    )
}

/** 다른 방으로 같은 내용을 새 메시지로 보낸다(원래 메시지와 이어지지 않는다). */
private fun forward(app: com.magicconch.survival.SurvivalApp, m: ChatMessage, targetRoomId: String) {
    when (m.kind) {
        MessageKind.TEXT -> app.mesh.sendText(targetRoomId, m.text)
        MessageKind.LOCATION -> app.mesh.sendLocation(targetRoomId, m.lat!!, m.lon!!)
        MessageKind.PLACE -> app.mesh.sendPlace(
            targetRoomId, m.text.substringAfter('\n', ""), m.text.substringBefore('\n'), m.lat!!, m.lon!!,
        )
        MessageKind.ROUTE -> m.data?.let { MeshEngine.decodeRouteBody(it) }?.let { (name, points) -> app.mesh.sendRoute(targetRoomId, name, points) }
    }
}
