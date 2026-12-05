package com.magicconch.survival.map

import android.content.Context; import android.graphics.Bitmap; import android.graphics.Color; import android.graphics.drawable.BitmapDrawable
import com.magicconch.survival.location.*; import org.mapsforge.core.graphics.Style; import org.mapsforge.core.model.*
import org.mapsforge.map.android.graphics.AndroidGraphicFactory; import org.mapsforge.map.android.util.AndroidUtil; import org.mapsforge.map.android.view.MapView
import org.mapsforge.map.datastore.MultiMapDataStore; import org.mapsforge.map.layer.Layer; import org.mapsforge.map.layer.overlay.*
import org.mapsforge.map.layer.renderer.TileRendererLayer; import org.mapsforge.map.reader.MapFile; import org.mapsforge.map.rendertheme.internal.MapsforgeThemes
import java.io.File; import android.graphics.Canvas as ACanvas; import android.graphics.Paint as APaint; import org.mapsforge.core.graphics.Bitmap as MfBitmap

class MapController(private val ctx: Context) {
    val mapView = MapView(ctx)
    private val gf = AndroidGraphicFactory.INSTANCE
    private val layers get() = mapView.layerManager.layers
    private val tileCache = AndroidUtil.createTileCache(ctx, "mapcache", mapView.model.displayModel.tileSize, 1f, mapView.model.frameBufferModel.overdrawFactor)
    private var rendererLayer: TileRendererLayer? = null; private var store: MultiMapDataStore? = null
    private var meMarker: Marker? = null; private var meCircle: Circle? = null
    private val wpLayers = ArrayList<Marker>()
    private var trackLine: Polyline? = null; private var targetLine: Polyline? = null
    var onLongPress: ((LatLong) -> Unit)? = null
    var onTapWaypoint: ((String) -> Unit)? = null
    private val touchLayer = object : Layer() {
        override fun draw(bb: BoundingBox, zoom: Byte, canvas: org.mapsforge.core.graphics.Canvas, topLeft: Point, rotation: Rotation) {}
        override fun onLongPress(tapLatLong: LatLong, layerXY: Point, tapXY: Point): Boolean { onLongPress?.invoke(tapLatLong); return true }
    }
    init {
        mapView.apply { isClickable = true; mapScaleBar.isVisible = true; setBuiltInZoomControls(false); setZoomLevelMin(4); setZoomLevelMax(20) }
        mapView.mapZoomControls?.isShowMapZoomControls = false
    }
    fun setMaps(files: List<File>) {
        rendererLayer?.let { layers.remove(it); it.onDestroy() }; rendererLayer = null
        store = files.filter { it.exists() }.takeIf { it.isNotEmpty() }?.let { valid ->
            MultiMapDataStore(MultiMapDataStore.DataPolicy.RETURN_ALL).also { multi ->
                valid.forEach { runCatching { multi.addMapDataStore(MapFile(it), false, false) } }
                rendererLayer = TileRendererLayer(tileCache, multi, mapView.model.mapViewPosition, gf)
                    .apply { setXmlRenderTheme(MapsforgeThemes.DEFAULT) }.also { layers.add(0, it) }
            }
        }
        layers.remove(touchLayer); layers.add(touchLayer)
        mapView.layerManager.redrawLayers()
    }
    fun mapCenter(): LatLong? = store?.boundingBox()?.centerPoint
    fun moveTo(p: LatLong, zoom: Int? = null) { mapView.setCenter(p); if (zoom != null) mapView.setZoomLevel(zoom.toByte()) }
    fun zoomBy(delta: Int) = mapView.setZoomLevel((mapView.model.mapViewPosition.zoomLevel + delta).coerceIn(4, 20).toByte())
    private fun paint(color: Int, width: Float = 0f, style: Style = Style.STROKE) =
        gf.createPaint().apply { setColor(color); setStrokeWidth(width); setStyle(style) }
    private fun line(old: Polyline?, paint: org.mapsforge.core.graphics.Paint, pts: List<LatLong>): Polyline? {
        old?.let { layers.remove(it) }
        return if (pts.size < 2) null else Polyline(paint, gf).also { it.latLongs.addAll(pts); layers.add(it) }
    }
    private fun icon(w: Int, h: Int, draw: ACanvas.(Float) -> Unit): MfBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        .also { ACanvas(it).draw(ctx.resources.displayMetrics.density) }.let { AndroidGraphicFactory.convertToBitmap(BitmapDrawable(ctx.resources, it)) }
    private fun aPaint(f: APaint.() -> Unit) = APaint(APaint.ANTI_ALIAS_FLAG).apply(f)
    fun updateMe(fix: Fix?) {
        if (fix == null) { listOf(meMarker, meCircle).forEach { l -> l?.let { layers.remove(it) } }; meMarker = null; meCircle = null; return }
        val ll = LatLong(fix.lat, fix.lon)
        val r = fix.accuracy.coerceIn(5f, 500f)
        val blue = { a: Int -> Color.argb(a, 33, 150, 243) }
        val c = meCircle?.apply { setLatLong(ll); setRadius(r) } ?: Circle(ll, r, paint(blue(40), style = Style.FILL), paint(blue(160), 2f)).also { meCircle = it; layers.add(it) }
        val s = (22 * ctx.resources.displayMetrics.density).toInt().coerceAtLeast(12)
        val m = meMarker?.apply { setLatLong(ll) } ?: Marker(ll, icon(s, s) { d ->
            drawCircle(s / 2f, s / 2f, s / 2f, aPaint { color = Color.WHITE })
            drawCircle(s / 2f, s / 2f, s / 2f - 3 * d, aPaint { color = blue(255) })
        }, 0, 0).also { meMarker = it; layers.add(it) }
        m.requestRedraw(); c.requestRedraw()
    }
    private fun pin(emoji: String, label: String): MfBitmap {
        val d = ctx.resources.displayMetrics.density
        val text = aPaint { textSize = 12 * d; color = Color.BLACK; isFakeBoldText = true }
        val lw = text.measureText(label).coerceAtMost(120 * d)
        val w = maxOf(lw + 10 * d, 40 * d).toInt()
        return icon(w, (56 * d).toInt()) {
            drawRoundRect(0f, 0f, w.toFloat(), 18 * d, 6 * d, 6 * d, aPaint { color = Color.argb(230, 255, 255, 255) })
            drawText(label.take(14), (w - lw) / 2f, 13 * d, text)
            val e = aPaint { textSize = 26 * d }
            drawText(emoji, (w - e.measureText(emoji)) / 2f, 46 * d, e)
        }
    }
    fun updateWaypoints(list: List<Waypoint>) {
        wpLayers.forEach { layers.remove(it) }; wpLayers.clear()
        list.forEach { w ->
            wpLayers += object : Marker(LatLong(w.lat, w.lon), pin(WaypointTypes.emoji(w.type), w.name), 0, -28) {
                override fun onTap(tapLatLong: LatLong, layerXY: Point, tapXY: Point) =
                    contains(layerXY, tapXY, mapView).also { if (it) onTapWaypoint?.invoke(w.id) }
            }.also { layers.add(it) }
        }
        mapView.layerManager.redrawLayers()
    }
    fun updateTrack(points: List<TrackPoint>) { trackLine = line(trackLine, paint(Color.argb(220, 255, 87, 34), 6f), points.map { LatLong(it.lat, it.lon) }) }
    fun updateTargetLine(from: Fix?, to: LatLong?) {
        val p = paint(Color.argb(230, 233, 30, 99), 5f).apply { setDashPathEffect(floatArrayOf(14f, 10f)) }
        targetLine = line(targetLine, p, if (from == null || to == null) emptyList() else listOf(LatLong(from.lat, from.lon), to))
    }
    fun destroy() { mapView.destroyAll(); AndroidGraphicFactory.clearResourceMemoryCache(); tileCache.destroy() }
}
