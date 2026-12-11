package com.magicconch.survival.tools

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.mesh.MessageKind
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.SectionTitle
import com.magicconch.survival.ui.ToolTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

@Composable
fun AcousticModemScreen() {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    var draft by rememberSaveable { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    var received by remember { mutableStateOf<AcousticCodec.Frame?>(null) }
    var status by remember { mutableIntStateOf(0) }
    val rooms by app.mesh.rooms.collectAsStateWithLifecycle()
    val fix by app.location.fix.collectAsStateWithLifecycle()
    val size = draft.toByteArray().size

    fun runAudio(initial: Int, action: suspend () -> Int) {
        if (job != null || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        status = initial
        job = scope.launch {
            try {
                status = withTimeoutOrNull(300_000) { action() } ?: R.string.acoustic_timeout
            } catch (e: CancellationException) {
                status = 0
                throw e
            } catch (_: Exception) {
                status = R.string.acoustic_error
            } finally {
                job = null
            }
        }
    }
    fun listen() = runAudio(R.string.acoustic_listening) {
        received = null
        received = AcousticAudio.listen()
        R.string.acoustic_received
    }
    val requestMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) listen() else status = R.string.acoustic_permission
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) job?.cancel()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); job?.cancel() }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ToolTitle(stringResource(R.string.acoustic_title))
        Text(stringResource(R.string.acoustic_hint), style = MaterialTheme.typography.bodySmall)
        SectionTitle(stringResource(R.string.acoustic_text))
        InfoCard {
            OutlinedTextField(draft, { if (it.length <= AcousticCodec.MAX * 2) draft = it },
                modifier = Modifier.fillMaxWidth(), enabled = job == null,
                label = { Text(stringResource(R.string.acoustic_text)) },
                supportingText = { Text(stringResource(R.string.acoustic_bytes, size, AcousticCodec.MAX)) },
                isError = size > AcousticCodec.MAX)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = job == null && fix != null, onClick = {
                    fix?.let { draft = String.format(Locale.ROOT, "%.5f, %.5f", it.lat, it.lon) }
                }) { Text(stringResource(R.string.acoustic_location)) }
                Button(enabled = job == null && draft.isNotBlank() && size <= AcousticCodec.MAX, onClick = {
                    val bytes = draft.toByteArray()
                    runAudio(R.string.acoustic_playing) {
                        AcousticAudio.play(AcousticCodec.Frame(AcousticCodec.TEXT, bytes))
                        R.string.acoustic_played
                    }
                }) { Text(stringResource(R.string.acoustic_play)) }
            }
        }

        val candidates = rooms.filter { it.last?.kind in setOf(MessageKind.TEXT, MessageKind.LOCATION, MessageKind.SOS, MessageKind.PLACE) }
        if (candidates.isNotEmpty()) {
            SectionTitle(stringResource(R.string.acoustic_relay))
            candidates.forEach { summary ->
                val last = summary.last ?: return@forEach
                OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = job == null, onClick = {
                    runAudio(R.string.acoustic_playing) {
                        val packet = app.mesh.acousticPacket(last.id)
                        if (packet == null) R.string.acoustic_unavailable
                        else {
                            for (part in AcousticFragments.frames(packet)) AcousticAudio.play(part)
                            R.string.acoustic_played
                        }
                    }
                }) { Text(summary.room.displayName + " · " + last.text.take(40), maxLines = 2) }
            }
        }

        SectionTitle(stringResource(R.string.acoustic_listen))
        InfoCard {
            if (job == null) Button(onClick = {
                if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) listen()
                else requestMic.launch(Manifest.permission.RECORD_AUDIO)
            }) { Text(stringResource(R.string.acoustic_listen)) }
            else OutlinedButton(onClick = { job?.cancel() }) { Text(stringResource(R.string.acoustic_stop)) }
            if (status != 0) Text(stringResource(status))
            received?.let { frame ->
                if (frame.type == AcousticCodec.TEXT) Text(frame.data.toString(Charsets.UTF_8))
                else OutlinedButton(enabled = job == null, onClick = {
                    runAudio(R.string.acoustic_import) {
                        val ok = app.mesh.receiveAcousticPacket(frame.data)
                        received = null
                        if (ok) R.string.acoustic_imported else R.string.acoustic_ignored
                    }
                }) { Text(stringResource(R.string.acoustic_import)) }
            }
        }
    }
}
