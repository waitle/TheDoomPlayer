package com.magicconch.survival.ui

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.magicconch.survival.R
import com.magicconch.survival.mesh.QrCodes
import com.magicconch.survival.transfer.PackIndex
import com.magicconch.survival.transfer.PackOptical
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.*

@Composable
internal fun OpticalPackSection() {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = !open }) { Text(stringResource(R.string.swarm_light)) }
    if (!open) return

    val app = LocalApp.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var sender by remember { mutableStateOf<PackOptical.Sender?>(null) }
    var receiver by remember { mutableStateOf(PackOptical.Receiver()) }
    var result by remember { mutableStateOf<ByteArray?>(null) }
    var frames by remember { mutableIntStateOf(0) }
    var position by remember { mutableIntStateOf(0) }
    var running by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableIntStateOf(0) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            status = 0
            try {
                val transfer = withContext(Dispatchers.IO) {
                    val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    } ?: "payload.bin"
                    val data = requireNotNull(ctx.contentResolver.openInputStream(uri)).use { stream ->
                        val copy = ByteArrayOutputStream()
                        val buffer = ByteArray(4096)
                        while (true) {
                            val n = stream.read(buffer)
                            if (n < 0) break
                            require(n > 0 && copy.size() + n <= PackOptical.LIMIT)
                            copy.write(buffer, 0, n)
                        }
                        copy.toByteArray()
                    }
                    val meta = PackIndex(name, data.size.toLong(), listOf(PackIndex.digest(data)))
                    PackOptical.Sender(data, meta, requireNotNull(app.mesh.attestPackManifest(meta.id)))
                }
                position = 0
                running = false
                sender = transfer
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { status = R.string.swarm_light_bad_file }
            finally { busy = false }
        }
    }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            busy = true
            status = 0
            try {
                var added = false
                for (uri in uris.take(200)) {
                    ensureActive()
                    val frame = withContext(Dispatchers.IO) { QrCodes.decodePhoto(ctx, uri) }
                    if (frame != null && receiver.add(frame)) {
                        added = true
                        frames = receiver.frames
                    }
                }
                result = receiver.verifiedFile()
                if (!added || (result == null && frames == receiver.index?.let { PackOptical.count(it.size.toInt()) })) {
                    status = R.string.swarm_light_bad_photo
                }
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { status = R.string.swarm_light_bad_photo }
            finally { busy = false }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val verified = result
        if (uri != null && verified != null) scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) { requireNotNull(ctx.contentResolver.openOutputStream(uri, "wt")).use { it.write(verified) } }
                status = R.string.swarm_saved
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { status = R.string.swarm_save_failed }
            finally { busy = false }
        }
    }
    Text(stringResource(R.string.swarm_light_note), style = MaterialTheme.typography.bodySmall)
    OutlinedButton(enabled = !busy, onClick = { pick.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.swarm_light_choose)) }
    sender?.let { source ->
        LaunchedEffect(source, running) {
            while (running) {
                delay(1500)
                position = (position + 1) % source.count
            }
        }
        val image by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, source, position) {
            value = withContext(Dispatchers.Default) { QrCodes.encode(source.frame(position), 600).asImageBitmap() }
        }
        image?.let { Image(it, stringResource(R.string.swarm_light), Modifier.fillMaxWidth().aspectRatio(1f)) }
        Text(stringResource(R.string.swarm_light_frame, position + 1, source.count, (source.count * 3 + 1) / 2))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { running = false; position = (position + source.count - 1) % source.count }) { Text("‹") }
            OutlinedButton(onClick = { running = !running }) { Text(stringResource(if (running) R.string.tf_stop else R.string.swarm_light_play)) }
            OutlinedButton(onClick = { running = false; position = (position + 1) % source.count }) { Text("›") }
        }
    }
    OutlinedButton(enabled = !busy, onClick = { photos.launch("image/*") }) { Text(stringResource(R.string.swarm_light_photos)) }
    receiver.index?.let { meta ->
        Text(stringResource(R.string.swarm_light_count, meta.name, frames, PackOptical.count(meta.size.toInt())))
        Text(stringResource(R.string.swarm_issuer, receiver.signer.orEmpty()))
        if (result != null) Button(enabled = !busy, onClick = { save.launch(meta.name) }) { Text(stringResource(R.string.swarm_save)) }
        OutlinedButton(enabled = !busy, onClick = {
            receiver = PackOptical.Receiver(); frames = 0; result = null; status = 0
        }) { Text(stringResource(R.string.swarm_light_reset)) }
    }
    if (status != 0) Text(stringResource(status))
}
