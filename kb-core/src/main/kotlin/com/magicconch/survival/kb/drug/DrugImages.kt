package com.magicconch.survival.kb.drug

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/**
 * 약 사진 팩(.drugimg). 품목기준코드(item_seq)마다 사진 한 장을 담은 SQLite 한 파일이다.
 * 글자 정보를 담는 .drugpack 과 따로 두어, 사진이 필요한 사람만 내려받는다. 사진 자체는 JPEG/WebP/PNG 어느 것이든 되고
 * 기기의 이미지 디코더가 읽는다. 만드는 쪽은 PC(packtool)이고 기기에서는 읽기만 한다.
 */
object DrugImageFormat {
    const val VERSION = 1
    const val EXTENSION = "drugimg"

    object Meta {
        const val FORMAT = "format"
        const val SOURCE = "source"
        const val DATA_DATE = "data_date"
        const val COUNT = "count"
        const val MAX_PX = "max_px"
    }

    val SCHEMA: List<String> = listOf(
        "CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT NOT NULL)",
        "CREATE TABLE images(item_seq TEXT PRIMARY KEY, data BLOB NOT NULL)",
    )
}

data class DrugImageInfo(val dataDate: String, val source: String, val count: Long, val maxPx: Int)

/** 빈 SQLite 연결에 사진 팩을 쓴다. */
class DrugImageBuilder(
    private val conn: SQLiteConnection,
    source: String,
    dataDate: String,
    private val maxPx: Int,
) : AutoCloseable {
    private var count = 0L
    private var finished = false
    private val insImage: androidx.sqlite.SQLiteStatement
    private val putMeta: androidx.sqlite.SQLiteStatement

    init {
        conn.execSQL("PRAGMA journal_mode=MEMORY")
        conn.execSQL("PRAGMA synchronous=OFF")
        DrugImageFormat.SCHEMA.forEach { conn.execSQL(it) }
        conn.execSQL("BEGIN")
        insImage = conn.prepare("INSERT OR REPLACE INTO images(item_seq, data) VALUES(?,?)")
        putMeta = conn.prepare("INSERT OR REPLACE INTO meta(key, value) VALUES(?,?)")
        meta(DrugImageFormat.Meta.FORMAT, DrugImageFormat.VERSION.toString())
        meta(DrugImageFormat.Meta.SOURCE, source)
        meta(DrugImageFormat.Meta.DATA_DATE, dataDate)
        meta(DrugImageFormat.Meta.MAX_PX, maxPx.toString())
    }

    private fun meta(key: String, value: String) {
        putMeta.bindText(1, key)
        putMeta.bindText(2, value)
        putMeta.step()
        putMeta.reset()
    }

    fun add(itemSeq: String, data: ByteArray) {
        check(!finished) { "pack already finished" }
        insImage.bindText(1, itemSeq)
        insImage.bindBlob(2, data)
        insImage.step()
        insImage.reset()
        count++
    }

    fun finish(): Long {
        check(!finished) { "pack already finished" }
        finished = true
        meta(DrugImageFormat.Meta.COUNT, count.toString())
        conn.execSQL("COMMIT")
        closeStatements()
        conn.execSQL("VACUUM")
        return count
    }

    private fun closeStatements() = listOf(insImage, putMeta).forEach { runCatching { it.close() } }

    override fun close() {
        closeStatements()
        if (!finished) runCatching { conn.execSQL("ROLLBACK") }
    }
}

/** 열린 사진 팩. 연결은 스레드 안전하지 않으므로 모든 접근을 직렬화한다. */
class DrugImageStore(private val conn: SQLiteConnection) : AutoCloseable {
    val info: DrugImageInfo
    private val lock = Any()
    private val get: androidx.sqlite.SQLiteStatement

    init {
        val meta = HashMap<String, String>()
        conn.prepare("SELECT key, value FROM meta").use { st -> while (st.step()) meta[st.getText(0)] = st.getText(1) }
        val format = meta[DrugImageFormat.Meta.FORMAT]?.toIntOrNull()
        if (format != DrugImageFormat.VERSION) throw DrugFormatException("unsupported drug image pack format: $format")
        info = DrugImageInfo(
            dataDate = meta[DrugImageFormat.Meta.DATA_DATE] ?: "",
            source = meta[DrugImageFormat.Meta.SOURCE] ?: "",
            count = meta[DrugImageFormat.Meta.COUNT]?.toLongOrNull() ?: 0,
            maxPx = meta[DrugImageFormat.Meta.MAX_PX]?.toIntOrNull() ?: 0,
        )
        runCatching { conn.execSQL("PRAGMA query_only=1") }
        get = conn.prepare("SELECT data FROM images WHERE item_seq = ?")
    }

    /** 이 품목의 사진 바이트. 없으면 null. */
    fun image(itemSeq: String): ByteArray? = synchronized(lock) {
        get.bindText(1, itemSeq)
        try {
            if (get.step()) get.getBlob(0) else null
        } finally {
            get.reset()
        }
    }

    override fun close() {
        synchronized(lock) {
            runCatching { get.close() }
            conn.close()
        }
    }
}
