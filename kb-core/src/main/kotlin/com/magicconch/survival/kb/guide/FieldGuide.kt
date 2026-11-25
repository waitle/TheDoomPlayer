package com.magicconch.survival.kb.guide

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL

/**
 * 도감 팩(.fieldguide). 독버섯·식용 식물·독초·뱀·위험 동물·매듭의 이름·위험도·메모와 사진(종마다 0~2장)·사진 출처를 담은 SQLite 한 파일이다.
 * 사진이 커서(약 180MB) 앱에 넣지 않고 따로 내려받는다. 만드는 쪽은 PC(packtool guide-build)이고 기기에서는 읽기만 한다. 규격은 docs/FIELD_GUIDE.md.
 */
object FieldGuideFormat {
    const val VERSION = 1
    const val EXTENSION = "fieldguide"

    object Meta {
        const val FORMAT = "format"
        const val SOURCE = "source"
        const val DATA_DATE = "data_date"
        const val SPECIES = "species"
        const val PHOTOS = "photos"
        const val MAX_PX = "max_px"
        /** 사진 검색 벡터를 만든 모델 이름. 앱의 사진 검색 모델과 같아야 벡터를 쓴다. 벡터가 없는 팩에는 없다. */
        const val EMBED_MODEL = "embed_model"
        const val EMBED_DIM = "embed_dim"
    }

    /** 벡터 종류. text 는 학명 문장("a photo of <학명>."), photo 는 팩의 사진 한 장(idx 는 photos.idx). */
    object VecKind {
        const val TEXT = "text"
        const val PHOTO = "photo"
    }

    /** 분류. 팩에 이 밖의 값이 있어도 읽는 쪽은 그대로 넘긴다. */
    object Cat {
        const val MUSHROOM = "mushroom"
        const val PLANT_EDIBLE = "plant_edible"
        const val PLANT_TOXIC = "plant_toxic"
        const val SNAKE = "snake"
        const val HAZARD = "hazard"
        const val KNOT = "knot"
    }

    /**
     * 위험도. deadly(먹거나 물리면 죽을 수 있음) > toxic > psychoactive > caution(조리·양 주의) > edible > harmless,
     * unknown(식독 모름: 먹지 말 것), review(위험 동물 중 아직 등급을 매기지 않음), 매듭은 빈 문자열.
     */
    object Danger {
        const val DEADLY = "deadly"
        const val TOXIC = "toxic"
        const val PSYCHOACTIVE = "psychoactive"
        const val CAUTION = "caution"
        const val EDIBLE = "edible"
        const val HARMLESS = "harmless"
        const val UNKNOWN = "unknown"
        const val REVIEW = "review"
    }

    val SCHEMA: List<String> = listOf(
        "CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT NOT NULL)",
        // key 는 "<cat>/<id>". sort 는 분류 안에서 보여 줄 순서(위험한 것, 한국 관찰이 많은 것 먼저).
        "CREATE TABLE species(key TEXT PRIMARY KEY, cat TEXT NOT NULL, ko TEXT NOT NULL, sci TEXT NOT NULL, danger TEXT NOT NULL, " +
            "grp TEXT NOT NULL, note TEXT NOT NULL, sort INTEGER NOT NULL)",
        "CREATE INDEX species_cat ON species(cat, sort)",
        // 사진 한 장. data 는 JPEG·PNG·WebP. license·attribution·url 은 앱의 출처 표시용(CC BY·BY-SA 는 표시 의무가 있다).
        "CREATE TABLE photos(species_key TEXT NOT NULL, idx INTEGER NOT NULL, data BLOB NOT NULL, license TEXT NOT NULL, " +
            "attribution TEXT NOT NULL, url TEXT NOT NULL, PRIMARY KEY(species_key, idx))",
        // 사진 검색용 단위 벡터(float32 리틀엔디언, embed_dim 개). 이 표가 없는 팩도 읽는다(사진 검색만 못 쓴다).
        "CREATE TABLE vectors(species_key TEXT NOT NULL, kind TEXT NOT NULL, idx INTEGER NOT NULL, vec BLOB NOT NULL, " +
            "PRIMARY KEY(species_key, kind, idx))",
    )
}

data class FieldGuideInfo(
    val dataDate: String,
    val source: String,
    val species: Long,
    val photos: Long,
    val maxPx: Int,
    /** 사진 검색 벡터를 만든 모델. 벡터가 없으면 빈 문자열. */
    val embedModel: String = "",
)

/** 종 하나. [photoCount] 는 팩에 든 사진 수(0 이면 사진 없음). */
data class GuideSpecies(
    val key: String,
    val cat: String,
    val ko: String,
    val sci: String,
    val danger: String,
    val group: String,
    val note: String,
    val photoCount: Int,
)

/** 사진 한 장의 출처. */
data class GuidePhotoCredit(val idx: Int, val license: String, val attribution: String, val url: String)

/** 종 이름을 붙인 사진 출처. */
data class SpeciesPhotoCredit(val speciesKey: String, val ko: String, val sci: String, val credit: GuidePhotoCredit)

/** 빈 SQLite 연결에 도감 팩을 쓴다. [addSpecies] 뒤에 그 종의 [addPhoto] 를 부른다. */
class FieldGuideBuilder(private val conn: SQLiteConnection, source: String, dataDate: String, maxPx: Int) : AutoCloseable {
    private var species = 0L
    private var photos = 0L
    private var finished = false
    private val insSpecies: SQLiteStatement
    private val insPhoto: SQLiteStatement
    private val putMeta: SQLiteStatement
    private val insVector: SQLiteStatement

    init {
        conn.execSQL("PRAGMA journal_mode=MEMORY")
        conn.execSQL("PRAGMA synchronous=OFF")
        FieldGuideFormat.SCHEMA.forEach { conn.execSQL(it) }
        conn.execSQL("BEGIN")
        insSpecies = conn.prepare("INSERT INTO species(key, cat, ko, sci, danger, grp, note, sort) VALUES(?,?,?,?,?,?,?,?)")
        insPhoto = conn.prepare("INSERT INTO photos(species_key, idx, data, license, attribution, url) VALUES(?,?,?,?,?,?)")
        putMeta = conn.prepare("INSERT OR REPLACE INTO meta(key, value) VALUES(?,?)")
        insVector = conn.prepare("INSERT INTO vectors(species_key, kind, idx, vec) VALUES(?,?,?,?)")
        meta(FieldGuideFormat.Meta.FORMAT, FieldGuideFormat.VERSION.toString())
        meta(FieldGuideFormat.Meta.SOURCE, source)
        meta(FieldGuideFormat.Meta.DATA_DATE, dataDate)
        meta(FieldGuideFormat.Meta.MAX_PX, maxPx.toString())
    }

    private fun meta(key: String, value: String) {
        putMeta.bindText(1, key)
        putMeta.bindText(2, value)
        putMeta.step()
        putMeta.reset()
    }

    fun addSpecies(key: String, cat: String, ko: String, sci: String, danger: String, group: String, note: String, sort: Int) {
        check(!finished) { "pack already finished" }
        insSpecies.bindText(1, key); insSpecies.bindText(2, cat); insSpecies.bindText(3, ko); insSpecies.bindText(4, sci)
        insSpecies.bindText(5, danger); insSpecies.bindText(6, group); insSpecies.bindText(7, note); insSpecies.bindLong(8, sort.toLong())
        insSpecies.step()
        insSpecies.reset()
        species++
    }

    fun addPhoto(speciesKey: String, idx: Int, data: ByteArray, license: String, attribution: String, url: String) {
        check(!finished) { "pack already finished" }
        insPhoto.bindText(1, speciesKey); insPhoto.bindLong(2, idx.toLong()); insPhoto.bindBlob(3, data)
        insPhoto.bindText(4, license); insPhoto.bindText(5, attribution); insPhoto.bindText(6, url)
        insPhoto.step()
        insPhoto.reset()
        photos++
    }

    /** 사진 검색 벡터를 만든 모델과 차원. [addVector] 를 쓰려면 먼저 부른다. */
    fun setEmbedding(model: String, dim: Int) {
        meta(FieldGuideFormat.Meta.EMBED_MODEL, model)
        meta(FieldGuideFormat.Meta.EMBED_DIM, dim.toString())
    }

    fun addVector(speciesKey: String, kind: String, idx: Int, vec: FloatArray) {
        check(!finished) { "pack already finished" }
        insVector.bindText(1, speciesKey); insVector.bindText(2, kind); insVector.bindLong(3, idx.toLong()); insVector.bindBlob(4, GuideVectors.encode(vec))
        insVector.step()
        insVector.reset()
    }

    /** 종 수와 사진 수. */
    fun finish(): Pair<Long, Long> {
        check(!finished) { "pack already finished" }
        finished = true
        meta(FieldGuideFormat.Meta.SPECIES, species.toString())
        meta(FieldGuideFormat.Meta.PHOTOS, photos.toString())
        conn.execSQL("COMMIT")
        closeStatements()
        conn.execSQL("VACUUM")
        return species to photos
    }

    private fun closeStatements() = listOf(insSpecies, insPhoto, putMeta, insVector).forEach { runCatching { it.close() } }

    override fun close() {
        closeStatements()
        if (!finished) runCatching { conn.execSQL("ROLLBACK") }
    }
}

class FieldGuideFormatException(message: String) : RuntimeException(message)

/** 열린 도감 팩. 연결은 스레드 안전하지 않으므로 모든 접근을 직렬화한다. */
class FieldGuideStore(private val conn: SQLiteConnection) : AutoCloseable {
    val info: FieldGuideInfo
    private val embedDim: Int
    private val lock = Any()
    private val getPhoto: SQLiteStatement

    init {
        val meta = HashMap<String, String>()
        conn.prepare("SELECT key, value FROM meta").use { st -> while (st.step()) meta[st.getText(0)] = st.getText(1) }
        val format = meta[FieldGuideFormat.Meta.FORMAT]?.toIntOrNull()
        if (format != FieldGuideFormat.VERSION) throw FieldGuideFormatException("unsupported field guide pack format: $format")
        info = FieldGuideInfo(
            dataDate = meta[FieldGuideFormat.Meta.DATA_DATE] ?: "",
            source = meta[FieldGuideFormat.Meta.SOURCE] ?: "",
            species = meta[FieldGuideFormat.Meta.SPECIES]?.toLongOrNull() ?: 0,
            photos = meta[FieldGuideFormat.Meta.PHOTOS]?.toLongOrNull() ?: 0,
            maxPx = meta[FieldGuideFormat.Meta.MAX_PX]?.toIntOrNull() ?: 0,
            embedModel = meta[FieldGuideFormat.Meta.EMBED_MODEL] ?: "",
        )
        embedDim = meta[FieldGuideFormat.Meta.EMBED_DIM]?.toIntOrNull() ?: 0
        runCatching { conn.execSQL("PRAGMA query_only=1") }
        getPhoto = conn.prepare("SELECT data FROM photos WHERE species_key = ? AND idx = ?")
    }

    /** [cat] 분류의 종을 보여 줄 순서로. [cat] 이 null 이면 전부. */
    fun species(cat: String? = null): List<GuideSpecies> = synchronized(lock) {
        val sql = "SELECT s.key, s.cat, s.ko, s.sci, s.danger, s.grp, s.note, (SELECT COUNT(*) FROM photos p WHERE p.species_key = s.key) " +
            "FROM species s" + (if (cat != null) " WHERE s.cat = ?" else "") + " ORDER BY s.cat, s.sort"
        conn.prepare(sql).use { st ->
            if (cat != null) st.bindText(1, cat)
            buildList {
                while (st.step()) add(
                    GuideSpecies(
                        st.getText(0), st.getText(1), st.getText(2), st.getText(3), st.getText(4), st.getText(5), st.getText(6), st.getLong(7).toInt(),
                    ),
                )
            }
        }
    }

    /** 분류마다 종 수. */
    fun counts(): Map<String, Int> = synchronized(lock) {
        conn.prepare("SELECT cat, COUNT(*) FROM species GROUP BY cat").use { st ->
            buildMap { while (st.step()) put(st.getText(0), st.getLong(1).toInt()) }
        }
    }

    /** 사진 바이트. 없으면 null. */
    fun photo(speciesKey: String, idx: Int): ByteArray? = synchronized(lock) {
        getPhoto.bindText(1, speciesKey)
        getPhoto.bindLong(2, idx.toLong())
        try {
            if (getPhoto.step()) getPhoto.getBlob(0) else null
        } finally {
            getPhoto.reset()
        }
    }

    /** 이 종 사진들의 출처. */
    fun credits(speciesKey: String): List<GuidePhotoCredit> = synchronized(lock) {
        conn.prepare("SELECT idx, license, attribution, url FROM photos WHERE species_key = ? ORDER BY idx").use { st ->
            st.bindText(1, speciesKey)
            buildList { while (st.step()) add(GuidePhotoCredit(st.getLong(0).toInt(), st.getText(1), st.getText(2), st.getText(3))) }
        }
    }

    /** 모든 사진의 출처를 종 순서대로. 설정 › 정보에서 한꺼번에 보인다. */
    fun allCredits(): List<SpeciesPhotoCredit> = synchronized(lock) {
        conn.prepare(
            "SELECT s.key, s.ko, s.sci, p.idx, p.license, p.attribution, p.url FROM photos p JOIN species s ON s.key = p.species_key " +
                "ORDER BY s.cat, s.sort, p.idx",
        ).use { st ->
            buildList {
                while (st.step()) add(
                    SpeciesPhotoCredit(
                        st.getText(0), st.getText(1), st.getText(2),
                        GuidePhotoCredit(st.getLong(3).toInt(), st.getText(4), st.getText(5), st.getText(6)),
                    ),
                )
            }
        }
    }

    /** 사진 검색 벡터 전부. 벡터가 없는 팩이면 null. 한 번 읽어 [GuideVectors] 로 들고 쓴다(약 7MB). */
    fun vectors(): GuideVectors? = synchronized(lock) {
        if (info.embedModel.isEmpty() || embedDim <= 0) return null
        val rows = ArrayList<GuideVectors.Row>()
        val data = ArrayList<FloatArray>()
        conn.prepare("SELECT species_key, kind, idx, vec FROM vectors ORDER BY species_key, kind, idx").use { st ->
            while (st.step()) {
                val v = GuideVectors.decode(st.getBlob(3))
                if (v.size != embedDim) continue
                rows += GuideVectors.Row(st.getText(0), st.getText(1), st.getLong(2).toInt())
                data += v
            }
        }
        if (rows.isEmpty()) null else GuideVectors(info.embedModel, embedDim, rows, data)
    }

    override fun close() {
        synchronized(lock) {
            runCatching { getPhoto.close() }
            conn.close()
        }
    }
}

/**
 * 팩의 사진 검색 벡터와 검색. 질의 벡터(찍은 사진을 같은 모델로 바꾼 단위 벡터)와 비교해 닮은 종을 고른다.
 * 종 점수 = 학명 문장 유사도의 z-점수 + [PHOTO_WEIGHT] × 팩 사진 유사도(그 종 사진 중 최댓값)의 z-점수.
 * 사진이 없는 종은 사진 쪽을 0(평균)으로 두어 학명만으로 경쟁한다. 가중치는 tools/field_guide/clip_eval.py 로 정했다.
 */
class GuideVectors(val model: String, val dim: Int, val rows: List<Row>, private val data: List<FloatArray>) {
    data class Row(val speciesKey: String, val kind: String, val idx: Int)
    data class Hit(val speciesKey: String, val score: Float)

    /** 닮은 순서로 종 [top] 개. */
    fun search(query: FloatArray, top: Int = 5): List<Hit> {
        require(query.size == dim) { "query dim ${query.size} != $dim" }
        val text = HashMap<String, Float>()
        val photo = HashMap<String, Float>()
        for (i in rows.indices) {
            val r = rows[i]
            val v = data[i]
            var d = 0f
            for (j in 0 until dim) d += v[j] * query[j]
            when (r.kind) {
                FieldGuideFormat.VecKind.TEXT -> text[r.speciesKey] = d
                FieldGuideFormat.VecKind.PHOTO -> photo[r.speciesKey] = maxOf(photo[r.speciesKey] ?: -1f, d)
            }
        }
        if (text.isEmpty()) return emptyList()
        val zt = zScores(text)
        val zp = zScores(photo)
        return zt.map { (k, t) -> Hit(k, t + PHOTO_WEIGHT * (zp[k] ?: 0f)) }.sortedByDescending { it.score }.take(top)
    }

    private fun zScores(m: Map<String, Float>): Map<String, Float> {
        if (m.isEmpty()) return m
        val mean = m.values.sum() / m.size
        val sd = kotlin.math.sqrt(m.values.sumOf { ((it - mean) * (it - mean)).toDouble() } / m.size).toFloat() + 1e-6f
        return m.mapValues { (it.value - mean) / sd }
    }

    companion object {
        const val PHOTO_WEIGHT = 0.3f

        fun encode(v: FloatArray): ByteArray {
            val b = java.nio.ByteBuffer.allocate(v.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            v.forEach { b.putFloat(it) }
            return b.array()
        }

        fun decode(b: ByteArray): FloatArray {
            val bb = java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            return FloatArray(b.size / 4) { bb.getFloat() }
        }
    }
}
