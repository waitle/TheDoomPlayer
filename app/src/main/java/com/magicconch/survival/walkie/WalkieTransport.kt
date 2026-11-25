package com.magicconch.survival.walkie

import androidx.annotation.StringRes
import com.magicconch.survival.R
import android.content.Context
import android.os.Handler
import android.os.Looper
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy

/** 엔진이 받는 전송 계층 사건. 모두 메인 스레드에서 호출되고, [WalkieTransport.stop] 뒤에는 오지 않는다. */
interface WalkieTransportEvents {
    fun onHubFound(endpoint: String, hubId: Int)
    fun onConnected(endpoint: String, outgoing: Boolean)
    fun onConnectFailed(endpoint: String)
    fun onDisconnected(endpoint: String)
    fun onFrame(endpoint: String, frame: ByteArray)
    fun onFailure(message: RadioMsg)
    fun onLinkInfo(info: RadioMsg?)
}

/** 메인 스레드에서만 호출한다. 한 인스턴스는 채널 입장 한 번에 대응한다. */
interface WalkieTransport {
    /** 저대역 음성만 안정적으로 지나가는 연결(Coded PHY)이 있으면 true. */
    val lowBitrate: Boolean

    fun setHosting(on: Boolean)
    fun setScanning(on: Boolean, thorough: Boolean)
    fun connect(endpoint: String)
    fun disconnect(endpoint: String)
    fun disconnectAll()

    /** [droppable]이면 밀릴 때 버려도 되는 음성이다. */
    fun send(endpoints: Collection<String>, frame: ByteArray, droppable: Boolean)

    /** 광고·검색은 즉시 멈추고, 이미 보낸 프레임이 나갈 시간을 잠깐 준 뒤 연결을 닫는다. */
    fun stop()
}

/** Nearby Connections P2P_STAR 전송. 통신 거리보다 음질과 호환성이 나은 방식이다. */
class NearbyTransport(
    ctx: Context,
    channelCode: String,
    private val me: WalkiePeer,
    private val events: WalkieTransportEvents,
) : WalkieTransport {
    private val client = Nearby.getConnectionsClient(ctx.applicationContext)
    private val main = Handler(Looper.getMainLooper())
    private val serviceId = WalkieChannel.serviceId(channelCode)
    private val found = HashSet<String>()
    private var stopped = false
    private var hosting = false
    private var scanning = false
    private var pending: String? = null

    override val lowBitrate = false

    init {
        // 앞선 인스턴스의 지연된 정리를 기다리지 않고 지금 끊어, 새 세션의 연결이 끊기는 일을 막는다.
        current?.let { client.stopAllEndpoints() }
        current = this
    }

    override fun setHosting(on: Boolean) {
        if (stopped || on == hosting) return
        hosting = on
        if (on) {
            client.startAdvertising(me.endpointName(), serviceId, connectionCallback, AdvertisingOptions.Builder().setStrategy(Strategy.P2P_STAR).build())
                .addOnFailureListener { fail(R.string.wk_err_nearby_open, it) }
        } else {
            client.stopAdvertising()
        }
    }

    override fun setScanning(on: Boolean, thorough: Boolean) {
        if (stopped || on == scanning) return
        scanning = on
        if (on) {
            found.clear()
            client.startDiscovery(serviceId, discoveryCallback, DiscoveryOptions.Builder().setStrategy(Strategy.P2P_STAR).build())
                .addOnFailureListener {
                    scanning = false
                    fail(R.string.wk_err_nearby_scan, it)
                }
        } else {
            client.stopDiscovery()
        }
    }

    override fun connect(endpoint: String) {
        if (stopped) return
        pending = endpoint
        client.requestConnection(me.endpointName(), endpoint, connectionCallback).addOnFailureListener {
            if (stopped) return@addOnFailureListener
            if (pending == endpoint) {
                pending = null
                events.onConnectFailed(endpoint)
            }
            fail(R.string.wk_err_nearby_connect, it)
        }
    }

    override fun disconnect(endpoint: String) {
        if (!stopped) client.disconnectFromEndpoint(endpoint)
    }

    override fun disconnectAll() {
        if (!stopped) client.stopAllEndpoints()
    }

    override fun send(endpoints: Collection<String>, frame: ByteArray, droppable: Boolean) {
        if (!stopped && endpoints.isNotEmpty()) client.sendPayload(endpoints.toList(), Payload.fromBytes(frame))
    }


    override fun stop() {
        if (stopped) return
        stopped = true
        if (hosting) client.stopAdvertising()
        if (scanning) client.stopDiscovery()
        main.postDelayed({ if (current === this) { current = null; client.stopAllEndpoints() } }, FLUSH_MS)
    }

    private fun fail(@StringRes what: Int, e: Exception) {
        if (stopped) return
        val code = (e as? ApiException)?.statusCode
        when (code) {
            ConnectionsStatusCodes.STATUS_ALREADY_ADVERTISING,
            ConnectionsStatusCodes.STATUS_ALREADY_DISCOVERING,
            ConnectionsStatusCodes.STATUS_ALREADY_CONNECTED_TO_ENDPOINT -> return
        }
        events.onFailure(RadioMsg(what, listOf((code ?: e.message ?: e.javaClass.simpleName).toString())))
    }

    private val discoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            if (stopped) return
            val other = WalkiePeer.parse(info.endpointName) ?: return
            if (other.id != me.id) events.onHubFound(endpointId, other.id)
        }

        override fun onEndpointLost(endpointId: String) = Unit
    }

    private val connectionCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            if (stopped) {
                client.rejectConnection(endpointId)
                return
            }
            val accept = if (info.isIncomingConnection) hosting else endpointId == pending
            if (accept) client.acceptConnection(endpointId, payloadCallback) else client.rejectConnection(endpointId)
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            if (stopped) return
            val outgoing = endpointId == pending
            if (outgoing) pending = null
            when {
                result.status.isSuccess -> events.onConnected(endpointId, outgoing)
                outgoing -> events.onConnectFailed(endpointId)
            }
        }

        override fun onDisconnected(endpointId: String) {
            if (!stopped) events.onDisconnected(endpointId)
        }
    }

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            if (stopped) return
            payload.asBytes()?.let { events.onFrame(endpointId, it) }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) = Unit
    }

    private companion object {
        const val FLUSH_MS = 300L
        var current: NearbyTransport? = null
    }
}
