package com.magicconch.survival.kb.pack

import com.magicconch.survival.kb.KnowledgeBase
import com.magicconch.survival.kb.pack.PackFixtures.build
import com.magicconch.survival.kb.pack.PackFixtures.guideArticles
import com.magicconch.survival.kb.pack.PackFixtures.indexBytes
import com.magicconch.survival.kb.pack.PackFixtures.open
import com.magicconch.survival.kb.pack.PackFixtures.temp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 팩 포맷을 정한 근거가 되는 측정. 숫자는 표준 출력으로 남기고(PACKAGING.md 에 옮긴 값), 결정에 쓴 조건은 단언으로 묶는다.
 *  - 본문 색인 detail=full/column/none 의 크기와, 그때 순위가 내장 BM25 와 같은지.
 *  - 합성 말뭉치 몇 MB 로 v1 → v2 크기 배율, 두 단계 검색의 지연·재현율.
 */
class PackScaleTest {
    private val kb = KnowledgeBase.fromTexts(PackFixtures.guideTexts)
    private val queries = listOf(
        "숨을 안 쉬어요", "뱀에 물렸어요", "물을 어떻게 정수해", "길을 잃었어요", "저체온증 증상이 뭐야", "지진 났을 때 어떻게 해", "화상 입었어요",
        "피가 안 멈춰요", "벌에 쏘였어요", "불 피우는 법", "산에서 조난당했어", "골절 응급처치", "열사병 증상", "태풍 대비",
    )

    @Test
    fun bodyDetailMustStayFullForRanking() {
        val results = LinkedHashMap<String, Int>()
        val sizes = LinkedHashMap<String, Pair<Long, Long>>()
        for (detail in listOf("full", "column", "none")) {
            val file = temp("detail-$detail")
            build(file, guideArticles.map { it to null }, detail = detail)
            val lib = PackLibrary().also { it.replace(listOf(open(file))) }
            var same = 0
            for (q in queries) {
                val e = kb.retrieve(q).firstOrNull()
                val g = lib.retrieve(q, 3).firstOrNull()
                if (e != null && g != null && e.chunk.text == g.chunk.text && kotlin.math.abs(e.score - g.score) < 1e-9) same++
            }
            lib.close()
            results[detail] = same
            sizes[detail] = indexBytes(file, "fts") to file.length()
        }
        val eligible = queries.count { kb.retrieve(it).isNotEmpty() }
        for ((d, same) in results) println("detail=$d top-1 same as built-in: $same/$eligible  fts=${sizes[d]!!.first}B file=${sizes[d]!!.second}B")
        assertEquals("full keeps built-in ranking", eligible, results["full"])
        assertTrue("index shrinks without positions", sizes["none"]!!.first < sizes["column"]!!.first && sizes["column"]!!.first < sizes["full"]!!.first)
        // column/none 은 contentless 표에서 bm25()=0 이라 후보 순서가 문서 번호순이 된다. 그래서 v2 기본값은 full 이다.
        assertEquals("full", PackFormat.BODY_DETAIL)
    }

    @Test
    fun syntheticCorpusSizesAndTwoStageLatency() {
        val corpus = PackFixtures.Corpus(seed = 5)
        val shards = 8
        val docs = corpus.documents(480, categories = 8)
        val raw = docs.sumOf { it.first.body.toByteArray().size.toLong() }
        val per = docs.size / shards
        fun buildAll(format: Int, detail: String = "full"): List<java.io.File> = (0 until shards).map { i ->
            temp("scale-$format-$detail-$i").also {
                build(it, docs.subList(i * per, (i + 1) * per), PackMeta("syn", "합성", shard = i + 1, shardCount = shards), format = format, detail = detail)
            }
        }
        val v1 = buildAll(1)
        val v2 = buildAll(2)
        val v2col = buildAll(2, "column")
        fun total(fs: List<java.io.File>) = fs.sumOf { it.length() }
        val bodyIdx = v2.sumOf { indexBytes(it, "fts") }
        val docIdx = v2.sumOf { indexBytes(it, "dfts") }
        println("synthetic raw=${raw}B docs=${docs.size} shards=$shards")
        println("  v1 pack=${total(v1)}B (x%.2f)".format(total(v1).toDouble() / raw))
        println("  v2 pack=${total(v2)}B (x%.2f) body fts=${bodyIdx}B doc tier dfts=${docIdx}B (%.1f%% of body index)".format(total(v2).toDouble() / raw, 100.0 * docIdx / bodyIdx))
        println("  v2 body detail=column pack=${total(v2col)}B (x%.2f) body fts=${v2col.sumOf { indexBytes(it, "fts") }}B".format(total(v2col).toDouble() / raw))
        assertTrue("doc tier is small next to body index", docIdx * 5 < bodyIdx)

        // 질의는 대상 문서 본문의 낱말로만 만든다(제목·절 제목 말은 쓰지 않는다).
        //  topic:  문서 본문에 되풀이되는 주제어 두 개(사람이 그 글을 찾을 때 쓰는 말).
        //  mixed:  주제어 하나 + 아주 흔한 낱말 두 개. AND 가 비어 OR 후보가 많아지므로 후보 순위(bm25)가 결과를 가른다.
        //  stray:  주제어가 아닌, 본문에 한두 번 스친 드문 낱말 두 개. 문서 핵심어에 들기 어려운 최악의 경우다.
        val df = HashMap<String, Int>()
        val words = docs.map { (a, _) -> a.body.lines().filterNot { it.startsWith("## ") }.joinToString(" ").split(Regex("[^가-힣]+")).filter { it.isNotEmpty() } }
        words.forEach { ws -> ws.toSet().forEach { df[it] = (df[it] ?: 0) + 1 } }
        val common = df.entries.sortedByDescending { it.value }.take(30).map { it.key }
        val rnd = kotlin.random.Random(9)
        val topic = ArrayList<Pair<String, String>>()
        val mixed = ArrayList<Pair<String, String>>()
        val stray = ArrayList<Pair<String, String>>()
        repeat(80) {
            val i = rnd.nextInt(docs.size)
            val (a, _) = docs[i]
            val t = corpus.topics.getValue(a.id).distinct().shuffled(rnd)
            if (t.size >= 2) topic += "${t[0]} ${t[1]}" to a.title
            mixed += "${common[rnd.nextInt(common.size)]} ${t[0]} ${common[rnd.nextInt(common.size)]}" to a.title
            val pick = words[i].toSet().filter { (df[it] ?: 0) <= 5 && it !in t }.sorted().shuffled(rnd).take(2)
            if (pick.size == 2) stray += pick.joinToString(" ") to a.title
        }
        val out = LinkedHashMap<String, Run>()
        for ((name, probes) in listOf("topic" to topic, "mixed" to mixed, "stray" to stray)) {
            for ((label, files) in listOf("v1" to v1, "v2" to v2, "v2-column" to v2col)) {
                val r = run(files, probes)
                out["$name/$label"] = r
                report(name, label, probes.size, r)
            }
        }
        assertTrue(topic.size >= 60 && stray.size >= 40)
        for ((k, r) in out) if (!k.endsWith("v1")) assertBounded(k, r.plans)
        // 되풀이되는 주제어는 문서 핵심어(문서 층)로, 한두 번 스친 드문 낱말은 본문 어휘표로 샤드를 찾는다.
        for (name in listOf("topic", "mixed", "stray")) {
            val r1 = out.getValue("$name/v1").recall
            val r2 = out.getValue("$name/v2").recall
            assertTrue("two-stage keeps $name recall (v1 $r1, v2 $r2)", r2 >= r1 * 0.95)
        }

        // 샤드가 많을 때 샤드마다 하는 문서 층·어휘표 조회 비용. 같은 문서를 작은 샤드 64개로 나눈다.
        val many = 64
        fun slice(i: Int) = docs.subList(i * docs.size / many, (i + 1) * docs.size / many)
        val v1m = (0 until many).map { i -> temp("many-1-$i").also { build(it, slice(i), PackMeta("syn", "합성", shard = i + 1, shardCount = many), format = 1) } }
        val v2m = (0 until many).map { i -> temp("many-2-$i").also { build(it, slice(i), PackMeta("syn", "합성", shard = i + 1, shardCount = many), format = 2) } }
        println("  $many shards (${docs.size / many} docs each)")
        for ((name, probes) in listOf("topic" to topic, "stray" to stray)) {
            val r1 = run(v1m, probes).also { report(name, "v1", probes.size, it) }
            val r2 = run(v2m, probes).also { report(name, "v2", probes.size, it) }
            assertBounded("$name/v2@$many", r2.plans)
            assertTrue("$many shards keep $name recall (v1 ${r1.recall}, v2 ${r2.recall})", r2.recall >= r1.recall * 0.95)
        }
        // 샤드마다 하는 조회(문서 층 df + 본문 낱말 수)만 한 스레드로 잰 값. 서재 크기에 비례하는 몫이다.
        val stores = v2m.map(::open)
        val qs = (topic + stray).map { PackQuery(it.first) }
        qs.forEach { q -> stores.forEach { it.routeDf(q); it.wordDf(q) } } // 데우기
        val t0 = System.nanoTime()
        var routeNs = 0L
        for (q in qs) for (s in stores) {
            val a = System.nanoTime()
            s.routeDf(PackQuery(q.query))
            routeNs += System.nanoTime() - a
            s.wordDf(PackQuery(q.query))
        }
        val totalNs = System.nanoTime() - t0
        val calls = stores.size * qs.size
        println("  per-shard lookups (1 thread): doc-tier df %.1fus + body word count %.1fus per shard per query (%d words avg)"
            .format(routeNs / 1e3 / calls, (totalNs - routeNs) / 1e3 / calls, qs.sumOf { it.words.size } / qs.size))
        stores.forEach { it.close() }
    }

    private fun report(name: String, label: String, n: Int, r: Run) {
        val v2 = r.plans.filterNot { it.fallback }
        println("  %-5s %-9s probes=%d %.2fms/query recall@3=%.3f max body shards=%d vocab-added=%d fallback=%d"
            .format(name, label, n, r.ms, r.recall, if (label == "v1") r.plans.first().v1Shards else v2.maxOfOrNull { it.bodyShards } ?: 0,
                v2.count { it.vocabShards > 0 }, r.plans.count { it.fallback }))
    }

    private fun assertBounded(label: String, plans: List<SearchPlan>) {
        assertTrue("bounded body shards $label", plans.all { it.fallback || it.bodyShards <= PackFormat.MAX_BODY_SHARDS + PackFormat.MAX_VOCAB_SHARDS })
        // 1단계가 비지 않았으면(문서 층이 샤드를 골랐으면) 낱말 조회로 더한 샤드는 따로 상한을 지킨다.
        assertTrue("vocab shards capped $label", plans.all { it.routedShards == 0 || it.vocabShards <= PackFormat.MAX_VOCAB_SHARDS })
    }

    private class Run(val ms: Double, val recall: Double, val plans: List<SearchPlan>)

    private fun run(files: List<java.io.File>, probes: List<Pair<String, String>>): Run {
        val lib = PackLibrary().also { l -> l.replace(files.map(::open)) }
        probes.forEach { lib.search(it.first, 3) } // 데우기
        var hits = 0
        val plans = ArrayList<SearchPlan>()
        val t0 = System.nanoTime()
        for ((q, title) in probes) {
            if (lib.search(q, 3).any { it.chunk.article.title == title }) hits++
            plans += lib.lastPlan!!
        }
        val ms = (System.nanoTime() - t0) / 1e6 / probes.size
        lib.close()
        return Run(ms, hits.toDouble() / probes.size, plans)
    }
}
