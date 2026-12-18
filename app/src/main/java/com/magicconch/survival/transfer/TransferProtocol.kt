package com.magicconch.survival.transfer

import com.magicconch.survival.map.HgtCell
import com.magicconch.survival.map.HillsStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** 인증 실패나 데이터 변조. 다시 연결해도 나아지지 않으므로 네트워크 오류([IOException] 재시도)와 구분해 처리한다. */
class TransferIntegrityException(message: String) : IOException(message)

/** 파일을 쓰지 못했다(저장 공간 부족 등). 다시 연결해도 나아지지 않는다. */
class TransferDiskException(cause: IOException) : IOException(cause)

/**
 * 보내는 기기가 화면에 띄우고 받는 기기에 입력하는 코드. Wi-Fi Direct 그룹 이름, 비밀번호, 전송 인증 키를 모두 여기서 만든다.
 * 8자리면 약 39비트로 짧으므로 [TransferLinkSpec] 에서 느린 해시로 늘린다.
 */
object TransferCode {
    private const val ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ" // 헷갈리는 0 O 1 I L 제외
    const val LENGTH = 8

    fun generate(random: SecureRandom = SecureRandom()): String =
        String(CharArray(LENGTH) { ALPHABET[random.nextInt(ALPHABET.length)] })

    fun normalize(input: String): String = input.uppercase(Locale.ROOT).filter { it in ALPHABET }.take(LENGTH)

    fun isValid(code: String): Boolean = code.length == LENGTH && code.all { it in ALPHABET }

    fun display(code: String): String = code.take(4) + "-" + code.drop(4)
}

/**
 * [TransferCode] 에서 만든 연결 정보. networkName 은 Android 규칙(DIRECT-xy...)을, passphrase 는 WPA2 규칙(8~63자)을 따른다.
 * 그룹 이름은 공중에 그대로 방송되므로, 빠른 해시로 만들면 엿들은 사람이 코드를 금방 맞혀 가짜 그룹으로 파일을 넘길 수 있다.
 * 그래서 PBKDF2 로 한 번 늘린 값에서 셋을 모두 만든다. 수백 ms 걸리므로 메인 스레드에서 만들지 않는다.
 */
class TransferLinkSpec(code: String) {
    private val master: ByteArray = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        .generateSecret(PBEKeySpec(code.toCharArray(), "mc-transfer-v1".toByteArray(), ITERATIONS, 256))
        .encoded
    val networkName: String = "DIRECT-MC-" + hex(derive("ssid")).take(8)
    val passphrase: String = hex(derive("psk")).take(32)
    val key: ByteArray = derive("key")

    private fun derive(label: String) = MessageDigest.getInstance("SHA-256").run {
        update(label.toByteArray())
        digest(master)
    }

    private companion object { const val ITERATIONS = 200_000 }
}

/**
 * 보낼 수 있는 파일 하나. 지도([Kind.MAP])는 그 지역의 고도 칸 이름을 [cells] 에 싣고,
 * 고도 칸 파일은 [Kind.DEM] 항목으로 따로 내놓는다(이웃 지역과 같이 쓰는 칸은 한 번만).
 */
data class TransferItem(
    val kind: Kind, val id: String, val bytes: Long, val stamp: Long, val cells: List<String> = emptyList(),
    val routes: List<String> = emptyList(),
) {
    enum class Kind { MODEL, MAP, DEM, ROUTING }

    /** 같은 파일에서만 이어받도록 임시 파일 이름에 넣는다. */
    val fingerprint: String
        get() = hex(MessageDigest.getInstance("SHA-256").digest("$bytes|$stamp".toByteArray())).take(12)
}

data class TransferFile(val item: TransferItem, val file: File)

object TransferProtocol {
    const val PORT = 47821
    const val CHUNK = 1 shl 20
    const val READ_TIMEOUT_MS = 30_000
    private const val IDLE_TIMEOUT_MS = 5 * 60_000
    private const val BUFFER = 1 shl 18
    private const val NONCE = 16
    private const val TAG = 32
    private const val MAX_MANIFEST = 1 shl 20
    private const val MAX_CELLS = 20_000
    private const val OP_BYE = 0
    private const val OP_GET = 1
    private val MAGIC = "MCXF1".toByteArray()

    /** 보낸 쪽이 주는 지도 이름은 그대로 저장 경로에 쓰이므로 경로를 벗어나지 못하게 막는다. */
    fun isSafeMapName(name: String): Boolean =
        // 파일 이름 한도는 255바이트이고, 임시 파일은 뒤에 17바이트가 더 붙는다.
        name.length >= 5 && name.toByteArray().size <= 200 && name.endsWith(".pmtiles") && !name.startsWith(".") &&
            name.none { it == '/' || it == '\\' || it == ':' || it.isISOControl() }

    /** 보낸 쪽이 주는 고도 칸 이름(N37E126.hgt)과 크기. 이름은 그대로 저장 경로에 쓰인다. */
    fun isCell(name: String, bytes: Long): Boolean =
        HgtCell.corner(name) != null && (bytes == HillsStore.HGT_1S || bytes == HillsStore.HGT_3S)

    internal fun encodeManifest(items: List<TransferItem>): ByteArray = JSONArray().apply {
        items.forEach { i ->
            val o = JSONObject().put("k", i.kind.name).put("i", i.id).put("b", i.bytes).put("t", i.stamp)
            if (i.cells.isNotEmpty()) o.put("d", JSONArray(i.cells))
            if (i.routes.isNotEmpty()) o.put("r", JSONArray(i.routes))
            put(o)
        }
    }.toString().toByteArray()

    /**
     * 항목과 보낸 쪽 목록에서의 순번을 돌려준다. 요청할 때 그 순번을 쓰므로 항목을 걸러내도 순번은 유지한다.
     * 새 버전 앱이 보낸 모르는 종류, 위험한 이름, 잘못된 크기는 건너뛴다.
     */
    internal fun decodeManifest(data: ByteArray): Map<TransferItem, Int> {
        val a = JSONArray(String(data))
        val out = LinkedHashMap<TransferItem, Int>()
        for (n in 0 until a.length()) {
            val o = a.optJSONObject(n) ?: continue
            val kind = TransferItem.Kind.entries.firstOrNull { it.name == o.optString("k") } ?: continue
            val id = o.optString("i")
            val bytes = o.optLong("b", -1)
            if (bytes <= 0 || id.isEmpty() || (kind == TransferItem.Kind.MAP && !isSafeMapName(id))) continue
            if (kind == TransferItem.Kind.DEM && !isCell(id, bytes)) continue
            if (kind == TransferItem.Kind.ROUTING && (!RoutingSegment.validName(id) || !RoutingSegment.validSize(bytes))) continue
            // 고도 칸 목록이 이상하면 지도만 받을 수 있게 목록을 버린다.
            val cells = o.optJSONArray("d")?.takeIf { kind == TransferItem.Kind.MAP && it.length() in 1..MAX_CELLS }
                ?.let { d -> List(d.length()) { d.optString(it) } }
                ?.takeIf { l -> l.all { HgtCell.corner(it) != null } && l.toSet().size == l.size }
                .orEmpty()
            val routes = o.optJSONArray("r")?.takeIf { kind == TransferItem.Kind.MAP && it.length() in 1..MAX_CELLS }
                ?.let { list -> List(list.length()) { list.optString(it) } }
                ?.filter(RoutingSegment::validName)?.distinct().orEmpty()
            out[TransferItem(kind, id, bytes, o.optLong("t"), cells, routes)] = n
        }
        return out
    }

    private fun mac(key: ByteArray) = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }

    private fun hmac(key: ByteArray, label: String, vararg parts: ByteArray): ByteArray = mac(key).run {
        update(label.toByteArray())
        parts.forEach { update(it) }
        doFinal()
    }

    private fun chunkTag(mac: Mac, index: Int, offset: Long, data: ByteArray, length: Int): ByteArray {
        mac.update("dat".toByteArray())
        repeat(4) { mac.update((index ushr (24 - it * 8)).toByte()) }
        repeat(8) { mac.update((offset ushr (56 - it * 8)).toByte()) }
        mac.update(data, 0, length)
        return mac.doFinal()
    }

    private fun nonce() = ByteArray(NONCE).also { SecureRandom().nextBytes(it) }

    private fun DataInputStream.readBytes(n: Int) = ByteArray(n).also { readFully(it) }

    private fun requireEqual(a: ByteArray, b: ByteArray, what: String) {
        if (!MessageDigest.isEqual(a, b)) throw TransferIntegrityException(what)
    }

    /** 연결 하나를 끝날 때까지 처리한다. 소켓을 닫으면 멈춘다. */
    fun serve(socket: Socket, key: ByteArray, files: List<TransferFile>, onSent: (Long) -> Unit) = socket.use {
        socket.soTimeout = READ_TIMEOUT_MS
        val input = DataInputStream(BufferedInputStream(socket.getInputStream(), BUFFER))
        val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), BUFFER))

        requireEqual(input.readBytes(MAGIC.size), MAGIC, "not a transfer client")
        val clientNonce = input.readBytes(NONCE)
        val serverNonce = nonce()
        output.write(serverNonce)
        output.write(hmac(key, "srv", clientNonce, serverNonce))
        output.flush()
        requireEqual(input.readBytes(TAG), hmac(key, "cli", clientNonce, serverNonce), "client proof failed")
        val session = hmac(key, "ses", clientNonce, serverNonce)
        val mac = mac(session)

        val manifest = encodeManifest(files.map { it.item })
        output.writeInt(manifest.size)
        output.write(manifest)
        output.write(mac.doFinal(manifest))
        output.flush()

        // 받는 사람이 고르는 동안 기다리되, 사라진 기기의 연결은 언젠가 풀어 준다. 늦게 고른 쪽은 다시 연결하면 된다.
        socket.soTimeout = IDLE_TIMEOUT_MS
        val buffer = ByteArray(CHUNK)
        while (true) {
            if (input.readUnsignedByte() != OP_GET) return@use
            val index = input.readInt()
            val offset = input.readLong()
            val entry = files.getOrNull(index) ?: throw IOException("bad index $index")
            if (offset !in 0..entry.item.bytes) throw IOException("bad offset $offset")
            RandomAccessFile(entry.file, "r").use { source ->
                // 목록을 보낸 뒤 파일이 바뀌었으면 끊는다. 태그는 맞으니 받는 쪽이 옛 파일과 새 파일을 이어 붙이게 된다.
                // 연결은 끊어지고, 다시 연결하면 새 목록에 이 항목이 없어 받는 쪽이 알아챈다.
                if (source.length() != entry.item.bytes || entry.file.lastModified() != entry.item.stamp) throw IOException("source changed")
                source.seek(offset)
                var position = offset
                while (position < entry.item.bytes) {
                    val length = minOf(CHUNK.toLong(), entry.item.bytes - position).toInt()
                    source.readFully(buffer, 0, length)
                    output.writeInt(length)
                    output.write(buffer, 0, length)
                    output.write(chunkTag(mac, index, position, buffer, length))
                    position += length
                    onSent(length.toLong())
                }
            }
            output.flush()
        }
    }

    /** 인증과 목록 받기까지 끝낸 클라이언트를 돌려준다. 실패하면 소켓을 닫는다. */
    fun connect(socket: Socket, key: ByteArray): Client = try {
        Client(socket, key)
    } catch (t: Throwable) {
        runCatching { socket.close() }
        throw t
    }

    class Client internal constructor(private val socket: Socket, key: ByteArray) : Closeable {
        private val input = DataInputStream(BufferedInputStream(socket.getInputStream(), BUFFER))
        private val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), BUFFER))
        private val mac: Mac
        private val indexes: Map<TransferItem, Int>
        val items: List<TransferItem>

        init {
            socket.soTimeout = READ_TIMEOUT_MS
            val clientNonce = nonce()
            output.write(MAGIC)
            output.write(clientNonce)
            output.flush()
            val serverNonce = input.readBytes(NONCE)
            requireEqual(input.readBytes(TAG), hmac(key, "srv", clientNonce, serverNonce), "server proof failed")
            output.write(hmac(key, "cli", clientNonce, serverNonce))
            output.flush()
            mac = mac(hmac(key, "ses", clientNonce, serverNonce))

            val size = input.readInt()
            if (size !in 0..MAX_MANIFEST) throw TransferIntegrityException("manifest size $size")
            val manifest = input.readBytes(size)
            requireEqual(input.readBytes(TAG), mac.doFinal(manifest), "manifest tag")
            indexes = decodeManifest(manifest)
            items = indexes.keys.toList()
        }

        /** [part] 뒤에 이어 받는다. 태그를 확인한 조각만 쓰므로 끊겨도 이미 쓴 부분은 믿을 수 있다. */
        fun fetch(item: TransferItem, part: File, onReceived: (Long) -> Unit) {
            val index = indexes[item] ?: throw IOException("unknown item")
            var offset = if (part.exists()) part.length() else 0L
            if (offset > item.bytes) { part.delete(); offset = 0L }
            if (offset == item.bytes) return
            output.writeByte(OP_GET)
            output.writeInt(index)
            output.writeLong(offset)
            output.flush()
            val buffer = ByteArray(CHUNK)
            val out = disk { FileOutputStream(part, true) }
            out.use {
                while (offset < item.bytes) {
                    val length = input.readInt()
                    if (length !in 1..CHUNK || length > item.bytes - offset) throw TransferIntegrityException("chunk size $length")
                    input.readFully(buffer, 0, length)
                    requireEqual(input.readBytes(TAG), chunkTag(mac, index, offset, buffer, length), "chunk tag")
                    disk { out.write(buffer, 0, length) }
                    offset += length
                    onReceived(length.toLong())
                }
                disk { out.fd.sync() }
            }
        }

        private inline fun <T> disk(action: () -> T): T = try {
            action()
        } catch (e: IOException) {
            throw TransferDiskException(e)
        }

        override fun close() {
            runCatching { output.writeByte(OP_BYE); output.flush() }
            runCatching { socket.close() }
        }
    }
}

/** 두 기기의 언어가 달라도 같은 결과가 나와야 하므로 로케일을 타는 format 을 쓰지 않는다. */
internal fun hex(data: ByteArray): String = buildString(data.size * 2) {
    data.forEach { b ->
        append("0123456789abcdef"[(b.toInt() ushr 4) and 15])
        append("0123456789abcdef"[b.toInt() and 15])
    }
}
