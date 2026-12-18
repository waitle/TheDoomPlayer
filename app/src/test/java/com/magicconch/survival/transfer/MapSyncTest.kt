package com.magicconch.survival.transfer

import com.magicconch.survival.mesh.Room
import com.magicconch.survival.mesh.RoomKind
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.FutureTask
import kotlin.concurrent.thread

class MapSyncTest {
    @get:Rule val tmp = TemporaryFolder()
    private val room = Room("one", RoomKind.DM, "peer", ByteArray(32) { it.toByte() }, "other")
    private val left = ByteArray(16) { it.toByte() }
    private val right = ByteArray(16) { (it + 32).toByte() }

    @Test fun lostWifiCanRenegotiateWithoutDisconnectingBle() {
        val sender = MapNegotiation()
        val receiver = MapNegotiation()
        fun exchange() {
            sender.offered(1L)
            receiver.offered(1L)
            receiver.accept(sender.round)
            sender.accept(receiver.round)
            assertTrue(sender.ready && receiver.ready)
            sender.started()
            receiver.started()
        }
        exchange()
        sender.finish(retryable = true, success = false)
        assertTrue(sender.shouldOffer(2L))
        sender.accept(0)
        assertFalse(sender.ready)
        // One endpoint can detect failure before the other socket times out.
        receiver.accept(sender.round)
        assertFalse(receiver.waiting)
        receiver.finish(retryable = true, success = false)
        assertEquals(1, receiver.round)
        assertEquals(sender.round, receiver.round)
        val proof = MapSync.proof(room, left, right, sender.round)
        assertFalse(MapSync.verified(room, right, left, proof, 0))
        assertTrue(MapSync.verified(room, right, left, proof, receiver.round))
        val key = MapSync.code(room, left, right, true, sender.round)
        assertNotEquals(MapSync.code(room, left, right, true), key)
        assertEquals(key, MapSync.code(room, right, left, false, receiver.round))
        exchange()
        sender.finish(retryable = false, success = true)
        receiver.finish(retryable = false, success = true)
        assertFalse(sender.waiting || receiver.waiting)
    }

    @Test fun retryIsBoundedAndPreservesStopOrRevocation() {
        val link = MapNegotiation()
        link.offered(123L)
        assertFalse(link.shouldOffer(124L))
        assertTrue(link.shouldOffer(20_000L))
        link.stop()
        link.accept(0)
        assertFalse(link.waiting)
        val resumed = link.rearm()
        assertTrue(resumed.waiting)
        resumed.offered(25_000)
        resumed.accept(0)
        assertFalse(resumed.ready)
        repeat(4) {
            resumed.accept(resumed.round)
            resumed.offered(30_000L)
            assertTrue(resumed.ready)
            resumed.started()
            resumed.finish(retryable = true, success = false)
        }
        assertFalse(resumed.waiting)
        val fatal = MapNegotiation()
        fatal.started()
        fatal.finish(retryable = false, success = false)
        assertFalse(fatal.waiting)
    }

    @Test fun mutuallyAuthorizedPairingsCannotReuseProofOnAnotherLink() {
        assertNull(MapSync.token(room.copy(kind = RoomKind.PUBLIC)))
        assertNull(MapSync.token(room.copy(kind = RoomKind.GROUP)))
        assertNull(MapSync.token(room.copy(closed = true)))
        val rePaired = room.copy(key = ByteArray(32))
        assertNotEquals(MapSync.token(room), MapSync.token(rePaired))
        val proof = MapSync.proof(room, left, right)
        assertTrue(MapSync.verified(room, right, left, proof))
        assertFalse(MapSync.verified(room, left, right, proof))
        assertFalse(MapSync.verified(room, right, ByteArray(16), proof))
        assertFalse(MapSync.verified(rePaired, right, left, proof))
        assertEquals(MapSync.code(room, left, right, true), MapSync.code(room, right, left, false))
    }

    @Test fun transfersCatalogMapsOnlyAndResumesUsingANewSessionKey() {
        val data = ByteArray(8192) { it.toByte() }
        val file = tmp.newFile().apply { writeBytes(data) }
        val map = TransferItem(TransferItem.Kind.MAP, "seoul.pmtiles", file.length(), file.lastModified(), listOf("N37E126.hgt"), listOf("E125_N35.rd5"))
        val catalog = setOf(map.id)
        val routing = TransferItem(TransferItem.Kind.ROUTING, "E125_N35.rd5", file.length(), file.lastModified())
        val files = listOf(map, map.copy(id = "my-own.pmtiles"), map.copy(kind = TransferItem.Kind.MODEL),
            routing, routing.copy(id = "E125_N30.rd5")).map { TransferFile(it, file) }
        val outgoing = MapSync.outgoing(files, catalog)
        assertEquals(listOf(map.copy(cells = emptyList()), routing), outgoing.map { it.item })
        val address = InetAddress.getLoopbackAddress()
        val target = tmp.newFile().apply { writeBytes(data.copyOf(2048)) }
        ServerSocket(0, 1, address).use { server ->
            val sender = FutureTask<Long> {
                var sent = 0L
                val key = TransferLinkSpec(MapSync.code(room, left, right, true)).key
                TransferProtocol.serve(server.accept(), key, outgoing) { sent += it }
                sent
            }
            thread(isDaemon = true) { sender.run() }
            val key = TransferLinkSpec(MapSync.code(room, right, left, false)).key
            TransferProtocol.connect(Socket(address, server.localPort), key).use { client ->
                client.fetch(client.items.first(), target) {}
            }
            assertEquals(6144L, sender.get())
            assertArrayEquals(data, target.readBytes())
        }
        val fresh = TransferManager.Offer(map, "Seoul", TransferManager.Offer.Status.NEW, false, 0)
        val existing = fresh.copy(status = TransferManager.Offer.Status.HAVE)
        val extra = existing.copy(routing = listOf(routing))
        val unlisted = fresh.copy(item = map.copy(id = "personal.pmtiles"))
        val busy = fresh.copy(status = TransferManager.Offer.Status.BUSY)
        assertEquals(listOf(fresh, extra), MapSync.missing(listOf(fresh, existing, extra, unlisted, busy), catalog))
    }
}
