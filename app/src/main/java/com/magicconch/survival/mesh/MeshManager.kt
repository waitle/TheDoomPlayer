package com.magicconch.survival.mesh

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.annotation.StringRes
import com.magicconch.survival.MainActivity
import com.magicconch.survival.R
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.i18n.localized
import com.magicconch.survival.power.PowerPolicy
import com.magicconch.survival.transfer.MapSync
import com.magicconch.survival.transfer.MapNegotiation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

data class MeshStatus(
    val enabled: Boolean = false,
    val links: Int = 0,
    val relaying: Int = 0,
    /** 홈 화면 등에 그대로 보이는, 현재 언어로 만든 문제 문구. */
    val problem: String? = null,
    /** 문제의 문자열 리소스. 문구가 아니라 이 값으로 분기한다. */
    @StringRes val problemRes: Int? = null,
    val problemArg: Int = 0,
    val fingerprint: String = "",
    val nick: String = "",
    val userPub: String = "",
    val ready: Boolean = false,
    /** 사진 조각을 실을 수 있는 1M PHY 링크 수. 0이면 사진을 보낼 수 없다. */
    val fastLinks: Int = 0,
)

/** 방에서 받은 게임 신호. [body] 는 game.net.GameCodec 이 푼다. */
class GameSignal(val roomId: String, val senderPub: String, val nick: String, val body: ByteArray)

data class RoomSummary(val room: Room, val last: ChatMessage?, val unread: Int)

/** 가장자리 방송 상태. [supported] 가 false 면 이 기기는 Coded 확장 광고를 못 해 듣기만 한다. */
data class EdgeStats(
    val supported: Boolean = false,
    val rx: Boolean = false,
    val tx: Boolean = false,
    val decoded: Int = 0,
    val symbols: Int = 0,
    val pending: Int = 0,
    val backlog: Int = 0,
)

sealed class PairUi {
    data object Idle : PairUi()
    data class Hosting(val pin: String, val qrPayload: String, val expiresAt: Long) : PairUi()
    data class HostApproval(val peer: PairPeer) : PairUi()
    data class Joining(@StringRes val detailRes: Int) : PairUi()
    data class Done(val nick: String, val fingerprint: String, val roomId: String) : PairUi()
    data class Failed(@StringRes val messageRes: Int) : PairUi()
}

/**
 * 메시 메신저의 앱 측 진입점. 엔진·라우터·BLE를 한 스레드로 묶어 잠금 없이 다룬다.
 * UI는 StateFlow만 읽고, 모든 동작은 [post]로 그 스레드에 넘긴다.
 */
class MeshManager(private val app: SurvivalApp) : LinkListener, MeshEngineListener {
    private val thread = HandlerThread("mesh").apply { start() }
    private val handler = Handler(thread.looper)
    private val clock: () -> Long = System::currentTimeMillis

    private val storage = MeshSecureStore(app)
    private lateinit var engine: MeshEngine
    private lateinit var router: MeshRouter
    private lateinit var transport: BleTransport

    private val board = SituationSync(storage::loadBoard, storage::saveBoard, { engine }, clock)
    val boardRecords get() = board.records
    private var boardReady = false

    fun writeBoard(roomId: String, id: String?, category: Int, text: String, lat: Double?, lon: Double?, result: (Boolean) -> Unit) = post {
        val saved = runCatching { boardReady && board.edit(roomId, id, category, text, lat, lon, nick) }.getOrDefault(false)
        mainHandler.post { result(saved) }
    }

    private val _status = MutableStateFlow(MeshStatus())
    val status: StateFlow<MeshStatus> = _status
    private val _rooms = MutableStateFlow<List<RoomSummary>>(emptyList())
    val rooms: StateFlow<List<RoomSummary>> = _rooms
    /** 보조 디바이스 연결로만 맺은 1:1 방. [rooms](친구·대화 목록)에는 들어가지 않는다. */
    private val _deviceRooms = MutableStateFlow<List<Room>>(emptyList())
    val deviceRooms: StateFlow<List<Room>> = _deviceRooms

    /** 친구 방과 보조 디바이스 방을 함께 찾는다. */
    fun anyRoom(id: String): Room? = _rooms.value.firstOrNull { it.room.id == id }?.room ?: _deviceRooms.value.firstOrNull { it.id == id }

    /** 지금 하는 페어링이 친구 추가가 아니라 보조 디바이스 연결인가. 맺은 방을 친구 목록에서 뺀다. */
    @Volatile private var pairDevice = false
    private val _messages = MutableStateFlow<Map<String, List<ChatMessage>>>(emptyMap())
    val messages: StateFlow<Map<String, List<ChatMessage>>> = _messages
    private val _pair = MutableStateFlow<PairUi>(PairUi.Idle)
    val pair: StateFlow<PairUi> = _pair
    private val _radioPower = MutableStateFlow(BleTransport.Power.NORMAL)
    /** 지금 무선에 적용 중인 전력 단계. 앱 최적화 화면이 스캔·광고 모드를 보여 줄 때 쓴다. */
    val radioPower: StateFlow<BleTransport.Power> = _radioPower

    private class LinkInfo(val initiatedByMe: Boolean) {
        var ephemeral: String? = null
        var pairingOpen = false
        var greeted = false
        val challenge = MeshCrypto.random(16)
        var peerChallenge: ByteArray? = null
        var proofRead = false
        var provenRoomId: String? = null
        var maps = MapNegotiation()
        var signal: Int? = null
        var signalAt = 0L
        val relayedTo = mutableMapOf<String, Long>()
        var helloSent = false
        var lastHeard = 0L
    }

    private val links = LinkedHashMap<String, LinkInfo>()
    private val _network = MutableStateFlow(NetworkSnapshot())
    internal val network: StateFlow<NetworkSnapshot> = _network

    override fun onLinkRssi(linkId: String, dbm: Int) {
        val info = links[linkId] ?: return
        info.signal = dbm
        info.signalAt = clock()
        publishNetwork()
    }

    private fun publishNetwork() {
        val now = clock()
        val direct = links.filterValues { it.greeted }
        _network.value = NetworkSnapshot(direct.map { (id, link) ->
            val room = link.provenRoomId?.let(engine::room)
            val dbm = link.signal?.takeIf { now - link.signalAt in 0..30_000L } ?: transport.scanSignal(link.ephemeral)
            NetworkPeer(room?.id, room?.displayName, dbm, transport.isFastLink(id), link.lastHeard)
        }, direct.map { (_, link) -> direct.keys.map { link.relayedTo[it] ?: 0L } })
    }

    private lateinit var edge: EdgeHub
    private var edgeRx = false
    private var edgeTx = false
    private var edgeRelay = false
    private var satelliteBoost = false
    private val _edge = MutableStateFlow(EdgeStats())
    val edgeStats: StateFlow<EdgeStats> = _edge
    private val unread = HashMap<String, Int>()
    private var activeRoom: String? = null
    private var uiUsers = 0
    private var radioOn = false
    private var problemRes: Int? = null
    private var problemArg = 0
    private var ephemeral = MeshCrypto.random(LinkFrame.EPHEMERAL_SIZE)

    private var invite: PairingInvite? = null
    private var hostSession: PairingHostSession? = null
    private var hostLink: String? = null
    private var guestSecret: String? = null
    private var guestSession: PairingGuestSession? = null
    private var guestLink: String? = null
    private val triedLinks = HashSet<String>()
    private var guestAttempts = 0
    private var relaySavePending = false

    private val nick: String get() = app.prefs.getString(KEY_NICK) ?: defaultNick()

    private fun post(block: () -> Unit) {
        handler.post {
            // 한 메시지의 오류로 메시 스레드 전체가 죽어 앱이 종료되면 안 된다.
            runCatching(block).onFailure { android.util.Log.e(TAG, "mesh operation failed", it) }
        }
    }

    init {
        // 절전이 켜지거나 꺼지면 돌고 있는 스캔·광고에 바로 반영한다.
        app.appScope.launch { app.power.active.drop(1).collect { post { if (radioOn) transport.setPower(powerMode()) } } }
    }

    /** 스마트폰에 설정된 기기 이름. 기기 이름이 비어 있으면 "사용자-지문" 꼴로 만든다. */
    private fun defaultNick(): String = com.magicconch.survival.walkie.DeviceName.get(app).ifEmpty {
        app.localized().getString(R.string.ms_default_nick, if (::engine.isInitialized) engine.identity.fingerprint.take(4) else "")
    }

    // ---------- UI에서 호출 ----------

    fun setEnabled(enabled: Boolean) {
        if (enabled) MeshService.start(app) else MeshService.stop(app)
        // 권한 없이 켜져 있던 무선은 서비스를 다시 시작해도 이미 켜진 것으로 보고 넘어간다. 권한을 받았으면 바로 다시 건다.
        if (enabled) post { if (radioOn && problemRes == R.string.ms_bt_permission) transport.retry() }
    }

    /** 서비스에서만 호출한다. */
    fun startRadio() = post {
        if (radioOn || !::engine.isInitialized) return@post
        radioOn = true
        ephemeral = MeshCrypto.random(LinkFrame.EPHEMERAL_SIZE)
        transport.start(ephemeral, pairingOpenNow(), powerMode())
        publishStatus()
    }

    /** 서비스에서만 호출한다. */
    fun stopRadio() = post {
        if (!radioOn) return@post
        radioOn = false
        app.transfer.stopAutomatic()
        handler.removeCallbacks(boardSync)
        transport.stop()
        links.clear()
        saveRelayNow()
        publishStatus()
    }

    fun setUiActive(active: Boolean) = post {
        // 화면 전환 때 새 화면이 먼저 시작되고 옛 화면이 나중에 끝나므로 수를 센다.
        uiUsers = (uiUsers + if (active) 1 else -1).coerceAtLeast(0)
        if (radioOn) {
            transport.setPower(powerMode())
            if (active) publishNetwork()
        }
    }

    fun setActiveRoom(roomId: String?) = post {
        activeRoom = roomId
        if (roomId != null) {
            unread.remove(roomId)
            publishRooms()
        }
    }

    /** 그 방을 떠날 때만 지운다. 이미 다른 방이 열렸다면 그대로 둔다. */
    fun clearActiveRoom(roomId: String) = post {
        if (activeRoom == roomId) activeRoom = null
    }

    fun setNick(value: String) = post {
        app.prefs.putString(KEY_NICK, sanitizeNick(value))
        publishStatus()
    }

    fun sendText(roomId: String, text: String) = post { engine.sendText(roomId, text) }

    internal fun sendFamilyPlan(roomId: String, plan: FamilyBundle, result: (Boolean) -> Unit) =
        queueAttachment(result) { engine.sendFamilyPlan(roomId, plan) }

    internal fun confirmFamilySave(roomId: String, planId: String) = post { engine.confirmFamilySave(roomId, planId) }

    /** Keep acoustic link access on the same thread as BLE and the relay store. */
    suspend fun acousticPacket(messageId: String): ByteArray? = kotlinx.coroutines.suspendCancellableCoroutine { reply ->
        handler.post {
            if (reply.isActive) reply.resumeWith(runCatching {
                if (::router.isInitialized) router.exportRoomPacket(messageId) else null
            })
        }
    }

    suspend fun receiveAcousticPacket(bytes: ByteArray): Boolean = kotlinx.coroutines.suspendCancellableCoroutine { reply ->
        handler.post {
            if (reply.isActive) reply.resumeWith(runCatching {
                val packet = MeshPacket.decode(bytes)
                ::router.isInitialized && packet != null && packet.type == MeshPacket.TYPE_ROOM &&
                    packet.ttl in 1..packet.ttlCap && router.inject(packet)
            })
        }
    }
    internal fun sendLocation(roomId: String, lat: Double, lon: Double, stamp: LocationStamp? = null) =
        post { engine.sendLocation(roomId, lat, lon, stamp?.wireText().orEmpty()) }
    fun sendPlace(roomId: String, name: String, type: String, lat: Double, lon: Double, onQueued: ((Boolean) -> Unit)? = null) =
        queueAttachment(onQueued) { engine.sendPlace(roomId, name, type, lat, lon) }

    fun sendRoute(roomId: String, name: String, points: List<Pair<Double, Double>>, onQueued: ((Boolean) -> Unit)? = null) =
        queueAttachment(onQueued) { engine.sendRoute(roomId, name, points) }

    private fun queueAttachment(onQueued: ((Boolean) -> Unit)?, send: () -> ChatMessage?) = post {
        val queued = if (onQueued == null) send() != null else runCatching { send() != null }.getOrDefault(false)
        if (onQueued != null) mainHandler.post { onQueued(queued) }
    }
    /**
     * 사진을 조각으로 보낸다. 지금 1M PHY(Coded가 아닌) 링크가 하나도 없으면 보내지 않는다.
     * 결과는 메인 스레드에서 [onResult]로 알린다.
     */
    fun sendPhoto(roomId: String, caption: String, image: ByteArray, format: Int, onResult: (Boolean) -> Unit) = post {
        val sent = fastLinkCount() > 0 && engine.sendPhoto(roomId, caption, image, format) != null
        mainHandler.post { onResult(sent) }
    }

    /** 음성 메모를 사진과 같은 조건(1M PHY 링크가 있을 때)으로 보낸다. */
    fun sendVoice(roomId: String, caption: String, audio: ByteArray, onResult: (Boolean) -> Unit) = post {
        val sent = fastLinkCount() > 0 && engine.sendVoice(roomId, caption, audio) != null
        mainHandler.post { onResult(sent) }
    }

    private val mainHandler = Handler(android.os.Looper.getMainLooper())

    /** 1M PHY 로 맺어진 상대 기기들을 메인 스레드로 넘긴다(실시간 보기). */
    fun fastDevices(onResult: (List<android.bluetooth.BluetoothDevice>) -> Unit) = post {
        val d = if (::transport.isInitialized) transport.fastDevices() else emptyList()
        mainHandler.post { onResult(d) }
    }

    /** 실시간 보기 동안 연결 간격을 줄인다. */
    fun setFastInterval(on: Boolean) = post { if (::transport.isInitialized) transport.setFastInterval(on) }

    private fun fastLinkCount(): Int =
        if (::transport.isInitialized) links.entries.count { (id, info) -> info.greeted && transport.isFastLink(id) } else 0
    fun sendSos(text: String, lat: Double?, lon: Double?) = post { engine.sendSos(text, lat, lon) }
    fun sendRangingSignal(roomId: String, body: ByteArray) = post { engine.sendRangingSignal(roomId, body) }

    /** 게임 신호 보내기. 받은 신호는 [gameSignals] 로 흘러 들어온다. */
    fun sendGameSignal(roomId: String, body: ByteArray) = post { engine.sendGameSignal(roomId, body) }

    internal fun attestPackManifest(id: String): String? =
        if (::engine.isInitialized) com.magicconch.survival.transfer.PackAttestation.sign(engine.identity, id) else null

    /** 내 신원 비밀에서 용도별 키를 만든다. 신원을 아직 못 불러왔으면 null. 신원 키 자체는 밖으로 내지 않는다. */
    fun deriveKey(label: String): ByteArray? =
        if (::engine.isInitialized) MeshCrypto.hkdf(engine.identity.seed, label.toByteArray()) else null

    /** 위성 제어·보고를 1:1 방으로 보낸다. */
    fun sendSatellite(roomId: String, body: ByteArray, ttl: Int = MeshEngine.SATELLITE_TTL, ephemeral: Boolean = false) = post {
        if (::engine.isInitialized) {
            val sent = engine.sendSatellite(roomId, body, ttl, ephemeral)
            if (!sent) android.util.Log.d("ConchLink", "satellite packet not queued")
        }
    }

    /**
     * 위성 역할에 맞춰 무선을 조정한다.
     * @param boost 충전 중인 위성이 늘 높은 전력으로 스캔·광고한다(절전보다 앞선다).
     * @param rx 가장자리 방송 심볼을 듣는다.
     * @param tx 내가 만든 패킷을 방송 심볼로도 뿌린다.
     * @param relay 지나가는 패킷도 방송 심볼로 다시 뿌린다.
     */
    fun setSatelliteRadio(boost: Boolean, rx: Boolean, tx: Boolean, relay: Boolean) = post {
        satelliteBoost = boost
        edgeRx = rx
        edgeTx = tx
        edgeRelay = relay
        if (::transport.isInitialized) {
            transport.setEdgeRx(rx)
            if (!tx && !relay) transport.clearEdgeQueue()
            if (radioOn) transport.setPower(powerMode())
        }
        publishEdge()
    }

    private fun edgeCast(packet: MeshPacket, own: Boolean) {
        if (packet.type == MeshPacket.TYPE_CARRIER) return // Only the router allocates carrier copies.
        if (!radioOn || !::edge.isInitialized || !EdgeWire.eligible(packet)) return
        // 레이더·게임 신호는 자주 오가고 가까운 사람끼리라 내 것만 뿌린다.
        if (!own && packet.isEphemeral) return
        // 연결로 보낼 때와 같은 남은 홉 수를 알린다. 중계는 받은 것보다 하나 줄이고, 다 쓴 패킷은 뿌리지 않는다.
        val ttl = if (own) packet.ttl.coerceIn(1, packet.ttlCap) else packet.ttl.coerceAtMost(packet.ttlCap) - 1
        if (ttl <= 0) return
        val k = Rlnc.blocks(EdgeWire.canonical(packet), EdgeWire.BLOCK)
        val count = if (own) k * 2 + 2 else k + 2
        edge.symbolsFor(packet, count, systematic = own, ttl = ttl).forEach(transport::queueEdge)
        publishEdge()
    }

    override fun onEdgeSymbol(data: ByteArray) {
        post {
            if (!::edge.isInitialized || !edgeRx) return@post
            val share = edge.receive(data)
            // 새로 얻은 심볼은 연결된 이웃(내 위성·주인)과 나눠, 서로 놓친 조각을 메운다. 한 홉만 간다.
            if (share != null && edgeToken(EDGE_SHARE_KEY)) links.entries.filter { it.value.greeted }.forEach { transport.send(it.key, LinkFrame.edge(share)) }
            publishEdge()
        }
    }

    private class EdgeBucket(var tokens: Double, var at: Long)
    private val edgeBuckets = HashMap<String, EdgeBucket>()

    /** 심볼 하나마다 소거 연산을 하므로, 링크마다·내가 나누는 양에 초당 한도를 둔다. */
    private fun edgeToken(key: String): Boolean {
        val now = clock()
        if (edgeBuckets.size > 64) edgeBuckets.keys.retainAll(links.keys + EDGE_SHARE_KEY)
        val b = edgeBuckets.getOrPut(key) { EdgeBucket(EDGE_BURST, now) }
        b.tokens = (b.tokens + (now - b.at).coerceAtLeast(0) / 1000.0 * EDGE_PER_SECOND).coerceAtMost(EDGE_BURST)
        b.at = now
        if (b.tokens < 1.0) return false
        b.tokens -= 1.0
        return true
    }

    private fun publishEdge() {
        if (!::edge.isInitialized || !::transport.isInitialized) return
        _edge.value = EdgeStats(
            supported = transport.edgeSupported, rx = edgeRx, tx = edgeTx || edgeRelay,
            decoded = edge.decodedCount, symbols = edge.symbolCount, pending = edge.activeCount, backlog = transport.edgeBacklog,
        )
    }

    private val _gameSignals = kotlinx.coroutines.flow.MutableSharedFlow<GameSignal>(extraBufferCapacity = 64, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
    val gameSignals: kotlinx.coroutines.flow.SharedFlow<GameSignal> = _gameSignals
    /** 이 기기에서만 메시지 하나를 지운다. 상대에게는 아무것도 보내지 않는다. */
    fun deleteMessage(roomId: String, messageId: String) = post { engine.deleteMessage(roomId, messageId) }
    fun deleteRoom(roomId: String) = post {
        engine.room(roomId)?.let { app.transfer.approveMaps(it, false) }
        engine.deleteRoom(roomId)
        unread.remove(roomId)
        publishAllMessages()
        publishRooms()
    }

    /** 친구 별명·메모·즐겨찾기. 이 기기에만 저장한다. */
    fun updateFriend(roomId: String, alias: String?, memo: String, favorite: Boolean) =
        post { engine.updateFriend(roomId, alias, memo, favorite) }

    fun createGroup(name: String) = post { engine.createGroup(name) }
    fun joinPublic(name: String) = post { engine.joinPublic(name) }
    fun addMember(groupId: String, contactRoomId: String) = post { engine.addMember(groupId, contactRoomId) }
    fun removeMember(groupId: String, memberPub: String) = post { engine.removeMember(groupId, memberPub) }

    // ---------- 페어링 ----------

    /** 페어링 화면이 친구 추가로 열렸는지, 보조 디바이스 연결로 열렸는지 알린다. */
    fun setPairPurpose(device: Boolean) = post { pairDevice = device }

    fun startInvite() = post {
        resetPairing()
        val created = PairingInvite.create(clock)
        invite = created
        _pair.value = PairUi.Hosting(created.pin, PairCodes.qrPayload(created.qrSecret), created.expiresAt)
        refreshPairingFlag()
        handler.postDelayed(inviteExpiry, PairingInvite.LIFETIME_MS)
    }

    fun approvePeer() = post { hostLink?.let { link -> hostSession?.approve()?.let { processPair(link, it) } } }
    fun rejectPeer() = post { hostLink?.let { link -> hostSession?.reject()?.let { processPair(link, it) } } }

    fun joinWithCode(code: String) = post {
        val trimmed = code.trim()
        val secret = when {
            PairCodes.isPin(trimmed) -> trimmed
            else -> PairCodes.parseQrPayload(trimmed)
        }
        if (secret == null) {
            _pair.value = PairUi.Failed(R.string.ms_pair_bad_format)
            return@post
        }
        resetPairing()
        guestSecret = secret
        _pair.value = PairUi.Joining(R.string.ms_pair_searching)
        if (radioOn) transport.setJoining(true)
        handler.postDelayed(joinTimeout, JOIN_TIMEOUT_MS)
        tryNextHost()
    }

    fun cancelPairing() = post {
        guestLink?.let { link -> guestSession?.cancel()?.firstOrNull()?.let { if (it is PairOut.Send) sendPair(link, it.payload) } }
        resetPairing()
        _pair.value = PairUi.Idle
    }

    private val inviteExpiry = Runnable {
        post {
            if (invite != null && _pair.value !is PairUi.Done) {
                resetPairing()
                _pair.value = PairUi.Failed(R.string.ms_pair_invite_expired)
            }
        }
    }

    private val joinTimeout = Runnable {
        post {
            if (guestSecret != null) {
                resetPairing()
                _pair.value = PairUi.Failed(R.string.ms_pair_connect_failed)
            }
        }
    }

    private val sessionTimeout = Runnable {
        post {
            hostSession?.let {
                hostSession = null
                hostLink = null
                afterHostSessionEnded()
            }
            guestLink?.let {
                guestSession = null
                guestLink = null
                tryNextHost()
            }
        }
    }

    private fun resetPairing() {
        handler.removeCallbacks(inviteExpiry)
        handler.removeCallbacks(joinTimeout)
        handler.removeCallbacks(sessionTimeout)
        invite = null
        hostSession = null
        hostLink = null
        guestSecret = null
        guestSession = null
        guestLink = null
        triedLinks.clear()
        guestAttempts = 0
        if (radioOn) transport.setJoining(false)
        refreshPairingFlag()
    }

    private fun pairingOpenNow(): Boolean = invite?.isOpen == true

    private fun refreshPairingFlag() {
        if (!radioOn) return
        transport.updateAdvertisement(ephemeral, pairingOpenNow())
        links.keys.toList().forEach(::sendHello)
    }

    private fun tryNextHost() {
        val secret = guestSecret ?: return
        if (guestSession != null) return
        val next = nextHost()
        if (next == null) {
            _pair.value = PairUi.Joining(R.string.ms_pair_searching)
            return
        }
        // 초대 기기로 가장한 상대가 주소를 바꿔 가며 PIN을 맞혀 보지 못하게, 코드를 노출한 시도를 입력 한 번당 제한한다.
        if (PairCodes.isPin(secret) && guestAttempts >= PairingInvite.MAX_ATTEMPTS) {
            resetPairing()
            _pair.value = PairUi.Failed(R.string.ms_pair_no_match)
            return
        }
        triedLinks += next
        guestLink = next
        guestSession = PairingGuestSession(secret, engine.identity, nick)
        _pair.value = PairUi.Joining(R.string.ms_pair_checking)
        restartSessionTimer()
        processPair(next, guestSession!!.start())
    }

    private fun nextHost(): String? =
        links.entries.firstOrNull { (id, info) -> info.greeted && info.pairingOpen && id !in triedLinks }?.key

    private fun restartSessionTimer() {
        handler.removeCallbacks(sessionTimeout)
        handler.postDelayed(sessionTimeout, SESSION_TIMEOUT_MS)
    }

    private fun onPairFrame(linkId: String, payload: ByteArray) {
        if (linkId == guestLink) {
            guestSession?.let {
                restartSessionTimer()
                val usedBefore = it.codeUsed
                val out = it.onMessage(payload)
                if (it.codeUsed && !usedBefore) guestAttempts++
                processPair(linkId, out)
            }
            return
        }
        // 중단 메시지에는 답하지 않는다. 답하면 초대 중이 아닌 두 기기가 서로 끝없이 주고받는다.
        val refusable = !isPairAbort(payload)
        val currentInvite = invite
        if (currentInvite == null) {
            if (refusable) sendPair(linkId, pairBusyMessage())
            return
        }
        val current = hostSession
        if (current != null && hostLink != linkId) {
            if (refusable) sendPair(linkId, pairBusyMessage())
            return
        }
        val session = current ?: PairingHostSession(currentInvite, engine.identity, nick).also {
            hostSession = it
            hostLink = linkId
        }
        restartSessionTimer()
        processPair(linkId, session.onMessage(payload))
    }

    private fun processPair(linkId: String, out: List<PairOut>) {
        out.forEach { step ->
            when (step) {
                is PairOut.Send -> sendPair(linkId, step.payload)
                is PairOut.AwaitApproval -> {
                    handler.removeCallbacks(sessionTimeout)
                    _pair.value = PairUi.HostApproval(step.peer)
                }
                is PairOut.Done -> {
                    val room = engine.addContact(step.result, device = pairDevice)
                    resetPairing()
                    _pair.value = PairUi.Done(room.name, step.result.peer.fingerprint, room.id)
                }
                is PairOut.Failed -> onPairFailed(linkId, step.reason)
            }
        }
    }

    private fun onPairFailed(linkId: String, reason: PairFailure) {
        handler.removeCallbacks(sessionTimeout)
        if (linkId == guestLink) {
            guestSession = null
            guestLink = null
            when (reason) {
                PairFailure.REJECTED -> {
                    resetPairing()
                    _pair.value = PairUi.Failed(R.string.ms_pair_rejected)
                }
                PairFailure.BUSY -> {
                    // 코드를 쓰기 전에 거절당했으므로 시도로 세지 않고 잠시 뒤 다시 시도한다.
                    _pair.value = PairUi.Joining(R.string.ms_pair_busy)
                    handler.postDelayed({
                        post {
                            triedLinks.remove(linkId)
                            tryNextHost()
                        }
                    }, BUSY_RETRY_MS)
                }
                PairFailure.WRONG_CODE -> if (nextHost() == null) {
                    resetPairing()
                    _pair.value = PairUi.Failed(R.string.ms_pair_wrong_code)
                } else {
                    tryNextHost() // 근처의 다른 초대일 수 있다.
                }
                else -> tryNextHost()
            }
            return
        }
        hostSession = null
        hostLink = null
        if (reason == PairFailure.REJECTED && _pair.value is PairUi.HostApproval) {
            // 사용자가 거절했으면 다른 사람이 코드를 쓸 수 없도록 초대를 닫는다.
            resetPairing()
            _pair.value = PairUi.Idle
            return
        }
        afterHostSessionEnded()
    }

    private fun afterHostSessionEnded() {
        val current = invite ?: return
        if (current.isOpen) {
            _pair.value = PairUi.Hosting(current.pin, PairCodes.qrPayload(current.qrSecret), current.expiresAt)
        } else {
            resetPairing()
            _pair.value = PairUi.Failed(R.string.ms_pair_too_many)
        }
    }

    private fun sendPair(linkId: String, payload: ByteArray) {
        transport.send(linkId, LinkFrame.pair(payload))
    }

    // ---------- 링크 이벤트 ----------

    override fun onLinkUp(linkId: String, initiatedByMe: Boolean) {
        val info = LinkInfo(initiatedByMe)
        info.lastHeard = clock()
        links[linkId] = info
        // 연결만 하고 인사하지 않는 기기가 링크 자리를 차지하지 못하게 한다.
        handler.postDelayed({
            post { if (links[linkId] === info && !info.greeted) transport.disconnect(linkId) }
        }, HELLO_TIMEOUT_MS)
        // 알림 구독 경쟁을 피하려고 건 쪽이 먼저 인사하고, 받은 쪽은 인사를 받고 답한다.
        if (initiatedByMe) sendHello(linkId)
        publishStatus()
    }

    override fun onLinkDown(linkId: String) {
        links.remove(linkId)
        links.values.forEach { it.relayedTo.remove(linkId) }
        router.linkDown(linkId)
        triedLinks.remove(linkId)
        if (linkId == hostLink) {
            hostSession = null
            hostLink = null
            handler.removeCallbacks(sessionTimeout)
            afterHostSessionEnded()
        }
        if (linkId == guestLink) {
            guestSession = null
            guestLink = null
            handler.removeCallbacks(sessionTimeout)
            tryNextHost()
        }
        publishStatus()
    }

    override fun onFrame(linkId: String, frame: ByteArray) {
        post {
            if (frame.isEmpty()) return@post
            val sender = links[linkId] ?: return@post
            sender.lastHeard = clock()
            val reader = ByteReader(frame)
            when (val type = reader.u8()) {
                LinkFrame.HELLO -> onHello(linkId, reader)
                LinkFrame.AUTH -> onLinkProof(linkId, sender, reader)
                LinkFrame.MAP_SYNC -> {
                    val room = sender.provenRoomId?.let(engine::room) ?: return@post
                    val challenge = sender.peerChallenge ?: return@post
                    val round = when (reader.remaining) {
                        32 -> 0
                        36 -> reader.u32()
                        else -> return@post
                    }
                    if (!MapSync.verified(room, sender.challenge, challenge, reader.rest(), round)) return@post
                    sender.maps.accept(round)
                    negotiateMaps(linkId, sender, room)
                }
                LinkFrame.PAIR -> onPairFrame(linkId, reader.rest())
                LinkFrame.PACKET, LinkFrame.INV, LinkFrame.WANT -> router.onFrame(linkId, type, reader)
                LinkFrame.EDGE -> if (edgeRx && sender.greeted && edgeToken(linkId)) {
                    edge.receive(reader.rest())
                    publishEdge()
                }
            }
            publishStatus()
        }
    }

    override fun onLinkPhyChanged(linkId: String) {
        post {
            // 1M이 된 링크에는 쌓아 둔 사진 조각 목록을 다시 건넨다.
            if (::router.isInitialized && links[linkId]?.greeted == true) router.refreshLink(linkId)
            publishStatus()
        }
    }

    override fun onRadioStatus(@StringRes problem: Int?, code: Int) {
        this.problemRes = problem
        this.problemArg = code
        publishStatus()
    }

    private fun sendHello(linkId: String) {
        val info = links[linkId] ?: return
        info.helloSent = true
        val flags = if (pairingOpenNow()) LinkFrame.FLAG_PAIRING else 0
        transport.send(linkId, LinkFrame.hello(ephemeral, flags, info.challenge))
    }

    private fun onHello(linkId: String, reader: ByteReader) {
        val info = links[linkId] ?: return
        val peer = try {
            reader.bytes(LinkFrame.EPHEMERAL_SIZE).hex()
        } catch (_: WireException) {
            transport.disconnect(linkId)
            return
        }
        val flags = try {
            reader.u8()
        } catch (_: WireException) {
            0
        }
        info.ephemeral = peer
        info.pairingOpen = flags and LinkFrame.FLAG_PAIRING != 0
        // 양쪽이 동시에 연결해 링크가 둘이 되면, 임시 ID가 작은 쪽이 건 링크만 남긴다.
        val duplicate = links.entries.firstOrNull { (id, other) -> id != linkId && other.ephemeral == peer }
        if (duplicate != null) {
            val keepClient = ephemeral.hex() < peer
            val closeThis = info.initiatedByMe != keepClient
            transport.disconnect(if (closeThis) linkId else duplicate.key)
            if (closeThis) return
        }
        if (!info.helloSent) sendHello(linkId)
        if (!info.greeted && reader.remaining == 16) {
            val theirs = reader.bytes(16)
            info.peerChallenge = theirs
            val transcript = proofInput(info.challenge, theirs)
            val peers = engine.contacts().take(64)
            val proof = ByteWriter().u8(LinkFrame.AUTH).u8(peers.size)
            peers.forEach { proof.bytes(linkTag(it, transcript)) }
            transport.send(linkId, proof.toByteArray())
        }
        if (!info.greeted) {
            info.greeted = true
            router.linkUp(linkId)
            scheduleBoardSync()
        }
        if (guestSecret != null) tryNextHost()
    }

    private fun proofInput(sender: ByteArray, receiver: ByteArray) =
        "mc-link-proof-v1".toByteArray() + sender + receiver

    private fun linkTag(room: Room, transcript: ByteArray) = DirectChain.mac(
        MeshCrypto.hkdf(room.key, "mc-link-proof-key-v1".toByteArray()), transcript,
    ).copyOf(16)

    private fun onLinkProof(linkId: String, info: LinkInfo, reader: ByteReader) {
        val peer = info.peerChallenge ?: return
        if (info.proofRead || reader.remaining < 1 || peer.contentEquals(info.challenge)) return
        info.proofRead = true
        val count = reader.u8()
        if (count !in 1..64 || reader.remaining != count * 16) return
        val tags = List(count) { reader.bytes(16) }
        val transcript = proofInput(peer, info.challenge)
        val match = engine.contacts().take(64).firstOrNull { room ->
            val expected = linkTag(room, transcript)
            tags.any { java.security.MessageDigest.isEqual(expected, it) }
        }
        info.provenRoomId = match?.id
        android.util.Log.i("ConchLink", "peer proof matched=${match != null}")
        publishNetwork()
        if (match != null && (match.id == app.prefs.getString("sat_owner") || match.id in app.prefs.getSet("sat_owned"))) {
            mainHandler.post { app.satellite.peerConnected(match.id, match.peerPub) }
        }
        if (match != null) negotiateMaps(linkId, info, match)
    }

    fun offerMaps(roomId: String) = post {
        if (!radioOn) return@post
        val room = engine.room(roomId) ?: return@post
        links.filterValues { it.provenRoomId == roomId }.forEach { (id, info) ->
            info.maps = info.maps.rearm()
            negotiateMaps(id, info, room)
        }
    }

    internal fun pauseMaps(roomId: String) = post {
        links.values.filter { it.provenRoomId == roomId }.forEach { it.maps.stop() }
    }

    private fun negotiateMaps(linkId: String, info: LinkInfo, room: Room) {
        val peer = info.peerChallenge ?: return
        val maps = info.maps
        if (!radioOn || !maps.waiting || !app.transfer.canSync(room)) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (maps.shouldOffer(now)) {
            val tag = MapSync.proof(room, info.challenge, peer, maps.round)
            val offer = ByteWriter().u8(LinkFrame.MAP_SYNC)
            if (maps.round > 0) offer.u32(maps.round)
            if (transport.send(linkId, offer.bytes(tag).toByteArray())) maps.offered(now)
        }
        if (maps.ready) {
            val host = engine.identity.publicHex < (room.peerPub ?: return)
            val code = MapSync.code(room, info.challenge, peer, host, maps.round)
            val started = app.transfer.syncMaps(room, code, host) { retryable, success ->
                post {
                    if (links[linkId] !== info || info.maps !== maps) return@post
                    maps.finish(retryable, success)
                    if (maps.waiting) {
                        app.transfer.awaitMapReconnect(room.id)
                        android.util.Log.i("MapSync", "Retry pending, attempt ${maps.round}")
                        handler.postDelayed({
                            if (links[linkId] === info) engine.room(room.id)?.let { negotiateMaps(linkId, info, it) }
                        }, 4_000L)
                    }
                }
            }
            if (started) maps.started()
        }
    }

    // ---------- 엔진 이벤트 ----------

    override fun onBoard(room: Room, peer: String, bytes: ByteArray) {
        if (boardReady) board.receive(room, peer, bytes)
    }

    private val boardSync = Runnable { post { scheduleBoardSync() } }

    private fun scheduleBoardSync() {
        if (!boardReady || !radioOn || links.values.none { it.greeted }) return
        handler.removeCallbacks(boardSync)
        val wait = board.announce()
        if (wait > 0) handler.postDelayed(boardSync, wait)
    }

    override fun onRoomsChanged() {
        if (boardReady) board.prune()
        publishAllMessages()
        publishRooms()
    }

    override fun onMessagesChanged(roomId: String) {
        _messages.value = _messages.value + (roomId to engine.messages(roomId))
        publishRooms()
    }

    override fun onIncoming(room: Room, message: ChatMessage) {
        if (room.id != activeRoom) unread[room.id] = (unread[room.id] ?: 0) + 1
        publishRooms()
        if (room.id != activeRoom && !room.device) notifyMessage(room, message)
    }

    override fun onRangingSignal(room: Room, timestamp: Long, body: ByteArray) {
        mainHandler.post { app.radar.onSignal(room.id, room.displayName, timestamp, body) }
    }

    override fun onGameSignal(room: Room, senderPub: String, nick: String, body: ByteArray) {
        _gameSignals.tryEmit(GameSignal(room.id, senderPub, nick, body))
    }

    override fun onSatellite(room: Room, timestamp: Long, body: ByteArray) {
        val peer = room.peerPub ?: return
        // 위성을 쓰지 않는 기기라면 친구가 보낸 위성 메시지만으로 위성 기능(센서 스레드 등)을 깨우지 않는다.
        val prefs = app.prefs
        if (prefs.getString("sat_owner").isNullOrEmpty() && room.id !in prefs.getSet("sat_owned")) return
        mainHandler.post { app.satellite.onMessage(room.id, peer, room.displayName, timestamp, body) }
    }

    private fun publishAllMessages() {
        _messages.value = engine.roomList().associate { it.id to engine.messages(it.id) }
    }

    private fun publishRooms() {
        val (devices, visible) = engine.roomList().partition { it.device }
        _deviceRooms.value = devices.sortedBy { it.displayName }
        _rooms.value = visible
            .map { RoomSummary(it, engine.lastMessage(it.id), unread[it.id] ?: 0) }
            .sortedWith(compareByDescending<RoomSummary> { it.room.kind == RoomKind.SOS }.thenByDescending { it.room.isBuiltIn }.thenBy { it.room.displayName })
    }

    private fun publishStatus(ready: Boolean = _status.value.ready) {
        val identity = if (::engine.isInitialized) engine.identity else null
        if (identity != null && (_network.subscriptionCount.value > 0 || links.isEmpty() ||
                _network.value.peers.size != links.size)) publishNetwork()
        _status.value = _status.value.copy(
            enabled = radioOn,
            links = links.values.count { it.greeted },
            relaying = if (::router.isInitialized) router.storedCount else 0,
            // 받는 프레임마다 불리므로, 문제가 있을 때만 번역용 컨텍스트를 만든다.
            problem = problemRes?.let {
                val ctx = app.localized()
                if (it == R.string.ms_scan_failed) ctx.getString(it, problemArg) else ctx.getString(it)
            },
            problemRes = problemRes,
            problemArg = problemArg,
            fingerprint = identity?.fingerprint.orEmpty(),
            userPub = identity?.publicHex.orEmpty(),
            nick = if (identity == null) "" else nick,
            ready = ready,
            fastLinks = fastLinkCount(),
        )
    }

    private fun powerMode(): BleTransport.Power = when {
        // 충전 중인 위성은 중계가 본업이라 절전 설정보다 앞선다.
        satelliteBoost -> BleTransport.Power.HIGH
        app.power.isActive -> BleTransport.Power.LOW
        uiUsers > 0 -> BleTransport.Power.HIGH
        else -> BleTransport.Power.NORMAL
    }.also { _radioPower.value = it }

    // ---------- 유지 관리 ----------

    /**
     * 상대가 앱을 끄거나 멀어져도 BLE 연결은 한동안 살아 있는 것처럼 보이므로 신호로 확인한다.
     * 인사를 받으면 답하지 않아 왕복이 늘지 않고, 양쪽이 각자 보내므로 한쪽만 끊겨도 알 수 있다.
     */
    private var lastKeepalive = clock()
    private val keepalive = object : Runnable {
        override fun run() {
            post {
                if (radioOn) {
                    val now = clock()
                    // 기기가 잠들어 타이머가 밀렸다면 그동안 못 들은 것을 상대 탓으로 보지 않는다.
                    val saver = app.power.isActive
                    if (now - lastKeepalive > PowerPolicy.meshKeepaliveMs(saver) * 2) links.values.forEach { it.lastHeard = now }
                    lastKeepalive = now
                    links.entries.toList().forEach { (id, info) ->
                        when {
                            now - info.lastHeard > PowerPolicy.meshLinkSilenceMs(saver) -> {
                                transport.disconnect(id)
                            }
                            info.greeted -> {
                                sendHello(id)
                                info.provenRoomId?.let(engine::room)?.let { negotiateMaps(id, info, it) }
                            }
                        }
                    }
                    publishStatus()
                }
            }
            handler.postDelayed(this, PowerPolicy.meshKeepaliveMs(app.power.isActive))
        }
    }

    private val maintenance = object : Runnable {
        override fun run() {
            post {
                router.tick()
                if (boardReady) {
                    board.prune()
                    scheduleBoardSync()
                }
                if (radioOn) {
                    val now = clock()
                    if (now - lastRotation >= EPHEMERAL_ROTATION_MS) {
                        lastRotation = now
                        ephemeral = MeshCrypto.random(LinkFrame.EPHEMERAL_SIZE)
                        transport.updateAdvertisement(ephemeral, pairingOpenNow())
                        links.keys.toList().forEach(::sendHello)
                    }
                }
                publishStatus()
            }
            handler.postDelayed(this, MAINTENANCE_MS)
        }
    }
    private var lastRotation = clock()

    private fun scheduleRelaySave() {
        if (relaySavePending) return
        relaySavePending = true
        handler.postDelayed({
            relaySavePending = false
            saveRelayNow()
        }, RELAY_SAVE_DELAY_MS)
    }

    private fun saveRelayNow() {
        runCatching { storage.saveRelay(router.snapshot()) }
    }

    // ---------- 알림 ----------

    private fun notifyMessage(room: Room, message: ChatMessage) {
        // 공개 채널은 누구나 보낼 수 있어 SOS 외에는 알리지 않는다.
        if (room.kind == RoomKind.PUBLIC) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val sos = room.kind == RoomKind.SOS
        val ctx = app.localized()
        val nm = app.getSystemService(NotificationManager::class.java)
        val channel = if (sos) CHANNEL_SOS else CHANNEL_MESSAGE
        nm.createNotificationChannel(
            NotificationChannel(
                channel,
                ctx.getString(if (sos) R.string.ms_channel_sos else R.string.ms_channel_message),
                if (sos) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
        val open = com.magicconch.survival.OpenRoute.pending(app, "mesh/room/${room.id}")
        val title =
            if (sos) ctx.getString(R.string.ms_notify_sos_title, message.senderNick)
            else ctx.getString(R.string.ms_notify_title, room.displayName, message.senderNick)
        val body = when {
            message.kind == MessageKind.FAMILY_PLAN -> ctx.getString(R.string.tool_family)
            message.kind == MessageKind.FAMILY_SAVED -> ctx.getString(R.string.family_saved)
            message.kind == MessageKind.IMAGE && message.text.isBlank() -> ctx.getString(R.string.ms_notify_photo)
            message.kind == MessageKind.VOICE -> ctx.getString(R.string.vm_notify, message.text)
            message.lat != null && message.text.isBlank() -> ctx.getString(R.string.ms_notify_location)
            else -> com.magicconch.survival.game.nest.Invite.strip(message.text)
        }
        val notification = NotificationCompat.Builder(app, channel)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify(room.id.hashCode(), notification)
    }

    // 메시 스레드가 초기화 전 필드를 보지 않도록 모든 프로퍼티 선언 뒤에 둔다.
    init {
        post {
            val identity = try {
                storage.loadOrCreateIdentity()
            } catch (e: Exception) {
                failToLoad(e)
                return@post
            }
            transport = BleTransport(app, handler, this, clock)
            transport.linkedEphemerals = { links.values.mapNotNullTo(HashSet()) { it.ephemeral } }
            edge = EdgeHub(clock, onDecoded = { router.inject(it) })
            router = MeshRouter(
                send = { id, frame -> transport.send(id, frame) },
                clock = clock,
                onPacket = {
                    engine.onPacket(it)
                    if (edgeRelay) edgeCast(it, own = false)
                },
                onForwarded = { engine.onForwarded(it) },
                onStoreChanged = ::scheduleRelaySave,
                linkCarries = { id, type -> type != MeshPacket.TYPE_PHOTO || transport.isFastLink(id) },
                onSeen = { edge.markKnown(it) },
                verifiedLink = { id -> links[id]?.provenRoomId?.let(engine::room) != null },
                onDiscarded = { engine.onDiscarded(it) },
                onRelay = { from, to ->
                    links[from]?.relayedTo?.let { counters -> counters[to] = (counters[to] ?: 0L) + 1 }
                },
            )
            transport.setEdgeRx(edgeRx)
            try {
                engine = MeshEngine(identity, storage, { nick }, clock, { p -> router.publish(p).also { if (edgeTx) edgeCast(p, own = true) } }, this)
            } catch (e: Exception) {
                failToLoad(e)
                return@post
            }
            boardReady = runCatching { board.load() }.onFailure {
                android.util.Log.e(TAG, "Cannot load situation board", it)
            }.isSuccess
            storage.loadRelay()?.let(router::restore)
            val queued = router.storedMessageIds()
            engine.reconcilePending { it in queued }
            publishAllMessages()
            publishRooms()
            publishStatus(ready = true)
            handler.postDelayed(maintenance, MAINTENANCE_MS)
            handler.postDelayed(keepalive, PowerPolicy.meshKeepaliveMs(app.power.isActive))
        }
    }

    /** 저장된 키를 덮어쓰지 않고 멈춘다. 일시적인 오류라면 다음 실행에서 그대로 복구된다. */
    private fun failToLoad(e: Exception) {
        android.util.Log.e(TAG, "cannot load mesh data", e)
        problemRes = R.string.ms_load_failed
        problemArg = 0
        publishStatus(ready = false)
    }

    private companion object {
        const val TAG = "MeshManager"
        const val BUSY_RETRY_MS = 5_000L
        const val HELLO_TIMEOUT_MS = 20_000L
        const val KEY_NICK = "mesh_nick"
        const val CHANNEL_MESSAGE = "mesh_message"
        const val CHANNEL_SOS = "mesh_sos"
        const val JOIN_TIMEOUT_MS = 120_000L
        const val SESSION_TIMEOUT_MS = 60_000L
        const val MAINTENANCE_MS = 60_000L
        const val RELAY_SAVE_DELAY_MS = 5_000L
        const val EPHEMERAL_ROTATION_MS = 60 * 60 * 1000L
    }
}

private const val EDGE_SHARE_KEY = "\u0000share"
private const val EDGE_BURST = 60.0
private const val EDGE_PER_SECOND = 15.0
