package com.magicconch.survival.llm

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import com.magicconch.survival.data.Downloads
import com.magicconch.survival.data.Prefs
import com.magicconch.survival.R
import com.magicconch.survival.i18n.localized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 여러 모델([ModelCatalog])의 다운로드·가져오기·삭제를 관리한다.
 * [selected] 로 고른 모델 하나가 AI 탭에서 쓰이며, [state]/[file]/[isInstalled] 는 항상 선택된 모델 기준이다.
 */
class ModelManager(private val ctx: Context, private val prefs: Prefs, private val scope: CoroutineScope) {

    companion object {
        private const val MIN_VALID = 500_000_000L
        private const val KEY_SELECTED = "selected_model"
    }

    sealed interface State {
        data object NotInstalled : State
        data class Downloading(val done: Long, val total: Long) : State
        data class Importing(val done: Long, val total: Long) : State
        data class Installed(val bytes: Long) : State
        data class Failed(val reason: String) : State
    }

    val dir: File get() = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "models").also { it.mkdirs() }
    fun fileOf(s: ModelSpec) = File(dir, s.fileName)

    /** llama.cpp 가 돌지 않을 때 대신 쓸, 이미 받아 둔 같은 모델의 LiteRT 파일. */
    fun installedCompat(s: ModelSpec = spec): ModelSpec? =
        ModelCatalog.compat(s)?.takeIf { _states.value[it.id] is State.Installed }

    private val _states = MutableStateFlow<Map<String, State>>(emptyMap())
    /** 모든 모델의 상태. */
    val states: StateFlow<Map<String, State>> = _states

    private val _selected = MutableStateFlow(ModelCatalog.lowGguf)
    val selected: StateFlow<ModelSpec> = _selected

    /** 선택된 모델의 상태. */
    val state: StateFlow<State> = combine(_states, _selected) { m, s -> m[s.id] ?: State.NotInstalled }
        .stateIn(scope, SharingStarted.Eagerly, State.NotInstalled)

    private val pollJobs = HashMap<String, Job>()

    val spec: ModelSpec get() = _selected.value
    val file: File get() = fileOf(spec)
    val isInstalled: Boolean get() = state.value is State.Installed

    init {
        removeRetiredModels()
        ModelCatalog.all.forEach { refresh(it) }
        refresh(ModelCatalog.decision)
        _selected.value = initialSelection()
        // 초안 모델이 생기기 전에 받아 둔 본 모델에도 초안을 붙인다.
        if (prefs.useMtp) ModelCatalog.all.forEach { if (_states.value[it.id] is State.Installed) fetchDraft(prefs.wifiOnly, it) }
    }

    /** 다 받아 둔 결정 모델 파일([ModelCatalog.decision]). 없거나 받는 중이면 null. */
    fun decisionFile(): File? = fileOf(ModelCatalog.decision).takeIf { _states.value[ModelCatalog.decision.id] is State.Installed }

    /** 다 받아 둔 초안 모델 파일. 없거나 받는 중이면 null. */
    fun draftFile(s: ModelSpec = spec): File? = s.draft?.let { d -> File(dir, d.fileName).takeIf { it.length() == d.bytes } }

    /** 초안 모델을 받는다. 이미 있거나 받는 중이면 아무것도 하지 않는다. 작은 파일이라 진행 상태는 따로 보이지 않는다(시스템 알림에만 나온다). */
    fun fetchDraft(wifiOnly: Boolean, s: ModelSpec = spec) {
        val d = s.draft ?: return
        if (draftFile(s) != null) return
        val key = draftKey(s)
        if (Downloads.query(ctx, prefs.getLong(key))?.running == true) return
        File(dir, d.fileName).delete()
        prefs.putLong(key, Downloads.enqueue(ctx, d.url, "models/${d.fileName}", ctx.localized().getString(R.string.ch_model_dl_title, s.name), wifiOnly))
    }

    private fun draftKey(s: ModelSpec) = "draft_dl_${s.id}"

    private fun deleteDraft(s: ModelSpec) {
        val d = s.draft ?: return
        Downloads.cancel(ctx, prefs.getLong(draftKey(s)))
        prefs.putLong(draftKey(s), -1L)
        File(dir, d.fileName).delete()
    }

    /** 목록에서 빠진 모델은 앱이 다시 쓸 수 없으니, 받는 중이던 것까지 치워 저장 공간을 돌려준다. */
    private fun removeRetiredModels() {
        for ((id, fileName) in ModelCatalog.removed) {
            val key = "model_dl_$id"
            prefs.getLong(key).takeIf { it >= 0 }?.let { Downloads.cancel(ctx, it) }
            prefs.putLong(key, -1L)
            dir.listFiles { f -> f.name.startsWith(fileName) }?.forEach { it.delete() }
        }
    }

    private fun initialSelection(): ModelSpec {
        ModelCatalog.byId(prefs.getString(KEY_SELECTED))?.let { return it }
        // 받아 둔 모델이 있으면 가장 성능이 좋은 것을 쓴다. 통신이 없는 곳에서 "설치 안 됨"으로 시작하지 않게 한다.
        ModelCatalog.best(ModelCatalog.all.filter { _states.value[it.id] is State.Installed })?.let { return it }
        return ModelCatalog.recommended(totalRamGb())
    }

    fun select(spec: ModelSpec) {
        prefs.putString(KEY_SELECTED, spec.id)
        _selected.value = spec
    }

    fun totalRamGb(): Double {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return mi.totalMem / 1_073_741_824.0
    }

    fun recommended(): ModelSpec = ModelCatalog.recommended(totalRamGb())

    fun freeStorageBytes(): Long = dir.usableSpace

    // 이전 버전(Gemma 단일 모델)의 키를 그대로 이어 쓴다.
    private fun dlKey(s: ModelSpec) = if (s.legacyKeys) "model_dl_id" else "model_dl_${s.id}"
    private fun okKey(s: ModelSpec) = if (s.legacyKeys) "model_ok_len" else "model_ok_${s.id}"
    private fun dlId(s: ModelSpec) = prefs.getLong(dlKey(s))
    private fun setDlId(s: ModelSpec, v: Long) = prefs.putLong(dlKey(s), v)
    private fun okLen(s: ModelSpec) = prefs.getLong(okKey(s))
    private fun setOkLen(s: ModelSpec, v: Long) = prefs.putLong(okKey(s), v)

    private fun set(s: ModelSpec, st: State) { _states.update { it + (s.id to st) } }

    fun refresh(s: ModelSpec = spec) {
        val file = fileOf(s)
        val p = Downloads.query(ctx, dlId(s))
        when {
            p != null && p.running -> { set(s, State.Downloading(p.done, p.total)); startPolling(s) }
            p != null && p.success && file.exists() -> markInstalled(s, checkSize = true)
            p != null && p.failed -> set(s, State.Failed(failMsg(p.reason)))
            file.exists() && file.length() == okLen(s) && file.length() > MIN_VALID -> set(s, State.Installed(file.length()))
            else -> set(s, State.NotInstalled)
        }
    }

    private fun failMsg(reason: Int) = ctx.localized().getString(R.string.ch_model_dl_failed, reason)

    /**
     * 내려받기·기기 간 전송이 끝난 파일이 이 모델의 크기와 맞는지. 카탈로그 크기는 일부가 어림값이라 2% 오차는 받아 주고,
     * 그보다 작으면 중간에 끊긴 파일, 훨씬 크면 다른 파일로 본다. 사용자가 직접 가져온 파일에는 쓰지 않는다(다른 양자화본일 수 있다).
     */
    private fun sizeMatches(s: ModelSpec, len: Long): Boolean = kotlin.math.abs(len - s.bytes) <= s.bytes / 50

    private fun markInstalled(s: ModelSpec, checkSize: Boolean = false) {
        val file = fileOf(s)
        if (checkSize && file.exists() && !sizeMatches(s, file.length())) {
            file.delete()
            setOkLen(s, -1L)
            setDlId(s, -1L)
            set(s, State.Failed(ctx.localized().getString(R.string.ch_model_corrupt)))
            return
        }
        setOkLen(s, file.length())
        setDlId(s, -1L)
        set(s, if (file.length() > MIN_VALID) State.Installed(file.length())
        else State.Failed(ctx.localized().getString(R.string.ch_model_corrupt)))
    }

    fun startDownload(wifiOnly: Boolean, s: ModelSpec = spec) {
        if (dir.usableSpace < s.bytes + 300_000_000L) {
            set(s, State.Failed(ctx.localized().getString(R.string.ch_model_no_space, s.sizeLabel)))
            return
        }
        fileOf(s).delete()
        setOkLen(s, -1L)
        setDlId(s, Downloads.enqueue(ctx, s.url, "models/${s.fileName}", ctx.localized().getString(R.string.ch_model_dl_title, s.name), wifiOnly))
        set(s, State.Downloading(0, s.bytes))
        startPolling(s)
        fetchDraft(wifiOnly, s)
    }

    fun cancelDownload(s: ModelSpec = spec) {
        Downloads.cancel(ctx, dlId(s))
        setDlId(s, -1L)
        pollJobs.remove(s.id)?.cancel()
        fileOf(s).delete()
        set(s, State.NotInstalled)
    }

    private fun startPolling(s: ModelSpec) {
        if (pollJobs[s.id]?.isActive == true) return
        pollJobs[s.id] = scope.launch {
            while (true) {
                val p = Downloads.query(ctx, dlId(s))
                when {
                    p == null -> { refresh(s); return@launch }
                    p.success -> { markInstalled(s, checkSize = true); return@launch }
                    p.failed -> { set(s, State.Failed(failMsg(p.reason))); return@launch }
                    else -> set(s, State.Downloading(p.done, if (p.total > 0) p.total else s.bytes))
                }
                delay(1000)
            }
        }
    }

    /** 이미 가지고 있는 모델 파일(PC에서 옮긴 .gguf / .litertlm 등)을 앱 저장소로 복사. */
    suspend fun importFrom(uri: Uri, s: ModelSpec = spec) = withContext(Dispatchers.IO) {
        try {
            val total = ctx.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
            if (total in 1 until MIN_VALID) {
                set(s, State.Failed(ctx.localized().getString(R.string.ch_model_too_small, total / 1_000_000)))
                return@withContext
            }
            val file = fileOf(s)
            val tmp = File(dir, "${s.fileName}.tmp")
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
                            set(s, State.Importing(copied, total))
                        }
                    }
                }
            }
            // 복사한 길이가 원본과 다르면 중간에 끊긴 것이다. 잘린 모델을 올리면 네이티브에서 죽을 수 있다.
            if (total > 0 && copied != total) {
                tmp.delete()
                error(ctx.localized().getString(R.string.ch_model_corrupt))
            }
            file.delete()
            if (!tmp.renameTo(file)) error(ctx.localized().getString(R.string.ch_model_move_failed))
            markInstalled(s)
        } catch (t: Throwable) {
            set(s, State.Failed(ctx.localized().getString(R.string.ch_model_import_failed, t.message ?: "")))
        }
    }

    /** 다른 기기로 보낼 수 있는, 설치가 끝난 모델 파일. */
    fun installedFiles(): List<Pair<ModelSpec, File>> =
        ModelCatalog.all.filter { _states.value[it.id] is State.Installed }.map { it to fileOf(it) }

    /** 다른 기기에서 받은 [part] 를 설치한다. 그사이 내려받기가 시작됐으면 그쪽 파일을 덮어쓰지 않는다. */
    fun installReceived(s: ModelSpec, part: File): Boolean {
        val st = _states.value[s.id]
        if (st is State.Downloading || st is State.Importing) return false
        if (part.length() <= MIN_VALID || !sizeMatches(s, part.length())) { part.delete(); return false }
        if (!part.renameTo(fileOf(s))) return false
        markInstalled(s)
        return true
    }

    fun delete(s: ModelSpec = spec) {
        pollJobs.remove(s.id)?.cancel()
        Downloads.cancel(ctx, dlId(s))
        setDlId(s, -1L)
        setOkLen(s, -1L)
        fileOf(s).delete()
        deleteDraft(s)
        set(s, State.NotInstalled)
    }
}
