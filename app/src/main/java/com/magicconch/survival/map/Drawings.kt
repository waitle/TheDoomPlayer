package com.magicconch.survival.map

import android.content.Context
import android.net.Uri
import android.util.Xml
import com.magicconch.survival.R
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.data.SafeFile
import com.magicconch.survival.i18n.localized
import com.magicconch.survival.location.TrackPoint
import com.magicconch.survival.location.Waypoint
import com.magicconch.survival.location.WaypointTypes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class GeoPt(val lat: Double, val lon: Double)

/** 지도 위에 손으로 그린 선. [color] 는 ARGB, [time] 은 그린 때(예전에 저장한 그림은 0), [name] 은 붙인 이름(없으면 빈 문자열). */
data class Stroke(val id: String, val color: Int, val width: Float, val points: List<GeoPt>, val time: Long = 0L, val name: String = "")

/** 그림을 앱 내부 JSON 파일로 저장한다. */
class DrawingStore(ctx: Context) {
    private val file = File(ctx.filesDir, "drawings.json")
    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<Stroke>> = _items

    private fun load(): List<Stroke> = SafeFile.loadList(file) { text ->
        val arr = JSONArray(text)
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            val pts = o.getJSONArray("p")
            Stroke(o.getString("id"), o.getInt("c"), o.optDouble("w", 6.0).toFloat(),
                (0 until pts.length()).map { i -> pts.getJSONArray(i).let { a -> GeoPt(a.getDouble(0), a.getDouble(1)) } },
                o.optLong("t", 0L), o.optString("n", ""))
        }
    }

    private fun save() {
        val arr = JSONArray()
        _items.value.forEach { s ->
            val pts = JSONArray()
            s.points.forEach { pts.put(JSONArray().put(it.lat).put(it.lon)) }
            arr.put(JSONObject().put("id", s.id).put("c", s.color).put("w", s.width.toDouble()).put("t", s.time).put("n", s.name).put("p", pts))
        }
        SafeFile.writeAtomic(file, arr.toString())
    }

    fun add(color: Int, width: Float, points: List<GeoPt>) {
        if (points.size < 2) return
        _items.value = _items.value + Stroke(UUID.randomUUID().toString(), color, width, points, System.currentTimeMillis())
        save()
    }

    /** 그림에 이름을 붙인다. */
    fun rename(id: String, name: String) {
        if (_items.value.none { it.id == id }) return
        _items.value = _items.value.map { if (it.id == id) it.copy(name = name) else it }
        save()
    }

    /** 그림 하나를 지운다. */
    fun remove(id: String) {
        if (_items.value.none { it.id == id }) return
        _items.value = _items.value.filterNot { it.id == id }
        save()
    }

    fun undo() {
        if (_items.value.isEmpty()) return
        _items.value = _items.value.dropLast(1)
        save()
    }

    fun clear() { _items.value = emptyList(); save() }
}

/** 지도 데이터(웨이포인트·보이는 경로·그림)를 GPX 1.1 로 내보내고 가져온다. 다른 지도 앱과도 호환된다. */
object GpxIO {
    private const val DRAW_PREFIX = "draw:"

    class Counts(val waypoints: Int, val strokes: Int, val trackPoints: Int) {
        val empty get() = waypoints == 0 && strokes == 0 && trackPoints == 0
        fun describe(ctx: Context): String = ctx.localized().getString(R.string.mp_counts, waypoints, strokes, trackPoints)
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** 이름 붙은 경로(저장된 경로·수동 동선) 하나. */
    class NamedRoute(val name: String, val points: List<TrackPoint>)

    fun export(
        ctx: Context, waypoints: List<Waypoint>, track: List<TrackPoint>, strokes: List<Stroke>,
        routes: List<NamedRoute> = emptyList(),
    ): File? {
        if (waypoints.isEmpty() && track.isEmpty() && strokes.isEmpty() && routes.none { it.points.isNotEmpty() }) return null
        val dir = File(ctx.filesDir, "exports").also { it.mkdirs() }
        val f = File(dir, "magicconch_" + SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date()) + ".gpx")
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        f.bufferedWriter().use { w ->
            w.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            w.write("<gpx version=\"1.1\" creator=\"MagicConch\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
            waypoints.forEach {
                w.write("<wpt lat=\"${it.lat}\" lon=\"${it.lon}\"><ele>${it.alt}</ele><time>${iso.format(Date(it.time))}</time>" +
                    "<name>${esc(it.name)}</name><sym>${esc(it.type)}</sym></wpt>\n")
            }
            if (track.isNotEmpty()) {
                w.write("<trk><name>${esc(ctx.localized().getString(R.string.mp_gpx_track_name))}</name><trkseg>\n")
                track.forEach { p -> w.write("<trkpt lat=\"${p.lat}\" lon=\"${p.lon}\"><ele>${p.alt}</ele><time>${iso.format(Date(p.time))}</time></trkpt>\n") }
                w.write("</trkseg></trk>\n")
            }
            routes.forEach { r ->
                if (r.points.isEmpty()) return@forEach
                w.write("<trk><name>${esc(r.name)}</name><trkseg>\n")
                r.points.forEach { p -> w.write("<trkpt lat=\"${p.lat}\" lon=\"${p.lon}\"><ele>${p.alt}</ele><time>${iso.format(Date(p.time))}</time></trkpt>\n") }
                w.write("</trkseg></trk>\n")
            }
            strokes.forEachIndexed { i, s ->
                // 그림은 이름에 색(RGB)과 굵기를 실은 트랙으로 저장한다. 다른 앱에서는 평범한 선으로 보인다.
                val rgb = "%06X".format(s.color and 0xFFFFFF)
                w.write("<trk><name>$DRAW_PREFIX$rgb:${s.width.toInt()}:${i + 1}</name><trkseg>\n")
                s.points.forEach { p -> w.write("<trkpt lat=\"${p.lat}\" lon=\"${p.lon}\"></trkpt>\n") }
                w.write("</trkseg></trk>\n")
            }
            w.write("</gpx>\n")
        }
        return f
    }

    /** GPX 를 읽어 앱에 합친다. 이미 같은 이름·같은 자리의 웨이포인트는 건너뛴다. */
    fun import(app: SurvivalApp, uri: Uri): Counts? = runCatching {
        val parser = Xml.newPullParser()
        app.contentResolver.openInputStream(uri)!!.use { input ->
            parser.setInput(input, null)
            val loc = app.localized()
            val defaultWpName = loc.getString(R.string.mp_wp_default)
            val defaultRouteName = loc.getString(R.string.mp_route_received)
            val wpts = ArrayList<Waypoint>()
            val strokes = ArrayList<Stroke>()
            val trackPts = ArrayList<TrackPoint>()
            val namedRoutes = ArrayList<Pair<String, List<TrackPoint>>>()

            var inWpt = false
            var inTrk = false
            var trkName = ""
            var cur = ArrayList<GeoPt>()
            val alts = ArrayList<Double>()
            var wLat = 0.0
            var wLon = 0.0
            var wName = ""
            var wSym = "기본"
            var wEle = 0.0
            var tag = ""
            var ptLat = 0.0
            var ptLon = 0.0
            var ptEle = 0.0
            var ev = parser.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                when (ev) {
                    XmlPullParser.START_TAG -> {
                        tag = parser.name
                        when (tag) {
                            "wpt" -> { inWpt = true; wLat = parser.getAttributeValue(null, "lat").toDouble(); wLon = parser.getAttributeValue(null, "lon").toDouble(); wName = ""; wSym = "기본"; wEle = 0.0 }
                            "trk", "rte" -> { inTrk = true; trkName = ""; cur = ArrayList(); alts.clear() }
                            "trkpt", "rtept" -> { ptLat = parser.getAttributeValue(null, "lat").toDouble(); ptLon = parser.getAttributeValue(null, "lon").toDouble(); ptEle = 0.0 }
                        }
                    }
                    XmlPullParser.TEXT -> {
                        val t = parser.text.trim()
                        if (t.isNotEmpty()) when {
                            inWpt && tag == "name" -> wName = t
                            inWpt && tag == "sym" -> wSym = t
                            inWpt && tag == "ele" -> wEle = t.toDoubleOrNull() ?: 0.0
                            inTrk && tag == "name" && cur.isEmpty() && trkName.isEmpty() -> trkName = t
                            inTrk && tag == "ele" -> ptEle = t.toDoubleOrNull() ?: 0.0
                        }
                    }
                    XmlPullParser.END_TAG -> when (parser.name) {
                        "wpt" -> { inWpt = false; wpts += Waypoint(UUID.randomUUID().toString(), wName.ifBlank { defaultWpName }, wLat, wLon, wEle,
                            if (wSym in WaypointTypes.all) wSym else "기본", System.currentTimeMillis()) }
                        "trkpt", "rtept" -> { cur.add(GeoPt(ptLat, ptLon)); alts.add(ptEle) }
                        "trk", "rte" -> {
                            inTrk = false
                            if (trkName.startsWith(DRAW_PREFIX)) {
                                val parts = trkName.removePrefix(DRAW_PREFIX).split(":")
                                val rgb = parts.getOrNull(0)?.toIntOrNull(16) ?: 0xFF5722
                                val width = parts.getOrNull(1)?.toFloatOrNull() ?: 6f
                                if (cur.size >= 2) strokes += Stroke(UUID.randomUUID().toString(), (0xFF shl 24) or rgb, width, cur)
                            } else {
                                val now = System.currentTimeMillis()
                                val pts = cur.mapIndexed { i, g -> TrackPoint(g.lat, g.lon, alts.getOrElse(i) { 0.0 }, now) }
                                trackPts += pts
                                if (pts.size >= 2) namedRoutes += trkName.ifBlank { defaultRouteName } to pts
                            }
                        }
                    }
                }
                ev = parser.next()
            }

            val existing = app.waypoints.items.value
            var addedW = 0
            wpts.forEach { n ->
                val dup = existing.any { it.name == n.name && Math.abs(it.lat - n.lat) < 1e-5 && Math.abs(it.lon - n.lon) < 1e-5 }
                if (!dup) { app.waypoints.add(n.name, n.lat, n.lon, n.alt, n.type); addedW++ }
            }
            strokes.forEach { app.drawings.add(it.color, it.width, it.points) }
            // 받은 경로는 '저장된 경로' 목록에 이름을 붙여 보관하고, 마지막 것을 화면에 올린다.
            namedRoutes.forEach { (n, pts) -> app.tracks.saveRoute(n, pts) }
            if (trackPts.isNotEmpty()) app.tracks.setView(namedRoutes.lastOrNull()?.second ?: trackPts)
            Counts(addedW, strokes.size, trackPts.size)
        }
    }.getOrNull()
}
