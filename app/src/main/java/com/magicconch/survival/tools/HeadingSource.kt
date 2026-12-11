package com.magicconch.survival.tools

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.view.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlin.math.sqrt

/** 기기 화면 위쪽이 가리키는 자북 방위와 그 믿을 만함. 나침반과 독도법 화면이 같이 쓴다. */
@Stable
class HeadingState {
    /** 자북 기준 방위(도). 그리기 단계에서만 읽으면 센서 값마다 화면을 다시 구성하지 않는다. */
    var magnetic by mutableFloatStateOf(0f)
        internal set
    var quality by mutableStateOf(CompassQuality.GOOD)
        internal set
    var hasSensor by mutableStateOf(true)
        internal set
    var hasReading by mutableStateOf(false)
        internal set
    internal val filter = CompassFilter()

    /** 이 자리에서 기대하는 지구 자기장 세기(µT). 알면 자석 근처를 더 잘 알아챈다. */
    fun setExpectedField(ut: Float?) { filter.expectedFieldUt = ut }
}

/** 화면이 보이는 동안만 방위 센서를 듣는다(비콘·무전기 서비스가 돌아도 화면 밖에서는 듣지 않는다). */
@Composable
fun rememberHeading(): HeadingState {
    val ctx = LocalContext.current
    val view = LocalView.current
    val state = remember { HeadingState() }
    LifecycleStartEffect(Unit) {
        val sm = ctx.getSystemService(SensorManager::class.java)
        val rot = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val mag = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
        val gravitySensor = sm.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (rot == null && (mag == null || gravitySensor == null)) { state.hasSensor = false; return@LifecycleStartEffect onStopOrDispose { } }
        val filter = state.filter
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
                filter.heading?.let { state.magnetic = it; state.hasReading = true }
                state.quality = filter.quality
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit
        }
        // 바늘은 초당 십여 번만 움직여도 읽는 데 지장이 없다. 게임용 빈도(초당 50번쯤)로 받으면 그만큼 다시 그리느라 전기를 쓴다.
        listOfNotNull(rot, mag, gravitySensor).forEach { sm.registerListener(l, it, SensorManager.SENSOR_DELAY_UI) }
        onStopOrDispose { sm.unregisterListener(l) }
    }
    return state
}
