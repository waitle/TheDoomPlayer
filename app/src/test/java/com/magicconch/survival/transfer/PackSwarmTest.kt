package com.magicconch.survival.transfer

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger

class PackSwarmTest {
    private val identity = com.magicconch.survival.mesh.Identity.generate()
    @get:Rule val tmp = TemporaryFolder()

    @Test fun multipeerDownloadAndCorruptResume() = runBlocking<Unit> {
        val data = ByteArray(PackIndex.CHUNK * 4 + 71).also { java.util.Random(12).nextBytes(it) }
        val f = tmp.newFile("test.pmtiles").apply { writeBytes(data) }
        val index = PackIndex.build(f)
        val cache = PackCache(tmp.newFolder(), index)
        val first = AtomicInteger()
        val second = AtomicInteger()
        fun chunk(i: Int) = data.copyOfRange(i * PackIndex.CHUNK, i * PackIndex.CHUNK + index.length(i))
        val ip = InetAddress.getLoopbackAddress()
        PackSeed(ip, index, PackAttestation.sign(identity, index.id)) { i -> first.incrementAndGet(); chunk(i) }.use { a ->
            PackSeed(ip, index, PackAttestation.sign(identity, index.id)) { i -> second.incrementAndGet(); chunk(i) }.use { b ->
                assertEquals(index.id, PackIndex.read(a.peer.fetch(-1, -1, PackIndex.MAX_INDEX), index.id).id)
                cache.receive(listOf(a.peer, b.peer)) {}
                assertTrue(first.get() > 0 && second.get() > 0)
                val before = first.get() + second.get()
                File(cache.dir, "1.part").writeBytes(ByteArray(index.length(1)))
                cache.receive(listOf(a.peer, b.peer)) {}
                assertEquals(before + 1, first.get() + second.get())
                val out = ByteArrayOutputStream()
                cache.export(out)
                assertArrayEquals(data, out.toByteArray())
                assertThrows(Exception::class.java) {
                    a.peer.copy(secret = "0".repeat(32)).fetch(-1, -1, PackIndex.MAX_INDEX)
                }
            }
        }
    }

    @Test fun lostChunkRecoversFromCodedBlocks() = runBlocking {
        val f = tmp.newFile("small").apply { writeBytes(ByteArray(995) { it.toByte() }) }
        val index = PackIndex.build(f)
        val cache = PackCache(tmp.newFolder(), index)
        val calls = AtomicInteger()
        PackSeed(InetAddress.getLoopbackAddress(), index, PackAttestation.sign(identity, index.id)) {
            if (calls.getAndIncrement() == 0) throw java.io.IOException()
            f.readBytes()
        }.use { host ->
            cache.receive(listOf(host.peer)) {}
            assertArrayEquals(f.readBytes(), cache.read(0))
            assertTrue(calls.get() >= 5)
        }
    }

    @Test fun rejectsUnpinnedManifestAndPublicAddress() = runBlocking {
        val f = tmp.newFile("data").apply { writeText("data") }
        val index = PackIndex.build(f)
        assertThrows(IllegalArgumentException::class.java) { PackIndex.read(index.wire, "0".repeat(64)) }
        assertThrows(IllegalArgumentException::class.java) { PackPeer.parse("MC-PACK1/8.8.8.8/443/${index.id}/${"0".repeat(32)}") }
        val stamp = PackAttestation.sign(identity, index.id)
        assertFalse(PackAttestation.verified("0".repeat(64), stamp))
        val invite = "MC-PACK1/192.168.1.17/6789/${index.id}/${"0".repeat(32)}/$stamp"
        assertEquals(invite, PackPeer.parse(invite).invite)
    }
}
