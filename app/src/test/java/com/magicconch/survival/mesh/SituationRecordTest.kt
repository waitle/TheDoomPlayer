package com.magicconch.survival.mesh

import org.junit.Assert.*
import org.junit.Test

class SituationRecordTest {
    private val user = Identity.generate()
    private val created = 1_700_000_000_000L
    private val row = SituationRecord("12".repeat(16), user.publicHex, SituationRecord.newId(created), created,
        1, SituationRecord.OBSTRUCTION, "A", "stairs closed", 37.1, 127.2, byteArrayOf()).sign(user)

    @Test fun tamperedOrExpiredRecordsCannotEnterBoard() {
        val bytes = row.encode()
        assertEquals(row.digest, SituationRecord.decode(bytes, created)?.digest)
        assertNull(SituationRecord.decode(bytes, row.expires))
        assertNull(SituationRecord.decode(bytes, created - 300_001))
        bytes[0] = 99
        assertNull(SituationRecord.decode(bytes, created))
        assertNull(SituationRecord.decode(row.encode() + 0, created))
    }

    @Test fun outOfOrderAndDuplicateDeliveryKeepsWithdrawal() {
        val edited = row.copy(revision = 2, text = "stairs open").sign(user)
        val removed = row.copy(revision = 3, category = 0, text = "", lat = null, lon = null).sign(user)
        val replicas = listOf(listOf(row, edited, removed), listOf(removed, edited, row), listOf(edited, row, removed, edited))
        replicas.forEach { stream ->
            val ledger = SituationLedger()
            stream.forEach { ledger.merge(it) }
            assertEquals(removed.digest, ledger.all.single().digest)
            assertFalse(ledger.merge(removed))
        }
    }

    @Test fun carryBudgetIsSplitOnlyAcrossSuccessfulTransfers() {
        val grants = mutableListOf<Int>()
        val router = MeshRouter(send = { link, frame ->
            val r = ByteReader(frame)
            if (link == "waiting") false else {
                if (r.u8() == LinkFrame.PACKET) grants += MeshPacket.decode(r.rest())!!.ttl
                true
            }
        }, clock = { created }, onPacket = {})
        listOf("waiting", "one", "two", "three", "four").forEach(router::linkUp)
        val payload = MeshPacket(8, ByteArray(16), ByteArray(12), ByteArray(16), type = MeshPacket.TYPE_CARRIER)
        router.publish(payload)
        assertEquals(listOf(4, 2, 1, 0), grants)
        val snapshot = ByteReader(router.snapshot())
        assertEquals(1, snapshot.u32())
        snapshot.u64()
        assertEquals(1, MeshPacket.decode(snapshot.lp16())!!.ttl)
    }

    @Test fun conflictingEditsBySameAuthorConverge() {
        val other = row.copy(text = "blocked").sign(user)
        val a = SituationLedger()
        val b = SituationLedger()
        listOf(row, other).forEach(a::merge)
        listOf(other, row).forEach(b::merge)
        assertEquals(a.all.single().digest, b.all.single().digest)
    }
}
