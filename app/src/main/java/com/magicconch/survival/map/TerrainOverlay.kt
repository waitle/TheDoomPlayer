package com.magicconch.survival.map

import android.graphics.Bitmap
import android.graphics.Color
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngQuad
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.ImageSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/** Sample centres are 50 m apart; MapLibre wants clockwise image *edges* starting at NW. */
internal object TerrainRasterGrid {
    fun corners(origin: TerrainAnalysis.Point): List<TerrainAnalysis.Point> {
        val edge = TerrainAnalysis.RADIUS + 0.5
        return listOf(-edge to edge, edge to edge, edge to -edge, -edge to -edge).map { (x, y) ->
            val p = TerrainAnalysis.gridPoint(origin, x, y)
            // Keep corners in the same world copy when the patch crosses the date line.
            val dl = (p.lon - origin.lon + 540.0) % 360.0 - 180.0
            p.copy(lon = origin.lon + dl)
        }
    }

    fun pixels(area: TerrainAnalysis.Area, walking: Boolean): IntArray {
        val n = TerrainAnalysis.WIDTH
        return IntArray(n * n) { pixel ->
            val k = (n - 1 - pixel / n) * n + pixel % n
            if (walking) when {
                area.minutes[k] <= 10.0 -> 0xFF22885D.toInt()
                area.minutes[k] <= 20.0 -> 0xFFE3AB49.toInt()
                area.minutes[k] <= 30.0 -> 0xFFA35F31.toInt()
                else -> 0
            } else when (area.sight[k].toInt()) {
                1 -> 0xFF22885D.toInt()
                0 -> 0xFF825645.toInt()
                else -> 0
            }
        }
    }
}

/** Retains the selection and result while a new basemap style is loading. */
internal class TerrainOverlay {
    private var origin: TerrainAnalysis.Point? = null
    private var target: TerrainAnalysis.Point? = null
    private var area: TerrainAnalysis.Area? = null
    private var visible: Boolean? = null
    private var walking = false

    fun update(style: Style?, origin: TerrainAnalysis.Point?, target: TerrainAnalysis.Point?,
               area: TerrainAnalysis.Area?, profile: TerrainAnalysis.Profile?, walking: Boolean) {
        val resultChanged = this.area !== area || this.origin != origin
        val lineChanged = resultChanged || this.target != target || visible != profile?.visible
        val imageChanged = resultChanged || this.walking != walking
        this.origin = origin
        this.target = target
        this.area = area
        visible = profile?.visible
        this.walking = walking
        if (style == null || (!lineChanged && !imageChanged)) return
        if (origin == null && target == null) {
            detach(style)
            return
        }
        if (lineChanged) drawSelection(style)
        if (imageChanged) drawRaster(style)
    }

    fun attach(style: Style) {
        if (origin == null && target == null) return
        drawSelection(style)
        drawRaster(style)
    }

    private fun detach(s: Style) {
        removeRaster(s)
        for (layer in listOf(LABELS, DOTS, PATH)) if (s.getLayer(layer) != null) s.removeLayer(layer)
        for (source in listOf(POINTS, PATH_SOURCE)) if (s.getSource(source) != null) s.removeSource(source)
    }

    private fun removeRaster(s: Style) {
        if (s.getLayer(IMAGE) != null) s.removeLayer(IMAGE)
        if (s.getSource(IMAGE_SOURCE) != null) s.removeSource(IMAGE_SOURCE)
    }

    private fun drawRaster(s: Style) {
        val point = origin
        val result = area
        if (point == null || result == null) { removeRaster(s); return }
        val corners = TerrainRasterGrid.corners(point).map { LatLng(it.lat, it.lon) }
        val quad = LatLngQuad(corners[0], corners[1], corners[2], corners[3])
        val n = TerrainAnalysis.WIDTH
        val bitmap = Bitmap.createBitmap(TerrainRasterGrid.pixels(result, walking), n, n, Bitmap.Config.ARGB_8888)
        val src = s.getSourceAs<ImageSource>(IMAGE_SOURCE)
        if (src == null) {
            s.addSource(ImageSource(IMAGE_SOURCE, quad, bitmap))
            val layer = RasterLayer(IMAGE, IMAGE_SOURCE).withProperties(
                rasterOpacity(0.55f), rasterResampling("nearest"), rasterFadeDuration(0f))
            val below = s.layers.firstOrNull { it is SymbolLayer || it.id == PATH }
            if (below == null) s.addLayer(layer) else s.addLayerBelow(layer, below.id)
        } else {
            src.setCoordinates(quad)
            src.setImage(bitmap)
        }
    }

    private fun drawSelection(s: Style) {
        val ink = Expression.toColor(Expression.get("ink"))
        if (s.getSource(PATH_SOURCE) == null) {
            s.addSource(GeoJsonSource(PATH_SOURCE))
            s.addLayer(LineLayer(PATH, PATH_SOURCE).withProperties(lineColor(ink), lineWidth(3f),
                lineDasharray(arrayOf(3f, 1.5f))))
            s.addSource(GeoJsonSource(POINTS))
            s.addLayer(CircleLayer(DOTS, POINTS).withProperties(circleColor(ink), circleRadius(10f),
                circleStrokeWidth(2f), circleStrokeColor(Color.WHITE)))
            s.addLayer(SymbolLayer(LABELS, POINTS).withProperties(textField(Expression.get("label")),
                textSize(12f), textFont(arrayOf("NotoSans-Bold")), textColor(Color.WHITE),
                textAllowOverlap(true), textIgnorePlacement(true)))
        }
        fun geo(p: TerrainAnalysis.Point) = Point.fromLngLat(p.lon, p.lat)
        fun marker(p: TerrainAnalysis.Point, label: String, color: String) = Feature.fromGeometry(geo(p)).apply {
            addStringProperty("label", label)
            addStringProperty("ink", color)
        }
        val a = origin
        val b = target
        val points = buildList {
            area?.high?.takeIf { it != a && it != b }?.let { add(marker(it, "▲", "#774F14")) }
            if (a != null) add(marker(a, "A", "#176EBC"))
            if (b != null) add(marker(b, "B", "#B9462B"))
        }
        val lines = if (a == null || b == null || a == b) emptyList() else listOf(
            Feature.fromGeometry(LineString.fromLngLats(listOf(geo(a), geo(b)))).apply {
                addStringProperty("ink", when (visible) { true -> "#22885D"; false -> "#B9462B"; null -> "#23689C" })
            })
        s.getSourceAs<GeoJsonSource>(PATH_SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(lines))
        s.getSourceAs<GeoJsonSource>(POINTS)?.setGeoJson(FeatureCollection.fromFeatures(points))
    }

    private companion object {
        const val IMAGE_SOURCE = "terrain-analysis-image-source"
        const val IMAGE = "terrain-analysis-raster"
        const val PATH_SOURCE = "terrain-analysis-line-source"
        const val PATH = "terrain-analysis-line"
        const val POINTS = "terrain-analysis-points"
        const val DOTS = "terrain-analysis-markers"
        const val LABELS = "terrain-analysis-labels"
    }
}
