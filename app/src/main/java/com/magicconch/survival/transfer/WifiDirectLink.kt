package com.magicconch.survival.transfer

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.net.InetAddress
import kotlin.coroutines.resume

/**
 * Wi-Fi Direct 그룹을 만들거나 그룹에 들어간다. 공유기와 인터넷이 필요 없다.
 * 이름과 비밀번호를 양쪽이 코드에서 같게 만들어 쓰므로 주변 기기 검색과 수락 창을 거치지 않는다.
 * 권한은 화면에서 먼저 받는다.
 */
@SuppressLint("MissingPermission")
class WifiDirectLink(private val ctx: Context, private val automatic: Boolean = false) : Closeable {
    private val manager = ctx.getSystemService(WifiP2pManager::class.java)
        ?: throw TransferFailure(TransferFailure.Reason.UNSUPPORTED)
    private val channel = manager.initialize(ctx, ctx.mainLooper, null)
        ?: throw TransferFailure(TransferFailure.Reason.UNSUPPORTED)
    private val info = MutableStateFlow<WifiP2pInfo?>(null)
    private var touched = false
    val groupFormed: Boolean get() = info.value?.groupFormed == true
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            manager.requestConnectionInfo(channel) { info.value = it }
        }
    }

    init {
        ContextCompat.registerReceiver(
            ctx, receiver, IntentFilter(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    /** 보내는 쪽. 만들어진 그룹에서 이 기기의 주소를 돌려준다. */
    suspend fun host(spec: TransferLinkSpec, fast: Boolean): InetAddress {
        requireWifi()
        leaveOtherGroup(spec)
        // 5GHz 를 못 쓰는 나라와 기기가 있어 안 되면 자동으로 내린다.
        val bands = if (fast) listOf(WifiP2pConfig.GROUP_OWNER_BAND_5GHZ, WifiP2pConfig.GROUP_OWNER_BAND_AUTO)
        else listOf(WifiP2pConfig.GROUP_OWNER_BAND_AUTO)
        touched = true
        for (band in bands) {
            val config = WifiP2pConfig.Builder()
                .setNetworkName(spec.networkName).setPassphrase(spec.passphrase)
                .enablePersistentMode(false).setGroupOperatingBand(band).build()
            if (call { manager.createGroup(channel, config, it) } != null) continue
            val formed = withTimeoutOrNull(HOST_TIMEOUT_MS) { info.first { it?.groupFormed == true && it.isGroupOwner } }
            formed?.groupOwnerAddress?.let { return it }
            call { manager.removeGroup(channel, it) }
        }
        throw TransferFailure(TransferFailure.Reason.GROUP_FAILED)
    }

    /** 받는 쪽. 보내는 기기의 주소를 돌려준다. */
    suspend fun join(spec: TransferLinkSpec): InetAddress {
        requireWifi()
        // 이 연결로 이미 들어간 그룹이면 그대로 쓴다. 기기에 따라 그룹 이름이 비어 보여 이름으로는 가릴 수 없다.
        val current = info.value
        if (touched && current?.groupFormed == true && !current.isGroupOwner && current.groupOwnerAddress != null) return current.groupOwnerAddress
        leaveOtherGroup(spec)
        val config = WifiP2pConfig.Builder().setNetworkName(spec.networkName).setPassphrase(spec.passphrase).build()
        touched = true
        val refused = call { manager.connect(channel, config, it) }
        if (refused != null) {
            Log.w(TAG, "connect refused: $refused")
            throw TransferFailure(TransferFailure.Reason.NOT_FOUND)
        }
        val formed = withTimeoutOrNull(JOIN_TIMEOUT_MS) { info.first { it?.groupFormed == true && !it.isGroupOwner } }
        if (formed == null) {
            call { manager.cancelConnect(channel, it) }
            throw TransferFailure(TransferFailure.Reason.NOT_FOUND)
        }
        return formed.groupOwnerAddress ?: throw TransferFailure(TransferFailure.Reason.NOT_FOUND)
    }

    private fun requireWifi() {
        val wifi = ctx.getSystemService(WifiManager::class.java)
        if (wifi?.isWifiEnabled != true) throw TransferFailure(TransferFailure.Reason.WIFI_OFF)
        // Android 12 이하는 위치 권한이 있어도 위치 서비스가 꺼져 있으면 Wi-Fi Direct 를 거부한다.
        if (Build.VERSION.SDK_INT < 33 && ctx.getSystemService(LocationManager::class.java)?.isLocationEnabled == false) {
            throw TransferFailure(TransferFailure.Reason.LOCATION_OFF)
        }
    }

    /** 이전에 끝내지 못한 다른 그룹이 있으면 새 그룹을 만들 수 없다. 우리 그룹이면 그대로 쓴다. */
    private suspend fun leaveOtherGroup(spec: TransferLinkSpec) {
        val group = suspendCancellableCoroutine<WifiP2pGroup?> { c -> manager.requestGroupInfo(channel) { c.resume(it) } }
        if (group == null || group.networkName == spec.networkName) return
        if (automatic) throw TransferFailure(TransferFailure.Reason.GROUP_FAILED)
        Log.w(TAG, "leaving group '${group.networkName}'")
        call { manager.removeGroup(channel, it) }
        withTimeoutOrNull(LEAVE_TIMEOUT_MS) { info.first { it?.groupFormed == false } }
    }

    /** 실패 사유를 돌려주고 성공이면 null. 프레임워크가 바쁘면 잠시 뒤 다시 시도한다. */
    private suspend fun call(action: (WifiP2pManager.ActionListener) -> Unit): Int? {
        var reason: Int? = null
        repeat(BUSY_RETRIES) {
            reason = suspendCancellableCoroutine { c ->
                action(object : WifiP2pManager.ActionListener {
                    override fun onSuccess() = c.resume(null)
                    override fun onFailure(r: Int) = c.resume(r)
                })
            }
            if (reason == WifiP2pManager.P2P_UNSUPPORTED) throw TransferFailure(TransferFailure.Reason.UNSUPPORTED)
            if (reason != WifiP2pManager.BUSY) return reason
            delay(BUSY_DELAY_MS)
        }
        return reason
    }

    override fun close() {
        runCatching { ctx.unregisterReceiver(receiver) }
        // removeGroup 은 기기 전체에 적용되므로 이 연결이 그룹을 건드렸을 때만 부른다.
        // 협상 중이면 removeGroup 이 거절되어 다음 시도가 막히므로 먼저 취소한다.
        if (touched) {
            runCatching { manager.cancelConnect(channel, null) }
            runCatching { manager.removeGroup(channel, null) }
        }
        runCatching { channel.close() }
    }

    private companion object {
        const val TAG = "Transfer"
        const val HOST_TIMEOUT_MS = 15_000L
        const val JOIN_TIMEOUT_MS = 40_000L
        const val LEAVE_TIMEOUT_MS = 5_000L
        const val BUSY_RETRIES = 4
        const val BUSY_DELAY_MS = 1_500L
    }
}
