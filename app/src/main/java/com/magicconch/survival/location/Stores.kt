package com.magicconch.survival.location

import android.content.Context
import androidx.annotation.StringRes
import com.magicconch.survival.R
import com.magicconch.survival.data.SafeFile
import com.magicconch.survival.i18n.localized
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class Waypoint(
    val id: String,
    val name: String,
    val lat: Double,
    val lon: Double,
    val alt: Double,
    val type: String,
    val time: Long,
)

object WaypointTypes {
    val all = listOf("기본", "물", "캠프", "위험", "구조·도움", "차량·집")
    fun emoji(t: String) = when (t) {
        "물" -> "💧"; "캠프" -> "⛺"; "위험" -> "⚠️"; "구조·도움" -> "🆘"; "차량·집" -> "🚗"; else -> "📍"
    }

    /** 저장되는 값(한국어)은 그대로 두고, 화면에 보일 때만 쓰는 라벨. */
    @StringRes fun labelRes(t: String) = when (t) {
        "물" -> R.string.mp_type_water; "캠프" -> R.string.mp_type_camp; "위험" -> R.string.mp_type_danger
        "구조·도움" -> R.string.mp_type_rescue; "차량·집" -> R.string.mp_type_home; else -> R.string.mp_type_default
    }
}

/** 웨이포인트를 앱 내부 JSON 파일로 저장. */
class WaypointStore(ctx: Context) {
    private val file = File(ctx.filesDir, "waypoints.json")
    private val _items = MutableStateFlow<List<Waypoint>>(load())
    val items: StateFlow<List<Waypoint>> = _items

    private fun load(): List<Waypoint> = SafeFile.loadList(file) { text ->
        val arr = JSONArray(text)
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Waypoint(o.getString("id"), o.getString("name"), o.getDouble("lat"), o.getDouble("lon"),
                o.optDouble("alt", 0.0), o.optString("type", "기본"), o.optLong("time"))
        }
    }

    private fun save(items: List<Waypoint> = _items.value) {
        val arr = JSONArray()
        items.forEach {
            arr.put(JSONObject().put("id", it.id).put("name", it.name).put("lat", it.lat).put("lon", it.lon)
                .put("alt", it.alt).put("type", it.type).put("time", it.time))
        }
        SafeFile.writeAtomic(file, arr.toString())
    }

    /** Insert both meeting places in one write. Repeat imports reuse matching pins. */
    fun importMeetingPoints(near: Waypoint, alternate: Waypoint, savePlan: (Waypoint, Waypoint) -> Unit) {
        val before = _items.value
        fun existing(point: Waypoint) = before.find {
            it.name == point.name && kotlin.math.abs(it.lat - point.lat) < 0.0000005 &&
                kotlin.math.abs(it.lon - point.lon) < 0.0000005
        } ?: point
        val result = existing(near) to existing(alternate)
        val added = listOf(result.first, result.second).filterNot { it in before }
        val next = before + added
        if (added.isNotEmpty()) save(next)
        try {
            savePlan(result.first, result.second)
        } catch (failure: Exception) {
            if (added.isNotEmpty()) save(before)
            throw failure
        }
        _items.value = next
    }

    fun add(name: String, lat: Double, lon: Double, alt: Double, type: String): Waypoint {
        val w = Waypoint(UUID.randomUUID().toString(), name, lat, lon, alt, type, System.currentTimeMillis())
        _items.value = _items.value + w
        save()
        return w
    }

    fun remove(id: String) {
        _items.value = _items.value.filterNot { it.id == id }
        save()
    }

    fun rename(id: String, name: String) {
        _items.value = _items.value.map { if (it.id == id) it.copy(name = name) else it }
        save()
    }

    fun edit(id: String, name: String, type: String) {
        _items.value = _items.value.map { if (it.id == id) it.copy(name = name, type = type) else it }
        save()
    }
}

/**
 * 경로의 한 점. [pressure] 는 그 자리에서 함께 잰 기압(hPa), [above] 는 지면 기준 추정 높이(m, 지하는 음수)다.
 * 기압계가 없는 기기나 손으로 그린 동선, 지면을 아직 못 잡은 점에서는 null.
 */
data class TrackPoint(
    val lat: Double,
    val lon: Double,
    val alt: Double,
    val time: Long,
    val pressure: Float? = null,
    val above: Float? = null,
) {
    /** CSV 한 줄. 기압을 재지 않은 점은 예전과 같은 네 칸으로 적는다. */
    fun toLine(): String =
        if (pressure == null) "$lat,$lon,$alt,$time\n" else "$lat,$lon,$alt,$time,$pressure,${above ?: ""}\n"
}

/** CSV 한 줄을 읽는다. 기록 중 앱이 죽어 잘린 줄은 그 줄만 건너뛰어 경로 전체를 잃지 않게 한다. */
internal fun parseTrackLine(line: String): TrackPoint? {
    val p = line.split(",")
    if (p.size !in 4..6) return null
    val lat = p[0].toDoubleOrNull()?.takeIf { it in -90.0..90.0 } ?: return null
    val lon = p[1].toDoubleOrNull()?.takeIf { it in -180.0..180.0 } ?: return null
    val alt = p[2].toDoubleOrNull() ?: return null
    val time = p[3].toLongOrNull() ?: return null
    // 기압·지면 기준 높이 칸은 없거나 비어 있을 수 있다. 적혀 있는데 읽을 수 없으면 잘린 줄이다.
    val pressure = p.getOrNull(4)?.takeIf { it.isNotEmpty() }?.let { v -> v.toFloatOrNull()?.takeIf(BaroAlt::valid) ?: return null }
    val above = p.getOrNull(5)?.takeIf { it.isNotEmpty() }?.let { v -> v.toFloatOrNull()?.takeIf { it > -10_000f && it < 10_000f } ?: return null }
    if (pressure == null && above != null) return null
    return TrackPoint(lat, lon, alt, time, pressure, above)
}

/** 화면에 올라온 선 [view] 가 저장 파일의 점들 [file] 과 같은 것인지. 빈 선은 같다고 보지 않는다. */
internal fun viewShowsFile(view: List<TrackPoint>, file: List<TrackPoint>): Boolean = view.isNotEmpty() && view == file

/** 목록에서 읽은 경로 파일을 기억해 두는 점의 수 상한. */
private const val TRACK_CACHE_POINTS = 50_000

/** 이동 경로(브레드크럼). 점마다 CSV 한 줄씩 즉시 기록해 앱이 죽어도 남는다. */
class TrackStore(private val ctx: Context) {
    private val dir = File(ctx.filesDir, "tracks").also { it.mkdirs() }
    private val _points = MutableStateFlow<List<TrackPoint>>(emptyList())
    val points: StateFlow<List<TrackPoint>> = _points
    private val _recording = MutableStateFlow(false)
    val recording: StateFlow<Boolean> = _recording
    private var restoring = false
    private var out: File? = null
    /** 기록 중인 파일에 이어 쓰는 통로. 점마다 파일을 열고 닫지 않도록 열어 둔다. 버퍼가 없어 쓴 줄은 바로 파일에 넘어간다. */
    private var sink: java.io.FileOutputStream? = null

    private fun closeSink() {
        runCatching { sink?.close() }
        sink = null
    }

    /** 기록하는 동안 기압으로 오르내림과 지면 기준 높이를 추정한다. [TrackService] 가 값을 넣는다. */
    val ground = GroundTracker()
    private val _vertical = MutableStateFlow<VerticalState?>(null)

    /** 지금의 오르내림. 기록 중이 아니거나 기압계가 없으면 null. */
    val vertical: StateFlow<VerticalState?> = _vertical

    @Synchronized
    fun publishVertical(s: VerticalState?) { if (_recording.value) _vertical.value = s }

    /** 지금 서 있는 높이를 지면(0 m)으로 맞춘다. */
    fun setGroundHere() {
        ground.setGroundHere()
        publishVertical(ground.state)
    }

    init {
        val prefs = ctx.getSharedPreferences("magic_conch", Context.MODE_PRIVATE)
        val active = prefs.getString("track_active", null)
        if (active != null) {
            val f = File(dir, active)
            if (f.exists()) { out = f; _points.value = read(f); _recording.value = true }
        }
    }

    private fun prefs() = ctx.getSharedPreferences("magic_conch", Context.MODE_PRIVATE)

    private fun read(f: File): List<TrackPoint> = runCatching { f.readLines().mapNotNull(::parseTrackLine) }.getOrDefault(emptyList())

    @Synchronized
    fun startNew(): Boolean {
        if (restoring) return false
        closeSink()
        val name = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".csv"
        out = File(dir, name).also { it.createNewFile() }
        prefs().edit().putString("track_active", name).apply()
        _points.value = emptyList()
        ground.reset()
        _vertical.value = null
        _recording.value = true
        return true
    }

    /** 기록 파일을 교체하는 동안에는 새 기록도 시작할 수 없다. */
    @Synchronized
    fun beginRestore(): Boolean {
        if (_recording.value || restoring) return false
        restoring = true
        return true
    }

    @Synchronized
    fun releaseRestore() { restoring = false }

    @Synchronized
    fun append(p: TrackPoint) {
        // 기록을 멈춘 뒤 늦게 온 위치는 버린다. 파일을 다시 열어 둔 채 남기지 않는다.
        if (!_recording.value) return
        val f = out ?: return
        runCatching {
            val s = sink ?: java.io.FileOutputStream(f, true).also { sink = it }
            s.write(p.toLine().toByteArray())
        }.onFailure { closeSink(); runCatching { f.appendText(p.toLine()) } }
        _points.value = _points.value + p
    }

    /** 기록 중인(또는 방금 멈춘) 경로 파일. */
    @Synchronized
    fun activeFile(): File? = out

    @Synchronized
    fun stop() {
        closeSink()
        prefs().edit().remove("track_active").apply()
        _recording.value = false
        _vertical.value = null
    }

    /** 저장된 트랙 목록(최신순) */
    fun saved(): List<File> = dir.listFiles { f -> f.extension == "csv" }?.sortedByDescending { it.lastModified() } ?: emptyList()

    fun load(f: File) { _points.value = read(f) }

    /** 저장된 경로 파일의 점들을 읽는다(화면에 올리지 않고). */
    fun readFile(f: File): List<TrackPoint> = read(f)

    private class Cached(val modified: Long, val length: Long, val points: List<TrackPoint>)
    // 목록 줄이 화면에 다시 들어올 때마다 같은 파일을 다시 읽지 않도록 둔다. 수정 시각과 크기가 같을 때만 쓴다.
    private val cache = LinkedHashMap<String, Cached>(16, 0.75f, true)
    private var cachedPoints = 0

    /** [readFile] 과 같은 점들. 파일이 바뀌지 않았으면 전에 읽은 것을 준다. */
    fun readFileCached(f: File): List<TrackPoint> {
        val key = f.absolutePath
        val modified = f.lastModified()
        val length = f.length()
        synchronized(cache) {
            val c = cache[key]
            if (c != null && c.modified == modified && c.length == length) return c.points
        }
        val pts = read(f)
        synchronized(cache) {
            cache.remove(key)?.let { cachedPoints -= it.points.size }
            // 빈 결과는 읽기 실패일 수도 있어 담아 두지 않는다.
            if (pts.isNotEmpty() && pts.size <= TRACK_CACHE_POINTS) {
                cache[key] = Cached(modified, length, pts)
                cachedPoints += pts.size
                val old = cache.values.iterator()
                while (cachedPoints > TRACK_CACHE_POINTS && old.hasNext()) { cachedPoints -= old.next().points.size; old.remove() }
            }
        }
        return pts
    }

    private fun forget(f: File) { synchronized(cache) { cache.remove(f.absolutePath)?.let { cachedPoints -= it.points.size } } }

    /** 기억해 둔 경로 점들을 비운다(화면이 가려졌을 때). 다음에 필요하면 다시 읽는다. */
    fun trimCache() { synchronized(cache) { cache.clear(); cachedPoints = 0 } }

    /** 받은 경로나 지도에서 손으로 찍은 동선을 이름을 붙여 저장한다. 기록한 경로와 같은 목록에 들어간다. */
    fun saveRoute(name: String, pts: List<TrackPoint>): File? {
        if (pts.size < 2) return null
        val f = freeFile(safeName(name))
        return runCatching { SafeFile.writeAtomic(f, pts.joinToString("") { it.toLine() }); f }.getOrNull()
    }

    private fun safeName(name: String): String =
        name.filterNot { it.isISOControl() }.trim().replace(Regex("[\\/:*?\"<>|,\r\n]"), "_").take(40).ifBlank { ctx.localized().getString(R.string.mp_route_fallback) }

    /** 같은 이름이 있으면 뒤에 (2), (3)… 을 붙인다. */
    private fun freeFile(safe: String): File {
        var f = File(dir, "$safe.csv")
        var n = 2
        while (f.exists()) { f = File(dir, "$safe ($n).csv"); n++ }
        return f
    }

    /**
     * 경로 이름(파일 이름)을 바꾼다. 같은 이름이 이미 있으면 번호를 붙인다. 바뀐 파일을, 실패하면 null 을 준다.
     * 날짜는 파일 수정 시각이라 이름을 바꿔도 목록 순서와 날짜가 그대로다. 기록 중인 경로도 바꿀 수 있다.
     */
    @Synchronized
    fun rename(f: File, name: String): File? {
        val safe = safeName(name)
        if (safe == f.nameWithoutExtension) return f
        val to = freeFile(safe)
        val time = f.lastModified()
        if (!f.renameTo(to)) return null
        forget(f); forget(to)
        to.setLastModified(time)
        if (out == f) {
            closeSink() // 다음 점은 새 이름으로 다시 열어 쓴다.
            out = to
            if (_recording.value) prefs().edit().putString("track_active", to.name).apply()
        }
        return to
    }

    /** 받아 온 경로를 화면에만 표시한다(기록 중이 아닐 때). */
    fun setView(pts: List<TrackPoint>) { if (!_recording.value) _points.value = pts }

    /**
     * 경로 파일을 지운다. 그 파일이 지금 지도에 올라와 있으면(동선을 저장하거나 '지도에 표시'를 누른 직후)
     * 화면의 선도 함께 내린다. 안 그러면 파일은 없는데 선만 지도에 남는다.
     */
    fun delete(f: File) {
        if (out == f && _recording.value) stop()
        val onScreen = viewShowsFile(_points.value, read(f))
        f.delete()
        forget(f)
        if (onScreen) _points.value = emptyList()
    }

    fun clearView() { if (!_recording.value) _points.value = emptyList() }
}

/** 지나온 경로를 되짚어 돌아가기: 현재 위치에서 가장 가까운 기록점의 '뒤쪽' 기록점을 다음 목표로 삼는다. */
object Backtrack {
    data class Guide(val targetLat: Double, val targetLon: Double, val distance: Double, val bearing: Double, val remainingToStart: Double)

    fun guide(fix: Fix, pts: List<TrackPoint>, lookBackMeters: Double = 40.0): Guide? {
        if (pts.size < 2) return null
        var nearest = 0
        var best = Double.MAX_VALUE
        pts.forEachIndexed { i, p ->
            val d = Geo.distance(fix.lat, fix.lon, p.lat, p.lon)
            if (d < best) { best = d; nearest = i }
        }
        // 가장 가까운 점에서 시작점 방향으로 lookBackMeters 만큼 거슬러 올라간 점을 목표로
        var idx = nearest
        var acc = 0.0
        while (idx > 0 && acc < lookBackMeters) {
            acc += Geo.distance(pts[idx].lat, pts[idx].lon, pts[idx - 1].lat, pts[idx - 1].lon)
            idx--
        }
        var remain = 0.0
        for (i in nearest downTo 1) remain += Geo.distance(pts[i].lat, pts[i].lon, pts[i - 1].lat, pts[i - 1].lon)
        val t = pts[idx]
        return Guide(t.lat, t.lon, Geo.distance(fix.lat, fix.lon, t.lat, t.lon),
            Geo.bearing(fix.lat, fix.lon, t.lat, t.lon), remain + best)
    }
}
