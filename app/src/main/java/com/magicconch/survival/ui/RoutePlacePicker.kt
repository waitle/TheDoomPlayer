package com.magicconch.survival.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.magicconch.survival.R
import com.magicconch.survival.location.Geo
import com.magicconch.survival.location.Waypoint
import com.magicconch.survival.map.LatLong
import com.magicconch.survival.map.LegendItem
import com.magicconch.survival.map.PoiHit
import com.magicconch.survival.map.PoiSearch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import java.io.File

private const val MAX_SUGGESTIONS = 12
private const val SEARCH_DEBOUNCE_MS = 280L
private const val EXACT_NAME_RADIUS_METERS = 8_000.0

@Composable
internal fun RoutePlacePicker(
    endpoint: RouteEndpoint,
    files: List<File>,
    waypoints: List<Waypoint>,
    center: LatLong,
    labelOf: (LegendItem) -> String,
    myLocationAvailable: Boolean,
    onMyLocation: () -> Unit,
    onPickOnMap: () -> Unit,
    onPick: (LatLong, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val language = LocalResources.current.configuration.locales[0].language
    var query by remember(endpoint) { mutableStateOf("") }
    val text = query.trim()
    var submitted by remember(endpoint) { mutableStateOf<String?>(null) }
    val shouldSearch = files.isNotEmpty() && (text.length >= 2 || text.isNotEmpty() && text == submitted)
    var hits by remember(endpoint, text, files) { mutableStateOf(emptyList<PoiHit>()) }
    var searching by remember(endpoint, text, files) { mutableStateOf(shouldSearch) }
    var failed by remember(endpoint, text, files) { mutableStateOf(false) }
    val saved = remember(waypoints, text) {
        waypoints.asReversed().asSequence().filter { it.name.contains(text, ignoreCase = true) }.take(MAX_SUGGESTIONS).toList()
    }
    LaunchedEffect(endpoint, text, files, submitted, language) {
        if (!shouldSearch) return@LaunchedEffect
        searching = true
        failed = false
        if (text != submitted) delay(SEARCH_DEBOUNCE_MS)
        PoiSearch.updates(files, center, language, null, text, labelOf,
            limit = MAX_SUGGESTIONS, exactNameWithinMeters = EXACT_NAME_RADIUS_METERS)
            .catch { failed = true }
            .collect { hits = it.hits }
        searching = false
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val focus = LocalFocusManager.current
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 6.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) }
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it.take(40); submitted = null },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text(stringResource(endpoint.labelRes)) },
                        placeholder = { Text(stringResource(R.string.rt_search_place)) },
                        shape = RoundedCornerShape(16.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submitted = text; focus.clearFocus() }),
                        trailingIcon = if (query.isEmpty()) null else ({
                            IconButton(onClick = { query = ""; submitted = null }) { Icon(Icons.Default.Close, stringResource(R.string.lg_clear)) }
                        }),
                    )
                }
                if (searching) LinearProgressIndicator(Modifier.fillMaxWidth()) else HorizontalDivider()
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    if (text.isBlank()) {
                        if (myLocationAvailable) item {
                            PlaceOption(Icons.Default.MyLocation, stringResource(R.string.mp_my_location), onClick = onMyLocation)
                        }
                        item { PlaceOption(Icons.Default.Map, stringResource(R.string.rt_pick_on_map), onClick = onPickOnMap) }
                    }
                    items(saved, key = { "waypoint-${it.id}" }) { point ->
                        PlaceOption(Icons.Default.BookmarkBorder, point.name, distanceFrom(center, point.lat, point.lon)) {
                            onPick(LatLong(point.lat, point.lon), point.name)
                        }
                    }
                    items(hits, key = { "${it.lat},${it.lon}:${it.name}" }) { hit ->
                        PlaceOption(Icons.Default.Place, hit.name, Geo.formatDistance(hit.meters)) {
                            onPick(LatLong(hit.lat, hit.lon), hit.name)
                        }
                    }
                    if (hits.isEmpty() && saved.isEmpty() && !searching && text.isNotEmpty()) {
                        val status = when {
                            failed -> R.string.lg_failed
                            files.isEmpty() -> R.string.lg_need_map
                            shouldSearch -> R.string.lg_none_all
                            else -> null
                        }
                        if (status != null) item {
                            Text(stringResource(status), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium)
                            PlaceOption(Icons.Default.Map, stringResource(R.string.rt_pick_on_map), onClick = onPickOnMap)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaceOption(icon: ImageVector, title: String, distance: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().defaultMinSize(minHeight = 54.dp).clickable(onClick = onClick).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
        Text(title, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
        if (distance != null) Text(distance, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
    HorizontalDivider(Modifier.padding(start = 54.dp), color = MaterialTheme.colorScheme.outlineVariant)
}

private fun distanceFrom(center: LatLong, lat: Double, lon: Double) =
    Geo.formatDistance(Geo.distance(center.latitude, center.longitude, lat, lon))
