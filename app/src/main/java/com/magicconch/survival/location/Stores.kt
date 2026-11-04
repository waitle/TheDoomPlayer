package com.magicconch.survival.location

import android.content.Context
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
}

/** 웨이포인트를 앱 내부 JSON 파일로 저장. */
class WaypointStore(ctx: Context) {
    private val file = File(ctx.filesDir, "waypoints.json")
    private val _items = MutableStateFlow<List<Waypoint>>(load())
    val items: StateFlow<List<Waypoint>> = _items

    private fun load(): List<Waypoint> = runCatching {
        val arr = JSONArray(file.readText())
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Waypoint(o.getString("id"), o.getString("name"), o.getDouble("lat"), o.getDouble("lon"),
                o.optDouble("alt", 0.0), o.optString("type", "기본"), o.optLong("time"))
        }
    }.getOrDefault(emptyList())

    private fun save() {
        val arr = JSONArray()
        _items.value.forEach {
            arr.put(JSONObject().put("id", it.id).put("name", it.name).put("lat", it.lat).put("lon", it.lon)
                .put("alt", it.alt).put("type", it.type).put("time", it.time))
        }
        file.writeText(arr.toString())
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
}

data class TrackPoint(val lat: Double, val lon: Double, val alt: Double, val time: Long)

/** 이동 경로(브레드크럼). 점마다 CSV 한 줄씩 즉시 기록해 앱이 죽어도 남는다. */
class TrackStore(private val ctx: Context) {
    private val dir = File(ctx.filesDir, "tracks").also { it.mkdirs() }
    private val _points = MutableStateFlow<List<TrackPoint>>(emptyList())
    val points: StateFlow<List<TrackPoint>> = _points
    private val _recording = MutableStateFlow(false)
    val recording: StateFlow<Boolean> = _recording
    private var out: File? = null

    init {
        val prefs = ctx.getSharedPreferences("magic_conch", Context.MODE_PRIVATE)
        val active = prefs.getString("track_active", null)
        if (active != null) {
            val f = File(dir, active)
            if (f.exists()) { out = f; _points.value = read(f); _recording.value = true }
        }
    }

    private fun prefs() = ctx.getSharedPreferences("magic_conch", Context.MODE_PRIVATE)

    private fun read(f: File): List<TrackPoint> = runCatching {
        f.readLines().mapNotNull { l ->
            val p = l.split(",")
            if (p.size < 4) null else TrackPoint(p[0].toDouble(), p[1].toDouble(), p[2].toDouble(), p[3].toLong())
        }
    }.getOrDefault(emptyList())

    fun startNew() {
        val name = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".csv"
        out = File(dir, name).also { it.createNewFile() }
        prefs().edit().putString("track_active", name).apply()
        _points.value = emptyList()
        _recording.value = true
    }

    fun append(p: TrackPoint) {
        val f = out ?: return
        f.appendText("${p.lat},${p.lon},${p.alt},${p.time}\n")
        _points.value = _points.value + p
    }

    fun stop() {
        prefs().edit().remove("track_active").apply()
        _recording.value = false
    }

    /** 저장된 트랙 목록(최신순) */
    fun saved(): List<File> = dir.listFiles { f -> f.extension == "csv" }?.sortedByDescending { it.name } ?: emptyList()

    fun load(f: File) { _points.value = read(f) }

    fun delete(f: File) { if (out == f && _recording.value) stop(); f.delete() }

    fun clearView() { if (!_recording.value) _points.value = emptyList() }

    /** 현재 보이는 트랙을 GPX 로 내보낸다. */
    fun exportGpx(name: String = "track"): File? {
        val pts = _points.value
        if (pts.isEmpty()) return null
        val exports = File(ctx.filesDir, "exports").also { it.mkdirs() }
        val f = File(exports, "$name.gpx")
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        f.bufferedWriter().use { w ->
            w.write("""<?xml version="1.0" encoding="UTF-8"?>""" + "\n")
            w.write("""<gpx version="1.1" creator="MagicConch" xmlns="http://www.topografix.com/GPX/1/1"><trk><name>$name</name><trkseg>""" + "\n")
            pts.forEach { p ->
                w.write("""<trkpt lat="${p.lat}" lon="${p.lon}"><ele>${p.alt}</ele><time>${iso.format(Date(p.time))}</time></trkpt>""" + "\n")
            }
            w.write("</trkseg></trk></gpx>\n")
        }
        return f
    }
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
