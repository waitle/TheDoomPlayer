package com.magicconch.survival.kb.pack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlainDocsTest {
    @Test
    fun markdownUsesFirstHeadingAndFlattensSubHeadings() {
        val md = "---\ntags: [발전기, 장비]\n---\n# 혼다 EU22i 발전기\n\n개요\n\n### 시동 방법\n초크를 닫고 줄을 당긴다.\n"
        val a = PlainDocs.articles("장비/발전기.md", md, "내 자료", 1200, HashSet()).single()
        assertEquals("혼다 EU22i 발전기", a.title)
        assertEquals("장비", a.category)
        assertEquals(listOf("발전기", "장비"), a.tags)
        assertEquals("장비_발전기", a.id)
        assertTrue(a.body, a.body.contains("## 시동 방법"))
        assertFalse(a.body.contains("# 혼다"))
    }

    @Test
    fun plainTextKeepsFileNameAsTitleAndRootCategory() {
        val a = PlainDocs.articles("혈액형.txt", "﻿# 이건 제목 아님\r\nA형 Rh+", "내 폴더", 1200, HashSet()).single()
        assertEquals("혈액형", a.title)
        assertEquals("내 폴더", a.category)
        assertTrue(a.body.startsWith("# 이건 제목 아님\nA형"))
    }

    @Test
    fun htmlDropsScriptsAndKeepsHeadingsAndTables() {
        val html = """<html><head><title>정수기 설명서</title><style>p{}</style></head><body>
            <script>alert(1)</script><h2>필터 교체</h2><p>6개월마다 &amp; 물맛이 변하면</p>
            <table><tr><td>필터</td><td>3,000L</td></tr></table></body></html>"""
        val a = PlainDocs.articles("정수기.html", html, "x", 1200, HashSet()).single()
        assertEquals("정수기 설명서", a.title)
        assertTrue(a.body, a.body.contains("## 필터 교체"))
        assertTrue(a.body, a.body.contains("6개월마다 & 물맛이 변하면"))
        assertTrue(a.body, a.body.contains("필터 | 3,000L"))
        assertFalse(a.body.contains("alert"))
        assertFalse(a.body.contains("p{}"))
    }

    @Test
    fun emptyOrDuplicateFilesGetDistinctIdsOrNothing() {
        val used = HashSet<String>()
        assertTrue(PlainDocs.articles("빈.md", "# 제목만\n", "x", 1200, used).isEmpty())
        val a = PlainDocs.articles("a/b.md", "본문", "x", 1200, used).single()
        val b = PlainDocs.articles("a_b.txt", "본문", "x", 1200, used).single()
        assertEquals("a_b", a.id)
        assertEquals("a_b_2", b.id)
        assertFalse(PlainDocs.supports("manual.pdf"))
        assertTrue(PlainDocs.supports("MANUAL.MD"))
    }

    @Test
    fun builtPackAnswersQuestionAboutUserManual() {
        val used = HashSet<String>()
        val docs = listOf(
            "장비/발전기.md" to "# 휴대용 발전기 설명서\n\n## 시동\n연료 밸브를 열고 초크를 닫은 뒤 시동 줄을 당긴다.\n\n## 오일 교환\n처음 20시간 사용 후 엔진 오일을 교환한다. 오일은 10W-30 을 0.4L 넣는다.",
            "집.txt" to "우리 집 차단기는 현관 신발장 위에 있다. 가스 밸브는 베란다 보일러 옆.",
        ).flatMap { (rel, text) -> PlainDocs.articles(rel, text, "내 자료", 1200, used).map { it to rel } }
        val file = PackFixtures.temp("userdocs")
        PackFixtures.build(file, docs, PackMeta("user-docs", "내 자료"), level = 3)
        val lib = PackLibrary()
        lib.replace(listOf(PackFixtures.open(file)))
        try {
            val hits = lib.retrieve("발전기 오일 교환 언제 해?")
            assertTrue(hits.joinToString { it.chunk.article.title + ">" + it.chunk.heading }, hits.any { it.chunk.text.contains("10W-30") })
        } finally {
            lib.close()
        }
    }
}
