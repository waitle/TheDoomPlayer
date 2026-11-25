package com.magicconch.survival.satellite

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/**
 * 실시간 보기의 영상 채널 형식. 블루투스 L2CAP 채널 위로 길이가 붙은 암호 덩어리를 주고받는다.
 *
 * 키는 메시의 1:1 암호 메시지([SatMsg.LiveStart])로 한 번만 쓰고 버린다. 채널 번호(PSM)는 누구나 붙어 볼 수 있으므로,
 * 붙은 쪽이 처음 보내는 확인 덩어리를 이 키로 열 수 있어야 영상을 보낸다. 덩어리마다 방향과 순번으로 논스를 만들어
 * 같은 논스가 다시 쓰이지 않고, 끼워 넣거나 순서를 바꾼 덩어리는 열리지 않는다.
 */
object LiveWire {
    const val KEY_BYTES = 32
    const val DIR_HOST = 1
    const val DIR_VIEWER = 2
    /** 한 덩어리 상한. 640×480 JPEG 한 장은 이보다 훨씬 작다. 상대가 큰 길이를 보내 메모리를 잡지 못하게 한다. */
    const val MAX_FRAME = 256 * 1024
    private const val TAG_BITS = 128
    private val AUTH = "MCLIVE1".toByteArray()

    fun nonce(dir: Int, counter: Long): ByteArray = ByteArray(12).also {
        it[0] = dir.toByte()
        for (i in 0..7) it[4 + i] = (counter ushr (56 - 8 * i)).toByte()
    }

    fun seal(key: ByteArray, dir: Int, counter: Long, plain: ByteArray): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce(dir, counter)))
            doFinal(plain)
        }

    /** 열지 못하면(키·방향·순번이 다르거나 바뀐 덩어리) null. */
    fun open(key: ByteArray, dir: Int, counter: Long, sealed: ByteArray): ByteArray? = runCatching {
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce(dir, counter)))
            doFinal(sealed)
        }
    }.getOrNull()

    /** 보는 쪽이 붙자마자 보내는 확인 덩어리. */
    fun auth(key: ByteArray): ByteArray = seal(key, DIR_VIEWER, 0, AUTH)

    fun checkAuth(key: ByteArray, sealed: ByteArray): Boolean = open(key, DIR_VIEWER, 0, sealed)?.contentEquals(AUTH) == true

    /** 화면 한 장: [회전/90][JPEG]. 돌리는 일은 보는 쪽이 해서 보조 디바이스의 일을 줄인다. */
    fun frame(rotation: Int, jpeg: ByteArray): ByteArray = byteArrayOf(((rotation / 90) and 3).toByte()) + jpeg

    fun rotationOf(plain: ByteArray): Int = (plain[0].toInt() and 3) * 90

    /** 보는 쪽의 받음 확인: 받은 장의 순번(8바이트). */
    fun ack(counter: Long): ByteArray = ByteArray(8) { (counter ushr (56 - 8 * it)).toByte() }

    fun ackOf(plain: ByteArray): Long? =
        if (plain.size != 8) null else plain.fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xFF) }

    /** 길이(4바이트)와 내용을 한 번에 쓴다. 나눠 쓰면 작은 L2CAP 조각이 따로 나간다. */
    fun write(out: OutputStream, data: ByteArray) {
        require(data.size in 1..MAX_FRAME)
        val buf = ByteArray(4 + data.size)
        buf[0] = (data.size ushr 24).toByte()
        buf[1] = (data.size ushr 16).toByte()
        buf[2] = (data.size ushr 8).toByte()
        buf[3] = data.size.toByte()
        data.copyInto(buf, 4)
        out.write(buf)
        out.flush()
    }

    /** 덩어리 하나를 읽는다. 끊기거나 길이가 이상하면 IOException. */
    fun read(input: InputStream): ByteArray {
        val d = if (input is DataInputStream) input else DataInputStream(input)
        val n = d.readInt()
        if (n !in 1..MAX_FRAME) throw IOException("bad frame length $n")
        return ByteArray(n).also { d.readFully(it) }
    }
}

/** 카메라 한 장(NV21). 회전은 기기 방향으로 잰 값. */
class LiveFrame(val nv21: ByteArray, val width: Int, val height: Int, val rotation: Int)

/**
 * 보낼 때를 정한다. 블루투스 소켓은 쓰기를 막지 않고 안쪽에 쌓아 두므로, 그냥 쏘면 옛 장면이 줄을 서고 화면이 점점 늦어진다.
 * 그래서 보는 쪽의 받음 확인으로 실제로 닿는 속도를 재고, 길 위에 떠 있는 바이트를 "속도 × [TARGET_DELAY_MS]" 쯤으로 둔다.
 * 그만큼은 쉬지 않고 흘러 처리량을 다 쓰고, 그 이상은 쌓이지 않아 지연이 늘지 않는다. 남는 장면은 보내는 쪽에서 버린다.
 * 재는 속도보다 조금 더([PROBE]) 띄워, 연결이 빨라지면 따라 올라간다.
 *
 * 화질은 "속도 ÷ [TARGET_FPS]" 바이트에 한 장이 맞도록 맞춘다. 가장 낮은 화질로도 크면 해상도를 반으로 줄인다([half]).
 * 장이 작아야 적은 바이트만 띄워도 길이 비지 않아, 지연을 짧게 두면서 처리량도 지킨다. 스레드 안전하지 않으니 부르는 쪽이 잠근다.
 */
class LivePacer(private val targetFps: Int = TARGET_FPS) {
    private class Sent(val at: Long, val bytes: Int)

    private val inFlight = LinkedHashMap<Long, Sent>()
    private val samples = ArrayDeque<Pair<Long, Long>>()
    private var delivered = 0L

    var inFlightBytes = 0
        private set
    /** 닿는 속도(바이트/초). 처음에는 BLE 1M 에서 흔히 나오는 값으로 시작한다. */
    var rate = START_RATE
        private set
    var quality = START_QUALITY
        private set
    var lastRtt = 0L
        private set
    /** 카메라 화면을 가로세로 반으로 줄여 보내는지. */
    var half = false
        private set
    private var lastBytes = 0

    /** 길 위에 띄워 둘 바이트. */
    fun budget(): Int = maxOf(MIN_BUDGET, (rate * TARGET_DELAY_MS / 1000 * PROBE).toInt())

    /** 다음 장(직전 장만 하다고 보고)까지 넣어도 예산 안이면 보낸다. 길이 비어 있으면 늘 한 장은 보낸다. */
    fun canSend(): Boolean = inFlight.isEmpty() || inFlightBytes + lastBytes <= budget()

    fun onSent(n: Long, bytes: Int, now: Long) {
        inFlight[n] = Sent(now, bytes)
        inFlightBytes += bytes
        lastBytes = bytes
        val target = rate / targetFps
        when {
            // 가장 낮은 화질로도 크다: 해상도를 반으로(크기가 약 1/3) 줄이고 화질은 다시 올려 시작한다.
            !half && quality == MIN_QUALITY && bytes > target * 5 / 4 -> {
                half = true
                quality = HALF_START_QUALITY
            }
            // 반 해상도에서 높은 화질로도 한참 남는다: 원래 해상도로 돌아간다(크기가 약 3배).
            half && quality == MAX_QUALITY && bytes * 3 < target * 3 / 4 -> {
                half = false
                quality = FULL_START_QUALITY
            }
            bytes > target * 5 / 4 -> quality = (quality - 5).coerceAtLeast(MIN_QUALITY)
            bytes < target * 3 / 4 -> quality = (quality + 3).coerceAtMost(MAX_QUALITY)
        }
    }

    /** [n] 번째 장까지 받았다. 처음 듣는 확인이면 true. */
    fun onAck(n: Long, now: Long): Boolean {
        val sent = inFlight[n] ?: return false
        lastRtt = now - sent.at
        val it = inFlight.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (e.key > n) break
            delivered += e.value.bytes
            inFlightBytes -= e.value.bytes
            it.remove()
        }
        samples.addLast(now to delivered)
        // 가장 오래된 표본 하나는 [RATE_WINDOW_MS] 밖이어도 남겨 둬야 그 구간 전체의 속도를 잴 수 있다.
        while (samples.size > 2 && now - samples[1].first >= RATE_WINDOW_MS) samples.removeFirst()
        val (t0, d0) = samples.first()
        val span = now - t0
        if (span >= MIN_SPAN_MS) rate = ((delivered - d0) * 1000 / span).coerceAtLeast(MIN_RATE)
        return true
    }

    companion object {
        /** 화면이 실제보다 늦어도 되는 정도. 이만큼의 바이트만 길에 띄운다. */
        const val TARGET_DELAY_MS = 350L
        const val PROBE = 1.5
        const val TARGET_FPS = 4
        const val START_RATE = 30_000L
        const val MIN_RATE = 4_000L
        const val MIN_BUDGET = 4_000
        const val RATE_WINDOW_MS = 2_000L
        const val MIN_SPAN_MS = 500L
        const val START_QUALITY = 35
        const val MIN_QUALITY = 15
        const val MAX_QUALITY = 70
        const val HALF_START_QUALITY = 45
        const val FULL_START_QUALITY = 30
    }
}

/** NV21 장면 줄이기. */
object LiveScale {
    /** 가로세로를 반으로(네 화소 중 하나만) 줄인다. 가로세로가 4의 배수여야 한다. */
    fun half(f: LiveFrame): LiveFrame {
        val w = f.width
        val h = f.height
        val w2 = w / 2
        val h2 = h / 2
        val out = ByteArray(w2 * h2 * 3 / 2)
        var pos = 0
        for (y in 0 until h2) {
            val row = 2 * y * w
            for (x in 0 until w2) out[pos++] = f.nv21[row + 2 * x]
        }
        // V·U 짝은 원래 (w/2)×(h/2) 개이고 한 줄이 w 바이트다. 짝을 가로세로 하나 건너 하나씩 고른다.
        val base = w * h
        for (r in 0 until h2 / 2) {
            val row = base + 2 * r * w
            for (c in 0 until w2 / 2) {
                val src = row + 4 * c
                out[pos++] = f.nv21[src]
                out[pos++] = f.nv21[src + 1]
            }
        }
        return LiveFrame(out, w2, h2, f.rotation)
    }
}

/**
 * 보조 디바이스 쪽. L2CAP 채널을 열고 주인이 붙기를 기다렸다가, 확인되면 카메라 화면을 JPEG 으로 줄여 보낸다.
 * 언제 보낼지·화질은 [LivePacer] 가 정한다. 길이 열리는 순간 바로 보내도록 가장 최근 장면 하나를 늘 들고 있다
 * (카메라 다음 장을 기다리는 사이 길이 비지 않게). 들고 있던 장면이 낡으면 새것으로 바꾼다.
 *
 * [onConnected]·[onEnd] 는 메인 스레드에서 부른다. [onEnd] 의 인자는 영상을 한 번이라도 보냈는지.
 */
class LiveHost(
    private val key: ByteArray,
    private val onConnected: () -> Unit,
    private val onEnd: (streamed: Boolean) -> Unit,
) : SatelliteSensors.LiveSink {
    private val main = Handler(Looper.getMainLooper())
    private val lock = Object()
    /** 들고 있는 가장 최근 장면과 받은 시각. [lock] 으로 지킨다. */
    private var pending: LiveFrame? = null
    private var pendingAt = 0L
    private val pacer = LivePacer()
    private var sent = 0L
    @Volatile private var authed = false
    @Volatile private var stopped = false
    @Volatile private var server: BluetoothServerSocket? = null
    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var ended = false

    /** 채널을 연다. 연 채널 번호(PSM)를 돌려주고, 열지 못하면 null. */
    @SuppressLint("MissingPermission")
    fun open(adapter: BluetoothAdapter): Int? {
        val s = runCatching { adapter.listenUsingInsecureL2capChannel() }.onFailure { Log.w(TAG, "listen failed", it) }.getOrNull() ?: return null
        server = s
        thread(name = "live-host", isDaemon = true) { serve(s) }
        return s.psm
    }

    fun stop() {
        stopped = true
        synchronized(lock) { lock.notifyAll() }
        closeAll()
    }

    override fun wantsFrame(): Boolean = authed && !stopped && synchronized(lock) {
        pending == null || System.currentTimeMillis() - pendingAt > REFRESH_MS
    }

    override fun offer(frame: LiveFrame) {
        synchronized(lock) {
            pending = frame
            pendingAt = System.currentTimeMillis()
            lock.notifyAll()
        }
    }

    override fun cameraFailed() = stop()

    private fun serve(s: BluetoothServerSocket) {
        var streamed = false
        try {
            val sock = s.accept(ACCEPT_MS)
            runCatching { s.close() }
            socket = sock
            if (stopped) return
            // 붙고도 확인을 보내지 않으면 기다리지 않는다(읽기에는 시간 제한이 없다).
            main.postDelayed({ if (!authed) closeAll() }, AUTH_MS)
            val input = DataInputStream(sock.inputStream)
            if (!LiveWire.checkAuth(key, LiveWire.read(input))) {
                Log.w(TAG, "viewer failed auth")
                return
            }
            authed = true
            main.post { if (!stopped) onConnected() }
            // 받음 확인을 읽는다. 보는 쪽이 닫으면 읽기가 끝나므로 그때 함께 닫는다.
            thread(name = "live-host-rx", isDaemon = true) {
                try {
                    var vc = 1L
                    while (!stopped) {
                        val plain = LiveWire.open(key, LiveWire.DIR_VIEWER, vc++, LiveWire.read(input)) ?: break
                        val n = LiveWire.ackOf(plain) ?: break
                        onAck(n)
                    }
                } catch (_: IOException) {
                }
                stop()
            }
            val out = sock.outputStream
            val until = System.currentTimeMillis() + MAX_LIVE_MS
            while (!stopped && System.currentTimeMillis() < until) {
                var q = 0
                var half = false
                val picked = synchronized(lock) {
                    val ready = pending?.takeIf { pacer.canSend() }
                    if (ready == null) {
                        lock.wait(1000)
                        null
                    } else {
                        pending = null
                        q = pacer.quality
                        half = pacer.half
                        ready
                    }
                } ?: continue
                val f = if (half) LiveScale.half(picked) else picked
                val jpeg = ByteArrayOutputStream().also {
                    YuvImage(f.nv21, ImageFormat.NV21, f.width, f.height, null).compressToJpeg(Rect(0, 0, f.width, f.height), q, it)
                }.toByteArray()
                val sealed = LiveWire.seal(key, LiveWire.DIR_HOST, sent + 1, LiveWire.frame(f.rotation, jpeg))
                // 확인이 쓰기보다 먼저 올 수 있으므로 보냈다고 먼저 적어 둔다.
                val counter = synchronized(lock) { (++sent).also { pacer.onSent(it, sealed.size + 4, System.currentTimeMillis()) } }
                LiveWire.write(out, sealed)
                streamed = true
                if (counter % 20 == 0L) synchronized(lock) {
                    Log.i(TAG, "frame $counter: ${f.width}x${f.height} q=$q ${jpeg.size}B rate=${pacer.rate / 1024}KB/s budget=${pacer.budget() / 1024}KB inflight=${pacer.inFlightBytes / 1024}KB rtt=${pacer.lastRtt}ms")
                }
            }
        } catch (t: Throwable) {
            if (!stopped) Log.i(TAG, "live host ended: ${t.message}")
        } finally {
            stopped = true
            closeAll()
            if (!ended) {
                ended = true
                val s2 = streamed
                main.post { onEnd(s2) }
            }
        }
    }

    /** 보는 쪽이 [n] 번째 장까지 받았다. */
    private fun onAck(n: Long) = synchronized(lock) {
        if (pacer.onAck(n, System.currentTimeMillis())) lock.notifyAll()
    }

    private fun closeAll() {
        runCatching { server?.close() }
        runCatching { socket?.close() }
    }

    private companion object {
        const val TAG = "LiveHost"
        /** 주인이 채널 번호를 받고 붙기까지. 메시 메시지가 몇 단계 걸쳐 올 수 있어 넉넉히 둔다. */
        const val ACCEPT_MS = 25_000
        const val AUTH_MS = 5_000L
        /** 켜 둔 채 잊어도 배터리를 다 쓰지 않게, 한 번에 이만큼만 보낸다. 주인이 다시 누르면 이어 본다. */
        const val MAX_LIVE_MS = 10 * 60_000L
        /** 들고 있는 장면이 이보다 낡으면 새 장면으로 바꾼다. */
        const val REFRESH_MS = 150L
    }
}

/** 주인 화면에 띄울 한 장과 속도. */
class LiveShot(val bitmap: Bitmap, val fps: Float, val kbps: Int)

/**
 * 주인 쪽. 메시 링크로 맺어진 기기들에 차례로 L2CAP 채널을 붙여 보고, 확인 뒤 첫 장이 오는 기기에서 영상을 받는다.
 * 콜백은 메인 스레드에서 부른다. [onEnd] 의 인자는 영상을 한 장이라도 받았는지.
 */
class LiveViewer(
    private val key: ByteArray,
    private val psm: Int,
    private val devices: List<BluetoothDevice>,
    private val onShot: (LiveShot) -> Unit,
    private val onEnd: (received: Boolean) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var stopped = false
    @Volatile private var socket: BluetoothSocket? = null

    fun start() {
        thread(name = "live-viewer", isDaemon = true) { run() }
    }

    fun stop() {
        stopped = true
        runCatching { socket?.close() }
    }

    @SuppressLint("MissingPermission")
    private fun run() {
        var received = false
        for (d in devices) {
            if (stopped || received) break
            val sock = runCatching { d.createInsecureL2capChannel(psm).also { it.connect() } }
                .onFailure { Log.i(TAG, "connect failed: ${it.message}") }.getOrNull() ?: continue
            socket = sock
            if (stopped) break
            var gotFirst = false
            main.postDelayed({ if (!gotFirst) runCatching { sock.close() } }, FIRST_FRAME_MS)
            try {
                val out = sock.outputStream
                LiveWire.write(out, LiveWire.auth(key))
                val input = DataInputStream(sock.inputStream)
                var counter = 1L
                var ackCounter = 1L
                val times = ArrayDeque<Pair<Long, Int>>()
                while (!stopped) {
                    val sealed = LiveWire.read(input)
                    val n = counter++
                    val plain = LiveWire.open(key, LiveWire.DIR_HOST, n, sealed) ?: break
                    // 받았다고 바로 알려 보조 디바이스가 다음 장을 보내게 한다.
                    LiveWire.write(out, LiveWire.seal(key, LiveWire.DIR_VIEWER, ackCounter++, LiveWire.ack(n)))
                    gotFirst = true
                    received = true
                    var bmp = BitmapFactory.decodeByteArray(plain, 1, plain.size - 1) ?: continue
                    val rot = LiveWire.rotationOf(plain)
                    if (rot != 0) bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rot.toFloat()) }, true)
                    // 최근 몇 초의 장 수와 바이트로 속도를 잰다.
                    val now = System.currentTimeMillis()
                    times.addLast(now to sealed.size + 4)
                    while (times.size > 1 && now - times.first().first > STATS_WINDOW_MS) times.removeFirst()
                    val span = (now - times.first().first).coerceAtLeast(1)
                    val fps = if (times.size < 2) 0f else (times.size - 1) * 1000f / span
                    val kbps = if (times.size < 2) 0 else (times.drop(1).sumOf { it.second } * 1000L / span / 1024).toInt()
                    val shot = LiveShot(bmp, fps, kbps)
                    main.post { if (!stopped) onShot(shot) }
                }
            } catch (t: Throwable) {
                if (!stopped) Log.i(TAG, "live view ended: ${t.message}")
            } finally {
                runCatching { sock.close() }
            }
        }
        val r = received
        main.post { if (!stopped) onEnd(r) }
    }

    private companion object {
        const val TAG = "LiveViewer"
        const val FIRST_FRAME_MS = 8_000L
        const val STATS_WINDOW_MS = 3_000L
    }
}
