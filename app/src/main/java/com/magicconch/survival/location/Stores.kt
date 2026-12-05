package com.magicconch.survival.location

import android.content.Context; import com.magicconch.survival.SurvivalApp; import kotlinx.coroutines.flow.*; import org.json.*; import java.io.File
import java.text.SimpleDateFormat; import java.util.*

data class Waypoint(val id: String, val name: String, val lat: Double, val lon: Double, val alt: Double, val type: String, val time: Long)

object WaypointTypes {
    private val types = listOf("기본" to "📍", "물" to "💧", "캠프" to "⛺", "위험" to "⚠️", "구조·도움" to "🆘", "차량·집" to "🚗")
    val all = types.map { it.first }
    fun emoji(t: String) = types.firstOrNull { it.first == t }?.second ?: "📍"
}

class WaypointStore(ctx: Context) {
    private val file = File(ctx.filesDir, "waypoints.json")
    private val _items = MutableStateFlow(file.parse { JSONArray(it).let { a -> List(a.length()) { a.getJSONObject(it).run {
        Waypoint(getString("id"), getString("name"), getDouble("lat"), getDouble("lon"), optDouble("alt", 0.0), optString("type", "기본"), optLong("time"))
    } } } })
    val items: StateFlow<List<Waypoint>> = _items
    private fun update(f: (List<Waypoint>) -> List<Waypoint>) {
        _items.value = f(_items.value)
        file.writeText(JSONArray(_items.value.map { JSONObject(mapOf("id" to it.id, "name" to it.name, "lat" to it.lat, "lon" to it.lon, "alt" to it.alt, "type" to it.type, "time" to it.time)) }).toString())
    }
    fun add(name: String, lat: Double, lon: Double, alt: Double, type: String) =
        Waypoint(UUID.randomUUID().toString(), name, lat, lon, alt, type, System.currentTimeMillis()).also { w -> update { it + w } }
    fun remove(id: String) = update { l -> l.filterNot { it.id == id } }
}

/** 파일을 읽어 목록으로. 없거나 깨졌으면 빈 목록. */
private fun <T> File.parse(f: (String) -> List<T>): List<T> = runCatching { f(readText()) }.getOrDefault(emptyList())
private fun String.xml() = replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

data class TrackPoint(val lat: Double, val lon: Double, val alt: Double, val time: Long)

class TrackStore(private val ctx: Context) {
    private val dir = File(ctx.filesDir, "tracks").also { it.mkdirs() }
    private val prefs = ctx.getSharedPreferences("magic_conch", Context.MODE_PRIVATE)
    private val _points = MutableStateFlow<List<TrackPoint>>(emptyList())
    val points: StateFlow<List<TrackPoint>> = _points
    private val _recording = MutableStateFlow(false)
    val recording: StateFlow<Boolean> = _recording
    private var out: File? = prefs.getString("track_active", null)?.let { File(dir, it) }?.takeIf { it.exists() }
    init { out?.let { _points.value = read(it); _recording.value = true } }
    private fun read(f: File) = f.parse { t -> t.lines().mapNotNull { l -> l.split(",").takeIf { it.size >= 4 }?.let { TrackPoint(it[0].toDouble(), it[1].toDouble(), it[2].toDouble(), it[3].toLong()) } } }
    fun startNew() {
        val name = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".csv"
        out = File(dir, name).also { it.createNewFile() }
        prefs.edit().putString("track_active", name).apply()
        _points.value = emptyList(); _recording.value = true
    }
    fun append(p: TrackPoint) { (out ?: return).appendText("${p.lat},${p.lon},${p.alt},${p.time}\n"); _points.value += p }
    fun stop() { prefs.edit().remove("track_active").apply(); _recording.value = false }
    fun saved(): List<File> = dir.listFiles { f -> f.extension == "csv" }?.sortedByDescending { it.name } ?: emptyList()
    fun load(f: File) { _points.value = read(f) }
    fun delete(f: File) { if (out == f && _recording.value) stop(); f.delete() }
    fun clearView() { if (!_recording.value) _points.value = emptyList() }
    /** GPX 1.1: 웨이포인트(<wpt>)와 현재 트랙(<trk>)을 한 파일에 — OsmAnd·Organic Maps 호환. */
    fun exportGpx(name: String): File? {
        val pts = _points.value
        val wps = (ctx.applicationContext as SurvivalApp).waypoints.items.value
        if (pts.isEmpty() && wps.isEmpty()) return null
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        fun pt(tag: String, lat: Double, lon: Double, alt: Double, time: Long, extra: String = "") = "<$tag lat=\"$lat\" lon=\"$lon\"><ele>$alt</ele><time>${iso.format(Date(time))}</time>$extra</$tag>\n"
        return File(File(ctx.filesDir, "exports").also { it.mkdirs() }, "$name.gpx").apply {
            writeText(buildString {
                append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"MagicConch\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
                wps.forEach { append(pt("wpt", it.lat, it.lon, it.alt, it.time, "<name>${it.name.xml()}</name><type>${it.type.xml()}</type>")) }
                if (pts.isNotEmpty()) append("<trk><name>${name.xml()}</name><trkseg>\n${pts.joinToString("") { pt("trkpt", it.lat, it.lon, it.alt, it.time) }}</trkseg></trk>\n")
                append("</gpx>\n")
            })
        }
    }
}

object Backtrack {
    data class Guide(val targetLat: Double, val targetLon: Double, val distance: Double, val bearing: Double, val remainingToStart: Double)
    fun guide(fix: Fix, pts: List<TrackPoint>): Guide? {
        if (pts.size < 2) return null
        val nearest = pts.indices.minBy { Geo.distance(fix.lat, fix.lon, pts[it].lat, pts[it].lon) }
        val best = Geo.distance(fix.lat, fix.lon, pts[nearest].lat, pts[nearest].lon)
        val seg = { i: Int -> Geo.distance(pts[i].lat, pts[i].lon, pts[i - 1].lat, pts[i - 1].lon) }
        var (idx, acc) = nearest to 0.0
        while (idx > 0 && acc < 40.0) acc += seg(idx--)
        val t = pts[idx]
        return Guide(t.lat, t.lon, Geo.distance(fix.lat, fix.lon, t.lat, t.lon), Geo.bearing(fix.lat, fix.lon, t.lat, t.lon),
            (1..nearest).sumOf { seg(it) } + best)
    }
}
