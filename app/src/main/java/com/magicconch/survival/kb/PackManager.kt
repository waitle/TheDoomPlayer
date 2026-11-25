package com.magicconch.survival.kb

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.driver.bundled.SQLITE_OPEN_READONLY
import androidx.sqlite.driver.bundled.SQLITE_OPEN_URI
import com.magicconch.survival.R
import com.magicconch.survival.data.Downloads
import com.magicconch.survival.data.Prefs
import com.magicconch.survival.i18n.localized
import com.magicconch.survival.kb.pack.PackFormat
import com.magicconch.survival.kb.pack.PackInfo
import com.magicconch.survival.kb.pack.PackLibrary
import com.magicconch.survival.kb.pack.PackStore
import com.magicconch.survival.kb.pack.PackTooNewException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 자료 팩(.kbpack)의 가져오기·내려받기·삭제와 열린 팩 목록([library])을 관리한다.
 * 팩은 앱 전용 외부 저장소의 packs/ 폴더에 두고, 받는 중인 파일은 `.part` 로 두어 열리지 않게 한다.
 * 내려받기는 시스템 DownloadManager 가 맡고, 끝나면 열어 보고 팩이 맞을 때만 이름을 바꿔 들인다.
 */
class PackManager(private val ctx: Context, private val prefs: Prefs, private val scope: CoroutineScope) {
    /** 진행 중이거나 실패한 작업. 끝난 작업은 목록에서 빠지고 [packs] 에 나타난다. */
    sealed interface Task {
        val name: String
        data class Downloading(override val name: String, val id: Long, val done: Long, val total: Long) : Task
        data class Importing(override val name: String, val done: Long, val total: Long) : Task
        data class Failed(override val name: String, val reason: String) : Task
    }

    val dir: File get() = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "packs").also { it.mkdirs() }
    /** 열린 팩들. 검색은 이쪽으로 한다. */
    val library = PackLibrary()

    private val _packs = MutableStateFlow<List<PackInfo>>(emptyList())
    val packs: StateFlow<List<PackInfo>> = _packs
    private val _tasks = MutableStateFlow<List<Task>>(emptyList())
    val tasks: StateFlow<List<Task>> = _tasks

    /** 서버의 레벨 목록을 읽은 상태. */
    sealed interface TierState {
        data object Loading : TierState
        /** 서버에 닿지 않거나 목록이 아직 없다. */
        data object Unavailable : TierState
        data class Ready(val catalog: PackTiers.Catalog) : TierState
    }

    private val _tiers = MutableStateFlow<TierState>(TierState.Loading)
    val tiers: StateFlow<TierState> = _tiers

    private val stores = HashMap<String, PackStore>()
    private val mutex = Mutex()
    private val pollJobs = java.util.concurrent.ConcurrentHashMap<Long, Job>()

    init {
        scope.launch {
            refresh()
            resumeDownloads()
        }
    }

    fun freeStorageBytes(): Long = dir.usableSpace
    val totalBytes: Long get() = _packs.value.sumOf { it.bytes }

    /** packs/ 폴더를 다시 읽어 열린 팩을 맞춘다. 새 파일은 열고 사라진 파일은 닫는다. 열리지 않는 파일은 지우고 실패로 알린다. */
    suspend fun refresh() = withContext(Dispatchers.IO) {
        mutex.withLock {
            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".${PackFormat.EXTENSION}") }?.sortedBy { it.name }.orEmpty()
            val keep = files.map { it.absolutePath }.toSet()
            stores.keys.filterNot { it in keep }.toList().forEach { stores.remove(it) }
            for (f in files) {
                val existing = stores[f.absolutePath]
                if (existing != null && existing.info.bytes == f.length()) continue
                stores.remove(f.absolutePath)
                val opened = open(f)
                opened.getOrNull()?.let { stores[f.absolutePath] = it }
                // 새 앱이 만든 팩은 앱을 올리면 열리므로 지우지 않고 로그만 남긴다(안내 문구가 따로 없다).
                if (opened.exceptionOrNull() is PackTooNewException) continue
                if (opened.isFailure) {
                    fail(f.name, ctx.localized().getString(R.string.pk_invalid))
                    f.delete()
                }
            }
            val list = stores.values.sortedWith(compareBy({ it.info.title }, { it.info.shard }))
            library.replace(list)
            _packs.value = list.map { it.info }
        }
    }

    private fun open(f: File): Result<PackStore> {
        val conn = try {
            BundledSQLiteDriver().open(PackFormat.readOnlyUri(f.absolutePath), SQLITE_OPEN_READONLY or SQLITE_OPEN_URI)
        } catch (t: Throwable) {
            Log.w(TAG, "pack open failed: ${f.name}", t)
            return Result.failure(t)
        }
        return try {
            Result.success(PackStore(conn, f.absolutePath, f.length()))
        } catch (t: Throwable) {
            // 검증에서 던지면 PackStore 가 만들어지지 않아 연결을 닫아 줄 주인이 없다. 안 닫으면 새고, 지울 파일도 잡혀 있다.
            runCatching { conn.close() }
            Log.w(TAG, if (t is PackTooNewException) "pack needs app update: ${f.name}" else "pack open failed: ${f.name}", t)
            Result.failure(t)
        }
    }

    /** 열어서 닫아 본다. 새 포맷 팩은 지금 못 열어도 파일은 멀쩡하므로 통과시켜 들인다. */
    private fun validate(f: File): Boolean {
        val r = open(f)
        r.getOrNull()?.let { runCatching { it.close() } }
        return r.isSuccess || r.exceptionOrNull() is PackTooNewException
    }

    // ------------------------------------------------------------ 가져오기

    /** 파일 선택기로 고른 .kbpack 을 앱 저장소로 복사한다. */
    fun importPack(uri: Uri) {
        scope.launch { importFrom(uri) }
    }

    private suspend fun importFrom(uri: Uri) = withContext(Dispatchers.IO) {
        val name = packFileName(displayName(uri) ?: "pack-${System.currentTimeMillis()}")
        val tmp = File(dir, "$name.part")
        setTask(Task.Importing(name, 0, -1))
        try {
            val total = ctx.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
            if (total > 0 && dir.usableSpace < total + RESERVE_BYTES) {
                fail(name, ctx.localized().getString(R.string.pk_no_space))
                return@withContext
            }
            tmp.delete()
            var copied = 0L
            ctx.contentResolver.openInputStream(uri)!!.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(1 shl 20)
                    var lastEmit = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        copied += n
                        if (copied - lastEmit > 8_000_000) {
                            lastEmit = copied
                            setTask(Task.Importing(name, copied, total))
                        }
                    }
                }
            }
            install(tmp, name)
        } catch (t: Throwable) {
            tmp.delete()
            fail(name, ctx.localized().getString(R.string.pk_failed, t.message ?: ""))
        }
    }

    /** 받아 둔 `.part` 파일을 열어 보고 팩이 맞으면 들인다. */
    private suspend fun install(part: File, name: String) = withContext(Dispatchers.IO) {
        if (!validate(part)) {
            part.delete()
            fail(name, ctx.localized().getString(R.string.pk_invalid))
            return@withContext
        }
        val target = File(dir, name)
        target.delete()
        if (!part.renameTo(target)) {
            part.delete()
            fail(name, ctx.localized().getString(R.string.pk_failed, "rename"))
            return@withContext
        }
        clearTask(name)
        refresh()
    }

    // ------------------------------------------------------------ 내려받기

    /** .kbpack 주소면 그 파일을, .json 매니페스트 주소면 그 안의 파일들을 모두 받는다. */
    fun download(url: String) {
        scope.launch { startDownload(url.trim()) }
    }

    private suspend fun startDownload(url: String) = withContext(Dispatchers.IO) {
        val last = runCatching { Uri.parse(url).lastPathSegment }.getOrNull()?.takeIf { it.isNotBlank() }
        if (!url.startsWith("http://") && !url.startsWith("https://") || last == null) {
            fail(url.take(40), ctx.localized().getString(R.string.pk_failed, "URL"))
            return@withContext
        }
        if (last.endsWith(".json", ignoreCase = true)) {
            setTask(Task.Downloading(last, -1, 0, -1))
            val manifest = try {
                JSONObject(fetchText(url))
            } catch (t: Throwable) {
                Log.w(TAG, "manifest failed: $url", t)
                fail(last, ctx.localized().getString(R.string.pk_manifest_failed))
                return@withContext
            }
            clearTask(last)
            val title = manifest.optString("title").ifEmpty { manifest.optString("id", last) }
            val files = manifest.optJSONArray("files")
            if (files == null || files.length() == 0) {
                fail(last, ctx.localized().getString(R.string.pk_manifest_failed))
                return@withContext
            }
            val base = url.substringBeforeLast('/') + "/"
            val total = (0 until files.length()).sumOf { files.getJSONObject(it).optLong("bytes", 0) }
            if (total > 0 && dir.usableSpace < total + RESERVE_BYTES) {
                fail(last, ctx.localized().getString(R.string.pk_no_space))
                return@withContext
            }
            for (i in 0 until files.length()) {
                val o = files.getJSONObject(i)
                val fileName = o.getString("name")
                enqueue(if (fileName.contains("://")) fileName else base + fileName, packFileName(fileName), title, o.optLong("bytes", -1))
            }
        } else enqueue(url, packFileName(last), last, -1)
    }

    /** 서버에서 레벨 목록을 다시 읽는다. 읽어 둔 목록이 있으면 실패해도 그대로 둔다. */
    fun loadTiers() {
        scope.launch(Dispatchers.IO) {
            val read = runCatching { PackTiers.parse(fetchText(TIERS_URL)) }.onFailure { Log.w(TAG, "tiers failed", it) }.getOrNull()
            if (read != null) _tiers.value = TierState.Ready(read)
            else if (_tiers.value !is TierState.Ready) _tiers.value = TierState.Unavailable
        }
    }

    /** [tier] 에 든 팩을 모두 받는다. 같은 id·version 이 이미 설치된 팩은 건너뛴다. */
    fun downloadTier(tier: PackTiers.Tier) {
        scope.launch(Dispatchers.IO) {
            val todo = PackTiers.pending(tier, _packs.value.associate { it.id to it.version })
            if (todo.isEmpty()) return@launch
            if (dir.usableSpace < todo.sumOf { it.bytes } + RESERVE_BYTES) {
                fail(tier.id, ctx.localized().getString(R.string.pk_no_space))
                return@launch
            }
            val base = TIERS_URL.substringBeforeLast('/') + "/"
            todo.forEach { startDownload(base + it.manifest) }
        }
    }

    private fun fetchText(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 15_000
        try {
            if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private fun enqueue(url: String, name: String, title: String, bytes: Long) {
        if (bytes > 0 && dir.usableSpace < bytes + RESERVE_BYTES) {
            fail(name, ctx.localized().getString(R.string.pk_no_space))
            return
        }
        File(dir, "$name.part").delete()
        val id = Downloads.enqueue(ctx, url, "packs/$name.part", title, prefs.wifiOnly)
        prefs.putSet(KEY_DL, prefs.getSet(KEY_DL) + "$id|$name")
        setTask(Task.Downloading(name, id, 0, bytes))
        poll(id, name)
    }

    private fun resumeDownloads() {
        prefs.getSet(KEY_DL).forEach { e ->
            val id = e.substringBefore('|').toLongOrNull() ?: return@forEach
            val name = e.substringAfter('|')
            setTask(Task.Downloading(name, id, 0, -1))
            poll(id, name)
        }
    }

    private fun forget(id: Long, name: String) {
        prefs.putSet(KEY_DL, prefs.getSet(KEY_DL) - "$id|$name")
        pollJobs.remove(id)
    }

    private fun poll(id: Long, name: String) {
        if (pollJobs[id]?.isActive == true) return
        pollJobs[id] = scope.launch {
            while (true) {
                val p = Downloads.query(ctx, id)
                when {
                    p == null -> { forget(id, name); clearTask(name); return@launch }
                    p.success -> { forget(id, name); install(File(dir, "$name.part"), name); return@launch }
                    p.failed -> {
                        forget(id, name)
                        File(dir, "$name.part").delete()
                        fail(name, ctx.localized().getString(R.string.pk_failed, "DownloadManager ${p.reason}"))
                        return@launch
                    }
                    else -> setTask(Task.Downloading(name, id, p.done, p.total))
                }
                delay(1000)
            }
        }
    }

    fun cancel(task: Task.Downloading) {
        if (task.id >= 0) Downloads.cancel(ctx, task.id)
        pollJobs.remove(task.id)?.cancel()
        forget(task.id, task.name)
        File(dir, "${task.name}.part").delete()
        clearTask(task.name)
    }

    fun dismiss(task: Task.Failed) = clearTask(task.name)

    // ------------------------------------------------------------ 삭제

    /** 팩 id 가 같은 파일(샤드)을 모두 지운다. */
    fun delete(packId: String) {
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                val victims = stores.filterValues { it.info.id == packId }
                victims.keys.forEach { stores.remove(it) }
                library.replace(stores.values.sortedWith(compareBy({ it.info.title }, { it.info.shard })))
                victims.keys.forEach { File(it).delete() }
            }
            refresh()
        }
    }

    // ------------------------------------------------------------ 기기에서 만든 팩

    /**
     * 기기에서 만든 팩 파일 [part] 를 [name] 으로 들인다. 같은 이름의 팩이 열려 있으면 먼저 닫고 바꾼다
     * (크기가 같으면 [refresh] 가 바뀐 줄 모르고 옛 연결을 쓰기 때문이다). 성공하면 true.
     */
    suspend fun replaceLocal(part: File, name: String): Boolean = withContext(Dispatchers.IO) {
        if (!validate(part)) { part.delete(); return@withContext false }
        val target = File(dir, name)
        val ok = mutex.withLock {
            closeStore(target)
            target.delete()
            part.renameTo(target)
        }
        if (!ok) part.delete()
        refresh()
        ok
    }

    /** 기기에서 만든 팩 [name] 을 닫고 지운다. */
    suspend fun removeLocal(name: String) = withContext(Dispatchers.IO) {
        val target = File(dir, name)
        mutex.withLock {
            closeStore(target)
            target.delete()
        }
        refresh()
    }

    private fun closeStore(target: File) {
        if (stores.remove(target.absolutePath) != null) {
            library.replace(stores.values.sortedWith(compareBy({ it.info.title }, { it.info.shard })))
        }
    }

    // ------------------------------------------------------------ 보조

    private fun setTask(t: Task) = _tasks.update { list -> list.filterNot { it.name == t.name } + t }
    private fun clearTask(name: String) = _tasks.update { list -> list.filterNot { it.name == name } }
    private fun fail(name: String, reason: String) = setTask(Task.Failed(name, reason))

    private fun displayName(uri: Uri): String? =
        runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')

    /** 저장소에 둘 파일 이름. 경로·특수문자를 걷어내고 확장자를 맞춘다. */
    private fun packFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[^A-Za-z0-9._\\-가-힣]+"), "_").trim('_', '.')
        val stem = base.removeSuffix(".${PackFormat.EXTENSION}").ifEmpty { "pack" }
        return "$stem.${PackFormat.EXTENSION}"
    }

    private companion object {
        const val TAG = "PackManager"
        const val KEY_DL = "pack_downloads"
        const val RESERVE_BYTES = 200_000_000L
        /** 레벨 목록의 주소. 팩 매니페스트는 이 파일 기준 상대 경로로 찾는다. */
        const val TIERS_URL = "https://doomplayer.devset.uk/packs/v1/tiers.json"
    }
}
