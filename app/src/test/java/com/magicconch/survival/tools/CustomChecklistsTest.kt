package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomChecklistsTest {
    private val c = CustomChecklists

    @Test
    fun `목록과 항목을 추가·수정·삭제하고 저장 후 그대로 읽는다`() {
        var l = c.addList(emptyList(), "  캠핑 \n 준비 ", id = "a")
        l = c.addItem(l, "a", "텐트", id = "1")
        l = c.addItem(l, "a", "침낭", id = "2")
        l = c.editItem(l, "a", "1", "  텐트와  팩  ")
        l = c.renameList(l, "a", "캠핑")
        assertEquals(listOf(UserCheckList("a", "캠핑", listOf(UserCheckItem("1", "텐트와 팩"), UserCheckItem("2", "침낭")))), l)
        assertEquals(l, c.decode(c.encode(l)))

        l = c.deleteItem(l, "a", "1")
        assertEquals(listOf(UserCheckItem("2", "침낭")), l.single().items)
        assertTrue(c.deleteList(l, "a").isEmpty())
    }

    @Test
    fun `빈 글은 받지 않고 기존 값을 지킨다`() {
        val l = c.addItem(c.addList(emptyList(), "목록", id = "a"), "a", "물", id = "1")
        assertEquals(l, c.addList(l, "   "))
        assertEquals(l, c.addItem(l, "a", " \n "))
        assertEquals(l, c.editItem(l, "a", "1", ""))
        assertEquals(l, c.renameList(l, "a", " "))
    }

    @Test
    fun `깨진 저장 값과 겹친 id 는 버린다`() {
        assertTrue(c.decode(null).isEmpty())
        assertTrue(c.decode("not json").isEmpty())
        val raw = """[{"id":"a","t":"A","i":[{"id":"1","t":"x"},{"id":"1","t":"dup"},{"id":"2","t":" "}]},{"id":"a","t":"B"},{"id":"b","t":""}]"""
        assertEquals(listOf(UserCheckList("a", "A", listOf(UserCheckItem("1", "x")))), c.decode(raw))
    }

    @Test
    fun `개수와 길이 상한을 지킨다`() {
        var l = c.addList(emptyList(), "x".repeat(100), id = "a")
        assertEquals(c.MAX_TITLE, l.single().title.length)
        repeat(c.MAX_ITEMS + 5) { l = c.addItem(l, "a", "i$it", id = "$it") }
        assertEquals(c.MAX_ITEMS, l.single().items.size)
        repeat(c.MAX_LISTS + 5) { l = c.addList(l, "L$it", id = "L$it") }
        assertEquals(c.MAX_LISTS, l.size)
        assertTrue(c.checkKey("a").startsWith("chk_"))
    }
}
