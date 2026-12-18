package com.magicconch.survival.mesh

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ObstructionWindowTest {
    @Test fun archivedReportsCannotSuggestDetours() {
        val row = SituationRecord("room", "author", "id", 1000L, 1, SituationRecord.OBSTRUCTION,
            "name", "closed", 37.56, 126.97, byteArrayOf())
        assertFalse(row.activeObstruction(999L))
        assertTrue(row.activeObstruction(row.suggestUntil - 1))
        assertFalse(row.activeObstruction(row.suggestUntil))
        assertTrue(row.suggestUntil < row.expires)
        assertFalse(row.copy(revision = 2).activeObstruction(row.suggestUntil))
        assertFalse(row.copy(category = SituationRecord.WITHDRAWN).activeObstruction(row.created))
        assertFalse(row.copy(lat = null, lon = null).activeObstruction(row.created))
    }
}
