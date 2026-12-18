package com.magicconch.survival.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.location.Geo
import com.magicconch.survival.location.TrackPoint
import com.magicconch.survival.map.BackupRoute
import com.magicconch.survival.map.LatLong
import com.magicconch.survival.map.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Save the line in the same offline track collection used by the map and guide. */
@Composable
internal fun AlternateRoute(
    main: Route,
    destination: String,
    avoid: LatLong? = null,
    onOpen: ((String) -> Unit)? = null,
    onApply: ((Route) -> Unit)? = null,
) {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    val recording by app.tracks.recording.collectAsStateWithLifecycle()
    var pending by remember(main, avoid) { mutableStateOf(true) }
    var backup by remember(main, avoid) { mutableStateOf<BackupRoute?>(null) }
    var saved by remember(main, avoid) { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember(main, avoid) { mutableStateOf(false) }
    LaunchedEffect(main, avoid) {
        backup = app.routes.backupRoute(main, avoid)
        pending = false
    }
    val heading = stringResource(R.string.route_alternate)
    val path = backup
    if (pending) {
        Text(heading + " · " + stringResource(R.string.rt_finding))
        LinearProgressIndicator()
    } else if (path == null) {
        Text(stringResource(R.string.route_no_alternate))
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.route_alternate_result, Geo.formatDistance(path.route.meters.toDouble()), path.overlap))
            if (failed) Text(stringResource(R.string.family_save_failed))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val file = saved
                if (file == null) {
                    TextButton(enabled = !saving, onClick = {
                        if (saving) return@TextButton
                        saving = true
                        scope.launch {
                            try {
                                val now = System.currentTimeMillis()
                                saved = withContext(Dispatchers.IO) {
                                    app.tracks.saveRoute("$heading · $destination", path.route.points.map {
                                        TrackPoint(it.latitude, it.longitude, 0.0, now)
                                    })?.name
                                }
                                failed = saved == null
                            } finally {
                                saving = false
                            }
                        }
                    }) { Text(stringResource(R.string.mp_route_save_title)) }
                } else if (onOpen != null) {
                    TextButton(enabled = !recording, onClick = { onOpen(file) }) { Text(stringResource(R.string.family_open_route)) }
                } else Text(stringResource(R.string.mp_route_saved))
                if (onApply != null) {
                    TextButton(enabled = !saving, onClick = { onApply(path.route) }) { Text(stringResource(R.string.detour_apply)) }
                }
            }
        }
    }
}
