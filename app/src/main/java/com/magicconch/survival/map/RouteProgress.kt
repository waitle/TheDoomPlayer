package com.magicconch.survival.map

import com.magicconch.survival.location.Geo

/**
 * 경로 위 어디쯤인지. [index] 는 마지막으로 지난 경로 점, [offRoute] 는 경로에서 떨어진 거리(m),
 * [remaining] 은 도착까지 남은 길(m), [next] 는 다음 회전 안내(직진은 건너뛴다), [toNext] 는 그 안내까지 남은 길(m).
 */
data class RouteProgress(val index: Int, val offRoute: Double, val remaining: Double, val next: RouteStep?, val toNext: Double, val distanceToGoal: Double) {
    val arrived: Boolean get() = remaining < 25.0 && distanceToGoal < 25.0 && offRoute < 25.0
}

internal fun canNavigate(granted: Boolean, enabled: Boolean, ageMs: Long?): Boolean =
    granted && enabled && ageMs != null && ageMs in 0L..60_000L

/** 경로 점마다 출발점부터의 누적 거리. 진행을 셀 때마다 다시 더하지 않도록 한 번 만든다. */
class RouteTracker(val route: Route) {
    private val cum = DoubleArray(route.points.size).also { c ->
        for (i in 1 until c.size) {
            val a = route.points[i - 1]; val b = route.points[i]
            c[i] = c[i - 1] + Geo.distance(a.latitude, a.longitude, b.latitude, b.longitude)
        }
    }
    val length: Double get() = cum.lastOrNull() ?: 0.0
    /** 출발점부터 경로의 [index] 번째 점까지의 길(m). */
    fun along(index: Int): Double = cum.getOrElse(index.coerceAtLeast(0)) { length }
    private var last = 0

    /**
     * [lat],[lon] 의 진행. 지난번 자리 근처부터 찾아, 길이 겹치는 곳(되돌아오는 길)에서 앞뒤로 튀지 않게 한다.
     * 지난번 근처에서 [NEAR] 보다 멀면 전체에서 다시 찾는다.
     */
    fun progress(lat: Double, lon: Double, goal: LatLong = route.points.last()): RouteProgress {
        val pts = route.points
        val fix = LatLong(lat, lon)
        var best = 0
        var distance = Double.POSITIVE_INFINITY
        var along = 0.0
        fun consider(index: Int) {
            val projected = project(fix, pts[index], pts[index + 1])
            if (projected.distance >= distance) return
            distance = projected.distance
            val span = cum[index + 1] - cum[index]
            along = cum[index] + projected.fraction * span
            best = if (cum[index + 1] - along < 0.01) index + 1 else index
        }
        val from = (last - BACK).coerceAtLeast(0)
        val to = (last + AHEAD).coerceAtMost(pts.lastIndex)
        for (i in from until to) consider(i)
        if (distance > NEAR) for (i in 0 until pts.lastIndex) consider(i)
        last = best
        val next = route.steps.firstOrNull { it.index > best && it.turn != Turn.STRAIGHT }
        val direct = Geo.distance(lat, lon, goal.latitude, goal.longitude)
        // A snapped endpoint can lie short of the chosen pin. Retain the final straight-line gap.
        val remaining = maxOf(length - along, direct)
        val toNext = if (next == null || next.turn == Turn.ARRIVE) remaining else (cum[next.index] - along).coerceAtLeast(0.0)
        return RouteProgress(best, distance, remaining, next, toNext, direct)
    }

    companion object {
        private const val BACK = 5
        private const val AHEAD = 60
        private const val NEAR = 60.0

        /** 이만큼 벗어나면 경로를 다시 찾는다(m). 위치 오차보다 커야 한다. */
        fun offRouteLimit(mode: TravelMode, accuracy: Double): Double =
            maxOf(if (mode == TravelMode.CAR) 60.0 else 40.0, accuracy * 1.5)
    }
}

/** Short road segments use a local plane; normalize longitude around the point at the date line. */
internal data class Projection(val distance: Double, val fraction: Double)

internal fun project(point: LatLong, a: LatLong, b: LatLong): Projection {
    fun around(delta: Double) = (delta + 540.0) % 360.0 - 180.0
    val scale = kotlin.math.cos(Math.toRadians(point.latitude))
    val ax = around(a.longitude - point.longitude) * scale
    val ay = a.latitude - point.latitude
    val dx = around(b.longitude - a.longitude) * scale
    val dy = b.latitude - a.latitude
    val lengthSquared = dx * dx + dy * dy
    val t = if (lengthSquared == 0.0) 0.0 else (-(ax * dx + ay * dy) / lengthSquared).coerceIn(0.0, 1.0)
    return Projection(kotlin.math.hypot(ax + t * dx, ay + t * dy) * 111_320.0, t)
}

internal fun routeEntersAvoidance(points: List<LatLong>, center: LatLong, startIndex: Int = 0): Boolean {
    for (i in (startIndex.coerceAtLeast(0) + 1)..points.lastIndex) {
        if (project(center, points[i - 1], points[i]).distance < ROUTE_AVOID_RADIUS_METERS) return true
    }
    return false
}
