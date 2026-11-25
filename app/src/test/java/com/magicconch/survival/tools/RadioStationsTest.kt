package com.magicconch.survival.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioStationsTest {
    private fun st(id: String, group: String = "", country: String = "") = Station(id.uppercase(), "http://x/$id", uuid = id, group = group, country = country)
    private fun ids(l: List<Station>) = l.joinToString("") { it.id }

    @Test
    fun `moving down and up lands on the target position`() {
        val l = listOf(st("a"), st("b"), st("c"), st("d"))
        assertEquals("bcad", ids(StationOps.moved(l, "a", "c")))
        assertEquals("dabc", ids(StationOps.moved(l, "d", "a")))
        assertEquals("abcd", ids(StationOps.moved(l, "a", "a")))
        assertEquals("abcd", ids(StationOps.moved(l, "a", "nope")))
    }

    @Test
    fun `moving inside a filtered view keeps the others in order`() {
        val l = listOf(st("a", "g"), st("x"), st("b", "g"), st("y"))
        assertEquals("xbay", ids(StationOps.moved(l, "a", "b")))
        assertEquals("baxy", ids(StationOps.moved(l, "b", "a")))
    }

    @Test
    fun `filters select by group country and recents`() {
        val l = listOf(st("a", "g", "KR"), st("b", "h", "KR"), st("c", "g", "US"))
        val recents = listOf(st("z"))
        assertEquals("ac", ids(StationOps.filtered(l, recents, StationOps.groupFilter("g"))))
        assertEquals("ab", ids(StationOps.filtered(l, recents, StationOps.countryFilter("KR"))))
        assertEquals("z", ids(StationOps.filtered(l, recents, StationOps.FILTER_RECENT)))
        assertEquals("abc", ids(StationOps.filtered(l, recents, StationOps.FILTER_ALL)))
    }

    @Test
    fun `adding skips stations with the same id or address`() {
        val l = listOf(st("a"))
        assertEquals(1, StationOps.added(l, listOf(st("a"))).size)
        assertEquals(1, StationOps.added(l, listOf(Station("Same", "http://x/a"))).size)
        assertEquals("ab", ids(StationOps.added(l, listOf(st("b"), st("b")))))
    }

    @Test
    fun `renaming a group to blank only dissolves it`() {
        val l = listOf(st("a", "g"), st("b", "h"))
        assertEquals(listOf("n", "h"), StationOps.renamedGroup(l, "g", " n ").map { it.group })
        val dissolved = StationOps.renamedGroup(l, "g", "")
        assertEquals(2, dissolved.size)
        assertEquals(listOf("h"), StationOps.groups(dissolved))
    }

    @Test
    fun `sorting by country is stable and keeps unknown countries last`() {
        val l = listOf(st("a", country = "US"), st("b"), st("c", country = "KR"), st("d", country = "US"))
        assertEquals("cadb", ids(StationOps.sortedByCountry(l)))
    }

    @Test
    fun `recents move to the front without duplicates and are capped`() {
        var r = emptyList<Station>()
        listOf("a", "b", "a").forEach { r = StationOps.pushRecent(r, st(it)) }
        assertEquals("ab", ids(r))
        (0 until 30).forEach { r = StationOps.pushRecent(r, st("s$it")) }
        assertEquals(20, r.size)
    }

    @Test
    fun `saved list round trips and old format still loads`() {
        val l = listOf(Station("A", "http://a", "u", "KR", "news", "AAC", 128, "G", "bbc"), Station("B", "http://b"))
        assertEquals(l, StationOps.decode(StationOps.encode(l)))
        val legacy = StationOps.decode("""[{"name":"Old","url":"http://old"}]""")
        assertEquals(listOf(Station("Old", "http://old")), legacy)
        assertEquals("http://old", legacy[0].id)
        assertTrue(StationOps.decode("not json").isEmpty())
        assertTrue(StationOps.decode(null).isEmpty())
    }

    @Test
    fun `m3u round trips group country and id`() {
        val uuid = "c038a859-7be1-11e9-aa30-52543be04c81"
        val l = listOf(Station("KBS, 1R", "https://k/1", uuid = uuid, country = "KR", group = "News \"KR\""), Station("Plain", "http://p"))
        val parsed = StationOps.parseM3u(StationOps.toM3u(l) { it.name })
        assertEquals(2, parsed.size)
        assertEquals("KBS, 1R", parsed[0].name)
        assertEquals(uuid, parsed[0].uuid)
        assertEquals("KR", parsed[0].country)
        assertEquals("News KR", parsed[0].group)
        assertEquals(Station("Plain", "http://p"), parsed[1])
    }

    @Test
    fun `m3u from other players tolerates comments and non http lines`() {
        val text = "﻿#EXTM3U\r\n#EXTINF:-1 tvg-id=\"CNN.us\" group-title=\"a,b\",Name\r\nhttp://one\r\n#comment\r\nfile:///local.mp3\r\nhttp://two\r\n"
        val parsed = StationOps.parseM3u(text)
        assertEquals(listOf("http://one", "http://two"), parsed.map { it.url })
        assertEquals("Name", parsed[0].name)
        assertEquals("", parsed[0].uuid)
        assertEquals("a,b", parsed[0].group)
        assertEquals("http://two", parsed[1].name)
    }

    @Test
    fun `flag emoji needs a two letter code`() {
        assertEquals("🇰🇷", flagEmoji("kr"))
        assertEquals("", flagEmoji(""))
        assertEquals("", flagEmoji("KOR"))
        assertEquals("", flagEmoji("1A"))
    }

    @Test
    fun `detail hides unknown codec and limits tags`() {
        assertEquals("AAC 128 kbps · a, b, c", Station("n", "u", codec = "AAC", bitrate = 128, tags = "a, b,c,d").detail())
        assertEquals("", Station("n", "u", codec = "UNKNOWN").detail())
    }

    @Test
    fun `search path encodes text and only sends chosen filters`() {
        val p = RadioDirectory.searchPath(RadioQuery("kbs 1", "KR", "news", RadioOrder.CLICKS), 40)
        assertTrue(p, p.contains("name=kbs+1"))
        assertTrue(p, p.contains("countrycode=KR"))
        assertTrue(p, p.contains("tag=news"))
        assertTrue(p, p.contains("order=clickcount&reverse=true"))
        assertTrue(p, p.contains("offset=40"))
        val bare = RadioDirectory.searchPath(RadioQuery(order = RadioOrder.NAME), 0)
        assertFalse(bare, bare.contains("name=") || bare.contains("countrycode") || bare.contains("tag="))
        assertTrue(bare, bare.contains("order=name&reverse=false"))
    }

    @Test
    fun `directory parser prefers resolved url and drops duplicates and bad rows`() {
        val json = """[
            {"name":"KBS","url":"http://raw.pls","url_resolved":"https://real","stationuuid":"1","countrycode":"KR","tags":"news","codec":"AAC","bitrate":64},
            {"name":"kbs ","url":"http://other","url_resolved":"","stationuuid":"2","countrycode":"KR"},
            {"name":"KBS","url":"http://us","url_resolved":"","stationuuid":"3","countrycode":"US"},
            {"name":"","url":"http://noname","stationuuid":"4"},
            {"name":"Bad","url":"rtsp://x","url_resolved":"","stationuuid":"5"}
        ]"""
        val out = RadioDirectory.parseStations(json)
        assertEquals(listOf("1", "3"), out.map { it.uuid })
        assertEquals("https://real", out[0].url)
        assertEquals("http://us", out[1].url)
        assertEquals(64, out[0].bitrate)
    }

    @Test
    fun `countries parser skips empty and malformed rows`() {
        val json = """[{"iso_3166_1":"KR","name":"Korea","stationcount":10},{"iso_3166_1":"","name":"x","stationcount":3},{"iso_3166_1":"US","name":"y","stationcount":0}]"""
        assertEquals(listOf(RadioCountry("KR", "Korea", 10)), RadioDirectory.parseCountries(json))
    }

    @Test
    fun `resolved url needs ok and http`() {
        assertEquals("https://x", RadioDirectory.parseResolved("""{"ok":true,"url":"https://x"}"""))
        assertNull(RadioDirectory.parseResolved("""{"ok":false,"url":"https://x"}"""))
        assertNull(RadioDirectory.parseResolved("""{"ok":true,"url":"ftp://x"}"""))
        assertNull(RadioDirectory.parseResolved("nope"))
    }
}
