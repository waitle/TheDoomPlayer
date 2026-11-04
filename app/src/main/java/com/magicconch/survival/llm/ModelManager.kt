package com.magicconch.survival.llm

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import com.magicconch.survival.data.Downloads
import com.magicconch.survival.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Gemma 4 E4B(LiteRT-LM) 모델 파일의 다운로드·가져오기·삭제를 관리한다. */
class ModelManager(private val ctx: Context, private val prefs: Prefs, private val scope: CoroutineScope) {

    companion object {
        const val FILE_NAME = "gemma-4-E4B-it.litertlm"
        const val MODEL_URL =
            "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/$FILE_NAME"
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
    private var pollJob: Job? = null

    init { refresh() }

    val isInstalled: Boolean get() = _state.value is State.Installed

    fun totalRamGb(): Double {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return mi.totalMem / 1_073_741_824.0
    }

    fun freeStorageBytes(): Long = dir.usableSpace

    fun refresh() {
        val id = prefs.modelDownloadId
        val p = Downloads.query(ctx, id)
        when {
            p != null && p.running -> { _state.value = State.Downloading(p.done, p.total); startPolling() }
            p != null && p.success && file.exists() -> markInstalled()
            p != null && p.failed -> _state.value = State.Failed(failMsg(p.reason))
            file.exists() && file.length() == prefs.modelOkLength && file.length() > MIN_VALID ->
                _state.value = State.Installed(file.length())
            else -> _state.value = State.NotInstalled
        }
    }

    private fun failMsg(reason: Int) = "다운로드 실패(코드 $reason). 네트워크를 확인하고 다시 시도하세요."

    private fun markInstalled() {
        prefs.modelOkLength = file.length()
        prefs.modelDownloadId = -1L
        _state.value = if (file.length() > MIN_VALID) State.Installed(file.length())
        else State.Failed("파일이 손상된 것 같습니다. 삭제 후 다시 받으세요.")
    }

    fun startDownload(wifiOnly: Boolean) {
        if (dir.usableSpace < APPROX_BYTES + 300_000_000L) {
            _state.value = State.Failed("저장 공간이 부족합니다. 약 4GB 이상 필요합니다.")
            return
        }
        file.delete()
        prefs.modelOkLength = -1L
        prefs.modelDownloadId = Downloads.enqueue(ctx, MODEL_URL, "models/$FILE_NAME", "Gemma 4 E4B 모델", wifiOnly)
        _state.value = State.Downloading(0, APPROX_BYTES)
        startPolling()
    }

    fun cancelDownload() {
        Downloads.cancel(ctx, prefs.modelDownloadId)
        prefs.modelDownloadId = -1L
        pollJob?.cancel()
        file.delete()
        _state.value = State.NotInstalled
    }

    private fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (true) {
                val p = Downloads.query(ctx, prefs.modelDownloadId)
                when {
                    p == null -> { refresh(); return@launch }
                    p.success -> { markInstalled(); return@launch }
                    p.failed -> { _state.value = State.Failed(failMsg(p.reason)); return@launch }
                    else -> _state.value = State.Downloading(p.done, if (p.total > 0) p.total else APPROX_BYTES)
                }
                delay(1000)
            }
        }
    }

    /** 이미 가지고 있는 .litertlm 파일(PC에서 옮긴 것 등)을 앱 저장소로 복사. */
    suspend fun importFrom(uri: Uri) = withContext(Dispatchers.IO) {
        try {
            val total = ctx.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
            if (total in 1 until MIN_VALID) {
                _state.value = State.Failed("모델 파일로 보기엔 너무 작습니다(${total / 1_000_000}MB).")
                return@withContext
            }
            val tmp = File(dir, "$FILE_NAME.tmp")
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
                        if (copied - lastEmit > 16_000_000) {
                            lastEmit = copied
                            _state.value = State.Importing(copied, total)
                        }
                    }
                }
            }
            file.delete()
            if (!tmp.renameTo(file)) error("파일 이동 실패")
            markInstalled()
        } catch (t: Throwable) {
            _state.value = State.Failed("가져오기 실패: ${t.message}")
        }
    }

    fun delete() {
        pollJob?.cancel()
        Downloads.cancel(ctx, prefs.modelDownloadId)
        prefs.modelDownloadId = -1L
        prefs.modelOkLength = -1L
        file.delete()
        _state.value = State.NotInstalled
    }
}
