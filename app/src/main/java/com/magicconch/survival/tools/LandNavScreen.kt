package com.magicconch.survival.tools

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.location.Geo
import com.magicconch.survival.location.GridRef
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LabelValue
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.SectionTitle
import com.magicconch.survival.ui.ToolTitle
import com.magicconch.survival.ui.TrackLocation
import com.magicconch.survival.ui.copyText
import com.magicconch.survival.ui.rememberLocGate

/** 독도법 도구: 격자 좌표 변환·방위 계산, 후방교회법, 보폭 추측항법. */
@Composable
fun LandNavScreen(onOpenCompass: () -> Unit) {
    val app = LocalApp.current
    val gate = rememberLocGate()
    TrackLocation("landnav", 10_000L, enabled = gate.granted.value)
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var mils by remember { mutableStateOf(app.prefs.bearingMils) }
    val setMils: (Boolean) -> Unit = { mils = it; app.prefs.bearingMils = it }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ToolTitle(stringResource(R.string.tool_landnav))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(R.string.ln_tab_grid, R.string.ln_tab_resection, R.string.ln_tab_pace).forEachIndexed { i, res ->
                FilterChip(selected = tab == i, onClick = { tab = i }, label = { Text(stringResource(res)) })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.ln_unit), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FilterChip(selected = !mils, onClick = { setMils(false) }, label = { Text(stringResource(R.string.ln_unit_deg)) })
            FilterChip(selected = mils, onClick = { setMils(true) }, label = { Text(stringResource(R.string.ln_unit_mil)) })
        }
        when (tab) {
            0 -> GridTab(mils, onOpenCompass)
            1 -> ResectionTab(mils)
            else -> PaceTab(mils, onOpenCompass)
        }
    }
}

/** 이 자리의 자기편차(도, 동쪽 +). */
private fun declinationAt(lat: Double, lon: Double, alt: Double = 0.0): Double =
    GeomagneticField(lat.toFloat(), lon.toFloat(), alt.toFloat(), System.currentTimeMillis()).declination.toDouble()

/** 방위 입력 칸의 값을 도로 읽는다. 밀 단위면 밀로 읽는다. */
private fun parseBearing(text: String, mils: Boolean): Double? {
    val v = text.trim().replace(',', '.').toDoubleOrNull() ?: return null
    return if (mils) v.takeIf { it in 0.0..6400.0 }?.let { Bearings.fromMils(it) } else v.takeIf { it in 0.0..360.0 }?.let { Bearings.norm(it) }
}

@Composable
private fun AllFormats(lat: Double, lon: Double, copyLabel: String) {
    val ctx = LocalContext.current
    val kgrid = GridRef.toKoreanGrid(lat, lon)
    val mgrs = GridRef.toMgrs(lat, lon)
    val utm = GridRef.toUtm(lat, lon)?.let { GridRef.formatUtm(it) }
    LabelValue(stringResource(R.string.ln_latlon), Geo.formatCoord(lat, lon, false))
    LabelValue(stringResource(R.string.ln_dms), Geo.formatCoord(lat, lon, true))
    kgrid?.let { LabelValue(stringResource(R.string.ln_kgrid), it) }
    mgrs?.let { LabelValue("MGRS", it) }
    utm?.let { LabelValue("UTM", it) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        kgrid?.let { TextButton(onClick = { ctx.copyText(copyLabel, it) }) { Text(stringResource(R.string.ln_copy_kgrid)) } }
        mgrs?.let { TextButton(onClick = { ctx.copyText(copyLabel, it) }) { Text(stringResource(R.string.ln_copy_mgrs)) } }
        TextButton(onClick = { ctx.copyText(copyLabel, "%.6f, %.6f".format(java.util.Locale.US, lat, lon)) }) { Text(stringResource(R.string.ln_copy_latlon)) }
    }
}

// ---- 좌표·방위 ----

@Composable
private fun GridTab(mils: Boolean, onOpenCompass: () -> Unit) {
    val app = LocalApp.current
    val fix by app.location.fix.collectAsStateWithLifecycle()
    val label = stringResource(R.string.tool_landnav)
    SectionTitle(stringResource(R.string.ln_my_position))
    InfoCard {
        val f = fix
        if (f == null) Text(stringResource(R.string.ln_no_fix), color = Amber, fontSize = 14.sp)
        else AllFormats(f.lat, f.lon, label)
    }

    SectionTitle(stringResource(R.string.ln_convert))
    InfoCard {
        var text by rememberSaveable { mutableStateOf("") }
        val parsed = CoordParser.parse(text)
        OutlinedTextField(
            value = text, onValueChange = { text = it.take(80) }, modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.ln_convert_label)) },
            placeholder = { Text("다사 5390 5195 · 52S CG 23495 59651") },
            isError = text.isNotBlank() && parsed == null,
            supportingText = { if (text.isNotBlank() && parsed == null) Text(stringResource(R.string.cmp_coord_invalid)) },
        )
        if (parsed != null) {
            AllFormats(parsed.first, parsed.second, label)
            val target = stringResource(R.string.cmp_coord_target)
            Button(onClick = { CompassTargets.set(app.prefs, CoordTarget(parsed.first, parsed.second, target)); CompassTargets.justPicked = true; onOpenCompass() }) {
                Text(stringResource(R.string.ln_to_compass))
            }
        }
    }

    SectionTitle(stringResource(R.string.ln_bearing_calc))
    InfoCard {
        var text by rememberSaveable { mutableStateOf("") }
        FollowUnit(mils) { text = convertBearingText(text, it) }
        var magnetic by rememberSaveable { mutableStateOf(true) }
        val f = fix
        val decl = f?.let { declinationAt(it.lat, it.lon, it.alt) }
        OutlinedTextField(
            value = text, onValueChange = { text = it.take(8) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(if (mils) R.string.ln_bearing_mil else R.string.ln_bearing_deg)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = magnetic, onClick = { magnetic = true }, label = { Text(stringResource(R.string.ln_ref_magnetic)) })
            FilterChip(selected = !magnetic, onClick = { magnetic = false }, label = { Text(stringResource(R.string.ln_ref_true)) })
        }
        parseBearing(text, mils)?.let { b ->
            LabelValue(stringResource(R.string.ln_back), "${Bearings.format(Bearings.back(b), false)} · ${Bearings.format(Bearings.back(b), true)}")
            LabelValue(stringResource(R.string.ln_in_other_unit), if (mils) Bearings.format(b, false) else Bearings.format(b, true))
            if (decl != null) {
                val other = if (magnetic) Bearings.magneticToTrue(b, decl) else Bearings.norm(b - decl)
                LabelValue(stringResource(if (magnetic) R.string.ln_as_true else R.string.ln_as_magnetic), Bearings.format(other, mils))
                Text(stringResource(R.string.ln_declination, decl), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else Text(stringResource(R.string.ln_decl_need_fix), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---- 후방교회법 ----

private class SightRow {
    var pointText by mutableStateOf("")
    var waypointId by mutableStateOf<String?>(null)
    var bearingText by mutableStateOf("")
    /** "지금 방향"으로 잰 자북 방위. 편차는 풀 때 더한다(잰 뒤에 편차를 알게 될 수 있다). 손으로 고치면 지운다. */
    var capturedMag by mutableStateOf<Double?>(null)
}

/** 다른 탭을 보고 와도 넣은 지점이 남도록 앱에 하나만 둔다. */
private object ResectionSession {
    val rows = mutableStateListOf(SightRow(), SightRow())
    var mils: Boolean? = null
}

/** 단위를 바꾸면 이미 적은 방위 글자를 새 단위로 바꿔 적는다. 그대로 두면 "320"밀이 320°로 읽힌다. */
private fun convertBearingText(text: String, toMils: Boolean): String {
    val v = parseBearing(text, !toMils) ?: return text
    return if (toMils) Bearings.toMils(v).toString() else "%.0f".format(java.util.Locale.US, v)
}

/** 자기장 세기 기대값을 알려 자석 근처를 더 잘 알아채게 한다(나침반 화면과 같게). */
@Composable
private fun ExpectedField(hs: HeadingState, lat: Double?, lon: Double?, alt: Double = 0.0) {
    val ut = remember(lat?.toInt(), lon?.toInt()) {
        if (lat == null || lon == null) null
        else GeomagneticField(lat.toFloat(), lon.toFloat(), alt.toFloat(), System.currentTimeMillis()).fieldStrength / 1000f
    }
    hs.setExpectedField(ut)
}

@Composable
private fun ResectionTab(mils: Boolean) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val fix by app.location.fix.collectAsStateWithLifecycle()
    val waypoints by app.waypoints.items.collectAsStateWithLifecycle()
    val hs = rememberHeading()
    val rows = ResectionSession.rows
    LaunchedEffect(mils) {
        if (ResectionSession.mils != null && ResectionSession.mils != mils) rows.forEach { it.bearingText = convertBearingText(it.bearingText, mils) }
        ResectionSession.mils = mils
    }
    var magneticInput by rememberSaveable { mutableStateOf(true) }

    Text(stringResource(R.string.ln_resection_help), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.ln_typed_ref), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FilterChip(selected = magneticInput, onClick = { magneticInput = true }, label = { Text(stringResource(R.string.ln_ref_magnetic)) })
        FilterChip(selected = !magneticInput, onClick = { magneticInput = false }, label = { Text(stringResource(R.string.ln_ref_true)) })
    }

    fun pointOf(r: SightRow): Pair<Double, Double>? =
        r.waypointId?.let { id -> waypoints.firstOrNull { it.id == id }?.let { it.lat to it.lon } } ?: CoordParser.parse(r.pointText)

    val points = rows.map { pointOf(it) }
    val known = points.filterNotNull()
    // 편차는 GPS 위치가 있으면 거기서, 없으면 아는 지점들 가운데에서 구한다(몇 km 안에서는 거의 같다).
    val decl = fix?.let { declinationAt(it.lat, it.lon, it.alt) }
        ?: known.takeIf { it.isNotEmpty() }?.let { declinationAt(it.map { p -> p.first }.average(), it.map { p -> p.second }.average()) }
    ExpectedField(hs, fix?.lat ?: known.firstOrNull()?.first, fix?.lon ?: known.firstOrNull()?.second)

    rows.forEachIndexed { i, r ->
        InfoCard {
            Text(stringResource(R.string.ln_point_n, i + 1), fontWeight = FontWeight.Bold)
            if (waypoints.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    waypoints.forEach { w ->
                        FilterChip(selected = r.waypointId == w.id, onClick = { r.waypointId = if (r.waypointId == w.id) null else w.id }, label = { Text(w.name) })
                    }
                }
            }
            if (r.waypointId == null) {
                OutlinedTextField(
                    value = r.pointText, onValueChange = { r.pointText = it.take(80) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.ln_point_coord)) },
                    isError = r.pointText.isNotBlank() && points[i] == null,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = r.bearingText, onValueChange = { r.bearingText = it.take(8); r.capturedMag = null }, singleLine = true,
                    modifier = Modifier.weight(1f),
                    label = { Text(stringResource(if (mils) R.string.ln_bearing_mil else R.string.ln_bearing_deg)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    supportingText = { if (r.capturedMag != null) Text(stringResource(R.string.ln_captured_true)) },
                )
                OutlinedButton(enabled = hs.hasSensor && hs.hasReading, onClick = {
                    val m = Bearings.norm(hs.magnetic.toDouble())
                    r.capturedMag = m
                    // 칸에는 편차를 더한 진북 방위를 보인다(편차를 아직 모르면 자북 그대로).
                    val t = Bearings.magneticToTrue(m, decl ?: 0.0)
                    r.bearingText = if (mils) Bearings.toMils(t).toString() else "%.0f".format(java.util.Locale.US, t)
                }) { Text(stringResource(R.string.ln_capture)) }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (rows.size < 4) TextButton(onClick = { rows.add(SightRow()) }) { Text(stringResource(R.string.ln_add_point)) }
        if (rows.size > 2) TextButton(onClick = { rows.removeAt(rows.lastIndex) }) { Text(stringResource(R.string.ln_remove_point)) }
    }
    if (hs.quality == CompassQuality.DISTURBED) Text(stringResource(R.string.tl_cmp_disturbed), color = Amber, fontSize = 13.sp)

    val sightings = rows.mapIndexedNotNull { i, r ->
        val p = points[i] ?: return@mapIndexedNotNull null
        val typed = parseBearing(r.bearingText, mils) ?: return@mapIndexedNotNull null
        val trueB = r.capturedMag?.let { Bearings.magneticToTrue(it, decl ?: 0.0) }
            ?: if (magneticInput) Bearings.magneticToTrue(typed, decl ?: 0.0) else typed
        Sighting(p.first, p.second, trueB)
    }
    SectionTitle(stringResource(R.string.ln_result))
    InfoCard {
        val res = Resection.solve(sightings)
        if (sightings.size < 2) Text(stringResource(R.string.ln_need_two), fontSize = 14.sp)
        else if (res == null) Text(stringResource(R.string.ln_parallel), color = Amber, fontSize = 14.sp)
        else {
            AllFormats(res.lat, res.lon, stringResource(R.string.tool_landnav))
            LabelValue(stringResource(R.string.ln_err_per_deg), Geo.formatDistance(res.errorPerDegreeM))
            if (sightings.size > 2) LabelValue(stringResource(R.string.ln_residual), Geo.formatDistance(res.residualM))
            if (res.bestCrossDeg < 30) Text(stringResource(R.string.ln_warn_angle, res.bestCrossDeg.toInt()), color = Amber, fontSize = 13.sp)
            if (res.pointBehind) Text(stringResource(R.string.ln_warn_behind), color = Amber, fontSize = 13.sp)
            fix?.let { f ->
                val d = Geo.distance(f.lat, f.lon, res.lat, res.lon)
                Text(stringResource(R.string.ln_vs_gps, Geo.formatDistance(d)), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (decl == null && (magneticInput || rows.any { it.capturedMag != null })) Text(stringResource(R.string.ln_decl_need_fix), fontSize = 12.sp, color = Amber)
            val name = stringResource(R.string.ln_resection_wp)
            OutlinedButton(onClick = { app.waypoints.add(name, res.lat, res.lon, 0.0, "기본"); ctx.copyText(name, Geo.formatCoord(res.lat, res.lon, false)) }) {
                Text(stringResource(R.string.ln_save_place))
            }
        }
    }
}

// ---- 보폭 추측항법 ----

/** 화면을 오가도 이어지도록 앱에 하나만 둔다. 걸음은 이 화면이 열려 있는 동안만 센다. */
private object PaceSession {
    var dr by mutableStateOf<DeadReckoning?>(null)
    /** 지금 구간의 자북 방위. 걸음마다 그때 아는 편차를 더해 진북으로 쌓는다. */
    var legBearing by mutableStateOf<Double?>(null)
    var calibrating by mutableStateOf(false)
    var calibSteps by mutableIntStateOf(0)
    var tick by mutableIntStateOf(0) // DeadReckoning 안의 값이 바뀐 것을 화면에 알린다
}

@Composable
private fun PaceTab(mils: Boolean, onOpenCompass: () -> Unit) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val fix by app.location.fix.collectAsStateWithLifecycle()
    val hs = rememberHeading()
    var stride by remember { mutableStateOf(app.prefs.paceStrideM.toDouble()) }
    val s = PaceSession
    // 출발점 좌표가 있으면 GPS 가 끊겨도 그곳의 편차를 쓴다(몇 km 안에서는 거의 같다).
    val decl = fix?.let { declinationAt(it.lat, it.lon, it.alt) }
        ?: s.dr?.let { d -> d.startLat?.let { la -> d.startLon?.let { lo -> declinationAt(la, lo) } } } ?: 0.0
    val declNow by rememberUpdatedState(decl)
    ExpectedField(hs, fix?.lat ?: s.dr?.startLat, fix?.lon ?: s.dr?.startLon)

    val sm = remember { ctx.getSystemService(SensorManager::class.java) }
    val stepSensor = remember { sm.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR) }
    var permitted by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED) }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permitted = it }
    val canCount = stepSensor != null && permitted
    val counting = (s.dr != null && s.legBearing != null) || s.calibrating
    val strideNow by rememberUpdatedState(stride)

    // 걸음 센서는 걷는 중일 때만 듣는다.
    DisposableEffect(counting, canCount) {
        if (!counting || !canCount) return@DisposableEffect onDispose { }
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                if (s.calibrating) s.calibSteps++
                else { val b = s.legBearing ?: return; s.dr?.add(Bearings.magneticToTrue(b, declNow), strideNow, 1); s.tick++ }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        sm.registerListener(l, stepSensor, SensorManager.SENSOR_DELAY_NORMAL)
        onDispose { sm.unregisterListener(l) }
    }

    Text(stringResource(R.string.ln_pace_help), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (stepSensor == null) Text(stringResource(R.string.ln_no_step_sensor), color = Amber, fontSize = 13.sp)
    else if (!permitted) {
        InfoCard {
            Text(stringResource(R.string.ln_step_perm), fontSize = 14.sp)
            Button(onClick = { askPermission.launch(Manifest.permission.ACTIVITY_RECOGNITION) }) { Text(stringResource(R.string.ln_step_allow)) }
        }
    }

    SectionTitle(stringResource(R.string.ln_stride))
    InfoCard {
        var strideText by rememberSaveable { mutableStateOf("%.2f".format(java.util.Locale.US, stride)) }
        LabelValue(stringResource(R.string.ln_stride_now), stringResource(R.string.ln_stride_value, stride, DeadReckoning.stepsPer100m(stride)))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = strideText, onValueChange = { strideText = it.take(5) }, singleLine = true, modifier = Modifier.weight(1f),
                label = { Text(stringResource(R.string.ln_stride_m)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            val v = strideText.replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.3..1.5 }
            TextButton(enabled = v != null, onClick = { v?.let { stride = it; app.prefs.paceStrideM = it.toFloat() } }) { Text(stringResource(R.string.ln_apply)) }
        }
        if (canCount) {
            if (!s.calibrating) {
                OutlinedButton(enabled = s.dr == null, onClick = { s.calibSteps = 0; s.calibrating = true }) { Text(stringResource(R.string.ln_calib_start)) }
            } else {
                var distText by rememberSaveable { mutableStateOf("100") }
                Text(stringResource(R.string.ln_calib_walking, s.calibSteps), fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = distText, onValueChange = { distText = it.take(6) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.ln_calib_distance)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                val result = distText.replace(',', '.').toDoubleOrNull()?.let { DeadReckoning.strideFrom(it, s.calibSteps) }
                if (s.calibSteps >= 10 && result == null) Text(stringResource(R.string.ln_calib_odd), color = Amber, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = result != null, onClick = {
                        result?.let { stride = it; app.prefs.paceStrideM = it.toFloat(); strideText = "%.2f".format(java.util.Locale.US, it) }
                        s.calibrating = false
                    }) { Text(stringResource(R.string.ln_calib_done)) }
                    TextButton(onClick = { s.calibrating = false }) { Text(stringResource(R.string.common_cancel)) }
                }
            }
        }
    }

    SectionTitle(stringResource(R.string.ln_walk))
    InfoCard {
        val dr = s.dr
        if (dr == null) {
            Text(stringResource(if (fix != null) R.string.ln_start_from_gps else R.string.ln_start_no_fix), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(enabled = !s.calibrating, onClick = {
                s.dr = DeadReckoning(fix?.lat, fix?.lon)
                s.legBearing = if (canCount && hs.hasReading) Bearings.norm(hs.magnetic.toDouble()) else null
                s.tick++
            }) { Text(stringResource(R.string.ln_walk_start)) }
            return@InfoCard
        }
        // InfoCard 의 내용은 따로 다시 그려지므로, 걸음이 쌓였다는 신호를 여기서 읽어야 숫자가 바뀐다.
        @Suppress("UNUSED_VARIABLE") val tick = s.tick
        s.legBearing?.let { LabelValue(stringResource(R.string.ln_leg_bearing), Bearings.format(Bearings.magneticToTrue(it, decl), mils)) }
        LabelValue(stringResource(R.string.ln_steps), dr.steps.toString())
        LabelValue(stringResource(R.string.ln_walked), Geo.formatDistance(dr.walkedM))
        LabelValue(stringResource(R.string.ln_from_start), Geo.formatDistance(dr.offsetM))
        dr.homeBearing?.let { LabelValue(stringResource(R.string.ln_home_bearing), Bearings.format(it, mils)) }
        dr.position()?.let { (la, lo) ->
            GridRef.toKoreanGrid(la, lo)?.let { LabelValue(stringResource(R.string.ln_kgrid), it) }
            LabelValue(stringResource(R.string.ln_estimated), Geo.formatCoord(la, lo, false))
        }
        if (canCount) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = hs.hasReading, onClick = { s.legBearing = Bearings.norm(hs.magnetic.toDouble()) }) { Text(stringResource(R.string.ln_new_leg)) }
                if (s.legBearing != null) TextButton(onClick = { s.legBearing = null }) { Text(stringResource(R.string.ln_pause)) }
            }
            Text(stringResource(R.string.ln_leg_tip), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ManualLeg(mils, stride, decl) { b, m, n -> dr.add(b, m, n); s.tick++ }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (dr.startLat != null && dr.startLon != null && dr.offsetM >= 1) {
                val home = stringResource(R.string.ln_start_point)
                OutlinedButton(onClick = {
                    CompassTargets.set(app.prefs, CoordTarget(dr.startLat, dr.startLon, home)); CompassTargets.justPicked = true; onOpenCompass()
                }) { Text(stringResource(R.string.ln_home_compass)) }
            }
            TextButton(onClick = { s.dr = null; s.legBearing = null }) { Text(stringResource(R.string.ln_walk_reset)) }
        }
    }
}

/** 걸음 센서 없이 걸음을 세어(구슬·손가락) 구간을 넣는다. 거리는 m 또는 걸음 수. */
@Composable
private fun ManualLeg(mils: Boolean, stride: Double, decl: Double, onAdd: (Double, Double, Int) -> Unit) {
    var bearing by rememberSaveable { mutableStateOf("") }
    FollowUnit(mils) { bearing = convertBearingText(bearing, it) }
    var amount by rememberSaveable { mutableStateOf("") }
    var inSteps by rememberSaveable { mutableStateOf(true) }
    var magnetic by rememberSaveable { mutableStateOf(true) }
    Text(stringResource(R.string.ln_manual_leg), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = bearing, onValueChange = { bearing = it.take(8) }, singleLine = true, modifier = Modifier.weight(1f),
            label = { Text(stringResource(if (mils) R.string.ln_bearing_mil else R.string.ln_bearing_deg)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
        OutlinedTextField(
            value = amount, onValueChange = { amount = it.take(6) }, singleLine = true, modifier = Modifier.weight(1f),
            label = { Text(stringResource(if (inSteps) R.string.ln_steps else R.string.ln_meters)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(selected = inSteps, onClick = { inSteps = true }, label = { Text(stringResource(R.string.ln_steps)) })
        FilterChip(selected = !inSteps, onClick = { inSteps = false }, label = { Text(stringResource(R.string.ln_meters)) })
        FilterChip(selected = magnetic, onClick = { magnetic = true }, label = { Text(stringResource(R.string.ln_ref_magnetic)) })
        FilterChip(selected = !magnetic, onClick = { magnetic = false }, label = { Text(stringResource(R.string.ln_ref_true)) })
    }
    val b = parseBearing(bearing, mils)
    val n = amount.toDoubleOrNull()?.takeIf { it > 0 && it < 100_000 }
    TextButton(enabled = b != null && n != null, onClick = {
        val trueB = if (magnetic) Bearings.magneticToTrue(b!!, decl) else b!!
        if (inSteps) onAdd(trueB, n!! * stride, n.toInt()) else onAdd(trueB, n!!, 0)
        amount = ""
    }) { Text(stringResource(R.string.ln_add_leg)) }
}

/** 단위가 바뀌면(처음 그릴 때는 빼고) [onChange] 에 새 단위가 밀인지를 넘긴다. */
@Composable
private fun FollowUnit(mils: Boolean, onChange: (Boolean) -> Unit) {
    var last by remember { mutableStateOf(mils) }
    LaunchedEffect(mils) { if (last != mils) { onChange(mils); last = mils } }
}
