package com.magicconch.survival.map

import android.content.Context; import android.net.Uri; import com.magicconch.survival.data.*; import kotlinx.coroutines.*; import kotlinx.coroutines.flow.*; import java.io.File

data class MapRegion(val id: String, val name: String, val sizeLabel: String, val approxBytes: Long, val url: String) {
    val fileName get() = url.substringAfterLast('/')
}
data class MapDownload(val done: Long, val total: Long, val failed: Boolean)

class MapManager(private val ctx: Context, private val prefs: Prefs, private val scope: CoroutineScope) {
    companion object {
        private const val BASE = "https://download.mapsforge.org/maps/v5/asia"
        private const val MAGIC = "mapsforge binary OSM"
        val catalog = listOf(
            MapRegion("kr", "대한민국 전체", "약 260MB", 262_000_000L, "$BASE/south-korea.map"),
            MapRegion("jp", "일본 전체", "약 1.6GB", 1_600_000_000L, "$BASE/japan.map"),
            MapRegion("tw", "대만", "약 240MB", 243_000_000L, "$BASE/taiwan.map"),
            MapRegion("ph", "필리핀", "약 560MB", 563_000_000L, "$BASE/philippines.map"),
            MapRegion("vn", "베트남", "약 280MB", 278_000_000L, "$BASE/vietnam.map"),
            MapRegion("th", "태국", "약 300MB", 299_000_000L, "$BASE/thailand.map"),
        )
    }
    private val dir get() = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "maps").also { it.mkdirs() }
    private val _installed = MutableStateFlow<List<File>>(emptyList())
    val installed: StateFlow<List<File>> = _installed
    private val _downloads = MutableStateFlow<Map<String, MapDownload>>(emptyMap())
    val downloads: StateFlow<Map<String, MapDownload>> = _downloads
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message
    private var poll: Job? = null
    init { refresh() }
    private fun key(r: MapRegion) = "mapdl_${r.id}"

    /** 다운로드·설치 상태를 다시 읽는다. 받는 중인 지역이 있으면 폴링을 이어 가고 true. */
    private fun refresh(): Boolean {
        val dl = HashMap<String, MapDownload>()
        for (r in catalog) {
            val id = prefs.getLong(key(r))
            val p = Downloads.query(ctx, id)
            if (p?.running == true) dl[r.id] = MapDownload(p.done, if (p.total > 0) p.total else r.approxBytes, false)
            else if (id >= 0) { if (p?.failed == true) dl[r.id] = MapDownload(0, r.approxBytes, true); prefs.putLong(key(r), -1L) }
        }
        _downloads.value = dl
        val busy = catalog.filter { dl[it.id]?.failed == false }.map { it.fileName }
        _installed.value = (dir.listFiles { f -> f.extension == "map" } ?: emptyArray()).filter { it.name !in busy && isValid(it) }.sortedBy { it.name }
        if (busy.isNotEmpty()) poll = Downloads.watch(scope, poll, ::refresh)
        return busy.isNotEmpty()
    }

    fun download(r: MapRegion, wifiOnly: Boolean) {
        if (dir.usableSpace < r.approxBytes * 12 / 10) return run { _message.value = "저장 공간이 부족합니다 (${r.name})" }
        File(dir, r.fileName).delete()
        prefs.putLong(key(r), Downloads.enqueue(ctx, r.url, "maps/${r.fileName}", "지도: ${r.name}", wifiOnly))
        refresh()
    }
    fun cancel(r: MapRegion) { Downloads.cancel(ctx, prefs.getLong(key(r))); prefs.putLong(key(r), -1L); delete(File(dir, r.fileName)) }
    fun delete(f: File) { f.delete(); refresh() }
    fun consumeMessage() { _message.value = null }

    suspend fun import(uri: Uri, displayName: String) = withContext(Dispatchers.IO) {
        _message.value = runCatching {
            val name = displayName.substringAfterLast('/').let { if (it.endsWith(".map")) it else "$it.map" }
            val tmp = File(dir, "$name.tmp")
            ctx.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it, 1 shl 20) } }
            if (!isValid(tmp)) { tmp.delete(); "Mapsforge .map 파일이 아닙니다" } else { File(dir, name).delete(); tmp.renameTo(File(dir, name)); "가져오기 완료: $name" }
        }.getOrElse { "가져오기 실패: ${it.message}" }
        refresh()
    }

    private fun isValid(f: File) = runCatching { f.inputStream().use { s -> ByteArray(MAGIC.length).let { s.read(it) == it.size && String(it, Charsets.US_ASCII) == MAGIC } } }.getOrDefault(false)
}
