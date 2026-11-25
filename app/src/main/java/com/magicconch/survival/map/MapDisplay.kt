package com.magicconch.survival.map

import android.content.Context
import com.magicconch.survival.data.Prefs
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** 지도를 어떻게 보여 줄지에 대한 사용자 설정. */
data class MapDisplay(
    val rotation: Int = NORTH,
    val textScale: Float = 1f,
    val dark: Boolean = false,
    val hills: Boolean = false,
    val soft: Boolean = false,
    /** 늘 입체 건물을 세우고 비스듬히 내려다본다. 꺼져 있어도 두 손가락으로 기울이면 그동안만 입체로 보인다. */
    val buildings3d: Boolean = false,
    /** 앱이 완전 검정 화면일 때 어두운 지도를 더 검게 그린다. 저장하지 않는다. */
    val deep: Boolean = false,
    /** 단색 모드: 0 없음, [MONO_GREEN], [MONO_RED]. 지도의 모든 색을 그 색의 밝기로만 바꾼다. 저장하지 않는다. */
    val mono: Int = 0,
) {
    fun save(p: Prefs) {
        p.mapRotation = rotation; p.mapTextScale = textScale; p.mapDark = dark; p.mapHills = hills; p.mapSoft = soft
        p.mapBuildings3d = buildings3d
    }

    companion object {
        const val MONO_GREEN = 1
        const val MONO_RED = 2
        const val NORTH = 0
        const val FREE = 1
        const val HEADING = 2
        const val MIN_TEXT = 0.8f
        const val MAX_TEXT = 2f

        fun load(p: Prefs) = MapDisplay(p.mapRotation, p.mapTextScale, p.mapDark, p.mapHills, p.mapSoft, p.mapBuildings3d)

        /** 입체 건물을 켰을 때 지도를 기울이는 각도. */
        const val TILT_3D = 50.0

        /** 슬라이더 값을 0.1 단위로 맞추고 범위 안에 둔다. */
        fun snapText(v: Float): Float = (Math.round(v * 10f) / 10f).coerceIn(MIN_TEXT, MAX_TEXT)

        /** 회전 방식을 북쪽 고정 → 손으로 돌리기 → 내 방향 순으로 돌린다. */
        fun nextRotation(mode: Int): Int = (mode + 1) % 3
    }
}

/** 지도 색의 밝기만 뒤집어 어두운 지도로 바꾼다(색조는 유지). */
object DarkTheme {
    private val HEX = Regex("^#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")

    /**
     * [r, g, b, …] (0..1) 의 밝기를 뒤집은 [r, g, b]. [deep] 이면 바탕이 거의 검정이 되도록 더 어둡게.
     * [line] 은 도로·경계·건물 외곽선처럼 선으로 긋는 색이다(완전 검정 지도에서만 따로 다룬다).
     */
    fun rgb(c: FloatArray, deep: Boolean = false, line: Boolean = false): FloatArray {
        val r = c[0]; val g = c[1]; val b = c[2]
        val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
        val l = (mx + mn) / 2f
        val d = mx - mn
        val s = if (d == 0f) 0f else d / (1f - abs(2f * l - 1f))
        val h = when {
            d == 0f -> 0f
            mx == r -> ((g - b) / d).mod(6f)
            mx == g -> (b - r) / d + 2f
            else -> (r - g) / d + 4f
        } * 60f
        // 밝은 바탕은 아주 어둡게, 어두운 글자는 밝게. 너무 새까맣지 않도록 위아래에 여유를 둔다.
        // 완전 검정 화면과 맞출 때는 바탕을 거의 검정으로 내리고 채도도 낮춘다.
        if (deep) {
            // 밝은 지도의 도로는 흰 선이라 밝기를 뒤집으면 바탕과 똑같이 검정이 되어 사라진다.
            // 선은 뒤집지 않고 어둑한 회색 쪽으로 눌러, 검정 바탕 위에 윤곽으로 남긴다(밝은 선일수록 조금 더 밝게).
            if (line) return CssColor.hslToRgb(h, s * 0.6f, DEEP_LINE_MIN + l * DEEP_LINE_SPAN)
            // 면은 뒤집되 바탕(거의 흰색)만 거의 검정이 되고 물·숲·건물은 그보다 조금 밝아 구분되게 곧게 줄인다.
            if (l < 0.5f) return CssColor.hslToRgb(h, s * 0.6f, (1f - l) * (1f - l) * 0.7f + (1f - l) * 0.1f)
            return CssColor.hslToRgb(h, s * 0.6f, DEEP_FILL_MIN + (1f - l) * DEEP_FILL_SPAN)
        }
        return CssColor.hslToRgb(h, s * 0.8f, 0.07f + (1f - l) * 0.58f)
    }

    private const val DEEP_LINE_MIN = 0.07f
    private const val DEEP_LINE_SPAN = 0.25f
    private const val DEEP_FILL_MIN = 0.008f
    private const val DEEP_FILL_SPAN = 0.36f

    /** 밝기만 남겨 초록([MapDisplay.MONO_GREEN]) 또는 빨강([MapDisplay.MONO_RED]) 한 가지 색으로. */
    fun mono(c: FloatArray, mono: Int): FloatArray {
        val y = (0.299f * c[0] + 0.587f * c[1] + 0.114f * c[2]).coerceIn(0f, 1f)
        return if (mono == MapDisplay.MONO_RED) floatArrayOf(y, 0f, 0f) else floatArrayOf(0f, y, 0f)
    }

    /** "#RRGGBB" 또는 "#AARRGGBB" 를 밝기를 뒤집은 같은 형식으로. 색이 아니면 그대로. */
    fun darken(color: String): String {
        val m = HEX.matchEntire(color.trim()) ?: return color
        val hex = m.groupValues[1]
        val alpha = if (hex.length == 8) hex.substring(0, 2) else ""
        val rgb = hex.takeLast(6)
        val out = rgb(FloatArray(3) { rgb.substring(it * 2, it * 2 + 2).toInt(16) / 255f })
        return "#" + alpha + out.joinToString("") { Math.round(it.coerceIn(0f, 1f) * 255f).toString(16).padStart(2, '0') }
    }
}

/**
 * 면·선의 색을 바탕색 쪽으로 풀고 채도를 낮춰 외곽선과 대비를 부드럽게 한다.
 * 이미 밝은/어두운 색으로 바뀐 색 위에 덧씌우므로 [DarkTheme] 뒤에 적용한다. 글자·기호는 읽기 쉽게 그대로 둔다.
 */
object SoftTheme {
    private const val DESAT = 0.7f

    /** [c] 를 채도 [DESAT] 배로 줄이고 [bg] 쪽으로 [mix] 만큼 섞은 [r, g, b]. */
    fun mix(c: FloatArray, bg: FloatArray, mix: Float): FloatArray {
        val grey = 0.299f * c[0] + 0.587f * c[1] + 0.114f * c[2]
        return FloatArray(3) { i ->
            val desat = grey + (c[i] - grey) * DESAT
            desat + (bg[i] - desat) * mix
        }
    }
}

/**
 * 내려받은 고도 파일(SRTM .hgt, 위경도 1도 칸)을 보관하는 폴더. 고도는 지도와 같은 지역 단위 묶음
 * (<지역>.hgt.zip)으로 받아 여기에 푼다. 어느 지역이 어느 칸을 쓰는지는 <지역>.cells 에 적어 둔다
 * (국경의 칸은 이웃 지역과 같이 쓴다).
 */
class HillsStore(base: File) {
    constructor(ctx: Context) : this(ctx.getExternalFilesDir(null) ?: ctx.filesDir)

    val dir: File = File(base, "dem").also { it.mkdirs() }

    fun files(): List<File> = dir.listFiles { f -> f.isFile && HgtCell.corner(f.name) != null }?.sortedBy { it.name }.orEmpty()
    fun totalBytes(): Long = files().sumOf { it.length() }

    /** 내려받는 묶음을 두는 자리. */
    fun pack(region: String) = File(dir, "$region.hgt.zip")
    private fun owner(region: String) = File(dir, "$region.cells")
    private fun owners(): List<File> = dir.listFiles { f -> f.isFile && f.name.endsWith(".cells") }?.toList().orEmpty()

    /** 그 지역의 고도를 받아 두었는지. */
    fun has(region: String): Boolean = owner(region).exists()
    /** 그 지역의 고도를 받아 둔 때(없으면 0). */
    fun installedAt(region: String): Long = owner(region).lastModified()

    /** [region] 이 쓰는 고도 칸의 크기 합(이웃 지역과 같이 쓰는 칸도 센다). */
    fun regionBytes(region: String): Long = cells(region).sumOf { File(dir, it).length() }

    @Synchronized fun clear() { files().forEach { it.delete() }; owners().forEach { it.delete() } }

    /**
     * 받은 묶음 [zip] 을 풀어 [region] 의 고도로 둔다. 풀린 칸 수를 돌려주고, 묶음이 올바르지 않으면
     * 아무것도 바꾸지 않고 -1 을 돌려준다. 묶음 파일은 어느 쪽이든 지운다.
     */
    @Synchronized fun install(region: String, zip: File): Int {
        val parts = ArrayList<Pair<File, File>>()
        try {
            ZipFile(zip).use { z ->
                // 풀기 전에 묶음 전체를 본다: 이름이 고도 칸(N37E126.hgt)이 아니거나 겹치거나 크기가 다르면 묶음을 버린다.
                val entries = z.entries().toList()
                if (entries.isEmpty() || entries.size > MAX_CELLS) return -1
                if (entries.any { it.isDirectory || HgtCell.corner(it.name) == null || (it.size != HGT_1S && it.size != HGT_3S) }) return -1
                if (entries.map { it.name }.toSet().size != entries.size) return -1
                // 새 칸은 옛 칸 옆에 풀었다가 바꾸므로 묶음을 푼 크기만큼 빈자리가 있어야 한다.
                if (dir.usableSpace < entries.sumOf { it.size } + SPARE) return -1
                val buf = ByteArray(1 shl 16)
                for (e in entries) {
                    val part = File(dir, e.name + ".part")
                    parts += part to File(dir, e.name)
                    var size = 0L
                    z.getInputStream(e).use { i ->
                        part.outputStream().use { o ->
                            while (true) {
                                val n = i.read(buf)
                                if (n < 0) break
                                size += n
                                // 목록에 적힌 크기와 실제로 풀린 크기가 다를 수 있다.
                                if (size > e.size) return -1
                                o.write(buf, 0, n)
                            }
                        }
                    }
                    if (size != e.size) return -1
                }
            }
            // 옛 칸을 먼저 지우지 않고 덮어쓴다. 중간에 실패해도 이웃 지역이 쓰는 칸이 없어지지 않는다.
            for ((part, dest) in parts) Files.move(part.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
            val before = cells(region)
            owner(region).writeText(parts.joinToString("\n") { it.second.name })
            dropUnused(before)
            return parts.size
        } catch (_: Exception) {
            return -1
        } finally {
            parts.forEach { it.first.delete() }
            zip.delete()
        }
    }

    private fun whole(f: File) = f.isFile && (f.length() == HGT_1S || f.length() == HGT_3S)

    /** [region] 의 고도 칸 파일(다른 기기로 보낼 때 쓴다). 받아 두지 않았거나 빠진 칸이 있으면 null. */
    fun cellFiles(region: String): List<File>? {
        val names = cells(region)
        if (names.isEmpty()) return null
        return names.sorted().map { File(dir, it) }.takeIf { l -> l.all { whole(it) } }
    }

    /**
     * 다른 기기에서 받은 칸으로 [region] 의 고도를 둔다. [names] 는 그 지역의 칸 전부, [parts] 는 그중 이번에 받은 파일이다.
     * 받지 않은 칸은 이미 있는 것을 쓴다. 하나라도 없거나 깨졌으면 아무것도 바꾸지 않는다. [parts] 는 어느 쪽이든 지운다.
     */
    @Synchronized fun adopt(region: String, names: List<String>, parts: Map<String, File>, stamp: Long): Boolean {
        try {
            if (names.isEmpty() || names.toSet().size != names.size || names.any { HgtCell.corner(it) == null }) return false
            if (parts.keys.any { it !in names } || names.any { !whole(parts[it] ?: File(dir, it)) }) return false
            for ((n, p) in parts) Files.move(p.toPath(), File(dir, n).toPath(), StandardCopyOption.REPLACE_EXISTING)
            val before = cells(region)
            owner(region).writeText(names.joinToString("\n"))
            // 받은 때가 아니라 보낸 기기가 서버에서 받은 때를 남긴다. 업데이트 확인이 이 시각을 서버와 견준다.
            if (stamp > 0) owner(region).setLastModified(stamp)
            dropUnused(before)
            return true
        } catch (_: Exception) {
            return false
        } finally {
            parts.values.forEach { it.delete() }
        }
    }

    /** [region] 의 고도를 지운다. 다른 지역이 같이 쓰는 칸은 남긴다. */
    @Synchronized fun remove(region: String) {
        val mine = cells(region)
        owner(region).delete()
        pack(region).delete()
        dropUnused(mine)
    }

    private fun cells(region: String): Set<String> =
        runCatching { owner(region).readLines().filter { HgtCell.corner(it) != null }.toSet() }.getOrDefault(emptySet())

    private fun dropUnused(names: Set<String>) {
        val used = owners().flatMap { f -> runCatching { f.readLines() }.getOrDefault(emptyList()) }.toSet()
        for (n in names) if (n !in used) File(dir, n).delete()
    }

    companion object {
        const val HGT_1S = 25_934_402L
        const val HGT_3S = 2_884_802L
        private const val MAX_CELLS = 20_000
        private const val SPARE = 64L shl 20
    }
}
