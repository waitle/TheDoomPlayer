package com.magicconch.survival.map

import btools.router.OsmNodeNamed
import btools.router.ProfileCache
import btools.router.RouteHints
import btools.router.RoutingContext
import btools.router.RoutingEngine
import com.magicconch.survival.location.Geo
import java.io.File
import java.util.concurrent.CancellationException
import kotlin.math.floor

/** 길찾기 이동 수단. [profile] 은 assets/brouter 의 BRouter 프로필 이름. */
enum class TravelMode(val profile: String) { WALK("hiking-mountain"), BIKE("trekking"), CAR("car-vario") }

internal const val ROUTE_AVOID_RADIUS_METERS = 50.0

enum class Turn { STRAIGHT, LEFT, SLIGHT_LEFT, SHARP_LEFT, RIGHT, SLIGHT_RIGHT, SHARP_RIGHT, KEEP_LEFT, KEEP_RIGHT, U_TURN, ROUNDABOUT, EXIT_LEFT, EXIT_RIGHT, ARRIVE }

/** 경로의 [index] 번째 점에서 [turn] 한다. [meters] 는 그다음 안내까지 거리, [exit] 는 로터리 출구 번호. */
data class RouteStep(val index: Int, val turn: Turn, val exit: Int, val meters: Int, val at: LatLong)

data class Route(val mode: TravelMode, val points: List<LatLong>, val meters: Int, val seconds: Int, val ascend: Int, val steps: List<RouteStep>)

internal data class BackupRoute(val route: Route, val overlap: Int)

private data class Edge(val a: LatLong, val b: LatLong)

private fun routeEdges(points: List<LatLong>) = buildSet {
    for (i in 1 until points.size) {
        add(Edge(points[i - 1], points[i]))
        add(Edge(points[i], points[i - 1]))
    }
}

/** Fraction of the alternate path using the identical BRouter graph edges, weighted by length. */
private fun sharedDistancePercent(edges: Set<Edge>, alternate: List<LatLong>): Int {
    var total = 0.0
    var same = 0.0
    for (i in 1 until alternate.size) {
        val a = alternate[i - 1]
        val b = alternate[i]
        val distance = Geo.distance(a.latitude, a.longitude, b.latitude, b.longitude)
        total += distance
        if (Edge(a, b) in edges) same += distance
    }
    return if (total == 0.0) 100 else kotlin.math.round(same / total * 100).toInt()
}

sealed interface RouteOutcome {
    data class Found(val route: Route) : RouteOutcome
    /** 출발·도착 사이의 길찾기 데이터 칸([tiles])이 기기에 없다. */
    data class NoData(val tiles: List<String>) : RouteOutcome
    /** 데이터는 있지만 길을 잇지 못했다(섬·통행 금지·너무 먼 곳 등). */
    data class NotFound(val reason: String) : RouteOutcome
}

/**
 * 길찾기 데이터(BRouter segments4 .rd5)는 위경도 5도 칸 하나가 파일 하나다.
 * 이름은 칸의 남서쪽 모서리(E125_N35 = 동경 125~130도, 북위 35~40도).
 */
object RouteSegments {
    const val EXT = "rd5"
    private const val STEP = 5

    fun tileName(lat: Double, lon: Double): String {
        val lo = floor(lon / STEP).toInt() * STEP
        val la = floor(lat / STEP).toInt() * STEP
        val ew = if (lo < 0) "W${-lo}" else "E$lo"
        val ns = if (la < 0) "S${-la}" else "N$la"
        return "${ew}_$ns"
    }

    /** 사각형 [minLat]..[maxLat] × [minLon]..[maxLon] 에 걸치는 칸 이름. */
    fun tilesFor(minLat: Double, minLon: Double, maxLat: Double, maxLon: Double): List<String> {
        val out = LinkedHashSet<String>()
        val la0 = floor(minLat.coerceIn(-89.99, 89.99) / STEP).toInt()
        val la1 = floor(maxLat.coerceIn(-89.99, 89.99) / STEP).toInt()
        val lo0 = floor(minLon.coerceIn(-179.99, 179.99) / STEP).toInt()
        val lo1 = floor(maxLon.coerceIn(-179.99, 179.99) / STEP).toInt()
        for (la in la0..la1) for (lo in lo0..lo1) out += tileName(la * STEP + 0.5, lo * STEP + 0.5)
        return out.toList()
    }
}

/**
 * BRouter 로 기기 안에서 길을 찾는다. [segmentDir] 에 .rd5 칸이, [profileDir] 에 lookups.dat 와 프로필(.brf)이 있어야 한다.
 * 몇 초가 걸릴 수 있으니 화면 스레드에서 부르지 않는다.
 */
class OfflineRouter(private val segmentDir: File, private val profileDir: File) {

    companion object {
        init {
            // BRouter defaults to a single slot, which reparses profiles when switching travel modes.
            ProfileCache.setSize(TravelMode.entries.size)
        }
    }

    @Volatile private var cancelled = false
    @Volatile private var running: RoutingEngine? = null

    fun route(from: LatLong, to: LatLong, mode: TravelMode, timeoutMs: Long = 60_000L, avoid: LatLong? = null, alternative: Int = 0): RouteOutcome {
        ensureActive()
        // 두 점을 잇는 사각형의 칸이 모두 있어야 한다. 하나라도 없으면 엔진이 다른 길로 돌아가거나 실패하므로 먼저 알린다.
        val need = RouteSegments.tilesFor(minOf(from.latitude, to.latitude), minOf(from.longitude, to.longitude),
            maxOf(from.latitude, to.latitude), maxOf(from.longitude, to.longitude))
        val missing = need.filter { !File(segmentDir, "$it.${RouteSegments.EXT}").isFile }
        if (missing.isNotEmpty()) return RouteOutcome.NoData(missing)
        if (avoid != null && (Geo.distance(from.latitude, from.longitude, avoid.latitude, avoid.longitude) < ROUTE_AVOID_RADIUS_METERS ||
                Geo.distance(to.latitude, to.longitude, avoid.latitude, avoid.longitude) < ROUTE_AVOID_RADIUS_METERS)) {
            return RouteOutcome.NotFound("avoidance")
        }

        val rc = RoutingContext()
        rc.setAlternativeIdx(alternative)
        rc.localFunction = File(profileDir, "${mode.profile}.brf").path
        // 프로필이 정한 값을 덮어 회전 안내를 켠다(1 = 자동, 앱에서 쓰는 일반 안내).
        rc.keyValues = hashMapOf("turnInstructionMode" to "1")
        rc.turnInstructionMode = 1
        rc.nogopoints = avoid?.let {
            listOf(node(it, "nogo50").apply {
                isNogo = true
                radius = ROUTE_AVOID_RADIUS_METERS
                nogoWeight = Double.NaN
            })
        }
        val engine = RoutingEngine(null, null, segmentDir, listOf(node(from, "from"), node(to, "to")), rc)
        // 결과를 GPX 로 표준 출력에 쓰지 않게 한다.
        engine.quite = true
        running = engine
        try {
            // Cancellation may have arrived while the engine was opening its profile.
            if (cancelled) engine.terminate()
            engine.doRun(timeoutMs)
        } finally {
            running = null
        }
        ensureActive()
        val track = engine.foundTrack
        if (track == null || track.nodes.size < 2) {
            return RouteOutcome.NotFound(engine.errorMessage ?: "")
        }
        val points = track.nodes.map { LatLong(it.iLat / 1e6 - 90.0, it.iLon / 1e6 - 180.0) }
        // BRouter can ignore an avoidance region containing a waypoint. Never offer a route still crossing it.
        if (avoid != null && routeEntersAvoidance(points, avoid)) return RouteOutcome.NotFound("avoidance")
        val steps = RouteHints.of(track).mapNotNull { h ->
            val turn = turnOf(h[1]) ?: return@mapNotNull null
            val i = h[0].coerceIn(0, points.lastIndex)
            RouteStep(i, turn, h[2], h[3], points[i])
        }.filter { it.turn != Turn.ARRIVE }.sortedBy { it.index }.let { list ->
            // BRouter 는 도착 안내를 빼고 준다. 마지막 점에 도착을 붙여 안내가 끝나는 곳을 알린다.
            list + RouteStep(points.lastIndex, Turn.ARRIVE, 0, 0, points.last())
        }
        return RouteOutcome.Found(Route(mode, points, track.distance, track.totalSeconds, track.ascend, steps))
    }

    /** BRouter discourages previously used edges on each successive pass. */
    internal fun backupRoute(
        original: Route,
        avoid: LatLong? = null,
    ): BackupRoute? {
        val points = original.points
        if (points.size < 2 || original.meters < 50) return null
        val edges = routeEdges(points)
        var best: BackupRoute? = null
        for (index in 1..2) {
            val result = route(points.first(), points.last(), original.mode, timeoutMs = 15_000L,
                avoid = avoid, alternative = index) as? RouteOutcome.Found ?: continue
            val candidate = result.route
            if (candidate.meters > 2.0 * original.meters) continue
            val overlap = sharedDistancePercent(edges, candidate.points)
            if (overlap >= 95 || overlap >= (best?.overlap ?: 100)) continue
            best = BackupRoute(candidate, overlap)
            if (overlap <= 10) break
        }
        return best
    }

    /** Stop the current request, including any remaining alternate-route passes. */
    fun cancel() {
        cancelled = true
        running?.terminate()
    }

    private fun ensureActive() {
        if (cancelled) throw CancellationException("Route search cancelled")
    }

    private fun node(p: LatLong, name: String) = OsmNodeNamed().apply {
        this.name = name
        ilon = ((p.longitude + 180.0) * 1e6 + 0.5).toInt()
        ilat = ((p.latitude + 90.0) * 1e6 + 0.5).toInt()
    }

    private fun turnOf(cmd: Int): Turn? = when (cmd) {
        RouteHints.CONTINUE -> Turn.STRAIGHT
        RouteHints.LEFT -> Turn.LEFT
        RouteHints.SLIGHT_LEFT -> Turn.SLIGHT_LEFT
        RouteHints.SHARP_LEFT -> Turn.SHARP_LEFT
        RouteHints.RIGHT -> Turn.RIGHT
        RouteHints.SLIGHT_RIGHT -> Turn.SLIGHT_RIGHT
        RouteHints.SHARP_RIGHT -> Turn.SHARP_RIGHT
        RouteHints.KEEP_LEFT -> Turn.KEEP_LEFT
        RouteHints.KEEP_RIGHT -> Turn.KEEP_RIGHT
        RouteHints.U_TURN, RouteHints.U_TURN_LEFT, RouteHints.U_TURN_RIGHT -> Turn.U_TURN
        RouteHints.ROUNDABOUT, RouteHints.ROUNDABOUT_LEFT -> Turn.ROUNDABOUT
        RouteHints.EXIT_LEFT -> Turn.EXIT_LEFT
        RouteHints.EXIT_RIGHT -> Turn.EXIT_RIGHT
        RouteHints.END -> Turn.ARRIVE
        else -> null
    }
}
