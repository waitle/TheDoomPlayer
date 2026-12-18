package com.magicconch.survival.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.MediaCodecList
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.heifwriter.HeifWriter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.heightIn
import com.magicconch.survival.ui.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import com.magicconch.survival.ui.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.location.Geo
import com.magicconch.survival.location.TrackPoint
import com.magicconch.survival.location.WaypointTypes
import com.magicconch.survival.mesh.ChatMessage
import com.magicconch.survival.mesh.MeshEngine
import com.magicconch.survival.mesh.MessageKind
import com.magicconch.survival.mesh.PhotoFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

/** 사진 전송 모드. 해상도와 포맷이 모드마다 고정이다. */
enum class PhotoMode(val format: Int, val longEdge: Int, @StringRes val titleRes: Int, val detail: String) {
    EFFICIENT(PhotoFormat.HEIC, 640, R.string.ms_photo_mode_efficient, "HEIC 640px"),
    COMPAT(PhotoFormat.WEBP, 480, R.string.ms_photo_mode_compat, "WebP 480px"),
}

class ShrunkPhoto(val bytes: ByteArray, val mode: PhotoMode, val width: Int, val height: Int)

/**
 * 사진을 [MeshEngine.MAX_PHOTO_BYTES] 이하로 줄인다. 모드의 해상도에서 가장 높은 품질부터 낮춰 가며 맞추고,
 * 최저 품질로도 크면 해상도를 조금씩 낮춘다. 결과는 조각으로 나뉘어 1M 링크로만 전달된다.
 */
object ImageShrinker {
    private val QUALITIES = intArrayOf(50, 40, 30, 20, 10, 0)
    private val SCALES = floatArrayOf(1f, 0.85f, 0.72f, 0.6f, 0.5f)

    /** HEIC는 기기의 HEVC 하드웨어 인코더가 있어야 만들 수 있다. 없으면 호환 모드만 쓴다. */
    fun heicSupported(): Boolean = runCatching {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
            info.isEncoder && !info.isSoftwareOnly && info.supportedTypes.any { it.equals("video/hevc", ignoreCase = true) }
        }
    }.getOrDefault(false)

    fun shrink(ctx: Context, uri: Uri, mode: PhotoMode): ShrunkPhoto? = runCatching {
        // ImageDecoder 는 EXIF 회전을 알아서 적용한다.
        val decoded = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = maxOf(info.size.width, info.size.height)
            if (longest > mode.longEdge) {
                val scale = mode.longEdge.toFloat() / longest
                decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
            }
        }
        for (scale in SCALES) {
            val bmp = if (scale == 1f) decoded else {
                Bitmap.createScaledBitmap(decoded, (decoded.width * scale).toInt().coerceAtLeast(2), (decoded.height * scale).toInt().coerceAtLeast(2), true)
            }
            for (q in QUALITIES) {
                val bytes = encode(ctx, bmp, mode, q) ?: if (mode == PhotoMode.EFFICIENT) return@runCatching null else continue
                if (bytes.size <= MeshEngine.MAX_PHOTO_BYTES) return@runCatching ShrunkPhoto(bytes, mode, bmp.width, bmp.height)
            }
        }
        null
    }.getOrNull()

    private fun encode(ctx: Context, bmp: Bitmap, mode: PhotoMode, quality: Int): ByteArray? = when (mode) {
        PhotoMode.COMPAT -> {
            val out = ByteArrayOutputStream()
            val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
            bmp.compress(format, quality, out)
            out.toByteArray()
        }
        PhotoMode.EFFICIENT -> encodeHeic(ctx, bmp, quality)
    }

    /** 인코더가 없거나 실패하면 null. HeifWriter 는 파일로만 쓸 수 있어 캐시 파일을 거친다. */
    private fun encodeHeic(ctx: Context, bmp: Bitmap, quality: Int): ByteArray? {
        val file = File.createTempFile("photo", ".heic", ctx.cacheDir)
        return try {
            HeifWriter.Builder(file.absolutePath, bmp.width, bmp.height, HeifWriter.INPUT_MODE_BITMAP)
                .setQuality(quality)
                .setMaxImages(1)
                .setPrimaryIndex(0)
                .build()
                .use { writer ->
                    writer.start()
                    writer.addBitmap(bmp)
                    writer.stop(HEIC_TIMEOUT_MS)
                }
            file.readBytes()
        } catch (_: Throwable) {
            null
        } finally {
            file.delete()
        }
    }

    private const val HEIC_TIMEOUT_MS = 15_000L
}

/** 첨부 패널에서 고른 항목. */
enum class AttachAction { PHOTO, PLACES, ROUTES }

private enum class AttachStep { WAIT, PLACES, ROUTES, PHOTO }

/** 채팅 "+" 패널에서 고른 항목의 흐름: 사진 · 저장한 장소 · 저장한 동선. */
@Composable
fun AttachFlow(roomId: String, action: AttachAction, onDismiss: () -> Unit) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    var step by remember {
        mutableStateOf(
            when (action) {
                AttachAction.PHOTO -> AttachStep.WAIT
                AttachAction.PLACES -> AttachStep.PLACES
                AttachAction.ROUTES -> AttachStep.ROUTES
            },
        )
    }
    var photo by remember { mutableStateOf<ShrunkPhoto?>(null) }
    var photoFailed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var pickedUri by remember { mutableStateOf<Uri?>(null) }
    // 같은 사진을 다시 골라도 다시 줄이도록 고를 때마다 올린다.
    var pickSeq by remember { mutableStateOf(0) }
    var caption by remember { mutableStateOf("") }
    val heicOk = remember { ImageShrinker.heicSupported() }
    var mode by remember { mutableStateOf(if (heicOk) PhotoMode.EFFICIENT else PhotoMode.COMPAT) }
    val meshStatus by app.mesh.status.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) {
            if (step == AttachStep.WAIT) onDismiss() // 고르지 않고 돌아오면 아무것도 하지 않은 것으로 닫는다.
            return@rememberLauncherForActivityResult
        }
        pickedUri = uri
        pickSeq++
        step = AttachStep.PHOTO
    }
    LaunchedEffect(Unit) { if (action == AttachAction.PHOTO) picker.launch("image/*") }
    LaunchedEffect(pickSeq, mode) {
        val u = pickedUri ?: return@LaunchedEffect
        photo = null
        photoFailed = false
        busy = true
        val result = withContext(Dispatchers.Default) { ImageShrinker.shrink(ctx, u, mode) }
        photo = result
        photoFailed = result == null
        busy = false
    }

    when (step) {
        AttachStep.WAIT -> Unit

        AttachStep.PLACES -> {
            val places by app.waypoints.items.collectAsStateWithLifecycle()
            val queueFailed = stringResource(R.string.ms_queue_failed)
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text(stringResource(R.string.ms_places_title)) },
                text = {
                    if (places.isEmpty()) Text(stringResource(R.string.ms_places_empty))
                    else LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(places.sortedByDescending { it.time }, key = { it.id }) { w ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .tile(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
                                    .clickable {
                                        app.mesh.sendPlace(roomId, w.name, w.type, w.lat, w.lon) { queued ->
                                            if (!queued) ctx.toast(queueFailed)
                                        }
                                        onDismiss()
                                    }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("${WaypointTypes.emoji(w.type)} ${w.name}", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
            )
        }

        AttachStep.ROUTES -> {
            val files = remember { app.tracks.saved() }
            val queueFailed = stringResource(R.string.ms_queue_failed)
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text(stringResource(R.string.ms_routes_title)) },
                text = {
                    if (files.isEmpty()) Text(stringResource(R.string.ms_routes_empty))
                    else LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(files, key = { it.name }) { f ->
                            val pts = remember(f.name, f.lastModified()) { app.tracks.readFile(f) }
                            Column(
                                Modifier.fillMaxWidth()
                                    .tile(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
                                    .clickable(enabled = pts.size >= 2) {
                                        app.mesh.sendRoute(roomId, f.nameWithoutExtension, pts.map { it.lat to it.lon }) { queued ->
                                            if (!queued) ctx.toast(queueFailed)
                                        }
                                        onDismiss()
                                    }
                                    .padding(12.dp),
                            ) {
                                Text("🧭 ${f.nameWithoutExtension}", fontWeight = FontWeight.Bold)
                                val routeDistance = Geo.formatDistance(routeLength(pts.map { it.lat to it.lon }))
                                Text(
                                    when {
                                        pts.size < 2 -> stringResource(R.string.ms_route_too_few)
                                        pts.size > MeshEngine.MAX_ROUTE_POINTS ->
                                            stringResource(R.string.ms_route_info_trimmed, pts.size, routeDistance, MeshEngine.MAX_ROUTE_POINTS)
                                        else -> stringResource(R.string.ms_route_info, pts.size, routeDistance)
                                    },
                                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
            )
        }

        AttachStep.PHOTO -> {
          val photoSending = stringResource(R.string.ms_toast_photo_sending)
          val photoFailedToast = stringResource(R.string.ms_toast_photo_failed)
          AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.ms_photo_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PhotoMode.entries.forEach { m ->
                            FilterChip(
                                selected = mode == m,
                                enabled = !sending && (m != PhotoMode.EFFICIENT || heicOk),
                                onClick = { mode = m },
                                label = { Text(stringResource(R.string.ms_photo_mode_label, stringResource(m.titleRes), m.detail), fontSize = 12.sp) },
                            )
                        }
                    }
                    if (!heicOk) {
                        Text(stringResource(R.string.ms_photo_no_heic), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val shrunk = photo
                    when {
                        busy -> Text(stringResource(R.string.ms_photo_shrinking))
                        shrunk != null -> {
                            val bytes = shrunk.bytes
                            val bmp = remember(bytes) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
                            if (bmp != null) {
                                Image(bmp.asImageBitmap(), stringResource(R.string.ms_photo_preview), Modifier.fillMaxWidth().heightIn(max = 220.dp), contentScale = ContentScale.Fit)
                            }
                            val parts = (bytes.size + MeshEngine.PHOTO_PART_BYTES - 1) / MeshEngine.PHOTO_PART_BYTES
                            Text(
                                stringResource(R.string.ms_photo_info, shrunk.width, shrunk.height, bytes.size / 1024.0, parts),
                                fontSize = 12.sp,
                            )
                            OutlinedTextField(caption, { caption = it }, label = { Text(stringResource(R.string.ms_photo_caption)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        }
                        photoFailed -> Text(
                            stringResource(if (mode == PhotoMode.EFFICIENT) R.string.ms_photo_fail_efficient else R.string.ms_photo_fail_compat),
                        )
                    }
                    if (meshStatus.fastLinks == 0) {
                        Text(
                            stringResource(R.string.ms_photo_no_fast),
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = photo != null && !busy && !sending && meshStatus.fastLinks > 0, onClick = {
                    val shrunk = photo ?: return@TextButton
                    sending = true
                    app.mesh.sendPhoto(roomId, caption, shrunk.bytes, shrunk.mode.format) { ok ->
                        sending = false
                        if (ok) {
                            ctx.toast(photoSending)
                            onDismiss()
                        } else {
                            ctx.toast(photoFailedToast)
                        }
                    }
                }) { Text(stringResource(R.string.ms_send)) }
            },
            dismissButton = { TextButton(onClick = { if (sending) Unit else picker.launch("image/*") }) { Text(stringResource(R.string.common_back)) } },
        )
        }
    }
}

fun routeLength(pts: List<Pair<Double, Double>>): Double =
    pts.zipWithNext().sumOf { (a, b) -> Geo.distance(a.first, a.second, b.first, b.second) }

/** 말풍선 안에 그려지는 장소·동선·사진 첨부 내용. 장소/동선은 받은 쪽이 내 지도에 저장할 수 있다. */
@Composable
fun AttachmentContent(
    message: ChatMessage,
    mineOrSaved: Boolean = message.mine,
    onOpenImage: (() -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    when (message.kind) {
        MessageKind.PLACE -> {
            val type = message.text.substringBefore('\n')
            val name = message.text.substringAfter('\n', "").ifBlank { stringResource(R.string.ms_place_default_name) }
            val placeSaved = stringResource(R.string.ms_toast_place_saved)
            Text("${WaypointTypes.emoji(type)} $name", fontWeight = FontWeight.Bold)
            if (message.lat != null && message.lon != null) {
                Text(Geo.formatCoord(message.lat, message.lon, app.prefs.coordDms), fontSize = 12.sp)
                if (!mineOrSaved) {
                    TextButton(onClick = {
                        app.waypoints.add(name, message.lat, message.lon, 0.0, if (type in WaypointTypes.all) type else "기본") // 저장되는 분류 값이므로 번역하지 않는다.
                        ctx.toast(placeSaved)
                    }) { Text(stringResource(R.string.ms_save_place), color = Amber) }
                }
            }
        }

        MessageKind.ROUTE -> {
            val route = remember(message.id) { message.data?.let { MeshEngine.decodeRouteBody(it) } }
            if (route == null) {
                Text(stringResource(R.string.ms_route_unreadable))
            } else {
                val (name, pts) = route
                val routeSaved = stringResource(R.string.ms_toast_route_saved)
                val routeSaveFailed = stringResource(R.string.ms_toast_route_save_failed)
                Text("🧭 $name", fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.ms_route_info, pts.size, Geo.formatDistance(routeLength(pts))), fontSize = 12.sp)
                RoutePreview(pts)
                if (!mineOrSaved) {
                    TextButton(onClick = {
                        val now = System.currentTimeMillis()
                        val saved: File? = app.tracks.saveRoute(name, pts.map { TrackPoint(it.first, it.second, 0.0, now) })
                        ctx.toast(if (saved != null) routeSaved else routeSaveFailed)
                    }) { Text(stringResource(R.string.ms_save_route), color = Amber) }
                }
            }
        }

        MessageKind.IMAGE -> {
            val image = remember(message.id) { decodeReceivedImage(message.data)?.asImageBitmap() }
            if (image != null) {
                Image(
                    image, stringResource(R.string.ms_photo_received),
                    Modifier.widthIn(max = 260.dp).heightIn(max = 260.dp).combinedClickable(
                        onClick = { onOpenImage?.invoke() }, onLongClick = onLongPress,
                    ),
                    contentScale = ContentScale.Fit,
                )
            } else {
                Text(stringResource(R.string.ms_photo_unreadable))
            }
        }

        MessageKind.VOICE -> VoiceContent(message)
    }
}

@Composable
private fun RoutePreview(pts: List<Pair<Double, Double>>) {
    val line = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(90.dp).padding(vertical = 4.dp).background(Color(0x22000000), RoundedCornerShape(8.dp))) {
        if (pts.size < 2) return@Canvas
        val minLat = pts.minOf { it.first }
        val maxLat = pts.maxOf { it.first }
        val minLon = pts.minOf { it.second }
        val maxLon = pts.maxOf { it.second }
        val pad = 10f
        val w = size.width - pad * 2
        val h = size.height - pad * 2
        // 위도 1도와 경도 1도의 실제 길이가 달라 경도에 cos(위도)를 곱해 비율을 맞춘다.
        val midLat = Math.toRadians((minLat + maxLat) / 2)
        val spanX = ((maxLon - minLon) * Math.cos(midLat)).coerceAtLeast(1e-7)
        val spanY = (maxLat - minLat).coerceAtLeast(1e-7)
        val scale = minOf(w / spanX.toFloat(), h / spanY.toFloat())
        val offX = pad + (w - spanX.toFloat() * scale) / 2
        val offY = pad + (h - spanY.toFloat() * scale) / 2
        fun map(p: Pair<Double, Double>) = Offset(
            offX + ((p.second - minLon) * Math.cos(midLat)).toFloat() * scale,
            offY + (maxLat - p.first).toFloat() * scale,
        )
        val mapped = pts.map(::map)
        mapped.zipWithNext().forEach { (a, b) -> drawLine(line, a, b, strokeWidth = 4f, cap = StrokeCap.Round) }
        drawCircle(Color(0xFF4CAF50), 6f, mapped.first())
        drawCircle(Color(0xFFF44336), 6f, mapped.last())
    }
}
