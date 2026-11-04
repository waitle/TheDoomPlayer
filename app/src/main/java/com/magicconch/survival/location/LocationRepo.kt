package com.magicconch.survival.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class Fix(
    val lat: Double,
    val lon: Double,
    val alt: Double,
    val accuracy: Float,
    val speed: Float,
    val bearing: Float,
    val time: Long,
    val provider: String,
)

/**
 * GPS 직접 사용(LocationManager). Google Play 서비스나 네트워크 없이도 동작한다.
 * 여러 화면/서비스가 서로 다른 갱신 주기를 요청할 수 있어 가장 짧은 주기를 적용한다.
 */
class LocationRepo(private val ctx: Context) {
    private val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val _fix = MutableStateFlow<Fix?>(null)
    val fix: StateFlow<Fix?> = _fix
    private val _sats = MutableStateFlow(0 to 0)
    /** (위치 계산에 쓰인 위성 수, 보이는 위성 수) */
    val satellites: StateFlow<Pair<Int, Int>> = _sats

    private val requesters = HashMap<String, Long>()
    private var activeInterval = -1L
    private val handler = Handler(Looper.getMainLooper())

    private val listener = LocationListener { loc -> publish(loc) }

    @Suppress("DEPRECATION")
    private val gnssCallback = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            var used = 0
            for (i in 0 until status.satelliteCount) if (status.usedInFix(i)) used++
            _sats.value = used to status.satelliteCount
        }
    }

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun gpsEnabled(): Boolean = runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)

    private fun publish(loc: Location) {
        _fix.value = Fix(
            lat = loc.latitude, lon = loc.longitude,
            alt = if (loc.hasAltitude()) loc.altitude else 0.0,
            accuracy = if (loc.hasAccuracy()) loc.accuracy else -1f,
            speed = if (loc.hasSpeed()) loc.speed else 0f,
            bearing = if (loc.hasBearing()) loc.bearing else -1f,
            time = loc.time, provider = loc.provider ?: "",
        )
    }

    @SuppressLint("MissingPermission")
    @Synchronized
    fun request(key: String, intervalMs: Long) {
        requesters[key] = intervalMs
        apply()
    }

    @Synchronized
    fun release(key: String) {
        requesters.remove(key)
        apply()
    }

    @SuppressLint("MissingPermission")
    private fun apply() {
        if (!hasPermission()) return
        val want = requesters.values.minOrNull() ?: -1L
        if (want == activeInterval) return
        runCatching {
            lm.removeUpdates(listener)
            runCatching { lm.unregisterGnssStatusCallback(gnssCallback) }
            activeInterval = want
            if (want < 0) return
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, want, 0f, listener, Looper.getMainLooper())
                @Suppress("DEPRECATION")
                lm.registerGnssStatusCallback(gnssCallback, handler)
            }
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, want * 3, 0f, listener, Looper.getMainLooper())
            }
            if (_fix.value == null) {
                (lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER))
                    ?.let { publish(it) }
            }
        }
    }

    /** 권한이 새로 승인된 뒤 요청을 다시 적용 */
    fun reapply() {
        activeInterval = -2L
        apply()
    }
}
