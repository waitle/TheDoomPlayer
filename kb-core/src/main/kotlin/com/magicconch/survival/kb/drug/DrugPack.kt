package com.magicconch.survival.kb.drug

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL
import com.github.luben.zstd.Zstd

/**
 * 약 검색 팩(.drugpack). 각인·제품 정보를 담은 SQLite 한 파일이며, PC(packtool)에서 만들고 기기에서는 읽기만 한다.
 * 자연어 문서용 .kbpack 과 달리 각인처럼 글자를 정확히 맞춰야 하는 값을 찾으므로 형식을 따로 둔다.
 */
object DrugFormat {
    /** 2: 품목별 설명서 글([DrugLeaflet])을 담는 `leaflets` 표가 생겼다. 1 인 팩도 그대로 읽는다(설명서만 없다). */
    const val VERSION = 2
    const val MIN_VERSION = 1
    const val EXTENSION = "drugpack"

    object Meta {
        const val FORMAT = "format"
        const val TITLE = "title"
        const val SOURCE = "source"
        const val DATA_DATE = "data_date"
        const val COUNT = "count"
    }

    val SCHEMA: List<String> = listOf(
        "CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT NOT NULL)",
        "CREATE TABLE drugs(id INTEGER PRIMARY KEY, item_seq TEXT NOT NULL, name TEXT NOT NULL, eng_name TEXT NOT NULL, " +
            "maker TEXT NOT NULL, ingredient TEXT NOT NULL, rx TEXT NOT NULL, status TEXT NOT NULL, form TEXT NOT NULL, " +
            "shape TEXT NOT NULL, colors TEXT NOT NULL, chart TEXT NOT NULL, class_name TEXT NOT NULL, " +
            "print_front TEXT NOT NULL, print_back TEXT NOT NULL, size TEXT NOT NULL, search TEXT NOT NULL)",
        "CREATE INDEX drugs_ingredient ON drugs(ingredient)",
        "CREATE TABLE imprints(term TEXT NOT NULL, fold TEXT NOT NULL, drug INTEGER NOT NULL, whole INTEGER NOT NULL)",
        // 설명서 글은 품목마다 수 KB 라 zstd 로 줄여 둔다. size 는 풀었을 때의 바이트 수다.
        "CREATE TABLE leaflets(item_seq TEXT PRIMARY KEY, size INTEGER NOT NULL, body BLOB NOT NULL)",
    )

    /** 설명서 글의 zstd 수준. 팩은 PC 에서 한 번 만들고 기기는 풀기만 하므로 높게 둔다. */
    const val LEAFLET_ZSTD_LEVEL = 19

    /** 각인 칸에 글자처럼 적혀 있지만 실제로는 그림·선을 뜻하는 말. 검색어가 아니다. */
    private val NOT_TEXT = Regex("분할선|마크")
    private val NOT_KEY = Regex("[^0-9A-Z가-힣]")

    /** 대문자로 바꾸고 숫자·영문·한글만 남긴다. `mk-dc`, `MK DC` 가 모두 `MKDC` 가 된다. */
    fun normalize(s: String): String = s.uppercase().replace(NOT_KEY, "")

    /** 눈으로 읽을 때 헷갈리는 글자를 하나로 합친다. 정확히 맞는 결과보다 뒤에 보여 준다. */
    fun fold(key: String): String = key.replace('O', '0').replace('I', '1').replace('L', '1')

    /**
     * 각인 하나에서 찾을 수 있는 말을 뽑는다. 값은 말과 "앞뒤 전체인가" 의 쌍이다.
     * 자료가 앞뒤를 나누기도(`MK`/`DC`) 한 칸에 붙이기도(`MKDC`) 하므로 양쪽 순서로 이은 말도 넣는다.
     */
    fun terms(front: String, back: String): Map<String, Boolean> {
        val sides = listOf(front, back).map { it.replace(NOT_TEXT, " ") }
        val f = normalize(sides[0])
        val b = normalize(sides[1])
        val out = LinkedHashMap<String, Boolean>()
        for (w in sides.flatMap { it.split(Regex("\\s+")) }.map(::normalize)) if (w.isNotEmpty()) out[w] = false
        if (f.isNotEmpty()) out[f] = b.isEmpty()
        if (b.isNotEmpty()) out[b] = f.isEmpty()
        if (f.isNotEmpty() && b.isNotEmpty()) {
            out[f + b] = true
            out[b + f] = true
        }
        return out
    }
}

class DrugFormatException(message: String) : RuntimeException(message)

data class DrugRecord(
    val itemSeq: String,
    val name: String,
    val engName: String = "",
    val maker: String = "",
    val ingredient: String = "",
    val rx: String = "",
    val status: String = "",
    val form: String = "",
    val shape: String = "",
    val colors: List<String> = emptyList(),
    val chart: String = "",
    val className: String = "",
    val printFront: String = "",
    val printBack: String = "",
    val size: String = "",
    /** 설명서 글. 같은 품목의 줄이 여럿이어도 한 번만 저장한다. */
    val leaflet: DrugLeaflet? = null,
)

/** 빈 SQLite 연결에 약 팩을 쓴다. */
class DrugPackBuilder(
    private val conn: SQLiteConnection,
    title: String,
    source: String,
    dataDate: String,
) : AutoCloseable {
    private val seen = HashSet<List<String>>()
    private var id = 0L
    private var finished = false
    private val insDrug: SQLiteStatement
    private val insImprint: SQLiteStatement
    private val putMeta: SQLiteStatement
    private val insLeaflet: SQLiteStatement
    private val leafletSeqs = HashSet<String>()

    init {
        conn.execSQL("PRAGMA journal_mode=MEMORY")
        conn.execSQL("PRAGMA synchronous=OFF")
        DrugFormat.SCHEMA.forEach { conn.execSQL(it) }
        conn.execSQL("BEGIN")
        insDrug = conn.prepare("INSERT INTO drugs VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")
        insImprint = conn.prepare("INSERT INTO imprints(term, fold, drug, whole) VALUES(?,?,?,?)")
        putMeta = conn.prepare("INSERT OR REPLACE INTO meta(key, value) VALUES(?,?)")
        insLeaflet = conn.prepare("INSERT INTO leaflets(item_seq, size, body) VALUES(?,?,?)")
        meta(DrugFormat.Meta.FORMAT, DrugFormat.VERSION.toString())
        meta(DrugFormat.Meta.TITLE, title)
        meta(DrugFormat.Meta.SOURCE, source)
        meta(DrugFormat.Meta.DATA_DATE, dataDate)
    }

    private fun meta(key: String, value: String) {
        putMeta.bindText(1, key)
        putMeta.bindText(2, value)
        putMeta.step()
        putMeta.reset()
    }

    /** 약 하나를 넣는다. 품목·각인·모양·색이 모두 같은 중복 줄은 건너뛰고 false 를 돌려준다. */
    fun add(r: DrugRecord): Boolean {
        check(!finished) { "pack already finished" }
        if (!seen.add(listOf(r.itemSeq, r.printFront, r.printBack, r.shape, r.colors.joinToString(",")))) return false
        val drug = ++id
        val search = listOf(r.name, r.engName, r.ingredient, r.maker, r.className).joinToString("|", transform = DrugFormat::normalize)
        val values = listOf(
            r.itemSeq, r.name, r.engName, r.maker, r.ingredient, r.rx, r.status, r.form, r.shape, r.colors.joinToString(","),
            r.chart, r.className, r.printFront, r.printBack, r.size, search,
        )
        insDrug.bindLong(1, drug)
        values.forEachIndexed { i, v -> insDrug.bindText(i + 2, v) }
        insDrug.step()
        insDrug.reset()
        for ((term, whole) in DrugFormat.terms(r.printFront, r.printBack)) {
            insImprint.bindText(1, term)
            insImprint.bindText(2, DrugFormat.fold(term))
            insImprint.bindLong(3, drug)
            insImprint.bindLong(4, if (whole) 1 else 0)
            insImprint.step()
            insImprint.reset()
        }
        r.leaflet?.takeUnless { it.isEmpty }?.let { addLeaflet(r.itemSeq, it) }
        return true
    }

    private fun addLeaflet(itemSeq: String, leaflet: DrugLeaflet) {
        if (!leafletSeqs.add(itemSeq)) return
        val raw = leaflet.encode().toByteArray(Charsets.UTF_8)
        insLeaflet.bindText(1, itemSeq)
        insLeaflet.bindLong(2, raw.size.toLong())
        insLeaflet.bindBlob(3, Zstd.compress(raw, DrugFormat.LEAFLET_ZSTD_LEVEL))
        insLeaflet.step()
        insLeaflet.reset()
    }

    /** 설명서가 들어간 품목 수. */
    val leafletCount: Int get() = leafletSeqs.size

    fun finish(): Long {
        check(!finished) { "pack already finished" }
        finished = true
        meta(DrugFormat.Meta.COUNT, id.toString())
        conn.execSQL("COMMIT")
        closeStatements()
        conn.execSQL("VACUUM")
        return id
    }

    private fun closeStatements() = listOf(insDrug, insImprint, putMeta, insLeaflet).forEach { runCatching { it.close() } }

    override fun close() {
        closeStatements()
        if (!finished) runCatching { conn.execSQL("ROLLBACK") }
    }
}

data class DrugPackInfo(val title: String, val source: String, val dataDate: String, val count: Long)

data class Drug(
    val id: Long,
    val itemSeq: String,
    val name: String,
    val engName: String,
    val maker: String,
    val ingredient: String,
    val rx: String,
    val status: String,
    val form: String,
    val shape: String,
    val colors: List<String>,
    val chart: String,
    val className: String,
    val printFront: String,
    val printBack: String,
    val size: String,
)

enum class RxFilter { ALL, RX, OTC }

data class DrugFilter(val rx: RxFilter = RxFilter.ALL, val shape: String? = null, val color: String? = null) {
    val isEmpty: Boolean get() = rx == RxFilter.ALL && shape == null && color == null
}

/** 왜 찾혔는가. 앞쪽일수록 믿을 만해서 먼저 보여 준다. */
enum class DrugMatch { IMPRINT_EXACT, IMPRINT_PREFIX, IMPRINT_SIMILAR, IMPRINT_PARTIAL, TEXT, FILTER }

data class DrugHit(val drug: Drug, val match: DrugMatch)

/** 열린 약 팩. 연결은 스레드 안전하지 않으므로 모든 접근을 직렬화한다. */
class DrugStore(private val conn: SQLiteConnection) : AutoCloseable {
    val info: DrugPackInfo

    /** 이 팩에 설명서 글이 있는가. 형식 1 팩에는 없다. */
    val hasLeaflets: Boolean
    private val lock = Any()

    init {
        val meta = HashMap<String, String>()
        conn.prepare("SELECT key, value FROM meta").use { st -> while (st.step()) meta[st.getText(0)] = st.getText(1) }
        val format = meta[DrugFormat.Meta.FORMAT]?.toIntOrNull()
        if (format == null || format !in DrugFormat.MIN_VERSION..DrugFormat.VERSION) throw DrugFormatException("unsupported drug pack format: $format")
        info = DrugPackInfo(
            title = meta[DrugFormat.Meta.TITLE] ?: "",
            source = meta[DrugFormat.Meta.SOURCE] ?: "",
            dataDate = meta[DrugFormat.Meta.DATA_DATE] ?: "",
            count = meta[DrugFormat.Meta.COUNT]?.toLongOrNull() ?: 0,
        )
        hasLeaflets = conn.prepare("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'leaflets'").use { it.step() }
        runCatching { conn.execSQL("PRAGMA query_only=1") }
    }

    /** 품목의 설명서 글. 팩에 없거나 형식 1 팩이면 null. */
    fun leaflet(itemSeq: String): DrugLeaflet? = synchronized(lock) {
        if (!hasLeaflets) return null
        conn.prepare("SELECT size, body FROM leaflets WHERE item_seq = ?1").use { st ->
            st.bindText(1, itemSeq)
            if (!st.step()) return null
            val raw = Zstd.decompress(st.getBlob(1), st.getLong(0).toInt())
            DrugLeaflet.decode(String(raw, Charsets.UTF_8)).takeUnless { it.isEmpty }
        }
    }

    /** 각인 결과를 먼저, 제품명·성분·업체·분류 결과를 그 뒤에 돌려준다. 검색어와 필터가 모두 비면 빈 목록이다. */
    fun search(query: String, filter: DrugFilter = DrugFilter(), limit: Int = 100): List<DrugHit> = synchronized(lock) {
        val key = DrugFormat.normalize(query)
        if (key.isEmpty()) {
            if (filter.isEmpty) return emptyList()
            return select("SELECT $COLUMNS FROM drugs d WHERE ${where(filter)} ORDER BY d.name LIMIT $limit", emptyList()) { DrugMatch.FILTER }
        }
        val imprint = select(
            """
            WITH hit AS (
              SELECT drug, MIN(CASE
                WHEN term = ?1 THEN 1 - whole
                WHEN substr(term, 1, length(?1)) = ?1 THEN 2
                WHEN fold = ?2 THEN 3
                WHEN substr(fold, 1, length(?2)) = ?2 THEN 4
                WHEN instr(term, ?1) > 0 THEN 5
                ELSE 6 END) AS score
              FROM imprints WHERE instr(fold, ?2) > 0 GROUP BY drug)
            SELECT $COLUMNS, h.score FROM hit h JOIN drugs d ON d.id = h.drug
            WHERE ${where(filter)} ORDER BY h.score, d.name LIMIT $limit
            """.trimIndent(),
            listOf(key, DrugFormat.fold(key)),
        ) { st ->
            when (st.getInt(COLUMN_COUNT)) {
                0, 1 -> DrugMatch.IMPRINT_EXACT
                2 -> DrugMatch.IMPRINT_PREFIX
                3, 4 -> DrugMatch.IMPRINT_SIMILAR
                else -> DrugMatch.IMPRINT_PARTIAL
            }
        }
        val found = imprint.mapTo(HashSet()) { it.drug.id }
        val text = select(
            "SELECT $COLUMNS FROM drugs d WHERE instr(d.search, ?1) > 0 AND ${where(filter)} ORDER BY instr(d.search, ?1), d.name LIMIT $limit",
            listOf(key),
        ) { DrugMatch.TEXT }
        (imprint + text.filterNot { it.drug.id in found }).take(limit)
    }

    /** 표기된 성분이 같은 다른 제품. 품목이 같은 줄과 이름이 겹치는 줄은 뺀다. */
    fun sameIngredient(drug: Drug, limit: Int = 30): List<Drug> = synchronized(lock) {
        if (drug.ingredient.isBlank()) return emptyList()
        select(
            "SELECT $COLUMNS FROM drugs d WHERE d.ingredient = ?1 AND d.item_seq <> ?2 GROUP BY d.item_seq ORDER BY d.name LIMIT $limit",
            listOf(drug.ingredient, drug.itemSeq),
        ) { DrugMatch.TEXT }.map { it.drug }
    }

    /** 검색 결과에서 누른 품목을 현재 설치한 팩에서 연다. */
    fun byItemSeq(itemSeq: String): Drug? = synchronized(lock) {
        select("SELECT $COLUMNS FROM drugs d WHERE d.item_seq = ?1 ORDER BY d.id LIMIT 1", listOf(itemSeq)) {
            DrugMatch.TEXT
        }.firstOrNull()?.drug
    }

    /** 필터 값은 앱이 정한 목록에서만 오지만, 그래도 글자 그대로 넣을 수 있게 따옴표를 푼다. */
    private fun where(f: DrugFilter): String {
        val parts = arrayListOf("1=1")
        when (f.rx) {
            RxFilter.ALL -> {}
            RxFilter.RX -> parts += "d.rx LIKE '전문%'"
            RxFilter.OTC -> parts += "d.rx LIKE '일반%'"
        }
        f.shape?.let { parts += "d.shape = ${sql(it)}" }
        f.color?.let { parts += "instr(',' || d.colors || ',', ${sql(",$it,")}) > 0" }
        return parts.joinToString(" AND ")
    }

    private fun sql(s: String) = "'" + s.replace("'", "''") + "'"

    private fun select(query: String, args: List<String>, match: (SQLiteStatement) -> DrugMatch): List<DrugHit> {
        val out = ArrayList<DrugHit>()
        conn.prepare(query).use { st ->
            args.forEachIndexed { i, v -> st.bindText(i + 1, v) }
            while (st.step()) {
                out += DrugHit(
                    Drug(
                        id = st.getLong(0), itemSeq = st.getText(1), name = st.getText(2), engName = st.getText(3),
                        maker = st.getText(4), ingredient = st.getText(5), rx = st.getText(6), status = st.getText(7),
                        form = st.getText(8), shape = st.getText(9),
                        colors = st.getText(10).split(',').filter { it.isNotEmpty() },
                        chart = st.getText(11), className = st.getText(12), printFront = st.getText(13),
                        printBack = st.getText(14), size = st.getText(15),
                    ),
                    match(st),
                )
            }
        }
        return out
    }

    override fun close() = synchronized(lock) { conn.close() }

    private companion object {
        const val COLUMNS = "d.id, d.item_seq, d.name, d.eng_name, d.maker, d.ingredient, d.rx, d.status, d.form, " +
            "d.shape, d.colors, d.chart, d.class_name, d.print_front, d.print_back, d.size"
        const val COLUMN_COUNT = 16
    }
}
