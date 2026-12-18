package com.magicconch.survival.satellite

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.magicconch.survival.R
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.beacon.BeaconCodec
import com.magicconch.survival.beacon.BeaconType
import com.magicconch.survival.data.BackupLogic
import com.magicconch.survival.data.restoreRecords
import com.magicconch.survival.i18n.localized
import com.magicconch.survival.mesh.MeshCrypto
import com.magicconch.survival.ui.AppLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

enum class StatusRequest { IDLE, WAITING, TIMEOUT }

/** 주인 화면에 보이는 위성 하나. */
data class SatelliteInfo(
    val roomId: String,
    val peerPub: String,
    val name: String,
    val roles: Int,
    val status: SatMsg.Status? = null,
    val statusAt: Long = 0L,
    /** Roles allowed on this device remain editable while a subset is actually delegated. */
    val assigned: Int = roles,
    val request: StatusRequest = StatusRequest.IDLE,
)

data class SatLogEntry(val at: Long, val roomId: String, val name: String, val type: Int, val value: Int, val text: String)

data class Located(val beaconId: Int, val estimate: Multilateration.Estimate, val at: Long)

/** 위성 기기 자신의 상태. [ownerRoom] 이 null 이면 위성이 아니다. */
data class SatSelf(
    val ownerRoom: String? = null,
    val ownerName: String = "",
    val roles: Int = 0,
    val active: Int = 0,
    val anchor: Pair<Double, Double>? = null,
    val mirroring: Boolean = false,
    val mirrorSos: Boolean = false,
    val backupBytes: Int = 0,
    val backupAt: Long = 0L,
    val answered: Int = 0,
    val events: Int = 0,
    /** 위성인데 앱 잠금이 꺼져 있다. 잠금을 켤 때까지 역할을 멈춘다. */
    val lockMissing: Boolean = false,
    /** 주인이 지금 이 기기의 카메라를 실시간으로 보고 있다. 보조 디바이스 화면에 알려 몰래 보지 못하게 한다. */
    val liveViewing: Boolean = false,
)

/**
 * 주인이 연 실시간 보기. [shot] 이 없으면 아직 잇는 중이다. [message] 가 있으면 끝났거나 열지 못한 까닭(문자열 id)이다.
 */
data class LiveUi(val roomId: String, val name: String, val shot: LiveShot? = null, val message: Int? = null)

/** 두 휴대폰이 같은 역할로 연결해 되돌렸다. [bothOwners] 면 둘 다 기기 등록, 아니면 둘 다 보조 디바이스로 연결했다. */
data class LinkConflict(val roomId: String, val name: String, val bothOwners: Boolean)

/** 주인 쪽 백업 진행. */
sealed class SatBackupUi {
    data object Idle : SatBackupUi()
    data class Sending(val roomId: String, val done: Int, val total: Int) : SatBackupUi()
    data class Receiving(val roomId: String, val done: Int, val total: Int) : SatBackupUi()
    data class ReadyToRestore(val roomId: String, val at: Long) : SatBackupUi()
    data class Failed(val message: Int) : SatBackupUi()
    data class Sent(val roomId: String) : SatBackupUi()
}

/**
 * 위성(남는 휴대폰) 기능의 중심. 한 기기가 주인일 수도, 위성일 수도 있다.
 *
 * 위성은 1:1 친구로 맺은(기존 PIN/QR 페어링) 기기 가운데 사용자가 직접 고른 상대만 믿는다.
 * 주인 쪽은 "이 친구를 위성으로 등록", 위성 쪽은 "이 친구를 주인으로" 를 따로 골라야 서로 명령·보고를 받는다.
 * 위성은 주인의 다른 키(방 키·신원 키)를 갖지 않는다. 백업도 주인의 신원 키에서 만든 키로 잠겨 와 위성은 읽지 못한다.
 *
 * 모든 상태는 메인 스레드에서 다룬다.
 */
class SatelliteManager(private val app: SurvivalApp) {
    private val prefs = app.prefs
    private val scope = app.appScope

    // ---------- 주인 쪽 ----------
    private val _satellites = MutableStateFlow<List<SatelliteInfo>>(emptyList())
    val satellites: StateFlow<List<SatelliteInfo>> = _satellites
    private val _autoAssign = MutableStateFlow(prefs.getLong("sat_auto_assign", 0L) == 1L)
    val autoAssign: StateFlow<Boolean> = _autoAssign
    private val _log = MutableStateFlow<List<SatLogEntry>>(emptyList())
    val log: StateFlow<List<SatLogEntry>> = _log
    private val _located = MutableStateFlow<Map<Int, Located>>(emptyMap())
    val located: StateFlow<Map<Int, Located>> = _located
    private val _answers = MutableStateFlow<Map<Int, Pair<String, Boolean>>>(emptyMap())
    /** 질문 번호 → 조각 번호 → 글. 조각이 순서 없이·두 번 와도 바르게 잇는다. */
    private val answerParts = HashMap<Int, java.util.TreeMap<Int, String>>()
    private val answerLast = HashMap<Int, Int>()
    /** 질문 번호 → (지금까지의 답, 끝났는지). */
    val answers: StateFlow<Map<Int, Pair<String, Boolean>>> = _answers
    private val _backup = MutableStateFlow<SatBackupUi>(SatBackupUi.Idle)
    val backup: StateFlow<SatBackupUi> = _backup

    // ---------- 연결 확인 ----------
    // 페어링은 역할을 주고받지 않으므로, 두 휴대폰이 각자 고른 역할은 연결 뒤 첫 메시지로 맞춰 본다.
    private val _confirmed = MutableStateFlow<Set<String>>(emptySet())
    /** 상대가 반대 역할로 응답해 연결이 맞다고 확인된 방들. */
    val confirmed: StateFlow<Set<String>> = _confirmed
    private val _live = MutableStateFlow<LiveUi?>(null)
    val live: StateFlow<LiveUi?> = _live
    private var liveKey: ByteArray? = null
    private var viewer: LiveViewer? = null
    private var liveWait: Job? = null
    private val _linkConflict = MutableStateFlow<LinkConflict?>(null)
    /** 두 휴대폰이 같은 역할을 골라 되돌린 연결. 화면에서 알리고 [clearLinkConflict] 로 지운다. */
    val linkConflict: StateFlow<LinkConflict?> = _linkConflict
    /** 내 역할을 저장하기 전에 기기 연결 방에서 먼저 온 설정(true)·인사(false). 역할을 저장할 때 맞춰 본다. */
    private val early = HashMap<String, Boolean>()

    /** 비콘 id → 기준점 키 → 들은 값. */
    private class Heard(val lat: Double, val lon: Double, val rssi: Int, val at: Long)
    private val heard = HashMap<Int, HashMap<String, Heard>>()
    private val statusSentAt = HashMap<String, Long>()
    private val pendingStatus = mutableMapOf<String, Job>()
    private var nextQueryId = (System.currentTimeMillis() and 0xFFFFFF).toInt()
    private val restoreParts = HashMap<Int, Array<ByteArray?>>()
    private var restoreAt = 0L
    private var lastMirror: ByteArray? = null
    private var lastMirrorAt = 0L

    // ---------- 위성 쪽 ----------
    private val _self = MutableStateFlow(SatSelf())
    val self: StateFlow<SatSelf> = _self
    private var screenVisible = false
    private var mirror: ByteArray? = null
    private var mirrorAt = 0L
    private var mirrorSos = false
    private val storeParts = HashMap<Int, Array<ByteArray?>>()
    private var storeAt = 0L
    private val alerted = HashMap<Int, Long>()
    private var lowBatteryAlerted = false
    private var stormAlertedAt = 0L
    private var holdingAltimeter = false
    private var holdingScan = false
    private var loops: Job? = null
    private var host: LiveHost? = null
    private val sensors by lazy {
        SatelliteSensors(app) { type, value, text ->
            sendEvent(type, value, text)
            // 움직임이 잡히면 그 순간 사진도 보낸다. 알림만 받고 무엇이 움직였는지 몰라 다시 찍게 하지 않는다.
            if (type == SatEvent.CAMERA_MOTION) _self.value.ownerRoom?.let { sendSnapshot(it, R.string.sat_motion_caption, quiet = true) }
        }
    }

    private val backupDir: File get() = File(app.filesDir, "satellite").apply { mkdirs() }
    private val backupFile: File get() = File(backupDir, "backup.bin")

    init {
        loadOwned()
        loadSelf()
        // 주인: 내 비콘이 바뀌면 비콘 대리 역할 위성에 새 바이트를 넘긴다.
        scope.launch(Dispatchers.Main) {
            combine(app.beacon.lastPayload, app.beacon.tx) { p, t -> p to t }.collect { (p, t) -> pushMirror(p, t == BeaconType.SOS) }
        }
        // 주인: 내가 들은 비콘 세기도 기준점 하나로 쓴다.
        scope.launch(Dispatchers.Main) {
            app.beacon.sightings.collect { list ->
                if (_satellites.value.isEmpty()) return@collect
                val fix = app.location.fix.value ?: return@collect
                val now = System.currentTimeMillis()
                list.filter { now - it.lastSeen < OBS_FRESH_MS }.forEach { s -> addHeard(s.id, "me", fix.lat, fix.lon, s.rssi, now) }
                relocate(now)
            }
        }
        scope.launch(Dispatchers.Main) {
            app.battery.state.collect { applyRoles() }
        }
        // 주인: 위성 상태가 낡으면 가장자리 방송을 접도록 가끔 다시 따진다.
        scope.launch(Dispatchers.Main) {
            while (true) {
                delay(if (_autoAssign.value && _satellites.value.isNotEmpty()) 30_000L else EDGE_STATUS_FRESH_MS / 4)
                if (_satellites.value.isNotEmpty()) applyRoles()
            }
        }
        applyRoles()
    }

    // =====================================================================
    // 주인 쪽 동작
    // =====================================================================

    /**
     * 한 기기는 주인이거나 위성이거나 둘 중 하나만 된다. 위성인 동안에는 다른 기기를 위성으로 두지 않는다.
     * 둘을 겸하면 주인의 명령이 내 위성들에게로 이어지는 것처럼 보이지만 실제로는 넘어가지 않고, 배터리만 두 몫으로 쓴다.
     */
    fun addSatellite(roomId: String): Boolean {
        if (_self.value.ownerRoom != null) return false
        val room = app.mesh.anyRoom(roomId) ?: return false
        val peer = room.peerPub ?: return false
        val roles = SatRole.DEFAULT
        prefs.putLong(assignmentKey(roomId), roles.toLong())
        prefs.putSet(KEY_OWNED, prefs.getSet(KEY_OWNED) + roomId)
        prefs.putLong(rolesKey(roomId), roles.toLong())
        _satellites.value = _satellites.value.filter { it.roomId != roomId } + SatelliteInfo(roomId, peer, room.displayName, roles)
        send(roomId, SatMsg.Config(roles))
        pushMirror(app.beacon.lastPayload.value, app.beacon.tx.value == BeaconType.SOS, force = true)
        applyRoles()
        when (early.remove(roomId)) {
            true -> undoBothOwners(roomId, room.displayName)
            false -> markConfirmed(roomId)
            null -> Unit
        }
        return true
    }

    /** 보조 디바이스에서 뺀다. 보조 디바이스 연결로만 맺은 방이면 그 연결도 지운다(친구 방이면 친구로 남는다). */
    fun removeSatellite(roomId: String) {
        pendingStatus.remove(roomId)?.cancel()
        statusSentAt.remove(roomId)
        if (_live.value?.roomId == roomId) stopLive()
        send(roomId, SatMsg.Config(0))
        prefs.putSet(KEY_OWNED, prefs.getSet(KEY_OWNED) - roomId)
        _satellites.value = _satellites.value.filter { it.roomId != roomId }
        applyRoles()
        if (app.mesh.anyRoom(roomId)?.device == true) app.mesh.deleteRoom(roomId)
    }

    fun setRoles(roomId: String, roles: Int) {
        val old = _satellites.value.firstOrNull { it.roomId == roomId } ?: return
        prefs.putLong(rolesKey(roomId), roles.toLong())
        val assigned = (old.assigned and roles) or (roles and old.roles.inv())
        prefs.putLong(assignmentKey(roomId), assigned.toLong())
        _satellites.value = _satellites.value.map { if (it.roomId == roomId) it.copy(roles = roles, assigned = assigned) else it }
        send(roomId, SatMsg.Config(assigned))
        if (roles and SatRole.BEACON_PROXY != 0) pushMirror(app.beacon.lastPayload.value, app.beacon.tx.value == BeaconType.SOS, force = true)
        applyRoles()
    }

    fun setAutoAssign(enabled: Boolean) {
        prefs.putLong("sat_auto_assign", if (enabled) 1L else 0L)
        _autoAssign.value = enabled
        applyRoles()
    }

    private fun reconcileAssignments(now: Long) {
        val devices = _satellites.value
        if (devices.isEmpty()) return
        val automatic = if (_autoAssign.value) DeviceRoles.assignments(devices, now) else emptyMap()
        _satellites.value = devices.map { device ->
            val assigned = automatic[device.roomId] ?: device.roles
            if (assigned == device.assigned) device else {
                prefs.putLong(assignmentKey(device.roomId), assigned.toLong())
                send(device.roomId, SatMsg.Config(assigned))
                device.copy(assigned = assigned)
            }
        }
    }

    /** Only a proof tied to both current HELLO challenges can initiate a direct refresh. */
    internal fun peerConnected(roomId: String, peer: String?) {
        if (peer == null || app.mesh.anyRoom(roomId)?.peerPub != peer) return
        if (roomId == _self.value.ownerRoom && prefs.getString(KEY_OWNER_PUB) == peer) {
            if (!_self.value.lockMissing) sendStatus()
        } else if (_satellites.value.any { it.roomId == roomId && it.peerPub == peer }) {
            requestStatus(roomId)
        }
    }

    private fun markRequest(roomId: String, state: StatusRequest) {
        _satellites.value = _satellites.value.map { if (it.roomId == roomId) it.copy(request = state) else it }
    }

    fun requestStatus(roomId: String) {
        if (pendingStatus[roomId]?.isActive == true) return
        markRequest(roomId, StatusRequest.WAITING)
        pendingStatus[roomId] = scope.launch {
            for (pause in listOf(2_000L, 4_000L, 8_000L)) {
                if (!app.mesh.status.value.enabled || _satellites.value.none { it.roomId == roomId }) break
                Log.i("ConchLink", "requesting status")
                send(roomId, SatMsg.Command(SatCmd.PING))
                delay(pause)
            }
            pendingStatus.remove(roomId)
            markRequest(roomId, StatusRequest.TIMEOUT)
            Log.i("ConchLink", "status timed out")
        }
    }

    fun command(roomId: String, cmd: Int) {
        if (cmd == SatCmd.PING) requestStatus(roomId) else send(roomId, SatMsg.Command(cmd))
    }

    /**
     * 실시간 보기를 연다. 이번에만 쓸 키를 메시 암호 메시지로 보내고, 보조 디바이스가 채널 번호를 알려 오면 붙는다.
     * 영상은 메시가 아니라 직접 맺은 블루투스 연결(L2CAP) 위로 오므로, 두 기기가 바로 이어져 있어야 한다.
     */
    fun startLive(roomId: String) {
        val sat = _satellites.value.firstOrNull { it.roomId == roomId } ?: return
        stopLive()
        val key = MeshCrypto.random(LiveWire.KEY_BYTES)
        liveKey = key
        _live.value = LiveUi(roomId, sat.name)
        app.mesh.setFastInterval(true)
        send(roomId, SatMsg.LiveStart(key))
        liveWait = scope.launch(Dispatchers.Main) {
            delay(LIVE_ANSWER_MS)
            if (viewer == null && liveKey === key) endLive(R.string.sat_live_timeout)
        }
    }

    /** 실시간 보기 창을 닫았다. 아직 이어져 있으면 보조 디바이스에도 끝내라고 알린다. */
    fun stopLive() {
        val l = _live.value
        if (l != null && liveKey != null) send(l.roomId, SatMsg.LiveStop)
        endLive(null)
        _live.value = null
    }

    private fun endLive(message: Int?) {
        liveWait?.cancel()
        liveWait = null
        viewer?.stop()
        viewer = null
        if (liveKey != null) app.mesh.setFastInterval(false)
        liveKey = null
        if (message != null) _live.value = _live.value?.copy(message = message)
    }

    private fun onLiveReady(roomId: String, psm: Int) {
        val key = liveKey ?: return
        if (_live.value?.roomId != roomId || viewer != null) return
        liveWait?.cancel()
        app.mesh.fastDevices { devices ->
            if (liveKey !== key || viewer != null) return@fastDevices
            if (devices.isEmpty()) return@fastDevices endLive(R.string.sat_live_fail_connect)
            viewer = LiveViewer(
                key, psm, devices,
                onShot = { shot -> if (liveKey === key) _live.value = _live.value?.copy(shot = shot) },
                onEnd = { got -> if (liveKey === key) endLive(if (got) R.string.sat_live_ended else R.string.sat_live_fail_connect) },
            ).also { it.start() }
        }
    }

    /** 위성이 지금 내가 선 자리에 놓였다고 알린다. 위성에 GPS 가 없을 때 기준점 좌표가 된다. */
    fun setAnchorHere(roomId: String): Boolean {
        val fix = app.location.fix.value ?: return false
        send(roomId, SatMsg.Anchor(fix.lat, fix.lon))
        return true
    }

    fun ask(roomId: String, text: String): Int {
        val id = nextQueryId++
        _answers.value = _answers.value + (id to ("" to false))
        send(roomId, SatMsg.Query(id, text.take(800)))
        return id
    }

    /** 내 기록을 백업해 위성에 맡긴다. 위성은 내 신원 키로 만든 키를 몰라 열지 못한다. */
    fun backupTo(roomId: String) {
        if (_backup.value is SatBackupUi.Sending) return
        _backup.value = SatBackupUi.Sending(roomId, 0, 0) // 백업을 만드는 동안 두 번 누르지 않게
        scope.launch(Dispatchers.Main) {
            // 백업 시각은 암호문의 AAD 에 묶여, 위성이 옛 백업에 새 시각을 붙여 내밀 수 없다.
            val at = System.currentTimeMillis()
            val key = backupKey() ?: run { _backup.value = SatBackupUi.Failed(R.string.sat_backup_no_key); return@launch }
            val blob = withContext(Dispatchers.IO) {
                runCatching {
                    val out = ByteArrayOutputStream()
                    val version = app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
                    BackupLogic.write(out, app.filesDir, app.prefs.all(), version, System.currentTimeMillis())
                    val zip = out.toByteArray()
                    val nonce = MeshCrypto.random(MeshCrypto.NONCE_SIZE)
                    nonce + MeshCrypto.seal(key, nonce, backupAad(at), zip)
                }.onFailure { Log.w(TAG, "backup failed", it) }.getOrNull()
            }
            if (blob == null) { _backup.value = SatBackupUi.Failed(R.string.sat_backup_failed); return@launch }
            if (blob.size > MAX_BACKUP_BYTES) { _backup.value = SatBackupUi.Failed(R.string.sat_backup_too_big); return@launch }
            val chunks = chunk(blob)
            val id = (at and 0x7FFFFFFF).toInt()
            chunks.forEachIndexed { i, c ->
                _backup.value = SatBackupUi.Sending(roomId, i, chunks.size)
                send(roomId, SatMsg.BackupPart(id, i, chunks.size, at, c), ttl = 2)
                delay(BACKUP_PACE_MS)
            }
            _backup.value = SatBackupUi.Sent(roomId)
        }
    }

    fun requestBackup(roomId: String) {
        restoreParts.clear()
        _backup.value = SatBackupUi.Receiving(roomId, 0, 0)
        send(roomId, SatMsg.BackupRequest)
    }

    fun dismissBackup() {
        if (_backup.value !is SatBackupUi.Sending) _backup.value = SatBackupUi.Idle
    }

    /** 성공하면 null을 돌려준다. 기록 중이라면 같은 백업으로 다시 시도할 수 있다. */
    suspend fun applyRestore(): Int? = withContext(Dispatchers.IO) {
        val file = File(app.cacheDir, "sat_restore.zip")
        val error = restoreRecords(app) { file.inputStream() }
        if (error != R.string.bk_busy_track && error != R.string.bk_busy_checkin) file.delete()
        error
    }

    private fun backupKey(): ByteArray? = app.mesh.deriveKey(BACKUP_KEY_INFO)

    private fun pushMirror(payload: ByteArray?, sos: Boolean, force: Boolean = false) {
        val targets = _satellites.value.filter { it.roles and SatRole.BEACON_PROXY != 0 }
        if (targets.isEmpty()) return
        val now = System.currentTimeMillis()
        val same = payload != null && lastMirror != null && payload.size == lastMirror!!.size && payload.copyOfRange(0, 18).contentEquals(lastMirror!!.copyOfRange(0, 18))
        // 위치·배터리가 그대로면 순번만 바뀐 것이라 자주 보내지 않는다.
        if (!force && payload != null && same && now - lastMirrorAt < MIRROR_REFRESH_MS) return
        if (!force && payload == null && lastMirror == null) return
        lastMirror = payload
        lastMirrorAt = now
        targets.forEach { send(it.roomId, SatMsg.BeaconMirror(payload ?: ByteArray(0), sos)) }
    }

    private fun addHeard(beaconId: Int, anchorKey: String, lat: Double, lon: Double, rssi: Int, now: Long) {
        heard.getOrPut(beaconId) { HashMap() }[anchorKey] = Heard(lat, lon, rssi, now)
    }

    private fun relocate(now: Long) {
        val out = HashMap(_located.value)
        heard.entries.removeAll { (_, m) -> m.values.removeAll { now - it.at > OBS_FRESH_MS }; m.isEmpty() }
        heard.forEach { (id, m) ->
            val est = Multilateration.solve(m.values.map { Multilateration.Reading(it.lat, it.lon, it.rssi) }) ?: return@forEach
            out[id] = Located(id, est, now)
        }
        out.entries.removeAll { now - it.value.at > LOCATED_KEEP_MS }
        if (out != _located.value) _located.value = out
    }

    // =====================================================================
    // 위성 쪽 동작
    // =====================================================================

    /**
     * 이 기기를 [roomId] 친구의 위성으로 삼는다. 내 위성이 하나라도 있으면(주인이면) 되지 않는다.
     * 위성은 주인의 백업을 들고 주인 명령을 따르므로, 앱 잠금이 켜져 있어야만 된다.
     */
    fun becomeSatelliteOf(roomId: String): Boolean {
        if (_satellites.value.isNotEmpty()) return false
        if (!AppLock.enabled(app.prefs)) return false
        val room = app.mesh.anyRoom(roomId) ?: return false
        prefs.putString(KEY_OWNER, roomId)
        prefs.putString(KEY_OWNER_NAME, room.displayName)
        prefs.putString(KEY_OWNER_PUB, room.peerPub.orEmpty())
        app.mesh.setEnabled(true)
        _self.value = _self.value.copy(ownerRoom = roomId, ownerName = room.displayName)
        send(roomId, SatMsg.Hello(SatelliteProtocol.VERSION))
        applyRoles()
        sendStatus()
        when (early.remove(roomId)) {
            false -> undoBothHelpers(roomId)
            // 먼저 온 설정은 흘려보냈지만, 주인이 내 인사를 받으면 설정을 다시 보낸다.
            true -> markConfirmed(roomId)
            null -> Unit
        }
        return true
    }

    fun leaveSatellite() {
        stopHosting()
        val ownerRoom = _self.value.ownerRoom
        prefs.putString(KEY_OWNER, "")
        prefs.putString(KEY_OWNER_PUB, "")
        prefs.putString(KEY_ANCHOR, "")
        prefs.putLong(KEY_ANCHOR_AT, 0L)
        prefs.putLong(KEY_CONFIG_AT, 0L)
        prefs.putLong(KEY_MY_ROLES, 0L)
        stopMirror()
        // 전 주인의 암호화 백업·신호는 새 주인에게 넘어가지 않게 치운다.
        dropStoredBackup()
        com.magicconch.survival.tools.SosSignal.setTorch(app, null)
        com.magicconch.survival.tools.SosSignal.updateScreen(null)
        _self.value = SatSelf()
        applyRoles()
        // 보조 디바이스 연결로만 맺은 주인 방은 함께 지운다. 친구 방이면 친구로 남는다.
        if (ownerRoom != null && app.mesh.anyRoom(ownerRoom)?.device == true) app.mesh.deleteRoom(ownerRoom)
    }

    fun clearLinkConflict() {
        _linkConflict.value = null
    }

    private fun markConfirmed(roomId: String) {
        if (roomId !in _confirmed.value) _confirmed.value = _confirmed.value + roomId
    }

    /**
     * 상대도 나를 보조 디바이스로 등록했다. 빼고 연결도 지운다.
     * 내가 먼저 보낸 설정은 상대가 연결을 저장하기 전에 닿아 버려졌을 수 있다. 지우기 전에 설정을 한 번 더 보내
     * 상대도 충돌을 알게 한다(보내기와 지우기는 메시 스레드에서 차례로 돌아, 지우기 전에 나간다).
     */
    private fun undoBothOwners(roomId: String, name: String) {
        send(roomId, SatMsg.Config(prefs.getLong(rolesKey(roomId), SatRole.DEFAULT.toLong()).toInt()))
        prefs.putSet(KEY_OWNED, prefs.getSet(KEY_OWNED) - roomId)
        _satellites.value = _satellites.value.filter { it.roomId != roomId }
        applyRoles()
        if (app.mesh.anyRoom(roomId)?.device == true) app.mesh.deleteRoom(roomId)
        _linkConflict.value = LinkConflict(roomId, name, bothOwners = true)
    }

    /** 상대도 이 휴대폰을 주인으로 삼아 보조 디바이스가 되었다. 인사를 한 번 더 보내 상대도 알게 한 뒤, 보조 디바이스에서 나오고 연결도 지운다. */
    private fun undoBothHelpers(roomId: String) {
        val name = _self.value.ownerName
        send(roomId, SatMsg.Hello(SatelliteProtocol.VERSION))
        leaveSatellite()
        _linkConflict.value = LinkConflict(roomId, name, bothOwners = false)
    }

    /** 앱 잠금을 켜거나 껐다. 잠금이 없는 위성은 역할을 멈추므로 다시 따진다. */
    fun onLockChanged() {
        applyRoles()
        sendStatus()
    }

    /** 위성 화면이 보이는지. 카메라·마이크 역할은 화면이 보일 때만 돈다. */
    fun setScreenVisible(on: Boolean) {
        screenVisible = on
        // 화면을 떠나면 안드로이드가 카메라를 막으므로 실시간 보기도 끝낸다.
        if (!on) stopHosting()
        applyRoles()
    }

    /** 위성 화면의 모스 감시가 문구를 읽었다. */
    fun onMorseText(text: String) {
        if (text.isNotBlank()) sendEvent(SatEvent.MORSE_TEXT, 0, text.trim())
    }

    private fun stopMirror() {
        mirror = null
        app.beacon.stopExtraAdvert(MIRROR_KEY)
        _self.value = _self.value.copy(mirroring = false, mirrorSos = false)
    }

    // =====================================================================
    // 받기
    // =====================================================================

    /** 메시가 메인 스레드에서 부른다. 내 위성·주인이 아닌 상대의 것은 버린다. */
    fun onMessage(roomId: String, peerPub: String, name: String, timestamp: Long, body: ByteArray) {
        val msg = SatelliteProtocol.decode(body) ?: return
        val sat = _satellites.value.firstOrNull { it.roomId == roomId && it.peerPub == peerPub }
        val fromOwner = _self.value.ownerRoom == roomId && prefs.getString(KEY_OWNER_PUB) == peerPub
        if (sat == null && !fromOwner) {
            if ((msg is SatMsg.Config || msg is SatMsg.Hello) && app.mesh.anyRoom(roomId)?.device == true) early[roomId] = msg is SatMsg.Config
            return
        }
        if (!fresh(roomId, timestamp, msg)) {
            Log.d("ConchLink", "stale satellite packet")
            return
        }
        // 설정은 주인만 보내고 인사는 보조 디바이스만 보낸다. 내 보조 디바이스가 설정을 보냈으면 둘 다 기기 등록으로,
        // 내 주인이 인사를 보냈으면 둘 다 보조 디바이스로 연결한 것이다. 양쪽 모두 같은 것을 받으므로 각자 되돌린다.
        if (sat != null && msg is SatMsg.Config) return undoBothOwners(roomId, sat.name)
        if (fromOwner && msg is SatMsg.Hello) return undoBothHelpers(roomId)
        if (sat != null && (msg is SatMsg.Status || msg is SatMsg.Hello)) markConfirmed(roomId)
        if (fromOwner && msg is SatMsg.Config) markConfirmed(roomId)
        if (sat != null) onFromSatellite(sat, msg, timestamp)
        if (fromOwner) onFromOwner(roomId, msg, timestamp)
    }

    /**
     * 다시 틀어진(재시작 뒤 저장 후 전달로 다시 받은) 낡은 메시지를 거른다. [timestamp] 는 보낸 쪽이 서명한 시각이다.
     * 상대마다 받은 가장 늦은 시각을 저장해 두고, 그보다 [REORDER_MS] 넘게 앞선 것은 버린다. 명령처럼 바로 해야 의미가
     * 있는 것은 내 시계로 [COMMAND_MAX_AGE_MS] 보다 오래됐으면 버린다(손전등이 몇 시간 뒤 켜지지 않게).
     */
    private fun fresh(roomId: String, timestamp: Long, msg: SatMsg): Boolean {
        if (kept(msg)) {
            // 보관해 늦게 오는 것(설정·기준점·사건·인사)은 늦어도 받되, 재시작 뒤 같은 것을 두 번 받지 않게 최근 시각들을 기억한다.
            val key = keptKey(roomId)
            val recent = prefs.getString(key).orEmpty().split(',').mapNotNull { it.toLongOrNull() }
            if (timestamp in recent) return false
            prefs.putString(key, (recent + timestamp).sortedDescending().take(KEPT_REMEMBER).joinToString(","))
            return true
        }
        // 보관하지 않는 것은 늘 새것만 의미가 있다. 받은 가장 늦은 시각보다 많이 앞선 것은 버린다.
        val key = seenKey(roomId)
        val high = prefs.getLong(key, 0L)
        if (timestamp < high - REORDER_MS) return false
        val urgent = msg is SatMsg.Command || msg is SatMsg.Query || msg is SatMsg.BackupRequest || msg is SatMsg.BeaconMirror || msg is SatMsg.LiveStart
        val now = System.currentTimeMillis()
        val skewKey = skewKey(roomId)
        val base = ClockSkew.base()
        val samples = ClockSkew.decode(prefs.getString(skewKey)).filter { ClockSkew.sameBase(it, base) }
        if (urgent) {
            // 두 기기 시계는 어긋날 수 있다. 최근 메시지들로 잰 시계 차이로 상대 시각을 내 시계로 바꿔 나이를 잰다.
            // 아직 잴 만큼 받지 못했으면, 상대가 보낸 가장 늦은 시각과 견준다(그보다 크게 앞서야 낡은 명령으로 본다).
            val age = ClockSkew.age(samples, now, timestamp)
                ?: if (high > 0) maxOf(now.coerceAtMost(high + COMMAND_MAX_AGE_MS), high) - timestamp else null
            if (age != null && age > COMMAND_MAX_AGE_MS) return false
        }
        prefs.putString(skewKey, ClockSkew.encode(ClockSkew.add(samples, now, timestamp, base)))
        if (timestamp > high) prefs.putLong(key, timestamp)
        return true
    }

    /** 이 위성(또는 주인) 시계가 내 시계보다 앞선 정도(ms). 아직 모르면 null. 화면에 어긋남을 알릴 때 쓴다. */
    fun clockOffset(roomId: String): Long? {
        val base = ClockSkew.base()
        return ClockSkew.offset(ClockSkew.decode(prefs.getString(skewKey(roomId))).filter { ClockSkew.sameBase(it, base) }, System.currentTimeMillis())
    }

    private fun kept(msg: SatMsg) = msg is SatMsg.Config || msg is SatMsg.Anchor || msg is SatMsg.Event || msg is SatMsg.Hello

    private fun onFromSatellite(sat: SatelliteInfo, msg: SatMsg, sentAt: Long) {
        val now = System.currentTimeMillis()
        when (msg) {
            is SatMsg.Status -> {
                // 늦게 도착한 옛 상태가 새 상태를 덮지 않게 보낸 시각으로 비교한다.
                if (sentAt < (statusSentAt[sat.roomId] ?: 0L)) return
                pendingStatus.remove(sat.roomId)?.cancel()
                Log.i("ConchLink", "status received")
                statusSentAt[sat.roomId] = sentAt
                _satellites.value = _satellites.value.map { if (it.roomId == sat.roomId) it.copy(status = msg, statusAt = now, request = StatusRequest.IDLE) else it }
                applyRoles()
            }
            is SatMsg.Event -> {
                logEvent(SatLogEntry(now, sat.roomId, sat.name, msg.type, msg.value, msg.text))
                notifyEvent(sat, msg)
            }
            is SatMsg.Obs -> {
                msg.sightings.forEach { addHeard(it.beaconId, sat.roomId, msg.lat, msg.lon, it.rssi, now - it.ageSec * 1000L) }
                relocate(now)
            }
            is SatMsg.Answer -> {
                if (msg.id !in _answers.value) return
                val parts = answerParts.getOrPut(msg.id) { java.util.TreeMap() }
                if (parts.size >= 64 && msg.index !in parts) return
                parts[msg.index] = msg.text
                if (msg.last) answerLast[msg.id] = msg.index
                val last = answerLast[msg.id]
                val done = last != null && (0..last).all { it in parts }
                _answers.value = _answers.value + (msg.id to (parts.values.joinToString("") to done))
            }
            is SatMsg.BackupPart -> onRestorePart(sat.roomId, msg)
            is SatMsg.LiveReady -> onLiveReady(sat.roomId, msg.psm)
            is SatMsg.LiveFail -> if (_live.value?.roomId == sat.roomId && liveKey != null) endLive(
                when (msg.reason) {
                    LiveFail.SCREEN -> R.string.sat_live_fail_screen
                    LiveFail.BLUETOOTH -> R.string.sat_live_fail_bt
                    else -> R.string.sat_live_fail_camera
                },
            )
            // 영상이 오는 중이면 채널이 닫히며 끝을 알게 된다. 아직 붙기 전에 끝났으면 여기서 접는다.
            SatMsg.LiveStop -> if (_live.value?.roomId == sat.roomId && liveKey != null && viewer == null) endLive(R.string.sat_live_ended)
            is SatMsg.Hello -> {
                // 위성 쪽에서 나를 주인으로 정했다. 지금 설정을 다시 보낸다.
                send(sat.roomId, SatMsg.Config(sat.assigned))
                pushMirror(app.beacon.lastPayload.value, app.beacon.tx.value == BeaconType.SOS, force = true)
            }
            else -> Unit
        }
    }

    private fun onRestorePart(roomId: String, p: SatMsg.BackupPart) {
        val want = _backup.value as? SatBackupUi.Receiving ?: return
        // 내가 백업을 달라고 한 그 위성의 것만, 크기 상한 안에서만 받는다.
        if (want.roomId != roomId || !fitsCap(p.total)) return
        if (restoreParts.keys.any { it != p.id }) restoreParts.clear() // 한 번에 한 묶음만
        val parts = restoreParts.getOrPut(p.id) { arrayOfNulls(p.total) }
        if (parts.size != p.total) return
        parts[p.index] = p.data
        restoreAt = p.at
        _backup.value = SatBackupUi.Receiving(roomId, parts.count { it != null }, p.total)
        if (parts.any { it == null }) return
        val blob = join(parts)
        restoreParts.clear()
        val at = p.at
        scope.launch(Dispatchers.Main) {
            val ok = withContext(Dispatchers.IO) {
                val key = backupKey()
                val plain = if (key != null && blob.size > MeshCrypto.NONCE_SIZE) {
                    MeshCrypto.open(key, blob.copyOf(MeshCrypto.NONCE_SIZE), backupAad(at), blob.copyOfRange(MeshCrypto.NONCE_SIZE, blob.size))
                } else null
                plain != null && runCatching { File(app.cacheDir, "sat_restore.zip").writeBytes(plain) }.isSuccess
            }
            _backup.value = if (ok) SatBackupUi.ReadyToRestore(roomId, at) else SatBackupUi.Failed(R.string.sat_backup_bad)
        }
    }

    private fun fitsCap(total: Int) = total in 1..(MAX_BACKUP_BYTES / SatelliteProtocol.BACKUP_CHUNK + 1)

    private fun chunk(blob: ByteArray): List<ByteArray> =
        (0 until blob.size step SatelliteProtocol.BACKUP_CHUNK).map { blob.copyOfRange(it, minOf(blob.size, it + SatelliteProtocol.BACKUP_CHUNK)) }

    private fun join(parts: Array<ByteArray?>): ByteArray {
        val out = ByteArrayOutputStream(parts.sumOf { it!!.size })
        parts.forEach { out.write(it!!) }
        return out.toByteArray()
    }

    private fun onFromOwner(roomId: String, msg: SatMsg, sentAt: Long) {
        // 잠금이 꺼진 위성은 설정만 받아 두고 명령·백업·질문은 따르지 않는다.
        if (_self.value.lockMissing && msg !is SatMsg.Config) return
        when (msg) {
            is SatMsg.Config -> {
                // 순서가 바뀌어 온 옛 설정이 새 설정을 덮지 않게 한다.
                if (sentAt < prefs.getLong(KEY_CONFIG_AT, 0L)) return
                prefs.putLong(KEY_CONFIG_AT, sentAt)
                prefs.putLong(KEY_MY_ROLES, msg.roles.toLong())
                if (msg.roles and SatRole.BACKUP_HOST == 0) dropStoredBackup()
                if (msg.roles and SatRole.BEACON_PROXY == 0) stopMirror()
                applyRoles()
                sendStatus()
            }
            is SatMsg.BeaconMirror -> {
                if (msg.payload.isEmpty() || _self.value.roles and SatRole.BEACON_PROXY == 0) {
                    stopMirror()
                } else {
                    // 표시를 붙여 내보내, 찾는 사람이 이 휴대폰의 신호 세기로 다가가 엉뚱한 곳(위성)에 닿지 않게 한다.
                    val relayed = BeaconCodec.asRelayed(msg.payload) ?: return
                    mirror = msg.payload
                    mirrorAt = System.currentTimeMillis()
                    mirrorSos = msg.sos
                    app.beacon.startExtraAdvert(MIRROR_KEY, relayed, fast = msg.sos, fullPower = true)
                    _self.value = _self.value.copy(mirroring = true, mirrorSos = msg.sos)
                }
            }
            is SatMsg.Command -> runCommand(roomId, msg)
            is SatMsg.Anchor -> {
                if (sentAt < prefs.getLong(KEY_ANCHOR_AT, 0L)) return
                prefs.putLong(KEY_ANCHOR_AT, sentAt)
                prefs.putString(KEY_ANCHOR, "${msg.lat},${msg.lon}")
                _self.value = _self.value.copy(anchor = msg.lat to msg.lon)
            }
            is SatMsg.Query -> answer(roomId, msg)
            is SatMsg.BackupPart -> storeBackupPart(msg)
            SatMsg.BackupRequest -> returnBackup(roomId)
            is SatMsg.LiveStart -> startHosting(roomId, msg.key)
            SatMsg.LiveStop -> stopHosting()
            else -> Unit
        }
    }

    /**
     * 주인의 실시간 보기 요청을 받아 영상 채널을 연다. 사진처럼 화면이 보일 때만, 모스 감시가 카메라를 쓰지 않을 때만 된다.
     * 새 요청이 오면 앞의 것은 접는다(주인 앱이 다시 시작했을 수 있다).
     */
    private fun startHosting(roomId: String, key: ByteArray) {
        host?.stop()
        host = null
        val fail = when {
            !screenVisible -> LiveFail.SCREEN
            _self.value.active and SatRole.MORSE_WATCH != 0 -> LiveFail.CAMERA
            ContextCompat.checkSelfPermission(app, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED -> LiveFail.CAMERA
            else -> 0
        }
        if (fail != 0) return send(roomId, SatMsg.LiveFail(fail))
        val adapter = app.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter
        lateinit var h: LiveHost
        h = LiveHost(
            key,
            onConnected = { if (host === h) _self.value = _self.value.copy(liveViewing = true) },
            onEnd = {
                if (host === h) {
                    host = null
                    sensors.setLive(null)
                    app.mesh.setFastInterval(false)
                    _self.value = _self.value.copy(liveViewing = false)
                    send(roomId, SatMsg.LiveStop)
                }
            },
        )
        val psm = adapter?.let { runCatching { h.open(it) }.getOrNull() } ?: return send(roomId, SatMsg.LiveFail(LiveFail.BLUETOOTH))
        host = h
        sensors.setLive(h)
        app.mesh.setFastInterval(true)
        send(roomId, SatMsg.LiveReady(psm))
    }

    /** 실시간 보기를 접는다. 정리는 채널이 닫힌 뒤 [LiveHost] 의 끝 알림에서 한다. */
    private fun stopHosting() {
        host?.stop()
    }

    private fun runCommand(roomId: String, c: SatMsg.Command) {
        when (c.cmd) {
            SatCmd.PING -> {
                Log.i("ConchLink", "status requested by owner")
                sendStatus()
            }
            SatCmd.SNAPSHOT -> sendSnapshot(roomId, R.string.sat_snapshot_caption, quiet = false)
            SatCmd.TORCH_SOS -> com.magicconch.survival.tools.SosSignal.setTorch(app, com.magicconch.survival.tools.SOS_PATTERN)
            SatCmd.SCREEN_SOS -> com.magicconch.survival.tools.SosSignal.updateScreen(com.magicconch.survival.tools.SOS_PATTERN)
            SatCmd.STOP_SIGNAL -> {
                com.magicconch.survival.tools.SosSignal.setTorch(app, null)
                com.magicconch.survival.tools.SosSignal.updateScreen(null)
            }
            SatCmd.RING -> sensors.ring()
        }
    }

    /**
     * 사진 한 장을 찍어 주인에게 보낸다. [quiet] 이면(움직임 감지 때 덧붙이는 사진) 실패해도 따로 알리지 않는다.
     * 움직임 알림은 이미 갔으므로, 사진을 못 보냈다는 알림까지 쌓이면 주인 화면만 어지럽다.
     */
    private fun sendSnapshot(roomId: String, caption: Int, quiet: Boolean) {
        if (_self.value.active and SatRole.MORSE_WATCH != 0 || !screenVisible) {
            if (!quiet) sendEvent(SatEvent.INFO, 0, app.localized().getString(R.string.sat_err_snapshot_screen))
            return
        }
        sensors.snapshot { bytes ->
            if (bytes == null) {
                if (!quiet) sendEvent(SatEvent.INFO, 0, app.localized().getString(R.string.sat_err_snapshot))
            } else app.mesh.sendPhoto(roomId, app.localized().getString(caption), bytes, com.magicconch.survival.mesh.PhotoFormat.WEBP) { ok ->
                if (!ok && !quiet) sendEvent(SatEvent.INFO, 0, app.localized().getString(R.string.sat_err_snapshot_link))
            }
        }
    }

    private fun answer(roomId: String, q: SatMsg.Query) {
        val active = _self.value.active
        if (active and SatRole.AI_HOST == 0) {
            send(roomId, SatMsg.Answer(q.id, 0, true, app.localized().getString(R.string.sat_err_ai_off)))
            return
        }
        scope.launch(Dispatchers.Main) {
            val text = runCatching {
                if (!app.llm.isReady) app.llm.loadModel(app.models)
                if (!app.llm.isReady) return@runCatching app.localized().getString(R.string.sat_err_ai_model)
                val hits = withContext(Dispatchers.Default) { runCatching { app.kb.retrieve(q.text, k = 3) }.getOrDefault(emptyList()) }
                val ref = hits.joinToString("\n\n") { "[${it.chunk.article.title}]\n${it.chunk.text.take(900)}" }
                val system = AI_SYSTEM + if (ref.isNotBlank()) "\n\n참고 자료:\n$ref" else ""
                app.llm.generate(system, emptyList(), q.text).last()
            }.getOrElse { Log.w(TAG, "ai failed", it); app.localized().getString(R.string.sat_err_ai_model) }
            val parts = SatelliteProtocol.splitText(text.trim().ifEmpty { "…" })
            parts.forEachIndexed { i, p ->
                send(roomId, SatMsg.Answer(q.id, i, i == parts.lastIndex, p))
                delay(150)
            }
            _self.value = _self.value.copy(answered = _self.value.answered + 1)
        }
    }

    private fun storeBackupPart(p: SatMsg.BackupPart) {
        if (_self.value.roles and SatRole.BACKUP_HOST == 0) return
        if (!fitsCap(p.total)) return
        // 이미 보관한 것보다 오래된 백업, 받는 중인 것보다 오래된 묶음의 늦은 조각은 무시한다.
        if (p.at <= _self.value.backupAt) return
        if (storeParts.isNotEmpty() && p.id !in storeParts) {
            if (p.at < storeAt) return
            storeParts.clear() // 더 새 백업이 시작됐다.
        }
        val parts = storeParts.getOrPut(p.id) { arrayOfNulls(p.total) }
        if (parts.size != p.total) return
        parts[p.index] = p.data
        storeAt = p.at
        if (parts.any { it == null }) return
        val blob = join(parts)
        storeParts.clear()
        val at = p.at
        scope.launch(Dispatchers.Main) {
            // 임시 파일에 쓰고 바꿔 끼워, 쓰다가 꺼져도 이전 백업은 남는다.
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val tmp = File(backupDir, "backup.tmp")
                    tmp.writeBytes(blob)
                    if (!tmp.renameTo(backupFile)) {
                        backupFile.delete()
                        check(tmp.renameTo(backupFile))
                    }
                }.isSuccess
            }
            if (!ok) return@launch
            prefs.putLong(KEY_BACKUP_AT, at)
            _self.value = _self.value.copy(backupBytes = blob.size, backupAt = at)
            sendEvent(SatEvent.BACKUP_STORED, blob.size, "")
            sendStatus()
        }
    }

    private fun dropStoredBackup() {
        storeParts.clear()
        if (_self.value.backupBytes == 0 && !backupFile.exists()) return
        runCatching { backupFile.delete() }
        prefs.putLong(KEY_BACKUP_AT, 0L)
        _self.value = _self.value.copy(backupBytes = 0, backupAt = 0L)
    }

    private fun returnBackup(roomId: String) {
        val at = prefs.getLong(KEY_BACKUP_AT, 0L)
        scope.launch(Dispatchers.Main) {
            val blob = withContext(Dispatchers.IO) { runCatching { backupFile.readBytes() }.getOrNull() }
            if (blob == null || blob.isEmpty()) {
                sendEvent(SatEvent.INFO, 0, app.localized().getString(R.string.sat_err_no_backup))
                return@launch
            }
            val chunks = chunk(blob)
            val id = (System.currentTimeMillis() and 0x7FFFFFFF).toInt()
            chunks.forEachIndexed { i, c ->
                send(roomId, SatMsg.BackupPart(id, i, chunks.size, at, c), ttl = 2)
                delay(BACKUP_PACE_MS)
            }
        }
    }

    // =====================================================================
    // 역할 적용
    // =====================================================================

    /** 충전·배터리·화면 상태에 맞춰 실제로 돌릴 역할을 정하고 무선·센서에 반영한다. */
    private fun applyRoles() {
        val owner = _self.value.ownerRoom
        val battery = app.battery.state.value
        val roles = if (owner == null) 0 else prefs.getLong(KEY_MY_ROLES, 0L).toInt()
        // 잠금 없이 위성이 된 예전 기기(잠금 의무가 생기기 전)는 잠금을 켤 때까지 어떤 역할도 돌리지 않는다.
        val lockMissing = owner != null && !AppLock.enabled(app.prefs)
        val active = if (owner == null || lockMissing) 0 else SatRole.effective(roles, battery.charging, battery.percent, screenVisible)
        _self.value = _self.value.copy(roles = roles, active = active, lockMissing = lockMissing)

        // 위성이 실제로 듣고 있다고(최근 상태에서) 알려 왔을 때만 내 패킷을 방송 조각으로 뿌린다. 절전 중에는 뿌리지 않는다.
        val now = System.currentTimeMillis()
        val ownerEdge = !app.power.isActive && _satellites.value.any {
            val st = it.status
            it.roles and SatRole.EDGE != 0 && st != null && st.active and SatRole.EDGE != 0 && now - it.statusAt < EDGE_STATUS_FRESH_MS
        }
        reconcileAssignments(now)
        val satEdge = active and SatRole.EDGE != 0
        app.mesh.setSatelliteRadio(
            boost = active and SatRole.RELAY != 0 && battery.charging,
            rx = ownerEdge || satEdge,
            tx = ownerEdge,
            relay = satEdge,
        )

        val wantScan = active and (SatRole.BEACON_WATCH or SatRole.ANCHOR) != 0
        if (wantScan != holdingScan) {
            holdingScan = wantScan
            app.beacon.setHighRateScan(wantScan)
        }
        val wantBaro = active and SatRole.STORM != 0
        if (wantBaro != holdingAltimeter) {
            holdingAltimeter = wantBaro
            if (wantBaro) app.altimeter.hold(ALT_KEY) else app.altimeter.release(ALT_KEY)
        }
        // 모스 감시가 카메라를 쓰는 동안 움직임 감지는 카메라를 잡지 않는다.
        val camera = active and SatRole.CAMERA != 0 && active and SatRole.MORSE_WATCH == 0
        sensors.apply(vibration = active and SatRole.VIBRATION != 0, sound = active and SatRole.SOUND != 0, camera = camera)
        if (owner != null && roles and SatRole.BEACON_PROXY == 0 && mirror != null) stopMirror()

        if (owner != null && loops == null) loops = scope.launch(Dispatchers.Main) { satelliteLoop() }
        if (owner == null) {
            loops?.cancel(); loops = null
        }
    }

    private suspend fun satelliteLoop() {
        var lastStatus = 0L
        var lastObs = 0L
        var lastStorm = 0L
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            val now = System.currentTimeMillis()
            val self = _self.value
            val charging = app.battery.state.value.charging
            if (now - lastStatus > if (charging) STATUS_CHARGING_MS else STATUS_BATTERY_MS) {
                lastStatus = now
                sendStatus()
            }
            if (self.active and SatRole.ANCHOR != 0 && now - lastObs > OBS_INTERVAL_MS) {
                lastObs = now
                sendObs(now)
            }
            if (self.active and SatRole.BEACON_WATCH != 0) watchBeacons(now)
            if (self.active and SatRole.STORM != 0 && now - lastStorm > STORM_CHECK_MS) {
                lastStorm = now
                checkStorm(now)
            }
            // 주인이 오래 갱신하지 않은 비콘은 낡은 위치를 퍼뜨리지 않도록 멈춘다.
            if (mirror != null && now - mirrorAt > MIRROR_STALE_MS) stopMirror()
            checkBattery()
            delay(LOOP_MS)
        }
    }

    private fun sendStatus() {
        val owner = _self.value.ownerRoom ?: return
        val b = app.battery.state.value
        val fix = app.location.fix.value
        val anchor = _self.value.anchor
        val mesh = app.mesh.status.value
        val edge = app.mesh.edgeStats.value
        send(
            owner,
            SatMsg.Status(
                battery = b.percent, charging = b.charging, roles = _self.value.roles, active = _self.value.active,
                links = mesh.links, relayed = mesh.relaying, edgeDecoded = edge.decoded,
                lat = anchor?.first ?: fix?.lat, lon = anchor?.second ?: fix?.lon,
                aiReady = app.llm.isReady || app.models.isInstalled, backupBytes = _self.value.backupBytes, backupAt = _self.value.backupAt,
            ),
        )
    }

    private fun anchorPos(): Pair<Double, Double>? =
        _self.value.anchor ?: app.location.fix.value?.takeIf { System.currentTimeMillis() - it.time < 10 * 60_000L }?.let { it.lat to it.lon }

    private fun sendObs(now: Long) {
        val owner = _self.value.ownerRoom ?: return
        val pos = anchorPos() ?: return
        val own = mirror?.let { BeaconCodec.decode(it)?.id }
        val items = app.beacon.sightings.value
            .filter { now - it.lastSeen < OBS_FRESH_MS && it.id != own }
            .take(SatelliteProtocol.MAX_OBS)
            .map { SatMsg.ObsItem(it.id, it.rssi, ((now - it.lastSeen) / 1000).toInt()) }
        if (items.isEmpty()) return
        send(owner, SatMsg.Obs(pos.first, pos.second, items))
    }

    private fun watchBeacons(now: Long) {
        val own = mirror?.let { BeaconCodec.decode(it)?.id }
        alerted.entries.removeAll { now - it.value > BEACON_REALERT_MS }
        app.beacon.sightings.value.filter { it.id != own && now - it.lastSeen < OBS_FRESH_MS && it.id !in alerted }.forEach { s ->
            alerted[s.id] = now
            val pos = if (s.hasPosition) "%.5f,%.5f".format(java.util.Locale.US, s.lat, s.lon) else ""
            val type = if (s.type == BeaconType.SOS) SatEvent.BEACON_SOS else SatEvent.BEACON_NEW
            sendEvent(type, s.id, listOf(s.shortId, "${s.rssi}dBm", pos).filter { it.isNotEmpty() }.joinToString(" "))
        }
    }

    private fun checkStorm(now: Long) {
        val hist = app.altimeter.history.value
        val drop = StormWatch.drop(hist, now) ?: return
        if (drop >= StormWatch.ALERT_HPA && now - stormAlertedAt > StormWatch.WINDOW_MS) {
            stormAlertedAt = now
            sendEvent(SatEvent.STORM, (drop * 10).toInt(), "%.1f hPa / 3h".format(java.util.Locale.US, drop))
        }
    }

    private fun checkBattery() {
        val b = app.battery.state.value
        if (!b.charging && b.percent in 0..15) {
            if (!lowBatteryAlerted) {
                lowBatteryAlerted = true
                sendEvent(SatEvent.LOW_BATTERY, b.percent, "")
            }
        } else if (b.charging || b.percent > 25) lowBatteryAlerted = false
    }

    private fun sendEvent(type: Int, value: Int, text: String) {
        val owner = _self.value.ownerRoom ?: return
        send(owner, SatMsg.Event(type, value, text))
        _self.value = _self.value.copy(events = _self.value.events + 1)
    }

    private fun send(roomId: String, msg: SatMsg, ttl: Int = com.magicconch.survival.mesh.MeshEngine.SATELLITE_TTL) {
        // 자주 오거나 크거나 바로 써야 하는 것은 저장 후 전달 칸에 남기지 않는다. 설정·기준점·사건 보고만 보관해 나중에라도 닿게 한다.
        val keep = msg is SatMsg.Config || msg is SatMsg.Anchor || msg is SatMsg.Event || msg is SatMsg.Hello
        app.mesh.sendSatellite(roomId, SatelliteProtocol.encode(msg), ttl, ephemeral = !keep)
    }

    private fun backupAad(at: Long): ByteArray = BACKUP_AAD + java.nio.ByteBuffer.allocate(8).putLong(at).array()

    // =====================================================================
    // 저장·알림
    // =====================================================================

    private fun loadOwned() {
        _satellites.value = prefs.getSet(KEY_OWNED).map { id ->
            val r = app.mesh.anyRoom(id)
            val roles = prefs.getLong(rolesKey(id), SatRole.DEFAULT.toLong()).toInt()
            val assigned = prefs.getLong(assignmentKey(id), roles.toLong()).toInt()
            SatelliteInfo(id, r?.peerPub ?: prefs.getString(peerKey(id)).orEmpty(), r?.displayName ?: id.take(6), roles,
                assigned = (roles and AUTO_BITS.inv()) or (assigned and roles and AUTO_BITS))
        }
        // 메시가 아직 방을 불러오지 못했을 수 있어, 방 목록이 오면 이름·공개키를 채운다.
        scope.launch(Dispatchers.Main) {
            // 친구 방과 보조 디바이스 방을 함께 본다.
            combine(app.mesh.rooms, app.mesh.deviceRooms) { visible, devices -> visible.map { it.room } + devices }.collect { list ->
                val byId = list.associateBy { it.id }
                val updated = _satellites.value.mapNotNull { s ->
                    val r = byId[s.roomId] ?: return@mapNotNull if (list.isEmpty()) s else null
                    r.peerPub?.let { prefs.putString(peerKey(s.roomId), it) }
                    s.copy(peerPub = r.peerPub ?: s.peerPub, name = r.displayName)
                }
                if (updated != _satellites.value) {
                    _satellites.value = updated
                    prefs.putSet(KEY_OWNED, updated.map { it.roomId }.toSet())
                }
                val self = _self.value
                if (self.ownerRoom != null && list.isNotEmpty() && byId[self.ownerRoom] == null) leaveSatellite()
            }
        }
    }

    private fun loadSelf() {
        val owner = prefs.getString(KEY_OWNER)?.takeIf { it.isNotEmpty() } ?: return
        val anchor = prefs.getString(KEY_ANCHOR)?.split(',')?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.size == 2 }
        val size = runCatching { backupFile.length().toInt() }.getOrDefault(0)
        _self.value = SatSelf(
            ownerRoom = owner, ownerName = prefs.getString(KEY_OWNER_NAME).orEmpty(),
            roles = prefs.getLong(KEY_MY_ROLES, 0L).toInt(), anchor = anchor?.let { it[0] to it[1] },
            backupBytes = size, backupAt = prefs.getLong(KEY_BACKUP_AT, 0L),
        )
        app.mesh.setEnabled(true)
    }

    private fun logEvent(e: SatLogEntry) {
        _log.value = (listOf(e) + _log.value).take(MAX_LOG)
    }

    private fun notifyEvent(sat: SatelliteInfo, e: SatMsg.Event) {
        val important = e.type in setOf(SatEvent.BEACON_SOS, SatEvent.STORM, SatEvent.VIBRATION, SatEvent.SOUND, SatEvent.CAMERA_MOTION, SatEvent.MORSE_TEXT, SatEvent.LOW_BATTERY)
        if (!important) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val ctx = app.localized()
        val nm = app.getSystemService(NotificationManager::class.java)
        val high = e.type == SatEvent.BEACON_SOS || e.type == SatEvent.STORM
        val channel = if (high) CHANNEL_URGENT else CHANNEL
        nm.createNotificationChannel(
            NotificationChannel(
                channel,
                ctx.getString(if (high) R.string.sat_channel_urgent else R.string.sat_channel),
                if (high) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
        val n = NotificationCompat.Builder(app, channel)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(ctx.getString(R.string.sat_notify_title, sat.name, ctx.getString(eventLabel(e.type))))
            .setContentText(e.text)
            .setContentIntent(com.magicconch.survival.OpenRoute.pending(app, ROUTE))
            .setAutoCancel(true)
            .build()
        nm.notify(("sat" + sat.roomId + e.type).hashCode(), n)
    }

    private fun rolesKey(roomId: String) = "sat_roles_$roomId"
    private fun assignmentKey(roomId: String) = "sat_assigned_$roomId"
    private fun peerKey(roomId: String) = "sat_peer_$roomId"
    private fun seenKey(roomId: String) = "sat_seen_$roomId"
    private fun keptKey(roomId: String) = "sat_kept_$roomId"
    private fun skewKey(roomId: String) = "sat_skew_$roomId"

    companion object {
        private const val TAG = "Satellite"
        const val ROUTE = "tool/satellite"
        private const val KEY_OWNED = "sat_owned"
        private const val AUTO_BITS = SatRole.RELAY or SatRole.BEACON_WATCH or SatRole.AI_HOST
        private const val KEY_OWNER = "sat_owner"
        private const val KEY_OWNER_NAME = "sat_owner_name"
        private const val KEY_OWNER_PUB = "sat_owner_pub"
        private const val KEY_MY_ROLES = "sat_my_roles"
        private const val KEY_ANCHOR = "sat_anchor"
        private const val KEY_BACKUP_AT = "sat_backup_at"
        private const val KEY_CONFIG_AT = "sat_config_at"
        private const val KEY_ANCHOR_AT = "sat_anchor_at"
        private const val KEPT_REMEMBER = 64
        private const val MIRROR_KEY = "sat_beacon"
        private const val ALT_KEY = "satellite"
        private const val CHANNEL = "satellite"
        private const val CHANNEL_URGENT = "satellite_urgent"
        private val BACKUP_AAD = "mc-sat-backup-v1".toByteArray()
        private const val BACKUP_KEY_INFO = "mc-sat-backup-key-v1"
        const val MAX_BACKUP_BYTES = 512 * 1024
        private const val BACKUP_PACE_MS = 250L
        private const val REORDER_MS = 2 * 60_000L
        private const val COMMAND_MAX_AGE_MS = 15 * 60_000L
        /** 실시간 보기 요청에 보조 디바이스가 답하기까지 기다리는 시간. 메시가 몇 단계 거칠 수 있다. */
        private const val LIVE_ANSWER_MS = 20_000L
        private const val EDGE_STATUS_FRESH_MS = 12 * 60_000L
        private const val MIRROR_REFRESH_MS = 60_000L
        private const val MIRROR_STALE_MS = 15 * 60_000L
        private const val OBS_FRESH_MS = 60_000L
        private const val OBS_INTERVAL_MS = 30_000L
        private const val LOCATED_KEEP_MS = 10 * 60_000L
        private const val BEACON_REALERT_MS = 30 * 60_000L
        private const val STATUS_CHARGING_MS = 60_000L
        private const val STATUS_BATTERY_MS = 5 * 60_000L
        private const val STORM_CHECK_MS = 10 * 60_000L
        private const val LOOP_MS = 5_000L
        private const val MAX_LOG = 100
        private const val AI_SYSTEM =
            "당신은 재난·생존 상황을 돕는 오프라인 도우미입니다. 다른 기기에서 짧은 메시지로 온 질문에 핵심만 짧고 정확하게 답하세요. " +
                "확실하지 않으면 그렇다고 말하고, 위급하면 119 등 구조 요청을 먼저 권하세요."

        fun eventLabel(type: Int): Int = when (type) {
            SatEvent.VIBRATION -> R.string.sat_ev_vibration
            SatEvent.SOUND -> R.string.sat_ev_sound
            SatEvent.CAMERA_MOTION -> R.string.sat_ev_camera
            SatEvent.STORM -> R.string.sat_ev_storm
            SatEvent.MORSE_TEXT -> R.string.sat_ev_morse
            SatEvent.BEACON_SOS -> R.string.sat_ev_beacon_sos
            SatEvent.BEACON_NEW -> R.string.sat_ev_beacon_new
            SatEvent.LOW_BATTERY -> R.string.sat_ev_low_battery
            SatEvent.BACKUP_STORED -> R.string.sat_ev_backup
            else -> R.string.sat_ev_info
        }
    }
}

/** 기압이 3시간 동안 얼마나 떨어졌는지. 2hPa/3h 넘게 떨어지면 날씨가 나빠질 징조로 본다. */
object StormWatch {
    const val WINDOW_MS = 3 * 60 * 60 * 1000L
    const val ALERT_HPA = 2.0f

    /** [history] 는 (시각, hPa). 창 안 자료가 1시간 이상 쌓여야 판단한다. */
    fun drop(history: List<Pair<Long, Float>>, now: Long): Float? {
        val window = history.filter { now - it.first <= WINDOW_MS && it.second > 0f }
        if (window.size < 2) return null
        if (window.last().first - window.first().first < 60 * 60 * 1000L) return null
        val peak = window.maxOf { it.second }
        val latest = window.takeLast(3).map { it.second }.average().toFloat()
        return (peak - latest).coerceAtLeast(0f)
    }
}
