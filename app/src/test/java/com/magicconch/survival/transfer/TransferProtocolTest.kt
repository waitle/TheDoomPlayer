package com.magicconch.survival.transfer

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

class TransferProtocolTest {
    @get:Rule val tmp = TemporaryFolder()

    private val key = TransferLinkSpec("ABCD2345").key
    private val closers = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    @After fun closeAll() = closers.forEach { runCatching { it() } }

    private var nextSeed = 7L
    private val serverSockets = java.util.concurrent.CopyOnWriteArrayList<Socket>()

    private fun sourceFile(size: Int): TransferFile {
        val data = ByteArray(size).also { java.util.Random(nextSeed++).nextBytes(it) }
        val file = tmp.newFile().also { it.writeBytes(data); it.setLastModified(1_234_000L) }
        return TransferFile(TransferItem(TransferItem.Kind.MAP, "seoul.pmtiles", size.toLong(), 1_234_000L), file)
    }

    /** 실제 TCP 로 서버를 띄운다. 연결마다 한 스레드, [sent] 에 보낸 바이트를 더한다. */
    private fun startServer(files: List<TransferFile>, serverKey: ByteArray = key, sent: AtomicLong = AtomicLong()): Int {
        val server = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
        closers += { server.close() }
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                closers += { s.close() }
                serverSockets += s
                thread(isDaemon = true) { runCatching { TransferProtocol.serve(s, serverKey, files) { sent.addAndGet(it) } } }
            }
        }
        return server.localPort
    }

    private fun dial(port: Int, clientKey: ByteArray = key) =
        TransferProtocol.connect(Socket(InetAddress.getLoopbackAddress(), port), clientKey).also { c -> closers += { c.close() } }

    /** 작은 쓰기마다 바로 넘겨야 핸드셰이크가 멈추지 않는다. */
    private fun pipeUp(from: Socket, to: Socket) {
        val input = from.getInputStream(); val output = to.getOutputStream()
        val buf = ByteArray(256)
        while (true) {
            val n = input.read(buf); if (n < 0) break
            output.write(buf, 0, n); output.flush()
        }
    }

    @Test fun derivedLinkMeetsAndroidRulesAndIsStable() {
        val a = TransferLinkSpec("ABCD2345")
        assertTrue(a.networkName, Regex("^DIRECT-[a-zA-Z0-9]{2}.*").matches(a.networkName))
        assertTrue(a.networkName.toByteArray().size <= 32)
        assertTrue(a.passphrase.length in 8..63)
        assertEquals(a.networkName, TransferLinkSpec("ABCD2345").networkName)
        assertFalse(a.networkName == TransferLinkSpec("ABCD2346").networkName)
    }

    @Test fun derivationIgnoresDefaultLocale() {
        val before = java.util.Locale.getDefault()
        val expected = TransferLinkSpec("ABCD2345").passphrase
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-SA-u-nu-arab"))
            assertEquals(expected, TransferLinkSpec("ABCD2345").passphrase)
        } finally { java.util.Locale.setDefault(before) }
    }

    @Test fun codeNormalizationAcceptsTypedVariants() {
        assertEquals("ABCD2345", TransferCode.normalize("abcd-2345"))
        assertEquals("ABCD2345", TransferCode.normalize(" ab cd 23 45 99"))
        assertTrue(TransferCode.isValid(TransferCode.generate(SecureRandom())))
        assertFalse(TransferCode.isValid("ABC"))
        assertFalse(TransferCode.isValid("ABCD234O"))
    }

    @Test fun mapNamesCannotLeaveTheMapsFolder() {
        assertTrue(TransferProtocol.isSafeMapName("south-korea.pmtiles"))
        assertTrue(TransferProtocol.isSafeMapName("대한민국 2026.pmtiles"))
        listOf("../evil.pmtiles", "a/b.pmtiles", "a\\b.pmtiles", ".pmtiles", ".hidden.pmtiles", "x.litertlm", "a\u0000.pmtiles", "c:x.pmtiles", "a".repeat(200) + ".pmtiles", "가".repeat(100) + ".pmtiles")
            .forEach { assertFalse(it, TransferProtocol.isSafeMapName(it)) }
    }

    @Test fun nearbySyncSelectsOnlyMapsNotAlreadyInstalledOrBusy() {
        val map = TransferItem(TransferItem.Kind.MAP, "seoul.pmtiles", 1024, 1)
        val pending = TransferManager.Offer(map, "Seoul", TransferManager.Offer.Status.NEW, false, partial = 8)
        assertTrue(pending.missingMap)
        for (state in TransferManager.Offer.Status.entries - TransferManager.Offer.Status.NEW) {
            assertFalse(state.name, pending.copy(status = state).missingMap)
        }
        assertFalse(pending.copy(item = map.copy(kind = TransferItem.Kind.MODEL)).missingMap)
        val route = TransferItem(TransferItem.Kind.ROUTING, "E125_N35.rd5", 350, 1)
        assertTrue(pending.copy(status = TransferManager.Offer.Status.HAVE, routing = listOf(route)).missingMap)
        assertFalse(pending.copy(status = TransferManager.Offer.Status.BUSY, routing = listOf(route)).missingMap)
    }

    @Test fun manifestKeepsMapRoutesAndRejectsInvalidSegmentNames() {
        val valid = TransferItem(TransferItem.Kind.ROUTING, "E125_N35.rd5", 1000, 1)
        val json = """[
            {"k":"ROUTING","i":"../E125_N35.rd5","b":1000,"t":1},
            {"k":"ROUTING","i":"E124_N35.rd5","b":1000,"t":1},
            {"k":"ROUTING","i":"E125_N35.rd5","b":1000,"t":1},
            {"k":"MAP","i":"south-korea.pmtiles","b":1000,"t":1,"r":["E125_N35.rd5","W0_N35.rd5","E125_N35.rd5"]}
        ]"""
        val decoded = TransferProtocol.decodeManifest(json.toByteArray())
        assertEquals(2, decoded[valid])
        assertEquals(3, decoded[TransferItem(TransferItem.Kind.MAP, "south-korea.pmtiles", 1000, 1, routes = listOf(valid.id))])
        assertEquals(2, decoded.size)
    }

    @Test fun validatesRoutingDataChecksumsBeforeItCanBeInstalled() {
        val version = 11
        val payload = byteArrayOf(1, 2, 3)
        val cellBytes = payload.size + Int.SIZE_BYTES
        val indexBytes = 32 * 32 * Int.SIZE_BYTES
        val wholeArea = indexBytes + cellBytes
        val header = ByteBuffer.allocate(200).apply {
            repeat(25) { index -> putLong(200L + wholeArea + if (index == 0) version.toLong().shl(48) else 0) }
        }.array()
        val areaIndex = ByteBuffer.allocate(indexBytes).apply { repeat(32 * 32) { putInt(wholeArea) } }.array()
        val checksums = ByteBuffer.allocate(112).apply {
            putLong(1)
            putInt(btools.util.Crc32.crc(header, 0, header.size) xor 2)
            putInt(btools.util.Crc32.crc(areaIndex, 0, areaIndex.size))
        }.array()
        val crc = ByteBuffer.allocate(4).putInt(btools.util.Crc32.crc(payload, 0, payload.size) xor 2).array()
        val bytes = header + areaIndex + payload + crc + checksums
        val part = tmp.newFile().apply { writeBytes(bytes) }
        assertTrue(RoutingSegment.validFile(part, version))
        assertFalse(RoutingSegment.validFile(part, version + 1))
        part.writeBytes(bytes.copyOf(bytes.size - 1))
        assertFalse(RoutingSegment.validFile(part, version))
        bytes[header.size + areaIndex.size] = 0
        part.writeBytes(bytes)
        assertFalse(RoutingSegment.validFile(part, version))
    }

    @Test fun manifestSkipsUnsafeAndUnknownEntriesButKeepsSenderIndexes() {
        val json = """[
            {"k":"MAP","i":"../../shared_prefs/x.pmtiles","b":10,"t":1},
            {"k":"FUTURE","i":"thing","b":10,"t":1},
            {"k":"MODEL","i":"lfm3-1.7b","b":0,"t":1},
            {"k":"MAP","i":"ok.pmtiles","b":10,"t":1}
        ]"""
        assertEquals(mapOf(TransferItem(TransferItem.Kind.MAP, "ok.pmtiles", 10, 1) to 3), TransferProtocol.decodeManifest(json.toByteArray()))
    }

    @Test fun manifestCarriesEachMapsElevationCellsAndTheCellFiles() {
        val map = TransferItem(TransferItem.Kind.MAP, "south-korea.pmtiles", 100, 5, listOf("N37E126.hgt", "N37E127.hgt"))
        val plain = TransferItem(TransferItem.Kind.MAP, "kosovo.pmtiles", 50, 6)
        val cell = TransferItem(TransferItem.Kind.DEM, "N37E126.hgt", 2_884_802L, 7)
        val big = TransferItem(TransferItem.Kind.DEM, "S01W072.hgt", 25_934_402L, 8)
        assertEquals(listOf(map, plain, cell, big), TransferProtocol.decodeManifest(TransferProtocol.encodeManifest(listOf(map, plain, cell, big))).keys.toList())
        // 고도 칸의 이름은 저장 경로가 되므로 칸 이름과 크기가 맞는 것만 받는다. 칸 목록이 이상한 지도는 지도만 남긴다.
        val json = """[
            {"k":"DEM","i":"../N37E126.hgt","b":2884802,"t":1},
            {"k":"DEM","i":"N37E126.hgt","b":1000,"t":1},
            {"k":"DEM","i":"notes.txt","b":2884802,"t":1},
            {"k":"MAP","i":"a.pmtiles","b":10,"t":1,"d":["N37E126.hgt","../x.hgt"]},
            {"k":"MAP","i":"b.pmtiles","b":10,"t":1,"d":["N37E126.hgt","N37E126.hgt"]},
            {"k":"MODEL","i":"m","b":10,"t":1,"d":["N37E126.hgt"]},
            {"k":"DEM","i":"N37E126.hgt","b":2884802,"t":1}
        ]"""
        assertEquals(
            mapOf(
                TransferItem(TransferItem.Kind.MAP, "a.pmtiles", 10, 1) to 3, TransferItem(TransferItem.Kind.MAP, "b.pmtiles", 10, 1) to 4,
                TransferItem(TransferItem.Kind.MODEL, "m", 10, 1) to 5, TransferItem(TransferItem.Kind.DEM, "N37E126.hgt", 2_884_802L, 1) to 6,
            ),
            TransferProtocol.decodeManifest(json.toByteArray()),
        )
    }

    @Test fun transfersFileAcrossChunkBoundaries() {
        val size = TransferProtocol.CHUNK * 2 + 123
        val source = sourceFile(size)
        val sent = AtomicLong()
        val client = dial(startServer(listOf(source), sent = sent))
        assertEquals(listOf(source.item), client.items)
        val part = File(tmp.root, "out.xfer")
        var received = 0L
        client.fetch(source.item, part) { received += it }
        assertArrayEquals(source.file.readBytes(), part.readBytes())
        assertEquals(size.toLong(), received)
    }

    @Test fun resumesFromPartialFileWithoutResending() {
        val size = TransferProtocol.CHUNK + 500
        val source = sourceFile(size)
        val part = File(tmp.root, "out.xfer").also { it.writeBytes(source.file.readBytes().copyOf(700_000)) }
        val sent = AtomicLong()
        val client = dial(startServer(listOf(source), sent = sent))
        client.fetch(source.item, part) {}
        assertArrayEquals(source.file.readBytes(), part.readBytes())
        Thread.sleep(50)
        assertEquals(size - 700_000L, sent.get())
    }

    @Test fun oneConnectionCanFetchSeveralFiles() {
        val first = sourceFile(4000)
        val second = sourceFile(9000).let { it.copy(item = it.item.copy(id = "busan.pmtiles")) }
        val client = dial(startServer(listOf(first, second)))
        val a = File(tmp.root, "a"); val b = File(tmp.root, "b")
        client.fetch(second.item, b) {}
        client.fetch(first.item, a) {}
        assertArrayEquals(second.file.readBytes(), b.readBytes())
        assertArrayEquals(first.file.readBytes(), a.readBytes())
    }

    @Test fun wrongCodeIsRejectedWithoutManifest() {
        val port = startServer(listOf(sourceFile(100)))
        assertThrows(TransferIntegrityException::class.java) { dial(port, TransferLinkSpec("ZZZZ2222").key) }
    }

    @Test fun serverSendsNoManifestToClientWithoutTheCode() {
        val socket = Socket(InetAddress.getLoopbackAddress(), startServer(listOf(sourceFile(100))))
        closers += { socket.close() }
        socket.soTimeout = 5_000
        val output = socket.getOutputStream()
        output.write("MCXF1".toByteArray())
        output.write(ByteArray(16))
        output.flush()
        val input = java.io.DataInputStream(socket.getInputStream())
        input.readFully(ByteArray(16 + 32)) // 서버 논스와 증명
        output.write(ByteArray(32)) // 코드를 모르는 클라이언트의 가짜 증명
        output.flush()
        assertEquals(-1, runCatching { input.read() }.getOrDefault(-1))
    }

    @Test fun sourceReplacedAfterManifestIsNotServed() {
        val source = sourceFile(5000)
        val client = dial(startServer(listOf(source)))
        source.file.writeBytes(ByteArray(5000) { 1 }) // 크기는 같고 내용만 바뀐 새 파일
        source.file.setLastModified(9_999_000L)
        val part = File(tmp.root, "out.xfer")
        val thrown = runCatching { client.fetch(source.item, part) {} }.exceptionOrNull()
        assertTrue("got $thrown", thrown is IOException && thrown !is TransferIntegrityException)
        assertEquals(0L, part.length())
    }

    @Test fun unwritablePartFileIsNotReportedAsNetworkLoss() {
        val source = sourceFile(100)
        val client = dial(startServer(listOf(source)))
        assertThrows(TransferDiskException::class.java) { client.fetch(source.item, tmp.newFolder("part-is-a-folder")) {} }
    }

    @Test fun flippedByteOnTheWireIsNotWrittenToDisk() {
        val size = TransferProtocol.CHUNK + 10
        val source = sourceFile(size)
        val origin = startServer(listOf(source))
        // 서버 → 클라이언트 방향에서 첫 조각 뒤쪽 한 바이트를 뒤집는 중계 서버.
        val relay = ServerSocket(0, 1, InetAddress.getLoopbackAddress()); closers += { relay.close() }
        thread(isDaemon = true) {
            val down = relay.accept()
            val up = Socket(InetAddress.getLoopbackAddress(), origin)
            closers += { down.close() }; closers += { up.close() }
            thread(isDaemon = true) { runCatching { pipeUp(down, up) } }
            runCatching {
                val input = up.getInputStream(); val output = down.getOutputStream()
                val buf = ByteArray(8192); var total = 0L
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    val flip = 2_000L
                    if (flip in total until total + n) buf[(flip - total).toInt()] = (buf[(flip - total).toInt()].toInt() xor 1).toByte()
                    total += n
                    output.write(buf, 0, n); output.flush()
                }
            }
        }
        val client = dial(relay.localPort)
        val part = File(tmp.root, "out.xfer")
        assertThrows(TransferIntegrityException::class.java) { client.fetch(source.item, part) {} }
        assertEquals(0L, part.length())
    }

    @Test fun droppedConnectionSurfacesAsRetryableIOException() {
        val source = sourceFile(TransferProtocol.CHUNK * 3)
        val port = startServer(listOf(source))
        val client = dial(port)
        val part = File(tmp.root, "out.xfer")
        var seen = 0L
        val thrown = runCatching {
            // 받는 쪽 소켓은 그대로 두고 보내는 쪽만 끊는다.
            client.fetch(source.item, part) { seen += it; if (seen >= TransferProtocol.CHUNK) serverSockets.forEach { s -> s.close() } }
        }.exceptionOrNull()
        assertTrue("got $thrown", thrown is IOException && thrown !is TransferIntegrityException)
        // 재연결 후 끊긴 곳부터 이어서 끝낸다.
        val port2 = startServer(listOf(source))
        dial(port2).fetch(source.item, part) {}
        assertArrayEquals(source.file.readBytes(), part.readBytes())
    }
}
