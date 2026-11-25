package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChecklistsMoreTest {
    private fun supply(name: String, qty: Double, min: Double = 0.0) = Supply("id-$name", name, "장비", qty, "개", min, "", 0L)

    @Test
    fun `목록과 항목의 저장 키는 겹치지 않는다`() {
        assertEquals(MORE_CHECKLISTS.size, MORE_CHECKLISTS.map { it.key }.toSet().size)
        MORE_CHECKLISTS.forEach { l ->
            assertTrue(l.key, l.items.size >= 10)
            assertEquals(l.key, l.items.size, l.items.map { it.key }.toSet().size)
            assertEquals(l.key, l.items.size, l.items.map { it.res }.toSet().size)
        }
    }

    @Test
    fun `물품 기록의 수량과 부족 여부로 상태를 정한다`() {
        assertEquals(StockState.NONE, ChecklistLogic.state(null))
        assertEquals(StockState.NONE, ChecklistLogic.state(supply("손전등", 0.0)))
        assertEquals(StockState.IN_STOCK, ChecklistLogic.state(supply("손전등", 1.0)))
        assertEquals(StockState.LOW, ChecklistLogic.state(supply("건전지", 2.0, min = 4.0)))
    }

    @Test
    fun `기록에 수량이 있는 항목만 체크 대상으로 고른다`() {
        val supplies = listOf(supply("손전등", 1.0), supply("호루라기", 0.0), supply("건전지", 2.0, min = 4.0))
        val items = listOf("a" to "손전등", "b" to "호루라기", "c" to "건전지", "d" to "보조배터리", "e" to null)
        assertEquals(setOf("a", "c"), ChecklistLogic.stockedKeys(items, supplies))
    }
}
