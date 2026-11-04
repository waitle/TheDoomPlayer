package com.magicconch.survival.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color
import android.graphics.Paint as AndroidPaint
import android.graphics.drawable.BitmapDrawable
import com.magicconch.survival.location.Fix
import com.magicconch.survival.location.TrackPoint
import com.magicconch.survival.location.Waypoint
import com.magicconch.survival.location.WaypointTypes
import org.mapsforge.core.graphics.Style
import org.mapsforge.core.model.BoundingBox
import org.mapsforge.core.model.LatLong
import org.mapsforge.core.model.Point
import org.mapsforge.core.model.Rotation
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import org.mapsforge.map.android.util.AndroidUtil
import org.mapsforge.map.android.view.MapView
import org.mapsforge.map.datastore.MapDataStore
import org.mapsforge.map.datastore.MultiMapDataStore
import org.mapsforge.map.layer.Layer
import org.mapsforge.map.layer.cache.TileCache
import org.mapsforge.map.layer.overlay.Circle
import org.mapsforge.map.layer.overlay.Marker
import org.mapsforge.map.layer.overlay.Polyline
import org.mapsforge.map.layer.renderer.TileRendererLayer
import org.mapsforge.map.reader.MapFile
import org.mapsforge.map.rendertheme.internal.MapsforgeThemes
import java.io.File

/** Mapsforge MapView 를 감싸 Compose 쪽에서 쓰기 쉽게 만든 컨트롤러. */
class MapController(private val ctx: Context) {
    val mapView = MapView(ctx)
    private var tileCache: TileCache? = null
    private var rendererLayer: TileRendererLayer? = null
    private var store: MultiMapDataStore? = null
    private val gf = AndroidGraphicFactory.INSTANCE

    private var meMarker: Marker? = null
    private var meCircle: Circle? = null
    private val wpLayers = ArrayList<Marker>()
    private var trackLine: Polyline? = null
    private var targetLine: Polyline? = null
    private var touchLayer: Layer? = null

    var onLongPress: ((LatLong) -> Unit)? = null
    var onTapWaypoint: ((String) -> Unit)? = null
    private var wpById: Map<String, Waypoint> = emptyMap()

    var hasMap = false
        private set

    init {
        mapView.isClickable = true
        mapView.mapScaleBar.isVisible = true
        mapView.setBuiltInZoomControls(false)
        mapView.mapZoomControls?.isShowMapZoomControls = false
        mapView.setZoomLevelMin(4)
        mapView.setZoomLevelMax(20)
        val ts = mapView.model.displayModel.tileSize
        tileCache = AndroidUtil.createTileCache(ctx, "mapcache", ts, 1f, mapView.model.frameBufferModel.overdrawFactor)

        // 길게 누르기/탭을 받는 투명 레이어
        touchLayer = object : Layer() {
            override fun draw(bb: BoundingBox, zoom: Byte, canvas: org.mapsforge.core.graphics.Canvas, topLeft: Point, rotation: Rotation) {}
            override fun onLongPress(tapLatLong: LatLong, layerXY: Point, tapXY: Point): Boolean {
                onLongPress?.invoke(tapLatLong); return true
            }
        }
    }

    /** 설치된 지도 파일들로 렌더 레이어를 (재)구성한다. */
    fun setMaps(files: List<File>) {
        val layers = mapView.layerManager.layers
        rendererLayer?.let { layers.remove(it); it.onDestroy() }
        rendererLayer = null
        store = null
        hasMap = false
        val valid = files.filter { it.exists() }
        if (valid.isNotEmpty()) {
            val multi = MultiMapDataStore(MultiMapDataStore.DataPolicy.RETURN_ALL)
            valid.forEach { runCatching { multi.addMapDataStore(MapFile(it), false, false) } }
            store = multi
            val r = TileRendererLayer(tileCache, multi as MapDataStore, mapView.model.mapViewPosition, gf)
            r.setXmlRenderTheme(MapsforgeThemes.DEFAULT)
            layers.add(0, r)
            rendererLayer = r
            hasMap = true
        }
        // 상위 레이어 재정렬
        touchLayer?.let { layers.remove(it) }
        touchLayer?.let { layers.add(it) }
        mapView.layerManager.redrawLayers()
    }

    fun mapCenter(): LatLong? = store?.boundingBox()?.centerPoint

    fun moveTo(p: LatLong, zoom: Int? = null) {
        mapView.setCenter(p)
        if (zoom != null) mapView.setZoomLevel(zoom.toByte())
    }

    fun currentCenter(): LatLong = mapView.model.mapViewPosition.center
    fun currentZoom(): Int = mapView.model.mapViewPosition.zoomLevel.toInt()

    fun zoomBy(delta: Int) {
        val z = (currentZoom() + delta).coerceIn(4, 20)
        mapView.setZoomLevel(z.toByte())
    }

    fun updateMe(fix: Fix?) {
        val layers = mapView.layerManager.layers
        if (fix == null) {
            meMarker?.let { layers.remove(it) }; meCircle?.let { layers.remove(it) }
            meMarker = null; meCircle = null
            return
        }
        val ll = LatLong(fix.lat, fix.lon)
        if (meCircle == null) {
            val fill = gf.createPaint().apply { setColor(Color.argb(40, 33, 150, 243)); setStyle(Style.FILL) }
            val stroke = gf.createPaint().apply { setColor(Color.argb(160, 33, 150, 243)); setStrokeWidth(2f); setStyle(Style.STROKE) }
            meCircle = Circle(ll, fix.accuracy.coerceIn(5f, 500f), fill, stroke)
            layers.add(meCircle)
        } else {
            meCircle!!.setLatLong(ll); meCircle!!.setRadius(fix.accuracy.coerceIn(5f, 500f))
        }
        if (meMarker == null) {
            meMarker = Marker(ll, Icons.dot(ctx, Color.rgb(33, 150, 243), 22), 0, 0)
            layers.add(meMarker)
        } else meMarker!!.setLatLong(ll)
        meMarker!!.requestRedraw(); meCircle!!.requestRedraw()
    }

    fun updateWaypoints(list: List<Waypoint>) {
        val layers = mapView.layerManager.layers
        wpLayers.forEach { layers.remove(it) }
        wpLayers.clear()
        wpById = list.associateBy { it.id }
        list.forEach { w ->
            val m = object : Marker(LatLong(w.lat, w.lon), Icons.pin(ctx, WaypointTypes.emoji(w.type), w.name), 0, -28) {
                override fun onTap(tapLatLong: LatLong, layerXY: Point, tapXY: Point): Boolean {
                    if (contains(layerXY, tapXY, mapView)) { onTapWaypoint?.invoke(w.id); return true }
                    return false
                }
            }
            layers.add(m); wpLayers += m
        }
        mapView.layerManager.redrawLayers()
    }

    fun updateTrack(points: List<TrackPoint>) {
        val layers = mapView.layerManager.layers
        trackLine?.let { layers.remove(it) }
        trackLine = null
        if (points.size < 2) return
        val paint = gf.createPaint().apply { setColor(Color.argb(220, 255, 87, 34)); setStrokeWidth(6f); setStyle(Style.STROKE) }
        val line = Polyline(paint, gf)
        points.forEach { line.latLongs.add(LatLong(it.lat, it.lon)) }
        trackLine = line
        layers.add(line)
    }

    /** 내 위치 → 목표(웨이포인트 또는 되돌아가기 지점) 점선 */
    fun updateTargetLine(from: Fix?, to: LatLong?) {
        val layers = mapView.layerManager.layers
        targetLine?.let { layers.remove(it) }
        targetLine = null
        if (from == null || to == null) return
        val paint = gf.createPaint().apply {
            setColor(Color.argb(230, 233, 30, 99)); setStrokeWidth(5f); setStyle(Style.STROKE); setDashPathEffect(floatArrayOf(14f, 10f))
        }
        val line = Polyline(paint, gf)
        line.latLongs.add(LatLong(from.lat, from.lon)); line.latLongs.add(to)
        targetLine = line
        layers.add(line)
    }

    fun destroy() {
        mapView.destroyAll()
        AndroidGraphicFactory.clearResourceMemoryCache()
        tileCache?.destroy()
    }
}

private object Icons {
    private fun toMf(ctx: Context, bmp: Bitmap) = AndroidGraphicFactory.convertToBitmap(BitmapDrawable(ctx.resources, bmp))

    fun dot(ctx: Context, color: Int, dp: Int): org.mapsforge.core.graphics.Bitmap {
        val d = ctx.resources.displayMetrics.density
        val s = (dp * d).toInt().coerceAtLeast(12)
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = AndroidCanvas(bmp)
        val p = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG)
        p.color = Color.WHITE; c.drawCircle(s / 2f, s / 2f, s / 2f, p)
        p.color = color; c.drawCircle(s / 2f, s / 2f, s / 2f - 3 * d, p)
        return toMf(ctx, bmp)
    }

    fun pin(ctx: Context, emoji: String, label: String): org.mapsforge.core.graphics.Bitmap {
        val d = ctx.resources.displayMetrics.density
        val text = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply { textSize = 12 * d; color = Color.BLACK; isFakeBoldText = true }
        val lw = text.measureText(label).coerceAtMost(120 * d)
        val w = (maxOf(lw + 10 * d, 40 * d)).toInt()
        val h = (56 * d).toInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = AndroidCanvas(bmp)
        val bg = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG)
        bg.color = Color.argb(230, 255, 255, 255)
        c.drawRoundRect(0f, 0f, w.toFloat(), 18 * d, 6 * d, 6 * d, bg)
        c.drawText(label.take(14), (w - lw) / 2f, 13 * d, text)
        val e = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply { textSize = 26 * d }
        c.drawText(emoji, (w - e.measureText(emoji)) / 2f, 46 * d, e)
        return toMf(ctx, bmp)
    }
}
