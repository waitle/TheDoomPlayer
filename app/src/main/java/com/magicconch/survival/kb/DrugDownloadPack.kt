package com.magicconch.survival.kb

import android.content.Context
import android.util.Log
import androidx.annotation.StringRes
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.driver.bundled.SQLITE_OPEN_READONLY
import androidx.sqlite.driver.bundled.SQLITE_OPEN_URI
import com.magicconch.survival.data.Downloads
import com.magicconch.survival.data.Prefs
import com.magicconch.survival.i18n.AppLocale
import com.magicconch.survival.kb.pack.PackFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 서버에서 내려받는 자료 팩 하나(약 사진 팩, 약 설명서 팩, 위치 팩)를 앱 저장소에 두고 연다. 서버의 manifest 로 새 팩을 확인해 DownloadManager 로 받고,
 * 받은 파일이 manifest 의 크기·SHA-256 과 맞고 팩으로 열릴 때만 바꿔 들인다. 규격은 docs/DRUG_IMAGES.md.
 */
abstract class DrugDownloadPack<S : AutoCloseable>(
    private val ctx: Context,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    private val spec: Spec,
) {
    /** 팩마다 다른 것. [name] 은 저장 파일 이름(`<name>.<extension>`), [manifest] 는 서버의 manifest 파일 이름, [folder] 는 앱 저장소 안의 폴더, [base] 는 서버 주소다. */
    class Spec(
        val name: String,
        val extension: String,
        val manifest: String,
        val formatVersion: Int,
        val downloadKey: String,
        val strings: Strings,
        val folder: String = "drugs",
        val base: String = BASE,
    )

    /** 사용자에게 보여 줄 결과 문구. */
    class Strings(
        @StringRes val downloadTitle: Int,
        @StringRes val latest: Int,
        @StringRes val noSpace: Int,
        @StringRes val offline: Int,
        @StringRes val failed: Int,
        @StringRes val done: Int,
        @StringRes val bad: Int,
    )

    data class Installed(val dataDate: String, val count: Long)
    data class Progress(val done: Long, val total: Long)
    enum class Phase { IDLE, CHECKING, DOWNLOADING, VERIFYING }

    protected val dir: File get() = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, spec.folder).also { it.mkdirs() }
    private val file: File get() = File(dir, "${spec.name}.${spec.extension}")
    private val part: File get() = File(dir, "${spec.name}.part")
    private val pending: File get() = File(dir, "${spec.name}.manifest")
    private val mutex = Mutex()
    private var store: S? = null
    private var poll: Job? = null

    private val _info = MutableStateFlow<Installed?>(null)
    /** 설치된 팩. 없으면 null. */
    val info: StateFlow<Installed?> = _info
    private val _phase = MutableStateFlow(Phase.IDLE)
    val phase: StateFlow<Phase> = _phase
    private val _progress = MutableStateFlow(Progress(0, 0))
    val progress: StateFlow<Progress> = _progress
    private val _message = MutableStateFlow<String?>(null)
    /** 사용자에게 한 번 보여 줄 결과 문구. 보여 준 뒤 [consumeMessage]. */
    val message: StateFlow<String?> = _message

    init {
        scope.launch(Dispatchers.IO) {
            mutex.withLock { reopen() }
            resume()
        }
    }

    /** 연결로 팩을 연다. 형식이 맞지 않으면 던진다. SQLite 가 아닌 팩은 [openFile] 을 바꾸고 이건 쓰지 않는다. */
    protected open fun openStore(conn: SQLiteConnection): S = error("openFile not overridden")

    /** 팩 파일을 연다. 기본은 SQLite 팩. 열 수 없으면 null. */
    protected open fun openFile(f: File): S? = try {
        openStore(BundledSQLiteDriver().open(PackFormat.readOnlyUri(f.absolutePath), SQLITE_OPEN_READONLY or SQLITE_OPEN_URI))
    } catch (t: Throwable) {
        Log.w(TAG, "${spec.name} pack open failed", t)
        null
    }

    /** 검증을 마친 새 팩을 들이기 직전에 manifest 원문을 받는다. 팩 밖에 둘 정보(판 번호 따위)를 남길 때 쓴다. */
    protected open fun onInstalled(manifestJson: String) {}

    /** 팩을 지운 뒤 불린다. [onInstalled] 가 남긴 것을 치운다. */
    protected open fun onDeleted() {}
    protected abstract fun installedOf(store: S): Installed

    /** 열린 팩으로 읽는다. 팩이 없으면 null. */
    protected suspend fun <T> read(block: (S) -> T?): T? = withContext(Dispatchers.IO) {
        mutex.withLock { store?.let(block) }
    }

    private fun str(id: Int, vararg a: Any): String = AppLocale.wrap(ctx, prefs.language).getString(id, *a)

    private fun reopen() {
        store?.close()
        store = null
        _info.value = null
        if (!file.isFile) return
        store = open(file)
        _info.value = store?.let(::installedOf)
    }

    private fun open(f: File): S? = openFile(f)

    /**
     * 서버의 manifest 를 읽어 새 팩이 있으면 내려받기를 시작한다.
     * [quiet] 는 다른 내려받기에 딸려 시작한 경우다. 이미 최신이거나 서버에 닿지 않아도 알리지 않는다.
     */
    fun download(wifiOnly: Boolean, quiet: Boolean = false) {
        if (_phase.value != Phase.IDLE) return
        scope.launch(Dispatchers.IO) {
            _phase.value = Phase.CHECKING
            try {
                val m = fetchManifest()
                val have = _info.value
                if (have != null && have.dataDate == m.version) {
                    if (!quiet) _message.value = str(spec.strings.latest)
                    _phase.value = Phase.IDLE
                    return@launch
                }
                if (dir.usableSpace < m.bytes * 12 / 10) {
                    _message.value = str(spec.strings.noSpace)
                    _phase.value = Phase.IDLE
                    return@launch
                }
                part.delete()
                pending.writeText(m.json)
                prefs.putLong(spec.downloadKey, Downloads.enqueue(ctx, m.url, "${spec.folder}/${part.name}", str(spec.strings.downloadTitle), wifiOnly))
                _progress.value = Progress(0, m.bytes)
                _phase.value = Phase.DOWNLOADING
                startPolling()
            } catch (t: Throwable) {
                Log.w(TAG, "${spec.name} manifest failed", t)
                if (!quiet) _message.value = str(spec.strings.offline)
                _phase.value = Phase.IDLE
            }
        }
    }

    fun cancel() {
        Downloads.cancel(ctx, prefs.getLong(spec.downloadKey))
        prefs.putLong(spec.downloadKey, -1L)
        part.delete()
        pending.delete()
        _phase.value = Phase.IDLE
    }

    fun delete() {
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                store?.close()
                store = null
                _info.value = null
                file.delete()
                onDeleted()
            }
        }
    }

    fun consumeMessage() { _message.value = null }

    /** 설치된 팩 파일 크기(바이트). 없으면 0. */
    fun installedBytes(): Long = file.takeIf { it.isFile }?.length() ?: 0L

    /** 앱이 꺼진 사이에 시작된 내려받기를 이어서 본다. */
    private suspend fun resume() {
        val p = Downloads.query(ctx, prefs.getLong(spec.downloadKey)) ?: return
        _phase.value = Phase.DOWNLOADING
        _progress.value = Progress(p.done, p.total)
        startPolling()
    }

    private fun startPolling() {
        if (poll?.isActive == true) return
        poll = scope.launch(Dispatchers.IO) {
            while (true) {
                val p = Downloads.query(ctx, prefs.getLong(spec.downloadKey))
                when {
                    p == null -> { _phase.value = Phase.IDLE; part.delete(); return@launch }
                    p.running -> _progress.value = Progress(p.done, if (p.total > 0) p.total else _progress.value.total)
                    p.failed -> {
                        prefs.putLong(spec.downloadKey, -1L); part.delete(); pending.delete()
                        _message.value = str(spec.strings.failed)
                        _phase.value = Phase.IDLE
                        return@launch
                    }
                    p.success -> {
                        prefs.putLong(spec.downloadKey, -1L)
                        _phase.value = Phase.VERIFYING
                        _message.value = if (install()) str(spec.strings.done) else str(spec.strings.bad)
                        _phase.value = Phase.IDLE
                        return@launch
                    }
                }
                delay(1000)
            }
        }
    }

    /** 받은 파일이 manifest 와 맞고 팩으로 열릴 때만 교체한다. 아니면 기존 팩을 그대로 둔다. */
    private suspend fun install(): Boolean = mutex.withLock {
        try {
            val m = parseManifest(pending.readText())
            val ok = part.isFile && part.length() == m.bytes && sha256(part).equals(m.sha256, ignoreCase = true) && open(part)?.also { it.close() } != null
            if (!ok) return false
            store?.close()
            store = null
            _info.value = null
            file.delete()
            val moved = part.renameTo(file)
            if (moved) onInstalled(m.json)
            reopen()
            moved && store != null
        } catch (t: Throwable) {
            Log.w(TAG, "${spec.name} install failed", t)
            false
        } finally {
            part.delete()
            pending.delete()
        }
    }

    private class Manifest(val json: String, val version: String, val url: String, val bytes: Long, val sha256: String)

    private fun parseManifest(text: String): Manifest {
        val o = JSONObject(text)
        require(o.getInt("format") == spec.formatVersion) { "unsupported manifest format" }
        val name = o.getString("file")
        require(!name.contains('/') && !name.contains("..")) { "bad file name" }
        return Manifest(text, o.getString("version"), "${spec.base}/$name", o.getLong("bytes"), o.getString("sha256"))
    }

    private fun fetchManifest(): Manifest {
        val c = URL("${spec.base}/${spec.manifest}").openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 15_000
        try {
            check(c.responseCode in 200..299) { "manifest HTTP ${c.responseCode}" }
            return parseManifest(c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) })
        } finally {
            c.disconnect()
        }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i ->
            val buf = ByteArray(1 shl 16)
            while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val BASE = "https://doomplayer.devset.uk/drugs/v1"
        private const val TAG = "DrugDownloadPack"
    }
}
