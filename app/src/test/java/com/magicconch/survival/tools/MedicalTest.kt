package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MedicalTest {
    private val labels = MedicalLabels("이름", "생일", "혈액형", "알레르기", "지병", "약", "기타", "연락처")

    @Test
    fun `저장한 카드는 그대로 다시 읽힌다`() {
        val c = MedicalCard("홍길동", "1990-01-02", "A+", "페니실린", "천식", listOf("타이레놀 500mg", "벤토린"), "임플란트",
            listOf(MedContact("김철수", "010-1234-5678", "형"), MedContact("", "02-123-4567")))
        assertEquals(c, MedicalStore.parse(MedicalStore.toJson(c)))
        assertEquals(MedicalCard(), MedicalStore.parse("{}"))
    }

    @Test
    fun `같은 약은 두 번 들어가지 않는다`() {
        val c = MedicalLogic.addMed(MedicalCard(), " 타이레놀 ")
        assertEquals(listOf("타이레놀"), c.meds)
        assertSame(c, MedicalLogic.addMed(c, "타이레놀"))
        assertSame(c, MedicalLogic.addMed(c, "  "))
    }

    @Test
    fun `빈 칸은 글에 나오지 않는다`() {
        val c = MedicalCard(blood = "O-", meds = listOf("a", "b"), contacts = listOf(MedContact("엄마", "010", "모")))
        assertEquals("의료 카드\n혈액형: O-\n약: a, b\n연락처: 엄마 (모) 010", MedicalLogic.text(c, labels, "의료 카드"))
        assertTrue(MedicalCard().isEmpty)
        assertTrue(MedicalLogic.rows(MedicalCard(), labels).isEmpty())
    }
}
