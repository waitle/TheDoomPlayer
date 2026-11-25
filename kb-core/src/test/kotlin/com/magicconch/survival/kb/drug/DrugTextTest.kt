package com.magicconch.survival.kb.drug

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DrugTextTest {
    @Test
    fun stripsTagsAndKeepsLineBreaks() {
        val html = "<p>이 약은 두통,&nbsp;치통에 사용합니다.</p><p>1일 3회<br/>식후 복용</p>"
        assertEquals("이 약은 두통, 치통에 사용합니다.\n1일 3회\n식후 복용", DrugText.clean(html))
    }

    @Test
    fun decodesEntitiesAndCollapsesBlankLines() {
        assertEquals("A < B & \"C\" 가\n\nD", DrugText.clean("  A &lt; B &amp; &quot;C&quot; &#44032;  \n\n\n  D  "))
        assertEquals("&unknown;", DrugText.clean("&unknown;"))
    }

    @Test
    fun blankBecomesNull() {
        assertNull(DrugText.clean(null))
        assertNull(DrugText.clean("   "))
        assertNull(DrugText.clean("<p> </p><br>"))
    }

    @Test
    fun permitDocArticlesAndParagraphs() {
        val xml = """
            <DOC title="효능효과" type="EE">
              <SECTION title="">
                <ARTICLE title="1. 다음 환자에는 투여하지 말 것">
                  <PARAGRAPH tagName="p"><![CDATA[1) 이 약에 과민증 환자<br>2) 임부]]></PARAGRAPH>
                  <PARAGRAPH tagName="p">3) 수유부 &amp;lt;주의&amp;gt;</PARAGRAPH>
                </ARTICLE>
                <ARTICLE title="2. 보관 &amp; 취급"/>
              </SECTION>
            </DOC>
        """.trimIndent()
        assertEquals(
            "1. 다음 환자에는 투여하지 말 것\n1) 이 약에 과민증 환자\n2) 임부\n3) 수유부 <주의>\n\n2. 보관 & 취급",
            DrugText.permitDoc(xml),
        )
    }

    @Test
    fun permitDocWithoutXmlFallsBackToClean() {
        assertEquals("두통", DrugText.permitDoc("<p>두통</p>"))
        assertNull(DrugText.permitDoc(""))
    }

    @Test
    fun leafletEncodingRoundTrips() {
        val l = DrugLeaflet(efficacy = "효능", precautions = "주의\n\n경고", storage = "실온", source = DrugLeaflet.PERMIT)
        assertEquals(l, DrugLeaflet.decode(l.encode()))
    }
}
