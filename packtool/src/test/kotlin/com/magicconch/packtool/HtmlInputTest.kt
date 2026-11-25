package com.magicconch.packtool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HtmlInputTest {
    private val page = """
        <!doctype html>
        <html><head><title>응급 처치 안내</title><style>body { color: red }</style><script>var tracking = 1;</script></head>
        <body>
          <header class="site"><a href="/">로고 메뉴</a></header>
          <nav><ul><li>홈</li><li>목록</li></ul></nav>
          <div role="navigation">빵부스러기 경로</div>
          <main><article>
            <header><h1>응급 처치 안내</h1></header>
            <p>상처를 깨끗한 물로 씻는다.<br>거즈로 누른다.</p>
            <h2>출혈</h2>
            <p>피가 멈출 때까지 <b>세게</b> 누른다.</p>
            <ul><li>팔을 심장보다 높이 든다.</li><li>지혈대는 마지막 수단이다.</li></ul>
            <h3>코피</h3>
            <p>고개를 앞으로 숙인다.</p>
            <h2>화상</h2>
            <pre>찬물   10분
            식히기</pre>
            <aside>광고 상자</aside>
          </article></main>
          <footer>저작권 꼬리말</footer>
          <noscript>스크립트를 켜라</noscript>
        </body></html>
    """.trimIndent()

    @Test
    fun headingsBecomeSectionsAndChromeIsStripped() {
        val a = HtmlInput.parse(page, "aid", "응급", "fallback")!!
        assertEquals("응급 처치 안내", a.title)
        assertEquals("응급", a.category)
        assertEquals(listOf("## 출혈", "## 출혈 > 코피", "## 화상"), a.body.lines().filter { it.startsWith("## ") })
        assertTrue(a.body, a.body.startsWith("상처를 깨끗한 물로 씻는다.\n거즈로 누른다."))
        assertTrue(a.body, "피가 멈출 때까지 세게 누른다." in a.body)
        assertTrue(a.body, "팔을 심장보다 높이 든다.\n\n지혈대는" in a.body)
        assertTrue("pre keeps its lines\n${a.body}", "찬물 10분\n식히기" in a.body)
        for (junk in listOf("로고", "홈", "빵부스러기", "광고", "저작권", "스크립트", "tracking", "color")) assertFalse("$junk\n${a.body}", junk in a.body)
    }

    @Test
    fun titleFallsBackToFirstHeadingThenFileName() {
        assertEquals("불 피우기", HtmlInput.parse("<body><h1>불 피우기</h1><p>마른 나뭇가지를 모은다.</p></body>", "f", "c", "file")!!.title)
        val noHeading = HtmlInput.parse("<body><p>마른 나뭇가지를 모은다.</p></body>", "f", "c", "file")!!
        assertEquals("file", noHeading.title)
        assertEquals("마른 나뭇가지를 모은다.", noHeading.body)
    }

    @Test
    fun pageWithoutBodyTextGivesNull() {
        assertNull(HtmlInput.parse("<html><body><nav>메뉴</nav><script>x()</script></body></html>", "e", "c", "empty"))
    }

    @Test
    fun tableRowsStayOneLineAndTableStaysOneParagraph() {
        val a = HtmlInput.parse(
            "<body><h2>용량</h2><table><caption>소아 용량</caption><tr><th>체중</th><th>용량</th></tr>" +
                "<tr><td>10 kg</td><td>2.5 mL</td></tr><tr><td>20 kg</td><td></td><td>5 mL</td></tr></table><p>끝.</p></body>",
            "t", "c", "f",
        )!!
        assertTrue(a.body, "소아 용량\n체중 | 용량\n10 kg | 2.5 mL\n20 kg | 5 mL" in a.body)
        assertFalse(a.body, "\n\n10 kg" in a.body || "10 kg\n\n" in a.body)
    }

    @Test
    fun bodyLineThatLooksLikeHeadingIsEscaped() {
        val a = HtmlInput.parse("<body><h2>절</h2><pre>## 이건 본문</pre><h2>다음 절</h2><p>끝.</p></body>", "e", "c", "t")!!
        assertEquals(listOf("## 절", "## 다음 절"), a.body.lines().filter { it.startsWith("## ") })
        assertTrue(a.body, "# 이건 본문" in a.body)
    }
}
