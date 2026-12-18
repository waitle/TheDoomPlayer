package com.magicconch.survival.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.location.Fix
import com.magicconch.survival.location.Geo
import com.magicconch.survival.map.LatLong
import com.magicconch.survival.map.ROUTE_AVOID_RADIUS_METERS
import com.magicconch.survival.map.RouteOutcome
import com.magicconch.survival.mesh.SituationRecord
import java.text.DateFormat
import java.util.Date

internal data class DetourPoint(
    val at: LatLong,
    val report: SituationRecord? = null,
    val roomName: String? = null,
)

@Composable
private fun DetourReport(point: DetourPoint) {
    Text(Geo.formatCoord(point.at.latitude, point.at.longitude, false))
    val report = point.report ?: return
    point.roomName?.let { Text(it) }
    val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(report.created))
    Text(stringResource(R.string.detour_author_time, report.nick, time))
    Text(report.text)
    Text(stringResource(R.string.obstruction_until,
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(report.suggestUntil))))
}

@Composable
internal fun DetourReportsDialog(reports: List<DetourPoint>, onSelect: (DetourPoint) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.detour_pick_report)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 280.dp)) {
                if (reports.isEmpty()) item { Text(stringResource(R.string.detour_report_changed)) }
                items(reports, key = { it.report!!.key }) { point ->
                    Column(
                        Modifier.fillMaxWidth().clickable { onSelect(point) }.padding(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) { DetourReport(point) }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

@Composable
internal fun DetourPreviewDialog(
    d: Directions,
    point: DetourPoint,
    start: Fix,
    current: Fix?,
    reportStillAvailable: Boolean,
    onDismiss: () -> Unit,
) {
    val routes = LocalApp.current.routes
    val version by routes.version.collectAsStateWithLifecycle()
    val goal = d.goal ?: return
    val mode = d.mode
    val comparison by produceState<Pair<RouteOutcome, RouteOutcome>?>(null, point, goal, mode, version, reportStillAvailable) {
        value = null
        if (!reportStillAvailable) return@produceState
        val from = LatLong(start.lat, start.lon)
        val original = routes.previewRoute(from, goal.first, mode)
        val alternate = routes.previewRoute(from, goal.first, mode, avoid = point.at)
        value = original to alternate
    }
    val original = (comparison?.first as? RouteOutcome.Found)?.route
    val alternate = (comparison?.second as? RouteOutcome.Found)?.route
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.detour_preview)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DetourReport(point)
                Text(stringResource(R.string.detour_radius, ROUTE_AVOID_RADIUS_METERS.toInt()))
                when {
                    !reportStillAvailable -> Text(stringResource(R.string.detour_report_changed))
                    comparison == null -> CircularProgressIndicator()
                    comparison?.second is RouteOutcome.NoData -> Text(stringResource(R.string.rt_no_data))
                    alternate == null -> Text(stringResource(R.string.detour_unavailable))
                    original == null -> Text(stringResource(R.string.detour_result_only, Geo.formatDistance(alternate.meters.toDouble())))
                    else -> Text(
                        stringResource(
                            R.string.detour_compare,
                            Geo.formatDistance(original.meters.toDouble()),
                            Geo.formatDistance(alternate.meters.toDouble()),
                        )
                    )
                }
                if (alternate != null && reportStillAvailable) Text(stringResource(R.string.detour_caution))
            }
        },
        confirmButton = {
            if (current != null && alternate != null && reportStillAvailable) {
                TextButton(
                    enabled = !d.rerouting && d.route != null,
                    onClick = {
                        if (point.report?.activeObstruction(System.currentTimeMillis()) != false) {
                            d.acceptDetour(point, alternate, current)
                            onDismiss()
                        }
                    },
                ) { Text(stringResource(R.string.detour_apply)) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}
