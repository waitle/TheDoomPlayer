package com.magicconch.survival.location

import android.Manifest; import android.annotation.SuppressLint; import android.content.Context; import android.content.pm.PackageManager; import android.location.*
import android.location.LocationManager.*; import android.os.*; import androidx.core.content.ContextCompat; import kotlinx.coroutines.flow.*

data class Fix(val lat: Double, val lon: Double, val alt: Double, val accuracy: Float, val speed: Float, val bearing: Float, val time: Long, val provider: String)

class LocationRepo(private val ctx: Context) {
    private val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val _fix = MutableStateFlow<Fix?>(null)
    val fix: StateFlow<Fix?> = _fix
    private val _sats = MutableStateFlow(0 to 0)
    val satellites: StateFlow<Pair<Int, Int>> = _sats
    private val requesters = HashMap<String, Long>()
    private var activeInterval = -1L
    private val listener = LocationListener { loc ->
        _fix.value = Fix(loc.latitude, loc.longitude, if (loc.hasAltitude()) loc.altitude else 0.0, if (loc.hasAccuracy()) loc.accuracy else -1f,
            if (loc.hasSpeed()) loc.speed else 0f, if (loc.hasBearing()) loc.bearing else -1f, loc.time, loc.provider ?: "")
    }
    private val gnssCallback = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(s: GnssStatus) { _sats.value = (0 until s.satelliteCount).count { s.usedInFix(it) } to s.satelliteCount }
    }
    fun gpsEnabled(): Boolean = runCatching { lm.isProviderEnabled(GPS_PROVIDER) }.getOrDefault(false)
    @Synchronized fun request(key: String, intervalMs: Long) { requesters[key] = intervalMs; apply() }
    @Synchronized fun release(key: String) { requesters.remove(key); apply() }
    fun reapply() { activeInterval = -2L; apply() }
    @SuppressLint("MissingPermission")
    private fun apply() {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val want = requesters.values.minOrNull() ?: -1L
        if (want == activeInterval) return
        runCatching {
            lm.removeUpdates(listener); runCatching { lm.unregisterGnssStatusCallback(gnssCallback) }
            activeInterval = want
            if (want < 0) return
            for ((p, ms) in listOf(GPS_PROVIDER to want, NETWORK_PROVIDER to want * 3)) if (lm.isProviderEnabled(p)) {
                lm.requestLocationUpdates(p, ms, 0f, listener, Looper.getMainLooper())
                if (p == GPS_PROVIDER) lm.registerGnssStatusCallback(gnssCallback, Handler(Looper.getMainLooper()))
            }
            if (_fix.value == null) (lm.getLastKnownLocation(GPS_PROVIDER) ?: lm.getLastKnownLocation(NETWORK_PROVIDER))?.let { listener.onLocationChanged(it) }
        }
    }
}
