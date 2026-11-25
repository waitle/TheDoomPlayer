package com.magicconch.survival.kb

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.magicconch.survival.R
import com.magicconch.survival.data.Prefs
import com.magicconch.survival.i18n.localized
import com.magicconch.survival.kb.pack.PackBuilder
import com.magicconch.survival.kb.pack.PackFormat
import com.magicconch.survival.kb.pack.PackMeta
import com.magicconch.survival.kb.pack.PlainDocs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.Locale

/**
 * 사용자가 고른 폴더(장비 설명서·집 환경·개인 메모 등)를 기기 안에서 자료 팩([PACK_ID])으로 만든다.
 * 만든 팩은 [PackManager] 의 packs/ 폴더에 들어가므로 AI 근거 검색·문서 찾기가 다른 자료 팩과 똑같이 쓴다.
 * 폴더는 저장소 접근 프레임워크(SAF)로 고르고 권한을 계속 쥔다. 앱을 열 때 폴더 내용(이름·크기·수정 시각)이
 * 바뀌었으면 다시 만든다. 글 파일만 읽는다([PlainDocs.ALL_EXT]). PDF·사진·워드 파일은 건너뛰고 수만 알린다.
 */
class UserDocsPack(
    private val ctx: Context,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    private val packs: PackManager,
) {
    data class Status(
        /** 고른 폴더 이름. 없으면 고르지 않았다. */
        val folder: String? = null,
        val docs: Int = 0,
        val files: Int = 0,
        /** 읽지 못한(지원하지 않는 형식·너무 큰) 파일 수. */
        val skipped: Int = 0,
        val builtAt: Long = 0,
        /** 읽는 중이면 (읽은 파일, 전체 파일). */
        val progress: Pair<Int, Int>? = null,
        val error: String? = null,
    )

    private val _status = MutableStateFlow(saved())
    val status: StateFlow<Status> = _status
    private val lock = Mutex()

    init {
        if (treeUri() != null) scope.launch { sync(force = false) }
    }

    /** 폴더 선택기로 고른 트리 [uri] 를 쓴다. 이전 폴더 권한은 놓는다. */
    fun setFolder(uri: Uri) {
        scope.launch(Dispatchers.IO) {
            runCatching {
                ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }.onFailure { Log.w(TAG, "persist permission failed", it) }
            treeUri()?.takeIf { it != uri }?.let(::release)
            prefs.putString(KEY_URI, uri.toString())
            prefs.putString(KEY_FINGERPRINT, "")
            sync(force = true)
        }
    }

    /** 폴더를 다시 읽어 팩을 새로 만든다. */
    fun rebuild() {
        scope.launch { sync(force = true) }
    }

    /** 폴더 연결을 끊고 만든 팩을 지운다. 원본 파일은 건드리지 않는다. */
    fun clear() {
        scope.launch(Dispatchers.IO) {
            lock.withLock {
                treeUri()?.let(::release)
                listOf(KEY_URI, KEY_FINGERPRINT, KEY_STATS).forEach { prefs.putString(it, "") }
                packs.removeLocal(FILE_NAME)
                _status.value = Status()
            }
        }
    }

    // ------------------------------------------------------------ 읽기·만들기

    private class Entry(val rel: String, val docId: String, val size: Long, val modified: Long)

    private suspend fun sync(force: Boolean) = lock.withLock {
        val tree = treeUri() ?: return@withLock
        val res = ctx.localized()
        val folder = folderName(tree)
        _status.update { it.copy(folder = folder, progress = 0 to 0, error = null) }
        try {
            val all = ArrayList<Entry>()
            scan(tree, DocumentsContract.getTreeDocumentId(tree), "", 0, all)
            val readable = all.filter { PlainDocs.supports(it.rel) && it.size in 1..MAX_FILE_BYTES }
            val skipped = all.size - readable.size
            val fp = fingerprint(readable)
            if (!force && fp == prefs.getString(KEY_FINGERPRINT) && File(packs.dir, FILE_NAME).exists()) {
                _status.update { it.copy(progress = null) }
                return@withLock
            }
            val docs = build(tree, readable, folder ?: res.getString(R.string.ud_title))
            prefs.putString(KEY_FINGERPRINT, fp)
            val now = System.currentTimeMillis()
            prefs.putString(KEY_STATS, "$docs|${all.size}|$skipped|$now")
            _status.value = Status(folder, docs, all.size, skipped, now)
        } catch (t: Throwable) {
            Log.w(TAG, "user docs sync failed", t)
            _status.update { it.copy(progress = null, error = res.getString(R.string.ud_read_failed)) }
        }
    }

    /** 폴더를 [MAX_DEPTH] 단계까지 내려가며 파일을 모은다. 숨김 파일·폴더는 건너뛴다. */
    private fun scan(tree: Uri, parentId: String, prefix: String, depth: Int, out: MutableList<Entry>) {
        if (depth > MAX_DEPTH || out.size >= MAX_FILES) return
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val dirs = ArrayList<Pair<String, String>>()
        ctx.contentResolver.query(children, cols, null, null, null)?.use { c ->
            while (c.moveToNext() && out.size < MAX_FILES) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                if (name.startsWith(".")) continue
                val rel = if (prefix.isEmpty()) name else "$prefix/$name"
                if (c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) dirs += id to rel
                else out += Entry(rel, id, if (c.isNull(3)) 0 else c.getLong(3), if (c.isNull(4)) 0 else c.getLong(4))
            }
        } ?: error("cannot list $parentId")
        dirs.sortedBy { it.second }.forEach { (id, rel) -> scan(tree, id, rel, depth + 1, out) }
    }

    /** 읽을 수 있는 파일로 팩을 만들어 들인다. 문서가 하나도 없으면 팩을 지운다. 만든 문서 수를 돌려준다. */
    private suspend fun build(tree: Uri, files: List<Entry>, folder: String): Int {
        val part = File(packs.dir, "$FILE_NAME.part")
        part.delete()
        val sorted = files.sortedBy { it.rel }
        val used = HashSet<String>()
        var docs = 0
        val conn = BundledSQLiteDriver().open(part.absolutePath)
        try {
            val meta = PackMeta(
                id = PACK_ID,
                title = ctx.localized().getString(R.string.ud_pack_title, folder),
                lang = Locale.getDefault().language,
                version = System.currentTimeMillis().toString(),
                description = ctx.localized().getString(R.string.ud_pack_desc),
            )
            PackBuilder(conn, meta, level = ZSTD_LEVEL).use { b ->
                sorted.forEachIndexed { i, e ->
                    _status.update { it.copy(progress = i to sorted.size) }
                    val text = runCatching { readText(DocumentsContract.buildDocumentUriUsingTree(tree, e.docId)) }
                        .onFailure { Log.w(TAG, "read failed: ${e.rel}", it) }.getOrNull() ?: return@forEachIndexed
                    for (a in PlainDocs.articles(e.rel, text, folder, MAX_CHUNK_CHARS, used)) {
                        b.add(a, source = e.rel)
                        docs++
                    }
                }
                if (docs > 0) b.finish()
            }
        } finally {
            runCatching { conn.close() }
        }
        if (docs == 0) {
            part.delete()
            packs.removeLocal(FILE_NAME)
        } else if (!packs.replaceLocal(part, FILE_NAME)) error("install failed")
        return docs
    }

    /** UTF-8 로 읽고, 맞지 않으면 한국어 윈도 메모장 기본값(CP949)으로 읽는다. */
    private fun readText(uri: Uri): String {
        val bytes = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        return try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            val legacy = runCatching { Charset.forName("MS949") }.recoverCatching { Charset.forName("EUC-KR") }.getOrDefault(Charsets.ISO_8859_1)
            String(bytes, legacy)
        }
    }

    // ------------------------------------------------------------ 보조

    private fun treeUri(): Uri? = prefs.getString(KEY_URI)?.takeIf { it.isNotEmpty() }?.let(Uri::parse)

    private fun release(uri: Uri) {
        runCatching { ctx.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    private fun folderName(tree: Uri): String? = runCatching {
        val doc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        ctx.contentResolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: DocumentsContract.getTreeDocumentId(tree).substringAfterLast(':').substringAfterLast('/').takeIf { it.isNotEmpty() }

    private fun fingerprint(files: List<Entry>): String {
        val md = MessageDigest.getInstance("SHA-1")
        md.update("v$FORMAT_REV\n".toByteArray())
        files.sortedBy { it.rel }.forEach { md.update("${it.rel}|${it.size}|${it.modified}\n".toByteArray(Charsets.UTF_8)) }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun saved(): Status {
        val uri = treeUri() ?: return Status()
        val p = prefs.getString(KEY_STATS).orEmpty().split('|')
        return Status(
            folder = uri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/'),
            docs = p.getOrNull(0)?.toIntOrNull() ?: 0,
            files = p.getOrNull(1)?.toIntOrNull() ?: 0,
            skipped = p.getOrNull(2)?.toIntOrNull() ?: 0,
            builtAt = p.getOrNull(3)?.toLongOrNull() ?: 0,
        )
    }

    companion object {
        /** 팩 id. 설정 화면이 이 팩을 일반 자료 팩 목록에서 빼고 따로 보여 준다. */
        const val PACK_ID = "user-docs"
        private const val FILE_NAME = "$PACK_ID.${PackFormat.EXTENSION}"
        private const val TAG = "UserDocsPack"
        private const val KEY_URI = "user_docs_uri"
        private const val KEY_FINGERPRINT = "user_docs_fp"
        private const val KEY_STATS = "user_docs_stats"
        /** 읽는 규칙이 바뀌면 올려 다음 실행에서 다시 만든다. */
        private const val FORMAT_REV = 1
        private const val MAX_DEPTH = 8
        private const val MAX_FILES = 3000
        private const val MAX_FILE_BYTES = 8L * 1024 * 1024
        private const val MAX_CHUNK_CHARS = 1200
        /** 휴대폰에서 빨리 만들도록 PC 기본값(19)보다 낮춘다. 개인 자료는 작아 크기 차이가 거의 없다. */
        private const val ZSTD_LEVEL = 6
    }
}
