package com.magicconch.survival.map

import com.magicconch.survival.location.Geo

/**
 * 경로 위 어디쯤인지. [index] 는 가장 가까운 경로 점, [offRoute] 는 경로에서 떨어진 거리(m),
 * [remaining] 은 도착까지 남은 길(m), [next] 는 다음 회전 안내(직진은 건너뛴다), [toNext] 는 그 안내까지 남은 길(m).
 */
data class RouteProgress(val index: Int, val offRoute: Double, val remaining: Double, val next: RouteStep?, val toNext: Double)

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
    fun progress(lat: Double, lon: Double): RouteProgress {
        val pts = route.points
        fun d(i: Int) = Geo.distance(lat, lon, pts[i].latitude, pts[i].longitude)
        var best = -1; var bestD = Double.MAX_VALUE
        val from = (last - BACK).coerceAtLeast(0)
        val to = (last + AHEAD).coerceAtMost(pts.lastIndex)
        for (i in from..to) { val x = d(i); if (x < bestD) { bestD = x; best = i } }
        if (bestD > NEAR) for (i in pts.indices) { val x = d(i); if (x < bestD) { bestD = x; best = i } }
        last = best
        // 점과 점 사이(긴 직선 구간)에 있으면 가까운 점보다 선분까지 거리가 더 정확하다.
        val off = minOf(bestD, segmentDistance(lat, lon, best - 1, best), segmentDistance(lat, lon, best, best + 1))
        val next = route.steps.firstOrNull { it.index > best && it.turn != Turn.STRAIGHT }
        val remaining = (length - cum[best]).coerceAtLeast(0.0)
        val toNext = if (next == null) remaining else (cum[next.index] - cum[best]).coerceAtLeast(0.0)
        return RouteProgress(best, off, remaining, next, toNext)
    }

    private fun segmentDistance(lat: Double, lon: Double, i: Int, j: Int): Double {
        val pts = route.points
        if (i < 0 || j > pts.lastIndex) return Double.MAX_VALUE
        // 짧은 구간이라 평면으로 보고 선분 위 가장 가까운 점까지 잰다.
        val a = pts[i]; val b = pts[j]
        val k = Math.cos(Math.toRadians(lat))
        val ax = (a.longitude - lon) * k; val ay = a.latitude - lat
        val bx = (b.longitude - lon) * k; val by = b.latitude - lat
        val dx = bx - ax; val dy = by - ay
        val len = dx * dx + dy * dy
        val t = if (len == 0.0) 0.0 else (-(ax * dx + ay * dy) / len).coerceIn(0.0, 1.0)
        val px = ax + t * dx; val py = ay + t * dy
        return Math.sqrt(px * px + py * py) * 111_320.0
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
