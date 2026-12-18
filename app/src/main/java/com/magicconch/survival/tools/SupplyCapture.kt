package com.magicconch.survival.tools

import android.content.Context
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.googlecode.tesseract.android.TessBaseAPI
import com.magicconch.survival.R
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.rememberCameraGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SupplyCaptureDialog(onDismiss: () -> Unit, onUse: (SupplyDraft) -> Unit, onBatch: (List<Supply>) -> Unit) {
    val ctx = LocalContext.current
    val store = LocalApp.current.supplies
    val items by store.items.collectAsStateWithLifecycle()
    var auto by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf(intArrayOf()) }
    var quantities by rememberSaveable { mutableStateOf(arrayOf<String>()) }
    var photo by rememberSaveable { mutableStateOf<Uri?>(null) }
    var inputText by rememberSaveable { mutableStateOf<String?>(null) }
    var draftName by rememberSaveable { mutableStateOf("") }
    var draftExpiry by rememberSaveable { mutableStateOf("") }
    var failed by rememberSaveable { mutableStateOf(false) }
    val cameraFile = File(ctx.cacheDir, "supply-photo/label.jpg")
    val cameraGate = rememberCameraGate()
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) photo = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", cameraFile)
        else cameraFile.delete()
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) photo = uri
    }
    LaunchedEffect(photo) {
        val input = photo ?: return@LaunchedEffect
        inputText = null
        failed = false
        try {
            val (raw, confidence) = withContext(Dispatchers.IO) { SupplyOcr.read(ctx, input) }
            val batch = SupplyScan.parse(raw, confidence, store.items.value)
            if (auto && batch.automatic) {
                onBatch(batch.rows.map { requireNotNull(it.supply()) })
                return@LaunchedEffect
            }
            selected = batch.rows.indices.filter { i ->
                batch.rows[i].count != null && SupplyLogic.findByName(store.items.value, batch.rows[i].name) == null
            }.toIntArray()
            quantities = batch.rows.map { it.count?.toString().orEmpty() }.toTypedArray()
            val result = SupplyLabelReader.read(raw)
            inputText = raw
            draftName = batch.rows.firstOrNull()?.name ?: result.names.firstOrNull().orEmpty()
            draftExpiry = result.expiries.singleOrNull()?.toString().orEmpty()
        } catch (t: CancellationException) {
            throw t
        } catch (_: Exception) {
            failed = true
        } catch (_: LinkageError) {
            failed = true
        } finally {
            if (input.authority == "${ctx.packageName}.files") cameraFile.delete()
            photo = null
        }
    }
    val label = remember(inputText) { inputText?.let(SupplyLabelReader::read) }
    val rows = remember(inputText) { inputText?.let { SupplyScan.parse(it, 0, emptyList()).rows }.orEmpty() }
    val batch = rows.size > 1
    val chosen = rows.mapIndexedNotNull { i, row ->
        if (i !in selected) null else row.copy(count = quantities.getOrNull(i)?.toIntOrNull()).supply()
    }
    val busy = photo != null
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.sc_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                if (label == null) {
                    Text(stringResource(R.string.sc_batch_hint))
                    FilterChip(selected = auto, enabled = !busy, onClick = { auto = !auto },
                        label = { Text(stringResource(R.string.sc_auto)) })
                }
                if (busy) {
                    LinearProgressIndicator()
                    Text(stringResource(R.string.sc_working))
                } else if (failed) {
                    Text(stringResource(R.string.sc_failed))
                }
                if (batch && !busy) {
                    Text(stringResource(R.string.sc_check_before_save))
                    rows.forEachIndexed { i, row ->
                        val duplicate = SupplyLogic.findByName(items, row.name) != null
                        val detail = listOfNotNull(row.name, categoryLabel(row.category), row.expiry.ifBlank { null },
                            if (duplicate) stringResource(R.string.sc_duplicate) else null).joinToString(" · ")
                        FilterChip(selected = i in selected, onClick = {
                            selected = if (i in selected) selected.filterNot { it == i }.toIntArray() else selected + i
                        }, label = { Text(detail) })
                        if (i in selected) OutlinedTextField(
                            value = quantities[i], onValueChange = { new ->
                                if (new.length <= 3 && new.all(Char::isDigit)) quantities = quantities.copyOf().also { it[i] = new }
                            },
                            label = { Text(stringResource(R.string.tl_sup_qty)) }, singleLine = true,
                        )
                    }
                } else if (label != null && !busy) {
                    if (label.names.isEmpty() && label.expiries.isEmpty()) Text(stringResource(R.string.sc_empty))
                    if (label.names.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (rows.map { it.name } + label.names).distinct().forEach { name ->
                            FilterChip(selected = draftName == name, onClick = { draftName = name }, label = { Text(name) })
                        }
                    }
                    if (label.expiries.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        label.expiries.forEach { date ->
                            val value = date.toString()
                            FilterChip(selected = draftExpiry == value, onClick = { draftExpiry = if (draftExpiry == value) "" else value },
                                label = { Text(value) })
                        }
                    } else Text(stringResource(R.string.sc_no_date))
                    if (SupplyLogic.findByName(items, draftName) != null) Text(stringResource(R.string.sc_duplicate))
                }
                if (!busy) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = {
                        cameraGate {
                            try {
                                cameraFile.parentFile?.mkdirs()
                                cameraFile.delete()
                                camera.launch(FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", cameraFile))
                            } catch (_: Exception) {
                                failed = true
                            }
                        }
                    }) { Text(stringResource(R.string.sc_camera)) }
                    TextButton(onClick = {
                        runCatching { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                            .onFailure { failed = true }
                    }) { Text(stringResource(R.string.sc_gallery)) }
                }
            }
        },
        confirmButton = {
            if (batch) TextButton(
                enabled = !busy && chosen.isNotEmpty() && chosen.size == selected.size,
                onClick = { onBatch(chosen) },
            ) { Text(stringResource(R.string.tl_sup_import_title, chosen.size)) }
            else if (label != null) TextButton(enabled = !busy, onClick = {
                val count = rows.singleOrNull()?.takeIf { it.name == draftName }?.count
                onUse(SupplyDraft(draftName, draftExpiry, count))
            }) {
                Text(stringResource(R.string.sc_review))
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

private object SupplyOcr {
    private val lock = Mutex()
    private const val MAX_IMAGE_SIDE = 1900

    suspend fun read(context: Context, uri: Uri): Pair<String, Int> = lock.withLock {
        val folder = File(context.noBackupFilesDir, "supply-ocr-4.1.0")
        val models = File(folder, "tessdata").also { check(it.isDirectory || it.mkdirs()) }
        for (language in listOf("kor", "eng")) {
            val name = "$language.traineddata"
            val target = File(models, name)
            if (target.isFile) continue
            val staged = File(models, "$name.tmp")
            try {
                context.assets.open("tessdata/$name").use { src -> staged.outputStream().use { src.copyTo(it) } }
                check(staged.renameTo(target))
            } finally {
                staged.delete()
            }
        }
        val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val side = maxOf(info.size.width, info.size.height)
            if (side > MAX_IMAGE_SIDE) {
                val scale = MAX_IMAGE_SIDE.toDouble() / side
                decoder.setTargetSize((info.size.width * scale).roundToInt().coerceAtLeast(1),
                    (info.size.height * scale).roundToInt().coerceAtLeast(1))
            }
        }
        try {
            val ocr = TessBaseAPI()
            try {
                check(ocr.init(folder.absolutePath, "kor+eng", TessBaseAPI.OEM_LSTM_ONLY))
                ocr.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
                ocr.setImage(bmp)
                ocr.getUTF8Text().orEmpty().take(8_000) to (ocr.wordConfidences()?.minOrNull() ?: 0)
            } finally {
                ocr.recycle()
            }
        } finally {
            bmp.recycle()
        }
    }
}
