package com.magicconch.survival.walkie

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertisingSet
import android.bluetooth.le.AdvertisingSetCallback
import android.bluetooth.le.AdvertisingSetParameters
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.beacon.ScanStartLimiter
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * 비콘에 실리는 정해진 값의 코드. 문자열 대신 작은 정수로 보내고, 첫 바이트의 정해진 비트 자리에 싣는다.
 * 코드 번호는 한 번 정하면 바꾸지 않는다(이전 버전과 주고받는 값이다).
 */
data class PresenceStatus(val mode: WalkieEngine.Mode, val hub: Boolean) {
    /** 첫 바이트 아래 3비트: 비트2 연결 방식 코드, 비트1 자리 코드, 비트0 예약(늘 0). */
    fun bits(): Int = (modeCode(mode) shl 2) or ((if (hub) SEAT_HUB else SEAT_SPOKE) shl 1)

    companion object {
        const val MODE_BLE = 0
        const val MODE_NEARBY = 1
        const val SEAT_SPOKE = 0
        const val SEAT_HUB = 1
        const val MASK = 0b111

        private fun modeCode(mode: WalkieEngine.Mode): Int = when (mode) {
            WalkieEngine.Mode.BLE -> MODE_BLE
            WalkieEngine.Mode.NEARBY -> MODE_NEARBY
        }

        fun of(bits: Int): PresenceStatus = PresenceStatus(
            mode = if ((bits shr 2) and 1 == MODE_NEARBY) WalkieEngine.Mode.NEARBY else WalkieEngine.Mode.BLE,
            hub = (bits shr 1) and 1 == SEAT_HUB,
        )
    }
}

/** 들은 신호의 보낸 사람과 그 사람의 상태. */
data class Presence(val peer: WalkiePeer, val status: PresenceStatus)

/**
 * 채널에 있는 기기가 연결 없이 알리는 "나 여기 있음" 신호의 내용. 광고 한 패킷(31바이트)에 다 들어가게 맞춘다.
 * 자리마다 쓰임이 정해져 있다(27바이트):
 *
 * ```
 * 0      1 1 0 0 1 m h 0   앞 5비트는 늘 11001(표식). m=연결 방식 코드, h=자리 코드, 끝 비트는 예약
 * 1..2   채널 꼬리표
 * 3..6   시간대마다 섞은 기기 ID
 * 7..10  인증값
 * 11..26 암호화한 이름(16바이트, 남는 자리는 0)
 * ```
 *
 * 연결 방식(BLE/Nearby)과 자리(중심/참가)처럼 가짓수가 정해진 값은 문자열이 아니라 코드로 첫 바이트에 싣는다.
 * 그래서 표식과 정해진 값이 한 바이트에 같이 들어가고 이름에 16바이트가 온전히 남는다.
 * 스캔 필터는 표식 5비트만 보고(마스크 [FIRST_MASK]) 코드 비트는 값에 상관없이 받는다.
 * 코드 비트는 암호화하지 않지만 인증값에 포함되어, 고쳐 쓰면 버려진다. 스캔 응답을 쓰지 않으므로
 * 듣는 쪽이 되묻지 않아도(수동 스캔) 한 번에 읽힌다. 이름 길이가 드러나지 않게 늘 같은 크기로 채운다.
 *
 * 이름은 채널 코드에서 만든 키로 감싸므로 코드를 모르면 읽지도 지어내지도 못한다.
 * 인증값에는 보낸 시각의 시간대([SLOT_MS] 단위)가 들어가서, 엿들은 신호를 나중에 다시 틀어도 앞뒤 한 칸이 지나면 버려진다.
 * 그 대신 두 기기의 시계가 한 시간 넘게 어긋나 있으면 서로 보이지 않는다.
 * 기기 ID도 시간대마다 다르게 섞어 싣는다. 그대로 실으면 코드를 모르는 사람도 같은 값을 따라가며 한 기기를 몇 시간이고 쫓을 수 있다.
 * 같은 시간대 안에서는 신호가 그대로라 그 한 시간 동안은 같은 기기임이 드러난다.
 */
object PresenceCodec {
    /** 첫 바이트의 표식(앞 5비트). 같은 회사 ID를 쓰는 비콘(0xC5)·거리 측정(0xC6, 0xC7) 신호와 겹치지 않는 값. */
    const val MAGIC = 0xC8
    const val FIRST_MASK = 0xF8
    const val MAX_NICK_BYTES = 16
    const val SIZE = 11 + MAX_NICK_BYTES
    const val SLOT_MS = 3_600_000L
    private const val TAG_BYTES = 4
    private const val SHUFFLE_ROUNDS = 4

    /** 신호 맨 앞 3바이트의 비교값(마스크는 [PREFIX_MASK]). 스캔 필터가 이것으로 채널을 거른다. 꼬리표는 2바이트라 드물게 다른 채널과 겹치고, 그때는 인증값이 가른다. */
    fun prefix(code: String): ByteArray {
        val tag = WalkieChannel.presenceTag(code)
        return byteArrayOf(MAGIC.toByte(), (tag shr 8).toByte(), tag.toByte())
    }

    val PREFIX_MASK: ByteArray = byteArrayOf(FIRST_MASK.toByte(), -1, -1)

    private fun isPresence(payload: ByteArray): Boolean = payload.size == SIZE && (payload[0].toInt() and FIRST_MASK) == MAGIC

    /** 신호에 적힌 채널 꼬리표. 이 신호가 아니면 null. */
    fun channelTag(payload: ByteArray): Int? =
        if (!isPresence(payload)) null
        else ((payload[1].toInt() and 0xFF) shl 8) or (payload[2].toInt() and 0xFF)

    fun slotOf(nowMs: Long): Long = Math.floorDiv(nowMs, SLOT_MS)

    fun seal(code: String, peer: WalkiePeer, nowMs: Long, status: PresenceStatus = PresenceStatus(WalkieEngine.Mode.BLE, hub = false)): ByteArray {
        val key = WalkieChannel.presenceKey(code)
        val slot = slotOf(nowMs)
        val bits = status.bits()
        val sealed = crypt(key, peer.id, slot, fit(peer.nick))
        val mac = macOf(key)
        val prefix = prefix(code)
        return ByteBuffer.allocate(SIZE)
            .put((prefix[0].toInt() or bits).toByte()).put(prefix, 1, 2)
            .putInt(shuffle(mac, peer.id, slot, forward = true)).put(tag(mac, peer.id, slot, bits, sealed)).put(sealed).array()
    }

    /** 다른 채널의 신호이거나 손상됐거나 너무 오래된 것이면 null. */
    fun open(code: String, payload: ByteArray, nowMs: Long): Presence? {
        if (channelTag(payload) != WalkieChannel.presenceTag(code)) return null
        val bits = payload[0].toInt() and PresenceStatus.MASK
        val b = ByteBuffer.wrap(payload, 3, payload.size - 3)
        val shuffled = b.getInt()
        val expected = ByteArray(TAG_BYTES).also(b::get)
        val sealed = ByteArray(b.remaining()).also(b::get)
        val key = WalkieChannel.presenceKey(code)
        val mac = macOf(key) // 신호 하나에 여러 번 쓰므로 한 번만 만든다.
        val now = slotOf(nowMs)
        // 시각이 막 넘어갔거나 시계가 조금 어긋난 기기도 읽히게 앞뒤 한 칸까지 받는다.
        for (slot in longArrayOf(now, now - 1, now + 1)) {
            val id = shuffle(mac, shuffled, slot, forward = false)
            if (id == 0 || !MessageDigest.isEqual(expected, tag(mac, id, slot, bits, sealed))) continue
            val nick = crypt(key, id, slot, sealed)
            val name = String(nick, 0, nick.indexOfFirst { it == 0.toByte() }.let { if (it < 0) nick.size else it }, Charsets.UTF_8)
            return Presence(WalkiePeer(id, name), PresenceStatus.of(bits))
        }
        return null
    }

    /**
     * 32비트 ID를 시간대마다 다른 값으로 바꾸고 되돌린다(4단 파이스텔). 키를 알면 되돌릴 수 있고,
     * 모르면 시간대가 다른 두 값이 같은 기기의 것인지 알 수 없다.
     */
    private fun shuffle(mac: Mac, value: Int, slot: Long, forward: Boolean): Int {
        var left = value ushr 16
        var right = value and 0xFFFF
        for (step in 0 until SHUFFLE_ROUNDS) {
            if (forward) {
                val next = left xor round(mac, step, slot, right)
                left = right
                right = next
            } else {
                val before = right xor round(mac, SHUFFLE_ROUNDS - 1 - step, slot, left)
                right = left
                left = before
            }
        }
        return (left shl 16) or right
    }

    // 인증값 계산(29바이트 입력)과 입력 길이가 달라 같은 키를 써도 서로 섞이지 않는다.
    private fun round(mac: Mac, step: Int, slot: Long, half: Int): Int {
        val out = mac.doFinal(ByteBuffer.allocate(11).put(step.toByte()).putLong(slot).putShort(half.toShort()).array())
        return ((out[0].toInt() and 0xFF) shl 8) or (out[1].toInt() and 0xFF)
    }

    /** 글자 중간에서 잘리지 않게 온전한 글자만 담고, 남는 자리는 0으로 채운다. */
    private fun fit(nick: String): ByteArray {
        val out = ByteArrayOutputStream()
        var at = 0
        while (at < nick.length) {
            val next = at + Character.charCount(nick.codePointAt(at))
            val bytes = nick.substring(at, next).toByteArray(Charsets.UTF_8)
            if (out.size() + bytes.size > MAX_NICK_BYTES) break
            out.write(bytes)
            at = next
        }
        return out.toByteArray().copyOf(MAX_NICK_BYTES)
    }

    // CTR은 암호화와 복호화가 같은 연산이다. 기기 ID는 입장할 때마다 새로 뽑는 난수라 같은 키로 같은 (ID, 시간대)에 다른 이름을 감쌀 일이 사실상 없다.
    private fun crypt(key: ByteArray, id: Int, slot: Long, data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, 0, 16, "AES"), IvParameterSpec(ByteBuffer.allocate(16).putInt(id).putLong(slot).array()))
        return cipher.doFinal(data)
    }

    /** 인증과 ID 섞기에 쓰는 키(뒤 16바이트)로 준비한 계산기. doFinal을 부를 때마다 처음 상태로 돌아가 다시 쓸 수 있다. */
    private fun macOf(key: ByteArray): Mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, 16, 16, "HmacSHA256")) }

    private fun tag(mac: Mac, id: Int, slot: Long, bits: Int, sealed: ByteArray): ByteArray {
        mac.update(ByteBuffer.allocate(13).putInt(id).putLong(slot).put(bits.toByte()).array())
        return mac.doFinal(sealed).copyOf(TAG_BYTES)
    }
}

/**
 * 채널별로 최근에 신호가 들린 사람들. 한동안 들리지 않으면 뺀다.
 * 신호는 절전 중인 기기에서 더 드물게 나오므로, 몇 번 놓쳐도 이름이 깜빡이지 않을 만큼 [ttlMs]를 둔다.
 */
class PresenceRoster(
    private val clock: () -> Long,
    private val ttlMs: Long = 30_000L,
    private val rejoinMs: Long = 8_000L,
) {
    private class Entry(val nick: String, var expiresAt: Long, val status: PresenceStatus, val heardAt: Long)

    private val heard = HashMap<Pair<String, Int>, Entry>()

    fun heard(channel: String, peer: WalkiePeer, status: PresenceStatus = PresenceStatus(WalkieEngine.Mode.BLE, hub = false)) {
        val now = clock()
        val key = channel to peer.id
        if (key !in heard) {
            // 나갔다 다시 들어오면 ID가 새로 뽑혀 같은 사람이 둘로 보인다. 같은 이름의 예전 항목은 곧 다시 들리지 않으면 뺀다.
            // 이름만 같은 다른 사람이라면 그 사이에 신호가 다시 들려 수명이 되돌아온다.
            heard.forEach { (other, entry) ->
                if (other.first == channel && entry.nick == peer.nick) entry.expiresAt = minOf(entry.expiresAt, now + rejoinMs)
            }
        }
        heard[key] = Entry(peer.nick, now + ttlMs, status, now)
    }

    /**
     * 채널 → [withinMs] 안에 들린 사람과 그 상태. 이름 목록보다 짧은 시간만 본다.
     * 다른 방식으로 옮겨 간 사람의 예전 신호가 수명 동안 남아 있어, 그것을 따라가지 않게 하려는 것이다.
     */
    fun recent(withinMs: Long): Map<String, List<Presence>> {
        val since = clock() - withinMs
        return heard.entries
            .filter { it.value.heardAt >= since }
            .groupBy({ it.key.first }, { Presence(WalkiePeer(it.key.second, it.value.nick), it.value.status) })
            .mapValues { (_, list) -> list.sortedBy { it.peer.id } }
    }

    fun prune() {
        val now = clock()
        heard.values.removeAll { now >= it.expiresAt }
    }

    fun retain(channels: Set<String>) {
        heard.keys.removeAll { it.first !in channels }
    }

    fun clear() = heard.clear()

    /** 채널 → 이름 목록. 화면에서 순서가 흔들리지 않게 이름순으로 둔다. */
    fun snapshot(): Map<String, List<String>> = heard.entries
        .groupBy({ it.key.first }, { it.key.second to it.value.nick })
        .mapValues { (_, peers) -> peers.sortedWith(compareBy({ it.second }, { it.first })).map { it.second } }
}

/**
 * 채널 신호를 언제 듣기 시작하고 멈출지 정한다. 안드로이드를 모르는 순수한 부분이라 시계·타이머·무선을 바꿔 끼워 시험한다.
 * 한 스레드에서만 호출한다.
 */
class PresenceWatcher(
    private val clock: () -> Long,
    private val wallClock: () -> Long,
    private val timer: Timer,
    private val radio: Radio,
    private val limiter: ScanStartLimiter,
    private val onChange: () -> Unit,
) {
    interface Timer {
        /** 같은 [task]를 다시 걸 때는 [cancel]로 앞의 것을 먼저 지운 뒤 부른다. */
        fun schedule(task: Runnable, delayMs: Long)
        fun cancel(task: Runnable)
    }

    interface Radio {
        /** 권한이 있고 블루투스가 켜져 있어 스캔을 걸 수 있으면 true. */
        fun ready(): Boolean

        /** [codes] 채널의 신호를 듣기 시작한다. 들린 신호와 실패는 돌려준 값을 붙여 [heard], [scanFailed]로 알린다. 못 걸었으면 null. */
        fun start(codes: List<String>): Any?
        fun stop(scan: Any)
        fun listenForBluetooth(on: Boolean)
    }

    /** 지금 실제로 듣고 있으면 true. */
    var watching = false
        private set

    /** 내가 내보내는 신호의 ID. 내 이름이 남의 목록처럼 뜨지 않게 거른다. */
    var ignoreId = 0

    private val roster = PresenceRoster(clock)
    private var codes: List<String> = emptyList()
    private var byTag: Map<Int, List<String>> = emptyMap()
    private var wanted = false
    private var pending = false
    private var scan: Any? = null
    private var lastStartAt: Long? = null
    private var heardSinceCheck = false

    fun snapshot(): Map<String, List<String>> = roster.snapshot()

    fun recent(withinMs: Long): Map<String, List<Presence>> = roster.recent(withinMs)

    /** [channels]의 신호를 듣는다. 이미 같은 목록을 듣고 있으면 아무 일도 하지 않는다. */
    fun watch(channels: List<String>) {
        timer.cancel(release) // 화면 회전처럼 잠깐 벗어났다 돌아온 것이면 듣던 것을 그대로 잇는다.
        val next = channels.map(WalkieChannel::normalize).filter { it.isNotEmpty() }.distinct().sorted()
        val same = wanted && next == codes
        if (!wanted) {
            wanted = true
            radio.listenForBluetooth(true)
            timer.cancel(prune)
            timer.schedule(prune, PRUNE_MS)
        }
        // 블루투스가 꺼져 있었거나 권한이 없어 시작하지 못했다면 같은 목록이어도 다시 시도한다.
        if (same && (watching || pending)) return
        codes = next
        byTag = next.groupBy(WalkieChannel::presenceTag)
        roster.retain(next.toSet())
        scheduleRestart(0L)
        onChange()
    }

    /** 곧바로 멈추지 않는다. 화면이 다시 만들어지는 동안 목록이 비었다가 채워지는 일과 스캔 시작 횟수를 아낀다. */
    fun unwatch() {
        timer.cancel(release)
        timer.schedule(release, LINGER_MS)
    }

    /** 듣던 스캔이 실패했다. 너무 잦은 시작으로 막힌 것일 수 있으니 시스템의 30초 창이 지난 뒤 다시 건다. */
    fun scanFailed(from: Any) {
        if (from !== scan) return // 이미 버린 스캔의 뒤늦은 사건
        scan = null
        watching = false
        timer.cancel(revive)
        if (wanted) scheduleRestart(FAILED_RETRY_MS)
        onChange()
    }

    /** 블루투스를 끄면 시스템이 스캔을 말없이 버린다. */
    fun bluetoothOff() {
        scan = null
        watching = false
        timer.cancel(revive)
        onChange()
    }

    fun bluetoothOn() = retry()

    /** 스캔을 걸 수 있는 조건(블루투스, 위치 설정)이 바뀌었다. 걸 수 있으면 다시 걸고, 없게 됐으면 멈춘다. */
    fun retry() {
        if (wanted) scheduleRestart(0L)
    }

    fun heard(from: Any, payload: ByteArray) {
        if (from !== scan) return
        val tag = PresenceCodec.channelTag(payload) ?: return
        val now = wallClock()
        for (code in byTag[tag].orEmpty()) {
            val presence = PresenceCodec.open(code, payload, now) ?: continue
            val peer = presence.peer
            heardSinceCheck = true
            if (peer.id != ignoreId) {
                roster.heard(code, peer, presence.status)
                onChange()
            }
            return
        }
    }

    private fun scheduleRestart(atLeastMs: Long) {
        pending = true
        timer.cancel(restart)
        val sinceLast = lastStartAt?.let { it + MIN_RESTART_MS - clock() } ?: 0L
        timer.schedule(restart, maxOf(atLeastMs, sinceLast, 0L))
    }

    private val restart = Runnable {
        pending = false
        if (!wanted || codes.isEmpty() || !radio.ready()) stopScan() else {
            val now = clock()
            // 접속자 표시는 없어도 되는 기능이다. 무전 연결·메신저·비콘이 쓸 시작 횟수를 남기고 양보한다.
            // 기다리는 동안에는 듣던 스캔을 끊지 않는다. 새로 넣은 채널만 조금 늦게 보인다.
            val wait = limiter.waitMs(now, RESERVED_STARTS)
            if (wait > 0) scheduleRestart(wait) else {
                stopScan()
                limiter.record(now)
                lastStartAt = now
                scan = radio.start(codes)
                watching = scan != null
                heardSinceCheck = false
                if (scan == null) scheduleRestart(FAILED_RETRY_MS) else timer.schedule(revive, SILENT_RESTART_MS)
            }
        }
        onChange()
    }

    /**
     * 앱이 스캔을 너무 자주 시작하면 시스템은 실패를 알리지 않고 결과만 끊는다. 미루지 않는 스캔(무전 연결, 메신저)이 몰리면 그럴 수 있다.
     * 한참 아무것도 들리지 않으면 정말 아무도 없는 것인지 막힌 것인지 알 수 없으니 스캔을 다시 걸어 본다.
     */
    private val revive = object : Runnable {
        override fun run() {
            if (scan == null) return
            if (heardSinceCheck) {
                heardSinceCheck = false
                timer.schedule(this, SILENT_RESTART_MS)
            } else scheduleRestart(0L)
        }
    }

    private val release = Runnable {
        wanted = false
        pending = false
        timer.cancel(restart)
        timer.cancel(prune)
        stopScan()
        radio.listenForBluetooth(false)
        roster.clear()
        onChange()
    }

    /** 듣기를 원하는 동안 계속 돈다. 스캔이 멈춰 있어도 오래된 이름은 빠져야 한다. */
    private val prune = object : Runnable {
        override fun run() {
            roster.prune()
            onChange()
            if (wanted) timer.schedule(this, PRUNE_MS)
        }
    }

    private fun stopScan() {
        val current = scan ?: return
        scan = null
        watching = false
        timer.cancel(revive)
        radio.stop(current)
    }

    companion object {
        const val PRUNE_MS = 5_000L

        /** 스캔을 자주 다시 시작하면 시스템이 막는다. 채널을 연달아 추가해도 이보다 자주 다시 걸지 않는다. */
        const val MIN_RESTART_MS = 10_000L
        const val FAILED_RETRY_MS = 30_000L
        const val LINGER_MS = 3_000L
        const val SILENT_RESTART_MS = 300_000L
        const val RESERVED_STARTS = 1
    }
}

/**
 * 채널에 누가 있는지 연결 없이 알아보는 기능의 안드로이드 쪽. 채널에 들어간 기기는 [startBeacon]으로 자기 이름을 계속 알리고,
 * 무전기 화면은 [watch]로 저장된 채널들의 신호를 한꺼번에 듣는다. BLE가 닿는 거리의 기기만 보인다.
 * 메인 스레드에서만 호출한다. 실패해도 무전 자체에는 영향이 없으므로 조용히 넘어간다.
 */
@SuppressLint("MissingPermission") // 권한은 canScan과 채널 입장 전 확인으로 걸러지고, 호출은 예외를 처리한다.
object WalkiePresence {
    private const val COMPANY_ID = 0xFFFF // 시험·미등록 용도로 예약된 값

    // 0.625ms 단위. 절전 스캔은 5초마다 0.5초만 들으므로 평소에는 그 안에 한 번은 들리게 500ms로 낸다.
    private const val BEACON_INTERVAL = 800
    private const val BEACON_INTERVAL_SAVER = 1280 // 800ms. 가끔 한 번씩 놓치지만 PresenceRoster의 수명이 그만큼 길다.
    private const val RESEAL_MARGIN_MS = 2_000L
    private const val REBEACON_DELAY_MS = 4_000L

    /** 정규화한 채널 코드 → 근처에서 들린 이름들. */
    var nearby by mutableStateOf<Map<String, List<String>>>(emptyMap())
        private set

    /** 정규화한 채널 코드 → 방금([RECENT_MS] 안에) 들린 사람과 그 사람의 연결 방식·자리. */
    var recent by mutableStateOf<Map<String, List<Presence>>>(emptyMap())
        private set

    /** 절전 스캔은 5초마다 잠깐만 들으므로 두세 번은 들을 수 있는 길이로 둔다. */
    const val RECENT_MS = 12_000L

    /** 지금 실제로 듣고 있으면 true. */
    var watching by mutableStateOf(false)
        private set

    /** 위치 설정이 꺼져 있어 듣지 못하는 중이면 true([needsLocation]). 화면이 안내를 띄운다. */
    var locationOff by mutableStateOf(false)
        private set

    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null

    private val watcher = PresenceWatcher(
        clock = SystemClock::elapsedRealtime,
        wallClock = System::currentTimeMillis,
        timer = object : PresenceWatcher.Timer {
            override fun schedule(task: Runnable, delayMs: Long) { main.postDelayed(task, delayMs) }
            override fun cancel(task: Runnable) = main.removeCallbacks(task)
        },
        radio = object : PresenceWatcher.Radio {
            override fun ready(): Boolean = app?.let { canScan(it) && !needsLocation(it) && adapter(it)?.bluetoothLeScanner != null } == true

            override fun start(codes: List<String>): Any? {
                val scanner = app?.let(::adapter)?.bluetoothLeScanner ?: return null
                val filters = codes.map {
                    ScanFilter.Builder().setManufacturerData(COMPANY_ID, PresenceCodec.prefix(it), PresenceCodec.PREFIX_MASK).build()
                }
                // 음성이 오가는 연결을 방해하지 않도록 가장 약한 스캔만 쓴다.
                val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build()
                val listener = Listener()
                return listener.takeIf { runCatching { scanner.startScan(filters, settings, it) }.isSuccess }
            }

            override fun stop(scan: Any) {
                app?.let { ctx -> runCatching { adapter(ctx)?.bluetoothLeScanner?.stopScan(scan as ScanCallback) } }
            }

            override fun listenForBluetooth(on: Boolean) {
                watcherListens = on
                syncBluetoothReceiver()
            }
        },
        limiter = ScanStartLimiter.shared,
        onChange = ::publish,
    )

    fun on(code: String): List<String> = nearby[WalkieChannel.normalize(code)].orEmpty()

    fun canScan(ctx: Context): Boolean =
        ContextCompat.checkSelfPermission(ctx, scanPermission()) == PackageManager.PERMISSION_GRANTED

    /** BLE 스캔은 Android 12부터 위치 권한 없이 된다. */
    fun scanPermission(): String =
        if (Build.VERSION.SDK_INT >= 31) Manifest.permission.BLUETOOTH_SCAN else Manifest.permission.ACCESS_FINE_LOCATION

    /** Android 11까지는 권한이 있어도 기기의 위치 설정이 꺼져 있으면 스캔 결과가 하나도 오지 않는다. */
    fun needsLocation(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 31 || !canScan(ctx)) return false
        val manager = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
        return !LocationManagerCompat.isLocationEnabled(manager)
    }

    private fun checkLocation() {
        val off = app?.let(::needsLocation) == true
        if (off != locationOff) locationOff = off
    }

    private fun adapter(ctx: Context): BluetoothAdapter? =
        (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter?.takeIf { runCatching { it.isEnabled }.getOrDefault(false) }

    // ---------- 듣기 ----------

    fun watch(ctx: Context, codes: List<String>) {
        app = ctx.applicationContext
        checkLocation()
        watcher.watch(codes)
    }

    fun unwatch() = watcher.unwatch()

    private fun publish() {
        val now = watcher.snapshot()
        if (now != nearby) nearby = now
        val fresh = watcher.recent(RECENT_MS)
        if (fresh != recent) recent = fresh
        if (watcher.watching != watching) watching = watcher.watching
    }

    /** 스캔을 시작할 때마다 새로 만들어, 지난 스캔의 뒤늦은 사건이 지금 스캔의 상태를 건드리지 못하게 한다. */
    private class Listener : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val payload = result.scanRecord?.getManufacturerSpecificData(COMPANY_ID) ?: return
            main.post { watcher.heard(this, payload) }
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach { onScanResult(0, it) }

        override fun onScanFailed(errorCode: Int) {
            main.post { watcher.scanFailed(this) }
        }
    }

    /** 블루투스를 껐다 켜면 시스템이 스캔과 광고를 말없이 버린다. 꺼지면 상태를 바로잡고 켜지면 다시 듣고 다시 알린다. */
    private val bluetoothState = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == LocationManager.MODE_CHANGED_ACTION) {
                // 알림창의 빠른 설정으로 위치를 켜고 끄면 화면은 그 사실을 모른다.
                checkLocation()
                watcher.retry()
                return
            }
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                    watcher.bluetoothOff()
                    main.removeCallbacks(rebeacon)
                    dropBeacon()
                }
                BluetoothAdapter.STATE_ON -> {
                    watcher.bluetoothOn()
                    // 무전 연결용 광고가 먼저 자리를 잡도록 조금 기다렸다 올린다.
                    main.removeCallbacks(rebeacon)
                    if (wish != null) main.postDelayed(rebeacon, REBEACON_DELAY_MS)
                }
            }
        }
    }
    private var bluetoothListening = false
    private var watcherListens = false

    /** 듣는 중이거나 알리는 중이면 블루투스가 꺼지고 켜지는 것을 지켜본다. */
    private fun syncBluetoothReceiver() {
        val ctx = app ?: return
        val on = watcherListens || wish != null
        if (on == bluetoothListening) return
        bluetoothListening = on
        runCatching {
            if (on) {
                val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
                if (Build.VERSION.SDK_INT < 31) filter.addAction(LocationManager.MODE_CHANGED_ACTION)
                ContextCompat.registerReceiver(ctx, bluetoothState, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            }
            else ctx.unregisterReceiver(bluetoothState)
        }
    }

    // ---------- 알리기 ----------

    private class Beacon(
        val ctx: Context,
        val code: String,
        val me: WalkiePeer,
        val status: PresenceStatus,
        val advertiser: BluetoothLeAdvertiser,
        val callback: AdvertisingSetCallback,
        val saver: Boolean,
        var slot: Long,
    ) {
        var set: AdvertisingSet? = null
    }

    /** 알리고 싶은 내용. 광고가 실제로 떠 있는지([beacon])와 따로 기억해 블루투스가 다시 켜지면 되살린다. */
    private class Wish(val ctx: Context, val code: String, val me: WalkiePeer, val status: PresenceStatus)

    private var wish: Wish? = null
    private val rebeacon = Runnable {
        // 거리 우선 모드는 연결용 광고와 서버도 함께 사라졌다. 이름만 되살리면 채널에 있는 것처럼 보이는데 아무도 붙지 못하므로,
        // 엔진이 채널을 처음부터 다시 세우게 하고 신호는 그 과정에서 다시 올라오게 둔다.
        if (!WalkieEngine.bluetoothRestored()) wish?.takeIf { beacon == null }?.let { startBeacon(it.ctx, it.code, it.me, it.status) }
    }
    private var beacon: Beacon? = null
    private var powerWatch: Job? = null
    private val resealAlarm = AlarmManager.OnAlarmListener {
        refreshBeacon()
        // 시계가 뒤로 돌려져 시간대가 그대로였더라도 다음 알람은 꼭 다시 건다.
        beacon?.let { scheduleReseal(it.ctx, System.currentTimeMillis()) }
    }

    private fun saverOn(ctx: Context): Boolean = (ctx.applicationContext as? SurvivalApp)?.power?.isActive == true

    private fun beaconData(code: String, me: WalkiePeer, status: PresenceStatus, nowMs: Long): AdvertiseData = AdvertiseData.Builder()
        .setIncludeDeviceName(false)
        .setIncludeTxPowerLevel(false)
        .addManufacturerData(COMPANY_ID, PresenceCodec.seal(code, me, nowMs, status))
        .build()

    /**
     * 연결도 되묻기도 받지 않는 광고 한 패킷에 암호화한 이름을 실어 내보낸다.
     * 광고 자리가 모자란 기기에서는 시작하지 못하고, 그때는 다른 사람 화면에 이름만 보이지 않는다.
     * 절전 중에는 더 드물고 약하게 낸다.
     */
    fun startBeacon(ctx: Context, code: String, me: WalkiePeer, status: PresenceStatus) {
        stopBeacon()
        val appCtx = ctx.applicationContext
        app = appCtx
        wish = Wish(appCtx, code, me, status)
        syncBluetoothReceiver()
        val advertiser = adapter(appCtx)?.bluetoothLeAdvertiser ?: return
        val saver = saverOn(appCtx)
        val now = System.currentTimeMillis()
        val params = AdvertisingSetParameters.Builder()
            .setLegacyMode(true)
            .setConnectable(false)
            .setScannable(false)
            .setInterval(if (saver) BEACON_INTERVAL_SAVER else BEACON_INTERVAL)
            .setTxPowerLevel(if (saver) AdvertisingSetParameters.TX_POWER_MEDIUM else AdvertisingSetParameters.TX_POWER_HIGH)
            .build()
        val callback = object : AdvertisingSetCallback() {
            override fun onAdvertisingSetStarted(set: AdvertisingSet?, txPower: Int, status: Int) {
                main.post {
                    val mine = beacon?.takeIf { it.callback === this } ?: return@post
                    // 광고 자리가 없으면 실패로 온다. 켜지지 않은 신호를 켜진 것으로 들고 있지 않는다.
                    if (status != ADVERTISE_SUCCESS || set == null) dropBeacon() else {
                        mine.set = set
                        refreshBeacon() // 켜지는 사이에 시간대가 넘어갔을 수 있다.
                    }
                }
            }

            override fun onAdvertisingDataSet(set: AdvertisingSet?, status: Int) {
                if (status == ADVERTISE_SUCCESS) return
                // 새로 감싼 내용이 실리지 않았다. 옛 내용이 계속 나가면 곧 아무에게도 읽히지 않으니 광고를 다시 올린다.
                main.post { beacon?.takeIf { it.callback === this }?.let { startBeacon(it.ctx, it.code, it.me, it.status) } }
            }
        }
        if (runCatching { advertiser.startAdvertisingSet(params, beaconData(code, me, status, now), null, null, null, callback) }.isFailure) return
        beacon = Beacon(appCtx, code, me, status, advertiser, callback, saver, PresenceCodec.slotOf(now))
        watcher.ignoreId = me.id
        scheduleReseal(appCtx, now)
        // 절전이 켜지거나 꺼지면 세기와 간격을 바로 바꾼다.
        (appCtx as? SurvivalApp)?.let { survival ->
            powerWatch = survival.appScope.launch { survival.power.active.drop(1).collect { refreshBeacon() } }
        }
    }

    /**
     * 시간대가 바뀌었으면 신호를 새로 감싸고, 절전 상태가 바뀌었으면 신호를 다시 올린다. 바뀐 것이 없으면 아무 일도 없다.
     * 시간대마다 깨우는 알람이 부르고, 시계를 손으로 바꾼 경우를 위해 무전이 오갈 때도 불린다.
     */
    fun refreshBeacon() {
        val current = beacon ?: return
        val now = System.currentTimeMillis()
        if (saverOn(current.ctx) != current.saver) {
            startBeacon(current.ctx, current.code, current.me, current.status)
            return
        }
        val slot = PresenceCodec.slotOf(now)
        val set = current.set
        if (slot == current.slot || set == null) return
        if (runCatching { set.setAdvertisingData(beaconData(current.code, current.me, current.status, now)) }.isSuccess) {
            current.slot = slot
            scheduleReseal(current.ctx, now)
        } else {
            startBeacon(current.ctx, current.code, current.me, current.status)
        }
    }

    /** 다음 시간대가 시작되면 기기가 자고 있어도 깨워 신호를 새로 감싼다. 듣는 쪽이 앞뒤 한 칸을 받아 주므로 조금 늦어도 된다. */
    private fun scheduleReseal(ctx: Context, nowMs: Long) {
        val alarm = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val untilNext = PresenceCodec.SLOT_MS - Math.floorMod(nowMs, PresenceCodec.SLOT_MS) + RESEAL_MARGIN_MS
        alarm.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + untilNext, "magicconch:walkie-presence", resealAlarm, main)
    }

    fun stopBeacon() {
        wish = null
        main.removeCallbacks(rebeacon)
        dropBeacon()
        syncBluetoothReceiver()
    }

    /** 떠 있는 광고만 내린다. 알리려던 내용은 남겨 두어 블루투스가 다시 켜지면 되살린다. */
    private fun dropBeacon() {
        val current = beacon ?: return
        beacon = null
        watcher.ignoreId = 0
        powerWatch?.cancel()
        powerWatch = null
        (current.ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager)?.cancel(resealAlarm)
        runCatching { current.advertiser.stopAdvertisingSet(current.callback) }
    }
}
