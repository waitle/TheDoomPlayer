package com.magicconch.survival.kb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PackTiersTest {
    private fun json(manifest: String = "packs/a.json", tierPacks: String = "\"a\", \"b\"") = """
        {"format": 1, "kind": "collection", "id": "survival-tiers", "updated": "2026-11-13",
         "packs": {
           "a": {"manifest": "$manifest", "version": "2", "lang": "ko", "bytes": 1000},
           "b": {"manifest": "packs/b.json", "version": "1", "lang": "ko", "bytes": 500}
         },
         "tiers": [
           {"id": "t16", "title": "확장 16GB", "limit": 16000000000, "bytes": 1500, "packs": [$tierPacks]},
           {"id": "t8", "title": "기본 8GB", "limit": 8000000000, "bytes": 1000, "packs": ["a"]},
           {"id": "t32", "title": "32GB", "limit": 32000000000, "bytes": 0, "packs": []}
         ]}
    """

    @Test
    fun `레벨을 크기 순으로 읽고 팩 크기를 더한다`() {
        val c = PackTiers.parse(json())
        assertEquals("2026-11-13", c.updated)
        assertEquals(listOf(8, 16, 32), c.tiers.map { it.gigabytes })
        assertEquals(listOf(1000L, 1500L, 0L), c.tiers.map { it.bytes })
        assertEquals(listOf("packs/a.json", "packs/b.json"), c.tiers[1].packs.map { it.manifest })
        assertTrue(c.tiers[2].packs.isEmpty())
    }

    @Test
    fun `같은 id 와 version 이 설치된 팩은 받지 않는다`() {
        val t16 = PackTiers.parse(json()).tiers[1]
        assertEquals(listOf("a", "b"), PackTiers.pending(t16, emptyMap()).map { it.id })
        assertEquals(listOf("a"), PackTiers.pending(t16, mapOf("a" to "1", "b" to "1")).map { it.id })
        assertTrue(PackTiers.pending(t16, mapOf("a" to "2", "b" to "1")).isEmpty())
    }

    @Test
    fun `잘못된 목록은 받아들이지 않는다`() {
        assertThrows(Exception::class.java) { PackTiers.parse(json(tierPacks = "\"a\", \"nope\"")) }
        for (bad in listOf("https://evil.example/a.json", "/packs/a.json", "../a.json", "packs/../../a.json", "packs/a.kbpack")) {
            assertThrows(bad, Exception::class.java) { PackTiers.parse(json(manifest = bad)) }
        }
        assertThrows(Exception::class.java) { PackTiers.parse(json().replace("\"format\": 1", "\"format\": 2")) }
        assertThrows(Exception::class.java) { PackTiers.parse("{}") }
    }
}
