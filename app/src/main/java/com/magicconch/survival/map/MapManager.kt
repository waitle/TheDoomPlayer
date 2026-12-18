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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.magicconch.survival.R
import com.magicconch.survival.i18n.AppLocale
import java.io.File
import java.util.Locale

data class MapRegion(
    val id: String, val group: MapGroup, val path: String, val isos: List<String>, val sub: String,
    val approxBytes: Long, val fallback: String,
) {
    val url get() = "${MapManager.BASE}/$path"
    val fileName get() = path.substringAfterLast('/')
    /** 고도 묶음과 짝을 짓는 이름(확장자를 뺀 파일 이름). */
    val stem get() = fileName.removeSuffix("." + MapManager.EXT)
    /** 이 지역의 고도 묶음. 지도와 경로가 같고 확장자만 다르다. */
    val demUrl get() = "${MapManager.DEM_BASE}/${path.removeSuffix("." + MapManager.EXT)}.hgt.zip"
    val unstable get() = isos.any { it in MAP_UNSTABLE }

    /** 기기(또는 앱) 언어로 된 국가명. 국가명을 모르는 지역은 영어 이름을 쓴다. */
    fun label(locale: Locale): String {
        val names = isos.mapNotNull { iso -> Locale("", iso).getDisplayCountry(locale).takeIf { it.isNotBlank() && it != iso } }
        val base = names.joinToString(" · ").ifEmpty { fallback }
        return if (sub.isNotBlank() && names.isNotEmpty()) "$base – $sub" else base
    }

    val sizeLabel: String get() = (if (approxBytes >= 1_000_000_000) "≈ %.1f GB".format(approxBytes / 1e9) else "≈ %d MB".format(maxOf(1L, approxBytes / 1_000_000)))
}

data class MapDownload(val done: Long, val total: Long, val failed: Boolean = false)

/** 서버의 지도([map])·고도([dem]) 파일이 내려받아 둔 것보다 새로운지 확인한 결과. [remoteSize] 는 새로 받을 크기. */
data class MapUpdate(val available: Boolean, val remoteSize: Long, val map: Boolean = available, val dem: Boolean = false)

/** 서버 목록(/api/v2/catalog)의 파일 하나. [at] 은 서버가 그 파일을 올린 때(없으면 파일이 만들어진 때). */
internal class RemoteFile(val installed: Boolean, val size: Long, val at: Long)

/** 서버 목록의 한 지역: 지도와 그 지역의 고도 묶음(없을 수 있다). */
internal class RemoteRegion(val map: RemoteFile, val dem: RemoteFile?)

internal object MapCatalogApi {
    /** /api/v2/catalog 응답을 지도 경로(asia/south-korea.pmtiles)별로 읽는다. */
    fun parse(json: String): Map<String, RemoteRegion> {
        fun time(o: org.json.JSONObject, k: String): Long? =
            runCatching { java.time.OffsetDateTime.parse(o.getString(k)).toInstant().toEpochMilli() }.getOrNull()
        // 받은 때와 견줄 것은 서버에 올라온 때다. 만들어진 때(mtime)는 올리기 전이라, 그사이에 받은 기기가 새 버전을 놓친다.
        fun file(o: org.json.JSONObject) = RemoteFile(
            o.optBoolean("installed"), o.optLong("size"), time(o, "installed_at") ?: time(o, "mtime") ?: 0L,
        )
        val rows = org.json.JSONObject(json).getJSONArray("maps")
        val out = HashMap<String, RemoteRegion>()
        for (i in 0 until rows.length()) {
            val o = rows.getJSONObject(i)
            out[o.getString("path")] = RemoteRegion(file(o), o.optJSONObject("dem")?.let { file(it) })
        }
        return out
    }

    /**
     * 받아 둔 것([localMap], [localDem] 은 받은 때. 고도가 없으면 [localDem] 은 null)보다 서버 것이 새로운지.
     * [wantDem] 은 고도가 없을 때 새로 받을지(음영기복을 켜 둔 경우).
     */
    fun compare(remote: RemoteRegion, localMap: Long, localDem: Long?, wantDem: Boolean): MapUpdate {
        val map = remote.map.installed && remote.map.at > localMap + SLACK
        val d = remote.dem
        val dem = d != null && d.installed && (if (localDem == null) wantDem else d.at > localDem + SLACK)
        return MapUpdate(map || dem, (if (map) remote.map.size else 0L) + (if (dem) d!!.size else 0L), map, dem)
    }

    private const val SLACK = 60_000L
}

/**
 * 오프라인 벡터 지도(.pmtiles, OpenMapTiles 스키마) 관리. 지도는 OpenStreetMap 데이터(ⓒ OpenStreetMap contributors, ODbL)를
 * doomplayer.devset.uk 미러에서 받는다. 지역마다 고도 묶음(.hgt.zip)도 같이 받아 음영기복 타일로 바꿔 둔다. 전 지도는 한 번 받으면 인터넷 없이 확대·이동·검색 가능한 벡터라 고해상도를 유지한다.
 */
class MapManager(private val ctx: Context, private val prefs: Prefs, private val scope: CoroutineScope) {

    companion object {
        const val HOST = "https://doomplayer.devset.uk"
        const val BASE = "$HOST/maps/v6"
        const val DEM_BASE = "$HOST/dem/v1"
        const val CATALOG = "$HOST/api/v2/catalog"
        val catalog: List<MapRegion> = MAP_CATALOG.map { e ->
            MapRegion(e.id, e.group, e.path, e.isos.split(',').filter { it.isNotBlank() }, e.sub, e.bytes, e.fallback)
        }
        const val EXT = "pmtiles"
    }

    val dir: File get() = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "maps").also { it.mkdirs() }

    private val _installed = MutableStateFlow<List<File>>(emptyList())
    val installed: StateFlow<List<File>> = _installed
    private val _mapVersion = MutableStateFlow(0)
    internal val mapVersion: StateFlow<Int> = _mapVersion
    private val _downloads = MutableStateFlow<Map<String, MapDownload>>(emptyMap())
    val downloads: StateFlow<Map<String, MapDownload>> = _downloads
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message
    private val _updates = MutableStateFlow<Map<String, MapUpdate>>(emptyMap())
    /** [checkUpdates] 결과. 키는 지역 id. */
    val updates: StateFlow<Map<String, MapUpdate>> = _updates
    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking
    private var poll: Job? = null

    /** 지역별로 받은 고도 파일. 지도를 받을 때 같이 받아 바로 타일로 바꿔 둔다. */
    val hills = HillsStore(ctx)
    private val _hillsVersion = MutableStateFlow(0)
    /** 고도 파일이나 그 타일이 바뀔 때마다 올라간다. */
    val hillsVersion: StateFlow<Int> = _hillsVersion
    private val installing = HashSet<String>()
    private val _hillsExtracting = MutableStateFlow(false)
    /** 받은 고도 묶음의 압축을 푸는 중인지. 다 풀면 [HillsTilesCache.busy] 로 타일 적용이 이어진다. */
    val hillsExtracting: StateFlow<Boolean> = _hillsExtracting
    private val _demDownloads = MutableStateFlow<Map<String, MapDownload>>(emptyMap())
    /** 받고 있는 고도 묶음. 키는 지역 id. 설정의 지도 음영 데이터 화면이 지역별 진행을 보인다. */
    val demDownloads: StateFlow<Map<String, MapDownload>> = _demDownloads

    init {
        migrate()
        // 풀기 전에 앱이 꺼졌던 묶음과, 바꾸다 만 타일을 이어서 처리한다.
        for (r in catalog) if (prefs.getLong(demKey(r)) < 0 && hills.pack(r.stem).exists()) installDem(r)
        convertHills()
        refresh()
    }

    private fun str(id: Int, vararg a: Any): String = AppLocale.wrap(ctx, prefs.language).getString(id, *a)
    private fun nm(r: MapRegion): String = r.label(AppLocale.effectiveLocale(prefs.language))

    private fun key(r: MapRegion) = "mapdl_${r.id}"
    private fun upKey(r: MapRegion) = "mapup_${r.id}"
    private fun demKey(r: MapRegion) = "demdl_${r.id}"
    private fun tmpName(r: MapRegion) = r.fileName + ".new"

    /**
     * 예전 형식(.map) 지도는 더 쓸 수 없으므로 지우고, 같은 지역의 새 지도와 고도를 다시 받는다.
     * 받는 방식(Wi-Fi 전용)은 설정을 따른다.
     */
    private fun migrate() {
        val old = dir.listFiles { f -> f.isFile && f.extension == "map" }?.toList().orEmpty()
        var count = 0
        for (f in old) {
            val r = catalog.firstOrNull { it.stem == f.nameWithoutExtension } ?: continue
            f.delete()
            if (File(dir, r.fileName).exists() || prefs.getLong(key(r)) >= 0) continue
            prefs.putLong(key(r), Downloads.enqueue(ctx, r.url, "maps/${r.fileName}", str(R.string.dl_map_title, nm(r)), prefs.wifiOnly))
            enqueueDem(r, prefs.wifiOnly)
            count++
        }
        if (count > 0) _message.value = str(R.string.mm_refetch, count)
    }

    private fun enqueueDem(r: MapRegion, wifiOnly: Boolean) {
        Downloads.cancel(ctx, prefs.getLong(demKey(r)))
        hills.pack(r.stem).delete()
        prefs.putLong(demKey(r), Downloads.enqueue(ctx, r.demUrl, "dem/${hills.pack(r.stem).name}", str(R.string.dl_map_title, nm(r)), wifiOnly))
    }

    /** 받은 고도 묶음을 풀고 곧바로 타일로 바꾼다(지도를 열 때 기다리지 않도록). */
    private fun installDem(r: MapRegion) {
        synchronized(installing) { if (!installing.add(r.id)) return; _hillsExtracting.value = true }
        scope.launch(Dispatchers.IO) {
            try {
                if (hills.install(r.stem, hills.pack(r.stem)) > 0) {
                    _updates.value[r.id]?.let { u -> _updates.value = _updates.value + (r.id to u.copy(available = u.map, dem = false)) }
                    convertHills()
                }
            } finally {
                synchronized(installing) { installing.remove(r.id); _hillsExtracting.value = installing.isNotEmpty() }
            }
        }
    }

    private fun convertHills() {
        HillsTilesCache.convert(hills.dir) { _hillsVersion.update { it + 1 } }
        _hillsVersion.update { it + 1 }
    }

    /** 받아 둔 고도를 모두 지운다. */
    fun clearHills() {
        for (r in catalog) { Downloads.cancel(ctx, prefs.getLong(demKey(r))); prefs.putLong(demKey(r), -1L) }
        // 파일 수천 개를 지우고, 묶음을 푸는 중이면 끝나기를 기다리므로 화면 스레드에서 하지 않는다.
        scope.launch(Dispatchers.IO) {
            for (r in catalog) hills.pack(r.stem).delete()
            hills.clear()
            convertHills()
        }
    }

    /** 설치된 지도 [r] 의 고도만 (다시) 받는다. 지도 파일은 건드리지 않는다. */
    fun downloadDem(r: MapRegion, wifiOnly: Boolean) {
        enqueueDem(r, wifiOnly)
        refresh()
    }

    /** 받고 있던 [r] 의 고도 묶음을 그만 받는다. */
    fun cancelDem(r: MapRegion) {
        Downloads.cancel(ctx, prefs.getLong(demKey(r)))
        prefs.putLong(demKey(r), -1L)
        hills.pack(r.stem).delete()
        refresh()
    }

    /** [r] 의 고도를 지운다(이웃 지역과 같이 쓰는 칸은 남는다). 지도 파일은 남긴다. */
    fun removeDem(r: MapRegion) {
        Downloads.cancel(ctx, prefs.getLong(demKey(r)))
        prefs.putLong(demKey(r), -1L)
        scope.launch(Dispatchers.IO) { hills.remove(r.stem); convertHills() }
        refresh()
    }

    fun refresh() {
        val running = HashMap<String, MapDownload>()
        val demRunning = HashMap<String, MapDownload>()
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
            // 업데이트는 옆 파일(.new)로 받다가 끝나면 바꿔치기한다. 실패해도 기존 지도는 그대로 남는다.
            val upId = prefs.getLong(upKey(r))
            val up = Downloads.query(ctx, upId)
            when {
                up == null -> if (upId >= 0) { prefs.putLong(upKey(r), -1L); File(dir, tmpName(r)).delete() }
                up.running -> running[r.id] = MapDownload(up.done, if (up.total > 0) up.total else r.approxBytes)
                up.success -> { prefs.putLong(upKey(r), -1L); finishUpdate(r) }
                up.failed -> {
                    running[r.id] = MapDownload(0, r.approxBytes, failed = true)
                    prefs.putLong(upKey(r), -1L); File(dir, tmpName(r)).delete()
                    _message.value = str(R.string.mm_update_failed, nm(r))
                }
            }
            // 고도 묶음은 지도와 같이 받는다. 진행은 지도와 합쳐 보이고, 다 받으면 풀어서 타일로 바꾼다.
            val demId = prefs.getLong(demKey(r))
            val dem = Downloads.query(ctx, demId)
            when {
                dem == null -> if (demId >= 0) prefs.putLong(demKey(r), -1L)
                dem.running -> {
                    val cur = running[r.id]
                    val total = maxOf(dem.total, 0L)
                    demRunning[r.id] = MapDownload(dem.done, total)
                    // 지도를 받는 중일 때만 지도 줄의 진행에 합친다. 고도만 따로 받는 중이면 지도 줄은 설치됨 그대로 둔다.
                    if (cur != null && !cur.failed) running[r.id] = MapDownload(cur.done + dem.done, cur.total + total)
                }
                dem.success -> { prefs.putLong(demKey(r), -1L); installDem(r) }
                // 고도는 없어도 지도는 쓸 수 있으므로 조용히 넘어간다(서버에 그 지역 고도가 없을 수 있다).
                dem.failed -> { prefs.putLong(demKey(r), -1L); hills.pack(r.stem).delete() }
            }
        }
        _downloads.value = running
        _demDownloads.value = demRunning
        _installed.value = (dir.listFiles { f -> f.extension == EXT }?.toList() ?: emptyList())
            .filter { it.name !in runningFiles && isValid(it) }
            .sortedBy { it.name }
        if (running.values.any { !it.failed } || demRunning.isNotEmpty()) startPolling()
    }

    private fun startPolling() {
        if (poll?.isActive == true) return
        poll = scope.launch {
            while (true) {
                refresh()
                if (_downloads.value.values.none { !it.failed } && _demDownloads.value.isEmpty()) break
                delay(1000)
            }
        }
    }

    fun download(r: MapRegion, wifiOnly: Boolean) {
        if (dir.usableSpace < r.approxBytes * 12 / 10) {
            _message.value = str(R.string.mm_no_space, nm(r))
            return
        }
        File(dir, r.fileName).delete()
        prefs.putLong(key(r), Downloads.enqueue(ctx, r.url, "maps/${r.fileName}", str(R.string.dl_map_title, nm(r)), wifiOnly))
        enqueueDem(r, wifiOnly)
        refresh()
    }

    fun cancel(r: MapRegion) {
        Downloads.cancel(ctx, prefs.getLong(demKey(r)))
        prefs.putLong(demKey(r), -1L)
        hills.pack(r.stem).delete()
        if (prefs.getLong(upKey(r)) >= 0) {
            // 업데이트 취소: 새로 받던 파일만 지우고 기존 지도는 남긴다.
            Downloads.cancel(ctx, prefs.getLong(upKey(r)))
            prefs.putLong(upKey(r), -1L)
            File(dir, tmpName(r)).delete()
        } else {
            Downloads.cancel(ctx, prefs.getLong(key(r)))
            prefs.putLong(key(r), -1L)
            File(dir, r.fileName).delete()
        }
        refresh()
    }

    private fun finishUpdate(r: MapRegion) {
        val tmp = File(dir, tmpName(r))
        if (isValid(tmp)) {
            val dst = File(dir, r.fileName)
            val bak = File(dir, r.fileName + ".bak")
            bak.delete()
            if (dst.exists()) dst.renameTo(bak)
            if (tmp.renameTo(dst)) {
                bak.delete()
                _mapVersion.update { it + 1 }
                _message.value = str(R.string.mm_updated, nm(r))
            } else { bak.renameTo(dst); tmp.delete(); _message.value = str(R.string.mm_apply_failed, nm(r)) }
        } else {
            tmp.delete(); _message.value = str(R.string.mm_bad_file, nm(r))
        }
        _updates.value = _updates.value - r.id
    }

    private val _onServer = MutableStateFlow<Set<String>?>(null)
    /** 서버에 실제로 올라와 있는 지역 id. 서버 목록을 아직 못 읽었으면 null(이때는 모두 받을 수 있는 것으로 본다). */
    val onServer: StateFlow<Set<String>?> = _onServer

    private fun fetchRemote(): Map<String, RemoteRegion>? = try {
        val c = java.net.URL(CATALOG).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 10_000
        try {
            if (c.responseCode in 200..299) MapCatalogApi.parse(c.inputStream.bufferedReader().use { it.readText() }) else null
        } finally { c.disconnect() }
    } catch (_: Throwable) { null }?.also { remote ->
        _onServer.value = catalog.filter { remote[it.path]?.map?.installed == true }.map { it.id }.toSet()
    }

    /** 어느 지역이 서버에 올라와 있는지 읽어 둔다. 지도 목록을 열 때 부른다. 실패하면 조용히 넘어간다. */
    suspend fun loadAvailability() = withContext(Dispatchers.IO) { if (_onServer.value == null) fetchRemote() }

    /** 설치된 지도와 고도의 새 버전이 서버에 있는지 확인한다(서버 목록 한 번만 읽는다). */
    suspend fun checkUpdates() = withContext(Dispatchers.IO) {
        _checking.value = true
        try {
            val have = catalog.filter { File(dir, it.fileName).exists() }
            val remote = if (have.isEmpty()) null else fetchRemote()
            val out = HashMap<String, MapUpdate>()
            if (remote != null) {
                val wantDem = MapDisplay.load(prefs).hills
                for (r in have) {
                    val row = remote[r.path] ?: continue
                    val demBusy = prefs.getLong(demKey(r)) >= 0
                    val localDem = if (hills.has(r.stem)) hills.installedAt(r.stem) else null
                    val u = MapCatalogApi.compare(row, File(dir, r.fileName).lastModified(), localDem, wantDem && !demBusy)
                    out[r.id] = if (demBusy && u.dem) u.copy(available = u.map, dem = false) else u
                }
            }
            _updates.value = out
            _message.value = when {
                have.isEmpty() -> str(R.string.mm_none_installed)
                remote == null -> str(R.string.mm_offline)
                out.values.any { it.available } -> str(R.string.mm_has_new)
                else -> str(R.string.mm_all_latest)
            }
        } finally { _checking.value = false }
    }

    /** 설치된 지도(와 고도)를 새로 받아 교체한다. 받는 동안 기존 지도를 계속 쓸 수 있다. */
    fun update(r: MapRegion, wifiOnly: Boolean) {
        if (!File(dir, r.fileName).exists()) { download(r, wifiOnly); return }
        val u = _updates.value[r.id]
        val need = (u?.remoteSize?.takeIf { it > 0 } ?: r.approxBytes) * 12 / 10
        if (dir.usableSpace < need) {
            _message.value = str(R.string.mm_no_space_update, nm(r))
            return
        }
        if (u == null || u.map) {
            File(dir, tmpName(r)).delete()
            prefs.putLong(upKey(r), Downloads.enqueue(ctx, r.url, "maps/${tmpName(r)}", str(R.string.dl_map_update_title, nm(r)), wifiOnly))
        }
        if (u == null || u.dem) enqueueDem(r, wifiOnly)
        if (u != null && !u.map) _updates.value = _updates.value + (r.id to u.copy(available = false, dem = false))
        refresh()
    }

    fun delete(f: File) {
        f.delete()
        // 그 지역의 고도도 같이 지운다(이웃 지역과 같이 쓰는 칸은 남는다).
        catalog.firstOrNull { it.fileName == f.name }?.let { r ->
            Downloads.cancel(ctx, prefs.getLong(demKey(r)))
            prefs.putLong(demKey(r), -1L)
            scope.launch(Dispatchers.IO) { hills.remove(r.stem); convertHills() }
        }
        refresh()
    }

    /** 저장소(SAF)에서 .pmtiles 파일을 가져온다. 헤더를 검사해 지도 파일이 아니면 거부. */
    suspend fun import(uri: Uri, displayName: String) = withContext(Dispatchers.IO) {
        try {
            val name = displayName.substringAfterLast('/').let { if (it.endsWith(".$EXT")) it else "$it.$EXT" }
            val tmp = File(dir, "$name.tmp")
            ctx.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { o -> i.copyTo(o, 1 shl 20) } }
            if (!isValid(tmp)) { tmp.delete(); _message.value = str(R.string.mm_not_map); return@withContext }
            val dst = File(dir, name)
            dst.delete()
            tmp.renameTo(dst)
            _message.value = str(R.string.mm_import_ok, name)
        } catch (t: Throwable) {
            _message.value = str(R.string.mm_import_fail, t.message.orEmpty())
        }
        refresh()
    }

    /** 이 이름의 지도를 지금 내려받고 있는지. */
    fun isBusy(fileName: String): Boolean =
        catalog.any { it.fileName == fileName && _downloads.value[it.id]?.failed == false }

    /** 다른 기기에서 받은 [part] 를 설치한다. 지도 파일이 아니면 지운다. 쓰던 같은 이름의 지도는 교체된다. */
    fun installReceived(fileName: String, part: File, replaceExisting: Boolean = true): Boolean {
        if (isBusy(fileName)) return false
        if (!isValid(part)) { part.delete(); return false }
        val destination = File(dir, fileName)
        val ok = if (replaceExisting) part.renameTo(destination) else runCatching {
            java.nio.file.Files.move(part.toPath(), destination.toPath())
        }.isSuccess
        refresh()
        return ok
    }

    /**
     * 다른 기기에서 받은 고도 칸을 지도 [fileName] 의 지역에 두고 타일로 바꾼다. [names] 는 그 지역의 칸 전부,
     * [parts] 는 이번에 받은 파일. 파일을 옮기므로 화면 스레드에서 부르지 않는다.
     */
    fun installReceivedHills(fileName: String, names: List<String>, parts: Map<String, File>, stamp: Long): Boolean {
        val stem = fileName.removeSuffix(".$EXT")
        // 같은 지역의 고도를 서버에서 받는 중이면 그만둔다(나중에 끝나 받은 것을 덮어쓰지 않게).
        catalog.firstOrNull { it.stem == stem }?.let { r ->
            Downloads.cancel(ctx, prefs.getLong(demKey(r))); prefs.putLong(demKey(r), -1L); hills.pack(stem).delete()
        }
        val ok = hills.adopt(stem, names, parts, stamp)
        if (ok) convertHills()
        return ok
    }

    fun consumeMessage() { _message.value = null }

    private fun isValid(f: File): Boolean = PmTiles.isVectorMap(f)
}
