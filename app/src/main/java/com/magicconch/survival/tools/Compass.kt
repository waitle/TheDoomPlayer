package com.magicconch.survival.tools

import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.view.Surface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Map
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.location.Geo
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.Sos
import com.magicconch.survival.ui.TrackLocation
import com.magicconch.survival.ui.rememberLocGate
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private val CARDINALS = arrayOf("N", "E", "S", "W")

@Composable
fun CompassScreen(onPickOnMap: () -> Unit = {}) {
    val ctx = LocalContext.current
    val app = LocalApp.current
    val gate = rememberLocGate()
    val granted by gate.granted
    TrackLocation("compass", 5_000L, enabled = granted)
    val fix by app.location.fix.collectAsStateWithLifecycle()
    val waypoints by app.waypoints.items.collectAsStateWithLifecycle()

    var magHeading by remember { mutableFloatStateOf(0f) }
    var quality by remember { mutableStateOf(CompassQuality.GOOD) }
    var hasSensor by remember { mutableStateOf(true) }
    CompassTargets.load(app.prefs) // 처음 한 번만 읽고 이후엔 바로 돌아온다
    val coordTarget by CompassTargets.target.collectAsStateWithLifecycle()
    var targetId by rememberSaveable { mutableStateOf(if (coordTarget != null) COORD_ID else null) }
    var pasting by remember { mutableStateOf(false) }
    var keepOn by remember { mutableStateOf(app.prefs.compassKeepOn) }
    val filter = remember { CompassFilter() }
    val view = LocalView.current
    // 지도에서 고르고 돌아오면 그 자리를 바로 목표로 잡는다.
    LaunchedEffect(Unit) { CompassTargets.picking.value = false }
    LaunchedEffect(coordTarget) {
        if (CompassTargets.justPicked) { CompassTargets.justPicked = false; if (coordTarget != null) targetId = COORD_ID }
        if (coordTarget == null && targetId == COORD_ID) targetId = null
    }
    // 켜 두면 이 화면이 보이는 동안 화면이 꺼지지 않는다. 화면을 떠나면 원래대로 돌아간다.
    DisposableEffect(keepOn) {
        view.keepScreenOn = keepOn
        onDispose { view.keepScreenOn = false }
    }

    // 비콘이나 무전기 서비스가 돌면 화면을 벗어나도 센서 값이 계속 오므로 보이는 동안만 듣는다.
    LifecycleStartEffect(Unit) {
        val sm = ctx.getSystemService(SensorManager::class.java)
        val rot = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val mag = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
        val gravitySensor = sm.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (rot == null && (mag == null || gravitySensor == null)) { hasSensor = false; return@LifecycleStartEffect onStopOrDispose { } }
        val r = FloatArray(9)
        val shown = FloatArray(9)
        val gravity = FloatArray(3)
        var hasGravity = false

        /** 화면이 돌아가 있으면 화면 위쪽이 가리키는 방향을 구한다. */
        fun screenHeading(): Float? {
            val axes = when (view.display?.rotation) {
                Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
                else -> null
            } ?: return CompassMath.heading(r)
            SensorManager.remapCoordinateSystem(r, axes.first, axes.second, shown)
            return CompassMath.heading(shown)
        }

        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                when (e.sensor.type) {
                    Sensor.TYPE_ROTATION_VECTOR -> {
                        SensorManager.getRotationMatrixFromVector(r, e.values)
                        // 다섯 번째 값은 추정 방위 오차(라디안)이고, 모르면 음수다.
                        val accuracyDeg = e.values.getOrNull(4)?.takeIf { it > 0f }?.let { Math.toDegrees(it.toDouble()).toFloat() }
                        screenHeading()?.let { filter.onFused(it, accuracyDeg) }
                    }
                    Sensor.TYPE_GRAVITY, Sensor.TYPE_ACCELEROMETER -> {
                        for (i in 0..2) gravity[i] = if (hasGravity) gravity[i] + 0.2f * (e.values[i] - gravity[i]) else e.values[i]
                        hasGravity = true
                    }
                    Sensor.TYPE_MAGNETIC_FIELD -> {
                        val field = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])
                        val deg = if (hasGravity && SensorManager.getRotationMatrix(r, null, gravity, e.values)) screenHeading() else null
                        filter.onMagnetic(deg, field, e.accuracy, SystemClock.elapsedRealtime())
                    }
                }
                filter.heading?.let { magHeading = it }
                quality = filter.quality
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit
        }
        // 바늘은 초당 십여 번만 움직여도 읽는 데 지장이 없다. 게임용 빈도(초당 50번쯤)로 받으면 그만큼 다시 그리느라 전기를 쓴다.
        listOfNotNull(rot, mag, gravitySensor).forEach { sm.registerListener(l, it, SensorManager.SENSOR_DELAY_UI) }
        onStopOrDispose { sm.unregisterListener(l) }
    }

    val field = remember(fix?.lat?.toInt(), fix?.lon?.toInt()) {
        fix?.let { GeomagneticField(it.lat.toFloat(), it.lon.toFloat(), it.alt.toFloat(), System.currentTimeMillis()) }
    }
    val declination = field?.declination ?: 0f
    filter.expectedFieldUt = field?.let { it.fieldStrength / 1000f } // nT → µT
    // 방위 값은 그리기 단계와 숫자 표시에서만 읽는다. 센서 값이 올 때마다 화면 전체를 다시 구성하지 않고,
    // 숫자는 1도가 바뀔 때만, 바늘은 그리기만 다시 한다.
    val declinationNow by rememberUpdatedState(declination)
    val headingDeg by remember { derivedStateOf { CompassMath.normalize(magHeading + declinationNow).toInt() } }
    val tickCos = remember { FloatArray(72) { cos(Math.toRadians(it * 5.0 - 90)).toFloat() } }
    val tickSin = remember { FloatArray(72) { sin(Math.toRadians(it * 5.0 - 90)).toFloat() } }
    val labelPaint = remember {
        android.graphics.Paint().apply { textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = true; isAntiAlias = true }
    }
    val pickedName = stringResource(R.string.cmp_coord_target)
    val tgt: CoordTarget? = if (targetId == COORD_ID) coordTarget?.let { it.copy(name = it.name.ifBlank { pickedName }) }
        else waypoints.firstOrNull { it.id == targetId }?.let { CoordTarget(it.lat, it.lon, it.name) }
    val tgtBearing = if (tgt != null && fix != null) Geo.bearing(fix!!.lat, fix!!.lon, tgt.lat, tgt.lon).toFloat() else null

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        com.magicconch.survival.ui.ToolTitle(stringResource(R.string.tool_compass))
        if (!hasSensor) {
            Text(stringResource(R.string.tl_cmp_nosensor), color = Sos)
            return@Column
        }
        val warning = when (quality) {
            CompassQuality.GOOD -> null
            CompassQuality.CORRECTING -> R.string.tl_cmp_correcting
            CompassQuality.LOW -> R.string.tl_cmp_lowacc
            CompassQuality.DISTURBED -> R.string.tl_cmp_disturbed
        }
        Text(
            "$headingDeg° ${Geo.cardinal(headingDeg.toDouble())}", fontSize = 40.sp, fontWeight = FontWeight.ExtraBold,
            color = if (warning != null) Amber else MaterialTheme.colorScheme.onSurface,
        )
        Text(
            if (fix != null) stringResource(R.string.tl_cmp_true, declination) else stringResource(R.string.tl_cmp_mag),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (warning != null) Text(stringResource(warning), fontSize = 13.sp, color = Amber)

        Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
            val ring = MaterialTheme.colorScheme.onSurfaceVariant
            // 밝은 화면에서는 흰 글자가 보이지 않으므로 테마의 글자색을 쓴다.
            val labelColor = MaterialTheme.colorScheme.onSurface.toArgb()
            val northColor = Sos
            Canvas(Modifier.fillMaxSize()) {
                val heading = CompassMath.normalize(magHeading + declination)
                val c = Offset(size.width / 2, size.height / 2)
                val rad = size.minDimension / 2 - 8.dp.toPx()
                drawCircle(ring, rad, c, style = Stroke(3.dp.toPx()))
                rotate(-heading, c) {
                    for (i in 0 until 72) {
                        val deg = i * 5
                        val len = if (deg % 90 == 0) 22.dp.toPx() else if (deg % 30 == 0) 14.dp.toPx() else 7.dp.toPx()
                        drawLine(
                            if (deg == 0) northColor else ring,
                            Offset(c.x + (rad - len) * tickCos[i], c.y + (rad - len) * tickSin[i]),
                            Offset(c.x + rad * tickCos[i], c.y + rad * tickSin[i]),
                            strokeWidth = if (deg % 90 == 0) 4.dp.toPx() else 2.dp.toPx(),
                        )
                    }
                    labelPaint.textSize = 26.dp.toPx()
                    val rr = rad - 44.dp.toPx()
                    for (q in 0 until 4) {
                        val i = q * 18
                        labelPaint.color = if (q == 0) northColor.toArgb() else labelColor
                        drawContext.canvas.nativeCanvas.drawText(
                            CARDINALS[q], c.x + rr * tickCos[i], c.y + rr * tickSin[i] + labelPaint.textSize / 3, labelPaint,
                        )
                    }
                }
                // 목표 방향 화살표
                if (tgtBearing != null) {
                    rotate(tgtBearing - heading, c) {
                        val p = Path().apply {
                            moveTo(c.x, c.y - rad + 30.dp.toPx())
                            lineTo(c.x - 16.dp.toPx(), c.y - rad + 70.dp.toPx())
                            lineTo(c.x + 16.dp.toPx(), c.y - rad + 70.dp.toPx())
                            close()
                        }
                        drawPath(p, Color(0xFFE91E63))
                        drawLine(Color(0xFFE91E63), Offset(c.x, c.y - rad + 70.dp.toPx()), c, strokeWidth = 4.dp.toPx())
                    }
                }
                // 고정 방향 표시(기기가 향한 쪽)
                val tri = Path().apply {
                    moveTo(c.x, c.y - rad - 2.dp.toPx()); lineTo(c.x - 10.dp.toPx(), c.y - rad + 14.dp.toPx()); lineTo(c.x + 10.dp.toPx(), c.y - rad + 14.dp.toPx()); close()
                }
                drawPath(tri, Amber)
            }
        }

        if (tgt != null && fix != null) {
            val d = Geo.distance(fix!!.lat, fix!!.lon, tgt.lat, tgt.lon)
            Text("${tgt.name}: ${Geo.formatDistance(d)} · ${tgtBearing!!.toInt()}° ${Geo.cardinal(tgtBearing.toDouble())}", color = Color(0xFFE91E63), fontWeight = FontWeight.Bold)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = targetId == null, onClick = { targetId = null }, label = { Text(stringResource(R.string.tl_cmp_none)) })
            coordTarget?.let { c ->
                FilterChip(
                    selected = targetId == COORD_ID, onClick = { targetId = COORD_ID },
                    label = { Text("📍 " + c.name.ifBlank { pickedName }) },
                    trailingIcon = {
                        Icon(Icons.Default.Close, stringResource(R.string.cmp_clear_target), Modifier.size(18.dp).clickable {
                            CompassTargets.set(app.prefs, null); if (targetId == COORD_ID) targetId = null
                        })
                    },
                )
            }
            waypoints.forEach { w -> FilterChip(selected = targetId == w.id, onClick = { targetId = w.id }, label = { Text(w.name) }) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AssistChip(onClick = { pasting = true }, label = { Text(stringResource(R.string.cmp_paste_coord)) },
                leadingIcon = { Icon(Icons.Default.ContentPaste, null, Modifier.size(18.dp)) })
            AssistChip(onClick = { CompassTargets.picking.value = true; onPickOnMap() }, label = { Text(stringResource(R.string.cmp_pick_map)) },
                leadingIcon = { Icon(Icons.Default.Map, null, Modifier.size(18.dp)) })
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.LightMode, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.cmp_keep_on), Modifier.weight(1f).padding(start = 10.dp), fontSize = 15.sp)
            Switch(checked = keepOn, onCheckedChange = { keepOn = it; app.prefs.compassKeepOn = it })
        }
    }

    if (pasting) CoordPasteDialog(
        onDismiss = { pasting = false },
        onSet = { lat, lon, name ->
            pasting = false
            CompassTargets.set(app.prefs, CoordTarget(lat, lon, name))
            targetId = COORD_ID
        },
    )
}

private const val COORD_ID = "#coord"

/** 좌표를 붙여 넣어 나침반 목표로 삼는 창. 열 때 클립보드에 좌표가 있으면 미리 채운다. */
@Suppress("DEPRECATION")
@Composable
private fun CoordPasteDialog(onDismiss: () -> Unit, onSet: (Double, Double, String) -> Unit) {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var text by remember { mutableStateOf(clipboard.getText()?.text?.takeIf { CoordParser.parse(it) != null }?.take(200).orEmpty()) }
    var name by remember { mutableStateOf("") }
    val parsed = CoordParser.parse(text)
    com.magicconch.survival.ui.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.cmp_paste_coord)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text, onValueChange = { text = it.take(200) }, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.cmp_coord_label)) },
                    placeholder = { Text("37.5665, 126.9780") },
                    isError = text.isNotBlank() && parsed == null,
                    supportingText = {
                        Text(
                            when {
                                text.isBlank() -> stringResource(R.string.cmp_coord_hint)
                                parsed == null -> stringResource(R.string.cmp_coord_invalid)
                                else -> "%.5f, %.5f".format(java.util.Locale.US, parsed.first, parsed.second)
                            },
                        )
                    },
                    trailingIcon = {
                        IconButton(onClick = { clipboard.getText()?.text?.let { text = it.take(200) } }) {
                            Icon(Icons.Default.ContentPaste, stringResource(R.string.cmp_paste))
                        }
                    },
                )
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(30) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.cmp_coord_name)) },
                )
            }
        },
        confirmButton = {
            TextButton(enabled = parsed != null, onClick = { parsed?.let { onSet(it.first, it.second, name.trim()) } }) {
                Text(stringResource(R.string.cmp_set_target))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}
