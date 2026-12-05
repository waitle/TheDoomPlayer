package com.magicconch.survival.llm

import android.app.ActivityManager; import android.content.Context; import android.net.Uri; import com.magicconch.survival.data.Downloads; import com.magicconch.survival.data.Prefs
import kotlinx.coroutines.*; import kotlinx.coroutines.flow.*; import java.io.File

/** Gemma 4 E4B(LiteRT-LM) 모델 파일의 다운로드·가져오기·삭제. */
class ModelManager(private val ctx: Context, private val prefs: Prefs, private val scope: CoroutineScope) {
    companion object {
        const val FILE_NAME = "gemma-4-E4B-it.litertlm"
        const val MODEL_URL = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/$FILE_NAME"
        const val APPROX_BYTES = 3_654_000_000L
        private const val MIN_VALID = 500_000_000L
    }

    sealed interface State {
        data object NotInstalled : State
        data class Downloading(val done: Long, val total: Long) : State
        data class Importing(val done: Long, val total: Long) : State
        data class Installed(val bytes: Long) : State
        data class Failed(val reason: String) : State
    }

    private val dir: File get() = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "models").also { it.mkdirs() }
    val file: File get() = File(dir, FILE_NAME)
    private val _state = MutableStateFlow<State>(State.NotInstalled)
    val state: StateFlow<State> = _state
    val isInstalled: Boolean get() = _state.value is State.Installed
    private var poll: Job? = null
    init { refresh() }

    fun totalRamGb(): Double = ActivityManager.MemoryInfo().also { (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }.totalMem / 1_073_741_824.0
    fun freeStorageBytes(): Long = dir.usableSpace

    /** 다운로드 상태를 반영하고, 아직 진행 중이면 true(폴링 계속). 기록이 사라졌으면 파일 기준으로 다시 판정. */
    private fun onProgress(p: Downloads.Progress?): Boolean = when {
        p == null -> { refresh(); false }
        p.running -> { _state.value = State.Downloading(p.done, if (p.total > 0) p.total else APPROX_BYTES); true }
        p.failed -> { _state.value = State.Failed("다운로드 실패(코드 ${p.reason}). 네트워크를 확인하고 다시 시도하세요."); false }
        else -> { markInstalled(); false }
    }

    private fun startPolling() { poll = Downloads.watch(scope, poll) { onProgress(Downloads.query(ctx, prefs.modelDownloadId)) } }

    fun refresh() {
        val p = Downloads.query(ctx, prefs.modelDownloadId)
        if (p != null && (!p.success || file.exists())) return run { if (onProgress(p)) startPolling() }
        val len = file.length()
        _state.value = if (file.exists() && len == prefs.modelOkLength && len > MIN_VALID) State.Installed(len) else State.NotInstalled
    }

    private fun markInstalled() {
        val len = file.length()
        prefs.modelOkLength = len
        prefs.modelDownloadId = -1L
        _state.value = if (len > MIN_VALID) State.Installed(len) else State.Failed("파일이 손상된 것 같습니다. 삭제 후 다시 받으세요.")
    }

    fun startDownload(wifiOnly: Boolean) {
        if (dir.usableSpace < APPROX_BYTES + 300_000_000L) return run { _state.value = State.Failed("저장 공간이 부족합니다. 약 4GB 이상 필요합니다.") }
        clear(cancelDl = false)
        prefs.modelDownloadId = Downloads.enqueue(ctx, MODEL_URL, "models/$FILE_NAME", "Gemma 4 E4B 모델", wifiOnly)
        _state.value = State.Downloading(0, APPROX_BYTES)
        startPolling()
    }

    /** 이미 가진 .litertlm 파일(PC에서 옮긴 것 등)을 SAF로 앱 저장소에 복사. */
    suspend fun importFrom(uri: Uri) = withContext(Dispatchers.IO) {
        runCatching {
            val cr = ctx.contentResolver
            val total = cr.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
            if (total in 1 until MIN_VALID) return@runCatching _state.run { value = State.Failed("모델 파일로 보기엔 너무 작습니다(${total / 1_000_000}MB).") }
            val tmp = File(dir, "$FILE_NAME.tmp").apply { delete() }
            var copied = 0L
            cr.openInputStream(uri)!!.use { input -> tmp.outputStream().use { out ->
                val buf = ByteArray(1 shl 20)
                var n = 0
                while (input.read(buf).also { n = it } >= 0) {
                    if ((copied + n) / 16_000_000 != copied / 16_000_000) _state.value = State.Importing(copied + n, total)
                    out.write(buf, 0, n); copied += n
                }
            } }
            file.delete()
            if (!tmp.renameTo(file)) error("파일 이동 실패")
            markInstalled()
        }.onFailure { _state.value = State.Failed("가져오기 실패: ${it.message}") }
    }

    /** 진행 중 다운로드를 취소하고 파일·설치 기록을 지운다. */
    private fun clear(cancelDl: Boolean = true) {
        poll?.cancel()
        if (cancelDl) Downloads.cancel(ctx, prefs.modelDownloadId)
        prefs.modelDownloadId = -1L
        prefs.modelOkLength = -1L
        file.delete()
        _state.value = State.NotInstalled
    }

    fun cancelDownload() = clear()
    fun delete() = clear()
}
