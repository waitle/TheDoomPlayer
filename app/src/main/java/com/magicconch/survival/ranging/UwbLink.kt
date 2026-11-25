package com.magicconch.survival.ranging

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.uwb.RangingParameters
import androidx.core.uwb.RangingResult
import androidx.core.uwb.UwbAddress
import androidx.core.uwb.UwbClientSessionScope
import androidx.core.uwb.UwbComplexChannel
import androidx.core.uwb.UwbControleeSessionScope
import androidx.core.uwb.UwbControllerSessionScope
import androidx.core.uwb.UwbDevice
import androidx.core.uwb.UwbManager
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

/** 한 번의 UWB 측정값. 방향은 기기가 지원할 때만 있다. */
data class UwbReading(val distanceM: Float, val azimuthDeg: Float?, val elevationDeg: Float?)

/** 이 기기에서 UWB를 쓸 수 있는지. 없는 기기에서는 라이브러리를 건드리지 않는다. */
object UwbSupport {
    private const val FEATURE = "android.hardware.uwb"

    fun hardware(ctx: Context): Boolean =
        Build.VERSION.SDK_INT >= 31 && ctx.packageManager.hasSystemFeature(FEATURE)

    /** 하드웨어가 있는데 권한이 없을 때 요청할 권한. */
    fun missingPermission(ctx: Context): String? {
        if (!hardware(ctx)) return null
        val permission = Manifest.permission.UWB_RANGING
        return permission.takeIf { ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED }
    }

    fun usable(ctx: Context): Boolean = hardware(ctx) && missingPermission(ctx) == null
}

object UwbLink {
    private const val SHORT_ADDRESS_SIZE = 2

    /** 비행기 모드 등으로 지금 꺼져 있으면 null. */
    suspend fun controller(ctx: Context): UwbControllerSessionScope? =
        manager(ctx)?.takeIf { it.isAvailable() }?.controllerSessionScope()

    suspend fun controlee(ctx: Context): UwbControleeSessionScope? =
        manager(ctx)?.takeIf { it.isAvailable() }?.controleeSessionScope()

    /** 만들 때마다 시스템 서비스에 새로 연결되고 풀어 주는 방법이 없어, 판마다 새로 만들지 않고 하나만 둔다. */
    @Volatile
    private var cached: UwbManager? = null

    private fun manager(ctx: Context): UwbManager? {
        if (!UwbSupport.usable(ctx)) return null
        return cached ?: UwbManager.createInstance(ctx.applicationContext).also { cached = it }
    }

    fun addressOf(scope: UwbClientSessionScope): Int? = addressOf(scope.localAddress.address)

    /** 단축 주소만 다룬다. 다른 길이는 광고에 실을 수 없어 UWB를 쓰지 않는 쪽으로 처리한다. */
    fun addressOf(bytes: ByteArray): Int? =
        if (bytes.size != SHORT_ADDRESS_SIZE) null
        else ((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)

    fun address(addr: Int) = UwbAddress(byteArrayOf((addr shr 8).toByte(), addr.toByte()))

    fun parameters(p: UwbParams, peers: List<Int>) = RangingParameters(
        uwbConfigType = if (p.multicast) RangingParameters.CONFIG_MULTICAST_DS_TWR else RangingParameters.CONFIG_UNICAST_DS_TWR,
        sessionId = p.sessionId,
        subSessionId = 0,
        sessionKeyInfo = p.key,
        subSessionKeyInfo = null,
        complexChannel = UwbComplexChannel(p.channel, p.preamble),
        peerDevices = peers.map { UwbDevice(address(it)) },
        updateRateType = RangingParameters.RANGING_UPDATE_RATE_AUTOMATIC,
    )

    /**
     * 측정 결과를 받다가 [idleMs] 동안 측정값이 없으면 끝낸다. 상대가 사라져도 세션이 계속 돌며
     * 배터리를 쓰지 않게 한다.
     */
    suspend fun collectUntilIdle(
        flow: Flow<RangingResult>,
        idleMs: Long,
        stopOnFailure: Boolean = true,
        onReading: (peer: Int?, reading: UwbReading) -> Unit,
    ) = coroutineScope {
        var last = SystemClock.elapsedRealtime()
        val collector = launch {
            flow.takeWhile { !stopOnFailure || it !is RangingResult.RangingResultFailure }.collect { result ->
                if (result !is RangingResult.RangingResultPosition) return@collect
                val distance = result.position.distance?.value ?: return@collect
                last = SystemClock.elapsedRealtime()
                onReading(
                    addressOf(result.device.address.address),
                    UwbReading(distance, result.position.azimuth?.value, result.position.elevation?.value),
                )
            }
        }
        while (collector.isActive && SystemClock.elapsedRealtime() - last <= idleMs) delay(IDLE_CHECK_MS)
        collector.cancel()
    }

    private const val IDLE_CHECK_MS = 1_000L
}
