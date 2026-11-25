package com.magicconch.survival.game

import com.magicconch.survival.game.nest.Xiangqi
import com.magicconch.survival.game.nest.XqState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** 장군 판정은 탐색이 가장 많이 부르는 곳이라 상대 수를 모두 만들지 않고 궁에서 거꾸로 훑는다. 기물마다 그 규칙을 확인한다. */
class XiangqiCheckTest {
    private fun at(r: Int, c: Int) = r * 9 + c

    /** 붉은 궁은 (9,4), 검은 궁은 (0,3). 서로 마주 보지 않는다. */
    private fun redChecked(vararg pieces: Pair<Int, Int>): Boolean {
        val b = IntArray(90)
        b[at(9, 4)] = 1
        b[at(0, 3)] = -1
        pieces.forEach { (sq, v) -> b[sq] = v }
        return Xiangqi.checked(XqState(b, 0))
    }

    @Test fun chariotChecksAlongAnOpenLine() {
        assertTrue(redChecked(at(5, 4) to -5))
        assertTrue(redChecked(at(9, 0) to -5))
        assertFalse(redChecked(at(5, 4) to -5, at(7, 4) to 7))
        assertFalse(redChecked(at(5, 5) to -5))
        assertFalse(redChecked(at(5, 4) to 5))
    }

    @Test fun cannonNeedsExactlyOneScreen() {
        assertFalse(redChecked(at(5, 4) to -6))
        assertTrue(redChecked(at(5, 4) to -6, at(7, 4) to 7))
        assertTrue(redChecked(at(5, 4) to -6, at(7, 4) to -7))
        assertFalse(redChecked(at(5, 4) to -6, at(7, 4) to 7, at(6, 4) to 2))
    }

    @Test fun horseIsBlockedByItsLeg() {
        // (7,3)의 마는 아래로 두 칸, 옆으로 한 칸 가서 궁을 잡는다. 다리는 (8,3).
        assertTrue(redChecked(at(7, 3) to -4))
        assertFalse(redChecked(at(7, 3) to -4, at(8, 3) to 7))
        // (8,2)의 마는 옆으로 두 칸, 아래로 한 칸. 다리는 (8,3).
        assertTrue(redChecked(at(8, 2) to -4))
        assertFalse(redChecked(at(8, 2) to -4, at(8, 3) to -7))
        // 다리가 아닌 칸의 기물은 막지 못한다.
        assertTrue(redChecked(at(7, 3) to -4, at(8, 4) to 2))
    }

    @Test fun pawnChecksForwardAndSidewaysAfterTheRiver() {
        assertTrue(redChecked(at(8, 4) to -7))
        assertTrue(redChecked(at(9, 3) to -7))
        assertTrue(redChecked(at(9, 5) to -7))
        assertFalse(redChecked(at(8, 3) to -7))
        // 병은 뒤로 가지 못한다.
        val b = IntArray(90)
        b[at(8, 4)] = 1
        b[at(0, 3)] = -1
        b[at(9, 4)] = -7
        assertFalse(Xiangqi.checked(XqState(b, 0)))
        // 붉은 병은 위로 간다.
        val k = IntArray(90)
        k[at(9, 4)] = 1
        k[at(0, 3)] = -1
        k[at(1, 3)] = 7
        assertTrue(Xiangqi.checked(XqState(k, 1)))
        k[at(1, 3)] = 0
        k[at(0, 4)] = 7
        assertTrue(Xiangqi.checked(XqState(k, 1)))
    }

    @Test fun generalsMayNotFaceEachOther() {
        val b = IntArray(90)
        b[at(9, 4)] = 1
        b[at(0, 4)] = -1
        assertTrue(Xiangqi.checked(XqState(b, 0)))
        b[at(5, 4)] = 7
        assertFalse(Xiangqi.checked(XqState(b, 0)))
    }

    @Test fun noLegalMoveLeavesTheMoverInCheck() {
        var positions = 0
        for (seed in 0 until 60) {
            val rng = Random(seed)
            var s = Xiangqi.initial(seed, 2)
            while (Xiangqi.outcome(s) == null) {
                val mover = s.turn
                val moves = Xiangqi.legal(s)
                for (m in moves) {
                    val next = requireNotNull(Xiangqi.apply(s, mover, m))
                    assertFalse(Xiangqi.checked(XqState(next.cells, mover)))
                }
                s = requireNotNull(Xiangqi.apply(s, mover, moves[rng.nextInt(moves.size)]))
                positions++
            }
        }
        assertTrue(positions > 1000)
    }

    @Test fun botStillFindsTheSameOpening() {
        // 속도를 고치기 전의 탐색 결과. 규칙이나 평가를 일부러 바꾼 것이 아니라면 그대로여야 한다.
        val rng = Random(3)
        var s = Xiangqi.initial(11, 2)
        val played = StringBuilder()
        repeat(6) {
            val m = requireNotNull(Xiangqi.bot(s, s.turn, rng, 3, 150_000))
            played.append("%02x%02x.".format(m[0], m[1]))
            s = requireNotNull(Xiangqi.apply(s, s.turn, m))
        }
        assertEquals("4607.0807.4045.191a.4521.0746.", played.toString())
    }
}
