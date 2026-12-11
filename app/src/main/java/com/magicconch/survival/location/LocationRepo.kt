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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

data class Fix(
    val lat: Double,
    val lon: Double,
    val alt: Double,
    val accuracy: Float,
    val speed: Float,
    val bearing: Float,
    val time: Long,
    val provider: String,
    /** 잡은 시각(부팅 후 경과). [time]과 달리 인터넷 없이 시계가 어긋난 기기에서도 위치의 나이를 정확히 잰다. */
    val elapsedMs: Long = 0L,
) {
    /**
     * 이 위치를 잡은 지 지난 시간(ms). 부팅 후 경과 시각이 있으면 그걸로 재고, 없으면 시계로 잰다.
     * 인터넷 없이 시계가 어긋난 기기에서 새 위치가 오래된 것으로, 오래된 위치가 새것으로 보이는 일을 막는다.
     */
    fun ageMs(): Long =
        if (elapsedMs > 0L) (android.os.SystemClock.elapsedRealtime() - elapsedMs).coerceAtLeast(0L)
        else (System.currentTimeMillis() - time).coerceAtLeast(0L)
}

/**
 * GPS 직접 사용(LocationManager). Google Play 서비스나 네트워크 없이도 동작한다.
 * 여러 화면/서비스가 서로 다른 갱신 주기를 요청할 수 있어 가장 짧은 주기를 적용한다.
 */
class LocationRepo(
    private val ctx: Context,
    private val prefs: com.magicconch.survival.data.Prefs,
    scope: CoroutineScope,
) {
    private val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val _fix = MutableStateFlow<Fix?>(null)
    val fix: StateFlow<Fix?> = _fix
    private val _sats = MutableStateFlow(0 to 0)
    /**
     * (위치 계산에 쓰인 위성 수, 보이는 위성 수). 이 값을 보는 화면이 있는 동안에만 갱신한다.
     * 위성 상태는 GPS 가 켜져 있는 내내 1초마다 앱을 깨우므로, 화면을 끄고 경로를 기록하거나 비콘이 위치를 재는 동안에는 받지 않는다.
     */
    val satellites: StateFlow<Pair<Int, Int>> = _sats

    /** 위성 수를 보는 화면이 있는지. */
    private var satsWatched = false
    /** GPS 위치 갱신을 실제로 걸어 둔 상태인지. */
    private var gpsActive = false
    private var gnssRegistered = false

    private val requesters = HashMap<String, Long>()
    private val _requesters = MutableStateFlow<Map<String, Long>>(emptyMap())
    /** 지금 GPS 를 요청 중인 키와 주기. 앱 최적화 화면이 어느 기능이 켰는지 보여 줄 때 쓴다. */
    val activeRequests: StateFlow<Map<String, Long>> = _requesters
    private var activeInterval = -1L
    private val handler = Handler(Looper.getMainLooper())

    private val _enabled = MutableStateFlow(!prefs.gpsOff)
    /** 앱 안에서 GPS 를 쓸지. 끄면 어느 화면이 요청해도 위치를 받지 않는다(기기의 위치 설정은 건드리지 않는다). */
    val enabled: StateFlow<Boolean> = _enabled

    private val listener = LocationListener { loc -> publish(loc) }

    /** 기기 위치 설정이 나중에 켜져도 위치를 받도록, 켜지고 꺼지는 때마다 요청을 다시 건다. */
    private val providerReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: android.content.Intent) {
            if (requesters.isNotEmpty()) reapply()
        }
    }

    init {
        runCatching {
            val f = android.content.IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION)
            ContextCompat.registerReceiver(ctx.applicationContext, providerReceiver, f, ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        scope.launch {
            _sats.subscriptionCount.map { it > 0 }.distinctUntilChanged().collect { watched ->
                synchronized(this@LocationRepo) {
                    satsWatched = watched
                    syncGnss()
                }
            }
        }
    }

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

    /**
     * 지금 요청하면 위치가 들어올 수 있는지. 앱에서 GPS 를 껐거나 기기의 위치 설정이 꺼져 있으면 요청해도 아무것도 오지 않는다.
     * 위치를 기다리며 CPU 를 깨워 두는 쪽(비콘)이 헛되이 기다리지 않게 먼저 물어본다.
     */
    fun canLocate(): Boolean = _enabled.value && gpsEnabled()

    private fun publish(loc: Location) {
        _fix.value = Fix(
            lat = loc.latitude, lon = loc.longitude,
            alt = if (loc.hasAltitude()) loc.altitude else 0.0,
            accuracy = if (loc.hasAccuracy()) loc.accuracy else -1f,
            speed = if (loc.hasSpeed()) loc.speed else 0f,
            bearing = if (loc.hasBearing()) loc.bearing else -1f,
            time = loc.time, provider = loc.provider ?: "",
            elapsedMs = loc.elapsedRealtimeNanos / 1_000_000L,
        )
    }

    @SuppressLint("MissingPermission")
    @Synchronized
    fun request(key: String, intervalMs: Long) {
        requesters[key] = intervalMs
        _requesters.value = requesters.toMap()
        apply()
    }

    @Synchronized
    fun release(key: String) {
        requesters.remove(key)
        _requesters.value = requesters.toMap()
        apply()
    }

    @Synchronized
    fun setEnabled(on: Boolean) {
        prefs.gpsOff = !on
        _enabled.value = on
        if (!on) _sats.value = 0 to 0
        // 기기 위치 설정이 그사이 바뀌었을 수 있어 주기가 같아도 다시 건다.
        activeInterval = -2L
        apply()
    }

    @SuppressLint("MissingPermission")
    private fun apply() {
        if (!hasPermission()) return
        val want = if (_enabled.value) requesters.values.minOrNull() ?: -1L else -1L
        if (want == activeInterval) return
        runCatching {
            lm.removeUpdates(listener)
            gpsActive = false
            activeInterval = want
            if (want >= 0 && lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, want, 0f, listener, Looper.getMainLooper())
                gpsActive = true
            }
        }
        // 위치 요청이 실패했거나 꺼졌으면 위성 상태도 내린다. 주기만 바뀐 것이면 걸어 둔 콜백을 그대로 둔다.
        syncGnss()
        if (want < 0) return
        // 네트워크 위치는 요청하지 않는다. 데이터 통신이 없으면 답이 거의 오지 않는데, 요청하는 동안 Wi-Fi 스캔과 기지국 조회는 계속 돈다.
        // 시스템이 이미 들고 있는 마지막 위치를 읽는 것은 비용이 없어 첫 표시용으로 남긴다.
        if (_fix.value == null) {
            runCatching {
                (lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER))
                    ?.let { publish(it) }
            }
        }
    }

    /** 위성 수를 보는 화면이 있고 GPS 가 켜져 있을 때만 위성 상태 콜백을 걸어 둔다. [apply] 와 같은 잠금 안에서 부른다. */
    @SuppressLint("MissingPermission")
    private fun syncGnss() {
        val want = satsWatched && gpsActive
        if (want == gnssRegistered) return
        if (want) {
            @Suppress("DEPRECATION")
            gnssRegistered = runCatching { lm.registerGnssStatusCallback(gnssCallback, handler) }.getOrDefault(false)
        } else {
            runCatching { lm.unregisterGnssStatusCallback(gnssCallback) }
            gnssRegistered = false
        }
    }

    /** 권한이 새로 승인된 뒤 요청을 다시 적용 */
    @Synchronized
    fun reapply() {
        activeInterval = -2L
        apply()
    }
}
