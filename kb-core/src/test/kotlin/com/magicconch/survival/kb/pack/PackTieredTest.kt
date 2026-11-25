package com.magicconch.survival.kb.pack

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.magicconch.survival.kb.Article
import com.magicconch.survival.kb.KnowledgeBase
import com.magicconch.survival.kb.pack.PackFixtures.build
import com.magicconch.survival.kb.pack.PackFixtures.guideArticles
import com.magicconch.survival.kb.pack.PackFixtures.open
import com.magicconch.survival.kb.pack.PackFixtures.temp
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** v2 문서 층(분류·목차·핵심어·dfts), 두 단계 검색, 훑어보기 API, v1 호환을 확인한다. */
class PackTieredTest {
    private val kb = KnowledgeBase.fromTexts(PackFixtures.guideTexts)
    private val queries = listOf("숨을 안 쉬어요", "뱀에 물렸어요", "물을 어떻게 정수해", "길을 잃었어요", "저체온증 증상이 뭐야", "지진 났을 때 어떻게 해", "화상 입었어요")

    @Test
    fun v2StoresDocumentTierAndShardMeta() {
        val file = temp("v2")
        build(file, guideArticles.map { it to null })
        val store = open(file)
        try {
            assertEquals(2, store.info.format)
            assertTrue(store.tiered)
            // 분류 경로별 문서 수가 meta 에 그대로 있다.
            val expected = guideArticles.groupingBy { it.category }.eachCount().mapValues { it.value.toLong() }.toSortedMap()
            assertEquals(expected, store.info.categories)
            val conn = BundledSQLiteDriver().open(file.path)
            val meta = HashMap<String, String>()
            conn.prepare("SELECT key, value FROM meta").use { st -> while (st.step()) meta[st.getText(0)] = st.getText(1) }
            assertEquals("full", meta[PackFormat.Meta.BODY_DETAIL])
            assertTrue(meta.getValue(PackFormat.Meta.DOC_AVG_LEN).toDouble() > 1.0)
            val dftsRows = conn.prepare("SELECT count(*) FROM dfts_docsize").use { it.step(); it.getLong(0) }
            assertEquals(guideArticles.size.toLong(), dftsRows)
            conn.close()

            for ((i, a) in guideArticles.withIndex()) {
                val docId = i + 1L
                val s = store.summary(docId)!!
                assertEquals(a.title, s.title)
                assertEquals(a.category, s.path)
                assertTrue("keywords ${a.id}", s.keywords.isNotEmpty() && s.keywords.size <= PackFormat.DOC_KEYWORDS)
                assertEquals("keywords distinct", s.keywords.size, s.keywords.toSet().size)
                // 목차: 청크 제목을 번호 뗀 이름으로 묶은 것과 같고, 청크 범위가 이어진다.
                val chunks = KnowledgeBase.chunkify(a)
                val outline = store.outline(docId)!!
                val headings = chunks.map { PackFormat.baseHeading(it.heading) }.fold(ArrayList<String>()) { acc, h -> if (acc.lastOrNull() != h) acc += h; acc }
                assertEquals(headings, outline.sections.map { it.heading })
                assertEquals(chunks.size, s.chunkCount)
                outline.sections.zipWithNext { x, y -> assertEquals(x.lastChunk + 1, y.firstChunk) }
            }
        } finally {
            store.close()
        }
    }

    @Test
    fun keywordsAreHighTfIdfBodyStems() {
        val filler = (1..30).joinToString(" ") { "평범한 낱말 $it 개를 적는다." }
        val docs = listOf(
            Article("a", "첫 문서", "시험", emptyList(), false, "## 방법\n뭉게구름표 뭉게구름표 뭉게구름표 를 만든다. $filler"),
            Article("b", "둘째 문서", "시험", emptyList(), false, "## 방법\n$filler"),
            Article("c", "셋째 문서", "시험", emptyList(), false, "## 방법\n$filler 다른 말."),
        )
        val file = temp("kw")
        build(file, docs.map { it to null })
        val store = open(file)
        try {
            val kw = store.summary(1)!!.keywords
            assertEquals("rare repeated stem first", "뭉게", kw.first())
            assertFalse("common stems are not keywords of b", store.summary(2)!!.keywords.contains("뭉게"))
        } finally {
            store.close()
        }
    }

    @Test
    fun categoryPathComesFromSourceFolder() {
        val a = Article("x", "제목", "분류", emptyList(), false, "본문 글")
        val file = temp("path")
        file.delete()
        val conn = BundledSQLiteDriver().open(file.path)
        PackBuilder(conn, PackMeta("p", "p")).use { b ->
            b.add(a.copy(id = "1"), "응급/출혈/a.md")
            b.add(a.copy(id = "2"), "b.md")
            b.add(a.copy(id = "3"), null, path = "\\물\\\\정수\\")
            b.add(a.copy(id = "4"), "응급\\출혈\\c.md")
            b.finish()
        }
        conn.close()
        val store = open(file)
        try {
            assertEquals(listOf("응급/출혈", "분류", "물/정수", "응급/출혈"), (1L..4L).map { store.summary(it)!!.path })
            assertEquals(mapOf("물/정수" to 1L, "분류" to 1L, "응급/출혈" to 2L), store.info.categories)
        } finally {
            store.close()
        }
    }

    @Test
    fun buildIsDeterministic() {
        val f1 = temp("det1")
        val f2 = temp("det2")
        build(f1, guideArticles.map { it to "kb/${it.category}.md" })
        build(f2, guideArticles.map { it to "kb/${it.category}.md" })
        assertArrayEquals(f1.readBytes(), f2.readBytes())
    }

    @Test
    fun v1PacksKeepWorking() {
        val file = temp("v1")
        build(file, guideArticles.map { it to "assets" }, format = 1)
        val store = open(file)
        val lib = PackLibrary().also { it.replace(listOf(store)) }
        try {
            assertEquals(1, store.info.format)
            assertFalse(store.tiered)
            assertTrue(store.route(PackQuery("뱀에 물렸어요")).isEmpty())
            val conn = BundledSQLiteDriver().open(file.path)
            val tables = conn.prepare("SELECT name FROM sqlite_master WHERE type='table'").use { st -> buildList { while (st.step()) add(st.getText(0)) } }
            conn.close()
            assertFalse("no doc tier in v1", tables.any { it.startsWith("dfts") || it == "sections" })
            for (q in queries) {
                val e = kb.retrieve(q).first()
                val g = lib.retrieve(q, 3).first()
                assertEquals(q, e.chunk.text, g.chunk.text)
                assertEquals(q, e.score, g.score, 1e-9)
                assertEquals(SearchPlan(0, 1, 0, 0, false), lib.lastPlan)
            }
            // 훑어보기도 v1 에서 문서 분류·청크 제목으로 동작한다.
            val cats = lib.categories("sample")
            assertEquals(guideArticles.map { it.category }.toSortedSet().toList(), cats.map { it.path })
            val hit = lib.retrieve("뱀에 물렸어요", 1).first()
            val outline = lib.outline(hit.chunk.article.id)!!
            assertTrue(outline.sections.any { it.heading == PackFormat.baseHeading(hit.chunk.heading) })
            assertTrue(outline.doc.keywords.isEmpty())
            val around = lib.neighbors(hit, 1)
            assertTrue(around.any { it.text == hit.chunk.text })
        } finally {
            lib.close()
        }
    }

    @Test
    fun browseApiWalksLibraryPackCategoryDocumentSectionChunk() {
        // 같은 팩을 두 샤드로 나눠 쪽 넘김이 샤드를 건너가는지도 본다.
        val half = guideArticles.size / 2
        val f1 = temp("b1")
        val f2 = temp("b2")
        val src = { a: Article -> "가이드/${a.category}/${a.id}.md" }
        build(f1, guideArticles.take(half).map { it to src(it) }, PackMeta("guide", "가이드", description = "내장 가이드", shard = 1, shardCount = 2))
        build(f2, guideArticles.drop(half).map { it to src(it) }, PackMeta("guide", "가이드", description = "내장 가이드", shard = 2, shardCount = 2))
        val lib = PackLibrary().also { it.replace(listOf(open(f1), open(f2))) }
        try {
            val packs = lib.packs()
            assertEquals(1, packs.size)
            val p = packs.single()
            assertEquals("guide", p.id)
            assertEquals("내장 가이드", p.description)
            assertEquals("ko", p.lang)
            assertEquals(2, p.shardCount)
            assertEquals(guideArticles.size.toLong(), p.docCount)
            assertEquals(2, p.format)

            val byCat = guideArticles.groupingBy { "가이드/${it.category}" }.eachCount()
            val cats = lib.categories("guide")
            assertEquals(byCat.keys.sorted(), cats.map { it.path })
            assertEquals(byCat.mapValues { it.value.toLong() }, cats.associate { it.path to it.docCount })
            assertEquals(cats, lib.categories("guide", "가이드"))
            assertTrue(lib.categories("guide", "없는분류").isEmpty())
            assertTrue(lib.categories("nope").isEmpty())

            // 분류 하나를 쪽 단위로 읽어 이으면 전체와 같다.
            val big = byCat.maxBy { it.value }.key
            val all = lib.documents("guide", big, 0, 1000)
            assertEquals(byCat.getValue(big).toLong(), all.total)
            assertEquals(byCat.getValue(big), all.docs.size)
            val paged = (0 until all.docs.size step 2).flatMap { lib.documents("guide", big, it, 2).docs }
            assertEquals(all.docs, paged)
            assertEquals(guideArticles.filter { "가이드/${it.category}" == big }.map { it.title }, all.docs.map { it.title })
            val recursive = lib.documents("guide", "가이드", 0, 1000, recursive = true)
            assertEquals(guideArticles.size.toLong(), recursive.total)
            assertEquals(guideArticles.map { it.title }, recursive.docs.map { it.title })
            assertEquals(0L, lib.documents("guide", "가이드", 0, 10).total)
            // 루트(빈 경로)에서 하위까지 훑으면 모든 문서가 나온다.
            val fromRoot = lib.documents("guide", "", 0, 1000, recursive = true)
            assertEquals(guideArticles.size.toLong(), fromRoot.total)
            assertEquals(guideArticles.map { it.title }, fromRoot.docs.map { it.title })

            // 문서 → 목차 → 절 → 청크.
            val doc = all.docs.first()
            val outline = lib.outline(doc.articleId)!!
            assertEquals(doc, outline.doc)
            val article = guideArticles.first { it.title == doc.title }
            val chunks = KnowledgeBase.chunkify(article)
            val sec0 = lib.section(doc.articleId, 0)!!
            assertEquals(outline.sections[0].heading, sec0.heading)
            val base = outline.sections[0].firstChunk
            val sec0Chunks = chunks.subList((sec0.chunks.first().chunkId - base).toInt(), (sec0.chunks.last().chunkId - base).toInt() + 1)
            assertEquals(outline.sections[0].lastChunk - outline.sections[0].firstChunk + 1, sec0.chunks.size.toLong())
            assertEquals(sec0Chunks.joinToString("\n\n") { it.text }, sec0.text)
            val last = outline.sections.last()
            assertEquals(last.index, lib.section(doc.articleId, last.heading)!!.index)
            assertEquals(last.index, lib.section(doc.articleId, last.heading.uppercase())!!.index)
            assertNull(lib.section(doc.articleId, outline.sections.size))
            assertNull(lib.section(doc.articleId, "이런 절은 없다 12345"))

            // 검색 결과 → 청크 번호 → 앞뒤 청크(문서 경계 안).
            val hit = lib.retrieve("뱀에 물렸어요", 1).first()
            val at = lib.locate(hit)!!
            assertEquals(hit.chunk.text, at.text)
            val around = lib.neighbors(hit, 1)
            assertTrue(around.size in 1..3)
            assertTrue(around.all { it.articleId == hit.chunk.article.id })
            assertEquals(around.map { it.chunkId }, around.map { it.chunkId }.sorted())
            assertTrue(around.any { it.chunkId == at.chunkId })
            val o = lib.outline(hit.chunk.article.id)!!
            val first = o.sections.first().firstChunk
            val lastChunk = o.sections.last().lastChunk
            assertEquals(first, lib.neighbors(hit.chunk.article.id, first, 2).first().chunkId)
            assertEquals(lastChunk, lib.neighbors(hit.chunk.article.id, lastChunk, 2).last().chunkId)
            assertEquals(lastChunk - first + 1, lib.neighbors(hit.chunk.article.id, first, 1000).size.toLong())
            assertNull(lib.outline("cpr"))
            assertNull(lib.outline("pack:guide:9:1"))
        } finally {
            lib.close()
        }
    }

    @Test
    fun twoStageSearchBoundsBodyShardsAndStillFindsBodyOnlyTerms() {
        val corpus = PackFixtures.Corpus(seed = 11)
        val shards = 8
        val perShard = 30
        val docs = corpus.documents(shards * perShard)
        // 바늘 문서: 제목에만 있는 말, 본문에 여러 번 나오는 말(핵심어), 본문에 한 번만 나오는 말(핵심어 밖).
        val titleNeedle = Article("t", "번개탈출법 안내", "바늘", emptyList(), false, "## 개요\n${corpus.sentence(40)}")
        // 합성 말뭉치에 없는 음절로 만든 낱말 60개를 세 번씩: 한 번 나온 바늘보다 TF-IDF 가 높아 핵심어 자리를 모두 차지한다.
        val unused = ('까'..'낑').filter { it !in corpus.syllables && it !in "햇빛왕관뭉게번개" }
        val repeated = (0 until 60).joinToString(" ") { i -> val w = "${unused[2 * i]}${unused[2 * i + 1]}"; "$w $w $w" }
        val kwNeedle = Article("k", "${corpus.word()} ${corpus.word()}", "바늘", emptyList(), false, "## ${corpus.word()}\n${corpus.sentence(30)} 뭉게구름표 를 보면 뭉게구름표 쪽으로 간다. 뭉게구름표 뭉게구름표.\n\n${corpus.sentence(30)}")
        val onceNeedle = Article("o", "${corpus.word()} ${corpus.word()}", "바늘", emptyList(), false, "## ${corpus.word()}\n$repeated 햇빛왕관 하나.")
        val files = (1..shards).map { temp("syn$it") }
        val stores = files.mapIndexed { i, f ->
            val part = docs.subList(i * perShard, (i + 1) * perShard).toMutableList<Pair<Article, String?>>()
            if (i == 5) part += listOf(titleNeedle to "바늘/t.md", kwNeedle to "바늘/k.md", onceNeedle to "바늘/o.md")
            build(f, part, PackMeta("syn", "합성", shard = i + 1, shardCount = shards), level = 3)
            open(f)
        }
        val lib = PackLibrary().also { it.replace(stores) }
        try {
            val onceDoc = stores[5].documents("바늘", false, 0, 10).first { it.key == "o" }
            assertFalse("once-only stem must not be a keyword", onceDoc.keywords.contains("햇빛"))
            assertTrue(stores[5].documents("바늘", false, 0, 10).first { it.key == "k" }.keywords.contains("뭉게"))

            val t = lib.retrieve("번개탈출법 알려줘", 3)
            assertEquals("번개탈출법 안내", t.first().chunk.article.title)
            val tp = lib.lastPlan!!
            assertEquals(8, tp.v2Shards)
            assertFalse(tp.fallback)
            assertTrue(tp.bodyShards in 1..PackFormat.MAX_BODY_SHARDS)

            val k = lib.retrieve("뭉게구름표 가 뭐야", 3)
            assertEquals(kwNeedle.title, k.first().chunk.article.title)
            assertFalse(lib.lastPlan!!.fallback)
            assertTrue(lib.lastPlan!!.bodyShards <= PackFormat.MAX_BODY_SHARDS + PackFormat.MAX_VOCAB_SHARDS)

            // 문서 층 어디에도 없는 말: 1단계가 비면 본문 낱말 조회가 그 낱말을 담은 샤드 하나만 연다.
            val o = lib.retrieve("햇빛왕관", 3)
            assertEquals(onceNeedle.title, o.first().chunk.article.title)
            assertEquals(SearchPlan(8, 0, 0, 1, false, 1), lib.lastPlan)

            // 어느 샤드 본문에도 없는 말만 모든 v2 샤드로 넓힌다.
            assertTrue(lib.search("${unused[300]}${unused[301]}${unused[302]}", 3).isEmpty())
            assertEquals(SearchPlan(8, 0, 0, 8, true), lib.lastPlan)

            // 흔한 말로 된 질의도 본문은 상한 개수의 샤드만 연다.
            for (i in 0 until 20) {
                lib.search("${corpus.vocab[i]} ${corpus.vocab[i + 50]}", 5)
                val plan = lib.lastPlan!!
                assertTrue(plan.toString(), plan.fallback || plan.bodyShards <= PackFormat.MAX_BODY_SHARDS + PackFormat.MAX_VOCAB_SHARDS)
            }
        } finally {
            lib.close()
        }
    }

    @Test
    fun mixedV1AndV2LibrariesSearchV1Always() {
        val corpus = PackFixtures.Corpus(seed = 3)
        val v2 = (1..5).map { i -> temp("m$i").also { build(it, corpus.documents(10).map { d -> d.first to d.second }, PackMeta("m2", "m2", shard = i, shardCount = 5), level = 3) } }
        val v1 = temp("m1").also { build(it, guideArticles.map { a -> a to null }, PackMeta("m1", "m1"), format = 1, level = 3) }
        val lib = PackLibrary().also { it.replace(v2.map(::open) + open(v1)) }
        try {
            val hits = lib.retrieve("뱀에 물렸어요", 3)
            assertNotNull(hits.firstOrNull())
            assertEquals(kb.retrieve("뱀에 물렸어요").first().chunk.text, hits.first().chunk.text)
            val plan = lib.lastPlan!!
            assertEquals(1, plan.v1Shards)
            assertEquals(5, plan.v2Shards)
        } finally {
            lib.close()
        }
    }
}
