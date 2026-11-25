package com.magicconch.survival.tools

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LabelValue
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.SectionTitle
import com.magicconch.survival.ui.ToolTitle
import com.magicconch.survival.ui.TrackLocation
import com.magicconch.survival.ui.rememberLocGate
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/** 해·달·박명 시각과 해 그림자·북극성으로 방향 찾기. 위치가 없으면 마지막으로 잡은 위치를 쓴다. */
@Composable
fun SkyScreen(onOpenArticle: (String) -> Unit) {
    val app = LocalApp.current
    val gate = rememberLocGate()
    TrackLocation("sky", 60_000L, enabled = gate.granted.value)
    val fix by app.location.fix.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var dayOffset by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ToolTitle(stringResource(R.string.tool_sky))
        val f = fix
        val phase = remember(now / 600_000) { Astro.moonPhase(now) }
        MoonCard(phase)
        if (f == null) {
            InfoCard {
                Text(stringResource(R.string.sky_need_location), color = Amber)
                if (!gate.granted.value) TextButton(onClick = { gate.request() }) { Text(stringResource(R.string.sky_allow_location)) }
            }
            return@Column
        }
        val dayStart = remember(now / 3_600_000, dayOffset) {
            Calendar.getInstance().apply {
                timeInMillis = now
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                add(Calendar.DAY_OF_YEAR, dayOffset)
            }.timeInMillis
        }
        val lat = f.lat
        val lon = f.lon
        val day = remember(dayStart, (lat * 100).toInt(), (lon * 100).toInt()) {
            SkyDay(
                sun = Astro.sunEvents(dayStart, lat, lon),
                civil = Astro.sunEvents(dayStart, lat, lon, Astro.CIVIL),
                nautical = Astro.sunEvents(dayStart, lat, lon, Astro.NAUTICAL),
                astro = Astro.sunEvents(dayStart, lat, lon, Astro.ASTRONOMICAL),
                moon = Astro.moonEvents(dayStart, lat, lon),
            )
        }
        val sunNow = Astro.sunPosition(now, lat, lon)
        val moonNow = Astro.moonPosition(now, lat, lon)
        val dirs = stringArrayResource(R.array.sky_dirs)

        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { dayOffset-- }) { Text("‹") }
            Text(
                SimpleDateFormat("yyyy-MM-dd (E)", Locale.getDefault()).format(Date(dayStart)),
                Modifier.weight(1f), fontWeight = FontWeight.Bold,
            )
            if (dayOffset != 0) TextButton(onClick = { dayOffset = 0 }) { Text(stringResource(R.string.sky_today)) }
            TextButton(onClick = { dayOffset++ }) { Text("›") }
        }

        SectionTitle(stringResource(R.string.sky_sun))
        InfoCard {
            EventRow(R.string.sky_astro_dawn, day.astro.rise, day.astro)
            EventRow(R.string.sky_nautical_dawn, day.nautical.rise, day.nautical)
            EventRow(R.string.sky_civil_dawn, day.civil.rise, day.civil)
            EventRow(R.string.sky_sunrise, day.sun.rise, day.sun)
            EventRow(R.string.sky_sunset, day.sun.set, day.sun)
            EventRow(R.string.sky_civil_dusk, day.civil.set, day.civil)
            EventRow(R.string.sky_nautical_dusk, day.nautical.set, day.nautical)
            EventRow(R.string.sky_astro_dusk, day.astro.set, day.astro)
        }

        SectionTitle(stringResource(R.string.sky_moon))
        InfoCard {
            EventRow(R.string.sky_moonrise, day.moon.rise, day.moon)
            EventRow(R.string.sky_moonset, day.moon.set, day.moon)
            if (dayOffset == 0) {
                LabelValue(
                    stringResource(R.string.sky_moon_now),
                    if (moonNow.altitudeDeg > 0) stringResource(R.string.sky_pos_fmt, dirs[Astro.compassIndex(moonNow.azimuthDeg)], moonNow.azimuthDeg.toInt(), moonNow.altitudeDeg.toInt())
                    else stringResource(R.string.sky_below),
                )
            }
            Text(stringResource(nightLightText(phase)), fontSize = 13.sp)
        }

        if (dayOffset == 0) {
            SectionTitle(stringResource(R.string.sky_direction))
            InfoCard {
                LabelValue(
                    stringResource(R.string.sky_sun_now),
                    if (sunNow.altitudeDeg > 0) stringResource(R.string.sky_pos_fmt, dirs[Astro.compassIndex(sunNow.azimuthDeg)], sunNow.azimuthDeg.toInt(), sunNow.altitudeDeg.toInt())
                    else stringResource(R.string.sky_below),
                )
                val shadow = Astro.shadow(sunNow)
                if (shadow != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ShadowDial(shadow.northFromShadowCw)
                        Text(stringResource(R.string.sky_shadow_rule, shadow.northFromShadowCw.toInt()), Modifier.weight(1f), fontSize = 14.sp)
                    }
                } else {
                    Text(stringResource(if (lat >= 0) R.string.sky_polaris else R.string.sky_southern_cross, kotlin.math.abs(lat).toInt()), fontSize = 14.sp)
                }
                TextButton(onClick = { onOpenArticle("compass-sun") }) { Text(stringResource(R.string.sky_open_guide)) }
            }
        }
        Text(
            stringResource(R.string.sky_location_used, String.format(Locale.US, "%.3f, %.3f", lat, lon)),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(Modifier.padding(bottom = 24.dp))
    }
}

private class SkyDay(val sun: Astro.Events, val civil: Astro.Events, val nautical: Astro.Events, val astro: Astro.Events, val moon: Astro.Events)

@Composable
private fun EventRow(label: Int, at: Long?, ev: Astro.Events) {
    val v = when {
        at != null -> SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(at))
        ev.alwaysUp -> stringResource(R.string.sky_always_up)
        ev.alwaysDown -> stringResource(R.string.sky_always_down)
        else -> stringResource(R.string.sky_none_today)
    }
    LabelValue(stringResource(label), v)
}

private fun nightLightText(p: Astro.MoonPhase): Int = when {
    p.illumination >= 0.75 -> R.string.sky_night_bright
    p.illumination >= 0.35 -> R.string.sky_night_some
    else -> R.string.sky_night_dark
}

@Composable
private fun MoonCard(p: Astro.MoonPhase) {
    val names = stringArrayResource(R.array.sky_phases)
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            MoonDrawing(p, Modifier.size(64.dp))
            Column {
                Text(names[p.phase.ordinal], fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.sky_moon_illum, (p.illumination * 100).toInt(), String.format(Locale.US, "%.1f", p.ageDays)), fontSize = 13.sp)
                val toFull = ((Astro.SYNODIC_DAYS / 2 - p.ageDays + Astro.SYNODIC_DAYS) % Astro.SYNODIC_DAYS)
                val toNew = Astro.SYNODIC_DAYS - p.ageDays
                Text(stringResource(R.string.sky_moon_next, toFull.toInt(), toNew.toInt()), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** 북반구에서 보는 달 모양. 밝은 쪽은 차오를 때 오른쪽, 기울 때 왼쪽. */
@Composable
private fun MoonDrawing(p: Astro.MoonPhase, modifier: Modifier) {
    val dark = Color(0xFF2A2A33)
    val lit = Color(0xFFF5E9B8)
    Canvas(modifier) {
        val r = size.minDimension / 2
        val c = Offset(size.width / 2, size.height / 2)
        drawCircle(dark, r, c)
        // 밝은 면: 반원 + 타원 반쪽. 타원 가로 반지름은 |1 − 2k|·r.
        val k = p.illumination.toFloat()
        val ex = kotlin.math.abs(1 - 2 * k) * r
        val litRight = p.waxing
        val path = Path()
        val steps = 48
        for (i in 0..steps) {
            val a = Math.PI * i / steps - Math.PI / 2
            val x = (if (litRight) 1 else -1) * r * cos(a).toFloat()
            path.apply { val pt = Offset(c.x + x, c.y + r * sin(a).toFloat()); if (i == 0) moveTo(pt.x, pt.y) else lineTo(pt.x, pt.y) }
        }
        for (i in steps downTo 0) {
            val a = Math.PI * i / steps - Math.PI / 2
            // 반 넘게 찼으면 타원이 어두운 쪽으로 불룩하고, 반 못 찼으면 밝은 쪽으로 파고든다.
            val side = if (k > 0.5f) (if (litRight) -1 else 1) else (if (litRight) 1 else -1)
            val x = side * ex * cos(a).toFloat()
            path.lineTo(c.x + x, c.y + r * sin(a).toFloat())
        }
        path.close()
        drawPath(path, lit)
    }
}

/** 그림자를 위로 두었을 때 진북이 어느 쪽인지 보여 주는 작은 다이얼. */
@Composable
private fun ShadowDial(northCw: Double) {
    val shadowColor = Color(0xFF8D8D8D)
    val north = Color(0xFFE53935)
    Canvas(Modifier.size(72.dp)) {
        val r = size.minDimension / 2 - 4
        val c = Offset(size.width / 2, size.height / 2)
        drawCircle(Color(0x33FFFFFF), r, c)
        drawLine(shadowColor, c, Offset(c.x, c.y - r), strokeWidth = 10f)
        val a = Math.toRadians(northCw - 90)
        drawLine(north, c, Offset(c.x + r * cos(a).toFloat(), c.y + r * sin(a).toFloat()), strokeWidth = 5f)
        drawCircle(north, 5f, Offset(c.x + r * cos(a).toFloat(), c.y + r * sin(a).toFloat()))
        drawRect(Color(0xFF5D4037), Offset(c.x - 3, c.y - 3), Size(6f, 6f))
    }
}
