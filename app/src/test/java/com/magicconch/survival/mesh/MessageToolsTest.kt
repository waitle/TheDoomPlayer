package com.magicconch.survival.mesh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class MessageToolsTest {
    private fun m(id: String, text: String, kind: Int = MessageKind.TEXT) =
        ChatMessage(id, "r", "pub", "nick", 0, 0, kind, text)

    @Test fun searchIgnoresCaseAndSurroundingSpacesAndKeepsOrder() {
        val list = listOf(m("1", "Water at the well"), m("2", "불 피우기"), m("3", "no WATER here"))
        assertEquals(listOf(0, 2), MessageSearch.matches(list, "  water "))
        assertEquals(listOf(1), MessageSearch.matches(list, "피우"))
        assertEquals(emptyList<Int>(), MessageSearch.matches(list, ""))
        assertEquals(emptyList<Int>(), MessageSearch.matches(list, "   "))
        assertEquals(emptyList<Int>(), MessageSearch.matches(list, "없는말"))
    }

    @Test fun placeSearchLooksAtTheNameOnlyNotTheCategory() {
        val place = m("p", "식수\n우물", MessageKind.PLACE)
        assertEquals("우물", MessageSearch.searchableText(place))
        assertEquals(listOf(0), MessageSearch.matches(listOf(place), "우물"))
        assertEquals(emptyList<Int>(), MessageSearch.matches(listOf(place), "식수"))
    }

    @Test fun rangesFindEveryNonOverlappingHit() {
        assertEquals(listOf(0..1, 4..5), MessageSearch.ranges("abXXabYY", "ab"))
        assertEquals(listOf(0..1), MessageSearch.ranges("AB", "ab"))
        assertEquals(emptyList<IntRange>(), MessageSearch.ranges("abc", ""))
    }

    @Test fun imageFormatIsSniffedFromContent() {
        val webp = "RIFF".toByteArray() + ByteArray(4) + "WEBPVP8 ".toByteArray()
        val heic = byteArrayOf(0, 0, 0, 24) + "ftypheic".toByteArray() + ByteArray(8)
        val other = byteArrayOf(0, 0, 0, 24) + "ftypisom".toByteArray() + ByteArray(8)
        assertSame(ImageFormats.WEBP, ImageFormats.sniff(webp))
        assertSame(ImageFormats.HEIC, ImageFormats.sniff(heic))
        assertNull(ImageFormats.sniff(other))
        assertNull(ImageFormats.sniff(ByteArray(5)))
        assertEquals("webp", ImageFormats.WEBP.extension)
        assertEquals("image/heic", ImageFormats.HEIC.mime)
    }
}
