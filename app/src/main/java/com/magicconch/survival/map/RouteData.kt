package com.magicconch.survival.map

import android.content.Context
import com.magicconch.survival.R
import com.magicconch.survival.data.Downloads
import com.magicconch.survival.data.Prefs
import com.magicconch.survival.i18n.AppLocale
import com.magicconch.survival.transfer.RoutingSegment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/** 지도 형식. [BASIC] 은 보기·검색만, [ROUTABLE] 은 받은 지도마다 길찾기 데이터를 더 받는다. */
enum class MapFormat { BASIC, ROUTABLE }

/** 한 지도의 길찾기 데이터 상태. [tiles] 는 필요한 칸, [have] 는 받은 칸, [done]/[total] 은 받는 중인 바이트. */
data class RouteCoverage(val tiles: List<String>, val have: Int, val bytes: Long, val done: Long = 0L, val total: Long = 0L, val failed: Boolean = false) {
    val complete get() = tiles.isNotEmpty() && have == tiles.size
    val downloading get() = total > 0L
}

/**
 * 길찾기 데이터(BRouter segments4 .rd5, OpenStreetMap ⓒ contributors, ODbL)를 받고 지운다.
 * 형식이 길찾기 지도이면 받은 지도(.pmtiles)의 범위에 걸치는 5도 칸을 같이 받는다. 칸은 이웃 지도와 나눠 쓴다.
 * 받는 동안은 .part 로 두고 다 받은 뒤 이름을 바꿔, 길찾기가 반쯤 받은 파일을 읽지 않게 한다.
 */
class RouteData(private val ctx: Context, private val prefs: Prefs, private val scope: CoroutineScope, private val maps: MapManager) {

    companion object {
        const val SEGMENTS_BASE = "https://brouter.de/brouter/segments4"
        private const val FORMAT_KEY = "map_format"
        private const val PROFILE_VERSION_KEY = "brouter_profiles_v"
        /** assets/brouter 의 프로필을 바꾸면 올린다. 기기의 복사본을 새로 쓴다. */
        private const val PROFILE_VERSION = 1
        private val PROFILE_FILES = listOf("lookups.dat") + TravelMode.entries.map { it.profile + ".brf" }
        private const val CACHED_ROUTES = 6
        private const val MAX_CACHED_POINTS = 10_000
    }

    val segmentDir: File get() = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "routing/segments4").also { it.mkdirs() }
    internal val transferDir: File get() = File(segmentDir.parentFile, "transfer").also { it.mkdirs() }
    private val profileDir: File get() = File(ctx.filesDir, "brouter/profiles2")

    private val _format = MutableStateFlow(readFormat())
    val format: StateFlow<MapFormat> = _format

    private val _coverage = MutableStateFlow<Map<String, RouteCoverage>>(emptyMap())
    /** 받은 지도 파일 이름별 길찾기 데이터 상태. */
    val coverage: StateFlow<Map<String, RouteCoverage>> = _coverage

    private val _version = MutableStateFlow(0)
    /** 칸을 새로 받거나 지울 때마다 올라간다. 길찾기 결과를 다시 계산할 때 쓴다. */
    val version: StateFlow<Int> = _version

    private var poll: Job? = null
    /** 이번 실행에서 받기에 실패한 칸. */
    private val failed = java.util.Collections.synchronizedSet(HashSet<String>())

    init {
        scope.launch { maps.installed.collect { refresh() } }
    }

    private fun readFormat() = if (prefs.getString(FORMAT_KEY) == MapFormat.ROUTABLE.name) MapFormat.ROUTABLE else MapFormat.BASIC

    private fun key(tile: String) = "rd5dl_$tile"
    private fun file(tile: String) = File(segmentDir, "$tile.${RouteSegments.EXT}")
    private fun part(tile: String) = File(segmentDir, "$tile.${RouteSegments.EXT}.part")

    /** 지도 파일이 덮는 칸. 지도 헤더의 범위를 읽는다. */
    fun tilesOf(map: File): List<String> {
        val h = PmTiles.header(map) ?: return emptyList()
        return RouteSegments.tilesFor(h.minLat, h.minLon, h.maxLat, h.maxLon)
    }

    internal fun segmentsForTransfer(map: File): List<File> = tilesOf(map).map(::file).filter(File::isFile)

    internal fun hasSegment(name: String): Boolean = RoutingSegment.validName(name) && File(segmentDir, name).isFile

    internal suspend fun receiveSegment(mapName: String, name: String, staged: File): Boolean {
        val request = currentCoroutineContext()
        if (!RoutingSegment.validName(name)) return false
        val tile = name.substringBeforeLast('.')
        val lookupVersion = ctx.assets.open("brouter/lookups.dat").bufferedReader().useLines { lines ->
            lines.firstOrNull { it.startsWith("---lookupversion:") }?.substringAfter(':')?.trim()?.toIntOrNull()
        } ?: return false
        if (!RoutingSegment.validFile(staged, lookupVersion)) { staged.delete(); return false }
        return synchronized(this) {
            request.ensureActive()
            val map = maps.installed.value.firstOrNull { it.name == mapName }
            if (map == null || tile !in tilesOf(map)) return@synchronized false
            val destination = file(tile)
            if (destination.isFile) { staged.delete(); return@synchronized true }
            if (!runCatching { java.nio.file.Files.move(staged.toPath(), destination.toPath()) }.isSuccess) return@synchronized false
            val download = prefs.getLong(key(tile))
            if (download >= 0) Downloads.cancel(ctx, download)
            prefs.putLong(key(tile), -1L)
            part(tile).delete()
            failed.remove(tile)
            _version.update { it + 1 }
            refresh()
            true
        }
    }

    /**
     * 형식을 바꾼다. 길찾기 지도로 바꾸면 받은 지도의 칸을 받기 시작하고,
     * 기본 지도로 바꾸면 받은 칸을 모두 지운다(지도 파일은 그대로).
     */
    fun setFormat(f: MapFormat) {
        prefs.putString(FORMAT_KEY, f.name)
        _format.value = f
        if (f == MapFormat.BASIC) clear() else refresh()
    }

    /** 받은 칸 전체 크기. */
    fun totalBytes(): Long = segmentDir.listFiles { x -> x.name.endsWith(".${RouteSegments.EXT}") }?.sumOf { it.length() } ?: 0L

    private fun clear() {
        scope.launch(Dispatchers.IO) {
            for (f in segmentDir.listFiles().orEmpty()) {
                val tile = f.name.substringBefore('.')
                Downloads.cancel(ctx, prefs.getLong(key(tile)))
                prefs.putLong(key(tile), -1L)
                f.delete()
            }
            _version.update { it + 1 }
            refresh()
        }
    }

    /** 받는 상태를 읽고, 길찾기 지도이면 빠진 칸을 받기 시작하고, 어느 지도에도 안 쓰는 칸을 지운다. */
    @Synchronized
    fun refresh() {
        val installed = maps.installed.value
        val routable = _format.value == MapFormat.ROUTABLE
        val byMap = installed.associate { it.name to tilesOf(it) }
        val wanted = byMap.values.flatten().toSet()
        val running = HashMap<String, Downloads.Progress>()
        var changed = false
        for (tile in wanted + segmentDir.listFiles().orEmpty().map { it.name.substringBefore('.') }) {
            val id = prefs.getLong(key(tile))
            val p = Downloads.query(ctx, id)
            when {
                p == null -> if (id >= 0) prefs.putLong(key(tile), -1L)
                p.success -> {
                    prefs.putLong(key(tile), -1L)
                    file(tile).delete()
                    if (part(tile).renameTo(file(tile))) changed = true
                }
                // 실패한 칸은 저절로 다시 받지 않는다(같은 실패가 계속 되풀이된다). [retry] 로 다시 받는다.
                p.failed -> { prefs.putLong(key(tile), -1L); part(tile).delete(); failed += tile }
                else -> running[tile] = p
            }
            if (tile !in wanted) {
                // 지도를 지워 어느 지도도 쓰지 않는 칸은 지운다.
                if (prefs.getLong(key(tile)) >= 0) { Downloads.cancel(ctx, prefs.getLong(key(tile))); prefs.putLong(key(tile), -1L) }
                if (file(tile).delete() or part(tile).delete()) changed = true
                running.remove(tile)
            } else if (routable && !file(tile).isFile && tile !in running && tile !in failed) {
                enqueue(tile)
                Downloads.query(ctx, prefs.getLong(key(tile)))?.let { running[tile] = it }
            }
        }
        if (changed) _version.update { it + 1 }
        _coverage.value = byMap.mapValues { (_, tiles) ->
            val busy = tiles.mapNotNull { running[it] }
            RouteCoverage(
                tiles = tiles,
                have = tiles.count { file(it).isFile },
                bytes = tiles.sumOf { file(it).length() },
                done = busy.sumOf { it.done },
                // 크기를 아직 모르는 칸도 받는 중으로 보이게 1 바이트로 센다.
                total = busy.sumOf { maxOf(it.total, 1L) },
                failed = routable && tiles.any { it in failed && !file(it).isFile },
            )
        }
        if (_coverage.value.values.any { it.downloading }) startPolling()
    }

    private fun enqueue(tile: String) {
        part(tile).delete()
        val title = AppLocale.wrap(ctx, prefs.language).getString(R.string.rt_dl_title, tile)
        prefs.putLong(key(tile), Downloads.enqueue(ctx, "$SEGMENTS_BASE/$tile.${RouteSegments.EXT}", "routing/segments4/${part(tile).name}", title, prefs.wifiOnly))
    }

    /** 실패한 칸을 다시 받는다. */
    fun retry() {
        failed.clear()
        refresh()
    }

    /**
     * 받은 칸보다 새 칸이 서버에 있으면 다시 받는다(길찾기 데이터는 매주 새로 만들어진다). 받는 동안 기존 칸으로 길을 찾는다.
     * 고친 칸 수를 돌려준다. 인터넷이 없으면 0.
     */
    suspend fun checkUpdates(): Int = withContext(Dispatchers.IO) {
        if (_format.value != MapFormat.ROUTABLE) return@withContext 0
        val tiles = segmentDir.listFiles { x -> x.name.endsWith(".${RouteSegments.EXT}") }.orEmpty()
        var count = 0
        for (f in tiles) {
            val tile = f.name.substringBefore('.')
            if (prefs.getLong(key(tile)) >= 0) continue
            val remote = runCatching {
                val c = java.net.URL("$SEGMENTS_BASE/${f.name}").openConnection() as java.net.HttpURLConnection
                c.requestMethod = "HEAD"; c.connectTimeout = 10_000; c.readTimeout = 10_000
                try { if (c.responseCode in 200..299) c.lastModified else 0L } finally { c.disconnect() }
            }.getOrDefault(0L)
            if (remote > f.lastModified() + 60_000L) { enqueue(tile); count++ }
        }
        withContext(Dispatchers.Main) { refresh() }
        count
    }

    private fun startPolling() {
        if (poll?.isActive == true) return
        poll = scope.launch {
            while (true) {
                delay(1000)
                refresh()
                if (_coverage.value.values.none { it.downloading }) break
            }
        }
    }

    /** 앱에 든 프로필을 길찾기 엔진이 읽을 수 있는 파일로 꺼내 둔다. */
    private val profiles by lazy {
        val dir = profileDir
        if (prefs.getLong(PROFILE_VERSION_KEY) != PROFILE_VERSION.toLong() || PROFILE_FILES.any { !File(dir, it).isFile }) {
            dir.mkdirs()
            for (name in PROFILE_FILES) ctx.assets.open("brouter/$name").use { i -> File(dir, name).outputStream().use { o -> i.copyTo(o) } }
            prefs.putLong(PROFILE_VERSION_KEY, PROFILE_VERSION.toLong())
        }
        dir
    }

    private data class RouteQuery(
        val from: LatLong,
        val to: LatLong,
        val mode: TravelMode,
        val avoid: LatLong?,
        val alternative: Int,
        val version: Int,
    )

    private val routeLock = Mutex()
    private val activeRoute = AtomicReference<Job?>()
    private val routeCache = object : LinkedHashMap<RouteQuery, RouteOutcome.Found>(CACHED_ROUTES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<RouteQuery, RouteOutcome.Found>?) = size > CACHED_ROUTES
    }

    /** [from] 에서 [to] 까지 길을 찾는다. 앞서 찾던 것은 멈춘다. */
    suspend fun route(from: LatLong, to: LatLong, mode: TravelMode, avoid: LatLong? = null): RouteOutcome = coroutineScope {
        ensureActive()
        val request = coroutineContext.job
        activeRoute.getAndSet(request)?.cancel()
        try {
            routeLock.withLock { findRoute(from, to, mode, avoid, timeoutMs = 60_000L) }
        } finally {
            activeRoute.compareAndSet(request, null)
        }
    }

    /** A readiness test does not interrupt guidance, including when both panes are visible. */
    internal suspend fun checkWalkingRoute(from: LatLong, to: LatLong): RouteOutcome = previewRoute(from, to, TravelMode.WALK)

    internal suspend fun previewRoute(from: LatLong, to: LatLong, mode: TravelMode, avoid: LatLong? = null): RouteOutcome =
        findRoute(from, to, mode, avoid, timeoutMs = 20_000L)

    internal suspend fun backupRoute(route: Route, avoid: LatLong? = null): BackupRoute? = try {
        runRouter { backupRoute(route, avoid) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /** Journey searches have independent cancellation so ongoing navigation remains active. */
    internal suspend fun journeyRoute(
        start: LatLong, end: LatLong, alternative: Int, avoid: LatLong?,
    ): RouteOutcome = findRoute(start, end, TravelMode.WALK, avoid,
        timeoutMs = if (alternative == 0) 90_000L else 35_000L, alternative = alternative)

    private suspend fun findRoute(
        from: LatLong,
        to: LatLong,
        mode: TravelMode,
        avoid: LatLong?,
        timeoutMs: Long,
        alternative: Int = 0,
    ): RouteOutcome {
        currentCoroutineContext().ensureActive()
        val query = RouteQuery(from, to, mode, avoid, alternative, _version.value)
        synchronized(routeCache) { routeCache[query] }?.let { return it }
        val outcome = try {
            runRouter { route(from, to, mode, timeoutMs, avoid, alternative) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            RouteOutcome.NotFound(failure.message.orEmpty())
        }
        if (outcome is RouteOutcome.Found && outcome.route.points.size <= MAX_CACHED_POINTS && query.version == _version.value) {
            synchronized(routeCache) { routeCache[query] = outcome }
        }
        return outcome
    }

    private suspend fun <T> runRouter(search: OfflineRouter.() -> T): T = withContext(Dispatchers.IO) {
        val worker = OfflineRouter(segmentDir, profiles)
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { worker.cancel() }
            if (continuation.isActive) continuation.resumeWith(runCatching { worker.search() })
        }
    }

    fun cancelRoute() { activeRoute.getAndSet(null)?.cancel() }
}
