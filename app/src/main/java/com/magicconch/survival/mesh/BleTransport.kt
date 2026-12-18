package com.magicconch.survival.mesh

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.AdvertisingSetCallback
import android.bluetooth.le.AdvertisingSetParameters
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.ParcelUuid
import android.util.Log
import androidx.annotation.StringRes
import com.magicconch.survival.R
import java.util.UUID

interface LinkListener {
    fun onLinkUp(linkId: String, initiatedByMe: Boolean)
    fun onLinkDown(linkId: String)
    fun onFrame(linkId: String, frame: ByteArray)
    fun onRadioStatus(@StringRes problem: Int?, code: Int = 0)

    /** 링크의 PHY가 바뀌어 사진 조각을 실을 수 있는지가 달라졌을 수 있다. */
    fun onLinkPhyChanged(linkId: String) {}
    fun onLinkRssi(linkId: String, dbm: Int) {}

    /** 가장자리 방송으로 들은 RLNC 심볼([EdgeWire]). [BleTransport.setEdgeRx]를 켠 동안만 온다. */
    fun onEdgeSymbol(data: ByteArray) {}
}

/**
 * BLE GATT 링크 계층. 모든 기기가 광고·스캔(중앙)·GATT 서버(주변)를 동시에 수행해 메시를 이룬다.
 * MAC 주소는 수시로 바뀌므로 광고에 든 임시 ID로 상대를 구분한다. 모든 상태는 [handler] 스레드에서만 다룬다.
 *
 * 두 기기가 모두 LE Coded PHY를 지원하면 Coded 광고·스캔으로 먼 상대까지 찾고 Coded로 연결한다.
 * 연결한 뒤 신호가 충분히 강해지면 1M으로 올리고 약해지면 다시 Coded로 내린다([PhyPolicy]).
 * 지원하지 않는 기기와는 지금까지처럼 1M으로만 동작한다.
 */
@SuppressLint("MissingPermission") // 시작 전에 UI가 권한을 확인하고, 호출마다 SecurityException을 처리한다.
class BleTransport(
    private val context: Context,
    private val handler: Handler,
    private val listener: LinkListener,
    private val clock: () -> Long,
) {
    enum class Power { LOW, NORMAL, HIGH }

    private abstract inner class Link(val id: String, val address: String, val initiatedByMe: Boolean) {
        var chunkSize = DEFAULT_CHUNK
        var up = false
        var inFlightSince = 0L
        val deframer = LinkDeframer()
        val queue = ArrayDeque<ByteArray>()
        var queuedBytes = 0

        /** 지금 링크가 쓰는 PHY가 Coded인지. 사진 조각은 Coded(또는 아직 모르는) 링크로 보내지 않는다. */
        var coded = false

        abstract fun write(chunk: ByteArray): Boolean
        abstract fun close()
    }

    private inner class ClientLink(id: String, address: String, val ephemeral: String, val viaCoded: Boolean) : Link(id, address, true) {
        var gatt: BluetoothGatt? = null
        var characteristic: BluetoothGattCharacteristic? = null
        val connectStartedAt = clock()

        init {
            // 연결에 쓴 경로로 시작하고, PHY 변경 알림이 오면 갱신한다.
            coded = viaCoded
        }

        val phyTrend = PhyPolicy.Trend()
        var lastRssiPollAt = 0L

        override fun write(chunk: ByteArray): Boolean {
            val g = gatt ?: return false
            val c = characteristic ?: return false
            return if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(c, chunk, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run {
                    c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                    c.value = chunk
                    g.writeCharacteristic(c)
                }
            }
        }

        override fun close() {
            runCatching { gatt?.disconnect() }
            runCatching { gatt?.close() }
            gatt = null
        }
    }

    private inner class ServerLink(id: String, val device: BluetoothDevice) : Link(id, device.address, false) {
        val connectedAt = clock()

        init {
            // 상대가 정한 PHY는 읽어 보기 전까지 모른다. Coded를 지원하지 않는 기기라면 1M뿐이다.
            coded = codedSupported
        }

        override fun write(chunk: ByteArray): Boolean {
            val s = gattServer ?: return false
            val c = serverCharacteristic ?: return false
            return if (Build.VERSION.SDK_INT >= 33) {
                s.notifyCharacteristicChanged(device, c, false, chunk) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run {
                    c.value = chunk
                    s.notifyCharacteristicChanged(device, c, false)
                }
            }
        }

        override fun close() {
            runCatching { gattServer?.cancelConnection(device) }
        }
    }

    private class Seen(var device: BluetoothDevice, val firstSeen: Long, var lastSeen: Long, var pairing: Boolean) {
        var retryAt = 0L
        var failures = 0

        // 같은 상대가 1M 광고와 Coded 광고로 따로 보일 수 있고, 두 광고의 주소가 다를 수 있어 경로별로 기억한다.
        var legacyDevice: BluetoothDevice? = null
        var legacyAt = 0L
        var legacyRssi = 0f
        var lastRssi: Int? = null
        var legacyFailures = 0
        var codedDevice: BluetoothDevice? = null
        var codedAt = 0L
        var codedFailures = 0

        fun heard(device: BluetoothDevice, coded: Boolean, rssi: Int, now: Long, freshMs: Long) {
            if (rssi in -127..-1) lastRssi = rssi
            if (coded) {
                codedDevice = device
                codedAt = now
            } else {
                // 순간 값은 흔들리므로, 최근에 들은 값이 있으면 섞는다.
                legacyRssi = if (legacyDevice != null && now - legacyAt <= freshMs) legacyRssi * 0.7f + rssi * 0.3f else rssi.toFloat()
                legacyDevice = device
                legacyAt = now
            }
        }

        fun pickCoded(now: Long, freshMs: Long): Boolean = PhyPolicy.connectViaCoded(
            codedFresh = codedDevice != null && now - codedAt <= freshMs,
            legacyFresh = legacyDevice != null && now - legacyAt <= freshMs,
            legacyRssi = legacyRssi,
            codedFailures = codedFailures,
            legacyFailures = legacyFailures,
        )
    }

    private val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? get() = manager?.adapter

    private val links = LinkedHashMap<String, Link>()
    private val seen = HashMap<String, Seen>()
    private var gattServer: BluetoothGattServer? = null
    private var serverCharacteristic: BluetoothGattCharacteristic? = null

    private var running = false
    private var receiverRegistered = false
    private var ephemeral = ByteArray(LinkFrame.EPHEMERAL_SIZE)
    private var pairingOpen = false
    private var joining = false
    private var power = Power.NORMAL
    private var codedKnown = false

    /** 블루투스가 꺼져 있으면 false가 나오므로, true일 때만 기억한다. */
    private val codedSupported: Boolean
        get() {
            if (codedKnown) return true
            val ok = runCatching { adapter?.isLeCodedPhySupported == true && adapter?.isLeExtendedAdvertisingSupported == true }.getOrDefault(false)
            codedKnown = ok
            return ok
        }

    private var advertising = false
    private var codedAdvertising: AdvertisingSetCallback? = null
    private var codedAdvFailures = 0
    private var scanning = false
    private var codedScanning = false
    private var codedScanFailures = 0
    private var scanStartedAt = 0L
    private var activeScanMode = ScanSettings.SCAN_MODE_LOW_POWER
    /** 지금 도는 스캔의 결과 묶음 지연(ms). 절전 여부가 바뀌면 이 값이 달라져 스캔을 다시 건다. */
    private var activeReportDelay = 0L
    /** Coded 스캔이 묶음 전달을 거부한 기기. 이번 실행에서는 Coded 스캔만 묶지 않는다. */
    private var codedNoBatch = false
    /** 1M 스캔이 묶음 전달을 거부한 기기. 이번 실행에서는 묶지 않는다. */
    private var noBatch = false

    // ---------- 가장자리 방송(RLNC 심볼) ----------
    private var edgeRx = false
    private var edgeSet: android.bluetooth.le.AdvertisingSet? = null
    private var edgeCallback: AdvertisingSetCallback? = null
    private var edgeFailures = 0
    private val edgeQueue = ArrayDeque<ByteArray>()
    private var edgeIdleSince = 0L

    /** 연결 없이 확장 광고로 심볼을 뿌릴 수 있는 기기. 광고 데이터가 한 심볼보다 길어야 한다. */
    val edgeSupported: Boolean
        get() = codedSupported && runCatching { (adapter?.leMaximumAdvertisingDataLength ?: 0) >= EDGE_MIN_ADV_LEN }.getOrDefault(false)

    /** 가장자리 방송 심볼도 함께 듣는다. Coded 스캔의 필터가 바뀌므로 그 스캔만 다시 건다. */
    fun setEdgeRx(on: Boolean) {
        if (edgeRx == on) return
        edgeRx = on
        handler.removeCallbacks(edgeRxRestart)
        restartCodedForEdge()
    }

    /** 안드로이드의 스캔 시작 횟수 제한(30초 5번)을 넘기지 않도록, 여유가 없으면 그만큼 뒤로 미룬다. */
    private val edgeRxRestart = Runnable { restartCodedForEdge() }

    private fun restartCodedForEdge() {
        if (!running || !codedScanning) return
        val wait = com.magicconch.survival.beacon.ScanStartLimiter.shared.waitMs(android.os.SystemClock.elapsedRealtime())
        if (wait > 0) {
            handler.postDelayed(edgeRxRestart, wait)
            return
        }
        stopCodedScan()
        adapter?.bluetoothLeScanner?.let { startCodedScan(it, activeScanMode) }
    }

    /** 심볼 하나를 방송 줄에 넣는다. 줄이 길면 가장 오래된 것을 버린다(새 패킷이 늦지 않게). */
    fun queueEdge(symbol: ByteArray) {
        if (!running || !edgeSupported || edgeFailures >= MAX_CODED_FAILURES) return
        if (symbol.size + EDGE_AD_OVERHEAD > EDGE_MIN_ADV_LEN) return
        while (edgeQueue.size >= EDGE_QUEUE_MAX) edgeQueue.removeFirst()
        edgeQueue.addLast(symbol)
        if (edgeCallback == null) startEdgeSet(edgeQueue.removeFirst())
    }

    val edgeBacklog: Int get() = edgeQueue.size

    /** 방송을 그만둘 때 남은 심볼을 버린다(나중에 낡은 조각이 나가지 않게). */
    fun clearEdgeQueue() {
        edgeQueue.clear()
    }

    private fun edgeData(symbol: ByteArray) = AdvertiseData.Builder()
        .addServiceData(EDGE_SERVICE, symbol)
        .setIncludeDeviceName(false)
        .setIncludeTxPowerLevel(false)
        .build()

    private fun startEdgeSet(first: ByteArray) {
        val advertiser = adapter?.bluetoothLeAdvertiser ?: return
        val params = AdvertisingSetParameters.Builder()
            .setLegacyMode(false)
            .setConnectable(false)
            .setScannable(false)
            .setPrimaryPhy(BluetoothDevice.PHY_LE_CODED)
            .setSecondaryPhy(BluetoothDevice.PHY_LE_CODED)
            .setInterval(AdvertisingSetParameters.INTERVAL_LOW)
            .setTxPowerLevel(if (power == Power.LOW) AdvertisingSetParameters.TX_POWER_MEDIUM else AdvertisingSetParameters.TX_POWER_HIGH)
            .build()
        val callback = object : AdvertisingSetCallback() {
            override fun onAdvertisingSetStarted(set: android.bluetooth.le.AdvertisingSet?, txPower: Int, status: Int) {
                handler.post {
                    if (edgeCallback !== this) {
                        // 시작을 기다리는 사이 접었다. 늦게라도 시작됐으면 끈다(참조를 잃은 광고가 남지 않게).
                        if (set != null) runCatching { adapter?.bluetoothLeAdvertiser?.stopAdvertisingSet(this) }
                        return@post
                    }
                    if (status != ADVERTISE_SUCCESS || set == null) {
                        edgeCallback = null
                        edgeFailures++
                        return@post
                    }
                    edgeSet = set
                    edgeIdleSince = clock()
                    handler.postDelayed(edgeStep, EDGE_STEP_MS)
                }
            }
        }
        edgeCallback = callback
        try {
            advertiser.startAdvertisingSet(params, edgeData(first), null, null, null, callback, handler)
        } catch (e: RuntimeException) {
            edgeCallback = null
            edgeFailures++
        }
    }

    /** 일정 간격으로 광고 내용을 다음 심볼로 바꾼다. 한동안 보낼 것이 없으면 광고를 접는다. */
    private val edgeStep = object : Runnable {
        override fun run() {
            val set = edgeSet ?: return
            val next = edgeQueue.removeFirstOrNull()
            val now = clock()
            if (next != null) {
                runCatching { set.setAdvertisingData(edgeData(next)) }
                edgeIdleSince = now
            } else if (now - edgeIdleSince > EDGE_IDLE_STOP_MS) {
                stopEdgeSet()
                return
            }
            handler.postDelayed(this, EDGE_STEP_MS)
        }
    }

    private fun stopEdgeSet() {
        handler.removeCallbacks(edgeStep)
        val callback = edgeCallback ?: return
        edgeCallback = null
        edgeSet = null
        runCatching { adapter?.bluetoothLeAdvertiser?.stopAdvertisingSet(callback) }
    }

    /** 이미 링크가 있는 상대의 임시 ID. 같은 기기에 두 번 연결하지 않기 위해 관리자가 채운다. */
    var linkedEphemerals: () -> Set<String> = { emptySet() }

    private val ephemeralHex: String get() = ephemeral.hex()

    // ---------- 수명 주기 ----------

    fun start(ephemeralId: ByteArray, pairing: Boolean, powerMode: Power) {
        ephemeral = ephemeralId
        pairingOpen = pairing
        power = powerMode
        if (running) return
        running = true
        registerReceiver()
        startRadio()
        handler.postDelayed(tick, TICK_MS)
    }

    /** 권한이 없어 시작하지 못한 무선을 다시 건다. */
    fun retry() {
        if (!running) return
        stopRadio()
        startRadio()
    }

    fun stop() {
        if (!running) return
        running = false
        handler.removeCallbacks(tick)
        handler.removeCallbacks(edgeRxRestart)
        edgeQueue.clear()
        unregisterReceiver()
        stopRadio()
        listener.onRadioStatus(null)
    }

    private fun startRadio() {
        val a = adapter
        if (a == null) {
            listener.onRadioStatus(R.string.ms_bt_unsupported)
            return
        }
        if (!a.isEnabled) {
            listener.onRadioStatus(R.string.ms_bt_off)
            return
        }
        listener.onRadioStatus(null)
        codedAdvFailures = 0
        codedScanFailures = 0
        try {
            openServer()
            startScan()
        } catch (e: SecurityException) {
            listener.onRadioStatus(R.string.ms_bt_permission)
        }
    }

    private fun stopRadio() {
        stopAdvertising()
        stopScan()
        links.values.toList().forEach { dropLink(it, close = true) }
        seen.clear()
        runCatching { gattServer?.close() }
        gattServer = null
        serverCharacteristic = null
    }

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val state = intent?.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
            handler.post {
                if (!running) return@post
                when (state) {
                    BluetoothAdapter.STATE_ON -> startRadio()
                    BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                        // 어댑터가 꺼지면 광고·스캔 객체가 무효가 되므로 상태만 비운다.
                        stopRadio()
                        listener.onRadioStatus(R.string.ms_bt_off)
                    }
                }
            }
        }
    }

    private fun registerReceiver() {
        if (receiverRegistered) return
        context.registerReceiver(stateReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        receiverRegistered = true
    }

    private fun unregisterReceiver() {
        if (!receiverRegistered) return
        runCatching { context.unregisterReceiver(stateReceiver) }
        receiverRegistered = false
    }

    // ---------- 광고 ----------

    fun updateAdvertisement(ephemeralId: ByteArray, pairing: Boolean) {
        val changed = !ephemeral.contentEquals(ephemeralId) || pairing != pairingOpen
        ephemeral = ephemeralId
        pairingOpen = pairing
        if (changed && running && gattServer != null) {
            stopAdvertising()
            startAdvertising()
        }
    }

    fun setJoining(value: Boolean) {
        joining = value
        restartScanForPower()
    }

    fun setPower(mode: Power) {
        if (power == mode) return
        power = mode
        restartScanForPower()
        if (advertising) {
            stopAdvertising()
            startAdvertising()
        }
    }

    /** 안드로이드는 30초에 5번 넘는 스캔 시작을 막으므로, 너무 잦으면 다음 틱으로 미룬다. */
    private fun restartScanForPower() {
        // 묶음 지연이 5초↔15초로만 바뀌는 것(절전 켜고 끄기)으로는 다시 시작하지 않는다. 스캔 시작 횟수만 갉아먹고,
        // 새 값은 다음 정기 재시작 때 들어간다. 바로 받기↔묶어 받기가 바뀔 때만 다시 건다.
        val liveChanged = (activeReportDelay == 0L) != (desiredReportDelay() == 0L)
        if (!running || !scanning || (activeScanMode == desiredScanMode() && !liveChanged)) return
        if (clock() - scanStartedAt < MIN_SCAN_RESTART_MS) return
        // 1M·Coded 두 번을 새로 시작하므로 시작 횟수 창에 여유가 없으면 다음 틱으로 미룬다.
        if (com.magicconch.survival.beacon.ScanStartLimiter.shared.waitMs(android.os.SystemClock.elapsedRealtime(), reserve = 1) > 0) return
        stopScan()
        startScan()
    }

    /** 경로를 '최근에 들었다'고 보는 시간. 결과를 묶어 받으면 그만큼 늦게 도착하므로 묶음 지연을 더한다. */
    private fun pathFreshMs(): Long = PATH_FRESH_MS + activeReportDelay

    private fun desiredScanMode(): Int = when {
        joining -> ScanSettings.SCAN_MODE_LOW_LATENCY
        power == Power.HIGH -> ScanSettings.SCAN_MODE_BALANCED
        else -> ScanSettings.SCAN_MODE_LOW_POWER
    }

    /**
     * 스캔 결과를 모아 받는 지연. 화면을 보고 있거나 짝을 맺는 중이면 바로 받고, 그 밖에는 묶어서 받아 CPU 가 덜 깨게 한다.
     * 묶어 받으면 새 상대와의 연결이 그만큼 늦게 시작될 뿐 이미 맺은 연결에는 영향이 없다. 칩이 묶음을 지원할 때만 쓴다.
     */
    private fun desiredReportDelay(): Long {
        val a = adapter ?: return 0L
        // 묶음 전달은 칩의 필터 오프로드도 있어야 받아 준다. 둘 중 하나라도 없으면 시작 자체가 실패한다.
        if (noBatch || !a.isOffloadedScanBatchingSupported || !a.isOffloadedFilteringSupported) return 0L
        return com.magicconch.survival.power.PowerPolicy.bleReportDelayMs(
            live = joining || power == Power.HIGH,
            saver = power == Power.LOW,
        )
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartFailure(errorCode: Int) {
            handler.post {
                advertising = false
                // 목록이 가득 찬 일시적 오류일 수 있어 다음 틱에서 다시 시도한다.
                if (errorCode == ADVERTISE_FAILED_FEATURE_UNSUPPORTED) {
                    listener.onRadioStatus(R.string.ms_adv_unsupported)
                }
            }
        }
    }

    private fun advertiseMode(): Int = when {
        pairingOpen -> AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY
        power == Power.LOW -> AdvertiseSettings.ADVERTISE_MODE_LOW_POWER
        else -> AdvertiseSettings.ADVERTISE_MODE_BALANCED
    }

    private fun startAdvertising() {
        if (advertising) return
        val advertiser = adapter?.bluetoothLeAdvertiser ?: run {
            listener.onRadioStatus(R.string.ms_adv_unsupported)
            return
        }
        val mode = advertiseMode()
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(mode)
            .setTxPowerLevel(
                if (com.magicconch.survival.power.PowerPolicy.txPower(sos = false, saver = power == Power.LOW) == com.magicconch.survival.power.TxPower.HIGH) {
                    AdvertiseSettings.ADVERTISE_TX_POWER_HIGH
                } else AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM,
            )
            .setConnectable(true)
            .build()
        val data = AdvertiseData.Builder().addServiceUuid(PARCEL_SERVICE).setIncludeDeviceName(false).build()
        val flags = if (pairingOpen) LinkFrame.FLAG_PAIRING else 0
        val response = AdvertiseData.Builder()
            .addServiceData(PARCEL_SERVICE, ephemeral + flags.toByte())
            .setIncludeDeviceName(false)
            .build()
        try {
            advertiser.startAdvertising(settings, data, response, advertiseCallback)
            advertising = true
            startCodedAdvertising(mode)
        } catch (e: SecurityException) {
            listener.onRadioStatus(R.string.ms_bt_permission)
        }
    }

    /**
     * Coded PHY로 나가는 연결 가능한 확장 광고. 확장 광고는 스캔 응답을 못 쓰므로 임시 ID를 광고 본문에 함께 싣는다.
     * 실패해도 1M 광고가 계속 나가므로 메시는 지금처럼 동작한다.
     */
    private fun startCodedAdvertising(legacyMode: Int) {
        if (codedAdvertising != null || codedAdvFailures >= MAX_CODED_FAILURES || !codedSupported) return
        val advertiser = adapter?.bluetoothLeAdvertiser ?: return
        val interval = when (legacyMode) {
            AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY -> AdvertisingSetParameters.INTERVAL_LOW
            AdvertiseSettings.ADVERTISE_MODE_LOW_POWER -> AdvertisingSetParameters.INTERVAL_HIGH
            else -> AdvertisingSetParameters.INTERVAL_MEDIUM
        }
        val params = AdvertisingSetParameters.Builder()
            .setLegacyMode(false)
            .setConnectable(true)
            .setScannable(false)
            .setPrimaryPhy(BluetoothDevice.PHY_LE_CODED)
            .setSecondaryPhy(BluetoothDevice.PHY_LE_CODED)
            .setInterval(interval)
            .setTxPowerLevel(
                if (com.magicconch.survival.power.PowerPolicy.txPower(sos = false, saver = power == Power.LOW) == com.magicconch.survival.power.TxPower.HIGH) {
                    AdvertisingSetParameters.TX_POWER_HIGH
                } else AdvertisingSetParameters.TX_POWER_MEDIUM,
            )
            .build()
        val flags = if (pairingOpen) LinkFrame.FLAG_PAIRING else 0
        val data = AdvertiseData.Builder()
            .addServiceUuid(PARCEL_SERVICE)
            .addServiceData(PARCEL_SERVICE, ephemeral + flags.toByte())
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .build()
        val callback = object : AdvertisingSetCallback() {
            override fun onAdvertisingSetStarted(set: android.bluetooth.le.AdvertisingSet?, txPower: Int, status: Int) {
                if (status == ADVERTISE_SUCCESS) return
                handler.post {
                    if (codedAdvertising === this) {
                        codedAdvertising = null
                        codedAdvFailures++
                    }
                }
            }
        }
        codedAdvertising = callback
        try {
            advertiser.startAdvertisingSet(params, data, null, null, null, callback, handler)
        } catch (e: RuntimeException) { // SecurityException 포함. 지원하지 않는 기기에서 던질 수도 있다.
            codedAdvertising = null
            codedAdvFailures++
        }
    }

    private fun stopAdvertising() {
        stopCodedAdvertising()
        // 전력 단계가 바뀌어 다시 걸 때도 불리므로 줄은 비우지 않는다. 다음 심볼을 넣을 때 새 세트로 이어 보낸다.
        stopEdgeSet()
        if (edgeQueue.isNotEmpty()) handler.post {
            if (running && edgeCallback == null && adapter?.isEnabled == true && edgeSupported && edgeFailures < MAX_CODED_FAILURES) {
                edgeQueue.removeFirstOrNull()?.let { startEdgeSet(it) }
            }
        }
        if (!advertising) return
        advertising = false
        runCatching { adapter?.bluetoothLeAdvertiser?.stopAdvertising(advertiseCallback) }
    }

    private fun stopCodedAdvertising() {
        val callback = codedAdvertising ?: return
        codedAdvertising = null
        runCatching { adapter?.bluetoothLeAdvertiser?.stopAdvertisingSet(callback) }
    }

    // ---------- 스캔 ----------

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handler.post { onScan(result) }
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            handler.post { results.forEach(::onScan) }
        }

        override fun onScanFailed(errorCode: Int) {
            handler.post {
                scanning = false
                // 묶음 전달을 못 하는 칩이면 오류로 알리지 않고 묶지 않은 채 다음 틱에 다시 건다.
                if (errorCode == SCAN_FAILED_FEATURE_UNSUPPORTED && activeReportDelay > 0L && !noBatch) {
                    noBatch = true
                    return@post
                }
                if (errorCode != SCAN_FAILED_ALREADY_STARTED) listener.onRadioStatus(R.string.ms_scan_failed, errorCode)
            }
        }
    }

    private fun startScan() {
        if (scanning) return
        val scanner = adapter?.bluetoothLeScanner ?: return
        val mode = desiredScanMode()
        val delay = desiredReportDelay()
        // 화면이 꺼지면 필터 없는 스캔은 막히므로 서비스 UUID 필터가 꼭 필요하다.
        val filter = ScanFilter.Builder().setServiceUuid(PARCEL_SERVICE).build()
        val settings = ScanSettings.Builder().setScanMode(mode).setReportDelay(delay).build()
        try {
            // 메신저 연결이 걸린 스캔이라 미루지 않는다. 덜 급한 스캔이 물러서도록 시작했다고 적어만 둔다.
            com.magicconch.survival.beacon.ScanStartLimiter.shared.record(android.os.SystemClock.elapsedRealtime())
            scanner.startScan(listOf(filter), settings, scanCallback)
            scanning = true
            activeScanMode = mode
            activeReportDelay = delay
            scanStartedAt = clock()
        } catch (e: SecurityException) {
            listener.onRadioStatus(R.string.ms_bt_permission)
            return
        }
        startCodedScan(scanner, mode)
    }

    /**
     * Coded 광고만 받는 두 번째 스캔. 1M 스캔은 손대지 않고 따로 두어, 이 기능이 실패해도 지금의 발견 경로는 그대로다.
     * 확장 스캔 하나로 합치면 일부 기기에서 1M 광고의 스캔 응답(임시 ID)이 따로 올 수 있어 나누었다.
     */
    private fun codedFilters(): List<ScanFilter> = buildList {
        add(ScanFilter.Builder().setServiceUuid(PARCEL_SERVICE).build())
        // 이전 버전(ttl 칸 없음)이 뿌린 심볼도 함께 듣는다. 필터는 하나만 맞아도 통과한다.
        if (edgeRx) listOf(EdgeWire.MAGIC, EdgeWire.MAGIC_V1).forEach { magic ->
            add(ScanFilter.Builder().setServiceData(EDGE_SERVICE, byteArrayOf(magic.toByte()), byteArrayOf(0xFF.toByte())).build())
        }
    }

    private fun startCodedScan(scanner: android.bluetooth.le.BluetoothLeScanner, mode: Int) {
        if (codedScanning || codedScanFailures >= MAX_CODED_FAILURES || !codedSupported) return
        val settings = ScanSettings.Builder()
            .setScanMode(mode)
            .setLegacy(false)
            .setPhy(BluetoothDevice.PHY_LE_CODED)
            // 가장자리 심볼은 200ms마다 바뀌어 묶어 받으면 대부분 사라지므로, 듣는 동안은 바로 받는다.
            .setReportDelay(if (codedNoBatch || edgeRx) 0L else activeReportDelay)
            .build()
        try {
            com.magicconch.survival.beacon.ScanStartLimiter.shared.record(android.os.SystemClock.elapsedRealtime())
            scanner.startScan(codedFilters(), settings, codedScanCallback)
            codedScanning = true
        } catch (e: RuntimeException) { // SecurityException 포함
            codedScanFailures++
        }
    }

    private fun stopScan() {
        stopCodedScan()
        if (!scanning) return
        scanning = false
        runCatching { adapter?.bluetoothLeScanner?.stopScan(scanCallback) }
    }

    private fun stopCodedScan() {
        if (!codedScanning) return
        codedScanning = false
        runCatching { adapter?.bluetoothLeScanner?.stopScan(codedScanCallback) }
    }

    private val codedScanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handler.post { onScan(result, coded = true) }
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            handler.post { results.forEach { onScan(it, coded = true) } }
        }

        override fun onScanFailed(errorCode: Int) {
            handler.post {
                codedScanning = false
                // 확장 스캔의 묶음 전달을 못 하는 칩이 있다. 그때는 실패로 세지 않고 묶지 않은 채 다음 틱에 다시 건다.
                if (errorCode == SCAN_FAILED_FEATURE_UNSUPPORTED && activeReportDelay > 0L && !codedNoBatch) {
                    codedNoBatch = true
                    return@post
                }
                // 1M 스캔의 시작 횟수 한도를 갉아먹지 않도록 몇 번 실패하면 이번 실행에서는 포기한다.
                codedScanFailures++
            }
        }
    }

    private fun onScan(result: ScanResult, coded: Boolean = false) {
        if (!running) return
        if (coded && edgeRx) result.scanRecord?.getServiceData(EDGE_SERVICE)?.let {
            listener.onEdgeSymbol(it)
            return
        }
        val data = result.scanRecord?.getServiceData(PARCEL_SERVICE) ?: return
        if (data.size != LinkFrame.EPHEMERAL_SIZE + 1) return
        val peer = data.copyOf(LinkFrame.EPHEMERAL_SIZE).hex()
        if (peer == ephemeralHex) return
        val pairing = data[LinkFrame.EPHEMERAL_SIZE].toInt() and LinkFrame.FLAG_PAIRING != 0
        val now = clock()
        val entry = seen.getOrPut(peer) { Seen(result.device, now, now, pairing) }
        entry.device = result.device
        entry.lastSeen = now
        entry.pairing = pairing
        entry.heard(result.device, coded, result.rssi, now, pathFreshMs())
        maybeConnect(peer, entry, now)
    }

    private fun maybeConnect(peer: String, entry: Seen, now: Long) {
        if (peer in linkedEphemerals() || now < entry.retryAt) return
        var viaCoded = entry.pickCoded(now, pathFreshMs())
        var device = if (viaCoded) entry.codedDevice else entry.legacyDevice
        if (device == null) { // 고른 경로가 오래전에 한 번 보인 적도 없으면 다른 경로로 건다.
            viaCoded = !viaCoded
            device = if (viaCoded) entry.codedDevice else entry.legacyDevice
        }
        if (device == null) return
        val address = device.address
        if (links.values.any { it.address == address }) return
        if (links.values.any { it is ClientLink && it.ephemeral == peer }) return
        val priority = joining && entry.pairing
        // 내가 건 연결이 서버 콜백에도 보고될 수 있고 구독 전의 연결은 아직 링크가 아니므로 세지 않는다.
        if (!priority && links.values.count { it.up || it is ClientLink } >= MAX_LINKS) return
        // 양쪽이 동시에 연결하지 않도록 ID가 작은 쪽이 먼저 건다. 상대가 나를 못 보는 경우를 대비해 잠시 뒤에는 큰 쪽도 건다.
        val myTurn = ephemeralHex < peer || now - entry.firstSeen >= ASYMMETRIC_CONNECT_DELAY_MS
        if (!priority && !myTurn) return
        connect(peer, device, viaCoded)
    }

    /** 연결 경로는 상대의 광고가 나온 PHY를 따른다. Coded 광고에는 Coded로만 붙을 수 있다. */
    private fun connect(peer: String, device: BluetoothDevice, viaCoded: Boolean) {
        val id = "c:" + device.address
        val link = ClientLink(id, device.address, peer, viaCoded)
        links[id] = link
        val phy = if (viaCoded) BluetoothDevice.PHY_LE_CODED_MASK else BluetoothDevice.PHY_LE_1M_MASK
        Log.i(TAG, "connect ${link.id} via ${if (viaCoded) "CODED" else "1M"} adv")
        try {
            link.gatt = device.connectGatt(context, false, ClientCallback(link), BluetoothDevice.TRANSPORT_LE, phy)
            if (link.gatt == null) onConnectFailed(link)
        } catch (e: SecurityException) {
            links.remove(id)
            listener.onRadioStatus(R.string.ms_bt_permission)
        }
    }

    private fun onConnectFailed(link: ClientLink) {
        if (links[link.id] !== link) return
        seen[link.ephemeral]?.let {
            if (link.viaCoded) it.codedFailures++ else it.legacyFailures++
            it.failures++
            it.retryAt = clock() + minOf(60_000L, 5_000L shl it.failures.coerceAtMost(4))
        }
        dropLink(link, close = true)
    }

    // ---------- GATT 클라이언트 ----------

    /**
     * 핸들러 없이 연결해 콜백을 바인더 스레드에서 받고, 값을 복사한 뒤 메시 스레드로 넘긴다.
     * Android 12 이하는 알림 값을 공유 객체에 덮어쓰므로, 핸들러로 받으면 메시 스레드가 바쁠 때 조각이 깨진다.
     */
    private inner class ClientCallback(private val link: ClientLink) : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            handler.post {
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    if (!gatt.requestMtu(TARGET_MTU)) gatt.discoverServices()
                } else {
                    if (!link.up) onConnectFailed(link) else dropLink(link, close = true)
                }
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            handler.post {
                if (status == BluetoothGatt.GATT_SUCCESS) link.chunkSize = (mtu - ATT_OVERHEAD).coerceIn(DEFAULT_CHUNK, MAX_CHUNK)
                if (!gatt.discoverServices()) onConnectFailed(link)
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            handler.post { subscribe(gatt, status) }
        }

        private fun subscribe(gatt: BluetoothGatt, status: Int) {
            val c = gatt.getService(SERVICE_UUID)?.getCharacteristic(DATA_UUID)
            val d = c?.getDescriptor(CCCD_UUID)
            if (status != BluetoothGatt.GATT_SUCCESS || c == null || d == null || !gatt.setCharacteristicNotification(c, true)) {
                onConnectFailed(link)
                return
            }
            link.characteristic = c
            val ok = if (Build.VERSION.SDK_INT >= 33) {
                gatt.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run {
                    d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    gatt.writeDescriptor(d)
                }
            }
            if (!ok) onConnectFailed(link)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            handler.post {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    onConnectFailed(link)
                } else {
                    seen[link.ephemeral]?.let {
                        it.failures = 0
                        it.codedFailures = 0
                        it.legacyFailures = 0
                    }
                    markUp(link)
                    // 처음 붙은 PHY를 실제 값으로 확인한다. 이후 RSSI 추세에 따라 tick에서 PHY를 조정한다.
                    if (codedSupported) runCatching { gatt.readPhy() }
                }
            }
        }

        override fun onPhyUpdate(gatt: BluetoothGatt, txPhy: Int, rxPhy: Int, status: Int) = onPhy(txPhy, rxPhy, status)

        override fun onPhyRead(gatt: BluetoothGatt, txPhy: Int, rxPhy: Int, status: Int) = onPhy(txPhy, rxPhy, status)

        private fun onPhy(txPhy: Int, rxPhy: Int, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) return
            // LG G7은 Coded 수신을 문서에 없는 값 4로 알린다. 1M(1)·2M(2)이 아니면 Coded로 본다.
            val coded = txPhy >= BluetoothDevice.PHY_LE_CODED && rxPhy >= BluetoothDevice.PHY_LE_CODED
            handler.post { setCoded(link, coded) }
        }

        override fun onReadRemoteRssi(gatt: BluetoothGatt, rssi: Int, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) return
            handler.post {
                if (links[link.id] === link && link.up && rssi in -127..-1) {
                    listener.onLinkRssi(link.id, rssi)
                    adjustPhy(link, rssi)
                }
            }
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            handler.post { onWriteComplete(link, status == BluetoothGatt.GATT_SUCCESS) }
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            val copy = value.clone()
            handler.post { onChunk(link, copy) }
        }

        @Deprecated("Android 12 이하 호환")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT >= 33) return
            val copy = characteristic.value?.clone() ?: return
            handler.post { onChunk(link, copy) }
        }
    }

    // ---------- GATT 서버 ----------

    private val serverCallback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            handler.post { if (running && status == BluetoothGatt.GATT_SUCCESS) startAdvertising() }
        }

        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            handler.post {
                val id = "s:" + device.address
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    val pending = links.values.count { it is ServerLink && !it.up }
                    when {
                        id in links -> Unit
                        pending >= MAX_PENDING_SERVER_LINKS && links.values.none { it.address == device.address } ->
                            runCatching { gattServer?.cancelConnection(device) }
                        else -> links[id] = ServerLink(id, device)
                    }
                } else {
                    links[id]?.let { dropLink(it, close = false) }
                }
            }
        }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
            handler.post { links["s:" + device.address]?.chunkSize = (mtu - ATT_OVERHEAD).coerceIn(DEFAULT_CHUNK, MAX_CHUNK) }
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?,
        ) {
            if (responseNeeded) runCatching { gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null) }
            handler.post {
                val link = links["s:" + device.address] ?: return@post
                val enable = value != null && value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                if (descriptor.uuid == CCCD_UUID && enable) markUp(link)
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?,
        ) {
            val accepted = characteristic.uuid == DATA_UUID && !preparedWrite && offset == 0 && value != null
            if (responseNeeded) {
                val code = if (accepted) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED
                runCatching { gattServer?.sendResponse(device, requestId, code, 0, null) }
            }
            if (accepted) handler.post { links["s:" + device.address]?.let { onChunk(it, value) } }
        }

        override fun onPhyUpdate(device: BluetoothDevice, txPhy: Int, rxPhy: Int, status: Int) = onServerPhy(device, txPhy, rxPhy, status)

        override fun onPhyRead(device: BluetoothDevice, txPhy: Int, rxPhy: Int, status: Int) = onServerPhy(device, txPhy, rxPhy, status)

        private fun onServerPhy(device: BluetoothDevice, txPhy: Int, rxPhy: Int, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) return
            val coded = txPhy >= BluetoothDevice.PHY_LE_CODED && rxPhy >= BluetoothDevice.PHY_LE_CODED
            handler.post { links["s:" + device.address]?.let { setCoded(it, coded) } }
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            handler.post { links["s:" + device.address]?.let { onWriteComplete(it, status == BluetoothGatt.GATT_SUCCESS) } }
        }
    }

    private fun openServer() {
        if (gattServer != null) {
            startAdvertising()
            return
        }
        val server = manager?.openGattServer(context, serverCallback) ?: run {
            listener.onRadioStatus(R.string.ms_gatt_failed)
            return
        }
        gattServer = server
        val characteristic = BluetoothGattCharacteristic(
            DATA_UUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_WRITE,
        )
        characteristic.addDescriptor(
            BluetoothGattDescriptor(CCCD_UUID, BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE),
        )
        serverCharacteristic = characteristic
        val service = BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        service.addCharacteristic(characteristic)
        server.addService(service)
    }

    // ---------- 링크 공통 ----------

    private fun markUp(link: Link) {
        // 콜백이 메시 스레드에 도착했을 때 이미 끊긴 링크일 수 있다.
        if (link.up || links[link.id] !== link) return
        link.up = true
        listener.onLinkUp(link.id, link.initiatedByMe)
        pump(link)
        // 상대가 정한 PHY는 알림이 오지 않을 수 있어 직접 읽는다. 서버 쪽 링크는 읽기 전까지 사진을 싣지 않는다.
        if (link is ServerLink && codedSupported) runCatching { gattServer?.readPhy(link.device) }
    }

    private fun setCoded(link: Link, coded: Boolean) {
        if (links[link.id] !== link || link.coded == coded) return
        Log.i(TAG, "PHY ${link.id} -> ${if (coded) "CODED" else "1M"}")
        link.coded = coded
        if (link.up) listener.onLinkPhyChanged(link.id)
    }

    /** 사진 조각을 실을 수 있는 링크: 연결되어 있고 Coded가 아닌(1M 이상) 링크. */
    fun scanSignal(peer: String?): Int? =
        seen[peer]?.takeIf { clock() - it.lastSeen in 0..30_000L }?.lastRssi

    fun isFastLink(linkId: String): Boolean = links[linkId]?.let { it.up && !it.coded } == true

    /**
     * 지금 1M PHY 로 맺어진 상대 기기들. 실시간 보기가 같은 연결 위에 L2CAP 채널을 열 때 쓴다.
     * 링크는 익명이라 어느 기기가 누구인지 모르므로, 받는 쪽은 차례로 붙어 보고 암호 확인으로 가린다.
     */
    @SuppressLint("MissingPermission")
    fun fastDevices(): List<BluetoothDevice> = links.values.filter { it.up && !it.coded }.mapNotNull {
        when (it) {
            is ClientLink -> it.gatt?.device
            is ServerLink -> it.device
            else -> null
        }
    }

    /**
     * 실시간 보기 동안 연결 간격을 줄이고(내가 건 연결만 정할 수 있다) 1M 링크를 2M PHY 로 올려 더 빨리 보낸다.
     * 끝나면 기본 간격과 1M 으로 되돌린다(배터리·도달 거리). Coded 로 붙은 먼 링크는 건드리지 않는다.
     * 2M 은 Coded 가 아니므로 [setCoded] 판단(사진 조각을 실어도 되는지)은 그대로다. 신호가 약해지면 PHY 정책이 다시 Coded 로 내린다.
     */
    @SuppressLint("MissingPermission")
    fun setFastInterval(on: Boolean) {
        val p = if (on) BluetoothGatt.CONNECTION_PRIORITY_HIGH else BluetoothGatt.CONNECTION_PRIORITY_BALANCED
        val phy = if (on) BluetoothDevice.PHY_LE_2M_MASK else BluetoothDevice.PHY_LE_1M_MASK
        links.values.forEach { link ->
            if (!link.up) return@forEach
            when (link) {
                is ClientLink -> {
                    runCatching { link.gatt?.requestConnectionPriority(p) }
                    if (!link.coded) runCatching { link.gatt?.setPreferredPhy(phy, phy, BluetoothDevice.PHY_OPTION_NO_PREFERRED) }
                }
                is ServerLink -> if (!link.coded) runCatching { gattServer?.setPreferredPhy(link.device, phy, phy, BluetoothDevice.PHY_OPTION_NO_PREFERRED) }
            }
        }
    }

    private fun dropLink(link: Link, close: Boolean) {
        // 늦게 도착한 콜백이 같은 주소로 새로 맺은 링크를 지우면 안 된다.
        if (links[link.id] !== link) return
        links.remove(link.id)
        if (close) link.close()
        if (link.up) listener.onLinkDown(link.id)
    }

    fun disconnect(linkId: String) {
        links[linkId]?.let { dropLink(it, close = true) }
    }

    /** 큐에 넣으면 true. 링크가 없거나 너무 밀려 있으면 false. */
    fun send(linkId: String, frame: ByteArray): Boolean {
        val link = links[linkId]?.takeIf { it.up } ?: return false
        if (frame.size > LinkFrame.MAX_SIZE || link.queuedBytes + frame.size > MAX_QUEUE_BYTES) return false
        LinkFramer.chunks(frame, link.chunkSize).forEach { link.queue.addLast(it) }
        link.queuedBytes += frame.size
        pump(link)
        return true
    }

    private fun pump(link: Link) {
        if (link.inFlightSince != 0L || !link.up) return
        val chunk = link.queue.firstOrNull() ?: run {
            link.queuedBytes = 0
            return
        }
        val started = runCatching { link.write(chunk) }.getOrDefault(false)
        // 스택이 바쁘면 실패가 돌아온다. 다음 틱에 다시 시도한다.
        if (started) link.inFlightSince = clock()
    }

    private fun onWriteComplete(link: Link, success: Boolean) {
        if (links[link.id] !== link || link.inFlightSince == 0L) return
        link.inFlightSince = 0L
        if (!success) {
            dropLink(link, close = true)
            return
        }
        link.queue.removeFirstOrNull()
        if (link.queue.isEmpty()) link.queuedBytes = 0
        pump(link)
    }

    /** 내가 건 링크의 RSSI 추세를 보고 PHY 변경을 요청한다. 서버 쪽 링크는 중앙 기기인 상대가 정한다. */
    private fun adjustPhy(link: ClientLink, rssi: Int) {
        if (links[link.id] !== link || !link.up || !codedSupported) return
        val gatt = link.gatt ?: return
        val change = link.phyTrend.onRssi(rssi, link.coded, clock())
        Log.i(TAG, "rssi ${link.id} $rssi avg=${link.phyTrend.rssi?.toInt()} coded=${link.coded} -> $change")
        when (change) {
            PhyPolicy.Change.TO_1M -> runCatching {
                gatt.setPreferredPhy(BluetoothDevice.PHY_LE_1M_MASK, BluetoothDevice.PHY_LE_1M_MASK, BluetoothDevice.PHY_OPTION_NO_PREFERRED)
            }
            PhyPolicy.Change.TO_CODED -> runCatching {
                gatt.setPreferredPhy(BluetoothDevice.PHY_LE_CODED_MASK, BluetoothDevice.PHY_LE_CODED_MASK, BluetoothDevice.PHY_OPTION_S8)
            }
            PhyPolicy.Change.NONE -> Unit
        }
    }

    private fun onChunk(link: Link, chunk: ByteArray) {
        if (links[link.id] !== link) return
        val frames = try {
            link.deframer.feed(chunk)
        } catch (_: WireException) {
            dropLink(link, close = true)
            return
        }
        // 상대의 첫 프레임이 내 쪽 CCCD 완료 콜백보다 먼저 올 수 있다.
        if (!link.up) markUp(link)
        frames.forEach { listener.onFrame(link.id, it) }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            val now = clock()
            links.values.toList().forEach { link ->
                when {
                    !link.up && link is ClientLink && now - link.connectStartedAt > CONNECT_TIMEOUT_MS -> onConnectFailed(link)
                    !link.up && link is ServerLink && now - link.connectedAt > CONNECT_TIMEOUT_MS -> {
                        // 내가 건 연결이 서버 쪽에 함께 보고된 것이라면 끊지 않고 기록만 지운다.
                        val mine = links.values.any { it is ClientLink && it.address == link.address }
                        dropLink(link, close = !mine)
                    }
                    link.inFlightSince != 0L && now - link.inFlightSince > WRITE_TIMEOUT_MS -> dropLink(link, close = true)
                    else -> pump(link)
                }
                if (link is ClientLink && link.up && links[link.id] === link && now - link.lastRssiPollAt >= com.magicconch.survival.power.PowerPolicy.meshRssiPollMs(power == Power.HIGH) && (codedSupported || power == Power.HIGH)) {
                    link.lastRssiPollAt = now
                    runCatching { link.gatt?.readRemoteRssi() }
                }
            }
            seen.entries.removeAll { now - it.value.lastSeen > SEEN_TTL_MS }
            seen.forEach { (peer, entry) -> maybeConnect(peer, entry, now) }
            val a = adapter
            if (a != null && a.isEnabled) {
                if (gattServer != null && !advertising) startAdvertising() else if (advertising) startCodedAdvertising(advertiseMode())
                // 안드로이드는 30분 넘는 스캔을 저전력 기회 모드로 낮추므로 미리 다시 시작한다.
                if (scanning && now - scanStartedAt > SCAN_RESTART_MS) {
                    stopScan()
                    startScan()
                } else if (!scanning) {
                    startScan()
                } else {
                    restartScanForPower()
                    if (!codedScanning) adapter?.bluetoothLeScanner?.let { startCodedScan(it, activeScanMode) }
                }
            }
            handler.postDelayed(this, TICK_MS)
        }
    }

    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("6e1f2a10-7b3c-4d55-9a60-3c0d5e8f1a01")
        val DATA_UUID: UUID = UUID.fromString("6e1f2a11-7b3c-4d55-9a60-3c0d5e8f1a01")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private val PARCEL_SERVICE = ParcelUuid(SERVICE_UUID)

        /** 가장자리 방송 심볼의 서비스 데이터 UUID. 메시 광고와 나눠 옛 버전이 연결 대상으로 착각하지 않게 한다. */
        val EDGE_UUID: UUID = UUID.fromString("6e1f2a12-7b3c-4d55-9a60-3c0d5e8f1a01")
        private val EDGE_SERVICE = ParcelUuid(EDGE_UUID)

        /** AD 길이·종류(2) + 128비트 UUID(16). */
        private const val EDGE_AD_OVERHEAD = 18
        private const val EDGE_MIN_ADV_LEN = 251
        private const val EDGE_QUEUE_MAX = 64
        private const val EDGE_STEP_MS = 200L
        private const val EDGE_IDLE_STOP_MS = 10_000L

        private const val TARGET_MTU = 517
        private const val ATT_OVERHEAD = 3
        private const val DEFAULT_CHUNK = 20
        private const val MAX_CHUNK = 512
        private const val MAX_LINKS = 5
        private const val MAX_PENDING_SERVER_LINKS = 8
        private const val MAX_QUEUE_BYTES = 256 * 1024
        private const val TICK_MS = 5_000L
        private const val CONNECT_TIMEOUT_MS = 20_000L
        private const val WRITE_TIMEOUT_MS = 15_000L
        private const val TAG = "MeshBle"
        private const val SEEN_TTL_MS = 120_000L

        /** 이 시간 안에 들린 광고만 지금 그 경로로 닿는다고 본다. */
        private const val PATH_FRESH_MS = 15_000L

        /** Coded 광고·스캔이 이만큼 실패하면 이번 실행에서는 시도하지 않는다. */
        private const val MAX_CODED_FAILURES = 3
        private const val ASYMMETRIC_CONNECT_DELAY_MS = 15_000L
        private const val SCAN_RESTART_MS = 25 * 60 * 1000L
        private const val MIN_SCAN_RESTART_MS = 7_000L
    }
}
