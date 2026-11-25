package com.magicconch.survival.walkie

import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.R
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
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertisingSet
import android.bluetooth.le.AdvertisingSetCallback
import android.bluetooth.le.AdvertisingSetParameters
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import java.nio.ByteBuffer
import java.util.UUID

/**
 * BLE GATT 위의 무전기 전송. 중심 기기가 GATT 서버이고 나머지가 클라이언트로 붙는다.
 *
 * 두 기기가 지원하면 LE Coded PHY(S=8)로 올려 거리를 늘린다. 지원하지 않으면 일반 BLE로 동작한다.
 * 데이터 채널은 BLE가 간섭을 피해 알아서 건너뛴다(AFH). 앱이 채널이나 송신 전력 한도를 직접 정할 수는 없다.
 * 전달 내용은 채널 코드에서 만든 키로 암호화한다([WalkieCipher]).
 */
@SuppressLint("MissingPermission") // 화면에서 블루투스 권한을 받은 뒤에만 채널에 들어오고, 호출은 예외를 처리한다.
class WalkieBleTransport(
    private val ctx: Context,
    channelCode: String,
    private val me: WalkiePeer,
    private val events: WalkieTransportEvents,
) : WalkieTransport {
    private val main = Handler(Looper.getMainLooper())
    private val manager = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? get() = manager?.adapter
    private val serviceUuid = WalkieChannel.bleServiceUuid(channelCode)
    private val cipher = WalkieCipher(channelCode)

    private val codedSupported = runCatching { adapter?.isLeCodedPhySupported == true && adapter?.isLeExtendedAdvertisingSupported == true }.getOrDefault(false)

    private abstract inner class Link(val id: String) {
        var up = false
        var busy = false
        var busySince = 0L
        var coded = false
        val control = ArrayDeque<ByteArray>()
        val audio = ArrayDeque<ByteArray>()
        abstract fun write(data: ByteArray): Boolean
        abstract fun close()
    }

    private inner class ClientLink(id: String, val device: BluetoothDevice) : Link(id) {
        var gatt: BluetoothGatt? = null
        var characteristic: BluetoothGattCharacteristic? = null

        override fun write(data: ByteArray): Boolean {
            val g = gatt ?: return false
            val c = characteristic ?: return false
            return if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(c, data, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run {
                    c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                    c.value = data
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

    private inner class ServerLink(id: String, val device: BluetoothDevice) : Link(id) {
        override fun write(data: ByteArray): Boolean {
            val s = gattServer ?: return false
            val c = serverCharacteristic ?: return false
            return if (Build.VERSION.SDK_INT >= 33) {
                s.notifyCharacteristicChanged(device, c, false, data) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run {
                    c.value = data
                    s.notifyCharacteristicChanged(device, c, false)
                }
            }
        }

        override fun close() {
            runCatching { gattServer?.cancelConnection(device) }
        }
    }

    private val links = HashMap<String, Link>()
    private val seen = HashMap<String, Pair<BluetoothDevice, Boolean>>()
    private var stopped = false
    private var gattServer: BluetoothGattServer? = null
    private var serverCharacteristic: BluetoothGattCharacteristic? = null
    private var serviceReady = false
    private var hosting = false
    private val advertisingSets = ArrayList<AdvertisingSetCallback>()
    private var scanning = false

    override val lowBitrate: Boolean get() = links.values.any { it.up && it.coded }

    // ---------- 광고와 GATT 서버 ----------

    override fun setHosting(on: Boolean) {
        if (stopped || on == hosting) return
        hosting = on
        if (!on) {
            stopAdvertisingSets()
            return
        }
        if (adapter?.isEnabled != true) {
            events.onFailure(RadioMsg(R.string.wk_err_bt_off))
            return
        }
        if (serviceReady) startAdvertisingSets() else openServer()
    }

    private fun openServer() {
        if (gattServer != null) return
        val server = runCatching { manager?.openGattServer(ctx, serverCallback) }.getOrNull()
        if (server == null) {
            events.onFailure(RadioMsg(R.string.wk_err_server_open))
            return
        }
        val c = BluetoothGattCharacteristic(
            DATA_UUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_WRITE,
        )
        c.addDescriptor(BluetoothGattDescriptor(CCCD_UUID, BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE))
        val service = BluetoothGattService(serviceUuid, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        service.addCharacteristic(c)
        gattServer = server
        serverCharacteristic = c
        if (runCatching { server.addService(service) }.getOrDefault(false) != true) {
            events.onFailure(RadioMsg(R.string.wk_err_server_open))
        }
    }

    private fun startAdvertisingSets() {
        val advertiser = adapter?.bluetoothLeAdvertiser
        if (advertiser == null) {
            events.onFailure(RadioMsg(R.string.wk_err_no_adv_connect_only))
            return
        }
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addServiceUuid(ParcelUuid(serviceUuid))
            .addManufacturerData(MANUFACTURER_ID, ByteBuffer.allocate(4).putInt(me.id).array())
            .build()
        val saver = (ctx.applicationContext as? SurvivalApp)?.power?.isActive == true
        val advInterval = com.magicconch.survival.power.PowerPolicy.walkieAdvIntervalUnits(saver)
        // 절전 중에는 송신 세기를 한 단계 낮춘다(무전기는 구조 요청이 아니다). 시작할 때의 절전 여부를 따른다.
        val txLevel = if (com.magicconch.survival.power.PowerPolicy.txPower(sos = false, saver = saver) == com.magicconch.survival.power.TxPower.HIGH) {
            AdvertisingSetParameters.TX_POWER_HIGH
        } else AdvertisingSetParameters.TX_POWER_MEDIUM
        val legacy = AdvertisingSetParameters.Builder()
            .setLegacyMode(true)
            .setConnectable(true)
            .setScannable(true)
            .setInterval(advInterval)
            .setTxPowerLevel(txLevel)
            .build()
        startSet(legacy, data)
        if (codedSupported) {
            val coded = AdvertisingSetParameters.Builder()
                .setLegacyMode(false)
                .setConnectable(true)
                .setScannable(false)
                .setPrimaryPhy(BluetoothDevice.PHY_LE_CODED)
                .setSecondaryPhy(BluetoothDevice.PHY_LE_CODED)
                .setInterval(advInterval)
                .setTxPowerLevel(txLevel)
                .build()
            startSet(coded, data)
        }
    }

    private fun startSet(params: AdvertisingSetParameters, data: AdvertiseData) {
        val callback = object : AdvertisingSetCallback() {
            override fun onAdvertisingSetStarted(set: AdvertisingSet?, txPower: Int, status: Int) {
                main.post {
                    if (status != ADVERTISE_SUCCESS && !stopped && hosting) {
                        advertisingSets.remove(this)
                        if (advertisingSets.isEmpty()) events.onFailure(RadioMsg(R.string.wk_err_adv_code, listOf(status)))
                    }
                }
            }
        }
        advertisingSets += callback
        runCatching { adapter?.bluetoothLeAdvertiser?.startAdvertisingSet(params, data, null, null, null, callback) }
            .onFailure {
                advertisingSets -= callback
                if (advertisingSets.isEmpty()) events.onFailure(RadioMsg(R.string.wk_err_adv))
            }
    }

    private fun stopAdvertisingSets() {
        val advertiser = adapter?.bluetoothLeAdvertiser
        advertisingSets.forEach { cb -> runCatching { advertiser?.stopAdvertisingSet(cb) } }
        advertisingSets.clear()
    }

    private val serverCallback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            main.post {
                if (stopped) return@post
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    events.onFailure(RadioMsg(R.string.wk_err_server_open_code, listOf(status)))
                } else {
                    serviceReady = true
                    if (hosting) startAdvertisingSets()
                }
            }
        }

        /** 이 콜백은 같은 기기의 모든 LE 연결(메시 등)에 불린다. 그래서 끊김만 보고, 연결 완료는 구독으로 판단한다. */
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (newState != BluetoothProfile.STATE_DISCONNECTED) return
            main.post { if (!stopped) links["s:" + device.address]?.let(::linkLost) }
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?,
        ) {
            if (responseNeeded) runCatching { gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null) }
            val enable = descriptor.uuid == CCCD_UUID && value != null && value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            if (!enable) return
            main.post {
                if (stopped || !hosting) {
                    runCatching { gattServer?.cancelConnection(device) }
                    return@post
                }
                val id = "s:" + device.address
                if (id !in links) {
                    links[id] = ServerLink(id, device).also { it.up = true }
                    events.onConnected(id, false)
                    runCatching { gattServer?.readPhy(device) } // 처음부터 Coded로 붙으면 PHY 변경 알림이 오지 않는다.
                }
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?,
        ) {
            if (responseNeeded) runCatching { gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null) }
            if (characteristic.uuid != DATA_UUID || value == null || preparedWrite || offset != 0) return
            main.post { deliver("s:" + device.address, value) }
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            main.post { links["s:" + device.address]?.let(::writeDone) }
        }

        override fun onPhyUpdate(device: BluetoothDevice, txPhy: Int, rxPhy: Int, status: Int) {
            main.post { links["s:" + device.address]?.let { setPhy(it, txPhy, rxPhy, status) } }
        }

        override fun onPhyRead(device: BluetoothDevice, txPhy: Int, rxPhy: Int, status: Int) {
            main.post { links["s:" + device.address]?.let { setPhy(it, txPhy, rxPhy, status) } }
        }
    }

    // ---------- 검색 ----------

    override fun setScanning(on: Boolean, thorough: Boolean) {
        if (stopped) return
        if (on == scanning) {
            if (!on) return
            stopScanner() // 검색 강도가 바뀔 수 있으므로 다시 시작한다.
        }
        scanning = on
        if (!on) {
            stopScanner()
            return
        }
        if (adapter?.isEnabled != true) {
            events.onFailure(RadioMsg(R.string.wk_err_bt_off))
            return
        }
        val scanner = adapter?.bluetoothLeScanner ?: return
        val settings = ScanSettings.Builder()
            .setScanMode(if (thorough) ScanSettings.SCAN_MODE_LOW_LATENCY else ScanSettings.SCAN_MODE_LOW_POWER)
        if (codedSupported) settings.setLegacy(false).setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED)
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(serviceUuid)).build()
        // 채널 연결이 걸린 스캔이라 미루지 않는다. 덜 급한 스캔이 물러서도록 시작했다고 적어만 둔다.
        com.magicconch.survival.beacon.ScanStartLimiter.shared.record(android.os.SystemClock.elapsedRealtime())
        runCatching { scanner.startScan(listOf(filter), settings.build(), scanCallback) }
            .onFailure { events.onFailure(RadioMsg(R.string.wk_err_scan_start)) }
    }

    private fun stopScanner() {
        runCatching { adapter?.bluetoothLeScanner?.stopScan(scanCallback) }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val data = result.scanRecord?.getManufacturerSpecificData(MANUFACTURER_ID) ?: return
            if (data.size != 4) return
            val id = ByteBuffer.wrap(data).getInt()
            val device = result.device
            val coded = result.primaryPhy == BluetoothDevice.PHY_LE_CODED
            main.post {
                if (stopped || id == me.id || id == 0) return@post
                val endpoint = "c:" + device.address
                val previous = seen[endpoint]
                seen[endpoint] = device to (coded || previous?.second == true)
                events.onHubFound(endpoint, id)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            main.post {
                scanning = false
                // 스캔 시작이 너무 잦아 거부돼도 다음 검색 주기에 회복하므로 사용자에게 알리지 않는다.
                if (!stopped && errorCode != SCAN_FAILED_ALREADY_STARTED && errorCode != SCAN_FAILED_TOO_FREQUENT_CODE) {
                    events.onFailure(RadioMsg(R.string.wk_err_scan_code, listOf(errorCode)))
                }
            }
        }
    }

    // ---------- 클라이언트 연결 ----------

    override fun connect(endpoint: String) {
        if (stopped || endpoint in links) return
        val (device, coded) = seen[endpoint] ?: run {
            events.onConnectFailed(endpoint)
            return
        }
        val link = ClientLink(endpoint, device)
        links[endpoint] = link
        val phy = if (coded && codedSupported) BluetoothDevice.PHY_LE_CODED_MASK else BluetoothDevice.PHY_LE_1M_MASK
        link.gatt = runCatching { device.connectGatt(ctx, false, clientCallback(link), BluetoothDevice.TRANSPORT_LE, phy) }.getOrNull()
        if (link.gatt == null) connectFailed(link) else main.postDelayed({ if (!stopped && links[endpoint] === link && !link.up) connectFailed(link) }, CONNECT_TIMEOUT_MS)
    }

    private fun connectFailed(link: ClientLink) {
        if (links.remove(link.id) !== link) return
        link.close()
        events.onConnectFailed(link.id)
    }

    /**
     * 핸들러 없이 연결해 콜백을 바인더 스레드에서 받고, 값을 그 자리에서 복사한 뒤 메인 스레드로 넘긴다.
     * Android 12 이하는 알림 값을 공유 객체에 덮어쓰므로, 메인 핸들러로 받으면 화면이 바쁠 때 음성 조각이 깨진다(메시 전송과 같은 문제).
     */
    private fun clientCallback(link: ClientLink): BluetoothGattCallback {
        val d = clientHandlerCallback(link)
        return object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                main.post { d.onConnectionStateChange(gatt, status, newState) }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                main.post { d.onMtuChanged(gatt, mtu, status) }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                main.post { d.onServicesDiscovered(gatt, status) }
            }

            override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
                main.post { d.onDescriptorWrite(gatt, descriptor, status) }
            }

            override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                main.post { d.onCharacteristicWrite(gatt, characteristic, status) }
            }

            override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
                if (Build.VERSION.SDK_INT >= 33) main.post { if (!stopped) deliver(link.id, value) }
            }

            @Deprecated("Android 12 이하 호환")
            @Suppress("DEPRECATION")
            override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                if (Build.VERSION.SDK_INT >= 33) return
                val copy = characteristic.value?.clone() ?: return
                main.post { if (!stopped) deliver(link.id, copy) }
            }

            override fun onPhyUpdate(gatt: BluetoothGatt, txPhy: Int, rxPhy: Int, status: Int) {
                main.post { d.onPhyUpdate(gatt, txPhy, rxPhy, status) }
            }

            override fun onPhyRead(gatt: BluetoothGatt, txPhy: Int, rxPhy: Int, status: Int) {
                main.post { d.onPhyRead(gatt, txPhy, rxPhy, status) }
            }
        }
    }

    private fun clientHandlerCallback(link: ClientLink) = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (stopped) return
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                if (!gatt.requestMtu(TARGET_MTU)) gatt.discoverServices()
            } else if (link.up) {
                linkLost(link)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connectFailed(link)
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (!stopped && !gatt.discoverServices()) connectFailed(link)
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (stopped) return
            val c = gatt.getService(serviceUuid)?.getCharacteristic(DATA_UUID)
            val cccd = c?.getDescriptor(CCCD_UUID)
            if (status != BluetoothGatt.GATT_SUCCESS || c == null || cccd == null || !gatt.setCharacteristicNotification(c, true)) {
                connectFailed(link)
                return
            }
            link.characteristic = c
            val started = if (Build.VERSION.SDK_INT >= 33) {
                gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run {
                    cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    gatt.writeDescriptor(cccd)
                }
            }
            if (!started) connectFailed(link)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (stopped) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                connectFailed(link)
                return
            }
            link.up = true
            events.onConnected(link.id, true)
            if (codedSupported) runCatching { gatt.setPreferredPhy(BluetoothDevice.PHY_LE_CODED_MASK, BluetoothDevice.PHY_LE_CODED_MASK, BluetoothDevice.PHY_OPTION_S8) }
            runCatching { gatt.readPhy() }
            // 연결 간격은 건드리지 않는다. 말할 때마다 바꾸면 약 절반의 확률로 연결이 끊겼고, 절전 간격으로 고정하면 음성 프레임이 빠졌다.
            pump(link)
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (!stopped) writeDone(link)
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            if (Build.VERSION.SDK_INT >= 33) deliver(link.id, value)
        }

        @Deprecated("Android 12 이하 호환")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) characteristic.value?.clone()?.let { deliver(link.id, it) }
        }

        override fun onPhyUpdate(gatt: BluetoothGatt, txPhy: Int, rxPhy: Int, status: Int) = setPhy(link, txPhy, rxPhy, status)

        override fun onPhyRead(gatt: BluetoothGatt, txPhy: Int, rxPhy: Int, status: Int) = setPhy(link, txPhy, rxPhy, status)
    }

    private fun setPhy(link: Link, txPhy: Int, rxPhy: Int, status: Int) {
        if (stopped || status != BluetoothGatt.GATT_SUCCESS) return
        // LG G7은 Coded 수신을 문서에 없는 값 4로 알릴 때가 있다. 1M(1)·2M(2)이 아니면 Coded로 본다.
        link.coded = txPhy >= BluetoothDevice.PHY_LE_CODED && rxPhy >= BluetoothDevice.PHY_LE_CODED
        publishLinkInfo()
    }

    private fun publishLinkInfo() {
        val up = links.values.filter { it.up }
        events.onLinkInfo(
            when {
                up.isEmpty() -> null
                up.all { it.coded } -> RadioMsg(R.string.wk_link_coded)
                up.any { it.coded } -> RadioMsg(R.string.wk_link_mixed)
                else -> RadioMsg(R.string.wk_link_normal)
            },
        )
    }

    // ---------- 송수신 ----------

    private fun deliver(endpoint: String, sealed: ByteArray) {
        if (stopped || endpoint !in links) return
        cipher.open(sealed)?.let { events.onFrame(endpoint, it) } // 코드가 다르거나 위조된 프레임은 버린다.
    }

    override fun send(endpoints: Collection<String>, frame: ByteArray, droppable: Boolean) {
        if (stopped) return
        val targets = endpoints.mapNotNull { links[it] }
        if (targets.isEmpty()) return
        val sealed = cipher.seal(frame)
        targets.forEach { link ->
            if (droppable) {
                if (link.audio.size >= MAX_QUEUED_AUDIO) link.audio.removeFirst()
                link.audio.addLast(sealed)
            } else {
                link.control.addLast(sealed)
            }
            pump(link)
        }
    }

    private fun pump(link: Link) {
        val now = System.currentTimeMillis()
        if (!link.up || (link.busy && now - link.busySince < WRITE_STALL_MS)) return
        val data = link.control.firstOrNull() ?: link.audio.firstOrNull() ?: run {
            link.busy = false
            return
        }
        val fromControl = link.control.isNotEmpty()
        val started = runCatching { link.write(data) }.getOrDefault(false)
        if (started) {
            if (fromControl) link.control.removeFirst() else link.audio.removeFirst()
            link.busy = true
            link.busySince = now
        } else {
            // 스택이 바쁘면 곧 다시 시도한다. 음성은 버려도 되지만 제어 프레임은 지키기 위해 그대로 둔다.
            link.busy = false
            main.postDelayed({ if (!stopped && links[link.id] === link) pump(link) }, RETRY_MS)
        }
    }

    private fun writeDone(link: Link) {
        link.busy = false
        pump(link)
    }

    private fun linkLost(link: Link) {
        if (links.remove(link.id) !== link) return
        link.close()
        publishLinkInfo()
        events.onDisconnected(link.id)
    }

    override fun disconnect(endpoint: String) {
        val link = links.remove(endpoint) ?: return
        link.close()
        publishLinkInfo()
    }

    override fun disconnectAll() {
        links.values.toList().forEach { it.close() }
        links.clear()
        publishLinkInfo()
    }

    override fun stop() {
        if (stopped) return
        stopped = true
        stopAdvertisingSets()
        stopScanner()
        // 마지막으로 보낸 나가기 알림이 전달될 시간을 준 뒤 닫는다.
        main.postDelayed({
            links.values.forEach { it.close() }
            links.clear()
            runCatching { gattServer?.close() }
            gattServer = null
        }, FLUSH_MS)
    }

    companion object {
        private val DATA_UUID: UUID = UUID.fromString("8a4c1e62-3f0b-4c6d-9e21-7d5b0c2f6a11")
        private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private const val SCAN_FAILED_TOO_FREQUENT_CODE = 6 // 공개 API에 상수가 없다.
        private const val MANUFACTURER_ID = 0xFFFF // 시험·미등록 용도로 예약된 값
        private const val TARGET_MTU = 247
        private const val MAX_QUEUED_AUDIO = 4
        private const val CONNECT_TIMEOUT_MS = 20_000L
        private const val WRITE_STALL_MS = 2_000L
        private const val RETRY_MS = 20L
        private const val FLUSH_MS = 300L

        fun available(ctx: Context): Boolean {
            val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter ?: return false
            return ctx.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_BLUETOOTH_LE) && adapter.isMultipleAdvertisementSupported
        }
    }
}
