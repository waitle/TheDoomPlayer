package com.magicconch.survival.mesh

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.core.content.IntentCompat
import com.magicconch.survival.R
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.beacon.ScanStartLimiter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/**
 * Meshtastic 노드 찾기·페어링·연결 확인(베타).
 *
 * 노드는 Meshtastic GATT 서비스를 알리는 BLE 기기다. 페어링은 Android 시스템 본딩(노드의 PIN 입력)으로 하고,
 * 연결 확인은 GATT로 붙어 MTU를 올리고 Meshtastic 서비스가 있는지만 본다. 메시지 송수신(ToRadio/FromRadio)은 아직 없다.
 * 권한은 부르기 전에 UI가 확인하고, 여기서는 호출마다 SecurityException을 삼킨다.
 */
@SuppressLint("MissingPermission")
class MeshtasticNodes(private val app: SurvivalApp) {

    data class Found(val address: String, val name: String, val rssi: Int, val bonded: Boolean)

    enum class Bond { NONE, BONDING, BONDED }

    sealed interface Check {
        data object Idle : Check
        data object Running : Check
        data class Ok(val mtu: Int) : Check
        data class Failed(@StringRes val reason: Int) : Check
    }

    private val handler = Handler(Looper.getMainLooper())
    private val adapter: BluetoothAdapter? get() = app.getSystemService(BluetoothManager::class.java)?.adapter

    private val _found = MutableStateFlow<List<Found>>(emptyList())
    val found: StateFlow<List<Found>> = _found
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning
    private val _bond = MutableStateFlow(Bond.NONE)
    val bond: StateFlow<Bond> = _bond
    private val _check = MutableStateFlow<Check>(Check.Idle)
    val check: StateFlow<Check> = _check

    private var receiverRegistered = false
    private var gatt: BluetoothGatt? = null
    private var mtu = 23

    // ---------- 찾기 ----------

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) = onResult(result)
        override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach(::onResult)
        override fun onScanFailed(errorCode: Int) { _scanning.value = false }
    }

    private val stopScanRunnable = Runnable { stopScan() }

    /** 노드를 [SCAN_MS] 동안 찾는다. 시작하지 못하면 이유 문자열을, 시작했으면 null을 돌려준다. */
    @StringRes
    fun startScan(): Int? {
        val a = adapter ?: return R.string.mt_err_no_bt
        if (!a.isEnabled) return R.string.mt_err_bt_off
        if (_scanning.value) return null
        val now = SystemClock.elapsedRealtime()
        // 사용자가 누른 스캔이라 남겨 둔 몫까지 쓴다. 그래도 막히면 잠시 뒤 다시 누르게 한다.
        if (ScanStartLimiter.shared.waitMs(now) > 0) return R.string.mt_err_scan_busy
        val scanner = a.bluetoothLeScanner ?: return R.string.mt_err_bt_off
        _found.value = emptyList()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        // 노드에 따라 서비스 UUID를 스캔 응답에만 싣기도 해서 필터 없이 듣고 결과에서 고른다(화면이 켜진 동안만 돈다).
        val started = runCatching { scanner.startScan(null, settings, scanCallback) }.isSuccess
        if (!started) return R.string.mt_err_permission
        ScanStartLimiter.shared.record(now)
        _scanning.value = true
        handler.postDelayed(stopScanRunnable, SCAN_MS)
        return null
    }

    fun stopScan() {
        handler.removeCallbacks(stopScanRunnable)
        if (!_scanning.value) return
        runCatching { adapter?.bluetoothLeScanner?.stopScan(scanCallback) }
        _scanning.value = false
    }

    private fun onResult(r: ScanResult) {
        val record = r.scanRecord
        val name = runCatching { r.device.name }.getOrNull() ?: record?.deviceName.orEmpty()
        val isNode = record?.serviceUuids?.contains(SERVICE) == true || name.startsWith("Meshtastic", ignoreCase = true)
        if (!isNode) return
        val bonded = runCatching { r.device.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false)
        val item = Found(r.device.address, name.ifBlank { r.device.address }, r.rssi, bonded)
        val list = _found.value.filterNot { it.address == item.address } + item
        _found.value = list.sortedByDescending { it.rssi }
    }

    // ---------- 페어링 ----------

    private val bondReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val device = intent?.let { IntentCompat.getParcelableExtra(it, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) } ?: return
            if (device.address != app.prefs.meshtasticAddress) return
            refresh()
        }
    }

    /** 고른 노드를 저장하고, 아직 본딩이 안 됐으면 시스템 페어링 창(PIN 입력)을 띄운다. */
    fun pair(node: Found) {
        stopScan()
        closeGatt()
        _check.value = Check.Idle
        app.prefs.meshtasticAddress = node.address
        app.prefs.meshtasticName = node.name
        registerBondReceiver()
        val device = runCatching { adapter?.getRemoteDevice(node.address) }.getOrNull()
        if (device != null && runCatching { device.bondState }.getOrNull() == BluetoothDevice.BOND_NONE) {
            runCatching { device.createBond() }
        }
        refresh()
    }

    /** 저장한 노드를 잊는다. 시스템 블루투스의 본딩은 앱이 지울 수 없으므로 그대로 남는다. */
    fun forget() {
        closeGatt()
        app.prefs.meshtasticAddress = ""
        app.prefs.meshtasticName = ""
        _bond.value = Bond.NONE
        _check.value = Check.Idle
    }

    /** 저장한 노드의 본딩 상태를 다시 읽는다. 설정 화면을 열 때 부른다. */
    fun refresh() {
        val address = app.prefs.meshtasticAddress
        if (address.isEmpty()) { _bond.value = Bond.NONE; return }
        registerBondReceiver()
        val state = runCatching { adapter?.getRemoteDevice(address)?.bondState }.getOrNull()
        _bond.value = when (state) {
            BluetoothDevice.BOND_BONDED -> Bond.BONDED
            BluetoothDevice.BOND_BONDING -> Bond.BONDING
            else -> Bond.NONE
        }
    }

    private fun registerBondReceiver() {
        if (receiverRegistered) return
        app.registerReceiver(bondReceiver, IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED))
        receiverRegistered = true
    }

    // ---------- 연결 확인 ----------

    private val timeoutRunnable = Runnable { finish(Check.Failed(R.string.mt_err_timeout)) }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                if (runCatching { g.requestMtu(MTU) }.getOrDefault(false) != true) runCatching { g.discoverServices() }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                finish(Check.Failed(R.string.mt_err_connect))
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, value: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) mtu = value
            runCatching { g.discoverServices() }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val ok = status == BluetoothGatt.GATT_SUCCESS && g.getService(SERVICE.uuid) != null
            finish(if (ok) Check.Ok(mtu) else Check.Failed(R.string.mt_err_not_node))
        }
    }

    /** 노드에 GATT로 붙어 Meshtastic 서비스가 보이는지 확인하고 바로 끊는다. */
    fun test() {
        val address = app.prefs.meshtasticAddress
        if (address.isEmpty() || _check.value == Check.Running) return
        val a = adapter
        if (a == null || !a.isEnabled) { _check.value = Check.Failed(R.string.mt_err_bt_off); return }
        stopScan()
        closeGatt()
        mtu = 23
        val device = runCatching { a.getRemoteDevice(address) }.getOrNull()
            ?: run { _check.value = Check.Failed(R.string.mt_err_connect); return }
        _check.value = Check.Running
        gatt = runCatching { device.connectGatt(app, false, gattCallback, BluetoothDevice.TRANSPORT_LE) }.getOrNull()
        if (gatt == null) { _check.value = Check.Failed(R.string.mt_err_permission); return }
        handler.postDelayed(timeoutRunnable, CHECK_TIMEOUT_MS)
    }

    private fun finish(result: Check) {
        handler.post {
            if (_check.value != Check.Running) return@post
            _check.value = result
            closeGatt()
        }
    }

    private fun closeGatt() {
        handler.removeCallbacks(timeoutRunnable)
        val g = gatt ?: return
        gatt = null
        runCatching { g.disconnect() }
        runCatching { g.close() }
    }

    companion object {
        /** Meshtastic BLE 서비스. 공식 문서의 Bluetooth API에 적힌 값이다. */
        val SERVICE: ParcelUuid = ParcelUuid(UUID.fromString("6ba1b218-15a8-461f-9fa8-5dcae273eafd"))
        const val MTU = 512
        const val SCAN_MS = 15_000L
        const val CHECK_TIMEOUT_MS = 20_000L
    }
}
