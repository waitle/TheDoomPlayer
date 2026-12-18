package com.magicconch.survival.kb

import android.content.Context
import android.util.Log
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.driver.bundled.SQLITE_OPEN_READONLY
import androidx.sqlite.driver.bundled.SQLITE_OPEN_URI
import com.magicconch.survival.kb.drug.Drug
import com.magicconch.survival.kb.drug.DrugFilter
import com.magicconch.survival.kb.drug.DrugFormat
import com.magicconch.survival.kb.drug.DrugHit
import com.magicconch.survival.kb.drug.DrugLeaflet
import com.magicconch.survival.kb.drug.DrugPackInfo
import com.magicconch.survival.kb.drug.DrugStore
import com.magicconch.survival.kb.pack.PackFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 약 팩(.drugpack) 하나를 앱 저장소에 두고 연다. 앱에 내장된 팩을 처음 쓸 때 풀어 둔다.
 */
class DrugPackManager(private val ctx: Context, private val scope: CoroutineScope) {
    enum class Task { IDLE, IMPORTING, FAILED }

    private val dir: File get() = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "drugs").also { it.mkdirs() }
    private val file: File get() = File(dir, "current.${DrugFormat.EXTENSION}")
    private val mutex = Mutex()
    private var store: DrugStore? = null

    private val _info = MutableStateFlow<DrugPackInfo?>(null)
    val info: StateFlow<DrugPackInfo?> = _info
    private val _task = MutableStateFlow(Task.IDLE)
    val task: StateFlow<Task> = _task

    /** 내장 팩을 풀어 둔 경우 그 내장본의 표시. 사용자가 가져온 팩이면 없다. */
    private val bundledMark: File get() = File(dir, "bundled.mark")

    init {
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                val bundled = bundledId()
                // 처음이거나, 앱 업데이트로 내장본이 바뀌었으면 내장 팩을 푼다. 사용자가 가져온 팩은 건드리지 않는다.
                val userPack = file.isFile && !bundledMark.isFile
                if (bundled != null && !userPack && (!file.isFile || bundledMark.readText() != bundled)) {
                    _task.value = Task.IMPORTING
                    _task.value = if (extractBundled(bundled)) Task.IDLE else Task.FAILED
                }
                if (file.isFile) {
                    store = open(file)
                    _info.value = store?.info
                }
            }
        }
    }

    /** 내장 팩을 구별하는 값. 파일 길이로 충분하다(내용이 바뀌면 압축 길이도 바뀐다). */
    private fun bundledId(): String? = try {
        ctx.assets.openFd(BUNDLED).use { it.length.toString() }
    } catch (t: Throwable) {
        null
    }

    private fun extractBundled(id: String): Boolean {
        val part = File(dir, "bundled.part")
        return try {
            java.util.zip.GZIPInputStream(ctx.assets.open(BUNDLED)).use { input -> part.outputStream().use { input.copyTo(it) } }
            file.delete()
            bundledMark.delete()
            part.renameTo(file) && run { bundledMark.writeText(id); true }
        } catch (t: Throwable) {
            Log.w(TAG, "bundled drug pack extract failed", t)
            false
        } finally {
            part.delete()
        }
    }

    private fun open(f: File): DrugStore? = try {
        DrugStore(BundledSQLiteDriver().open(PackFormat.readOnlyUri(f.absolutePath), SQLITE_OPEN_READONLY or SQLITE_OPEN_URI))
    } catch (t: Throwable) {
        Log.w(TAG, "drug pack open failed", t)
        null
    }

    suspend fun search(query: String, filter: DrugFilter, limit: Int = 100): List<DrugHit> = withContext(Dispatchers.IO) {
        mutex.withLock { store?.search(query, filter, limit.coerceIn(1, 100)).orEmpty() }
    }

    suspend fun byItemSeq(itemSeq: String): Drug? = withContext(Dispatchers.IO) {
        mutex.withLock { store?.byItemSeq(itemSeq) }
    }

    suspend fun sameIngredient(drug: Drug): List<Drug> = withContext(Dispatchers.IO) {
        mutex.withLock { store?.sameIngredient(drug).orEmpty() }
    }

    /** 품목의 설명서 글(효능·용법·주의 등). 설명서가 없는 팩(형식 1)이거나 자료에 없는 품목이면 null. */
    suspend fun leaflet(itemSeq: String): DrugLeaflet? = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                store?.leaflet(itemSeq)
            } catch (t: Throwable) {
                Log.w(TAG, "drug leaflet read failed", t)
                null
            }
        }
    }

    private companion object {
        const val TAG = "DrugPackManager"
        const val BUNDLED = "drugs/drugs.drugpack.gzip" // .gz 는 빌드 도구가 풀어서 넣으므로 쓰지 않는다
    }
}
