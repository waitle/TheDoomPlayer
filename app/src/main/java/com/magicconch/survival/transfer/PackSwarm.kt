package com.magicconch.survival.transfer

import com.magicconch.survival.mesh.Identity
import com.magicconch.survival.mesh.MeshCrypto
import com.magicconch.survival.mesh.fingerprintOf
import com.magicconch.survival.mesh.unhex
import com.magicconch.survival.mesh.Rlnc
import java.io.*
import java.net.*
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicInteger

/** A generation is separately authenticated, so verified data can survive a lost peer or process. */
internal class PackIndex(val name: String, val size: Long, val hashes: List<ByteArray>) {
    init {
        require(name.isNotBlank() && name.length <= 255 && name.none { it == '/' || it == '\\' || it.isISOControl() })
        require(size in 1..MAX_SIZE && hashes.size == ((size - 1) / CHUNK + 1).toInt())
        require(hashes.all { it.size == 32 })
    }
    fun length(i: Int): Int {
        require(i in hashes.indices)
        return minOf(CHUNK.toLong(), size - i.toLong() * CHUNK).toInt()
    }
    val wire: ByteArray by lazy {
        ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use { d ->
                d.writeUTF(name)
                d.writeLong(size)
                hashes.forEach { d.write(it) }
            }
        }.toByteArray()
    }
    val id: String by lazy { hex(digest(wire)) }
    fun verified(i: Int, bytes: ByteArray) =
        bytes.size == length(i) && MessageDigest.isEqual(hashes[i], digest(bytes))

    companion object {
        const val CHUNK = 1024 * 1024
        const val MAX_SIZE = 16L * 1024 * CHUNK
        const val MAX_INDEX = 530_000
        fun digest(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)
        fun read(wire: ByteArray, expected: String): PackIndex {
            require(wire.size <= MAX_INDEX && hex(digest(wire)) == expected)
            val input = DataInputStream(wire.inputStream())
            val name = input.readUTF()
            val size = input.readLong()
            require(size in 1..MAX_SIZE)
            val count = ((size - 1) / CHUNK + 1).toInt()
            require(input.available() == count * 32)
            return PackIndex(name, size, List(count) { ByteArray(32).also(input::readFully) })
        }
        suspend fun build(file: File): PackIndex {
            val size = file.length()
            require(size in 1..MAX_SIZE)
            val hashes = mutableListOf<ByteArray>()
            val buf = ByteArray(CHUNK)
            DataInputStream(file.inputStream()).use { input ->
                var remaining = size
                val sha = MessageDigest.getInstance("SHA-256")
                while (remaining > 0) {
                    currentCoroutineContext().ensureActive()
                    val n = minOf(remaining, CHUNK.toLong()).toInt()
                    input.readFully(buf, 0, n)
                    sha.update(buf, 0, n)
                    hashes += sha.digest()
                    remaining -= n
                }
                require(input.read() == -1)
            }
            return PackIndex(file.name, size, hashes)
        }
    }
}

/** A device attests the index digest. This identifies the sender, not the pack publisher. */
internal object PackAttestation {
    private fun message(id: String): ByteArray {
        require(id.matches(Regex("[a-f0-9]{64}")))
        return "MC-PACK-INDEX-1:".toByteArray(Charsets.US_ASCII) + id.unhex()
    }
    fun sign(identity: Identity, id: String) = hex(identity.publicKey + identity.sign(message(id)))
    fun verified(id: String, text: String): Boolean {
        if (!text.matches(Regex("[a-f0-9]{192}"))) return false
        val bytes = text.unhex()
        return MeshCrypto.verify(bytes.copyOfRange(0, 32), message(id), bytes.copyOfRange(32, 96))
    }
}

internal data class PackPeer(
    val address: InetAddress, val port: Int, val id: String, val secret: String,
    val attestation: String, val opticalIndex: String = "",
) {
    val fingerprint get() = fingerprintOf(attestation.take(64).unhex())
    val invite get() = "MC-PACK1/${address.hostAddress}/$port/$id/$secret/$attestation" +
        if (opticalIndex.isEmpty()) "" else "/$opticalIndex"

    companion object {
        fun parse(invite: String): PackPeer {
            require(invite.length <= 2048)
            val p = invite.trim().split('/')
            require(p.size in 6..7 && p[0] == "MC-PACK1")
            val octets = p[1].split('.')
            require(octets.size == 4 && octets.all { it.length in 1..3 && it.all(Char::isDigit) && it.toInt() in 0..255 })
            val address = InetAddress.getByAddress(octets.map { it.toInt().toByte() }.toByteArray())
            val port = p[2].toInt()
            require(address.isSiteLocalAddress && port in 1..65535)
            require(p[3].matches(Regex("[a-f0-9]{64}")) && p[4].matches(Regex("[a-f0-9]{32}")))
            require(PackAttestation.verified(p[3], p[5]))
            val optical = p.getOrElse(6) { "" }
            if (optical.isNotEmpty()) {
                require(optical.length <= 1400)
                PackIndex.read(java.util.Base64.getUrlDecoder().decode(optical), p[3])
            }
            return PackPeer(address, port, p[3], p[4], p[5], optical)
        }
    }
    fun loadIndex(): PackIndex {
        val bytes = if (opticalIndex.isEmpty()) fetch(-1, -1, PackIndex.MAX_INDEX)
            else java.util.Base64.getUrlDecoder().decode(opticalIndex)
        return PackIndex.read(bytes, id)
    }
    fun fetch(chunk: Int, seed: Int, limit: Int): ByteArray = Socket().use { socket ->
        socket.soTimeout = 8000
        socket.connect(InetSocketAddress(address, port), 3500)
        val input = DataInputStream(socket.getInputStream())
        val nonce = ByteArray(16).also(input::readFully)
        val out = DataOutputStream(socket.getOutputStream())
        out.write(proof(secret, nonce, chunk, seed))
        out.writeInt(chunk)
        out.writeInt(seed)
        out.flush()
        val n = input.readInt()
        if (n !in 1..limit) throw IOException("invalid response")
        ByteArray(n).also(input::readFully)
    }
}

private fun proof(secret: String, nonce: ByteArray, chunk: Int, seed: Int): ByteArray =
    Mac.getInstance("HmacSHA256").apply {
        init(SecretKeySpec(secret.toByteArray(Charsets.US_ASCII), "HmacSHA256"))
        update(nonce)
    }.doFinal(java.nio.ByteBuffer.allocate(8).putInt(chunk).putInt(seed).array())

internal class PackSeed(address: InetAddress, val index: PackIndex, attestation: String, private val readChunk: (Int) -> ByteArray) : Closeable {
    private val rng = SecureRandom()
    private val gate = Semaphore(4)
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    init { require(PackAttestation.verified(index.id, attestation)) }
    private val server = ServerSocket(0, 4, address)
    val peer = PackPeer(address, server.localPort, index.id, hex(ByteArray(16).also(rng::nextBytes)),
        attestation, if (index.wire.size <= 900) java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(index.wire) else "")

    init {
        thread(isDaemon = true, name = "pack-listen") {
            while (!server.isClosed) {
                val client = try { server.accept() } catch (_: IOException) { break }
                if (!gate.tryAcquire()) { client.close(); continue }
                sockets.add(client)
                if (server.isClosed) { client.close(); break }
                thread(isDaemon = true, name = "pack-send") {
                    try {
                        client.use { s ->
                            s.soTimeout = 5000
                            val input = DataInputStream(s.getInputStream())
                            val out = DataOutputStream(s.getOutputStream())
                            val nonce = ByteArray(16).also(rng::nextBytes)
                            out.write(nonce)
                            val tag = ByteArray(32).also(input::readFully)
                            val i = input.readInt()
                            val seed = input.readInt()
                            if (!MessageDigest.isEqual(proof(peer.secret, nonce, i, seed), tag)) return@use
                            val bytes = if (i == -1) index.wire else {
                                val n = index.length(i)
                                val chunk = readChunk(i)
                                require(chunk.size == n)
                                if (seed == -1) chunk else Rlnc.encode(chunk, (n + 3) / 4, seed)
                            }
                            out.writeInt(bytes.size)
                            out.write(bytes)
                            out.flush()
                        }
                    } catch (_: Exception) { /* Receiver retries the next supplier. */ }
                    finally { sockets.remove(client); gate.release() }
                }
            }
        }
    }
    override fun close() {
        server.close()
        sockets.forEach { runCatching { it.close() } }
    }
}

internal class PackCache(root: File, val index: PackIndex) {
    val dir = File(root, index.id)
    private fun part(i: Int) = File(dir, "$i.part")
    fun read(i: Int): ByteArray {
        val file = part(i)
        require(file.length() == index.length(i).toLong())
        return file.readBytes().also { require(index.verified(i, it)) }
    }
    fun save(i: Int, bytes: ByteArray) {
        require(index.verified(i, bytes))
        check(dir.isDirectory || dir.mkdirs() || dir.isDirectory)
        val tmp = File.createTempFile("part-", ".tmp", dir)
        try {
            tmp.writeBytes(bytes)
            java.nio.file.Files.move(tmp.toPath(), part(i).toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        } finally { tmp.delete() }
    }
    suspend fun export(output: OutputStream) {
        for (i in index.hashes.indices) {
            currentCoroutineContext().ensureActive()
            output.write(read(i))
        }
    }
    suspend fun receive(peers: List<PackPeer>, progress: suspend (Int) -> Unit) = coroutineScope {
        require(peers.size in 1..8 && peers.all { it.id == index.id })
        val next = AtomicInteger()
        val done = AtomicInteger()
        peers.indices.map { worker -> launch(Dispatchers.IO) {
            while (true) {
                ensureActive()
                val i = next.getAndIncrement()
                if (i >= index.hashes.size) break
                if (runCatching { read(i) }.isFailure) {
                    val peer = peers[worker]
                    val n = index.length(i)
                    val direct = runCatching { peer.fetch(i, -1, n) }.getOrNull()
                    val bytes = direct?.takeIf { index.verified(i, it) } ?: recover(peers, i, worker)
                    save(i, bytes)
                }
                progress(done.incrementAndGet())
            }
        } }.joinAll()
    }
    /** A lost systematic chunk can be reconstructed from independent coded symbols from different suppliers. */
    private suspend fun recover(peers: List<PackPeer>, i: Int, worker: Int): ByteArray {
        val n = index.length(i)
        val block = (n + 3) / 4
        val k = (n + block - 1) / block
        val decoder = Rlnc.Decoder(k, block)
        for (round in 0 until k + 4) {
            for (j in peers.indices) {
                currentCoroutineContext().ensureActive()
                val symbol = runCatching { peers[(worker + round + j + 1) % peers.size].fetch(i, k + round, block) }.getOrNull() ?: continue
                if (symbol.size == block && decoder.add(k + round, symbol)) break
            }
            decoder.decode(n)?.let { if (index.verified(i, it)) return it }
            if (decoder.isComplete) break
        }
        // Isolate a supplier that sent a corrupt symbol; a clean copy can still finish the transfer.
        for (peer in peers) {
            currentCoroutineContext().ensureActive()
            val bytes = runCatching { peer.fetch(i, -1, n) }.getOrNull() ?: continue
            if (index.verified(i, bytes)) return bytes
        }
        throw IOException("No verified copy of chunk $i")
    }
}
