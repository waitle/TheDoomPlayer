package com.magicconch.survival.walkie

import com.magicconch.survival.i18n.localized
import com.magicconch.survival.R
import android.app.AlarmManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.magicconch.survival.SurvivalApp
import kotlin.random.Random

/**
 * 채널 하나의 무전 로직. 무선 처리는 [WalkieTransport]가 맡는다.
 *
 * 중심 기기(HUB) 하나가 발언권을 관리하고 음성을 나머지 기기에 전달한다. 중심 기기는 자동으로 정해진다:
 * 채널에 들어가 잠시 찾아보고 없으면 스스로 중심 기기가 되고, 사라지면 남은 기기끼리 다시 정한다.
 * 상태와 연결은 메인 스레드에서만 다룬다.
 *
 * 쉬는 동안에는 CPU를 잠들게 둔다. 음성이 오갈 때와 검색 중에만 짧은 시한을 건 깨우기 잠금을 쓰고,
 * 중심 기기의 주기 검색은 잠든 CPU도 깨울 수 있는 알람으로 돌린다.
 */
object WalkieEngine {
    enum class Role { IDLE, SEARCHING, SPOKE, HUB }
    enum class Mode { BLE, NEARBY }

    private const val TICK_MS = 500L
    private val scanOnMs: Long get() = com.magicconch.survival.power.PowerPolicy.walkieHubScanOnMs(saverOn())
    private val scanOffMs: Long get() = com.magicconch.survival.power.PowerPolicy.walkieHubScanOffMs(saverOn())
    private fun saverOn(): Boolean = (appContext?.applicationContext as? com.magicconch.survival.SurvivalApp)?.power?.isActive == true
    private const val FIRST_SCAN_DELAY_MS = 10_000L
    private const val HELLO_TIMEOUT_MS = 5_000L
    private const val AWAKE_MS = 15_000L
    private const val AWAKE_RENEW_MS = 1_000L
    private const val ANNOUNCE_DELAY_MS = 2_000L
    private const val AMR_BITRATE = 12_200
    private const val AMR_LOW_BITRATE = 7_950
    private const val FULL_RETRY_MS = 20_000L
    private const val FULL_FLUSH_MS = 500L

    var role by mutableStateOf(Role.IDLE)
        private set
    var channel by mutableStateOf("")
        private set
    var members by mutableIntStateOf(0)
        private set
    var speaker by mutableStateOf<String?>(null)
        private set
    var talking by mutableStateOf(false)
        private set
    var requesting by mutableStateOf(false)
        private set
    /** 송신하는 동안 마이크에 들어오는 소리의 크기(0~1). 송신하지 않으면 0. */
    var level by mutableFloatStateOf(0f)
        private set
    var error by mutableStateOf<RadioMsg?>(null)
        private set
    var linkInfo by mutableStateOf<RadioMsg?>(null)
        private set
    var output by mutableStateOf(WalkieOutput.SPEAKER)
        private set

    /** 메시와 BLE 무전을 함께 켜면 같은 두 폰 사이의 연결이 겹쳐 중심 기기가 보낸 내용이 사라진다. 그래서 채널에 있는 동안 메시를 꺼 둔다. */
    var meshPaused by mutableStateOf(false)
        private set

    private val main = Handler(Looper.getMainLooper())
    private val arbiter = FloorArbiter(SystemClock::elapsedRealtime)
    private val spokes = LinkedHashMap<String, WalkiePeer>()

    private var appContext: Context? = null
    private var transport: WalkieTransport? = null
    var mode by mutableStateOf(Mode.BLE)
        private set
    private var me = WalkiePeer(1, "")
    private var hubEndpoint: String? = null
    private var pendingEndpoint: String? = null
    private var pressed = false

    /** 이 채널에 들어올 수 있는 인원(중심 기기 포함). 0이면 제한이 없다. 중심 기기가 될 때만 쓴다. */
    private var maxMembers = 0

    /** 자리가 없다는 답을 받고 다시 들어가 볼 때까지 기다리는 시각. 그동안 중심 기기가 되지 않는다. */
    private var fullUntil = 0L
    private var fullError: RadioMsg? = null

    private fun waitingFull(): Boolean = SystemClock.elapsedRealtime() < fullUntil

    /** 지금 채널에서 쓰는 내 ID. 채널에 들어갈 때마다 새로 뽑는다. */
    val myId: Int get() = me.id

    /** 채널에 들어갔지만 아무와도 이어지지 않았다. 자리가 없어 기다리는 중이면 그 채널에 그룹이 있으므로 아니다. */
    val alone: Boolean
        get() = (role == Role.HUB && members <= 1) || (role == Role.SEARCHING && !waitingFull())

    /** 송신 버튼을 누르고 있는 중인지. 화면 낭독 사용자는 누르고 있을 수 없어 한 번씩 눌러 켜고 끈다. */
    val holding: Boolean get() = pressed

    /** 누를 때마다 달라지는 번호. 어느 누름을 끝내려던 것인지 가려, 뒤에 새로 누른 송신을 엉뚱하게 끊지 않게 한다. */
    var pressSerial = 0
        private set

    private var route: WalkieAudioRoute? = null
    private var player: WalkiePlayer? = null
    private var capture: WalkieCapture? = null
    private var wakeLock: PowerManager.WakeLock? = null

    /** 검색 중이거나 발언권을 관리할 때만 돈다. 쉬는 동안에는 CPU를 깨우지 않는다. */
    private val tick = object : Runnable {
        override fun run() {
            if (role == Role.HUB && arbiter.expire()) publishFloor()
            val searching = role == Role.SEARCHING && !waitingFull()
            if (searching) keepAwake()
            if (searching || (role == Role.HUB && arbiter.holder != 0)) main.postDelayed(this, TICK_MS)
        }
    }

    private fun ensureTick() {
        main.removeCallbacks(tick)
        main.postDelayed(tick, TICK_MS)
    }

    private val promote = Runnable { becomeHub() }

    private val announce = Runnable {
        val ctx = appContext
        if (ctx != null && role != Role.IDLE) WalkiePresence.startBeacon(ctx, channel, me, PresenceStatus(mode, hub = role == Role.HUB))
    }

    /**
     * 자리(중심 기기 또는 연결된 기기)가 정해질 때마다 채널에 있다고 알리는 신호를 내렸다가 조금 뒤에 다시 올린다.
     * 광고 자리가 적은 기기에서 연결용 광고가 먼저 자리를 잡게 하려는 것이다. 연결용 광고가 밀리면 채널이 끊긴다.
     */
    private fun announceSoon() {
        main.removeCallbacks(announce)
        WalkiePresence.stopBeacon()
        main.postDelayed(announce, ANNOUNCE_DELAY_MS)
    }
    private val researchAfterFailure = Runnable { if (role == Role.SEARCHING) search() }
    private val retryAfterFull = Runnable {
        fullUntil = 0L
        if (role == Role.SEARCHING) {
            transport?.setScanning(on = false, thorough = true) // 다시 켜야 이미 발견한 중심 기기도 다시 알려 준다.
            search()
        }
    }

    /** 메인 스레드에서 호출한다. [limit]은 채널에 들어올 수 있는 인원이고 0이면 제한이 없다. */
    fun join(ctx: Context, channelCode: String, nick: String, joinMode: Mode, selectedOutput: WalkieOutput, limit: Int = 0) {
        teardown() // 채널을 옮길 때 메시를 잠깐 켰다 끄지 않도록 메시는 아래에서 따로 맞춘다.
        error = null
        val app = ctx.applicationContext
        appContext = app
        channel = channelCode.trim()
        mode = joinMode
        maxMembers = limit.coerceAtLeast(0)
        if (joinMode == Mode.BLE) {
            val mesh = (app as SurvivalApp).mesh
            if (mesh.status.value.enabled) {
                mesh.setEnabled(false)
                meshPaused = true
            }
        } else {
            resumeMesh()
        }
        me = WalkiePeer(Random.nextInt().let { if (it == 0) 1 else it }, nick.ifBlank { DeviceName.get(app).ifEmpty { app.localized().getString(R.string.wk_default_nick) } }.take(WalkiePeer.MAX_NICK))
        wakeLock = (app.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "magicconch:walkie")
            .apply { setReferenceCounted(false) }
        val events = EngineEvents()
        activeEvents = events
        transport = when (joinMode) {
            Mode.BLE -> WalkieBleTransport(app, channelCode, me, events)
            Mode.NEARBY -> NearbyTransport(app, channelCode, me, events)
        }
        output = selectedOutput
        val audio = WalkieAudioRoute(app).also { it.output = selectedOutput }
        route = audio
        player = WalkiePlayer(audio) { message -> main.post { error = message } }
        members = 1
        search()
    }

    /**
     * 블루투스가 꺼졌다 켜졌다. 거리 우선 모드에서는 시스템이 연결과 광고, 서버를 모두 버렸으므로 같은 채널에 처음부터 다시 들어간다.
     * 그렇게 했으면 true. 품질 우선 모드는 Nearby가 스스로 되살리므로 손대지 않는다.
     */
    fun bluetoothRestored(): Boolean {
        val ctx = appContext ?: return false
        if (role == Role.IDLE || mode != Mode.BLE) return false
        join(ctx, channel, me.nick, mode, output, maxMembers)
        return true
    }

    /** 메인 스레드에서 호출한다. 언제 불러도 안전하고, 화면은 즉시 대기 상태로 돌아간다. */
    fun leave() {
        // 서비스가 한 번 더 불러도 메신저 복구 실패 안내는 지우지 않는다.
        if (role != Role.IDLE) error = null
        teardown()
        resumeMesh()
        appContext = null
    }

    private fun resumeMesh() {
        if (!meshPaused) return
        meshPaused = false
        runCatching { (appContext as SurvivalApp).mesh.setEnabled(true) }
            .onFailure { error = RadioMsg(R.string.wk_err_mesh_resume) }
    }

    private fun teardown() {
        failStreak = 0
        main.removeCallbacks(tick)
        main.removeCallbacks(promote)
        main.removeCallbacks(researchAfterFailure)
        main.removeCallbacks(retryAfterFull)
        main.removeCallbacks(announce)
        fullUntil = 0L
        fullError = null
        WalkiePresence.stopBeacon()
        cancelScanCycle()
        activeEvents = null // 뒤늦게 오는 전송 계층 사건은 무시한다.
        stopCapture()
        capture = null
        player?.stop()
        player = null
        route = null
        transport?.run {
            // 남은 사람이 연결 끊김 감지를 기다리지 않도록 나간다고 먼저 알린다.
            val everyone = spokes.keys + listOfNotNull(hubEndpoint)
            send(everyone, WalkieFrame.encode(WalkieFrame.Bye), droppable = false)
            stop()
        }
        transport = null
        pressed = false
        requesting = false
        hubEndpoint = null
        pendingEndpoint = null
        spokes.clear()
        arbiter.release(arbiter.holder)
        speaker = null
        members = 0
        linkInfo = null
        role = Role.IDLE
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    fun press() {
        if (pressed) return
        pressed = true
        pressSerial++
        keepAwake()
        when (role) {
            Role.HUB -> if (arbiter.request(me.id, me.nick)) publishFloor()
            Role.SPOKE -> {
                requesting = true
                sendToHub(WalkieFrame.FloorRequest)
            }
            else -> Unit
        }
    }

    fun release() {
        if (!pressed) return
        pressed = false
        requesting = false
        val wasTalking = talking
        stopCapture()
        when (role) {
            Role.HUB -> if (arbiter.release(me.id)) publishFloor()
            Role.SPOKE -> if (wasTalking) sendToHub(WalkieFrame.FloorRelease)
            else -> Unit
        }
    }

    fun selectOutput(selected: WalkieOutput) {
        output = selected
        route?.output = selected
    }

    /** WakeLock 시한을 마지막으로 늘린 시각(부팅 후 경과). */
    private var awakeAt = 0L

    /**
     * 시한이 있어 음성이 멈추면 저절로 풀린다.
     * 음성 조각마다 불리는데 시한을 늘리는 일은 매번 시스템 호출이다. 그래서 시한을 [AWAKE_RENEW_MS] 만큼 넉넉히 잡고 그 간격으로만 늘린다.
     * 마지막 음성 뒤로 깨어 있는 시간은 [AWAKE_MS] 보다 짧아지지 않는다.
     */
    private fun keepAwake() {
        val lock = wakeLock
        if (lock != null) {
            val now = SystemClock.elapsedRealtime()
            if (now - awakeAt >= AWAKE_RENEW_MS || !lock.isHeld) {
                awakeAt = now
                lock.acquire(AWAKE_MS + AWAKE_RENEW_MS)
            }
        }
        WalkiePresence.refreshBeacon() // 바뀐 것이 없으면 아무 일도 하지 않는다.
    }

    // ---------- 그룹 구성 ----------

    private fun search() {
        role = Role.SEARCHING
        hubEndpoint = null
        pendingEndpoint = null
        members = 1
        speaker = null
        stopCapture()
        requesting = false
        keepAwake()
        ensureTick()
        cancelScanCycle()
        if (waitingFull()) {
            // 자리가 없어 기다리는 동안에는 찾지도, 중심 기기가 되지도 않는다.
            main.removeCallbacks(promote)
            transport?.setScanning(on = false, thorough = false)
        } else {
            transport?.setScanning(on = true, thorough = true)
            armPromotion()
        }
    }

    private fun armPromotion() {
        main.removeCallbacks(promote)
        main.postDelayed(promote, Random.nextLong(2_500L, 5_000L)) // 동시에 중심 기기가 되는 일을 줄인다.
    }

    private fun becomeHub() {
        if (role != Role.SEARCHING || pendingEndpoint != null || waitingFull()) return
        role = Role.HUB
        announceSoon()
        transport?.setHosting(true)
        if (pressed) arbiter.request(me.id, me.nick)
        publishFloor()
        // 함께 들어온 기기를 놓쳐 중심 기기가 둘이 됐다면 빨리 합치도록 첫 검색만 앞당긴다.
        transport?.setScanning(on = false, thorough = false)
        scheduleScanAlarm(FIRST_SCAN_DELAY_MS)
    }

    // 다른 중심 기기와 합치려면 가끔 찾아야 한다. 잠든 CPU를 깨울 수 있는 알람으로 돌린다.
    private val scanAlarm = AlarmManager.OnAlarmListener { onScanAlarm() }
    private var scanWindowOpen = false

    private fun scheduleScanAlarm(delayMs: Long) {
        val alarm = appContext?.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        alarm.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + delayMs, "magicconch:walkie-scan", scanAlarm, main)
    }

    private fun cancelScanCycle() {
        (appContext?.getSystemService(Context.ALARM_SERVICE) as? AlarmManager)?.cancel(scanAlarm)
        scanWindowOpen = false
    }

    private fun onScanAlarm() {
        if (role != Role.HUB) return
        if (scanWindowOpen) {
            scanWindowEnd()
        } else if (arbiter.holder == 0) {
            scanWindowOpen = true
            transport?.setScanning(on = true, thorough = false)
            scheduleScanAlarm(scanOnMs)
        } else {
            scheduleScanAlarm(scanOffMs) // 통화 중에는 무선을 양보한다.
        }
    }

    private fun scanWindowEnd() {
        scanWindowOpen = false
        transport?.setScanning(on = false, thorough = false)
        scheduleScanAlarm(scanOffMs)
    }

    private fun connectTo(endpoint: String) {
        main.removeCallbacks(promote)
        pendingEndpoint = endpoint
        transport?.connect(endpoint)
    }

    private fun retrySearch() {
        pendingEndpoint = null
        transport?.setScanning(on = false, thorough = true) // 다시 켜야 이미 발견한 기기도 다시 알려 준다.
        main.removeCallbacks(researchAfterFailure)
        // 같은 중심 기기가 계속 실패하면 1초마다 다시 걸어 CPU·스캔 횟수 제한을 쓰지 않도록 2배씩 늘려(최대 30초) 쉰다.
        val wait = (1_000L shl failStreak.coerceAtMost(5)).coerceAtMost(MAX_RETRY_MS)
        failStreak++
        if (role == Role.SEARCHING) main.postDelayed(researchAfterFailure, wait)
    }

    private var failStreak = 0
    private const val MAX_RETRY_MS = 30_000L

    private var activeEvents: EngineEvents? = null

    /** 인스턴스마다 만들어, 나간 뒤 지난 세션의 사건이 새 세션에 섞이지 않게 한다. */
    private class EngineEvents : WalkieTransportEvents {
        private inline fun live(block: () -> Unit) {
            if (activeEvents === this) block()
        }

        override fun onHubFound(endpoint: String, hubId: Int) = live { hubFound(endpoint, hubId) }
        override fun onConnected(endpoint: String, outgoing: Boolean) = live { connected(endpoint, outgoing) }
        override fun onConnectFailed(endpoint: String) = live { if (endpoint == pendingEndpoint) retrySearch() }
        override fun onDisconnected(endpoint: String) = live { disconnected(endpoint) }
        override fun onFrame(endpoint: String, frame: ByteArray) = live { frameReceived(endpoint, frame) }
        override fun onFailure(message: RadioMsg) = live { error = message }
        override fun onLinkInfo(info: RadioMsg?) = live { linkInfo = info }
    }

    private fun hubFound(endpoint: String, hubId: Int) {
        when (role) {
            Role.SEARCHING -> if (pendingEndpoint == null && !waitingFull()) connectTo(endpoint)
            Role.HUB -> if (Election.shouldYield(me.id, hubId)) {
                transport?.setHosting(false)
                transport?.disconnectAll()
                spokes.clear()
                arbiter.release(arbiter.holder)
                search()
                connectTo(endpoint)
            }
            else -> Unit
        }
    }

    private fun connected(endpoint: String, outgoing: Boolean) {
        failStreak = 0
        if (outgoing) {
            if (endpoint != pendingEndpoint) {
                transport?.disconnect(endpoint)
                return
            }
            pendingEndpoint = null
            hubEndpoint = endpoint
            role = Role.SPOKE
            transport?.setScanning(on = false, thorough = false)
            main.removeCallbacks(promote)
            sendToHub(WalkieFrame.Hello(me.id, me.nick))
            announceSoon()
            if (pressed) {
                requesting = true
                sendToHub(WalkieFrame.FloorRequest)
            }
        } else if (role == Role.HUB) {
            // 인사 프레임은 채널 키로 복호화돼야 도착하므로, 인사가 없으면 다른 코드의 기기다.
            val session = activeEvents
            main.postDelayed({
                if (activeEvents === session && endpoint !in spokes) transport?.disconnect(endpoint)
            }, HELLO_TIMEOUT_MS)
        } else {
            transport?.disconnect(endpoint)
        }
    }

    private fun disconnected(endpoint: String) {
        if (role == Role.HUB) {
            dropSpoke(endpoint)
        } else if (endpoint == hubEndpoint || endpoint == pendingEndpoint) {
            search()
        }
    }

    private fun dropSpoke(endpoint: String) {
        val peer = spokes.remove(endpoint) ?: return
        arbiter.release(peer.id)
        publishFloor()
    }

    // ---------- 발언권과 음성 전달 ----------

    private fun publishFloor() {
        val state = WalkieFrame.FloorState(arbiter.holder, spokes.size + 1, arbiter.holderNick)
        sendTo(spokes.keys, WalkieFrame.encode(state))
        applyFloor(state)
    }

    private fun applyFloor(state: WalkieFrame.FloorState) {
        members = state.members
        speaker = state.nick.takeIf { state.holder != 0 && state.holder != me.id }
        if (state.holder != 0) {
            keepAwake()
            if (role == Role.HUB) ensureTick()
        }
        requesting = false
        if (state.holder == me.id) {
            if (pressed) startCapture() else if (role == Role.SPOKE) sendToHub(WalkieFrame.FloorRelease)
        } else {
            stopCapture()
        }
    }

    private fun frameReceived(endpoint: String, raw: ByteArray) {
        val frame = WalkieFrame.decode(raw) ?: return
        if (role == Role.HUB) onHubFrame(endpoint, raw, frame)
        else if (role == Role.SPOKE && endpoint == hubEndpoint) onSpokeFrame(frame)
    }

    private fun onHubFrame(endpoint: String, raw: ByteArray, frame: WalkieFrame) {
        if (frame is WalkieFrame.Hello) {
            if (frame.id != 0) {
                if (endpoint !in spokes && maxMembers > 0 && spokes.size + 1 >= maxMembers) {
                    refuseFull(endpoint)
                    return
                }
                spokes[endpoint] = WalkiePeer(frame.id, frame.nick)
                publishFloor()
            }
            return
        }
        val peer = spokes[endpoint] ?: return
        when (frame) {
            WalkieFrame.FloorRequest ->
                if (arbiter.request(peer.id, peer.nick)) publishFloor()
                else sendTo(listOf(endpoint), WalkieFrame.encode(WalkieFrame.FloorState(arbiter.holder, spokes.size + 1, arbiter.holderNick)))
            WalkieFrame.FloorRelease -> if (arbiter.release(peer.id)) publishFloor()
            WalkieFrame.Bye -> {
                transport?.disconnect(endpoint)
                dropSpoke(endpoint)
            }
            is WalkieFrame.Audio -> if (frame.talker == peer.id) relayAudio(endpoint, raw, frame, peer)
            is WalkieFrame.AmrAudio -> if (frame.talker == peer.id) relayAudio(endpoint, raw, frame, peer)
            else -> Unit
        }
    }

    /** 자리가 없다고 알리고, 그 답이 나갈 시간을 잠깐 준 뒤 끊는다. */
    private fun refuseFull(endpoint: String) {
        sendTo(listOf(endpoint), WalkieFrame.encode(WalkieFrame.Full(maxMembers)))
        val session = activeEvents
        main.postDelayed({
            if (activeEvents === session && endpoint !in spokes) transport?.disconnect(endpoint)
        }, FULL_FLUSH_MS)
    }

    /**
     * 들어가려던 채널에 자리가 없다. 혼자 중심 기기가 되면 같은 방이 둘로 갈리므로 그러지 않고,
     * 무선을 쉬었다가 잠시 뒤 다시 들어가 본다. 그사이 누가 나가 자리가 나면 그때 들어간다.
     */
    private fun roomFull(max: Int) {
        hubEndpoint?.let { transport?.disconnect(it) }
        fullUntil = SystemClock.elapsedRealtime() + FULL_RETRY_MS
        search()
        main.removeCallbacks(retryAfterFull)
        main.postDelayed(retryAfterFull, FULL_RETRY_MS)
        val message = RadioMsg(R.string.wk_err_room_full, listOf(max))
        fullError = message
        error = message
    }

    private fun relayAudio(from: String, raw: ByteArray, frame: WalkieFrame, peer: WalkiePeer) {
        if (!arbiter.onAudio(peer.id)) return
        keepAwake()
        sendTo(spokes.keys.filter { it != from }, raw, droppable = true)
        player?.play(frame)
    }

    private fun onSpokeFrame(frame: WalkieFrame) {
        when (frame) {
            is WalkieFrame.FloorState -> {
                // 받아 준 중심 기기가 보내는 첫 상태다. 자리가 없다던 안내는 지운다.
                if (fullError != null && error === fullError) error = null
                fullError = null
                applyFloor(frame)
            }
            is WalkieFrame.Full -> roomFull(frame.max)
            is WalkieFrame.Audio -> if (frame.talker != me.id) receiveAudio(frame)
            is WalkieFrame.AmrAudio -> if (frame.talker != me.id) receiveAudio(frame)
            WalkieFrame.Bye -> {
                hubEndpoint?.let { transport?.disconnect(it) }
                search()
            }
            else -> Unit
        }
    }

    private fun receiveAudio(frame: WalkieFrame) {
        keepAwake()
        player?.play(frame)
    }

    private fun sendToHub(frame: WalkieFrame) {
        hubEndpoint?.let { sendTo(listOf(it), WalkieFrame.encode(frame)) }
    }

    private fun sendTo(endpoints: Collection<String>, bytes: ByteArray, droppable: Boolean = false) {
        transport?.send(endpoints, bytes, droppable)
    }

    private fun sendMyAudio(frame: WalkieFrame) {
        if (!talking) return
        keepAwake()
        val bytes = WalkieFrame.encode(frame)
        when (role) {
            Role.HUB -> if (arbiter.onAudio(me.id)) sendTo(spokes.keys, bytes, droppable = true) else stopCapture()
            Role.SPOKE -> hubEndpoint?.let { sendTo(listOf(it), bytes, droppable = true) }
            else -> stopCapture()
        }
    }

    // ---------- 오디오 ----------

    private fun startCapture() {
        if (talking) return
        val audio = route ?: return
        talking = true
        val low = transport?.lowBitrate == true
        var self: WalkieCapture? = null
        self = WalkieCapture(
            route = audio,
            talker = me.id,
            useAmr = mode == Mode.BLE,
            amrBitrate = if (low) AMR_LOW_BITRATE else AMR_BITRATE,
            previous = capture,
            emit = { frame -> main.post { if (capture === self) sendMyAudio(frame) } },
            onFailed = { main.post { if (capture === self) micFailed() } },
            onLevel = { peak -> main.post { if (capture === self && talking) level = peak } },
        )
        capture = self
    }

    private fun micFailed() {
        error = RadioMsg(R.string.wk_err_mic)
        if (pressed) release() else stopCapture()
    }

    private fun stopCapture() {
        capture?.stop()
        talking = false
        level = 0f
    }
}
