package com.magicconch.survival.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import com.magicconch.survival.beacon.Sighting
import com.magicconch.survival.location.Fix
import com.magicconch.survival.location.TrackPoint
import com.magicconch.survival.location.Waypoint
import com.magicconch.survival.location.WaypointTypes
import com.magicconch.survival.power.PowerPolicy
import com.magicconch.survival.ui.ageText
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.gestures.MoveGestureDetector
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.layers.TransitionOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * MapLibre MapView 를 감싸 Compose 쪽에서 쓰기 쉽게 만든 컨트롤러.
 * 지도 그림은 GPU 가 벡터 타일(PMTiles)을 바로 그리고, 내 위치·장소·선은 GeoJSON 레이어로 얹는다.
 * 배율은 화면 쪽에서 쓰던 값(256px 타일 기준)을 그대로 받고, 안에서 MapLibre 배율(512px 기준, 1 작다)로 바꾼다.
 */
class MapController(private val ctx: Context, powerSaver: Boolean = false) {
    val mapView: MapView
    private var map: MapLibreMap? = null
    private var style: Style? = null
    private val terrainOverlay = TerrainOverlay()
    private var styleJson: String? = null
    private var saver = powerSaver
    private var mapFiles: List<File> = emptyList()
    private var bounds: List<PmTiles.Header> = emptyList()
    private val template: String by lazy { ctx.assets.open("map/style.json").use { it.readBytes().toString(Charsets.UTF_8) } }
    private val lang: String get() = ctx.resources.configuration.locales[0].language
    private val scaleBar: ScaleBarView
    private var started = false

    private var center = LatLong(37.5665, 126.9780)
    private var zoom = 9

    var onLongPress: ((LatLong) -> Unit)? = null
    /** 사용자가 손가락으로 지도를 움직였을 때. 내 위치 따라가기를 풀 때 쓴다. */
    var onUserPan: (() -> Unit)? = null
    /** 지도의 빈 곳을 짧게 눌렀을 때(마커 위가 아닐 때). 동선 직접 찍기에 쓴다. */
    var onMapTap: ((LatLong) -> Unit)? = null
    internal var onTerrainTap: ((LatLong) -> Unit)? = null
    var onTapWaypoint: ((String) -> Unit)? = null
    var onTapBeacon: ((Int) -> Unit)? = null
    var onTapPoi: ((Int) -> Unit)? = null
    /** 늘 올려 두는 안전 시설 핀([updateSafety])을 눌렀을 때. */
    var onTapSafety: ((PoiHit) -> Unit)? = null
    /** 손으로 그린 선을 눌렀을 때(그림 id). */
    var onTapDrawing: ((String) -> Unit)? = null
    /** 화면에 보이는 경로 선을 눌렀을 때. */
    var onTapTrack: (() -> Unit)? = null
    /** 그리기 펜으로 한 획을 마쳤을 때. 점은 손가락이 지나간 자리의 위경도다. */
    var onStrokeDone: ((List<LatLong>) -> Unit)? = null
    private var cameraCallback: (() -> Unit)? = null

    /** 지도에 그리지 않을 범례. */
    var hiddenPoi: Set<LegendItem> = emptySet()
        private set

    var hasMap = false
        private set

    /** 회전·글자 크기·어두운 지도·음영기복 설정. [setDisplay] 로 바꾼다. */
    var display = MapDisplay()
        private set
    /** 실제로 그리는 표시 설정. 절전 중에는 사용자가 고른 값은 그대로 두고 어두운 지도로만 그린다. */
    private val shown: MapDisplay get() = when {
        look.first || look.second != 0 -> display.copy(dark = true, deep = true, mono = look.second)
        saver -> display.copy(dark = true)
        else -> display
    }

    /** 앱 화면의 모습(완전 검정인지, 단색 모드). 지도도 그에 맞춰 더 검게, 또는 한 가지 색으로 그린다. */
    private var look: Pair<Boolean, Int> = false to 0

    fun setLook(black: Boolean, mono: Int) {
        val next = black to mono
        if (next == look) return
        look = next
        applyStyle()
        map?.let { scaleBar.update(metersPerDp(it.cameraPosition.zoom, center.latitude), shown.dark) }
    }
    /** 내려받은 고도 파일이 있는 폴더. 비어 있으면 음영기복은 그려지지 않는다. */
    var demDir: File? = null

    // 지도 위에 얹는 것들. 스타일을 다시 올리면 레이어가 사라지므로 값을 들고 있다가 다시 넣는다.
    private var fix: Fix? = null
    private var waypoints: List<Waypoint> = emptyList()
    private var situationPins = emptyList<com.magicconch.survival.mesh.SituationRecord>()
    internal data class TeamPin(val at: LatLong, val icon: String, val label: String)
    private var teamPins = emptyList<TeamPin>()
    private var meetingRoute = emptyList<LatLong>()
    private var beacons: List<BeaconPin> = emptyList()
    private var hits: List<PoiHit> = emptyList()
    private var hitSelected: Int? = null
    private var safety: List<SafetyPin> = emptyList()
    private var safetyByKey: Map<String, SafetyPin> = emptyMap()
    private var track: List<TrackPoint> = emptyList()
    private var target: Pair<Fix, LatLong>? = null
    private var strokes: List<Stroke> = emptyList()
    private var draft: List<LatLong> = emptyList()
    private var pending: Pair<LatLong, String>? = null
    private var route: List<LatLong> = emptyList()
    private var routeTurns: List<LatLong> = emptyList()
    private var routeStart: LatLong? = null
    private var routeEnd: LatLong? = null
    // 그리기 펜. 색이 null 이면 펜이 꺼져 있고 손가락은 지도를 움직인다.
    private var penColor: Int? = null
    private var penWidth = 6f
    private val liveStroke = ArrayList<LatLong>()
    private var lastPenX = 0f
    private var lastPenY = 0f
    /** 두 번째 손가락이 닿아 이번 터치는 지도 이동·확대로 넘긴 상태. 손가락을 다 뗄 때까지 유지한다. */
    private var penPassThrough = false
    private val images = HashMap<String, Set<String>>()
    /** 스타일에 넣어 둔 기호 그림 이름. 스타일에 있는지 물어보면 그림을 통째로 복사해 오므로 여기서 기억한다. */
    private val emojiImages = HashSet<String>()

    init {
        MapLibre.getInstance(ctx.applicationContext)
        val options = MapLibreMapOptions.createFromAttributes(ctx)
            .logoEnabled(false).attributionEnabled(false).compassEnabled(false)
            .tiltGesturesEnabled(true)
            .minZoomPreference((MIN_ZOOM - 1).toDouble()).maxZoomPreference((MAX_ZOOM - 1).toDouble())
            // 한자·한글·가나는 글리프 파일 대신 기기 글꼴로 그린다(파일로 넣으면 수십 MB).
            .localIdeographFontFamily("sans-serif")
            .camera(CameraPosition.Builder().target(LatLng(center.latitude, center.longitude)).zoom((zoom - 1).toDouble()).build())
        mapView = MapView(ctx, options)
        mapView.onCreate(null)
        // 왼쪽 아래는 상태 표시와 도크가 쓰므로 축척은 검색창 아래 빈 자리에 둔다(RTL 에서는 반대쪽).
        val density = ctx.resources.displayMetrics.density
        scaleBar = ScaleBarView(ctx)
        mapView.addView(
            scaleBar,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
                topMargin = (SCALE_BAR_TOP_DP * density).toInt()
                marginStart = (SCALE_BAR_START_DP * density).toInt()
            },
        )
        mapView.setMaximumFps(PowerPolicy.mapMaxFps(saver))
        resume()
        mapView.getMapAsync { m ->
            map = m
            m.uiSettings.isRotateGesturesEnabled = display.rotation == MapDisplay.FREE
            m.uiSettings.isTiltGesturesEnabled = tiltAllowed
            m.setPrefetchZoomDelta(PowerPolicy.mapPrefetchZoomDelta(saver))
            m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(center.latitude, center.longitude), (zoom - 1).toDouble()))
            m.addOnCameraMoveListener {
                val p = m.cameraPosition
                p.target?.let { center = LatLong(it.latitude, it.longitude) }
                zoom = p.zoom.roundToInt() + 1
                scaleBar.update(metersPerDp(p.zoom, center.latitude), shown.dark)
                syncBuildings3d()
                cameraCallback?.invoke()
            }
            m.addOnMoveListener(object : MapLibreMap.OnMoveListener {
                // 한 손가락으로 끌 때만 알린다. 두 손가락 확대·회전은 내 위치 따라가기를 끊지 않는다.
                override fun onMoveBegin(detector: MoveGestureDetector) { if (detector.pointersCount == 1) onUserPan?.invoke() }
                override fun onMove(detector: MoveGestureDetector) {}
                override fun onMoveEnd(detector: MoveGestureDetector) {}
            })
            m.addOnMapClickListener { ll -> handleTap(m, ll) }
            m.addOnMapLongClickListener { ll -> runCatching { onLongPress?.invoke(LatLong(ll.latitude, ll.longitude)) }; true }
            scaleBar.update(metersPerDp(m.cameraPosition.zoom, center.latitude), shown.dark)
            applyStyle()
            // 지도가 준비되기 전에 정해 둔 자리로 옮긴 것은 알림이 가지 않았으므로 한 번 알린다.
            cameraCallback?.invoke()
        }
    }

    /**
     * 그리기 펜을 켜거나([color] 가 ARGB) 끈다(null). 펜이 켜져 있으면 한 손가락은 선을 긋고,
     * 두 번째 손가락이 닿으면 긋던 선을 버리고 그 터치는 지도 이동·확대로 넘긴다.
     * 긋는 중인 선도 저장된 그림과 같은 지도 레이어 방식으로 그려, 손을 뗐을 때 보이던 선이 그대로 남는다.
     */
    fun setDrawPen(color: Int?, width: Float) {
        penColor = color
        penWidth = width
        style?.getLayer(L_DRAW_LIVE)?.setProperties(
            PropertyFactory.lineColor(color ?: Color.TRANSPARENT), PropertyFactory.lineWidth(width / ctx.resources.displayMetrics.density),
        )
        if (color == null) {
            mapView.setOnTouchListener(null)
            penPassThrough = false
            clearLive()
            return
        }
        mapView.setOnTouchListener { v, e -> penTouch(v, e) }
    }

    private fun penTouch(v: View, e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                penPassThrough = false
                clearLive()
                lastPenX = e.x; lastPenY = e.y
                liveStroke += fromPixel(e.x, e.y)
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (penPassThrough) return false
                // 두 손가락: 긋던 선을 버리고, 지도가 첫 손가락부터 받은 것처럼 누름을 만들어 넘긴 뒤 이어지는 터치를 맡긴다.
                penPassThrough = true
                clearLive()
                val down = MotionEvent.obtain(e.downTime, e.eventTime, MotionEvent.ACTION_DOWN, e.getX(0), e.getY(0), e.metaState)
                v.onTouchEvent(down)
                down.recycle()
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (penPassThrough) return false
                if (e.pointerCount != 1 || liveStroke.isEmpty()) return true
                val dx = e.x - lastPenX
                val dy = e.y - lastPenY
                if (dx * dx + dy * dy > PEN_STEP_PX * PEN_STEP_PX) {
                    lastPenX = e.x; lastPenY = e.y
                    liveStroke += fromPixel(e.x, e.y)
                    pushLive()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (penPassThrough) { penPassThrough = false; return false }
                if (liveStroke.size == 1 && (e.x != lastPenX || e.y != lastPenY)) liveStroke += fromPixel(e.x, e.y)
                if (liveStroke.size >= 2) {
                    val done = liveStroke.toList()
                    runCatching { onStrokeDone?.invoke(done) }
                }
                clearLive()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                val pass = penPassThrough
                penPassThrough = false
                clearLive()
                return !pass
            }
            else -> return !penPassThrough
        }
    }

    private fun clearLive() {
        if (liveStroke.isEmpty()) return
        liveStroke.clear()
        pushLive()
    }

    /** 검색창이 없는 작은 지도에서는 축척을 왼쪽 위 구석에 붙인다. */
    fun compactScaleBar() {
        val margin = (COMPACT_SCALE_BAR_DP * ctx.resources.displayMetrics.density).toInt()
        scaleBar.layoutParams = (scaleBar.layoutParams as FrameLayout.LayoutParams).apply { topMargin = margin; marginStart = margin }
    }

    /** 화면이 다시 보일 때. 그리기를 다시 시작한다. */
    fun resume() {
        if (started) return
        started = true
        mapView.onStart(); mapView.onResume()
    }

    /** 화면이 가려졌을 때. GPU 그리기를 멈춘다. */
    fun pause() {
        if (!started) return
        started = false
        mapView.onPause(); mapView.onStop()
    }

    private fun handleTap(m: MapLibreMap, ll: LatLng): Boolean {
        onTerrainTap?.let { pick -> pick(LatLong(ll.latitude, ll.longitude)); return true }
        val at = m.projection.toScreenLocation(ll)
        val f = runCatching { m.queryRenderedFeatures(at, L_WAYPOINT, L_BEACON, L_SEARCH, L_SAFETY) }.getOrNull()?.firstOrNull()
        val key = f?.getStringProperty(P_KEY)
        // 핀이 아니면 손가락 둘레(선이 가늘어 넉넉히)의 그림·경로 선을 찾는다. 동선을 찍는 중에는 빈 곳 누름이 점 찍기다.
        if ((f == null || key == null) && onMapTap == null && tapLine(m, at)) return true
        when {
            f == null || key == null -> onMapTap?.let { cb -> runCatching { cb(LatLong(ll.latitude, ll.longitude)) } }
            f.getStringProperty(P_KIND) == K_WAYPOINT -> onTapWaypoint?.invoke(key)
            f.getStringProperty(P_KIND) == K_BEACON -> key.toIntOrNull()?.let { onTapBeacon?.invoke(it) }
            f.getStringProperty(P_KIND) == K_SAFETY -> safetyByKey[key]?.let { onTapSafety?.invoke(it.hit) }
            else -> key.toIntOrNull()?.let { onTapPoi?.invoke(it) }
        }
        return true
    }

    /** 눌린 자리 가까이의 그림이나 경로 선을 알린다. 찾았으면 true. */
    private fun tapLine(m: MapLibreMap, at: PointF): Boolean {
        val r = LINE_HIT_DP * ctx.resources.displayMetrics.density
        val box = RectF(at.x - r, at.y - r, at.x + r, at.y + r)
        val f = runCatching { m.queryRenderedFeatures(box, S_DRAWINGS, S_TRACK) }.getOrNull()?.firstOrNull() ?: return false
        return when (f.getStringProperty(P_KIND)) {
            K_DRAWING -> f.getStringProperty(P_KEY)?.let { id -> onTapDrawing?.let { cb -> cb(id); true } } ?: false
            K_TRACK -> onTapTrack?.let { cb -> cb(); true } ?: false
            else -> false
        }
    }

    /**
     * 절전 중에는 화면을 움직일 때 그리는 횟수를 절반으로 줄이고, 보이는 영역 밖 타일을 미리 읽지 않고,
     * 어두운 지도로 그린다(밝은 화소가 적을수록 OLED 화면이 전기를 덜 쓴다). 저장된 표시 설정은 바꾸지 않는다.
     */
    fun applyPowerSaver(on: Boolean) {
        if (on == saver) return
        saver = on
        mapView.setMaximumFps(PowerPolicy.mapMaxFps(on))
        map?.setPrefetchZoomDelta(PowerPolicy.mapPrefetchZoomDelta(on))
        applyStyle()
        map?.let { scaleBar.update(metersPerDp(it.cameraPosition.zoom, center.latitude), shown.dark) }
    }

    /** 설치된 지도 파일들로 스타일을 (재)구성한다. */
    fun setMaps(files: List<File>) {
        val valid = files.mapNotNull { f -> PmTiles.header(f)?.takeIf { it.tileType == PmTiles.TYPE_MVT }?.let { f to it } }
        mapFiles = valid.map { it.first }
        bounds = valid.map { it.second }
        hasMap = valid.isNotEmpty()
        applyStyle()
    }

    private fun applyStyle() {
        val m = map ?: return
        val dem = if (display.hills) demDir?.let { dir -> HillsTilesCache.prepare(dir) { applyStyle() } } else null
        val json = MapStyle.build(
            template, mapFiles.map { MapStyle.Source("pmtiles://file://" + it.absolutePath) }, shown, hiddenPoi, lang, dem,
        )
        if (json == styleJson && style != null) return
        styleJson = json
        style = null
        images.clear()
        emojiImages.clear()
        m.setStyle(Style.Builder().fromJson(json)) { s ->
            if (styleJson != json) return@setStyle
            style = s
            // 기호와 글자는 자리가 정해지는 대로 바로 보인다. 기본값은 0.3초에 걸쳐 서서히 나타나는데,
            // 그동안 화면을 계속 다시 그리므로 지도를 옮길 때마다 늦게 보이고 전기도 더 쓴다.
            // 자리 잡기(겹침 검사) 간격은 그대로라 계산이 늘지는 않는다.
            s.transition = TransitionOptions(0, 0, true)
            installOverlays(s)
            terrainOverlay.attach(s)
            buildingsShown = null
            syncBuildings3d()
            pushAll()
        }
    }

    /** 표시 설정을 바꾼다. 지도 모양이 달라지는 설정이면 스타일을 다시 만든다. */
    fun setDisplay(d: MapDisplay) {
        val old = display
        display = d
        map?.uiSettings?.isRotateGesturesEnabled = d.rotation == MapDisplay.FREE
        if (d.rotation == MapDisplay.NORTH) resetNorth()
        // 입체 건물을 켜면 비스듬히 내려다보고, 끄면 바로 위에서 본다.
        if (old.buildings3d != d.buildings3d) map?.easeCamera(CameraUpdateFactory.tiltTo(if (d.buildings3d) MapDisplay.TILT_3D else 0.0), 400)
        if (old.dark != d.dark || old.soft != d.soft || old.hills != d.hills || old.textScale != d.textScale || old.buildings3d != d.buildings3d) applyStyle()
        map?.let { scaleBar.update(metersPerDp(it.cameraPosition.zoom, center.latitude), shown.dark) }
    }

    /** 표시 설정이나 고도 파일이 바뀌었을 때 지도를 다시 구성한다. */
    fun reloadMaps() = applyStyle()

    /** 지도를 북쪽이 위로 오게 되돌린다. */
    fun resetNorth() {
        val m = map ?: return
        if (abs(rotationDegrees()) > 0.01f) m.moveCamera(CameraUpdateFactory.bearingTo(0.0))
    }

    /** 기울인 지도를 바로 위에서 보게 되돌린다(그리기처럼 화면과 땅이 1:1 이어야 할 때). [animate] 면 부드럽게. */
    fun resetTilt(animate: Boolean = false) {
        val m = map ?: return
        if (m.cameraPosition.tilt <= 0.01) return
        if (animate) m.easeCamera(CameraUpdateFactory.tiltTo(0.0), 300) else m.moveCamera(CameraUpdateFactory.tiltTo(0.0))
    }

    /** 지도가 기울어져 있는지(3D 로 보고 있는지). */
    fun isTilted(): Boolean = (map?.cameraPosition?.tilt ?: 0.0) > TILT_SHOW_3D

    /**
     * 두 손가락을 함께 위아래로 끌어 지도를 기울이는 제스처를 켜거나 끈다.
     * 그리기·경로처럼 화면과 땅이 1:1 이어야 할 때는 끈다.
     */
    fun setTiltAllowed(allowed: Boolean) {
        tiltAllowed = allowed
        map?.uiSettings?.isTiltGesturesEnabled = allowed
    }
    private var tiltAllowed = true

    /** 입체 건물 설정이 켜졌거나 지도가 기울어져 있으면 입체 건물을 보인다. 바뀔 때만 레이어를 건드린다. */
    private fun syncBuildings3d() {
        val s = style ?: return
        val want = display.buildings3d || isTilted()
        if (buildingsShown == want) return
        buildingsShown = want
        val v = PropertyFactory.visibility(if (want) Property.VISIBLE else Property.NONE)
        for (l in s.layers) if (l.id.startsWith(MapExtras.BUILDING_3D)) l.setProperties(v)
    }
    private var buildingsShown: Boolean? = null

    /** 지도가 시계 방향으로 돌아간 각도(-180..180). 북쪽이 위면 0. */
    fun rotationDegrees(): Float {
        val d = (-(map?.cameraPosition?.bearing ?: 0.0) % 360.0).toFloat()
        return when { d > 180f -> d - 360f; d <= -180f -> d + 360f; else -> d }
    }

    /**
     * 기기가 향한 방위 [heading] 이 화면 위쪽이 되게 지도를 돌린다(내 방향이 위 모드일 때만).
     * 작은 흔들림은 무시하고 짧게 이어 돌린다.
     */
    fun setHeading(heading: Float?) {
        val m = map ?: return
        if (display.rotation != MapDisplay.HEADING || heading == null) return
        val bearing = m.cameraPosition.bearing
        var diff = (heading - bearing) % 360.0
        if (diff > 180) diff -= 360 else if (diff < -180) diff += 360
        val now = android.os.SystemClock.uptimeMillis()
        if (abs(diff) < 3 || now - lastHeadingAt < 250L) return
        lastHeadingAt = now
        m.easeCamera(CameraUpdateFactory.bearingTo(bearing + diff), 250)
    }
    private var lastHeadingAt = 0L

    fun setHiddenPoi(hidden: Set<LegendItem>) {
        if (hidden == hiddenPoi) return
        hiddenPoi = hidden
        applyStyle()
    }

    /** 설치된 지도가 덮는 범위의 가운데. */
    fun mapCenter(): LatLong? = bounds.firstOrNull()?.center

    fun moveTo(p: LatLong, zoom: Int? = null) {
        center = p
        if (zoom != null) this.zoom = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val m = map ?: return
        val ll = LatLng(p.latitude, p.longitude)
        m.moveCamera(if (zoom != null) CameraUpdateFactory.newLatLngZoom(ll, (this.zoom - 1).toDouble()) else CameraUpdateFactory.newLatLng(ll))
    }

    /** 지도의 중심이나 배율이 바뀔 때마다 부른다(손으로 옮기든 코드로 옮기든). 받는 쪽이 간격을 두고 처리한다. */
    fun setOnCameraChanged(cb: (() -> Unit)?) { cameraCallback = cb }

    fun currentCenter(): LatLong = center
    fun currentZoom(): Int = zoom

    /** MapLibre 배율(512px 타일 기준, 소수). 핀을 솎는 칸과 핀 레이어의 배율 조건이 이 배율을 쓴다. */
    fun styleZoom(): Double = map?.cameraPosition?.zoom ?: (zoom - 1).toDouble()

    /**
     * 지금 화면에 보이는 범위의 반지름(미터, 화면 대각선의 절반). 지도를 기울이면 먼 쪽이 더 멀리까지 보이므로 그만큼 늘려 잡는다
     * (지평선 쪽은 끝이 없어 두 배까지만).
     */
    fun viewRadiusMeters(): Double {
        val dm = ctx.resources.displayMetrics
        val w = (mapView.width.takeIf { it > 0 } ?: dm.widthPixels) / dm.density
        val h = (mapView.height.takeIf { it > 0 } ?: dm.heightPixels) / dm.density
        val tilt = (map?.cameraPosition?.tilt ?: 0.0).coerceIn(0.0, VIEW_TILT_MAX)
        return metersPerDp(styleZoom(), center.latitude) * hypot(w.toDouble(), h.toDouble()) / 2.0 / cos(Math.toRadians(tilt))
    }

    /** [points] 가 모두 화면에 들어오게 옮긴다. 점이 하나(또는 한 자리)면 그 자리로 간다. */
    /** [points] 가 다 보이게 맞춘다. [topPx]·[bottomPx] 는 위아래에 지도를 가리는 것(검색줄·카드)의 높이. */
    fun fit(points: List<LatLong>, topPx: Int = 0, bottomPx: Int = 0, leftPx: Int = 0, rightPx: Int = 0) {
        if (points.isEmpty()) return
        val m = map
        val lats = points.map { it.latitude }
        val lons = points.map { it.longitude }
        if (m == null || (lats.max() - lats.min() < 1e-6 && lons.max() - lons.min() < 1e-6)) { moveTo(points.first(), maxOf(zoom, 15)); return }
        val b = LatLngBounds.from(lats.max(), lons.max(), lats.min(), lons.min())
        val pad = (FIT_PADDING_DP * ctx.resources.displayMetrics.density).toInt()
        runCatching { m.animateCamera(CameraUpdateFactory.newLatLngBounds(b, pad + leftPx, pad + topPx, pad + rightPx, pad + bottomPx), 300) }
    }

    fun zoomBy(delta: Int) {
        zoom = (zoom + delta).coerceIn(MIN_ZOOM, MAX_ZOOM)
        map?.animateCamera(CameraUpdateFactory.zoomTo((zoom - 1).toDouble()), 200)
    }

    /** 화면 픽셀(MapView 기준) → 위경도 */
    fun fromPixel(x: Float, y: Float): LatLong {
        val ll = map?.projection?.fromScreenLocation(PointF(x, y)) ?: return center
        return LatLong(ll.latitude, ll.longitude)
    }

    fun updateMe(fix: Fix?) { this.fix = fix; pushMe() }

    fun updateWaypoints(list: List<Waypoint>) { waypoints = list; pushWaypoints() }

    /** 받은 비콘을 지도에 올린다. 위치가 없는 비콘은 올리지 않는다. */
    fun updateBeacons(list: List<Sighting>, now: Long) {
        val next = beaconPins(list) { ctx.getString(it.type.labelRes) + " " + ageText(ctx, now - it.lastSeen) }
        // 비콘은 광고를 받을 때마다 세기와 받은 시각이 바뀐다. 자리와 글자가 그대로면 다시 올리지 않는다.
        // 스타일을 다시 올릴 때는 pushAll 이 늘 넣는다.
        if (next == beacons) return
        beacons = next
        pushBeacons()
    }

    /** 검색으로 찾은 장소들을 지도에 올린다. [selected] 인 것은 이름 앞에 ▶ 를 붙여 구분한다. */
    fun updateSearch(hits: List<PoiHit>, selected: Int?) { this.hits = hits; hitSelected = selected; pushSearch() }

    /**
     * 늘 올려 두는 안전 시설(대피소·AED) 핀. 화면보다 넓은 범위를 한 번에 받아 두고, 핀마다 정해진 배율([SafetyPin.minZoom])부터
     * 지도가 알아서 보인다. 그래서 받아 둔 범위 안에서는 지도를 옮기거나 확대·축소해도 핀이 기다림 없이 보인다.
     */
    fun updateSafety(pins: List<SafetyPin>) {
        if (pins.isEmpty() && safety.isEmpty()) return
        safety = pins
        safetyByKey = pins.associateBy(::safetyKey)
        pushSafety()
    }

    fun updateTrack(points: List<TrackPoint>) {
        // 같은 목록이 다시 오면 이미 올라가 있다(목록은 바뀔 때마다 새로 만들어진다).
        if (points === track) return
        track = points
        pushTrack()
    }

    /** 내 위치 → 목표(웨이포인트 또는 되돌아가기 지점) 점선 */
    fun updateTargetLine(from: Fix?, to: LatLong?) {
        val next = if (from != null && to != null) from to to else null
        // 목표가 없을 때 위치가 올 때마다 빈 선을 다시 올리지 않는다.
        if (next == null && target == null) return
        target = next
        pushTarget()
    }

    /** 손으로 그린 선들을 지도 레이어로 그린다(지도를 움직여도 따라간다). */
    fun updateDrawings(list: List<Stroke>) { strokes = list; pushDrawings() }

    /** 동선을 직접 찍는 중인 임시 선과 꼭짓점 표시. */
    fun updateDraft(points: List<LatLong>) { draft = points; pushDraft() }

    /** 길찾기로 찾은 경로. 빈 목록이면 지운다. */
    fun updateRoute(points: List<LatLong>) {
        if (points === route) return
        route = points
        pushRoute()
    }

    /** Display the selected endpoints and upcoming turns. */
    fun updateRouteMarks(turns: List<LatLong>, end: LatLong?, start: LatLong? = null) {
        if (turns == routeTurns && end == routeEnd && start == routeStart) return
        routeTurns = turns; routeEnd = end; routeStart = start
        pushRouteMarks()
    }

    /** 길게 눌러 고른 자리(아직 저장 전)를 핀으로 표시한다. null 이면 지운다. */
    fun updatePending(p: LatLong?, label: String) { pending = p?.let { it to label }; pushPending() }

    internal fun updateTerrain(origin: TerrainAnalysis.Point?, target: TerrainAnalysis.Point?,
                               area: TerrainAnalysis.Area?, profile: TerrainAnalysis.Profile?, walking: Boolean) {
        terrainOverlay.update(style, origin, target, area, profile, walking)
    }

    fun destroy() {
        onTerrainTap = null
        terrainOverlay.update(null, null, null, null, null, false)
        pause()
        style = null
        map = null
        mapView.onDestroy()
    }

    // ---- 얹는 레이어 ----

    private fun installOverlays(s: Style) {
        val px = 1f / ctx.resources.displayMetrics.density // 선 굵기는 예전처럼 화면 픽셀로 받는다
        for (id in SOURCES) s.addSource(GeoJsonSource(id))
        s.addLayer(
            LineLayer(S_DRAWINGS, S_DRAWINGS).withProperties(
                PropertyFactory.lineColor(Expression.toColor(Expression.get(P_COLOR))), PropertyFactory.lineWidth(Expression.get(P_WIDTH)),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )
        s.addLayer(
            LineLayer(L_DRAW_LIVE, S_DRAW_LIVE).withProperties(
                PropertyFactory.lineColor(penColor ?: Color.TRANSPARENT), PropertyFactory.lineWidth(penWidth * px),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )
        // 길찾기 경로: 흰 테두리 위에 굵은 파란 선. 지도 길 위에서도 잘 보이게 한다.
        s.addLayer(LineLayer(S_MEETING, S_MEETING).withProperties(
            PropertyFactory.lineColor(Color.rgb(20, 143, 113)), PropertyFactory.lineWidth(4f),
            PropertyFactory.lineDasharray(arrayOf(2.5f, 1.5f)),
        ))
        s.addLayer(
            LineLayer(L_ROUTE_CASING, S_ROUTE).withProperties(
                PropertyFactory.lineColor(Color.WHITE), PropertyFactory.lineWidth(11f * px),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )
        s.addLayer(
            LineLayer(S_ROUTE, S_ROUTE).withProperties(
                PropertyFactory.lineColor(Color.rgb(25, 118, 210)), PropertyFactory.lineWidth(7f * px),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )
        val kind = Expression.get(P_KIND)
        val isEnd = Expression.eq(kind, Expression.literal("destination"))
        val isStart = Expression.eq(kind, Expression.literal("origin"))
        val isEndpoint = Expression.any(isEnd, isStart)
        s.addLayer(
            CircleLayer(S_ROUTE_MARKS, S_ROUTE_MARKS).withProperties(
                PropertyFactory.circleColor(Expression.switchCase(isEnd, Expression.color(Color.rgb(229, 57, 53)), isStart, Expression.color(Color.rgb(25, 118, 210)), Expression.color(Color.WHITE))),
                PropertyFactory.circleRadius(Expression.switchCase(isEndpoint, Expression.literal(8f), Expression.literal(4.5f))),
                PropertyFactory.circleStrokeColor(Expression.switchCase(isEndpoint, Expression.color(Color.WHITE), Expression.color(Color.rgb(13, 71, 161)))),
                PropertyFactory.circleStrokeWidth(Expression.switchCase(isEndpoint, Expression.literal(3f), Expression.literal(2.5f))),
            ),
        )
        s.addLayer(
            LineLayer(S_TRACK, S_TRACK).withProperties(
                PropertyFactory.lineColor(Color.argb(220, 255, 87, 34)), PropertyFactory.lineWidth(6f * px),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )
        s.addLayer(
            LineLayer(S_TARGET, S_TARGET).withProperties(
                PropertyFactory.lineColor(Color.argb(230, 233, 30, 99)), PropertyFactory.lineWidth(5f * px),
                PropertyFactory.lineDasharray(arrayOf(2.8f, 2f)),
            ),
        )
        s.addLayer(
            LineLayer(S_DRAFT, S_DRAFT).withProperties(
                PropertyFactory.lineColor(Color.argb(240, 156, 39, 176)), PropertyFactory.lineWidth(7f * px),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )
        s.addLayer(FillLayer(L_ACCURACY, S_ACCURACY).withProperties(PropertyFactory.fillColor(Color.argb(40, 33, 150, 243))))
        s.addLayer(
            LineLayer(L_ACCURACY_EDGE, S_ACCURACY).withProperties(PropertyFactory.lineColor(Color.argb(160, 33, 150, 243)), PropertyFactory.lineWidth(2f * px)),
        )
        // 검색 결과는 수십 곳이라 핀마다 그림을 굽지 않는다. 기호 그림은 종류마다 한 장을 같이 쓰고, 이름은 지도 글자로 쓴다.
        // 붐비면 기호는 다 남기고 이름만 겹치지 않는 것을 보인다.
        fun placePins(layer: String, source: String) = SymbolLayer(layer, source).withProperties(
            PropertyFactory.iconImage(Expression.get(P_ICON)), PropertyFactory.iconAllowOverlap(true), PropertyFactory.iconIgnorePlacement(true),
            PropertyFactory.textField(Expression.get(P_LABEL)), PropertyFactory.textFont(arrayOf("NotoSans-Bold")),
            PropertyFactory.textSize(12f), PropertyFactory.textColor(Color.BLACK),
            PropertyFactory.textHaloColor(Color.argb(235, 255, 255, 255)), PropertyFactory.textHaloWidth(2f),
            PropertyFactory.textAnchor(Property.TEXT_ANCHOR_BOTTOM), PropertyFactory.textOffset(arrayOf(0f, -1.3f)),
            PropertyFactory.textMaxWidth(9f), PropertyFactory.textOptional(true),
            // 고른 곳(앞에 ▶)의 이름이 먼저 자리를 잡는다.
            PropertyFactory.symbolSortKey(Expression.get(P_ORDER)),
        )
        // 늘 올려 두는 안전 시설 핀은 검색 결과 아래에 둔다. 핀마다 정해진 배율부터 보이므로 배율이 바뀔 때 핀을 다시 올리지 않는다.
        s.addLayer(placePins(L_SAFETY, S_SAFETY).withFilter(Expression.gte(Expression.zoom(), Expression.toNumber(Expression.get(P_MINZ)))))
        s.addLayer(placePins(L_SEARCH, S_SEARCH))
        s.addLayer(placePins(L_BOARD, S_BOARD))
        for ((layer, source) in listOf(L_BEACON to S_BEACON, L_WAYPOINT to S_WAYPOINT, L_PENDING to S_PENDING)) {
            s.addLayer(
                SymbolLayer(layer, source).withProperties(
                    PropertyFactory.iconImage(Expression.get(P_ICON)), PropertyFactory.iconAllowOverlap(true), PropertyFactory.iconIgnorePlacement(true),
                    // 핀 그림은 이름표(위) + 기호(아래)다. 기호의 가운데가 그 자리에 오게 올린다.
                    PropertyFactory.iconOffset(arrayOf(0f, PIN_OFFSET_DP)),
                ),
            )
        }
        s.addLayer(
            CircleLayer(L_DRAFT_DOTS, S_DRAFT_DOTS).withProperties(
                PropertyFactory.circleColor(Expression.toColor(Expression.get(P_COLOR))), PropertyFactory.circleRadius(5f),
                PropertyFactory.circleStrokeColor(Color.WHITE), PropertyFactory.circleStrokeWidth(3f),
            ),
        )
        s.addLayer(
            CircleLayer(L_ME, S_ME).withProperties(
                PropertyFactory.circleColor(Color.rgb(33, 150, 243)), PropertyFactory.circleRadius(8f),
                PropertyFactory.circleStrokeColor(Color.WHITE), PropertyFactory.circleStrokeWidth(3f),
            ),
        )
    }

    private fun pushAll() { pushMe(); pushWaypoints(); pushSituation(); pushBeacons(); pushSafety(); pushSearch(); pushTrack(); pushRoute(); pushRouteMarks(); pushTarget(); pushDrawings(); pushDraft(); pushLive(); pushPending() }

    private fun set(source: String, features: List<Feature>) {
        style?.getSourceAs<GeoJsonSource>(source)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    private fun pt(lat: Double, lon: Double) = Point.fromLngLat(lon, lat)
    private fun line(points: List<Point>) = Feature.fromGeometry(LineString.fromLngLats(points))
    private fun rgba(c: Int) = "rgba(${Color.red(c)},${Color.green(c)},${Color.blue(c)},${Color.alpha(c) / 255f})"

    private fun pushMe() {
        val f = fix
        set(S_ME, if (f == null) emptyList() else listOf(Feature.fromGeometry(pt(f.lat, f.lon))))
        set(S_ACCURACY, if (f == null) emptyList() else listOf(Feature.fromGeometry(circle(f.lat, f.lon, f.accuracy.coerceIn(5f, 500f).toDouble()))))
    }

    /** 반지름 [meters] 인 원을 다각형으로. */
    private fun circle(lat: Double, lon: Double, meters: Double): Polygon {
        val dLat = meters / 111_320.0
        val dLon = meters / (111_320.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.01))
        val ring = (0..CIRCLE_STEPS).map { i ->
            val a = 2 * Math.PI * i / CIRCLE_STEPS
            Point.fromLngLat(lon + dLon * cos(a), lat + dLat * kotlin.math.sin(a))
        }
        return Polygon.fromLngLats(listOf(ring))
    }

    /** 핀 그림을 스타일에 넣고(이미 있으면 그대로) 이번에 쓰지 않는 것은 뺀다. */
    private fun pins(group: String, pins: List<Triple<String, String, Feature>>): List<Feature> {
        val s = style ?: return emptyList()
        val before = images[group].orEmpty()
        val now = HashSet<String>()
        val others = images.filterKeys { it != group }.values.flatten().toSet()
        for ((emoji, label, feature) in pins) {
            val name = "pin|$emoji|$label"
            if (name !in before && name !in others && name !in now) s.addImage(name, Icons.pin(ctx, emoji, label))
            now += name
            feature.addStringProperty(P_ICON, name)
        }
        for (old in before) if (old !in now && old !in others) s.removeImage(old)
        images[group] = now
        return pins.map { it.third }
    }

    private fun marker(lat: Double, lon: Double, kind: String, key: String) =
        Feature.fromGeometry(pt(lat, lon)).apply { addStringProperty(P_KIND, kind); addStringProperty(P_KEY, key) }

    private fun pushWaypoints() {
        if (style == null) return
        set(S_WAYPOINT, pins(K_WAYPOINT, waypoints.map { w -> Triple(WaypointTypes.emoji(w.type), w.name, marker(w.lat, w.lon, K_WAYPOINT, w.id)) }))
    }

    fun updateSituation(list: List<com.magicconch.survival.mesh.SituationRecord>) {
        situationPins = list
        pushSituation()
    }

    internal fun updateTeam(pins: List<TeamPin>, route: List<LatLong>) {
        if (pins == teamPins && meetingRoute == route) return
        teamPins = pins
        meetingRoute = route
        pushSituation()
    }

    private fun pushSituation() {
        val s = style ?: return
        set(S_MEETING, if (meetingRoute.size >= 2) listOf(line(meetingRoute.map { pt(it.latitude, it.longitude) })) else emptyList())
        set(S_BOARD, situationPins.mapNotNull { row ->
            val lat = row.lat ?: return@mapNotNull null
            val lon = row.lon ?: return@mapNotNull null
            val icon = when (row.category) { 2 -> "⚠"; 3 -> "📦"; 4 -> "🏠"; else -> "👤" }
            marker(lat, lon, "situation", row.key).apply {
                addStringProperty(P_ICON, emojiIcon(s, icon))
                val inventory = com.magicconch.survival.tools.TeamStock.decode(row)
                addStringProperty(P_LABEL, (inventory?.joinToString { it.name } ?: row.text).take(LABEL_MAX))
                addNumberProperty(P_ORDER, 0)
            }
        } + teamPins.mapIndexed { index, pin ->
            marker(pin.at.latitude, pin.at.longitude, "situation", "team-$index").apply {
                addStringProperty(P_ICON, emojiIcon(s, pin.icon))
                addStringProperty(P_LABEL, pin.label.take(80))
                addNumberProperty(P_ORDER, 0)
            }
        })
    }

    private fun pushBeacons() {
        if (style == null) return
        set(S_BEACON, pins(K_BEACON, beacons.map { b -> Triple(b.emoji, b.label, marker(b.lat, b.lon, K_BEACON, b.id.toString())) }))
    }

    /** 기호 그림의 이름. 그림은 종류(기호)마다 한 번만 만들어 둔다. 몇 곳이든 그림은 열 장 안팎이다. */
    private fun emojiIcon(s: Style, emoji: String): String {
        val icon = "emoji|$emoji"
        if (emojiImages.add(icon)) s.addImage(icon, Icons.emoji(ctx, emoji))
        return icon
    }

    /** 지도 글자로 쓰는 이름. 대피소는 이름 아래에 종류(이재민·지진·해일)를 적는다. */
    private fun pinLabel(h: PoiHit, selected: Boolean): String {
        val kinds = h.shelters.filter { it != ShelterType.OTHER }.joinToString(" · ") { ctx.getString(it.labelRes) }
        return (if (selected) "▶ " else "") + h.name.take(LABEL_MAX) + if (kinds.isEmpty()) "" else "\n" + kinds
    }

    private fun pushSearch() {
        val s = style ?: return
        set(
            S_SEARCH,
            hits.mapIndexed { i, h ->
                val selected = i == hitSelected
                marker(h.lat, h.lon, K_SEARCH, i.toString()).apply {
                    addStringProperty(P_ICON, emojiIcon(s, h.emoji)); addStringProperty(P_LABEL, pinLabel(h, selected))
                    addNumberProperty(P_ORDER, if (selected) -1 else i)
                }
            },
        )
    }

    private fun pushSafety() {
        val s = style ?: return
        set(
            S_SAFETY,
            safety.mapIndexed { i, p ->
                marker(p.hit.lat, p.hit.lon, K_SAFETY, safetyKey(p)).apply {
                    addStringProperty(P_ICON, emojiIcon(s, p.hit.emoji)); addStringProperty(P_LABEL, pinLabel(p.hit, false))
                    // 지도는 SOURCE_MAX_ZOOM 보다 확대하면 그 배율의 조각을 늘려 그린다. 그 위에서만 보일 핀이 빠지지 않게 맞춘다.
                    addNumberProperty(P_ORDER, i); addNumberProperty(P_MINZ, minOf(p.minZoom, SOURCE_MAX_ZOOM))
                }
            },
        )
    }

    /**
     * 늘 올려 두는 핀을 가리키는 이름. 목록에서의 순서가 아니라 자리로 지어서, 핀을 다시 읽어 올리는 사이에
     * (지도에는 아직 앞의 핀이 그려져 있다) 눌러도 눌린 그 곳을 찾는다.
     */
    private fun safetyKey(p: SafetyPin): String = "${p.hit.item?.name}|${p.hit.lat}|${p.hit.lon}"

    private fun pushTrack() {
        set(S_TRACK, if (track.size < 2) emptyList() else listOf(line(track.map { pt(it.lat, it.lon) }).apply { addStringProperty(P_KIND, K_TRACK) }))
    }

    private fun pushRoute() {
        set(S_ROUTE, if (route.size < 2) emptyList() else listOf(line(route.map { pt(it.latitude, it.longitude) })))
    }

    private fun pushRouteMarks() {
        fun dot(p: LatLong, kind: String) = Feature.fromGeometry(pt(p.latitude, p.longitude)).apply { addStringProperty(P_KIND, kind) }
        set(S_ROUTE_MARKS, routeTurns.map { dot(it, "turn") } + listOfNotNull(
            routeStart?.let { dot(it, "origin") }, routeEnd?.let { dot(it, "destination") },
        ))
    }

    private fun pushTarget() {
        val t = target
        set(S_TARGET, if (t == null) emptyList() else listOf(line(listOf(pt(t.first.lat, t.first.lon), pt(t.second.latitude, t.second.longitude)))))
    }

    private fun pushDrawings() {
        val px = 1f / ctx.resources.displayMetrics.density
        set(
            S_DRAWINGS,
            strokes.filter { it.points.size >= 2 }.map { s ->
                line(s.points.map { pt(it.lat, it.lon) }).apply {
                    addStringProperty(P_COLOR, rgba(s.color)); addNumberProperty(P_WIDTH, s.width * px)
                    addStringProperty(P_KIND, K_DRAWING); addStringProperty(P_KEY, s.id)
                }
            },
        )
    }

    private fun pushLive() {
        set(S_DRAW_LIVE, if (liveStroke.size < 2) emptyList() else listOf(line(liveStroke.map { pt(it.latitude, it.longitude) })))
    }

    private fun pushPending() {
        if (style == null) return
        val p = pending
        set(S_PENDING, pins(K_PENDING, if (p == null) emptyList() else listOf(Triple("📍", p.second, Feature.fromGeometry(pt(p.first.latitude, p.first.longitude))))))
    }

    private fun pushDraft() {
        set(S_DRAFT, if (draft.size < 2) emptyList() else listOf(line(draft.map { pt(it.latitude, it.longitude) })))
        set(
            S_DRAFT_DOTS,
            draft.mapIndexed { i, p ->
                Feature.fromGeometry(pt(p.latitude, p.longitude)).apply {
                    addStringProperty(P_COLOR, rgba(if (i == 0) Color.rgb(67, 160, 71) else Color.rgb(156, 39, 176)))
                }
            },
        )
    }

    private companion object {
        /** 축척 위치: 검색창과 빠른 찾기 칩 바로 아래. */
        const val SCALE_BAR_TOP_DP = 116
        const val SCALE_BAR_START_DP = 12
        const val COMPACT_SCALE_BAR_DP = 8
        const val MIN_ZOOM = 4
        const val MAX_ZOOM = 20
        const val CIRCLE_STEPS = 48
        const val PIN_OFFSET_DP = -10f
        /** 선을 누른 것으로 보는 손가락 둘레(dp). */
        const val LINE_HIT_DP = 20f
        /** 그리기 펜이 새 점을 찍는 최소 이동 거리(화면 픽셀). */
        const val PEN_STEP_PX = 6f
        const val FIT_PADDING_DP = 64f

        const val S_DRAWINGS = "ov-drawings"
        const val S_TRACK = "ov-track"
        const val S_TARGET = "ov-target"
        const val S_ROUTE = "ov-route"
        const val S_ROUTE_MARKS = "ov-route-marks"
        const val L_ROUTE_CASING = "ov-route-casing"
        const val S_DRAFT = "ov-draft"
        const val S_DRAFT_DOTS = "ov-draft-dots"
        const val S_ACCURACY = "ov-accuracy"
        const val S_SEARCH = "ov-search"
        const val S_SAFETY = "ov-safety"
        const val S_BOARD = "ov-situation"
        const val S_MEETING = "ov-meeting"
        const val L_BOARD = "ov-situation-pins"
        const val S_BEACON = "ov-beacon"
        const val S_WAYPOINT = "ov-waypoint"
        const val S_ME = "ov-me"
        const val S_DRAW_LIVE = "ov-draw-live"
        const val S_PENDING = "ov-pending"
        val SOURCES = listOf(S_DRAWINGS, S_DRAW_LIVE, S_ROUTE, S_ROUTE_MARKS, S_TRACK, S_TARGET, S_DRAFT, S_DRAFT_DOTS, S_ACCURACY, S_SAFETY, S_SEARCH, S_BOARD, S_MEETING, S_BEACON, S_WAYPOINT, S_PENDING, S_ME)
        const val L_DRAW_LIVE = "ov-draw-live-line"
        /** 이 각도보다 기울이면 입체 건물을 세운다. */
        private const val TILT_SHOW_3D = 5.0
        const val L_PENDING = "ov-pending-pin"
        const val L_ACCURACY = "ov-accuracy-fill"
        const val L_ACCURACY_EDGE = "ov-accuracy-edge"
        const val L_SEARCH = "ov-search-pins"
        const val L_SAFETY = "ov-safety-pins"
        const val L_BEACON = "ov-beacon-pins"
        const val L_WAYPOINT = "ov-waypoint-pins"
        const val L_DRAFT_DOTS = "ov-draft-dot-circles"
        const val L_ME = "ov-me-dot"
        const val P_ICON = "icon"
        const val P_KIND = "kind"
        const val P_KEY = "key"
        /** GeoJSON 소스가 조각을 만드는 가장 높은 배율(MapLibre 기본값). */
        const val SOURCE_MAX_ZOOM = 18
        /** 화면 범위를 셈할 때 쳐 주는 가장 큰 기울기(도). */
        const val VIEW_TILT_MAX = 60.0
        const val P_LABEL = "label"
        const val P_ORDER = "order"
        /** 핀이 보이기 시작하는 배율(MapLibre 정수 배율). */
        const val P_MINZ = "mz"
        /** 지도 글자로 쓰는 검색 결과 이름의 최대 길이. */
        const val LABEL_MAX = 18
        const val P_COLOR = "color"
        const val P_WIDTH = "width"
        const val K_WAYPOINT = "wp"
        const val K_BEACON = "beacon"
        const val K_SEARCH = "poi"
        const val K_SAFETY = "safety"
        const val K_PENDING = "pending"
        const val K_DRAWING = "drawing"
        const val K_TRACK = "track"

        /** 화면 1dp 가 나타내는 거리(미터). MapLibre 배율은 512dp 타일 기준이다. */
        fun metersPerDp(zoom: Double, lat: Double): Double =
            40_075_016.686 * cos(Math.toRadians(lat)) / (512.0 * Math.pow(2.0, zoom))
    }
}

/** 지도에 올리는 비콘 핀 하나. 그리는 데 쓰는 값만 담아, 세기나 받은 시각만 다른 비콘은 같은 핀이 된다. */
internal data class BeaconPin(val id: Int, val emoji: String, val label: String, val lat: Double, val lon: Double)

/** 위치가 있는 비콘만 핀으로 바꾼다. 순서는 [list] 그대로다. */
internal fun beaconPins(list: List<Sighting>, labelOf: (Sighting) -> String): List<BeaconPin> = list.mapNotNull { b ->
    val lat = b.lat
    val lon = b.lon
    if (lat == null || lon == null) null else BeaconPin(b.id, b.type.emoji, labelOf(b), lat, lon)
}

/** 어림하기 좋은 길이(1·2·5 × 10ⁿ)의 막대와 숫자로 축척을 보여 준다. */
internal class ScaleBarView(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * d }
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4 * d }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11 * d }
    private val textHalo = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11 * d; style = Paint.Style.STROKE; strokeWidth = 3 * d }
    private val path = android.graphics.Path()
    private var barDp = 0f
    private var label = ""

    init { isClickable = false }

    fun update(metersPerDp: Double, dark: Boolean) {
        val (meters, dp) = ScaleBar.pick(metersPerDp, MAX_DP)
        val newLabel = ScaleBar.label(meters)
        val fg = if (dark) Color.WHITE else Color.BLACK
        if (newLabel == label && abs(dp - barDp) < 0.5f && line.color == fg) return
        barDp = dp; label = newLabel
        line.color = fg; text.color = fg
        halo.color = if (dark) Color.BLACK else Color.WHITE; textHalo.color = halo.color
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(((MAX_DP + 4) * d).toInt(), (24 * d).toInt())

    override fun onDraw(canvas: Canvas) {
        if (barDp <= 0f) return
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val w = barDp * d
        val x0 = if (rtl) width - 2 * d - w else 2 * d
        val y = height - 3 * d
        path.rewind()
        path.moveTo(x0, y - 5 * d); path.lineTo(x0, y); path.lineTo(x0 + w, y); path.lineTo(x0 + w, y - 5 * d)
        canvas.drawPath(path, halo); canvas.drawPath(path, line)
        val tx = if (rtl) x0 + w - text.measureText(label) - 4 * d else x0 + 4 * d
        canvas.drawText(label, tx, y - 6 * d, textHalo); canvas.drawText(label, tx, y - 6 * d, text)
    }

    private companion object { const val MAX_DP = 110f }
}

/** 축척 막대의 길이 고르기. */
internal object ScaleBar {
    /** 막대가 [maxDp] 를 넘지 않는 가장 긴 어림 길이(미터)와 그 막대의 길이(dp). */
    fun pick(metersPerDp: Double, maxDp: Float): Pair<Double, Float> {
        if (metersPerDp <= 0.0 || metersPerDp.isNaN()) return 0.0 to 0f
        val max = metersPerDp * maxDp
        val pow = Math.pow(10.0, Math.floor(Math.log10(max)))
        val nice = when { max >= 5 * pow -> 5 * pow; max >= 2 * pow -> 2 * pow; else -> pow }
        return nice to (nice / metersPerDp).toFloat()
    }

    fun label(meters: Double): String = when {
        meters <= 0.0 -> ""
        meters >= 1000.0 -> "${(meters / 1000).roundToInt()} km"
        meters >= 1.0 -> "${meters.roundToInt()} m"
        else -> "${(meters * 100).roundToInt()} cm"
    }
}

private object Icons {
    /** 이름표 없이 기호만 든 그림. 흰 동그라미 위에 그려 어느 바탕에서도 보인다. */
    fun emoji(ctx: Context, emoji: String): Bitmap {
        val d = ctx.resources.displayMetrics.density
        val size = (30 * d).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        bmp.density = ctx.resources.displayMetrics.densityDpi
        val c = Canvas(bmp)
        c.drawCircle(size / 2f, size / 2f, size / 2f - d, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(215, 255, 255, 255) })
        val e = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 19 * d }
        val fm = e.fontMetrics
        c.drawText(emoji, (size - e.measureText(emoji)) / 2f, size / 2f - (fm.ascent + fm.descent) / 2f, e)
        return bmp
    }

    fun pin(ctx: Context, emoji: String, label: String): Bitmap {
        val d = ctx.resources.displayMetrics.density
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12 * d; color = Color.BLACK; isFakeBoldText = true }
        val lw = text.measureText(label).coerceAtMost(120 * d)
        val w = (maxOf(lw + 10 * d, 40 * d)).toInt()
        val h = (56 * d).toInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.density = ctx.resources.displayMetrics.densityDpi
        val c = Canvas(bmp)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG)
        bg.color = Color.argb(230, 255, 255, 255)
        c.drawRoundRect(0f, 0f, w.toFloat(), 18 * d, 6 * d, 6 * d, bg)
        c.drawText(label.take(14), (w - lw) / 2f, 13 * d, text)
        val e = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 26 * d }
        c.drawText(emoji, (w - e.measureText(emoji)) / 2f, 46 * d, e)
        return bmp
    }
}
