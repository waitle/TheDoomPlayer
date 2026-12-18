package com.magicconch.survival.tools

import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.location.Geo
import com.magicconch.survival.power.PowerCost
import com.magicconch.survival.map.LatLong
import com.magicconch.survival.map.RouteOutcome
import com.magicconch.survival.ui.Button
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.MapFocus
import com.magicconch.survival.ui.OutlinedButton
import com.magicconch.survival.ui.SectionTitle
import com.magicconch.survival.ui.ToolTitle
import kotlinx.coroutines.launch

internal enum class DrillStep(@StringRes val title: Int, @StringRes val task: Int) {
    MEETING(R.string.drill_meeting, R.string.drill_meeting_task),
    CONTACT(R.string.drill_contact, R.string.drill_contact_task),
    SUPPLIES(R.string.drill_supplies, R.string.drill_supplies_task),
    POWER(R.string.drill_power, R.string.drill_power_task),
    ROUTE(R.string.drill_route, R.string.drill_route_task),
    DECISION(R.string.tool_training, R.string.tool_training_sub),
}

// Situation summaries adapted from 통합_30000건_행동요령.csv. Answers come from the in-app training bank.
internal enum class DrillScenario(
    @StringRes val title: Int,
    @StringRes val description: Int,
    val questionId: String?,
    val steps: List<DrillStep>,
) {
    OUTAGE(R.string.drill_outage, R.string.drill_scenario, null, listOf(
        DrillStep.MEETING, DrillStep.CONTACT, DrillStep.SUPPLIES, DrillStep.POWER, DrillStep.ROUTE,
    )),
    // DP-000043
    EARTHQUAKE(R.string.ch_guide_earthquake, R.string.drill_quake_scene, "quake-after", listOf(
        DrillStep.DECISION, DrillStep.CONTACT, DrillStep.MEETING, DrillStep.ROUTE,
    )),
    // DP-000077
    FLOOD(R.string.ch_guide_flood, R.string.drill_flood_scene, "flood-walk", listOf(
        DrillStep.DECISION, DrillStep.POWER, DrillStep.CONTACT, DrillStep.SUPPLIES,
    )),
    // DP-000047
    LOST(R.string.hm_sit_e_lost_hiker, R.string.drill_lost_scene, "dusk", listOf(
        DrillStep.DECISION, DrillStep.SUPPLIES, DrillStep.POWER, DrillStep.CONTACT,
    ));

    val resultKey get() = if (questionId == null) DrillResult.KEY else "${DrillResult.KEY}_$questionId"

    fun correctStepMask(index: Int) = 1 shl steps[index].ordinal
}

internal fun drillStock(items: List<Supply>, now: Long): Supply? = items.firstOrNull { item ->
    item.category in setOf("식수", "식량") && item.qty.isFinite() && item.qty > 0 &&
        (item.expiry.isBlank() || (daysLeft(item.expiry, now) ?: -1) >= 0)
}

internal data class DrillResult(val completed: Int, val elapsedSeconds: Long) {
    fun did(step: DrillStep): Boolean = completed and (1 shl step.ordinal) != 0
    val count get() = DrillStep.entries.count(::did)
    fun encode(): String = "$completed,$elapsedSeconds"

    companion object {
        const val KEY = "disaster_drill_last"
        fun decode(raw: String?): DrillResult? {
            val parts = raw?.split(',') ?: return null
            if (parts.size != 2) return null
            val mask = parts[0].toIntOrNull()?.takeIf { it in 0 until (1 shl DrillStep.entries.size) } ?: return null
            val elapsed = parts[1].toLongOrNull()?.takeIf { it >= 0 } ?: return null
            return DrillResult(mask, elapsed)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DisasterDrillScreen(onNav: (String) -> Unit) {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    var startedAt by rememberSaveable { mutableLongStateOf(-1L) }
    var finishedIn by rememberSaveable { mutableLongStateOf(-1L) }
    var index by rememberSaveable { mutableIntStateOf(0) }
    var completed by rememberSaveable { mutableIntStateOf(0) }
    var opened by rememberSaveable { mutableStateOf(false) }
    var routeMeters by rememberSaveable { mutableIntStateOf(0) }
    var routeError by rememberSaveable { mutableIntStateOf(0) }
    var calculating by remember { mutableStateOf(false) }
    val maps by app.maps.installed.collectAsStateWithLifecycle()
    val waypoints by app.waypoints.items.collectAsStateWithLifecycle()
    val supplies by app.supplies.items.collectAsStateWithLifecycle()
    val plan = FamilyPlan.load(app.prefs)
    val (near, alternate) = plan.points(waypoints)
    val stock = drillStock(supplies, System.currentTimeMillis())
    val hasSupplies = stock != null
    var scenario by rememberSaveable { mutableStateOf(DrillScenario.OUTAGE) }
    val modules = rememberTrainingModules()
    val question = remember(scenario, modules) {
        modules.flatMap { it.questions }.firstOrNull { it.id == scenario.questionId }
    }
    val count = scenario.steps.size
    var practiceMessage by rememberSaveable { mutableStateOf("") }
    var answer by rememberSaveable { mutableStateOf<String?>(null) }
    val needsLocations = DrillStep.MEETING in scenario.steps
    val needsStock = DrillStep.SUPPLIES in scenario.steps
    val scroll = rememberScrollState()
    LaunchedEffect(startedAt, index) { scroll.scrollTo(0) }

    fun record(did: Boolean) {
        if (index !in scenario.steps.indices) return
        if (did) completed = completed or scenario.correctStepMask(index)
        answer = null
        practiceMessage = ""
        index++
        opened = false
        if (index == count) {
            finishedIn = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L) / 1000L
            app.prefs.putString(scenario.resultKey, DrillResult(completed, finishedIn).encode())
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ToolTitle(stringResource(R.string.tool_drill))
        if (startedAt < 0) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DrillScenario.entries.forEach { option ->
                    FilterChip(selected = option == scenario, onClick = { scenario = option },
                        label = { Text(stringResource(option.title)) })
                }
            }
        }
        Text(stringResource(scenario.description))
        Text(stringResource(R.string.drill_local), style = MaterialTheme.typography.bodySmall)
        when {
            startedAt < 0 -> {
                DrillResult.decode(app.prefs.getString(scenario.resultKey))?.let { last ->
                    Text(stringResource(R.string.drill_last, last.count, count, last.elapsedSeconds))
                }
                Button(onClick = { startedAt = SystemClock.elapsedRealtime() }) {
                    Text(stringResource(R.string.drill_start))
                }
            }
            finishedIn >= 0 -> {
                val result = DrillResult(completed, finishedIn)
                InfoCard {
                    SectionTitle(stringResource(R.string.drill_result))
                    Text(stringResource(R.string.drill_summary, result.count, count, result.elapsedSeconds))
                    scenario.steps.filterNot(result::did).forEach { step ->
                        Text(stringResource(R.string.drill_skipped, stringResource(step.title)))
                    }
                }
                val hasGap = (needsLocations && (maps.isEmpty() || near == null || alternate == null)) ||
                    (needsStock && !hasSupplies) || routeError != 0
                if (hasGap) InfoCard {
                    SectionTitle(stringResource(R.string.drill_prepare))
                    if (needsLocations && maps.isEmpty()) Text(stringResource(R.string.drill_missing_map))
                    if (needsLocations && (near == null || alternate == null)) Text(stringResource(R.string.drill_missing_meeting))
                    if (needsStock && !hasSupplies) Text(stringResource(R.string.drill_need_food))
                    if (routeError != 0) Text(stringResource(routeError))
                    TextButton(onClick = { onNav("tool/readiness") }) { Text(stringResource(R.string.tool_readiness)) }
                }
                OutlinedButton(onClick = {
                    startedAt = SystemClock.elapsedRealtime()
                    index = 0
                    completed = 0
                    finishedIn = -1L
                    opened = false
                    routeMeters = 0
                    routeError = 0
                }) { Text(stringResource(R.string.drill_retry)) }
                TextButton(onClick = {
                    startedAt = -1L
                    finishedIn = -1L
                    index = 0
                    completed = 0
                    routeMeters = 0
                    routeError = 0
                }) {
                    Text(stringResource(R.string.train_menu))
                }
            }
            else -> {
                val step = scenario.steps[index]
                val pointLabel = near?.let { Geo.formatCoord(it.lat, it.lon, app.prefs.coordDms) }
                val amount = stock?.let { qtyText(it.qty, it.unit) }
                val higherPower = stringResource(if (PowerCost.TRANSFER > PowerCost.MESH) R.string.opt_f_transfer else R.string.opt_f_mesh)
                val expected = when (step) {
                    DrillStep.MEETING -> pointLabel
                    DrillStep.SUPPLIES -> amount
                    DrillStep.POWER -> higherPower
                    DrillStep.DECISION -> question?.let { it.options[it.answer] }
                    else -> null
                }
                val canComplete = when (step) {
                    DrillStep.CONTACT -> opened && practiceMessage.isNotBlank()
                    DrillStep.ROUTE -> routeMeters > 0
                    DrillStep.DECISION -> expected != null && answer == expected
                    else -> opened && expected != null && answer == expected
                }
                Text(stringResource(R.string.drill_progress, index + 1, count))
                LinearProgressIndicator(progress = { index.toFloat() / count }, modifier = Modifier.fillMaxWidth())
                InfoCard {
                    SectionTitle(stringResource(step.title))
                    if (step != DrillStep.DECISION) Text(stringResource(step.task))
                    if (step == DrillStep.CONTACT) {
                        OutlinedTextField(
                            value = practiceMessage, onValueChange = { practiceMessage = it.take(160); opened = false },
                            label = { Text(stringResource(R.string.ms_message_hint)) }, maxLines = 3,
                        )
                        if (opened) Text(stringResource(R.string.drill_local_waiting, practiceMessage))
                    }
                    if (step == DrillStep.SUPPLIES) {
                        if (stock == null) Text(stringResource(R.string.drill_need_food))
                        else Text(stock.name + stock.location.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty())
                    }
                    if (step == DrillStep.ROUTE && routeMeters > 0) {
                        Text(stringResource(R.string.drill_route_result, Geo.formatDistance(routeMeters.toDouble())))
                    }
                    if (step == DrillStep.ROUTE && routeError != 0) {
                        Text(stringResource(routeError), color = MaterialTheme.colorScheme.error)
                    }
                    if (step != DrillStep.DECISION) Button(
                        enabled = !calculating && (step != DrillStep.CONTACT || practiceMessage.isNotBlank()),
                        onClick = {
                            when (step) {
                                DrillStep.MEETING -> {
                                    val point = near
                                    if (point == null) onNav("tool/family")
                                    else {
                                        opened = true
                                        MapFocus.pending.value = MapFocus.Place(point.id)
                                        onNav("tool/drill/map")
                                    }
                                }
                                DrillStep.DECISION -> Unit
                                DrillStep.CONTACT -> opened = true
                                DrillStep.SUPPLIES -> {
                                    opened = true
                                    onNav("tool/supplies")
                                }
                                DrillStep.POWER -> {
                                    opened = true
                                    onNav("tool/optimize")
                                }
                                DrillStep.ROUTE -> {
                                    if (near == null || alternate == null) {
                                        onNav("tool/family")
                                    } else if (!calculating) {
                                        calculating = true
                                        routeMeters = 0
                                        routeError = 0
                                        scope.launch {
                                            try {
                                                val result = app.routes.checkWalkingRoute(
                                                    LatLong(near.lat, near.lon), LatLong(alternate.lat, alternate.lon),
                                                )
                                                when (result) {
                                                    is RouteOutcome.Found -> {
                                                        opened = true
                                                        routeMeters = result.route.meters
                                                    }
                                                    is RouteOutcome.NoData -> routeError = R.string.family_route_data
                                                    is RouteOutcome.NotFound -> routeError = R.string.family_route_unavailable
                                                }
                                            } finally {
                                                calculating = false
                                            }
                                        }
                                    }
                                }
                            }
                        },
                    ) {
                        val action = when (step) {
                            DrillStep.CONTACT -> R.string.drill_simulate
                            DrillStep.ROUTE -> when {
                                calculating -> R.string.family_planning
                                near == null || alternate == null -> R.string.tool_family
                                else -> R.string.drill_check_route
                            }
                            else -> R.string.drill_open_tool
                        }
                        Text(stringResource(action))
                    }
                    if (step == DrillStep.DECISION && question == null) Text(stringResource(R.string.train_missing))
                    if (expected != null && (opened || step == DrillStep.DECISION)) {
                        val choices = when (step) {
                            DrillStep.MEETING -> {
                                Text(stringResource(R.string.drill_which_coord))
                                val other = alternate ?: waypoints.firstOrNull { it.id != near?.id }
                                listOfNotNull(expected, other?.let { Geo.formatCoord(it.lat, it.lon, app.prefs.coordDms) })
                            }
                            DrillStep.SUPPLIES -> {
                                Text(stringResource(R.string.drill_which_qty))
                                val item = requireNotNull(stock)
                                listOf(expected, qtyText(0.0, item.unit), qtyText(item.qty * 2, item.unit))
                            }
                            DrillStep.POWER -> {
                                Text(stringResource(R.string.drill_which_power))
                                listOf(stringResource(R.string.opt_f_mesh), stringResource(R.string.opt_f_transfer))
                            }
                            DrillStep.DECISION -> {
                                val prompt = requireNotNull(question)
                                Text(prompt.question)
                                prompt.options
                            }
                            else -> emptyList()
                        }
                        val ordered = remember(choices, startedAt) { choices.distinct().shuffled(kotlin.random.Random(startedAt)) }
                        ordered.forEach { choice ->
                            OutlinedButton(onClick = { answer = choice }, modifier = Modifier.fillMaxWidth()) { Text(choice) }
                        }
                        if (answer != null) {
                            Text(stringResource(if (answer == expected) R.string.train_right else R.string.train_wrong))
                            if (step == DrillStep.DECISION && question != null) Text(question.explain)
                        }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = canComplete && !calculating, onClick = { record(true) }) { Text(stringResource(R.string.drill_done)) }
                    TextButton(enabled = !calculating, onClick = { record(false) }) { Text(stringResource(R.string.drill_skip)) }
                }
            }
        }
    }
}
