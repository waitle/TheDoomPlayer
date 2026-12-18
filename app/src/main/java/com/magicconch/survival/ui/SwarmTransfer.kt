package com.magicconch.survival.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.magicconch.survival.R
import com.magicconch.survival.mesh.QrCodes
import com.magicconch.survival.share.ApkShare
import com.magicconch.survival.transfer.*
import kotlinx.coroutines.*
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress

@Composable
fun SwarmTransferScreen() {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val cacheRoot = remember { File(app.noBackupFilesDir, "pack-swarm") }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var invitations by rememberSaveable { mutableStateOf("") }
    var offer by remember { mutableStateOf<PackPeer?>(null) }
    var hostJob by remember { mutableStateOf<Job?>(null) }
    var work by remember { mutableStateOf<Job?>(null) }
    var cache by remember { mutableStateOf<PackCache?>(null) }
    var issuers by remember { mutableStateOf("") }
    var received by remember { mutableIntStateOf(0) }
    var complete by remember { mutableStateOf(false) }
    var problem by remember { mutableIntStateOf(0) }
    var installed by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    var showFiles by remember { mutableStateOf(false) }
    val failed = R.string.swarm_failed

    fun share(file: File?, cached: PackCache?) {
        if (hostJob != null || (file == null && cached == null)) return
        problem = 0
        hostJob = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val index = cached?.index ?: PackIndex.build(requireNotNull(file))
                    val address = ApkShare.localAddresses().firstOrNull() ?: throw java.io.IOException()
                    PackSeed(InetAddress.getByName(address), index, requireNotNull(app.mesh.attestPackManifest(index.id))) { i ->
                        cached?.read(i) ?: RandomAccessFile(requireNotNull(file), "r").use { data ->
                            data.seek(i.toLong() * PackIndex.CHUNK)
                            ByteArray(index.length(i)).also(data::readFully)
                        }
                    }.use { seed ->
                        withContext(Dispatchers.Main) { offer = seed.peer }
                        awaitCancellation()
                    }
                }
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { problem = failed }
            finally { offer = null; hostJob = null }
        }
    }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val copy = cache
        if (uri != null && copy != null && complete && work == null) {
            work = scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        requireNotNull(ctx.contentResolver.openOutputStream(uri, "wt")).use { copy.export(it) }
                    }
                    done = true
                } catch (e: CancellationException) { throw e }
                  catch (_: Exception) { problem = R.string.swarm_save_failed }
                finally { work = null }
            }
        }
    }
    val scan = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val text = withContext(Dispatchers.IO) { QrCodes.decodePhoto(ctx, uri) }
            if (text != null && runCatching { PackPeer.parse(text) }.isSuccess && invitations.lines().count { it.isNotBlank() } < 8) {
                invitations = listOf(invitations.trim(), text).filter { it.isNotBlank() }.joinToString("\n")
            } else problem = R.string.swarm_bad_invite
        }
    }
    fun receive() {
        if (work != null) return
        val peers = runCatching {
            invitations.lineSequence().filter(String::isNotBlank).map(PackPeer::parse).distinct().toList().also { p ->
                require(p.size in 1..8 && p.all { it.id == p.first().id })
            }
        }.getOrElse { problem = R.string.swarm_bad_invite; return }
        issuers = peers.map { it.fingerprint }.distinct().joinToString(", ")
        done = false
        installed = false
        complete = false
        received = 0
        cache = null
        problem = 0
        work = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val index = peers.firstNotNullOfOrNull {
                        currentCoroutineContext().ensureActive()
                        runCatching { it.loadIndex() }.getOrNull()
                    } ?: throw java.io.IOException()
                    val copy = PackCache(cacheRoot, index)
                    withContext(Dispatchers.Main) { cache = copy }
                    copy.receive(peers) { count -> withContext(Dispatchers.Main) { received = maxOf(count, received) } }
                    withContext(Dispatchers.Main) { complete = true }
                }
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { problem = failed }
            finally { work = null }
        }
    }

    SectionTitle(stringResource(R.string.swarm_title))
    InfoCard {
        OutlinedButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(if (expanded) R.string.swarm_collapse else R.string.swarm_open))
        }
        if (expanded) {
            OpticalPackSection()
            Text(stringResource(R.string.swarm_note), style = MaterialTheme.typography.bodySmall)
            if (hostJob == null) {
                Box {
                    OutlinedButton(onClick = { showFiles = true }) { Text(stringResource(R.string.swarm_share)) }
                    DropdownMenu(expanded = showFiles, onDismissRequest = { showFiles = false }) {
                        val files = remember(showFiles) {
                            app.transfer.shareable().filter { it.item.kind == TransferItem.Kind.MAP || it.item.kind == TransferItem.Kind.MODEL }
                        }
                        if (files.isEmpty()) Text(stringResource(R.string.tf_nothing), Modifier.padding(12.dp))
                        files.forEach { f -> DropdownMenuItem(text = { Text(f.file.name) }, onClick = {
                            showFiles = false
                            share(f.file, null)
                        }) }
                    }
                }
                cache?.let { copy -> if (received > 0) OutlinedButton(onClick = { share(null, copy) }) {
                    Text(stringResource(R.string.swarm_relay))
                } }
            } else {
                val peer = offer
                if (peer == null) Text(stringResource(R.string.swarm_indexing)) else {
                    val qr = remember(peer) { QrCodes.encode(peer.invite, 384).asImageBitmap() }
                    Image(qr, stringResource(R.string.swarm_qr), Modifier.size(184.dp))
                    Text(stringResource(R.string.swarm_issuer, peer.fingerprint))
                    SelectionContainer { Text(peer.invite, style = MaterialTheme.typography.bodySmall) }
                    OutlinedButton(onClick = {
                        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"; putExtra(Intent.EXTRA_TEXT, peer.invite)
                        }, null))
                    }) { Text(stringResource(R.string.swarm_invite)) }
                }
                OutlinedButton(onClick = { hostJob?.cancel() }) { Text(stringResource(R.string.swarm_stop_share)) }
            }
            OutlinedTextField(invitations, { invitations = it.take(16_384) }, Modifier.fillMaxWidth(),
                enabled = work == null, label = { Text(stringResource(R.string.swarm_peers)) }, maxLines = 4)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { scan.launch("image/*") }, enabled = work == null) { Text(stringResource(R.string.swarm_read_qr)) }
                Button(onClick = ::receive, enabled = work == null && invitations.isNotBlank()) { Text(stringResource(R.string.tf_receive)) }
            }
            cache?.let { copy ->
                Text(stringResource(R.string.swarm_issuer, issuers), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.swarm_progress, copy.index.name, received, copy.index.hashes.size))
                LinearProgressIndicator(progress = { received.toFloat() / copy.index.hashes.size }, modifier = Modifier.fillMaxWidth())
                if (complete) OutlinedButton(onClick = { save.launch(copy.index.name) }, enabled = work == null) {
                    Text(stringResource(R.string.swarm_save))
                }
                if (complete && !installed) OutlinedButton(enabled = work == null, onClick = {
                    work = scope.launch {
                        try {
                            installed = app.transfer.installSwarm(copy)
                            problem = if (installed) 0 else R.string.swarm_install_failed
                        } catch (e: CancellationException) { throw e }
                          catch (_: Exception) { problem = R.string.swarm_install_failed }
                        finally { work = null }
                    }
                }) { Text(stringResource(R.string.swarm_install)) }
                if (installed) Text(stringResource(R.string.swarm_installed), color = Moss)
            }
            if (work != null) OutlinedButton(onClick = { work?.cancel() }) { Text(stringResource(R.string.tf_stop)) }
            if (problem != 0) Text(stringResource(problem), color = Sos)
            if (done) Text(stringResource(R.string.swarm_saved), color = Moss)
            if (work == null && hostJob == null) TextButton(onClick = {
                work = scope.launch {
                    try {
                        val removed = withContext(Dispatchers.IO) { !cacheRoot.exists() || cacheRoot.deleteRecursively() }
                        if (removed) { cache = null; complete = false; received = 0; done = false; problem = 0 }
                        else problem = failed
                    } finally { work = null }
                }
            }) { Text(stringResource(R.string.swarm_clear)) }
        }
    }
}
