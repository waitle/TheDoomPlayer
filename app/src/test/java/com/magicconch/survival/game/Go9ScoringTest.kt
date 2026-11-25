package com.magicconch.survival.game

import com.magicconch.survival.game.nest.Go9
import com.magicconch.survival.game.nest.GoState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** 2연속 패스 뒤 계가 단계. */
class Go9ScoringTest {
    private fun mv(i: Int) = byteArrayOf(i.toByte())

    /** 왼쪽 한 줄에 흑 9개, 그 옆 줄 첫 칸에 백 1개를 두고 양쪽이 패스한 판. */
    private fun scoring(): GoState {
        var s = Go9.initial(0, 2)
        for (y in 0 until 9) {
            s = Go9.apply(s, 0, mv(y * 9))!!
            s = Go9.apply(s, 1, mv(if (y == 0) 8 else Go9.PASS))!!
        }
        return Go9.apply(s, 0, mv(Go9.PASS))!!
    }

    @Test fun twoPassesStartScoringInsteadOfEnding() {
        val s = scoring()
        assertNotNull(s.dead)
        assertNull(Go9.outcome(s))
        assertTrue(Go9.legal(s).any { it[0].toInt() == Go9.CONFIRM })
    }

    @Test fun bothConfirmsEndAndDeadStonesAreRemoved() {
        val s = scoring()
        val t = s.turn
        val marked = Go9.apply(s, t, mv(8))!!
        assertTrue(marked.dead!![8])
        assertEquals(t, marked.turn)
        val a = Go9.apply(marked, t, mv(Go9.CONFIRM))!!
        assertNull(Go9.outcome(a))
        val b = Go9.apply(a, 1 - t, mv(Go9.CONFIRM))!!
        assertNotNull(Go9.outcome(b))
        assertEquals(0, Go9.liveCells(b)[8])
    }

    @Test fun toggleCancelsOpponentConfirm() {
        val s = scoring()
        val t = s.turn
        val a = Go9.apply(s, t, mv(Go9.CONFIRM))!!
        val changed = Go9.apply(a, 1 - t, mv(8))!!
        assertEquals(0, changed.confirmed)
        assertEquals(1 - t, changed.turn)
        val b = Go9.apply(changed, 1 - t, mv(Go9.CONFIRM))!!
        assertNull(Go9.outcome(b))
        assertEquals(t, b.turn)
    }

    @Test fun badScoringMovesAreRejected() {
        val s = scoring()
        val t = s.turn
        assertNull(Go9.apply(s, t, mv(Go9.PASS)))
        assertNull(Go9.apply(s, t, mv(40)))
        assertNull(Go9.apply(s, t, mv(83)))
        assertNull(Go9.apply(s, t, mv(-1)))
        assertNull(Go9.apply(s, 1 - t, mv(Go9.CONFIRM)))
        assertNull(Go9.apply(s, t, byteArrayOf()))
    }

    @Test fun scoringIsCappedAndCountsAllStonesAlive() {
        var s = scoring()
        val t = s.turn
        repeat(Go9.MAX_SCORING) { s = Go9.apply(s, t, mv(8))!! }
        assertNotNull(Go9.outcome(s))
        assertFalse(s.dead!!.any { it })
    }

    @Test fun botConfirmsAtOnceAndGameEnds() {
        var s = scoring()
        val rng = Random(1)
        repeat(2) {
            if (Go9.outcome(s) == null) {
                val m = Go9.bot(s, s.turn, rng, 1, 100)!!
                assertEquals(Go9.CONFIRM, m[0].toInt())
                s = Go9.apply(s, s.turn, m)!!
            }
        }
        assertNotNull(Go9.outcome(s))
    }
}
