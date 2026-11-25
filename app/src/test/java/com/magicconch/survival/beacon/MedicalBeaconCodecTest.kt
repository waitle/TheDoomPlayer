package com.magicconch.survival.beacon

import com.magicconch.survival.tools.MedContact
import com.magicconch.survival.tools.MedicalCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MedicalBeaconCodecTest {
    private val card = MedicalCard(
        name = "김철수", birth = "1980-01-02", blood = "A+", allergies = "페니실린", conditions = "당뇨",
        meds = listOf("메트포르민"), notes = "", contacts = listOf(MedContact("영희", "010-1234-5678", "배우자")),
    )

    @Test fun roundTripsThroughChunks() {
        val chunks = MedicalBeaconCodec.encode(0x1234ABCD, card)!!
        assertTrue(chunks.all { it.size <= 23 })
        val parsed = chunks.shuffled().map { MedicalBeaconCodec.decodeChunk(it)!! }
        assertEquals(0x1234ABCD, parsed.first().id)
        val parts = arrayOfNulls<ByteArray>(parsed.first().total)
        parsed.forEach { parts[it.index] = it.data }
        assertEquals(card.copy(notes = ""), MedicalBeaconCodec.assemble(parts.toList()))
    }

    @Test fun emptyCardSendsNothing() {
        assertNull(MedicalBeaconCodec.encode(1, MedicalCard()))
    }

    @Test fun missingChunkIsNotAssembled() {
        val chunks = MedicalBeaconCodec.encode(1, card)!!.map { MedicalBeaconCodec.decodeChunk(it)!! }
        val parts = arrayOfNulls<ByteArray>(chunks.first().total)
        chunks.drop(1).forEach { parts[it.index] = it.data }
        assertNull(MedicalBeaconCodec.assemble(parts.toList()))
    }

    @Test fun hugeCardIsTrimmedToFit() {
        val big = card.copy(notes = "x".repeat(2000), meds = List(40) { "약$it" })
        val chunks = MedicalBeaconCodec.encode(1, big)
        assertTrue(chunks == null || chunks.size <= MedicalBeaconCodec.MAX_CHUNKS)
    }
}
