package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class KnotGuideTest {
    /** 도감 팩 원본(tools/field_guide/species_full.json)의 매듭 id. */
    private fun packIds(): List<String> {
        val text = File("../tools/field_guide/species_full.json").readText()
        val start = text.indexOf("\"knot\": [")
        val body = text.substring(start, text.indexOf(']', start))
        return Regex("\"id\"\\s*:\\s*\"([^\"]+)\"").findAll(body).map { it.groupValues[1] }.toList()
    }

    private class Res(val strings: List<String>, val arrays: Map<String, Int>)

    private fun read(f: File): Res {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f)
        val strings = doc.getElementsByTagName("string").let { n -> (0 until n.length).map { (n.item(it) as Element).getAttribute("name") } }
        val arrays = doc.getElementsByTagName("string-array").let { n ->
            (0 until n.length).associate { i -> val e = n.item(i) as Element; e.getAttribute("name") to e.getElementsByTagName("item").length }
        }
        return Res(strings, arrays)
    }

    @Test
    fun everyPackKnotHasPictureAndText() {
        val ids = packIds()
        assertEquals(16, ids.size)
        assertEquals(ids.toSet(), KNOT_SHAPES.keys)
        assertEquals(ids.toSet(), KNOT_TEXT.keys)
    }

    @Test
    fun stepsEndWithWholePicture() {
        KNOT_SHAPES.forEach { (id, k) ->
            assertTrue(id, k.steps.isNotEmpty())
            assertEquals(id, k.points, k.steps.last())
            assertTrue(id, k.steps.toList().zipWithNext().all { (a, b) -> a <= b })
            assertTrue(id, k.overs.size % 2 == 0)
            k.ropes.forEach { r -> assertEquals(id, r.layers.size * 2, r.xy.size) }
        }
    }

    @Test
    fun samplesFollowTheRope() {
        KNOT_SHAPES.forEach { (id, k) ->
            k.ropes.forEach { r ->
                val s = sampleRope(r)
                assertTrue(id, s.size > r.layers.size)
                assertEquals(id, r.xy[r.xy.size - 2], s.x.last(), 1e-4f)
                assertTrue(id, s.s.toList().zipWithNext().all { (a, b) -> a <= b })
                // 조각을 이으면 첫 점부터 끝 점까지 빠짐없이 덮는다.
                val p = ropePieces(s, s.size)
                assertEquals(id, 0, p.first()[1])
                assertEquals(id, s.size - 1, p.last()[2])
                p.zipWithNext().forEach { (a, b) -> assertEquals(id, a[2], b[1]) }
            }
        }
    }

    @Test
    fun everyLanguageHasEveryKnotString() {
        val res = File("src/main/res")
        val base = read(File(res, "values/strings_knots.xml"))
        KNOT_SHAPES.forEach { (id, k) ->
            val key = id.replace('-', '_')
            assertTrue(id, "knot_${key}_name" in base.strings)
            assertTrue(id, "knot_${key}_use" in base.strings)
            assertEquals(id, k.steps.size, base.arrays["knot_${key}_steps"])
        }
        val langs = res.listFiles { f -> f.isDirectory && f.name.startsWith("values-") && File(f, "strings.xml").exists() }!!
        assertEquals(11, langs.size)
        langs.forEach { d ->
            val r = read(File(d, "strings_knots.xml"))
            assertEquals(d.name, base.strings, r.strings)
            assertEquals(d.name, base.arrays, r.arrays)
        }
    }
}
