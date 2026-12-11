package com.magicconch.survival.ui

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.magicconch.survival.R
import com.magicconch.survival.mesh.ChatMessage
import com.magicconch.survival.mesh.ImageFormats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 받은 사진을 비트맵으로 만든다. 신뢰할 수 없는 입력이므로 크기가 작을 때만 디코딩한다
 * (고효율 모드는 긴 변 640px, 호환 모드는 480px).
 */
internal fun decodeReceivedImage(d: ByteArray?): Bitmap? {
    if (d == null) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(d, 0, d.size, bounds)
    return if (bounds.outWidth in 1..768 && bounds.outHeight in 1..768) BitmapFactory.decodeByteArray(d, 0, d.size) else null
}

private fun photoBaseName(message: ChatMessage) =
    "magicconch_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(message.timestamp))

/**
 * 받은 그대로의 사진 바이트를 갤러리(Pictures/MagicConch)에 저장한다. 다시 압축하지 않는다.
 * 포맷을 알 수 없으면 디코딩해서 무손실 PNG로 저장한다. Android 10+ 의 MediaStore 라 별도 권한이 필요 없다.
 */
internal fun saveImageToGallery(ctx: Context, message: ChatMessage): Boolean {
    val bytes = message.data ?: return false
    val kind = ImageFormats.sniff(bytes)
    val mime: String
    val extension: String
    val payload: ByteArray
    if (kind != null) {
        mime = kind.mime
        extension = kind.extension
        payload = bytes
    } else {
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return false
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        mime = "image/png"
        extension = "png"
        payload = out.toByteArray()
    }
    val resolver = ctx.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, photoBaseName(message) + "." + extension)
        put(MediaStore.Images.Media.MIME_TYPE, mime)
        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/MagicConch")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
    return try {
        val stream = resolver.openOutputStream(uri) ?: error("no output stream")
        stream.use { it.write(payload) }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        true
    } catch (_: Throwable) {
        runCatching { resolver.delete(uri, null, null) }
        false
    }
}

/** 받은 사진을 다른 앱으로 공유한다. 캐시에 잠깐 쓰는 파일을 FileProvider 로 건넨다. */
internal fun shareImage(ctx: Context, message: ChatMessage) {
    val bytes = message.data ?: return
    val kind = ImageFormats.sniff(bytes)
    val dir = File(ctx.cacheDir, "chat").also { it.mkdirs() }
    val file = File(dir, photoBaseName(message) + "." + (kind?.extension ?: "img"))
    file.writeBytes(bytes)
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND).setType(kind?.mime ?: "image/*")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    ctx.startActivity(Intent.createChooser(send, ctx.getString(R.string.hm_share)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/**
 * 사진을 화면 가득 보여 준다. 두 손가락으로 확대·이동하고 두 번 누르면 확대/원래 크기가 바뀐다.
 * 보여 주는 것은 메시로 받은 파일 그대로다(보내는 쪽이 전송용으로 이미 줄인 사진이라 원래 카메라 원본은 아니다).
 */
@Composable
fun PhotoViewerDialog(message: ChatMessage, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val bmp = remember(message.id) { decodeReceivedImage(message.data) }
    val image = remember(bmp) { bmp?.asImageBitmap() }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val savedToast = stringResource(R.string.ms_viewer_saved)
    val failedToast = stringResource(R.string.ms_viewer_save_failed)

    fun clamp(o: Offset, s: Float): Offset {
        val maxX = box.width * (s - 1f) / 2f
        val maxY = box.height * (s - 1f) / 2f
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black).onSizeChanged { box = it }) {
            if (image != null) {
                Image(
                    image, stringResource(R.string.ms_photo_received),
                    Modifier.fillMaxSize()
                        .pointerInput(Unit) {
                            detectTapGestures(onDoubleTap = {
                                if (scale > 1f) {
                                    scale = 1f
                                    offset = Offset.Zero
                                } else {
                                    scale = 2.5f
                                }
                            })
                        }
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val next = (scale * zoom).coerceIn(1f, 6f)
                                offset = if (next <= 1f) Offset.Zero else clamp(offset + pan, next)
                                scale = next
                            }
                        }
                        .graphicsLayer {
                            // 제스처 값은 그리기 단계에서만 읽어 매 프레임 재구성을 피한다
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        },
                    contentScale = ContentScale.Fit,
                    filterQuality = FilterQuality.Medium,
                )
            } else {
                Text(stringResource(R.string.ms_photo_unreadable), Modifier.align(Alignment.Center), color = Color.White)
            }
            Row(Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, stringResource(R.string.ms_close), tint = Color.White) }
                Box(Modifier.weight(1f))
                if (bmp != null) {
                    TextButton(
                        onClick = {
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) { saveImageToGallery(ctx, message) }
                                ctx.toast(if (ok) savedToast else failedToast)
                            }
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
                    ) {
                        Icon(Icons.Default.Download, null, Modifier.padding(end = 6.dp))
                        Text(stringResource(R.string.ms_viewer_save))
                    }
                }
            }
            if (bmp != null) {
                Column(Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (message.text.isNotBlank()) Text(message.text, color = Color.White, fontSize = 14.sp)
                }
            }
        }
    }
}
