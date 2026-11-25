package com.magicconch.packtool

import com.magicconch.survival.kb.drug.DrugLeaflet
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DrugLeafletParseTest {
    @Test
    fun easyRowBecomesCleanLeaflet() {
        val row = JSONObject(
            """
            {"itemSeq":"195700020","itemName":"활명수",
             "efcyQesitm":"<p>이 약은 식욕감퇴, 위부팽만감에 사용합니다.</p>",
             "useMethodQesitm":"<p>만 15세 이상 1회 1병(75 mL), 1일 3회 복용합니다.</p>",
             "atpnWarnQesitm":null,
             "atpnQesitm":"<p>3세 이하의 영유아는&nbsp;복용하지 마십시오.</p><p>임부는 의사와 상의하십시오.</p>",
             "intrcQesitm":"",
             "seQesitm":"<p>구역이 나타나면 복용을 중지하십시오.</p>",
             "depositMethodQesitm":"<p>실온에서 보관하십시오.</p>"}
            """.trimIndent(),
        )
        assertEquals(
            DrugLeaflet(
                efficacy = "이 약은 식욕감퇴, 위부팽만감에 사용합니다.",
                usage = "만 15세 이상 1회 1병(75 mL), 1일 3회 복용합니다.",
                precautions = "3세 이하의 영유아는 복용하지 마십시오.\n임부는 의사와 상의하십시오.",
                sideEffects = "구역이 나타나면 복용을 중지하십시오.",
                storage = "실온에서 보관하십시오.",
                source = DrugLeaflet.EASY,
            ),
            easyLeaflet(row),
        )
    }

    @Test
    fun warningComesBeforePrecautions() {
        val row = JSONObject("""{"atpnWarnQesitm":"<p>경고</p>","atpnQesitm":"<p>주의</p>"}""")
        assertEquals("경고\n\n주의", easyLeaflet(row)?.precautions)
    }

    @Test
    fun emptyRowIsNull() = assertNull(easyLeaflet(JSONObject("""{"itemSeq":"1","efcyQesitm":"<p> </p>"}""")))

    @Test
    fun permitDocsMapToSections() {
        val row = JSONObject().apply {
            put("ITEM_SEQ", "1")
            put("EE_DOC_DATA", """<DOC><SECTION><ARTICLE title="고혈압"/></SECTION></DOC>""")
            put("NB_DOC_DATA", """<DOC><SECTION><ARTICLE title="1. 경고"><PARAGRAPH><![CDATA[과량 투여 주의]]></PARAGRAPH></ARTICLE></SECTION></DOC>""")
        }
        assertEquals(
            DrugLeaflet(efficacy = "고혈압", precautions = "1. 경고\n과량 투여 주의", source = DrugLeaflet.PERMIT),
            permitLeaflet(row),
        )
    }

    @Test
    fun precautionArticlesSplitByTitle() {
        fun art(title: String, body: String) = """<ARTICLE title="$title"><PARAGRAPH><![CDATA[$body]]></PARAGRAPH></ARTICLE>"""
        val nb = "<DOC><SECTION>" +
            art("1. 다음 환자에는 투여하지 말 것.", "임부") +
            art("3. 이상반응", "구역") +
            art("5. 상호작용", "와파린") +
            art("8. 보관 및 취급상의 주의사항", "실온 보관") +
            art("9. 기타", "소아 주의") +
            "</SECTION></DOC>"
        val row = JSONObject().apply { put("ITEM_SEQ", "1"); put("NB_DOC_DATA", nb) }
        assertEquals(
            DrugLeaflet(
                precautions = "1. 다음 환자에는 투여하지 말 것.\n임부\n\n9. 기타\n소아 주의",
                interactions = "5. 상호작용\n와파린",
                sideEffects = "3. 이상반응\n구역",
                storage = "8. 보관 및 취급상의 주의사항\n실온 보관",
                source = DrugLeaflet.PERMIT,
            ),
            permitLeaflet(row),
        )
    }

    @Test
    fun itemsAcceptArrayWrappedOrSingle() {
        assertEquals(2, itemsOf(JSONObject("""{"items":[{"a":1},{"a":2}]}""")).size)
        assertEquals(1, itemsOf(JSONObject("""{"items":{"item":{"a":1}}}""")).size)
        assertEquals(2, itemsOf(JSONObject("""{"items":{"item":[{"a":1},{"a":2}]}}""")).size)
        assertEquals(0, itemsOf(JSONObject("""{"items":""}""")).size)
    }
}
