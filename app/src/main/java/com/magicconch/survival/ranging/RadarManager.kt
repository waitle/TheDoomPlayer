package com.magicconch.survival.ranging

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.uwb.RangingParameters
import androidx.core.uwb.UwbControllerSessionScope
import com.magicconch.survival.MainActivity
import com.magicconch.survival.R
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.i18n.localized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

enum class RadarPeerStatus { INVITED, ACTIVE, ENDED }

data class RadarPeerUi(val roomId: String, val name: String, val status: RadarPeerStatus, val guidance: PeerGuidance)

data class RadarUi(val sessionId: Int, val initiator: Boolean, val peers: List<RadarPeerUi>, val endsAt: Long)

data class RadarInviteUi(val sessionId: Int, val roomId: String, val name: String)

/**
 * 일행 레이더. 요청한 사람과 수락한 사람들 사이의 별 모양 세션이다. 수락한 사람끼리는 서로 보이지 않는다.
 * 위치를 나누므로 상대가 수락해야 시작하고, 30분이 지나면 저절로 끝난다.
 * 찾는 방법은 비콘과 같다. 위치 메시지 → 토큰 광고의 신호 세기 → UWB 순으로 가까워질수록 정밀해진다.
 * UWB는 닿을 만큼 가까워졌을 때 요청한 쪽이 한 판씩 연다. UWB 세션 범위는 한 번만 쓸 수 있어 판마다 주소와 키가 새로 난다.
 * 메인 스레드에서만 부른다.
 */
class RadarManager(private val app: SurvivalApp) {
    private class Peer(val roomId: String, val name: String) {
        var status = RadarPeerStatus.INVITED
        var token: ByteArray? = null
        var uwbCapable = false
        var uwbAddr: Int? = null
        var uwbTriedAt = 0L
        var uwbHeardAt = 0L
        var mode = GuidanceMode.NONE
        val tracker = PeerTracker()
    }

    private class Pending(val invite: RadarSignal.Invite, val roomId: String, val name: String)

    /** 요청한 쪽이 연 UWB 한 판. 첫 응답이 오면 측정을 시작한다. */
    private class UwbRound(val controller: UwbControllerSessionScope, val params: UwbParams, val openedAt: Long) {
        val offeredAt = HashMap<String, Long>()
        val answered = HashSet<String>()
        var job: Job? = null
    }

    private val main = Handler(Looper.getMainLooper())
    private val _session = MutableStateFlow<RadarUi?>(null)
    val session: StateFlow<RadarUi?> = _session
    private val _invite = MutableStateFlow<RadarInviteUi?>(null)
    val invite: StateFlow<RadarInviteUi?> = _invite

    internal data class WalkReport(val signal: RadarSignal.Walk, val receivedAt: Long)
    internal val walks = MutableStateFlow<Map<String, WalkReport>>(emptyMap())

    internal fun shareWalk(signal: RadarSignal.Walk) {
        if (signal.sessionId != sessionId) return
        peers.values.filter { it.status == RadarPeerStatus.ACTIVE }.forEach { send(it.roomId, signal) }
    }

    internal val radioReady = MutableStateFlow<Map<String, Pair<Int, Long>>>(emptyMap())
    internal var radioReceiver: ((String, RadarSignal.Radio) -> Unit)? = null

    internal fun sendRadio(id: Int, roomId: String, round: Int, frame: ByteArray) {
        if (id == sessionId && frame.size <= 1024 && peers[roomId]?.status == RadarPeerStatus.ACTIVE) {
            send(roomId, RadarSignal.Radio(id, round, frame))
        }
    }

    private var sessionId = 0
    private var initiator = false
    private var myToken = ByteArray(0)
    private var endsAt = 0L
    private val peers = LinkedHashMap<String, Peer>()
    private var pending: Pending? = null
    private var scope: CoroutineScope? = null
    private var inviteSignal: RadarSignal.Invite? = null

    /** 끝냈거나 거절했거나 답하지 않은 세션. 재전송된 요청이 다시 묻지 않게 한다. */
    private val closedSessions = LinkedHashSet<Int>()

    private var uwbRound: UwbRound? = null
    private var nextUwbAt = 0L

    /** 응답하는 쪽의 UWB 상태. */
    private var answerJob: Job? = null
    private var answeredRound = 0
    private var answeredAddr: Int? = null

    private var lastStaleEndAt = 0L
    private val clearInvite = Runnable { refuseInvite() }

    fun start(rooms: List<Pair<String, String>>) {
        if (rooms.isEmpty()) return
        stop()
        refuseInvite()
        begin(UwbParams.newSessionId(), isInitiator = true)
        rooms.forEach { (id, name) -> peers[id] = Peer(id, name) }
        val invite = RadarSignal.Invite(sessionId, myToken)
        inviteSignal = invite
        peers.values.forEach { send(it.roomId, invite) }
    }

    fun accept() {
        val p = pending ?: return
        dropInvite()
        if (!fresh(p.invite.sessionId)) return
        stop()
        begin(p.invite.sessionId, isInitiator = false)
        peers[p.roomId] = Peer(p.roomId, p.name).apply {
            status = RadarPeerStatus.ACTIVE
            token = p.invite.token
        }
        send(p.roomId, RadarSignal.Accept(sessionId, myToken, UwbSupport.usable(app)))
        sendPosition()
    }

    fun decline() = refuseInvite()

    fun stop() {
        if (sessionId == 0) return
        val session = sessionId
        peers.values.filter { it.status != RadarPeerStatus.ENDED }.forEach { send(it.roomId, RadarSignal.End(session)) }
        markClosed(session)
        sessionId = 0
        scope?.cancel()
        scope = null
        inviteSignal = null
        uwbRound = null
        nextUwbAt = 0L
        answerJob = null
        answeredRound = 0
        answeredAddr = null
        peers.clear()
        radioReady.value = emptyMap()
        walks.value = emptyMap()
        radioReceiver = null
        app.location.release(LOC_KEY)
        app.beacon.stopExtraAdvert(ADVERT_KEY)
        app.beacon.setRadarActive(false)
        _session.value = null
        notifications().cancel(NOTIFY_ACTIVE)
    }

    /** 메시 1:1 방에서 받은 신호. 보낸 사람은 엔진이 서명과 방으로 확인했다. */
    fun onSignal(roomId: String, name: String, timestamp: Long, body: ByteArray) {
        val signal = RadarSignal.decode(body) ?: return
        // 이미 없는 세션의 신호는 상대가 내 끝 신호를 놓쳤거나 내 앱이 다시 뜬 것이다. 끝 신호는 저장되지 않으니 다시 알려 준다.
        if (signal !is RadarSignal.Invite && signal !is RadarSignal.End && signal.sessionId != sessionId) {
            replyEnded(roomId, signal.sessionId)
            return
        }
        when (signal) {
            // 요청만 시각을 본다. 나머지는 세션 번호에 묶여 있어, 인터넷 없이 시계가 어긋난 기기끼리도 끊기지 않는다.
            is RadarSignal.Invite ->
                if (kotlin.math.abs(System.currentTimeMillis() - timestamp) <= MAX_INVITE_SKEW_MS) onInvite(signal, roomId, name)
            is RadarSignal.Accept -> onAccept(signal, roomId)
            is RadarSignal.Position -> peerOf(signal, roomId)?.tracker?.onPosition(
                signal.lat, signal.lon, signal.accuracyM?.toFloat(), System.currentTimeMillis() - signal.fixAgeSec * 1_000L,
            )
            is RadarSignal.UwbOffer -> onUwbOffer(signal, roomId)
            is RadarSignal.UwbAnswer -> onUwbAnswer(signal, roomId)
            is RadarSignal.Walk -> if (peerOf(signal, roomId)?.status == RadarPeerStatus.ACTIVE) {
                val previous = walks.value[roomId]?.signal
                if (previous == null || previous.origin != signal.origin || previous.tick < signal.tick) {
                    walks.value = walks.value + (roomId to WalkReport(signal, SystemClock.elapsedRealtime()))
                }
            }
            is RadarSignal.Radio -> if (peerOf(signal, roomId)?.status == RadarPeerStatus.ACTIVE) {
                if (initiator && signal.frame.isEmpty()) {
                    radioReady.value = radioReady.value + (roomId to (signal.round to SystemClock.elapsedRealtime()))
                } else if (signal.frame.isNotEmpty()) radioReceiver?.invoke(roomId, signal)
            }
            is RadarSignal.End -> onEnd(signal, roomId)
        }
    }

    private fun peerOf(signal: RadarSignal, roomId: String): Peer? =
        peers[roomId]?.takeIf { sessionId != 0 && signal.sessionId == sessionId }

    private fun onInvite(signal: RadarSignal.Invite, roomId: String, name: String) {
        // 받아들인 세션의 요청이 다시 왔다면 내 수락이 사라진 것이다. 재전송되는 요청이 그대로 복구 수단이 된다.
        if (signal.sessionId == sessionId && !initiator && roomId in peers) {
            send(roomId, RadarSignal.Accept(sessionId, myToken, UwbSupport.usable(app)))
            return
        }
        if (signal.sessionId in closedSessions) {
            replyEnded(roomId, signal.sessionId)
            return
        }
        if (sessionId != 0 || pending != null) return // 이미 다른 세션 중이면 요청을 묻어 두지 않는다.
        pending = Pending(signal, roomId, name)
        _invite.value = RadarInviteUi(signal.sessionId, roomId, name)
        main.removeCallbacks(clearInvite)
        main.postDelayed(clearInvite, INVITE_TTL_MS)
        notifyInvite(name)
    }

    private fun onAccept(signal: RadarSignal.Accept, roomId: String) {
        val peer = peerOf(signal, roomId) ?: return
        if (!initiator || peer.status != RadarPeerStatus.INVITED) return
        peer.status = RadarPeerStatus.ACTIVE
        peer.token = signal.token
        peer.uwbCapable = signal.uwbCapable
        sendPosition()
    }

    private fun onEnd(signal: RadarSignal.End, roomId: String) {
        val invited = pending
        if (invited != null && invited.invite.sessionId == signal.sessionId && invited.roomId == roomId) {
            markClosed(signal.sessionId)
            dropInvite()
            return
        }
        val peer = peerOf(signal, roomId) ?: return
        peer.status = RadarPeerStatus.ENDED
        if (peers.values.all { it.status == RadarPeerStatus.ENDED }) {
            Toast.makeText(app, app.localized().getString(R.string.rg_status_ended), Toast.LENGTH_LONG).show()
            stop()
            return
        }
        // 그 사람만 재던 판이면 다른 사람이 30초를 기다리지 않게 바로 닫는다.
        val round = uwbRound ?: return
        val stillRanged = peers.values.any { it.status == RadarPeerStatus.ACTIVE && it.roomId in round.answered }
        if (roomId in round.answered && !stillRanged) rotateRound(round)
    }

    private fun replyEnded(roomId: String, session: Int) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastStaleEndAt < STALE_END_GAP_MS) return
        lastStaleEndAt = now
        send(roomId, RadarSignal.End(session))
    }

    private fun fresh(session: Int) = session != 0 && session != sessionId

    private fun begin(id: Int, isInitiator: Boolean) {
        sessionId = id
        initiator = isInitiator
        myToken = RadarPresenceCodec.newToken()
        endsAt = System.currentTimeMillis() + MAX_SESSION_MS
        app.location.request(LOC_KEY, com.magicconch.survival.power.PowerPolicy.locationIntervalMs(LOC_INTERVAL_MS, app.power.isActive))
        app.beacon.setRadarActive(true)
        app.beacon.startExtraAdvert(ADVERT_KEY, RadarPresenceCodec.encode(myToken), fast = false, fullPower = true)
        notifyActive()
        val session = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = session
        session.launch {
            if (isInitiator) {
                launch {
                    while (true) {
                        delay(REINVITE_MS)
                        val invite = inviteSignal ?: continue
                        peers.values.filter { it.status == RadarPeerStatus.INVITED }.forEach { send(it.roomId, invite) }
                    }
                }
                launch {
                    while (true) {
                        delay(UWB_TICK_MS)
                        tickUwb()
                    }
                }
            }
            launch {
                app.beacon.presence.collect { sample ->
                    peers.values.firstOrNull { it.token?.contentEquals(sample.token) == true }?.tracker?.onRssi(sample.rssi, sample.at)
                }
            }
            launch {
                while (true) {
                    sendPosition()
                    delay(if (app.power.isActive) POSITION_SAVER_MS else POSITION_MS)
                }
            }
            while (true) {
                if (System.currentTimeMillis() >= endsAt) {
                    stop()
                    return@launch
                }
                publish()
                // 화면이 보고 있지 않으면 안내를 자주 새로 낼 이유가 없다. UWB 판단 주기에 맞춰 드물게 내고, 화면이 열리면 바로 새로 낸다.
                if (_session.subscriptionCount.value > 0) delay(PUBLISH_MS)
                else kotlinx.coroutines.withTimeoutOrNull(IDLE_PUBLISH_MS) { _session.subscriptionCount.first { it > 0 } }
            }
        }
    }

    private fun sendPosition() {
        val fix = app.location.fix.value ?: return
        val age = SystemClock.elapsedRealtime() - fix.elapsedMs
        if (age > MAX_FIX_AGE_MS) return
        val message = RadarSignal.Position(sessionId, fix.lat, fix.lon, fix.accuracy.takeIf { it >= 0 }?.toInt(), (age / 1_000L).toInt())
        peers.values.filter { it.status == RadarPeerStatus.ACTIVE }.forEach { send(it.roomId, message) }
    }

    private fun publish() {
        val fix = app.location.fix.value
        val now = System.currentTimeMillis()
        _session.value = RadarUi(
            sessionId, initiator,
            peers.values.map { peer ->
                val guidance = peer.tracker.snapshot(fix?.lat, fix?.lon, fix?.accuracy, now)
                peer.mode = guidance.mode
                RadarPeerUi(peer.roomId, peer.name, peer.status, guidance)
            },
            endsAt,
        )
    }

    /**
     * 신호 세기로 안내할 만큼 가까운 사람이 있으면 UWB 판을 연다. 멀 때는 UWB를 켜지 않아 배터리를 아낀다.
     * 동시에 잴 수 없는 기기라면 오래 기다린 사람부터 한 판씩 돌아간다.
     */
    private suspend fun tickUwb() {
        if (!UwbSupport.usable(app)) return
        val now = System.currentTimeMillis()
        val capable = peers.values.filter { it.status == RadarPeerStatus.ACTIVE && it.uwbCapable }
        val near = capable.filter { it.mode == GuidanceMode.SIGNAL }
        val round = uwbRound
        when {
            round == null -> {
                if (now < nextUwbAt) return
                val first = near.minByOrNull { it.uwbTriedAt } ?: return
                nextUwbAt = now + UWB_RETRY_MS
                first.uwbTriedAt = now
                val opened = openRound(capable.size, now) ?: return
                if (first.status != RadarPeerStatus.ACTIVE) return // 여는 동안 끝냈다.
                uwbRound = opened
                offer(opened, first, now)
            }
            round.job == null -> if (now - round.openedAt > UWB_ANSWER_MS) closeRound(round)
            round.params.multicast -> {
                // 응답한 쪽의 측정이 끊겼으면 그쪽 세션은 이미 끝났다. 세션 범위는 다시 쓸 수 없어 새 판을 열어야 돌아온다.
                if (near.any { it.roomId in round.answered && now - it.uwbHeardAt > UWB_IDLE_MS }) {
                    rotateRound(round)
                    return
                }
                near.filter { it.roomId !in round.answered && now - (round.offeredAt[it.roomId] ?: 0L) > UWB_ANSWER_MS }
                    .forEach { offer(round, it, now) }
            }
            // 한 명만 잴 수 있으면 기다리는 사람에게 차례를 넘긴다.
            now - round.openedAt > UWB_TURN_MS && near.any { it.roomId !in round.answered } -> rotateRound(round)
        }
    }

    private fun rotateRound(round: UwbRound) {
        round.job?.cancel()
        closeRound(round)
    }

    private fun offer(round: UwbRound, peer: Peer, now: Long) {
        round.offeredAt[peer.roomId] = now
        send(peer.roomId, RadarSignal.UwbOffer(sessionId, round.params))
    }

    /** UWB를 지금 쓸 수 없으면 null. 다음 시도 때 다시 본다. */
    private suspend fun openRound(capableCount: Int, now: Long): UwbRound? = try {
        val controller = UwbLink.controller(app)
        val addr = controller?.let { UwbLink.addressOf(it) }
        if (controller == null || addr == null) null else {
            val multicast = capableCount > 1 &&
                RangingParameters.CONFIG_MULTICAST_DS_TWR in controller.rangingCapabilities.supportedConfigIds
            val channel = controller.uwbComplexChannel
            val params = UwbParams(UwbParams.newSessionId(), channel.channel, channel.preambleIndex, UwbParams.newKey(), addr, multicast)
            UwbRound(controller, params, now)
        }
    } catch (e: Exception) {
        // 라이브러리 작업이 취소돼도 CancellationException이 온다. 세션이 살아 있으면 실패로 보고 다음에 다시 시도한다.
        currentCoroutineContext().ensureActive()
        Log.w(TAG, "uwb controller failed", e)
        null
    }

    private fun closeRound(round: UwbRound) {
        if (uwbRound !== round) return
        uwbRound = null
        nextUwbAt = System.currentTimeMillis() + UWB_RETRY_MS
        peers.values.forEach { it.uwbAddr = null }
    }

    private fun onUwbOffer(signal: RadarSignal.UwbOffer, roomId: String) {
        val peer = peerOf(signal, roomId) ?: return
        if (initiator) return
        val params = signal.params
        val round = params.sessionId
        if (round == answeredRound) { // 내 응답이 사라진 경우다. 측정은 이미 기다리고 있다.
            answeredAddr?.let { send(roomId, RadarSignal.UwbAnswer(sessionId, round, it)) }
            return
        }
        answerJob?.cancel()
        answeredRound = round
        answeredAddr = null
        val session = sessionId
        answerJob = scope?.launch {
            try {
                val controlee = UwbLink.controlee(app) ?: return@launch
                val addr = UwbLink.addressOf(controlee) ?: return@launch
                answeredAddr = addr
                send(roomId, RadarSignal.UwbAnswer(session, round, addr))
                val flow = controlee.prepareSession(UwbLink.parameters(params, listOf(params.controllerAddr)))
                UwbLink.collectUntilIdle(flow, UWB_IDLE_MS) { _, r -> peer.tracker.onUwb(r, System.currentTimeMillis()) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { // 신호 세기와 GPS로 계속한다. 상대가 다음 판을 열면 다시 시도한다.
                Log.w(TAG, "uwb controlee failed", e)
            }
        }
    }

    private fun onUwbAnswer(signal: RadarSignal.UwbAnswer, roomId: String) {
        val peer = peerOf(signal, roomId) ?: return
        val round = uwbRound ?: return
        if (!initiator || signal.round != round.params.sessionId || roomId !in round.offeredAt) return
        if (peer.status != RadarPeerStatus.ACTIVE || !round.answered.add(roomId)) return
        peer.uwbAddr = signal.addr
        peer.uwbHeardAt = System.currentTimeMillis()
        if (round.job == null) round.job = startRanging(round, peer, signal.addr)
        else addControlee(round, peer, signal.addr)
    }

    private fun startRanging(round: UwbRound, peer: Peer, addr: Int): Job? = scope?.launch {
        try {
            val flow = round.controller.prepareSession(UwbLink.parameters(round.params, listOf(addr)))
            // 여럿을 잴 때 한 사람이 멀어져 나는 실패로 다른 사람의 측정까지 끊지 않는다. 끝은 측정이 멈춘 시간으로 판단한다.
            UwbLink.collectUntilIdle(flow, UWB_IDLE_MS, stopOnFailure = !round.params.multicast) { from, reading ->
                val who = peers.values.firstOrNull { it.uwbAddr == from } ?: peer
                val now = System.currentTimeMillis()
                who.uwbHeardAt = now
                who.tracker.onUwb(reading, now)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "uwb session failed", e)
        } finally {
            closeRound(round)
        }
    }

    private fun addControlee(round: UwbRound, peer: Peer, addr: Int) {
        scope?.launch {
            try {
                round.controller.addControlee(UwbLink.address(addr))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { // 측정이 아직 시작되는 중이면 실패한다. 다음 제안에 응답이 다시 오면 또 더해 본다.
                Log.w(TAG, "uwb addControlee failed", e)
                round.answered.remove(peer.roomId)
            }
        }
    }

    private fun send(roomId: String, signal: RadarSignal) = app.mesh.sendRangingSignal(roomId, signal.encode())

    /** 거절했거나 답하지 않은 요청. 요청한 사람이 계속 기다리지 않게 알리고, 다시 묻지 않는다. */
    private fun refuseInvite() {
        val p = pending ?: return
        markClosed(p.invite.sessionId)
        send(p.roomId, RadarSignal.End(p.invite.sessionId))
        dropInvite()
    }

    private fun markClosed(session: Int) {
        closedSessions.remove(session)
        closedSessions.add(session)
        if (closedSessions.size > MAX_CLOSED_SESSIONS) closedSessions.remove(closedSessions.first())
    }

    private fun dropInvite() {
        main.removeCallbacks(clearInvite)
        pending = null
        _invite.value = null
        notifications().cancel(NOTIFY_INVITE)
    }

    private fun notifications() = app.getSystemService(NotificationManager::class.java)

    private fun canNotify() = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun openIntent(): PendingIntent = PendingIntent.getActivity(
        app, OPEN_REQUEST,
        Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(EXTRA_OPEN, ROUTE),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun notifyInvite(name: String) {
        if (!canNotify()) return
        val ctx = app.localized()
        val nm = notifications()
        nm.createNotificationChannel(NotificationChannel(CHANNEL_INVITE, ctx.getString(R.string.rg_channel_invite), NotificationManager.IMPORTANCE_HIGH))
        nm.notify(
            NOTIFY_INVITE,
            NotificationCompat.Builder(app, CHANNEL_INVITE)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle(ctx.getString(R.string.rg_invite_title, name))
                .setContentText(ctx.getString(R.string.rg_invite_note))
                .setContentIntent(openIntent())
                .setAutoCancel(true)
                .setTimeoutAfter(INVITE_TTL_MS)
                .build(),
        )
    }

    private fun notifyActive() {
        if (!canNotify()) return
        val ctx = app.localized()
        val nm = notifications()
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ACTIVE, ctx.getString(R.string.rg_channel_active), NotificationManager.IMPORTANCE_LOW))
        nm.notify(
            NOTIFY_ACTIVE,
            NotificationCompat.Builder(app, CHANNEL_ACTIVE)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle(ctx.getString(R.string.rg_active_title))
                .setContentText(ctx.getString(R.string.rg_active_note))
                .setContentIntent(openIntent())
                .setOngoing(true)
                .setTimeoutAfter(MAX_SESSION_MS)
                .build(),
        )
    }

    companion object {
        const val EXTRA_OPEN = "com.magicconch.survival.OPEN_ROUTE"
        const val ROUTE = "tool/radar"
        private const val TAG = "RadarManager"
        private const val LOC_KEY = "radar"
        private const val ADVERT_KEY = "radar_presence"
        private const val CHANNEL_INVITE = "radar_invite"
        private const val CHANNEL_ACTIVE = "radar_active"
        private const val NOTIFY_INVITE = 7301
        private const val NOTIFY_ACTIVE = 7302
        private const val OPEN_REQUEST = 7303
        private const val LOC_INTERVAL_MS = 5_000L
        private const val POSITION_MS = 15_000L
        private const val REINVITE_MS = 20_000L
        private const val POSITION_SAVER_MS = 30_000L
        private const val PUBLISH_MS = 500L
        private const val IDLE_PUBLISH_MS = 3_000L
        private const val UWB_TICK_MS = 3_000L
        private const val UWB_ANSWER_MS = 10_000L
        private const val UWB_RETRY_MS = 15_000L
        private const val UWB_IDLE_MS = 30_000L
        private const val UWB_TURN_MS = 45_000L
        private const val STALE_END_GAP_MS = 5_000L
        private const val MAX_FIX_AGE_MS = 2 * 60_000L
        private const val INVITE_TTL_MS = 5 * 60_000L
        private const val MAX_INVITE_SKEW_MS = 60 * 60_000L
        private const val MAX_SESSION_MS = 30 * 60_000L
        private const val MAX_CLOSED_SESSIONS = 32

        /** 세션은 프로세스와 함께 사라진다. 앱이 죽었다 뜨면 "위치 공유 중" 알림이 혼자 남아 있지 않게 지운다. */
        fun clearStaleNotification(ctx: Context) {
            ctx.getSystemService(NotificationManager::class.java).cancel(NOTIFY_ACTIVE)
        }
    }
}
