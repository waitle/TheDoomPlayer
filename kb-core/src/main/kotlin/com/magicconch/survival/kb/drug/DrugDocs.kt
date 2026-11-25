package com.magicconch.survival.kb.drug

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL
import com.github.luben.zstd.Zstd
import com.github.luben.zstd.ZstdDictCompress
import com.github.luben.zstd.ZstdDictDecompress

/**
 * 설명서 팩(.drugdoc). 식약처 허가 문서(효능·용법·주의사항 원문)를 품목기준코드마다 담은 SQLite 한 파일이다.
 * 4만여 품목이 풀면 900 MB 라 앱에 넣지 않고, 필요한 사람만 약 사진 팩처럼 내려받는다. 규격은 docs/DRUG_IMAGES.md.
 * 글이 서로 많이 닮아(같은 문구의 주의사항) 학습한 zstd 사전 하나로 품목마다 따로 압축한다. 사전 없이 품목별로 줄일 때보다 2배 넘게 작다.
 */
object DrugDocFormat {
    const val VERSION = 1
    const val EXTENSION = "drugdoc"

    object Meta {
        const val FORMAT = "format"
        const val SOURCE = "source"
        const val DATA_DATE = "data_date"
        const val COUNT = "count"
    }

    val SCHEMA: List<String> = listOf(
        "CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT NOT NULL)",
        "CREATE TABLE dict(id INTEGER PRIMARY KEY, data BLOB NOT NULL)",
        // size 는 풀었을 때의 바이트 수, body 는 dict 로 압축한 DrugLeaflet.encode() 이다.
        "CREATE TABLE leaflets(item_seq TEXT PRIMARY KEY, size INTEGER NOT NULL, body BLOB NOT NULL)",
    )

    const val ZSTD_LEVEL = 19
    const val DICT_BYTES = 4 shl 20
    /** 사전 학습에 넣을 표본 글의 합계 상한. 4 MB 사전에서 전체 900 MB 가 85 MB 로 준다(2026-11-12 실측). */
    const val SAMPLE_BYTES = 200 shl 20
}

data class DrugDocInfo(val dataDate: String, val source: String, val count: Long)

/**
 * 빈 SQLite 연결에 설명서 팩을 쓴다. 사전은 모든 글을 본 뒤에 학습하므로 [add] 는 글을 모아 두기만 하고 [finish] 에서 압축해 쓴다.
 */
class DrugDocBuilder(
    private val conn: SQLiteConnection,
    private val source: String,
    private val dataDate: String,
    private val dictBytes: Int = DrugDocFormat.DICT_BYTES,
) : AutoCloseable {
    private val docs = LinkedHashMap<String, ByteArray>()
    private var finished = false

    /** 품목 하나의 설명서를 넣는다. 같은 품목이 다시 오면 처음 것을 둔다. 빈 설명서는 넣지 않는다. */
    fun add(itemSeq: String, leaflet: DrugLeaflet): Boolean {
        check(!finished) { "pack already finished" }
        if (leaflet.isEmpty || itemSeq in docs) return false
        docs[itemSeq] = leaflet.encode().toByteArray(Charsets.UTF_8)
        return true
    }

    val count: Int get() = docs.size

    fun finish(): Long {
        check(!finished) { "pack already finished" }
        finished = true
        val dict = train()
        conn.execSQL("PRAGMA journal_mode=MEMORY")
        conn.execSQL("PRAGMA synchronous=OFF")
        DrugDocFormat.SCHEMA.forEach { conn.execSQL(it) }
        conn.execSQL("BEGIN")
        conn.prepare("INSERT INTO meta(key, value) VALUES(?,?)").use { st ->
            for ((k, v) in listOf(
                DrugDocFormat.Meta.FORMAT to DrugDocFormat.VERSION.toString(),
                DrugDocFormat.Meta.SOURCE to source,
                DrugDocFormat.Meta.DATA_DATE to dataDate,
                DrugDocFormat.Meta.COUNT to docs.size.toString(),
            )) { st.bindText(1, k); st.bindText(2, v); st.step(); st.reset() }
        }
        conn.prepare("INSERT INTO dict(id, data) VALUES(1, ?)").use { it.bindBlob(1, dict); it.step() }
        ZstdDictCompress(dict, DrugDocFormat.ZSTD_LEVEL).use { cd ->
            conn.prepare("INSERT INTO leaflets(item_seq, size, body) VALUES(?,?,?)").use { st ->
                for ((seq, raw) in docs) {
                    st.bindText(1, seq)
                    st.bindLong(2, raw.size.toLong())
                    st.bindBlob(3, Zstd.compress(raw, cd))
                    st.step()
                    st.reset()
                }
            }
        }
        conn.execSQL("COMMIT")
        conn.execSQL("VACUUM")
        return docs.size.toLong()
    }

    /** 고르게 흩어진 표본으로 사전을 학습한다. 표본은 앞에서부터가 아니라 일정한 간격으로 뽑아 한쪽 업체·분류에 쏠리지 않게 한다. */
    private fun train(): ByteArray {
        val all = docs.values.toList()
        val total = all.sumOf { it.size.toLong() }
        val step = maxOf(1L, total / DrugDocFormat.SAMPLE_BYTES + 1).toInt()
        val samples = all.indices.step(step).map { all[it] }.toTypedArray()
        // 압축 수준을 알려 주어야 학습이 사전 크기를 다 쓴다. ZstdDictTrainer 기본값으로는 4 MB 를 달라 해도 0.6 MB 사전이 나와 팩이 3배 컸다.
        val buf = ByteArray(dictBytes)
        val n = Zstd.trainFromBuffer(samples, buf, false, DrugDocFormat.ZSTD_LEVEL)
        if (Zstd.isError(n)) throw IllegalStateException("zstd dictionary training failed: ${Zstd.getErrorName(n)}")
        return buf.copyOf(n.toInt())
    }

    override fun close() {
        if (!finished) docs.clear()
    }
}

/** 열린 설명서 팩. 연결은 스레드 안전하지 않으므로 모든 접근을 직렬화한다. */
class DrugDocStore(private val conn: SQLiteConnection) : AutoCloseable {
    val info: DrugDocInfo
    private val dict: ZstdDictDecompress
    private val lock = Any()

    init {
        val meta = HashMap<String, String>()
        conn.prepare("SELECT key, value FROM meta").use { st -> while (st.step()) meta[st.getText(0)] = st.getText(1) }
        val format = meta[DrugDocFormat.Meta.FORMAT]?.toIntOrNull()
        if (format != DrugDocFormat.VERSION) throw DrugFormatException("unsupported drug doc pack format: $format")
        info = DrugDocInfo(
            dataDate = meta[DrugDocFormat.Meta.DATA_DATE] ?: "",
            source = meta[DrugDocFormat.Meta.SOURCE] ?: "",
            count = meta[DrugDocFormat.Meta.COUNT]?.toLongOrNull() ?: 0,
        )
        dict = conn.prepare("SELECT data FROM dict WHERE id = 1").use { st ->
            if (!st.step()) throw DrugFormatException("drug doc pack has no dictionary")
            ZstdDictDecompress(st.getBlob(0))
        }
        runCatching { conn.execSQL("PRAGMA query_only=1") }
    }

    /** 품목의 설명서. 팩에 없으면 null. */
    fun leaflet(itemSeq: String): DrugLeaflet? = synchronized(lock) {
        conn.prepare("SELECT size, body FROM leaflets WHERE item_seq = ?1").use { st: SQLiteStatement ->
            st.bindText(1, itemSeq)
            if (!st.step()) return null
            val raw = Zstd.decompress(st.getBlob(1), dict, st.getLong(0).toInt())
            DrugLeaflet.decode(String(raw, Charsets.UTF_8)).takeUnless { it.isEmpty }
        }
    }

    override fun close() = synchronized(lock) {
        runCatching { dict.close() }
        conn.close()
    }
}
