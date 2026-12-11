package com.magicconch.survival.map

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.floor

/** 고도(미터)를 타일 색으로 적는 방식(terrarium). MapLibre 의 raster-dem 소스가 읽는다. */
internal object Terrarium {
    /** 고도 → 0xFFRRGGBB. 고도 = R×256 + G + B/256 − 32768. */
    fun argb(meters: Float): Int {
        val v = (meters.coerceIn(-32768f, 32767f) + 32768f)
        val whole = floor(v).toInt()
        val frac = ((v - whole) * 256f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or ((whole shr 8) shl 16) or ((whole and 0xFF) shl 8) or frac
    }

    fun meters(argb: Int): Float =
        ((argb shr 16) and 0xFF) * 256f + ((argb shr 8) and 0xFF) + (argb and 0xFF) / 256f - 32768f
}

/** 고도 파일(SRTM .hgt, 1도 칸) 하나. 북서쪽 끝에서 시작해 한 줄씩 남쪽으로, 값은 big-endian 16비트. */
internal class HgtCell(private val buf: ByteBuffer, val lat: Int, val lon: Int) {
    /** 한 변의 표본 수(1초 자료 3601, 3초 자료 1201). */
    val n: Int = Math.sqrt(buf.capacity() / 2.0).toInt()

    private fun at(row: Int, col: Int): Short = buf.getShort((row * n + col) * 2)

    fun elevation(latitude: Double, longitude: Double): Float =
        interpolate(latitude, longitude, rejectVoid = false)

    /** 분석에는 결측 표본을 해수면으로 대체하지 않는다. */
    fun measured(latitude: Double, longitude: Double): Float? =
        interpolate(latitude, longitude, rejectVoid = true).takeIf { it.isFinite() }

    private fun interpolate(latitude: Double, longitude: Double, rejectVoid: Boolean): Float {
        val fr = ((lat + 1 - latitude) * (n - 1)).coerceIn(0.0, (n - 1).toDouble())
        val fc = ((longitude - lon) * (n - 1)).coerceIn(0.0, (n - 1).toDouble())
        val r0 = fr.toInt().coerceAtMost(n - 2)
        val c0 = fc.toInt().coerceAtMost(n - 2)
        val dr = (fr - r0).toFloat()
        val dc = (fc - c0).toFloat()
        fun sample(row: Int, col: Int, weight: Float): Float {
            if (weight == 0f) return 0f
            val value = at(row, col)
            return if (value != VOID) value * weight else if (rejectVoid) Float.NaN else 0f
        }
        return sample(r0, c0, (1 - dr) * (1 - dc)) + sample(r0, c0 + 1, (1 - dr) * dc) +
            sample(r0 + 1, c0, dr * (1 - dc)) + sample(r0 + 1, c0 + 1, dr * dc)
    }
    companion object {
        private const val VOID: Short = -32768
        private val NAME = Regex("^([NS])(\\d{2})([EW])(\\d{3})\\.hgt$")

        /** 파일 이름(N37E126.hgt)에서 칸의 남서쪽 끝. 이름이 다르면 null. */
        fun corner(name: String): Pair<Int, Int>? {
            val m = NAME.matchEntire(name) ?: return null
            val la = m.groupValues[2].toInt() * if (m.groupValues[1] == "N") 1 else -1
            val lo = m.groupValues[4].toInt() * if (m.groupValues[3] == "E") 1 else -1
            return la to lo
        }
    }
}

/** 폴더에 든 고도 파일 전부. 파일은 메모리에 올리지 않고 그때그때 읽는다(mmap). */
internal class HgtSet(files: List<File>) : Closeable {
    private val open = ArrayList<RandomAccessFile>()
    private val cells = HashMap<Long, HgtCell>()

    init {
        for (f in files) {
            val (la, lo) = HgtCell.corner(f.name) ?: continue
            runCatching {
                val raf = RandomAccessFile(f, "r")
                open += raf
                cells[key(la, lo)] = HgtCell(raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, raf.length()), la, lo)
            }
        }
    }

    private fun key(la: Int, lo: Int) = (la.toLong() shl 32) or (lo.toLong() and 0xFFFFFFFFL)

    /** 그 자리의 고도. 고도 파일이 없는 자리는 null. */
    fun elevation(lat: Double, lon: Double): Float? =
        cells[key(floor(lat).toInt(), floor(lon).toInt())]?.elevation(lat, lon)

    fun measured(lat: Double, lon: Double): Float? =
        cells[key(floor(lat).toInt(), floor(lon).toInt())]?.measured(lat, lon)
    override fun close() { open.forEach { runCatching { it.close() } } }
}

/**
 * 음영기복용 고도 타일. 내려받은 고도 파일(.hgt)을 MapLibre 가 읽는 타일(terrarium PNG)로 바꿔 두고,
 * 그 뒤로는 파일 주소만 넘긴다. 바꾸는 일은 고도를 받은 직후 뒤에서 하고([convert]), 끝나면 콜백을 부른다.
 */
object HillsTilesCache {
    const val MIN_ZOOM = 8
    const val MAX_ZOOM = 12
    const val TILE = 256
    private const val STAMP = "stamp.txt"

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "hills-tiles").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var building: String? = null
    private var pending = 0
    /** 마지막으로 바꾸다 실패한 고도 파일 묶음. 같은 묶음은 다시 바꾸지 않는다(디스크가 꽉 차면 끝없이 다시 그리게 된다). */
    private var failed: String? = null
    private val waiting = ArrayList<() -> Unit>()

    /** 고도 파일을 타일로 바꾸는 중인지. */
    val busy = MutableStateFlow(false)
    /** 바꾸는 중일 때 끝난 비율(0..1). */
    val progress = MutableStateFlow(0f)

    /**
     * 고도 파일 목록이 같은지 견줄 표시(이름:크기:쓴 때). 칸의 크기는 늘 같으므로,
     * 새 묶음으로 내용만 바뀐 칸을 알아보려면 쓴 때가 있어야 한다.
     */
    internal fun signature(files: List<File>): String =
        files.sortedBy { it.name }.joinToString("\n") { it.name + ":" + it.length() + ":" + it.lastModified() }

    /** 1도 칸([lat], [lon] 은 남서쪽 끝)에 걸치는 [z] 배율 타일의 x 범위와 y 범위. */
    internal fun tilesOf(lat: Int, lon: Int, z: Int): Pair<IntRange, IntRange> {
        val eps = 1e-9
        return (TileMath.x(lon.toDouble(), z)..TileMath.x(lon + 1 - eps, z)) to (TileMath.y(lat + 1 - eps, z)..TileMath.y(lat.toDouble(), z))
    }

    /** 타일 한 장의 색 배열(가로 [TILE]×세로 [TILE]). 고도 파일이 하나도 걸치지 않으면 null. */
    internal fun render(set: HgtSet, z: Int, x: Int, y: Int): IntArray? {
        // 작은 배율에서는 한 픽셀이 여러 표본을 덮으므로 고르게 여러 번 찍어 평균한다(그러지 않으면 자글거린다).
        val sub = (1 shl (MAX_ZOOM - z)).coerceIn(1, 8)
        val ele = FloatArray(TILE * TILE)
        var any = false
        val lons = DoubleArray(TILE * sub) { i -> TileMath.lon(x, (i + 0.5) / (TILE * sub), z) }
        for (py in 0 until TILE) {
            val lats = DoubleArray(sub) { j -> TileMath.lat(y, (py + (j + 0.5) / sub) / TILE, z) }
            for (px in 0 until TILE) {
                var sum = 0f; var count = 0
                for (j in 0 until sub) for (i in 0 until sub) {
                    val e = set.elevation(lats[j], lons[px * sub + i]) ?: continue
                    sum += e; count++
                }
                if (count > 0) any = true
                ele[py * TILE + px] = if (count > 0) sum / count else Float.NaN
            }
        }
        if (!any) return null
        fillGaps(ele, TILE)
        return IntArray(TILE * TILE) { Terrarium.argb(ele[it]) }
    }

    /** 고도가 없는 자리가 가장자리에서 벼랑처럼 보이지 않게, 이 거리(픽셀)에 걸쳐 평균 고도로 잦아들게 한다. */
    private const val FADE = 24f

    /**
     * 변이 [n] 인 고도 배열에서 값이 없는(NaN) 자리를 채운다. 고도 파일 가장자리의 값에서 시작해 멀어질수록
     * 타일의 평균 고도로 부드럽게 잦아든다. 0 으로 두면 경계에 높은 벼랑이 생겨 진한 줄이 그려진다.
     */
    internal fun fillGaps(e: FloatArray, n: Int) {
        var sum = 0.0; var count = 0
        for (v in e) if (!v.isNaN()) { sum += v; count++ }
        if (count == 0 || count == e.size) return
        val mean = (sum / count).toFloat()
        /** [start] 에서 [step] 씩 [n] 칸인 한 줄을 채운다. 줄에 값이 하나도 없으면 그대로 둔다. */
        fun line(start: Int, step: Int) {
            val dist = IntArray(n) { Int.MAX_VALUE }
            val edge = FloatArray(n)
            var last = -1
            for (i in 0 until n) {
                val v = e[start + i * step]
                if (!v.isNaN()) last = i else if (last >= 0) { dist[i] = i - last; edge[i] = e[start + last * step] }
            }
            last = -1
            for (i in n - 1 downTo 0) {
                val v = e[start + i * step]
                if (!v.isNaN()) last = i else if (last >= 0 && last - i < dist[i]) { dist[i] = last - i; edge[i] = e[start + last * step] }
            }
            // 원래 값이 있던 자리만 기준으로 삼도록, 다 계산한 뒤에 적는다.
            for (i in 0 until n) if (dist[i] != Int.MAX_VALUE) {
                e[start + i * step] = mean + (edge[i] - mean) * kotlin.math.exp(-dist[i] / FADE)
            }
        }
        for (y in 0 until n) line(y * n, 1)
        for (x in 0 until n) line(x, n)
        for (i in e.indices) if (e[i].isNaN()) e[i] = mean
    }

    /** 고도 파일 폴더에서 타일로 바꿀 파일. */
    private fun cells(demDir: File): List<File> =
        demDir.listFiles { f -> f.isFile && HgtCell.corner(f.name) != null }?.toList().orEmpty()

    private fun stamp(root: File): String? = runCatching { File(root, STAMP).readText() }.getOrNull()

    /**
     * 표시가 [have] 에서 [want] 로 바뀔 때 타일을 다시 그려야 하는 칸(남서쪽 끝).
     * 새로 생기거나 바뀐 칸과 없어진 칸이다. 그대로인 칸의 타일은 손대지 않는다.
     */
    internal fun changed(have: String?, want: String): Set<Pair<Int, Int>> {
        val old = have?.lines()?.filter { it.isNotBlank() }?.toSet().orEmpty()
        val now = want.lines().filter { it.isNotBlank() }.toSet()
        return ((now - old) + (old - now)).mapNotNull { HgtCell.corner(it.substringBefore(':')) }.toSet()
    }

    /**
     * 고도 파일이 바뀌었으면 뒤에서 타일로 바꾸기 시작한다. 고도를 받은 직후에 불러 지도를 열기 전에 끝내 둔다.
     * 타일이 이미 맞으면 true 를 돌려주고 [onReady] 는 부르지 않는다. 아니면 다 바꾼 뒤 메인 스레드에서 부른다.
     */
    fun convert(demDir: File, onReady: () -> Unit = {}): Boolean {
        val files = cells(demDir)
        val root = File(demDir, "tiles")
        if (files.isEmpty()) { root.deleteRecursively(); return true }
        val want = signature(files)
        if (stamp(root) == want) return true
        synchronized(this) {
            if (failed == want) return false
            waiting += onReady
            if (building == want) return false
            building = want
            pending++
            progress.value = 0f
            busy.value = true
            worker.execute {
                val ok = runCatching { build(demDir, root) }
                    .onFailure { android.util.Log.w("HillsTilesCache", "hillshade build failed", it) }
                    .isSuccess
                synchronized(this) { failed = if (ok) null else want }
                // 그사이 고도가 또 바뀌어 다음 변환이 줄 서 있으면, 그것까지 끝난 뒤에 한꺼번에 알린다.
                val call = synchronized(this) {
                    if (--pending > 0) emptyList() else {
                        building = null; busy.value = false
                        waiting.toList().also { waiting.clear() }
                    }
                }
                main.post { call.forEach { it() } }
            }
        }
        return false
    }

    /**
     * 음영기복 소스. 바꿔 둔 타일이 있으면 그것을 돌려주고, 고도 파일이 바뀌어 있으면 뒤에서 다시 바꾼 뒤
     * [onReady] 를 메인 스레드에서 부른다. 타일이 하나도 없으면 null.
     */
    fun prepare(demDir: File, onReady: () -> Unit): MapStyle.Dem? {
        val current = convert(demDir, onReady)
        val files = cells(demDir)
        val root = File(demDir, "tiles")
        // 바꾸는 동안에도 그대로인 칸의 타일은 맞으므로 먼저 만들어 둔 것으로 그린다.
        if (files.isEmpty() || (!current && stamp(root) == null)) return null
        val corners = files.mapNotNull { HgtCell.corner(it.name) }
        return MapStyle.Dem(
            tiles = "file://" + root.absolutePath + "/{z}/{x}/{y}.png", minZoom = MIN_ZOOM, maxZoom = MAX_ZOOM,
            bounds = doubleArrayOf(
                corners.minOf { it.second }.toDouble(), corners.minOf { it.first }.toDouble(),
                corners.maxOf { it.second } + 1.0, corners.maxOf { it.first } + 1.0,
            ),
        )
    }

    private fun build(demDir: File, root: File) {
        // 시작할 때의 파일로 다시 견준다(기다리는 사이에 더 받았을 수 있다).
        val files = cells(demDir)
        val want = signature(files)
        val have = stamp(root)
        if (have == want) return
        // 표시는 다 끝난 뒤에만 바꾼다. 중간에 멈추면 다음에 같은 칸을 다시 그린다.
        HgtSet(files).use { set ->
            val done = HashSet<Long>()
            val cells = changed(have, want)
            // 칸마다 걸치는 타일 수. 이웃 칸과 겹치는 타일은 한 번만 그리므로 조금 넘치게 센다.
            val total = cells.sumOf { (la, lo) -> (MIN_ZOOM..MAX_ZOOM).sumOf { z -> tilesOf(la, lo, z).let { (xs, ys) -> xs.count() * ys.count() } } }.coerceAtLeast(1)
            var visited = 0
            for ((la, lo) in cells) {
                for (z in MIN_ZOOM..MAX_ZOOM) {
                    val (xs, ys) = tilesOf(la, lo, z)
                    for (y in ys) for (x in xs) {
                        if (++visited % 64 == 0) progress.value = visited.toFloat() / total
                        if (!done.add((z.toLong() shl 48) or (x.toLong() shl 24) or y.toLong())) continue
                        val dir = File(root, "$z/$x")
                        val dest = File(dir, "$y.png")
                        // 없어진 칸에만 걸치던 타일은 지운다. 이웃 칸과 같이 쓰는 타일은 남은 고도로 다시 그린다.
                        val px = render(set, z, x, y)
                        if (px == null) { dest.delete(); continue }
                        dir.mkdirs()
                        val part = File(dir, "$y.png.part")
                        val bmp = Bitmap.createBitmap(px, TILE, TILE, Bitmap.Config.ARGB_8888)
                        part.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        bmp.recycle()
                        dest.delete()
                        part.renameTo(dest)
                    }
                }
            }
        }
        root.mkdirs()
        File(root, STAMP).writeText(want)
    }
}
