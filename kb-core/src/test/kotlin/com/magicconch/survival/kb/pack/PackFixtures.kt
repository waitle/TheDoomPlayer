package com.magicconch.survival.kb.pack

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.driver.bundled.SQLITE_OPEN_READONLY
import androidx.sqlite.driver.bundled.SQLITE_OPEN_URI
import com.magicconch.survival.kb.Article
import com.magicconch.survival.kb.KnowledgeBase
import java.io.File
import kotlin.random.Random

/** 팩 시험에서 함께 쓰는 빌드·열기 도우미와 합성 말뭉치. */
object PackFixtures {
    val guideTexts: List<String> by lazy {
        File("../app/src/main/assets/kb").listFiles { f -> f.name.endsWith(".md") }!!.sortedBy { it.name }.map { it.readText() }
    }
    val guideArticles: List<Article> by lazy { guideTexts.flatMap { KnowledgeBase.parse(it) } }

    /** (문서, 출처 경로) 를 넣어 팩 파일을 만든다. */
    fun build(
        file: File,
        docs: List<Pair<Article, String?>>,
        meta: PackMeta = PackMeta("sample", "샘플"),
        format: Int = PackFormat.VERSION,
        detail: String = PackFormat.BODY_DETAIL,
        level: Int = 19,
    ): PackBuilder.Stats {
        file.delete()
        val conn = BundledSQLiteDriver().open(file.path)
        try {
            PackBuilder(conn, meta, level, format, detail).use { b ->
                docs.forEach { (a, src) -> b.add(a, src) }
                return b.finish()
            }
        } finally {
            conn.close()
        }
    }

    fun open(file: File): PackStore {
        val conn = BundledSQLiteDriver().open(PackFormat.readOnlyUri(file.path), SQLITE_OPEN_READONLY or SQLITE_OPEN_URI)
        return PackStore(conn, file.path, file.length())
    }

    fun temp(prefix: String): File = File.createTempFile("kb-$prefix", ".kbpack").also { it.deleteOnExit() }

    /** 본문 색인(fts)과 문서 층 색인(dfts)의 블록 바이트 합. */
    fun indexBytes(file: File, table: String): Long {
        val conn = BundledSQLiteDriver().open(file.path)
        try {
            return conn.prepare("SELECT coalesce(sum(length(block)),0) FROM ${table}_data").use { if (it.step()) it.getLong(0) else 0L }
        } finally {
            conn.close()
        }
    }

    /**
     * 한글 음절을 이어 만든 낱말을 지프 분포로 뽑아 쓴 합성 문서. 실제 말과 비슷하게 흔한 말·드문 말이 섞이고 시드가 같으면 늘 같다.
     * 문서마다 `[카테고리]/[하위]` 폴더 경로를 출처로 준다.
     */
    class Corpus(seed: Int = 7, vocabSize: Int = 30_000) {
        private val rnd = Random(seed)
        val syllables = "가나다라마바사아자차카타파하거너더러머버서어저처커터퍼허고노도로모보소오조초코토포호구누두루무부수우주추쿠투푸후기니디리미비시이지치키티피히강난담랑망방상앙장창캉탕팡항건넌던런먼번선언전천경녕뎡령명병성영정청공농동롱몽봉송옹종총굴눌둘룰물불술울줄출길닐딜릴밀빌실일질칠"
        val vocab: List<String> = List(vocabSize) { i ->
            val len = 2 + (i % 3)
            String(CharArray(len) { syllables[rnd.nextInt(syllables.length)] })
        }.distinct()
        private val cumulative: DoubleArray = DoubleArray(vocab.size).also { c ->
            var s = 0.0
            for (i in c.indices) { s += 1.0 / (i + 1); c[i] = s }
        }

        fun word(): String {
            val x = rnd.nextDouble() * cumulative.last()
            var lo = 0
            var hi = cumulative.size - 1
            while (lo < hi) { val mid = (lo + hi) / 2; if (cumulative[mid] < x) lo = mid + 1 else hi = mid }
            return vocab[lo]
        }

        fun sentence(n: Int): String = List(n) { word() }.joinToString(" ") + "."

        /** 문서마다 본문에 되풀이해 섞은 주제어. 실제 글처럼 주제어는 제목·절 제목에 없어도 본문에 여러 번 나온다. */
        val topics = HashMap<String, List<String>>()

        /** 문서 [count] 개. 절 4~8개, 절마다 300~900자. 주제어 4개(드문 낱말)를 문장 셋에 하나꼴로 섞는다. */
        fun documents(count: Int, categories: Int = 6): List<Pair<Article, String>> = List(count) { i ->
            val cat = "분류${i % categories}/하위${(i / categories) % 2}"
            val topic = List(4) { vocab[5_000 + rnd.nextInt(vocab.size - 5_000)] }
            val body = StringBuilder()
            repeat(4 + rnd.nextInt(5)) {
                body.append("## ").append(word()).append(' ').append(word()).append('\n')
                val target = 300 + rnd.nextInt(600)
                val para = StringBuilder()
                while (para.length < target) {
                    para.append(sentence(6 + rnd.nextInt(8)))
                    if (rnd.nextInt(3) == 0) para.setLength(para.length - 1).also { para.append(' ').append(topic[rnd.nextInt(topic.size)]).append('.') }
                    para.append(' ')
                }
                body.append(para.trim()).append("\n\n")
            }
            val title = "${word()} ${word()} ${word()}"
            topics["syn$i"] = topic
            Article("syn$i", title, cat.substringBefore('/'), emptyList(), false, body.toString().trim()) to "$cat/syn$i.md"
        }
    }
}
