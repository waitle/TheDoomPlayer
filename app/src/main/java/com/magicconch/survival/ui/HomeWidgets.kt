package com.magicconch.survival.ui

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import com.magicconch.survival.tools.SupplyFilter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.ToggleOn
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WbTwilight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.location.Geo
import com.magicconch.survival.mesh.RoomKind
import com.magicconch.survival.tools.RadioPlayer
import com.magicconch.survival.tools.SupplyLogic
import com.magicconch.survival.tools.TimerItem
import com.magicconch.survival.tools.Timers
import com.magicconch.survival.walkie.WalkieEngine
import kotlinx.coroutines.delay

/** 위젯 목록과 설정에서 쓰는 위젯 그림. */
fun widgetIcon(w: HomeWidget): ImageVector = when (w) {
    HomeWidget.CONTROL -> Icons.Default.Dashboard
    HomeWidget.DISASTER -> Icons.Default.ToggleOn
    HomeWidget.QUICK_TOOLS -> Icons.Default.Apps
    HomeWidget.DIARY -> Icons.Default.EditNote
    HomeWidget.AI -> Icons.Default.Psychology
    HomeWidget.BAROMETER -> Icons.Default.Speed
    HomeWidget.MINIMAP -> Icons.Default.Map
    HomeWidget.SUPPLIES -> Icons.Default.Inventory2
    HomeWidget.TIMER -> Icons.Default.Timer
    HomeWidget.MESSENGER -> Icons.Default.Chat
    HomeWidget.ACTIVE -> Icons.Default.Sensors
    HomeWidget.SITUATIONS -> Icons.Default.Warning
    HomeWidget.LOCATION -> Icons.Default.MyLocation
    HomeWidget.SUN -> Icons.Default.WbTwilight
    HomeWidget.WALKIE -> Icons.Default.RecordVoiceOver
}

/** 위젯 하나를 받은 크기([width] × [height])에 맞춰 그린다. */
@Composable
fun HomeWidgetContent(slot: WidgetSlot, width: Dp, height: Dp, onNav: (String) -> Unit, onAsk: (String) -> Unit) {
    val fill = Modifier.fillMaxSize()
    when (slot.widget) {
        HomeWidget.CONTROL -> ControlDashboard(onNav, twoRows = slot.h >= 2, modifier = fill.tourTarget(TourTarget.STATUS))
        HomeWidget.DISASTER -> WidgetCard(fill) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { DisasterModeRow(showType = false) } }
        HomeWidget.QUICK_TOOLS -> QuickToolRow(width.value.toInt(), slot.h, onNav, fill.tourTarget(TourTarget.QUICK_TOOLS))
        HomeWidget.DIARY -> DiaryRow(onNav, fill)
        HomeWidget.AI -> AskField(onAsk, fill)
        HomeWidget.BAROMETER -> BarometerWidget(slot.h, onNav, fill)
        HomeWidget.MINIMAP -> MapPanel(fill, onNav)
        HomeWidget.SUPPLIES -> SuppliesWidget(slot.h, onNav, fill)
        HomeWidget.TIMER -> TimerWidget(slot.h, onNav, fill)
        HomeWidget.MESSENGER -> MessengerWidget(slot.h, onNav, fill)
        HomeWidget.ACTIVE -> ActiveWidget(onNav, fill)
        HomeWidget.SITUATIONS -> SituationTiles(onNav, fill, fill = true)
        HomeWidget.LOCATION -> LocationWidget(slot.h, onNav, fill)
        HomeWidget.SUN -> SunWidget(onNav, fill)
        HomeWidget.WALKIE -> WalkiePanel(fill, onNav)
    }
}

/** 위젯 바탕. [onClick] 이 있으면 바탕 전체가 그 기능의 화면으로 가는 버튼이다. */
@Composable
private fun WidgetCard(modifier: Modifier, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val color = saverFill(MaterialTheme.colorScheme.surfaceVariant)
    if (onClick != null) Surface(onClick = onClick, shape = shape, color = color, contentColor = MaterialTheme.colorScheme.onSurface, modifier = modifier) { content() }
    else Surface(shape = shape, color = color, contentColor = MaterialTheme.colorScheme.onSurface, modifier = modifier) { content() }
}

/** 위젯 머리 줄: 그림·이름·오른쪽 끝의 짧은 상태. */
@Composable
private fun WidgetHeader(w: HomeWidget, status: String? = null, statusColor: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(widgetIcon(w), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        Text(stringResource(w.title), fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(status.orEmpty(), Modifier.weight(1f), fontSize = 12.sp, color = statusColor, textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---------- 기압계 ----------

/**
 * 현재 기압과 최근 기록 그래프. 홈이 보이는 동안만 센서를 연다(기압 센서는 전기를 거의 쓰지 않는다).
 * 화면이 꺼져도 기록을 쌓으려면 고도계 화면에서 백그라운드 기록을 켠다.
 */
@Composable
private fun BarometerWidget(rows: Int, onNav: (String) -> Unit, modifier: Modifier) {
    val app = LocalApp.current
    val monitor = app.altimeter
    if (monitor.available) LifecycleStartEffect(Unit) {
        monitor.hold(BARO_HOLD)
        onStopOrDispose { monitor.release(BARO_HOLD) }
    }
    val pressure by monitor.pressure.collectAsStateWithLifecycle()
    val history by monitor.history.collectAsStateWithLifecycle()
    val now = rememberNow(60_000L)
    val windowH = if (rows >= 3) 24 else 12
    val points = remember(history, now, windowH) { history.filter { it.first >= now - windowH * 3_600_000L } }
    val trend = remember(history, now) { pressureDelta(history, now, 3) }
    WidgetCard(modifier, onClick = { onNav("tool/altimeter") }) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (!monitor.available) {
                WidgetHeader(HomeWidget.BAROMETER)
                Text(stringResource(R.string.hg_baro_none), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            val value = if (pressure > 0f) "%.1f hPa".format(pressure) else stringResource(R.string.hg_baro_wait)
            // 3시간에 3 hPa 넘게 떨어지면 날씨가 나빠질 수 있는 신호라 눈에 띄게 칠한다.
            val trendColor = when {
                trend == null -> MaterialTheme.colorScheme.onSurfaceVariant
                trend <= -3f -> Sos
                trend <= -1f -> Amber
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            val trendText = trend?.let { stringResource(R.string.hg_baro_trend, it) }
            if (rows <= 1) {
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(value, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(trendText ?: stringResource(R.string.hg_w_baro), fontSize = 12.sp, color = trendColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (points.size >= 2) PressureChart(points, now, windowH, Modifier.weight(1f).fillMaxHeight().padding(vertical = 4.dp))
                }
            } else {
                WidgetHeader(HomeWidget.BAROMETER, trendText, trendColor)
                Text(value, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                if (points.size >= 2) {
                    PressureChart(points, now, windowH, Modifier.fillMaxWidth().weight(1f))
                    Text(stringResource(R.string.hg_baro_hours, windowH), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text(stringResource(R.string.hg_baro_history_hint), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private const val BARO_HOLD = "home_widget"

/** [hours] 시간 전과 지금의 기압 차(hPa). 그만큼 오래된 기록이 없으면 null. */
internal fun pressureDelta(history: List<Pair<Long, Float>>, now: Long, hours: Int): Float? {
    val last = history.lastOrNull() ?: return null
    val from = now - hours * 3_600_000L
    // 기준 시각 앞뒤 20분 안의 기록만 믿는다.
    val past = history.minByOrNull { kotlin.math.abs(it.first - from) }?.takeIf { kotlin.math.abs(it.first - from) <= 20 * 60_000L } ?: return null
    return last.second - past.second
}

@Composable
private fun PressureChart(points: List<Pair<Long, Float>>, now: Long, windowH: Int, modifier: Modifier) {
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier) {
        val start = now - windowH * 3_600_000L
        val lo = points.minOf { it.second } - 0.5f
        val hi = points.maxOf { it.second } + 0.5f
        val span = (hi - lo).coerceAtLeast(1f)
        fun x(t: Long) = ((t - start).toFloat() / (now - start)).coerceIn(0f, 1f) * size.width
        fun y(v: Float) = size.height - (v - lo) / span * size.height
        drawLine(grid, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
        val path = Path()
        points.forEachIndexed { i, (t, v) -> if (i == 0) path.moveTo(x(t), y(v)) else path.lineTo(x(t), y(v)) }
        drawPath(path, line, style = Stroke(width = 2.dp.toPx()))
        val (lt, lv) = points.last()
        drawCircle(line, 3.dp.toPx(), Offset(x(lt), y(lv)))
    }
}

// ---------- 물품 현황판 ----------

@Composable
private fun SuppliesWidget(rows: Int, onNav: (String) -> Unit, modifier: Modifier) {
    val app = LocalApp.current
    val items by app.supplies.items.collectAsStateWithLifecycle()
    val days = app.prefs.supplyExpiryDays.toLong()
    val formula by app.supplies.formula.collectAsStateWithLifecycle()
    val expiring = items.filter { SupplyLogic.isExpiring(it, days = days) }
    val low = items.filter { SupplyLogic.isLow(it) }
    // 하루 소모량을 적어 둔 식수·식량만 며칠 버틸지 셀 수 있다.
    fun daysOf(category: String): Int? = items.filter { it.category == category }.mapNotNull { com.magicconch.survival.tools.SupplyMath.daysOfSupply(it, formula) }
        .takeIf { it.isNotEmpty() }?.sum()?.toInt()
    val water = daysOf("식수")
    val food = daysOf("식량")
    WidgetCard(modifier, onClick = { onNav("tool/supplies") }) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (rows >= 2) WidgetHeader(HomeWidget.SUPPLIES)
            if (items.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                    Text(stringResource(R.string.hg_sup_empty), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                return@Column
            }
            // 칸마다 세로로 꽉 채워 누를 자리를 넓힌다. 글자만 눌리면 조금 비껴 눌렀을 때 카드 전체가 눌려 걸러지지 않은 목록이 열린다.
            Row(Modifier.fillMaxWidth().then(if (rows >= 2) Modifier.height(IntrinsicSize.Min) else Modifier.fillMaxHeight()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                // 칸마다 누르면 물품 화면을 그 칩(임박·부족·식수·식량)을 고른 채로 연다.
                fun open(filter: String) = onNav(SupplyFilter.route(filter))
                SupplyStat(items.size.toString(), stringResource(R.string.hg_sup_total), null, Modifier.weight(1f)) { onNav("tool/supplies") }
                SupplyStat(expiring.size.toString(), stringResource(R.string.hg_sup_expiring), if (expiring.isNotEmpty()) Amber else null, Modifier.weight(1f)) { open(SupplyFilter.EXPIRING) }
                SupplyStat(low.size.toString(), stringResource(R.string.hg_sup_low), if (low.isNotEmpty()) Sos else null, Modifier.weight(1f)) { open(SupplyFilter.LOW) }
                SupplyStat(water?.let { stringResource(R.string.hg_sup_days, it) } ?: "-", stringResource(R.string.hg_sup_water), if (water != null && water < formula.targetDays) Sos else null, Modifier.weight(1f)) { open(SupplyFilter.WATER) }
                SupplyStat(food?.let { stringResource(R.string.hg_sup_days, it) } ?: "-", stringResource(R.string.hg_sup_food), if (food != null && food < formula.targetDays) Sos else null, Modifier.weight(1f)) { open(SupplyFilter.FOOD) }
            }
            if (rows >= 2) {
                val problems = (expiring + low).distinctBy { it.id }
                Text(
                    if (problems.isEmpty()) stringResource(R.string.hg_sup_ok) else problems.take(4).joinToString(" · ") { it.name },
                    fontSize = 12.sp, color = if (problems.isEmpty()) Moss else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SupplyStat(value: String, label: String, tint: Color?, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.fillMaxHeight().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(value, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = tint ?: MaterialTheme.colorScheme.onSurface, maxLines = 1)
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---------- 빠른 타이머 ----------

private val TIMER_PRESETS = listOf(1, 3, 5, 10, 30)

/**
 * 한 번 눌러 시작하는 타이머. 타이머 화면과 같은 목록([Timers])을 쓰므로 여기서 건 타이머도 화면을 벗어나면 시스템 알람으로 울린다.
 * 돌아가는 타이머가 있을 때만 1초마다 다시 그린다.
 */
@Composable
private fun TimerWidget(rows: Int, onNav: (String) -> Unit, modifier: Modifier) {
    val ctx = LocalContext.current
    val res = LocalResources.current
    val timers = Timers.list.filter { !it.countUp }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    // 알람은 시스템이 울리므로 화면이 안 보이는 동안은 돌지 않고, 다시 보이면 바로 맞춘다.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(timers.size, lifecycle) {
        if (timers.isEmpty()) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                now = SystemClock.elapsedRealtime()
                delay(1_000L)
            }
        }
    }
    fun remaining(t: TimerItem): String {
        val sec = ((t.endAt - now) / 1000).coerceAtLeast(0)
        return if (sec >= 3600) "%d:%02d:%02d".format(sec / 3600, sec / 60 % 60, sec % 60) else "%02d:%02d".format(sec / 60, sec % 60)
    }
    WidgetCard(modifier) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val shownTimers = timers.take(if (rows <= 1) 1 else rows - 1)
            shownTimers.forEach { t ->
                val done = t.done || now >= t.endAt
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().then(if (rows <= 1) Modifier.fillMaxHeight() else Modifier)) {
                    Icon(Icons.Default.Timer, null, Modifier.size(18.dp), tint = if (done) Sos else MaterialTheme.colorScheme.primary)
                    Text(t.label, Modifier.weight(1f).padding(start = 6.dp), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (done) stringResource(R.string.hg_timer_done) else remaining(t),
                        fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = if (done) Sos else MaterialTheme.colorScheme.onSurface,
                    )
                    IconButton(onClick = { Timers.remove(ctx, t) }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Close, stringResource(R.string.common_delete), Modifier.size(18.dp))
                    }
                }
            }
            if (rows >= 2 || shownTimers.isEmpty()) {
                Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (shownTimers.isEmpty()) Icon(Icons.Default.AccessTime, stringResource(R.string.hg_w_timer), Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                    LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(TIMER_PRESETS) { m ->
                            Surface(
                                onClick = {
                                    ctx.tick()
                                    Timers.add(ctx, TimerItem(res.getString(R.string.hg_timer_label, m), SystemClock.elapsedRealtime() + m * 60_000L))
                                },
                                shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            ) {
                                Text(stringResource(R.string.hg_timer_min, m), Modifier.padding(horizontal = 12.dp, vertical = 10.dp), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    Surface(onClick = { onNav("tool/timer") }, shape = CircleShape, color = Color.Transparent) {
                        Text("···", Modifier.padding(8.dp), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

// ---------- 메신저 즐겨찾기 ----------

/** 별표한 친구. 별표한 친구가 없으면 최근 대화방을 대신 보여 주고 별표하는 법을 알려 준다. */
@Composable
private fun MessengerWidget(rows: Int, onNav: (String) -> Unit, modifier: Modifier) {
    val app = LocalApp.current
    val all by app.mesh.rooms.collectAsStateWithLifecycle()
    val rooms = all.filterNot { it.room.isInternal }
    val favorites = rooms.filter { it.room.kind == RoomKind.DM && it.room.favorite }
    val shown = favorites.ifEmpty { rooms.sortedByDescending { it.last?.timestamp ?: 0L } }
    WidgetCard(modifier) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (rows >= 2) {
                Box(Modifier.fillMaxWidth()) {
                    Surface(onClick = { onNav("tool/mesh") }, color = Color.Transparent) {
                        WidgetHeader(HomeWidget.MESSENGER, if (favorites.isEmpty() && shown.isNotEmpty()) stringResource(R.string.hg_msg_recent) else null)
                    }
                }
            }
            if (shown.isEmpty()) {
                Text(stringResource(R.string.hg_msg_empty), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            if (rows <= 1) {
                LazyRow(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    items(shown, key = { it.room.id }) { s -> FriendChip(s.room.displayName, s.unread, s.room.kind == RoomKind.DM && s.room.favorite) { onNav("mesh/room/${s.room.id}") } }
                }
            } else {
                LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(shown, key = { it.room.id }) { s ->
                        Surface(onClick = { onNav("mesh/room/${s.room.id}") }, shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.background.copy(alpha = 0.5f)) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(if (s.room.kind == RoomKind.DM && s.room.favorite) "⭐" else if (s.room.kind == RoomKind.DM) "👤" else "👥", fontSize = 14.sp)
                                Column(Modifier.weight(1f)) {
                                    Text(s.room.displayName, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    s.last?.let { Text(it.text, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                }
                                if (s.unread > 0) UnreadBadge(s.unread)
                            }
                        }
                    }
                    if (favorites.isEmpty()) item {
                        Text(stringResource(R.string.hg_msg_none), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun FriendChip(name: String, unread: Int, favorite: Boolean, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.background.copy(alpha = 0.5f)) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (favorite) "⭐" else "💬", fontSize = 13.sp)
            Text(name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            if (unread > 0) UnreadBadge(unread)
        }
    }
}

@Composable
private fun UnreadBadge(n: Int) {
    Surface(shape = CircleShape, color = Sos, contentColor = Color.White) {
        Text(if (n > 99) "99+" else n.toString(), Modifier.padding(horizontal = 7.dp, vertical = 2.dp), fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

// ---------- 작동 중인 기능 ----------

private class Running(val label: String, val route: String, val color: Color)

/**
 * 지금 켜져 있어 전기를 쓰거나 밖으로 신호를 내는 기능과 센서. 하나를 누르면 그 기능의 화면으로 가서 끌 수 있다.
 * 켜 둔 것을 잊어 배터리가 닳거나 신호가 계속 나가는 일을 막는다.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveWidget(onNav: (String) -> Unit, modifier: Modifier) {
    val app = LocalApp.current
    val requests by app.location.activeRequests.collectAsStateWithLifecycle()
    val recording by app.tracks.recording.collectAsStateWithLifecycle()
    val tx by app.beacon.tx.collectAsStateWithLifecycle()
    val listen by app.beacon.listen.collectAsStateWithLifecycle()
    val mesh by app.mesh.status.collectAsStateWithLifecycle()
    val baro by app.altimeter.enabled.collectAsStateWithLifecycle()
    val checkIn by app.checkIn.state.collectAsStateWithLifecycle()
    val saver by app.power.active.collectAsStateWithLifecycle()
    val disaster by app.disasterMode.active.collectAsStateWithLifecycle()
    val timers = Timers.list.count { !it.countUp && !it.done }
    val warn = Amber
    val on = Moss
    val list = buildList {
        if (com.magicconch.survival.tools.SosSignal.active) add(Running(stringResource(R.string.hg_act_sos), "tool/sos", Sos))
        if (tx != null) add(Running(stringResource(R.string.hg_act_beacon_tx), "tool/beacon", Sos))
        if (checkIn.phase != com.magicconch.survival.safety.CheckInPhase.OFF) add(Running(stringResource(R.string.hg_act_checkin), "tool/checkin", warn))
        if (recording) add(Running(stringResource(R.string.hg_act_track), "map", warn))
        if (requests.isNotEmpty()) add(Running(stringResource(R.string.hg_act_gps), "locate", warn))
        if (WalkieEngine.role != WalkieEngine.Role.IDLE) add(Running(stringResource(R.string.hg_act_walkie), "tool/walkie", warn))
        if (RadioPlayer.active) add(Running(stringResource(R.string.hg_act_radio), "tool/radio", warn))
        if (mesh.enabled) add(Running(stringResource(R.string.hg_act_mesh), "tool/mesh", on))
        if (listen) add(Running(stringResource(R.string.hg_act_beacon_rx), "tool/beacon", on))
        if (baro) add(Running(stringResource(R.string.hg_act_baro), "tool/altimeter", on))
        if (timers > 0) add(Running(stringResource(R.string.hg_act_timer, timers), "tool/timer", on))
        if (disaster) add(Running(stringResource(R.string.hg_act_disaster), "settings/general", Sos))
        if (saver) add(Running(stringResource(R.string.hg_act_saver), "settings/power", on))
    }
    WidgetCard(modifier) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (list.isEmpty()) {
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Sensors, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(R.string.hg_active_none), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                return@Column
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                list.forEach { r ->
                    Surface(onClick = { onNav(r.route) }, shape = RoundedCornerShape(10.dp), color = r.color.copy(alpha = 0.18f), contentColor = MaterialTheme.colorScheme.onSurface) {
                        Row(Modifier.padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(Modifier.size(8.dp).padding(0.dp)) { Surface(shape = CircleShape, color = r.color, modifier = Modifier.fillMaxSize()) {} }
                            Text(r.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

// ---------- 내 위치 ----------

/** 마지막으로 잡힌 내 위치와 구조대에 읽어 줄 문장 복사·공유. 홈은 위치를 새로 받지 않는다. 누르면 위치 확인 화면으로 간다. */
@Composable
private fun LocationWidget(rows: Int, onNav: (String) -> Unit, modifier: Modifier) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val fix by app.location.fix.collectAsStateWithLifecycle()
    rememberNow(30_000L)
    val clipLabel = stringResource(R.string.hm_locate_clip_label)
    WidgetCard(modifier, onClick = { onNav("locate") }) {
        val f = fix
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp).fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            if (f == null) {
                Icon(Icons.Default.MyLocation, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.hg_loc_none), Modifier.padding(start = 8.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Row
            }
            val age = staleFixAgeMs(f.ageMs())
            Column(Modifier.weight(1f)) {
                Text(Geo.formatCoord(f.lat, f.lon, app.prefs.coordDms), fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val acc = if (f.accuracy >= 0) stringResource(R.string.hg_loc_acc, f.accuracy.toInt()) else ""
                val ageText = age?.let { stringResource(it.res, it.value) }
                Text(listOfNotNull(acc.ifEmpty { null }, ageText, if (rows >= 2) "${f.alt.toInt()} m" else null).joinToString(" · "),
                    fontSize = 12.sp, color = if (age != null) Amber else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            val sentence = { Geo.rescueSentence(ctx, f.lat, f.lon, f.accuracy.takeIf { it >= 0 }, f.alt, age) }
            IconButton(onClick = { ctx.copyText(clipLabel, sentence()) }) { Icon(Icons.Default.ContentCopy, stringResource(R.string.hm_locate_copy)) }
            IconButton(onClick = { ctx.shareText(sentence() + " https://maps.google.com/?q=${f.lat},${f.lon}") }) { Icon(Icons.Default.Share, stringResource(R.string.hm_locate_share)) }
        }
    }
}

// ---------- 일출·일몰 ----------

@Composable
private fun SunWidget(onNav: (String) -> Unit, modifier: Modifier) {
    val app = LocalApp.current
    val fix by app.location.fix.collectAsStateWithLifecycle()
    val now = rememberNow(60_000L)
    // 위치를 아직 못 잡았으면 지도를 마지막으로 본 자리로 계산한다.
    val at = fix?.let { it.lat to it.lon }
        ?: app.prefs.mapLastCenter.split(',').mapNotNull { it.toDoubleOrNull() }.takeIf { it.size == 2 }?.let { it[0] to it[1] }
    val times = remember(at, now / 3_600_000L) { at?.let { Geo.sunTimes(it.first, it.second) } }
    WidgetCard(modifier, onClick = { onNav("article/shelter-site") }) {
        Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
            when {
                times == null -> Text(stringResource(R.string.hg_sun_none), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                times.polar != null -> Text(stringResource(times.polar), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                else -> {
                    SunStat("☀️↑", times.sunrise ?: "-", stringResource(R.string.hg_sun_rise))
                    SunStat("🌙↓", times.sunset ?: "-", stringResource(R.string.hg_sun_set))
                }
            }
        }
    }
}

@Composable
private fun SunStat(emoji: String, time: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("$emoji $time", fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}
