package com.magicconch.survival.map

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

data class MapRegion(val id: String, val name: String, val sizeLabel: String, val approxBytes: Long, val url: String) {
    val fileName get() = url.substringAfterLast('/')
}

data class MapDownload(val done: Long, val total: Long, val failed: Boolean = false)

/**
 * Mapsforge 벡터 지도(.map) 관리. 지도는 OpenStreetMap 데이터(ⓒ OpenStreetMap contributors, ODbL)를
 * download.mapsforge.org 에서 받는다. 전 지도는 한 번 받으면 인터넷 없이 확대·이동·검색 가능한 벡터라 고해상도를 유지한다.
 */
class MapManager(private val ctx: Context, private val prefs: Prefs, private val scope: CoroutineScope) {

    companion object {
        private const val BASE = "https://download.mapsforge.org/maps/v5/asia"
        val catalog = listOf(
            MapRegion("kr", "대한민국 전체", "약 260MB", 262_000_000L, "$BASE/south-korea.map"),
            MapRegion("jp", "일본 전체", "약 1.6GB", 1_600_000_000L, "$BASE/japan.map"),
            MapRegion("tw", "대만", "약 240MB", 243_000_000L, "$BASE/taiwan.map"),
            MapRegion("ph", "필리핀", "약 560MB", 563_000_000L, "$BASE/philippines.map"),
            MapRegion("vn", "베트남", "약 280MB", 278_000_000L, "$BASE/vietnam.map"),
            MapRegion("th", "태국", "약 300MB", 299_000_000L, "$BASE/thailand.map"),
        )
        private const val MAGIC = "mapsforge binary OSM"
    }

    val dir: File get() = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "maps").also { it.mkdirs() }

    private val _installed = MutableStateFlow<List<File>>(emptyList())
    val installed: StateFlow<List<File>> = _installed
    private val _downloads = MutableStateFlow<Map<String, MapDownload>>(emptyMap())
    val downloads: StateFlow<Map<String, MapDownload>> = _downloads
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message
    private var poll: Job? = null

    init { refresh() }

    private fun key(r: MapRegion) = "mapdl_${r.id}"

    fun refresh() {
        val running = HashMap<String, MapDownload>()
        val runningFiles = HashSet<String>()
        for (r in catalog) {
            val id = prefs.getLong(key(r))
            val p = Downloads.query(ctx, id)
            when {
                p == null -> if (id >= 0) prefs.putLong(key(r), -1L)
                p.running -> { running[r.id] = MapDownload(p.done, if (p.total > 0) p.total else r.approxBytes); runningFiles += r.fileName }
                p.success -> prefs.putLong(key(r), -1L)
                p.failed -> { running[r.id] = MapDownload(0, r.approxBytes, failed = true); prefs.putLong(key(r), -1L) }
            }
        }
        _downloads.value = running
        _installed.value = (dir.listFiles { f -> f.extension == "map" }?.toList() ?: emptyList())
            .filter { it.name !in runningFiles && isValid(it) }
            .sortedBy { it.name }
        if (running.values.any { !it.failed }) startPolling()
    }

    private fun startPolling() {
        if (poll?.isActive == true) return
        poll = scope.launch {
            while (true) {
                refresh()
                if (_downloads.value.values.none { !it.failed }) break
                delay(1000)
            }
        }
    }

    fun download(r: MapRegion, wifiOnly: Boolean) {
        if (dir.usableSpace < r.approxBytes * 12 / 10) {
            _message.value = "저장 공간이 부족합니다 (${r.name})"
            return
        }
        File(dir, r.fileName).delete()
        prefs.putLong(key(r), Downloads.enqueue(ctx, r.url, "maps/${r.fileName}", "지도: ${r.name}", wifiOnly))
        refresh()
    }

    fun cancel(r: MapRegion) {
        Downloads.cancel(ctx, prefs.getLong(key(r)))
        prefs.putLong(key(r), -1L)
        File(dir, r.fileName).delete()
        refresh()
    }

    fun delete(f: File) {
        f.delete()
        refresh()
    }

    /** 저장소(SAF)에서 .map 파일을 가져온다. 헤더를 검사해 지도 파일이 아니면 거부. */
    suspend fun import(uri: Uri, displayName: String) = withContext(Dispatchers.IO) {
        try {
            val name = displayName.substringAfterLast('/').let { if (it.endsWith(".map")) it else "$it.map" }
            val tmp = File(dir, "$name.tmp")
            ctx.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { o -> i.copyTo(o, 1 shl 20) } }
            if (!isValid(tmp)) { tmp.delete(); _message.value = "Mapsforge .map 파일이 아닙니다"; return@withContext }
            val dst = File(dir, name)
            dst.delete()
            tmp.renameTo(dst)
            _message.value = "가져오기 완료: $name"
        } catch (t: Throwable) {
            _message.value = "가져오기 실패: ${t.message}"
        }
        refresh()
    }

    fun consumeMessage() { _message.value = null }

    private fun isValid(f: File): Boolean = runCatching {
        f.inputStream().use { s ->
            val b = ByteArray(MAGIC.length)
            s.read(b) == MAGIC.length && String(b, Charsets.US_ASCII) == MAGIC
        }
    }.getOrDefault(false)
}
