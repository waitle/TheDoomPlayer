package com.magicconch.survival.tools

import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.foundation.Canvas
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.location.Geo
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.Sos
import com.magicconch.survival.ui.TrackLocation
import com.magicconch.survival.ui.rememberLocGate
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun CompassScreen() {
    val ctx = LocalContext.current
    val app = LocalApp.current
    val gate = rememberLocGate()
    val granted by gate.granted
    TrackLocation("compass", 5_000L, enabled = granted)
    val fix by app.location.fix.collectAsStateWithLifecycle()
    val waypoints by app.waypoints.items.collectAsStateWithLifecycle()

    var magHeading by remember { mutableFloatStateOf(0f) }
    var accuracy by remember { mutableIntStateOf(SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM) }
    var hasSensor by remember { mutableStateOf(true) }
    var targetId by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        val sm = ctx.getSystemService(SensorManager::class.java)
        val rot = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (rot == null) { hasSensor = false; return@DisposableEffect onDispose { } }
        var sinAcc = 0f
        var cosAcc = 0f
        var init = false
        val r = FloatArray(9)
        val o = FloatArray(3)
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                SensorManager.getRotationMatrixFromVector(r, e.values)
                SensorManager.getOrientation(r, o)
                val az = o[0]
                // 원형 평균(저역통과)으로 360° 경계에서 튀지 않게
                val a = 0.12f
                if (!init) { sinAcc = sin(az); cosAcc = cos(az); init = true }
                else { sinAcc += a * (sin(az) - sinAcc); cosAcc += a * (cos(az) - cosAcc) }
                magHeading = ((Math.toDegrees(atan2(sinAcc, cosAcc).toDouble()) + 360.0) % 360.0).toFloat()
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) { accuracy = a }
        }
        sm.registerListener(l, rot, SensorManager.SENSOR_DELAY_GAME)
        onDispose { sm.unregisterListener(l) }
    }

    val declination = remember(fix?.lat?.toInt(), fix?.lon?.toInt()) {
        fix?.let { GeomagneticField(it.lat.toFloat(), it.lon.toFloat(), it.alt.toFloat(), System.currentTimeMillis()).declination } ?: 0f
    }
    val heading = ((magHeading + declination) % 360f + 360f) % 360f
    val tgt = waypoints.firstOrNull { it.id == targetId }
    val tgtBearing = if (tgt != null && fix != null) Geo.bearing(fix!!.lat, fix!!.lon, tgt.lat, tgt.lon).toFloat() else null

    Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!hasSensor) {
            Text("이 기기에는 방향 센서가 없습니다. 지도의 방위·해 위치(가이드 '나침반 없이 방향 찾기')를 이용하세요.", color = Sos)
            return@Column
        }
        Text("${heading.toInt()}° ${Geo.cardinal(heading.toDouble())}", fontSize = 40.sp, fontWeight = FontWeight.ExtraBold)
        Text(
            if (fix != null) "진북 기준 (자기편차 ${"%+.1f".format(declination)}° 보정)" else "자북 기준 — GPS를 잡으면 진북으로 보정됩니다",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (accuracy <= SensorManager.SENSOR_STATUS_ACCURACY_LOW)
            Text("센서 정확도가 낮습니다. 기기를 8자로 크게 돌려 보정하고, 금속·자석에서 떨어지세요.", fontSize = 13.sp, color = Amber)

        Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
            val ring = MaterialTheme.colorScheme.onSurfaceVariant
            Canvas(Modifier.fillMaxSize()) {
                val c = Offset(size.width / 2, size.height / 2)
                val rad = size.minDimension / 2 - 8.dp.toPx()
                drawCircle(ring, rad, c, style = Stroke(3.dp.toPx()))
                rotate(-heading, c) {
                    for (i in 0 until 72) {
                        val deg = i * 5
                        val len = if (deg % 90 == 0) 22.dp.toPx() else if (deg % 30 == 0) 14.dp.toPx() else 7.dp.toPx()
                        val ang = Math.toRadians(deg.toDouble() - 90)
                        drawLine(
                            if (deg == 0) Sos else ring,
                            Offset(c.x + ((rad - len) * cos(ang)).toFloat(), c.y + ((rad - len) * sin(ang)).toFloat()),
                            Offset(c.x + (rad * cos(ang)).toFloat(), c.y + (rad * sin(ang)).toFloat()),
                            strokeWidth = if (deg % 90 == 0) 4.dp.toPx() else 2.dp.toPx(),
                        )
                    }
                    val paint = android.graphics.Paint().apply {
                        textSize = 26.dp.toPx(); textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = true; isAntiAlias = true
                    }
                    listOf("N" to 0, "E" to 90, "S" to 180, "W" to 270).forEach { (t, d) ->
                        val ang = Math.toRadians(d.toDouble() - 90)
                        val rr = rad - 44.dp.toPx()
                        paint.color = if (t == "N") android.graphics.Color.rgb(229, 57, 53) else android.graphics.Color.WHITE
                        drawContext.canvas.nativeCanvas.drawText(
                            t, c.x + (rr * cos(ang)).toFloat(), c.y + (rr * sin(ang)).toFloat() + paint.textSize / 3, paint,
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
            FilterChip(selected = targetId == null, onClick = { targetId = null }, label = { Text("목표 없음") })
            waypoints.forEach { w -> FilterChip(selected = targetId == w.id, onClick = { targetId = w.id }, label = { Text(w.name) }) }
        }
        Text("기기를 수평으로 들고 사용하세요.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
