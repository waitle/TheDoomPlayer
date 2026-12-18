package com.magicconch.survival.journey

import android.content.ClipData
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.location.Geo
import com.magicconch.survival.map.LatLong
import com.magicconch.survival.mesh.MeshEngine
import com.magicconch.survival.mesh.supportsBoard
import com.magicconch.survival.ui.AlertDialog
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.LocalNav
import com.magicconch.survival.ui.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

private const val MIME = "application/octet-stream"
private data class SavedPlan(val file: File, val label: String)

private fun Journey.summary() = "$origin → $destination · ${Geo.formatDistance(distanceM.toDouble())}"

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShareJourney(
    plans: List<Journey>,
    onOpen: (List<Journey>) -> Unit,
    openShare: Boolean = false,
    onShareHandled: () -> Unit = {},
) {
    val ctx = LocalContext.current
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    val app = LocalApp.current
    val folder = remember { File(app.filesDir, "journeys") }
    var busy by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf<List<SavedPlan>?>(null) }
    var removing by remember { mutableStateOf<SavedPlan?>(null) }
    var sharing by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var incoming by remember { mutableStateOf<List<Journey>?>(null) }
    val places by app.waypoints.items.collectAsStateWithLifecycle()
    fun exportable(): List<Journey> = JourneyStore.forSharing(
        plans, places.mapTo(hashSetOf()) { LatLong(it.lat, it.lon) },
    )
    LaunchedEffect(openShare) {
        if (openShare && plans.isNotEmpty()) {
            sharing = true
            onShareHandled()
        }
    }

    fun <T> work(read: () -> T, done: (T) -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                done(withContext(Dispatchers.IO) { read() })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ctx.toast(res.getString(R.string.jy_io_error))
            } finally {
                busy = false
            }
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) work({
            require(uri.scheme == "content" && uri.authority != "${ctx.packageName}.files")
            checkNotNull(ctx.contentResolver.openInputStream(uri)).use { JourneyStore.read(it) }
        }) { incoming = it }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(MIME)) { uri ->
        if (uri != null && plans.isNotEmpty()) work({
            checkNotNull(ctx.contentResolver.openOutputStream(uri, "wt")).use { JourneyStore.write(it, exportable()) }
        }) { ctx.toast(res.getString(R.string.jy_saved)) }
    }

    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (plans.isNotEmpty()) {
            TextButton(enabled = !busy, onClick = {
                work({ JourneyStore.save(folder, plans) }) { ctx.toast(res.getString(R.string.jy_saved)) }
            }) { Text(stringResource(R.string.mp_save)) }
        }
        TextButton(enabled = !busy, onClick = {
            work({
                folder.listFiles { file -> file.extension == JourneyStore.EXT }.orEmpty()
                    .sortedByDescending { it.lastModified() }.map { file ->
                        SavedPlan(file, runCatching { JourneyStore.label(file) }.getOrElse { file.name })
                    }
            }) { saved = it }
        }) { Text(stringResource(R.string.jy_library)) }
        TextButton(enabled = !busy, onClick = {
            runCatching { open.launch(arrayOf("*/*")) }.onFailure { ctx.toast(res.getString(R.string.jy_io_error)) }
        }) { Text(stringResource(R.string.set_import_file)) }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())

    saved?.let { library ->
        AlertDialog(
            onDismissRequest = { saved = null },
            title = { Text(stringResource(R.string.jy_library)) },
            text = {
                if (library.isEmpty()) Text(stringResource(R.string.jy_empty))
                else LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(library, key = { it.file.name }) { entry ->
                        Row(Modifier.fillMaxWidth()) {
                            TextButton(modifier = Modifier.weight(1f), enabled = !busy, onClick = {
                                work({ entry.file.inputStream().use { JourneyStore.read(it) } }) {
                                    saved = null
                                    onOpen(it)
                                }
                            }) {
                                Text(entry.label + "\n" + DateFormat.getDateTimeInstance(
                                    DateFormat.SHORT, DateFormat.SHORT,
                                ).format(Date(entry.file.lastModified())))
                            }
                            TextButton(enabled = !busy, onClick = { removing = entry }) {
                                Text(stringResource(R.string.common_delete))
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { saved = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    removing?.let { item ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.common_delete)) },
            text = { Text(item.label) },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    work({ check(item.file.delete()) }) {
                        saved = saved?.minus(item)
                        removing = null
                    }
                }) { Text(stringResource(R.string.common_delete)) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    incoming?.let { imported ->
        AlertDialog(
            onDismissRequest = { incoming = null },
            title = { Text(stringResource(R.string.jy_import)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    imported.forEach { Text(it.summary()) }
                    Text(stringResource(R.string.jy_review))
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    work({ JourneyStore.save(folder, imported) }) {
                        incoming = null
                        onOpen(imported)
                    }
                }) { Text(stringResource(R.string.tl_sup_import)) }
            },
            dismissButton = { TextButton(onClick = { incoming = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    val main = plans.firstOrNull() ?: return
    if (sharing) {
        AlertDialog(
            onDismissRequest = { sharing = false },
            title = { Text(stringResource(R.string.mp_share)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.jy_scope))
                    TextButton(onClick = {
                        sharing = false
                        work({
                            val dir = File(ctx.cacheDir, "journey-share")
                            dir.listFiles()?.filter { it.extension == JourneyStore.EXT &&
                                it.lastModified() < System.currentTimeMillis() - 86_400_000L }?.forEach { it.delete() }
                            JourneyStore.save(dir, exportable())
                        }) { file ->
                            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
                            val intent = Intent(Intent.ACTION_SEND).setType(MIME)
                                .putExtra(Intent.EXTRA_STREAM, uri)
                                .putExtra(Intent.EXTRA_SUBJECT, main.summary())
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            intent.clipData = ClipData.newRawUri(file.name, uri)
                            ctx.startActivity(Intent.createChooser(intent, res.getString(R.string.mp_share)))
                        }
                    }) { Text(stringResource(R.string.jy_file)) }
                    TextButton(onClick = {
                        sharing = false
                        runCatching { export.launch("journey-${main.input.startMillis}.${JourneyStore.EXT}") }
                            .onFailure { ctx.toast(res.getString(R.string.jy_io_error)) }
                    }) { Text(stringResource(R.string.jy_export)) }
                    TextButton(onClick = { sharing = false; sending = true }) { Text(stringResource(R.string.jy_private)) }
                }
            },
            confirmButton = { TextButton(onClick = { sharing = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    if (sending) PrivateRoute(main) { sending = false }
}

@Composable
private fun PrivateRoute(plan: Journey, close: () -> Unit) {
    val mesh = LocalApp.current.mesh
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val closeNow by rememberUpdatedState(close)
    val rooms by mesh.rooms.collectAsStateWithLifecycle()
    val privateRooms = rooms.map { it.room }.filter { it.supportsBoard }
    var sending by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val title = plan.summary()
    AlertDialog(
        onDismissRequest = { if (!sending) close() },
        title = { Text(stringResource(R.string.jy_private)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 320.dp)) {
                item {
                    Text(title)
                    Text(stringResource(R.string.jy_mesh_scope, MeshEngine.MAX_ROUTE_POINTS))
                    if (privateRooms.isEmpty()) Text(stringResource(R.string.sit_no_room))
                    if (sending) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (failed) Text(stringResource(R.string.sit_failed))
                }
                items(privateRooms, key = { it.id }) { room ->
                    TextButton(enabled = !sending, onClick = {
                        if (sending || mesh.anyRoom(room.id)?.supportsBoard != true) return@TextButton
                        sending = true
                        val size = minOf(MeshEngine.MAX_ROUTE_POINTS, plan.path.size)
                        val points = List(size) { i ->
                            val p = plan.path[(i.toLong() * plan.path.lastIndex / (size - 1)).toInt()]
                            p.latitude to p.longitude
                        }
                        mesh.sendRoute(room.id, title, points) { queued ->
                            sending = false
                            failed = !queued
                            if (queued) {
                                scope.launch {
                                    closeNow()
                                    nav("mesh/room/${room.id}")
                                }
                            }
                        }
                    }) { Text(room.displayName) }
                }
            }
        },
        confirmButton = {
            if (privateRooms.isEmpty()) TextButton(onClick = { close(); nav("tool/mesh") }) {
                Text(stringResource(R.string.sit_messenger))
            }
        },
        dismissButton = {
            TextButton(enabled = !sending, onClick = close) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}
