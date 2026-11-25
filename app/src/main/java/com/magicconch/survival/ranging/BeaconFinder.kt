package com.magicconch.survival.ranging

import android.os.SystemClock
import android.util.Log
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.beacon.BeaconType
import com.magicconch.survival.beacon.BeaconUwb
import com.magicconch.survival.beacon.Sighting
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class UwbLinkState { OFF, CONNECTING, ACTIVE }

data class FindUi(val targetId: Int, val sighting: Sighting?, val guidance: PeerGuidance, val uwbLink: UwbLinkState)

/**
 * 받은 비콘 하나를 찾아가는 동안의 안내. 찾기 화면이 보일 때만 돌아 배터리를 쓰지 않는다.
 * 위치와 신호 세기는 받은 광고에서 얻고, 상대가 SOS이고 양쪽에 UWB가 있으면 측정을 요청한다.
 */
class BeaconFinder(private val app: SurvivalApp) {
    private val _state = MutableStateFlow<FindUi?>(null)
    val state: StateFlow<FindUi?> = _state

    private var job: Job? = null
    private var tracker = PeerTracker()
    private var sighting: Sighting? = null
    private var link = UwbLinkState.OFF

    fun start(targetId: Int) {
        stop()
        tracker = PeerTracker()
        sighting = null
        link = UwbLinkState.OFF
        app.beacon.setHighRateScan(true)
        job = app.appScope.launch {
            launch { collectSightings(targetId) }
            launch { uwbLoop(targetId) }
            while (true) {
                publish(targetId)
                // 화면이 보고 있지 않으면 안내를 자주 새로 낼 이유가 없다. 화면이 열리면 바로 새로 낸다.
                if (_state.subscriptionCount.value > 0) delay(PUBLISH_MS)
                else kotlinx.coroutines.withTimeoutOrNull(IDLE_PUBLISH_MS) { _state.subscriptionCount.first { it > 0 } }
            }
        }
    }

    fun stop() {
        val running = job ?: return
        job = null
        running.cancel()
        app.beacon.stopExtraAdvert(ADVERT_KEY)
        app.beacon.setHighRateScan(false)
        _state.value = null
    }

    private suspend fun collectSightings(targetId: Int) {
        var lastSeen = 0L
        app.beacon.sightings.collect { list ->
            val s = list.firstOrNull { it.id == targetId } ?: return@collect
            sighting = s
            if (s.lastSeen != lastSeen) {
                lastSeen = s.lastSeen
                // 위성이 대신 보낸 신호의 세기는 위성 쪽을 가리킨다. 좌표로만 안내한다.
                if (!s.relayed) tracker.onRssi(s.rssi, s.lastSeen)
            }
            tracker.onPosition(s.lat, s.lon, s.accuracyM?.toFloat(), s.fixTime)
        }
    }

    private fun publish(targetId: Int) {
        val fix = app.location.fix.value
        val now = System.currentTimeMillis()
        _state.value = FindUi(targetId, sighting, tracker.snapshot(fix?.lat, fix?.lon, fix?.accuracy, now), link)
    }

    private suspend fun uwbLoop(targetId: Int) {
        while (true) {
            val s = sighting
            if (UwbSupport.usable(app) && s != null && s.type == BeaconType.SOS && s.uwb != null) {
                try {
                    attempt(targetId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) { // 라이브러리가 기기·상태에 따라 여러 예외를 던진다. 신호 세기 안내는 계속된다.
                    Log.w(TAG, "uwb attempt failed", e)
                } finally {
                    app.beacon.stopExtraAdvert(ADVERT_KEY)
                    link = UwbLinkState.OFF
                }
                delay(RETRY_MS)
            } else {
                delay(WAIT_CAPABLE_MS)
            }
        }
    }

    private suspend fun attempt(targetId: Int) {
        val scope = UwbLink.controller(app) ?: return
        val addr = UwbLink.addressOf(scope) ?: return
        val channel = scope.uwbComplexChannel
        val params = UwbParams(UwbParams.newSessionId(), channel.channel, channel.preambleIndex, UwbParams.newKey(), addr)
        link = UwbLinkState.CONNECTING
        app.beacon.startExtraAdvert(ADVERT_KEY, FindInviteCodec.encode(targetId, params), fast = true, fullPower = true)
        val peer = withTimeoutOrNull(ANSWER_WAIT_MS) {
            app.beacon.sightings.mapNotNull { list ->
                list.firstOrNull { it.id == targetId }?.uwb?.let { answerAddr(it, params) }
            }.first()
        } ?: return
        app.beacon.stopExtraAdvert(ADVERT_KEY)
        UwbLink.collectUntilIdle(scope.prepareSession(UwbLink.parameters(params, listOf(peer))), IDLE_MS) { _, reading ->
            link = UwbLinkState.ACTIVE
            tracker.onUwb(reading, System.currentTimeMillis())
        }
    }

    private fun answerAddr(answer: BeaconUwb, params: UwbParams): Int? =
        answer.addr.takeIf { answer.sessionTag == params.tag }

    private companion object {
        const val TAG = "BeaconFinder"
        const val ADVERT_KEY = "find_invite"
        const val PUBLISH_MS = 500L
        const val IDLE_PUBLISH_MS = 3_000L
        const val WAIT_CAPABLE_MS = 3_000L
        const val ANSWER_WAIT_MS = 45_000L
        const val RETRY_MS = 20_000L
        const val IDLE_MS = 20_000L
    }
}

/**
 * SOS 기기 쪽. 찾는 사람의 요청 광고를 받으면 UWB 세션을 열고, 내 주소를 비콘 광고로 알려 준다.
 * 모르는 사람의 요청이므로 한 번에 한 명, 시간 제한을 두어 전지를 묶어 두지 못하게 한다.
 */
class SosResponder(private val app: SurvivalApp) {
    private var job: Job? = null
    private var lastSession = 0
    private var cooldownUntil = 0L

    fun onInvite(params: UwbParams) {
        if (job?.isActive == true || params.sessionId == lastSession) return
        if (SystemClock.elapsedRealtime() < cooldownUntil || !UwbSupport.usable(app)) return
        lastSession = params.sessionId
        job = app.appScope.launch { serve(params) }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private suspend fun serve(params: UwbParams) {
        try {
            val scope = UwbLink.controlee(app) ?: return
            val addr = UwbLink.addressOf(scope) ?: return
            app.beacon.setUwbAnswer(BeaconUwb(addr, params.tag))
            withTimeoutOrNull(MAX_SESSION_MS) {
                val flow = scope.prepareSession(UwbLink.parameters(params, listOf(params.controllerAddr)))
                UwbLink.collectUntilIdle(flow, IDLE_MS) { _, _ -> }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "uwb response failed", e)
        } finally {
            cooldownUntil = SystemClock.elapsedRealtime() + COOLDOWN_MS
            app.beacon.setUwbAnswer(null)
        }
    }

    private companion object {
        const val TAG = "SosResponder"
        const val IDLE_MS = 60_000L
        const val MAX_SESSION_MS = 30 * 60_000L
        const val COOLDOWN_MS = 5_000L
    }
}
